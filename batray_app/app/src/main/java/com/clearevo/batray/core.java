package com.clearevo.batray;

import com.clearevo.libbluetooth_gnss_service.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

/** BatRay's rules (Rust, batray_core): one of them asked, `ask("row_due", last, now)`. The page in this app and the page in a
 *  browser ask the same ones. An answer that cannot be had is an exception: no rule is guessed. */
public final class core {
    private core() {
    }

    public static Object ask(String rule, @Nullable Object... args) {
        try {
            final JSONArray a = new JSONArray();
            for (final Object x : args)
                a.put(x == null || (x instanceof Double d && !Double.isFinite(d)) ? JSONObject.NULL : x);
            final JSONObject r = new JSONObject(String.valueOf(native_bms.core(new JSONObject().put("f", rule).put("a", a).toString())));
            if (!r.has("r"))
                throw new IllegalStateException(rule + ": " + r.optString("e"));
            return r.get("r");
        } catch (JSONException e) {
            throw new IllegalStateException(rule, e);
        }
    }

    public static JSONObject object(String rule, @Nullable Object... args) {
        return (JSONObject) ask(rule, args);
    }

    /** A text of the service in the person's language. */
    public static String say(String key, String lang, Object... names) {
        final JSONObject v = new JSONObject();
        try {
            for (int i = 0; i + 1 < names.length; i += 2)
                v.put(String.valueOf(names[i]), names[i + 1]);
        } catch (JSONException e) {
            Log.repeat("core", "say", "core: a name was not taken");
        }
        return String.valueOf(ask("say", key, lang, v));
    }
}
