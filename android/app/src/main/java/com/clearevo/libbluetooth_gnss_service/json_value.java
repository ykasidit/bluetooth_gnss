package com.clearevo.libbluetooth_gnss_service;

import org.jspecify.annotations.Nullable;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/*
 * JSON <-> the Java values Flutter's StandardMessageCodec gives (docs/web_bridge.md), pure and the same on
 * the JVM and on a phone (org.json differs between the two: big ints, NaN, decimals).
 *
 * In (parse): object -> HashMap<String, Object>, array -> ArrayList, an integer -> Integer when it fits
 * 32 bits else Long (beyond 64 bits refused), a number with a fraction or exponent -> Double (finite
 * only), true / false -> Boolean, string -> String, null -> null; {"$b64": "<base64>"} (that one key) ->
 * byte[]. Strict RFC 8259: no NaN, no comments, no trailing commas, nothing after the value.
 * Out (write): Map (keys as text), Collection, arrays (byte[] as {"$b64": ...}), Boolean, Number
 * (a NaN / infinite Double or Float as {"$num": "NaN" | "Infinity" | "-Infinity"}), String, Character,
 * null. Anything else is refused (as the codec refuses it).
 */
public final class json_value {
    private json_value() {
    }

    public static final int DEPTH_MAX = 64;
    public static final String B64 = "$b64";
    public static final String NUM = "$num";

    // ---- parse

    public static @Nullable Object parse(String s) {
        final int[] at = {0};
        final Object v = value(s, at, 0);
        skip_ws(s, at);
        if (at[0] != s.length())
            throw new IllegalArgumentException("text after the value at " + at[0]);
        return v;
    }

    static void skip_ws(String s, int[] at) {
        while (at[0] < s.length()) {
            final char c = s.charAt(at[0]);
            if (c != ' ' && c != '\t' && c != '\n' && c != '\r')
                return;
            at[0]++;
        }
    }

    static IllegalArgumentException bad(String what, int[] at) {
        return new IllegalArgumentException(what + " at " + at[0]);
    }

    static @Nullable Object value(String s, int[] at, int depth) {
        if (depth > DEPTH_MAX)
            throw bad("nested deeper than " + DEPTH_MAX, at);
        skip_ws(s, at);
        if (at[0] >= s.length())
            throw bad("no value", at);
        final char c = s.charAt(at[0]);
        switch (c) {
            case '{':
                return object(s, at, depth);
            case '[':
                return array(s, at, depth);
            case '"':
                return string(s, at);
            case 't':
                word(s, at, "true");
                return Boolean.TRUE;
            case 'f':
                word(s, at, "false");
                return Boolean.FALSE;
            case 'n':
                word(s, at, "null");
                return null;
            default:
                if (c == '-' || (c >= '0' && c <= '9'))
                    return number(s, at);
                throw bad("not a JSON value", at);
        }
    }

    static void word(String s, int[] at, String w) {
        if (!s.startsWith(w, at[0]))
            throw bad("not a JSON value", at);
        at[0] += w.length();
    }

    static Object object(String s, int[] at, int depth) {
        at[0]++; // {
        final HashMap<String, Object> m = new HashMap<>();
        skip_ws(s, at);
        if (at[0] < s.length() && s.charAt(at[0]) == '}') {
            at[0]++;
            return m;
        }
        while (true) {
            skip_ws(s, at);
            if (at[0] >= s.length() || s.charAt(at[0]) != '"')
                throw bad("a key must be text", at);
            final String k = string(s, at);
            skip_ws(s, at);
            if (at[0] >= s.length() || s.charAt(at[0]) != ':')
                throw bad("':' expected", at);
            at[0]++;
            m.put(k, value(s, at, depth + 1));
            skip_ws(s, at);
            if (at[0] >= s.length())
                throw bad("the object is not closed", at);
            final char c = s.charAt(at[0]++);
            if (c == '}')
                break;
            if (c != ',')
                throw bad("',' or '}' expected", at);
        }
        if (m.size() == 1 && m.get(B64) instanceof String) {
            try {
                return Base64.getDecoder().decode((String) m.get(B64));
            } catch (IllegalArgumentException e) {
                throw bad("bad base64", at);
            }
        }
        return m;
    }

    static Object array(String s, int[] at, int depth) {
        at[0]++; // [
        final ArrayList<Object> l = new ArrayList<>();
        skip_ws(s, at);
        if (at[0] < s.length() && s.charAt(at[0]) == ']') {
            at[0]++;
            return l;
        }
        while (true) {
            l.add(value(s, at, depth + 1));
            skip_ws(s, at);
            if (at[0] >= s.length())
                throw bad("the array is not closed", at);
            final char c = s.charAt(at[0]++);
            if (c == ']')
                return l;
            if (c != ',')
                throw bad("',' or ']' expected", at);
        }
    }

    static String string(String s, int[] at) {
        at[0]++; // "
        final StringBuilder b = new StringBuilder();
        while (true) {
            if (at[0] >= s.length())
                throw bad("the text is not closed", at);
            final char c = s.charAt(at[0]++);
            if (c == '"')
                return b.toString();
            if (c < 0x20)
                throw bad("a control character in text", at);
            if (c != '\\') {
                b.append(c);
                continue;
            }
            if (at[0] >= s.length())
                throw bad("the text is not closed", at);
            final char e = s.charAt(at[0]++);
            switch (e) {
                case '"': b.append('"'); break;
                case '\\': b.append('\\'); break;
                case '/': b.append('/'); break;
                case 'b': b.append('\b'); break;
                case 'f': b.append('\f'); break;
                case 'n': b.append('\n'); break;
                case 'r': b.append('\r'); break;
                case 't': b.append('\t'); break;
                case 'u':
                    if (at[0] + 4 > s.length())
                        throw bad("a short \\u escape", at);
                    int u = 0;
                    for (int i = 0; i < 4; i++) {
                        final int d = Character.digit(s.charAt(at[0]++), 16);
                        if (d < 0)
                            throw bad("a bad \\u escape", at);
                        u = u * 16 + d;
                    }
                    b.append((char) u);
                    break;
                default:
                    throw bad("a bad escape", at);
            }
        }
    }

