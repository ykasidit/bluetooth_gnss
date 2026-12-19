package com.clearevo.btgnss_pilot;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Parser output (NativeParser.feed_bytes JSON array) -> the pilot's view state JSON (pure).
 * Positions arrive every RMC, the satellite list once per GSV cycle: memo keeps the last list.
 * Unknown values are left out, never 0 or NaN. Contract: docs/pilot_spec.md "Data path" 3.
 */
public final class view_logic {
    private view_logic() {
    }

    public static final int VERSION = 1;
    public static final int SATS_MAX = 128;

    public static final class memo {
        JSONArray sats; // the last list, already cleaned; null until one arrived
        long sats_t; // now_ms when it arrived
        long seq;
    }

    public static memo memo() {
        return new memo();
    }

    static boolean finite(Object v) {
        return v instanceof Number && Double.isFinite(((Number) v).doubleValue());
    }

    static void put_num(JSONObject out, String k, Object v) throws JSONException {
        if (finite(v))
            out.put(k, ((Number) v).doubleValue());
    }

    static void put_int(JSONObject out, String k, Object v) throws JSONException {
        if (finite(v))
            out.put(k, ((Number) v).longValue());
    }

    /** A clean copy of the parser's sats list (bad entries skipped), at most SATS_MAX. */
    static JSONArray clean_sats(JSONArray in) throws JSONException {
        final JSONArray out = new JSONArray();
        for (int i = 0; i < in.length() && out.length() < SATS_MAX; i++) {
            final Object o = in.opt(i);
            if (!(o instanceof JSONObject))
                continue;
            final JSONObject s = (JSONObject) o;
            final Object sys = s.opt("sys"), prn = s.opt("prn");
            if (!(sys instanceof String) || !finite(prn))
                continue;
            final JSONObject c = new JSONObject();
            c.put("sys", sys);
            c.put("prn", ((Number) prn).longValue());
            put_num(c, "el", s.opt("el"));
            put_num(c, "az", s.opt("az"));
            put_num(c, "cn0", s.opt("cn0"));
            c.put("used", Boolean.TRUE.equals(s.opt("used")));
            final Object sigs = s.opt("sigs");
            if (sigs instanceof JSONArray) {
                final JSONArray cs = new JSONArray();
                final JSONArray a = (JSONArray) sigs;
                for (int k = 0; k < a.length(); k++) {
                    final Object p = a.opt(k);
                    if (p instanceof JSONArray && ((JSONArray) p).length() == 2 && finite(((JSONArray) p).opt(0)) && finite(((JSONArray) p).opt(1)))
                        cs.put(new JSONArray().put(((Number) ((JSONArray) p).opt(0)).longValue()).put(((Number) ((JSONArray) p).opt(1)).doubleValue()));
                }
                if (cs.length() > 0)
                    c.put("sigs", cs);
            }
            out.put(c);
        }
        return out;
    }

    /** The view state of this feed, or null when it held no RMC state (or is not JSON). */
    public static String state(String feed_json, long now_ms, memo m) {
        if (m == null)
            throw new IllegalArgumentException("memo");
        if (feed_json == null)
            return null;
        try {
            final JSONArray events = new JSONArray(feed_json);
            JSONObject st = null;
            JSONArray sats = null;
            for (int i = 0; i < events.length(); i++) {
                final JSONObject e = events.optJSONObject(i);
                if (e == null || !"RMC".equals(e.opt("name")))
                    continue;
                final JSONObject s = e.optJSONObject("state");
                if (s == null)
                    continue;
                st = s; // the last RMC of the feed is the newest
                if (s.opt("sats") instanceof JSONArray)
                    sats = s.getJSONArray("sats");
            }
            if (st == null)
                return null;
            // memo changes only for a feed that gives a state
            if (sats != null) {
                m.sats = clean_sats(sats);
                m.sats_t = now_ms;
            }
            final JSONObject fix = new JSONObject();
            put_num(fix, "lat", st.opt("lat"));
            put_num(fix, "lon", st.opt("lon"));
            if (st.opt("status") instanceof String)
                fix.put("status", st.get("status"));
            put_int(fix, "used", st.opt("n_sats_used"));
            put_num(fix, "hdop", st.opt("hdop"));
            final JSONObject out = new JSONObject();
            out.put("v", VERSION);
            out.put("demo", true);
            out.put("t", now_ms);
            out.put("seq", ++m.seq);
            out.put("fix", fix);
            if (m.sats != null) {
                out.put("sats", m.sats);
                out.put("sats_t", m.sats_t);
            }
            return out.toString();
        } catch (JSONException e) {
            return null;
        }
    }
}
