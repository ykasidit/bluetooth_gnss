package com.clearevo.batray;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

/**
 * Smart plugs on the person's own network (Rust: smart_home): Shelly and Sonoff by rule, a Tuya plug by the steps of its
 * one loop. Only the way in: no socket, no search and no screen uses it yet. Keys never go into a log line.
 */
public final class plugs {
    private plugs() {
    }

    /** The answer of a rule; IllegalArgumentException says why there is none. */
    public static Object ask(String rule, @Nullable Object... args) {
        final JSONArray a = new JSONArray();
        for (final Object x : args)
            a.put(x == null ? JSONObject.NULL : x);
        try {
            return answer(native_bms.home(new JSONObject().put("f", rule).put("a", a).toString()));
        } catch (JSONException e) {
            throw new IllegalStateException(rule, e);
        }
    }

    /** {id, key, version} of a Tuya plug; false = the settings cannot be right. */
    public static boolean tuya_open(int id, JSONObject cfg) {
        return native_bms.tuya_open(id, cfg.toString()) == null;
    }

    /** o = {in, now, t, ..} -> {dial, tx, events, next} (tuya.rs). */
    public static JSONObject tuya_step(int id, JSONObject o) {
        return (JSONObject) answer(native_bms.tuya_step(id, o.toString()));
    }

    private static Object answer(@Nullable String t) {
        try {
            final JSONObject r = new JSONObject(String.valueOf(t));
            if (r.has("r"))
                return r.get("r");
            throw new IllegalArgumentException(r.optString("e"));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }
}