    static Object number(String s, int[] at) {
        final int from = at[0];
        if (s.charAt(at[0]) == '-')
            at[0]++;
        if (at[0] >= s.length())
            throw bad("a bad number", at);
        if (s.charAt(at[0]) == '0') {
            at[0]++;
        } else if (s.charAt(at[0]) >= '1' && s.charAt(at[0]) <= '9') {
            while (at[0] < s.length() && s.charAt(at[0]) >= '0' && s.charAt(at[0]) <= '9')
                at[0]++;
        } else {
            throw bad("a bad number", at);
        }
        boolean whole = true;
        if (at[0] < s.length() && s.charAt(at[0]) == '.') {
            whole = false;
            at[0]++;
            digits(s, at);
        }
        if (at[0] < s.length() && (s.charAt(at[0]) == 'e' || s.charAt(at[0]) == 'E')) {
            whole = false;
            at[0]++;
            if (at[0] < s.length() && (s.charAt(at[0]) == '+' || s.charAt(at[0]) == '-'))
                at[0]++;
            digits(s, at);
        }
        final String t = s.substring(from, at[0]);
        if (whole) {
            final long l;
            try {
                l = Long.parseLong(t);
            } catch (NumberFormatException e) {
                throw bad("an integer beyond 64 bits", at);
            }
            if (l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE)
                return (int) l;
            return l;
        }
        final double d = Double.parseDouble(t);
        if (Double.isInfinite(d) || Double.isNaN(d))
            throw bad("a number beyond a double", at);
        return d;
    }

    static void digits(String s, int[] at) {
        final int from = at[0];
        while (at[0] < s.length() && s.charAt(at[0]) >= '0' && s.charAt(at[0]) <= '9')
            at[0]++;
        if (at[0] == from)
            throw bad("a digit expected", at);
    }

    // ---- write

    public static String write(@Nullable Object v) {
        final StringBuilder b = new StringBuilder();
        write(b, v, 0);
        return b.toString();
    }

    /** JSON text written as it is: the engine's own serde_json output (never text from a page). */
    public static final class raw {
        public final String json;

        public raw(String json) {
            this.json = json;
        }
    }

    public static void write(StringBuilder b, @Nullable Object v, int depth) {
        if (depth > DEPTH_MAX)
            throw new IllegalArgumentException("nested deeper than " + DEPTH_MAX);
        if (v == null) {
            b.append("null");
        } else if (v instanceof raw) {
            b.append(((raw) v).json);
        } else if (v instanceof Boolean) {
            b.append(((Boolean) v) ? "true" : "false");
        } else if (v instanceof Double || v instanceof Float) {
            final double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d))
                b.append("{\"").append(NUM).append("\":\"").append(Double.isNaN(d) ? "NaN" : d > 0 ? "Infinity" : "-Infinity").append("\"}");
            else if (v instanceof Float)
                b.append(Float.toString((Float) v));
            else
                b.append(Double.toString(d));
        } else if (v instanceof Integer || v instanceof Long || v instanceof Short || v instanceof Byte
                || v instanceof java.math.BigInteger) {
            b.append(v.toString());
        } else if (v instanceof java.math.BigDecimal) {
            b.append(((java.math.BigDecimal) v).toString());
        } else if (v instanceof CharSequence || v instanceof Character) {
            quote(b, v.toString());
        } else if (v instanceof byte[]) {
            b.append("{\"").append(B64).append("\":\"").append(Base64.getEncoder().encodeToString((byte[]) v)).append("\"}");
        } else if (v instanceof Map) {
            b.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                if (!first)
                    b.append(',');
                first = false;
                quote(b, String.valueOf(e.getKey()));
                b.append(':');
                write(b, e.getValue(), depth + 1);
            }
            b.append('}');
        } else if (v instanceof Collection) {
            b.append('[');
            boolean first = true;
            for (Object o : (Collection<?>) v) {
                if (!first)
                    b.append(',');
                first = false;
                write(b, o, depth + 1);
            }
            b.append(']');
        } else if (v.getClass().isArray()) {
            b.append('[');
            final int n = Array.getLength(v);
            for (int i = 0; i < n; i++) {
                if (i > 0)
                    b.append(',');
                write(b, Array.get(v, i), depth + 1);
            }
            b.append(']');
        } else {
            throw new IllegalArgumentException("a " + v.getClass().getSimpleName() + " has no JSON form");
        }
    }

    public static void quote(StringBuilder b, String s) {
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                case '\b': b.append("\\b"); break;
                case '\f': b.append("\\f"); break;
                default:
                    // control characters, the JS line separators, and lone surrogates as escapes
                    if (c < 0x20 || c == '\u2028' || c == '\u2029' || Character.isSurrogate(c) && !paired(s, i))
                        b.append(String.format("\\u%04x", (int) c));
                    else
                        b.append(c);
            }
        }
        b.append('"');
    }

    static boolean paired(String s, int i) {
        final char c = s.charAt(i);
        if (Character.isHighSurrogate(c))
            return i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1));
        return i > 0 && Character.isHighSurrogate(s.charAt(i - 1));
    }
}
