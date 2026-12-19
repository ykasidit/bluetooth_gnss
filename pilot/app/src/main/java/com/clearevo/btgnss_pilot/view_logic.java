package com.clearevo.btgnss_pilot;

import org.jspecify.annotations.Nullable;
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
        @Nullable JSONArray sats; // the last list, already cleaned; null until one arrived
        long sats_t; // now_ms when it arrived
        long seq;
    }

    public static memo memo() {
        return new memo();
    }

    static boolean finite(@Nullable Object v) {
        return v instanceof Number n && Double.isFinite(n.doubleValue());
    }

    static void put_num(JSONObject out, String k, @Nullable Object v) throws JSONException {
        if (v instanceof Number n && Double.isFinite(n.doubleValue()))
            out.put(k, n.doubleValue());
    }

    static void put_int(JSONObject out, String k, @Nullable Object v) throws JSONException {
        if (v instanceof Number n && Double.isFinite(n.doubleValue()))
            out.put(k, n.longValue());
    }

    /** [id, cn0] when both are finite numbers, else null. */
    static @Nullable JSONArray clean_sig(@Nullable Object p) throws JSONException {
        if (!(p instanceof JSONArray a) || a.length() != 2)
            return null;
        if (!(a.opt(0) instanceof Number id) || !(a.opt(1) instanceof Number cn0) || !finite(id) || !finite(cn0))
            return null;
        return new JSONArray().put(id.longValue()).put(cn0.doubleValue());
    }

    /** A clean copy of the parser's sats list (bad entries skipped), at most SATS_MAX. */
    static JSONArray clean_sats(JSONArray in) throws JSONException {
        final JSONArray out = new JSONArray();
        for (int i = 0; i < in.length() && out.length() < SATS_MAX; i++) {
            if (!(in.opt(i) instanceof JSONObject s))
                continue;
            if (!(s.opt("sys") instanceof String sys) || !(s.opt("prn") instanceof Number prn) || !finite(prn))
                continue;
            final JSONObject c = new JSONObject();
            c.put("sys", sys);
            c.put("prn", prn.longValue());
            put_num(c, "el", s.opt("el"));
            put_num(c, "az", s.opt("az"));
            put_num(c, "cn0", s.opt("cn0"));
            c.put("used", Boolean.TRUE.equals(s.opt("used")));
            if (s.opt("sigs") instanceof JSONArray a) {
                final JSONArray cs = new JSONArray();
                for (int k = 0; k < a.length(); k++) {
                    final JSONArray sig = clean_sig(a.opt(k));
                    if (sig != null)
                        cs.put(sig);
                }
                if (cs.length() > 0)
                    c.put("sigs", cs);
            }
            out.put(c);
        }
        return out;
    }

    /** The view state of this feed, or null when it held no RMC state (or is not JSON). */
    public static @Nullable String state(@Nullable String feed_json, long now_ms, @Nullable memo m) {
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
            // a position outside the Earth is unknown, not a number to draw (MapLibre throws on it: R4-W1)
            if (st.opt("lat") instanceof Number la && st.opt("lon") instanceof Number lo && Math.abs(la.doubleValue()) <= 90
                    && Math.abs(lo.doubleValue()) <= 180) {
                put_num(fix, "lat", la);
                put_num(fix, "lon", lo);
            }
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
