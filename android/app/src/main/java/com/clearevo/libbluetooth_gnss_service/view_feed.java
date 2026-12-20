package com.clearevo.libbluetooth_gnss_service;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.List;
import java.util.Map;

// The service's events into the Rust view state (batray_merge phase 4). json_of is pure: it keeps
// Java's int and double apart the way Flutter's channel did (a Double is always written with a
// point or an exponent: org.json writes 5.0 as 5, and the view's rules test "is double").
public final class view_feed {
    private view_feed() {
    }

    /** False on a JVM without the native library (tests): nothing is fed then. */
    static volatile boolean native_ok = true;

    public static String json_of(Map<?, ?> m) {
        final StringBuilder b = new StringBuilder(2048);
        write(b, m, 0);
        return b.toString();
    }

    private static final int DEPTH_MAX = 16;

    static void write(StringBuilder b, Object v, int depth) {
        if (depth > DEPTH_MAX || v == null || v == JSONObject.NULL) {
            b.append("null");
        } else if (v instanceof Boolean) {
            b.append(((Boolean) v) ? "true" : "false");
        } else if (v instanceof Double || v instanceof Float) {
            final double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d))
                b.append("null"); // JSON has no NaN; the view takes an unknown value as missing
            else
                b.append(Double.toString(d)); // "5.0", "1.0E10": always a double
        } else if (v instanceof Number) {
            b.append(((Number) v).longValue());
        } else if (v instanceof Map) {
            b.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                if (!first)
                    b.append(',');
                first = false;
                str(b, String.valueOf(e.getKey()));
                b.append(':');
                write(b, e.getValue(), depth + 1);
            }
            b.append('}');
        } else if (v instanceof JSONObject) {
            final JSONObject o = (JSONObject) v;
            b.append('{');
            boolean first = true;
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                final String k = it.next();
                if (!first)
                    b.append(',');
                first = false;
                str(b, k);
                b.append(':');
                write(b, o.opt(k), depth + 1);
            }
            b.append('}');
        } else if (v instanceof List) {
            b.append('[');
            boolean first = true;
            for (Object x : (List<?>) v) {
                if (!first)
                    b.append(',');
                first = false;
                write(b, x, depth + 1);
            }
            b.append(']');
        } else if (v instanceof JSONArray) {
            final JSONArray a = (JSONArray) v;
            b.append('[');
            for (int i = 0; i < a.length(); i++) {
                if (i > 0)
                    b.append(',');
                write(b, a.opt(i), depth + 1);
            }
            b.append(']');
        } else {
            str(b, v.toString());
        }
    }

    static void str(StringBuilder b, String s) {
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20)
                        b.append(String.format("\\u%04x", (int) c));
                    else
                        b.append(c);
            }
        }
        b.append('"');
    }

    // ---- the shell: called by the service

    // A fix on its way when close() runs must not land after close()'s reset (R2-J1): the session's live check
    // and the feed of the event happen under feed_lock, as close()'s mark and reset do. The body reads a field
    // and makes one native call (the Rust view's own mutex: order feed_lock, then that; never the other way).
    private static final Object feed_lock = new Object();

    public static void event(Map<?, ?> ev) {
        event(ev, () -> true);
    }

    /** As event(ev), fed only while live() holds, judged under the same lock as closed(). */
    public static void event(Map<?, ?> ev, java.util.function.BooleanSupplier live) {
        if (!native_ok)
            return;
        final String j;
        try {
            j = json_of(ev);
        } catch (RuntimeException e) {
            // one event that cannot be written (changed under us): this one is lost, the feed goes on (P4-3)
            Log.repeat("btgnss_view", "view json " + e.getClass().getSimpleName(), "view state: an event could not be written: " + e.getClass().getSimpleName());
            return;
        }
        synchronized (feed_lock) {
            if (!live.getAsBoolean())
                return;
            try {
                NativeParser.view_event(j, System.currentTimeMillis()); // the phone's clock, as Dart's clockMs
            } catch (UnsatisfiedLinkError | NoClassDefFoundError | ExceptionInInitializerError t) {
                native_ok = false; // no library (a JVM test): never tried again
            }
        }
    }

    /** close(): mark the session closed (mark sets what live() reads) and reset the status, as one step. */
    public static void closed(Runnable mark) {
        synchronized (feed_lock) {
            mark.run();
            reset(1);
        }
    }

    public static void tick() {
        if (!native_ok)
            return;
        try {
            NativeParser.view_tick(System.currentTimeMillis());
        } catch (UnsatisfiedLinkError | NoClassDefFoundError | ExceptionInInitializerError t) {
            native_ok = false;
        }
    }

    /** 1 = status (connect, link lost), 2 = plot (a new session). Under feed_lock, as every feed (R3-J6). */
    public static void reset(int what) {
        if (!native_ok)
            return;
        synchronized (feed_lock) {
            try {
                NativeParser.view_reset(what);
            } catch (UnsatisfiedLinkError | NoClassDefFoundError | ExceptionInInitializerError t) {
                native_ok = false;
            }
        }
    }
}
