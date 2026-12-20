package com.clearevo.libbluetooth_gnss_service;

import org.jspecify.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectStreamClass;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/*
 * The app's settings as Flutter stores them in Android's SharedPreferences("FlutterSharedPreferences"),
 * pure (batray_merge phase 4/8: the web screen reads and writes the same store). Pinned by test_bm_prefs.
 *
 * Encoding read in shared_preferences_android 2.5.5 (LegacySharedPreferencesPlugin.kt, strings.dart) and
 * pref 2.8.0 (PrefServiceShared: key = "pref_" + key; shared_preferences adds "flutter."):
 *   bool   -> <boolean>, int -> <long> (never <int>), String -> <string>
 *   double -> <string> DOUBLE_PREFIX + Double.toString
 *   List<String> -> <string> LIST_PREFIX + "!" + JSON array (2.4+), or LIST_PREFIX + Base64 (76-column
 *                   lines) of a Java-serialized ArrayList (older plugin versions)
 * The app stores bool, int and String only; double and list are decoded so they are never handed out as text.
 */
public final class flutter_prefs {
    private flutter_prefs() {
    }

    public static final String FILE = "FlutterSharedPreferences";
    public static final String KEY_PREFIX = "flutter.pref_";
    public static final String LIST_PREFIX = "VGhpcyBpcyB0aGUgcHJlZml4IGZvciBhIGxpc3Qu";
    public static final String JSON_LIST_PREFIX = LIST_PREFIX + "!";
    public static final String DOUBLE_PREFIX = "VGhpcyBpcyB0aGUgcHJlZml4IGZvciBEb3VibGUu";
    public static final String BIG_INTEGER_PREFIX = "VGhpcyBpcyB0aGUgcHJlZml4IGZvciBCaWdJbnRlZ2Vy";
    /** A key a page may write: the setting's own name (no prefix), [A-Za-z0-9_], at most KEY_MAX. */
    public static final int KEY_MAX = 128;
    /** A text setting a page may write, in chars (UTF-16 units). */
    public static final int STRING_MAX = 64 * 1024;
    static final Pattern KEY = Pattern.compile("[A-Za-z0-9_]{1," + KEY_MAX + "}");

    /** A string as Flutter stored it -> String, Double or List<String>; a BigInteger or a damaged list throws. */
    public static Object decode_string(String s) {
        if (s.startsWith(JSON_LIST_PREFIX))
            return json_string_list(s.substring(JSON_LIST_PREFIX.length()));
        if (s.startsWith(LIST_PREFIX))
            return legacy_list(s.substring(LIST_PREFIX.length()));
        if (s.startsWith(BIG_INTEGER_PREFIX))
            throw new IllegalArgumentException("a BigInteger: the app stores none");
        if (s.startsWith(DOUBLE_PREFIX)) {
            try {
                return Double.parseDouble(s.substring(DOUBLE_PREFIX.length()));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("a damaged double");
            }
        }
        return s;
    }

    static List<String> json_string_list(String json) {
        final Object v = json_value.parse(json);
        if (!(v instanceof List))
            throw new IllegalArgumentException("a list that is not a JSON array");
        final List<String> l = new ArrayList<>();
        for (Object o : (List<?>) v) {
            if (!(o instanceof String))
                throw new IllegalArgumentException("a list with a value that is not text");
            l.add((String) o);
        }
        return l;
    }

    /** Only ArrayList and String are read back: the store is ours, but nothing else is ever in it. */
    static final class list_input extends ObjectInputStream {
        list_input(InputStream in) throws IOException {
            super(in);
        }

        @Override
        protected Class<?> resolveClass(ObjectStreamClass d) throws IOException, ClassNotFoundException {
            final String n = d.getName();
            if (!n.equals("java.util.ArrayList") && !n.equals("java.lang.String"))
                throw new java.io.InvalidClassException(n, "not a list of text");
            return super.resolveClass(d);
        }
    }

    static List<String> legacy_list(String b64) {
        // android.util.Base64 DEFAULT wraps lines: the MIME decoder takes them
        final byte[] raw = java.util.Base64.getMimeDecoder().decode(b64);
        try (ObjectInputStream in = new list_input(new ByteArrayInputStream(raw))) {
            final Object o = in.readObject();
            if (!(o instanceof List))
                throw new IllegalArgumentException("a stored list that is not a list");
            final List<String> l = new ArrayList<>();
            for (Object x : (List<?>) o) {
                if (!(x instanceof String))
                    throw new IllegalArgumentException("a list with a value that is not text");
                l.add((String) x);
            }
            return l;
        } catch (IOException | ClassNotFoundException e) {
            throw new IllegalArgumentException("a damaged list: " + e.getClass().getSimpleName());
        }
    }

    /**
     * SharedPreferences.getAll() (Boolean, Long, String; Integer / Float / Set for types Flutter never
     * writes) -> the app's settings: key without "flutter.pref_" -> Boolean, Long, String, Double or
     * List<String>. Other plugins' and Android's keys are left out. A value that is not Flutter's is
     * refused: with refused == null it throws IllegalArgumentException, else its key is added there and
     * the value left out.
     */
    public static TreeMap<String, Object> decode(Map<String, ?> all, @Nullable List<String> refused) {
        final TreeMap<String, Object> out = new TreeMap<>();
        for (Map.Entry<String, ?> e : all.entrySet()) {
            final String name = e.getKey();
            if (name == null || !name.startsWith(KEY_PREFIX))
                continue; // another plugin's or Android's own key
            final String key = name.substring(KEY_PREFIX.length());
            try {
                out.put(key, decode_value(key, e.getValue()));
            } catch (IllegalArgumentException x) {
                if (refused == null)
                    throw x;
                refused.add(key);
            }
        }
        return out;
    }

    static Object decode_value(String key, @Nullable Object v) {
        if (v instanceof Boolean || v instanceof Long)
            return v;
        if (v instanceof String)
            return decode_string((String) v);
        // <int>: Flutter reads it with getLong and would throw; <float>, <set>: never written
        throw new IllegalArgumentException(key + ": a " + (v == null ? "null" : v.getClass().getSimpleName()) + " is not a type Flutter stores");
    }

    /** The store's name of a setting; the key must pass set_error first. */
    public static String store_key(String key) {
        if (!KEY.matcher(key).matches())
            throw new IllegalArgumentException("a setting name is [A-Za-z0-9_]");
        return KEY_PREFIX + key;
    }

    /** Why a page may not write this key and value (null: it may); never quotes the value. */
    public static @Nullable String set_error(@Nullable Object key, @Nullable Object value) {
        if (!(key instanceof String) || !KEY.matcher((String) key).matches())
            return "bad_key";
        if (value == null || value instanceof Boolean || value instanceof Integer || value instanceof Long)
            return null;
        if (!(value instanceof String))
            return "bad_type";
        final String s = (String) value;
        if (s.length() > STRING_MAX)
            return "too_long";
        // Flutter would read such a text back as a list or a number
        if (s.startsWith(LIST_PREFIX) || s.startsWith(DOUBLE_PREFIX) || s.startsWith(BIG_INTEGER_PREFIX))
            return "reserved_prefix";
        return null;
    }

    /** The value as the store keeps it: Boolean, Long (every int is a long) or String. */
    public static Object store_value(Object value) {
        if (value instanceof Integer)
            return Long.valueOf((Integer) value);
        return value;
    }
}
