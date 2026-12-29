package com.clearevo.batray;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

// The alerts of the watch: which settings hold (the page's own, saved by the app), and what the core's rules remember of each
// battery. Pure but for that memory; owned by the watch loop.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
public final class alerts {
    /** The rule names of 0.1.x. */
    private static final Map<String, String> OLD = Map.of("soc_low", "socLow", "soc_critical", "socCritical", "no_charge", "noCharge", "cell_spread", "cellDelta", "silent", "silent", "bms_alarm", "bmsAlarm");

    private final Map<String, Object> st = new HashMap<>();
    private Object awake = JSONObject.NULL;

    /** The settings with every value filled in. Notifications of this phone are on until switched off; 0.1.x kept only the
     *  rules that were off. */
    public static JSONObject settings(JSONObject cfg) throws JSONException {
        final JSONObject a = cfg.optJSONObject("alerts");
        if (a != null) {
            final JSONObject s = core.object("alert_settings", a);
            final JSONObject e = a.optJSONObject("events"), ch = a.optJSONObject("channels");
            s.getJSONObject("channels").put("chrome", ch == null || ch.optBoolean("chrome", true));
            s.getJSONObject("events").put("phone", e == null || e.optBoolean("phone", true));
            return s;
        }
        final JSONObject s = core.object("alert_settings", new JSONObject().put("channels", new JSONObject().put("chrome", true)));
        s.getJSONObject("events").put("phone", true);
        final JSONArray off = cfg.optJSONArray("off");
        for (int i = 0; off != null && i < off.length(); i++) {
            final String id = OLD.get(off.optString(i));
            if (id != null)
                s.getJSONObject("rules").getJSONObject(id).put("on", false);
            if (off.optString(i).equals("phone"))
                s.getJSONObject("events").put("phone", false);
        }
        return s;
    }

    /** What the rules judge of a battery; age_s = since its last reading (since the watch began when there was none). */
    public static JSONObject sample(@Nullable JSONObject r, double age_s) throws JSONException {
        final JSONObject o = new JSONObject().put("ageS", age_s).put("connected", true);
        if (r == null)
            return o;
        final Object bits = core.ask("fault_names", r.optLong("errors"), core.object("constants").getJSONObject("link").getLong("NEWS_BITS"));
        return o.put("soc", r.opt("soc")).put("current", r.opt("current")).put("cellDelta", r.opt("cellDelta")).put("alarm", ((JSONArray) bits).join(", ").replace("\"", ""));
    }

    /** One look at one battery: its events, each with title and body in the person's language. now_ms = monotonic. */
    public JSONArray look(JSONObject set, String key, String name, JSONObject sample, long now_ms, double hour, String lang) throws JSONException {
        final Object was = st.get(key);
        final JSONObject r = core.object("alert_tick", set, was == null ? JSONObject.NULL : was, awake, sample, now_ms, hour);
        st.put(key, r.get("st"));
        awake = r.get("awake");
        final JSONArray l = r.getJSONArray("events");
        for (int i = 0; i < l.length(); i++) {
            final JSONObject e = l.getJSONObject(i), shown = core.object("alert_shown", sample);
            for (final Iterator<String> k = shown.keys(); k.hasNext(); ) {
                final String n = k.next();
                e.put(n, shown.get(n));
            }
            final JSONObject w = core.object("alert_words", e, name, lang);
            e.put("title", w.getString("title")).put("body", w.getString("body"));
        }
        return l;
    }

    public void forget(String key) {
        st.remove(key);
    }

    /** Batteries that are no longer watched. */
    public void keep(List<String> keys) {
        st.keySet().retainAll(keys);
    }
}
