package com.clearevo.bluetooth_gnss;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.regex.Pattern;

// Sharing (batray_merge phase 6), the pure decisions of share_sender: no IO, clock, threads or Android. Times are
// monotonic milliseconds from the caller. The wire format is BatRay's (clearevo_online_tools public/batray
// live-logic.js and live.js): one socket to the relay's room, {"type":"d","b":...,"slot":...} out, {"type":"status",
// "viewers","live"} and {"type":"pong"} in, a ping every SIG_PING_MS, the socket dead after SIG_DEAD_MS of silence.
public final class share_logic {
    private share_logic() {
    }

    public static final String RELAY_HOST = "www.clearevo.com";
    /** The relay takes rooms only from its site's page (relay log.rs origin_ok); the app says it is that page. */
    public static final String ORIGIN = "https://www.clearevo.com";
    public static final String API = "/batray/api";
    /** live-logic.js MAX_CHANNEL_NAME. */
    public static final int NAME_MAX = 40;
    public static final String NAME_DEFAULT = "Bluetooth GNSS";
    /** live-logic.js SIG_PING_MS / SIG_DEAD_MS (owner: 10 s and 30 s). */
    public static final long PING_MS = 10_000, DEAD_MS = 30_000;
    /** The view state at most once a second while someone watches; every 10 s for the relay's retained copy. */
    public static final long DATA_MS = 1_000, DATA_IDLE_MS = 10_000;
    /** The hello (the share name) every 10 s, as BatRay's: a viewer calls a socket silent for 35 s gone. */
    public static final long HELLO_MS = 10_000;
    /** Reconnect waits: 4 s (live.js RETRY_S), doubling to 60 s; a socket that held a minute starts again at 4 s. */
    public static final long RETRY_MIN_MS = 4_000, RETRY_MAX_MS = 60_000, STEADY_MS = 60_000;
    /** Every network step's bound. */
    public static final int CONNECT_MS = 10_000, READ_TICK_MS = 500, HTTP_MS = 10_000;
    /** The relay drops a message over 64 KiB (room.rs MAX_MSG_BYTES); we never send one over this. */
    public static final int SEND_MAX = 63 * 1024;
    /** The longest frame we take from the relay (a status is ~80 bytes; a viewer's hist-req can be bigger). */
    public static final int RECV_MAX = 64 * 1024;
    /** An HTTP answer to a room request: header and body caps. */
    public static final int HTTP_BODY_MAX = 16 * 1024;
    /** The envelope kinds and retain slots (live.js slotOf: kind + pack index; the view state is "data0"). */
    public static final String KIND = "gnss", PACK_ID = "gnss", SLOT_DATA = "data0", SLOT_HELLO = "hello";

    /** Live data for the viewers who have it open: at most one message a second, for LIVE_HOLD_MS after the last request
     *  (a viewer repeats it every 20 s), each within the engine's PLAIN_MAX. */
    public static final String KIND_LIVE = "live";
    public static final long LIVE_MS = 1_000, LIVE_HOLD_MS = 30_000;
    public static final int LIVE_BYTES = 40_000;
    public static final int LIVE_NONE = 0, LIVE_ON = 1, LIVE_OPEN = 2;

    /** A viewer's request for Live data, on BatRay's log-req (the relay forwards a nonce of at most 32 letters and
     *  digits, room.rs): "live0" when it opens the page (the newest lines again), "live" while it stays open. */
    public static int live_ask(String text) {
        try {
            final JSONObject o = new JSONObject(text);
            if (!"log-req".equals(o.optString("type")))
                return LIVE_NONE;
            final String n = o.optString("nonce");
            return n.equals("live0") ? LIVE_OPEN : n.equals("live") ? LIVE_ON : LIVE_NONE;
        } catch (JSONException e) {
            return LIVE_NONE;
        }
    }

    /** The relay's id of the viewer who asked ("" = not said, or not one: then everybody gets it). */
    public static String asker_of(String text) {
        try {
            final String f = new JSONObject(text).optString("from");
            return ASKER.matcher(f).matches() ? f : "";
        } catch (JSONException e) {
            return "";
        }
    }

    static final Pattern ASKER = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    static final int ASKERS_MAX = 32;

    public static void live_asked(java.util.Map<String, Long> to, String asker, long now) {
        if (to.containsKey(asker) || to.size() < ASKERS_MAX)
            to.put(asker, now + LIVE_HOLD_MS);
    }

    /** The one viewer who asked, or null when it is for all. */
    public static @Nullable String live_only(java.util.Map<String, Long> to) {
        final String one = to.size() == 1 ? to.keySet().iterator().next() : "";
        return one.isEmpty() ? null : one;
    }

    /** Whether anyone has Live data open; the ones whose request ran out are forgotten. */
    public static boolean live_wanted(java.util.Map<String, Long> to, long now) {
        to.values().removeIf(until -> now >= until);
        return !to.isEmpty();
    }

    /** "last" of the engine's live rows; 0 when there is none. */
    public static long live_last_of(@Nullable String rows) {
        try {
            return rows == null ? 0 : new JSONObject(rows).optLong("last", 0);
        } catch (JSONException e) {
            return 0;
        }
    }

    /** The share name as typed: trimmed, control characters out, at most NAME_MAX; the default when empty. */
    public static String clean_name(@Nullable String s) {
        if (s == null)
            return NAME_DEFAULT;
        final String t = s.replaceAll("[\\x00-\\x1f\\x7f-\\x9f\\u2028\\u2029]", " ").trim();
        if (t.isEmpty())
            return NAME_DEFAULT;
        return t.codePointCount(0, t.length()) <= NAME_MAX ? t : t.substring(0, t.offsetByCodePoints(0, NAME_MAX)).trim();
    }

    /** The wait before reconnect try n (1 = the first after a failure). */
    public static long retry_ms(int n) {
        long ms = RETRY_MIN_MS;
        for (int i = 1; i < n && ms < RETRY_MAX_MS; i++)
            ms *= 2;
        return Math.min(ms, RETRY_MAX_MS);
    }

    /** The failure count after a socket ended: one that held STEADY_MS starts the backoff again. */
    public static int fails_after(int fails, long up_ms) {
        return up_ms >= STEADY_MS ? 1 : fails + 1;
    }

    /** Whether the view state goes out now. last_ms < 0 = never sent on this socket. */
    public static boolean data_due(long now, long last_ms, boolean changed, int viewers) {
        if (last_ms < 0)
            return true;
        if (now - last_ms >= DATA_IDLE_MS)
            return true; // the relay keeps the newest for a viewer who opens later; a viewer's FRESH_MS (15 s) sees us
        return viewers > 0 && changed && now - last_ms >= DATA_MS;
    }

    /** A DEMO shown on this phone only (connect_reach.demo_session "local") is not shared either. */
    public static boolean shares_session(String demo_session) {
        return !demo_session.equals("local");
    }

    public static boolean hello_due(long now, long last_ms) {
        return last_ms < 0 || now - last_ms >= HELLO_MS;
    }

    public static final int SOCK_WAIT = 0, SOCK_PING = 1, SOCK_DEAD = 2;

    /** live-logic.js sigDecision. */
    public static int sock_step(long now, long last_msg_ms, long last_ping_ms) {
        if (now - last_msg_ms >= DEAD_MS)
            return SOCK_DEAD;
        if (now - last_ping_ms >= PING_MS)
            return SOCK_PING;
        return SOCK_WAIT;
    }

    /** What GET /room/<id> tells about a saved room, exactly as live.js Publisher.start: an OK answer (2xx) keeps
     *  it, no answer keeps it (the relay remembers rooms), any other answer (404, 429, 500 ...) makes a new room.
     *  status < 0 = no answer. */
    public static boolean room_reuse(int status) {
        return status < 0 || (status >= 200 && status <= 299);
    }

    static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{22}");

    public static boolean valid_id(@Nullable String s) {
        return s != null && ID.matcher(s).matches();
    }

    /** {room, pub} of POST /room's answer, or null. */
    public static String @Nullable [] room_of(String body) {
        try {
            final JSONObject o = new JSONObject(body);
            final String room = o.optString("room", ""), pub = o.optString("pub", "");
            return valid_id(room) && valid_id(pub) ? new String[]{room, pub} : null;
        } catch (JSONException e) {
            return null;
        }
    }

    /** A message from the relay: the viewer count of a status, -1 for anything else (pong, a viewer's request). */
    public static int viewers_of(String text) {
        try {
            final JSONObject o = new JSONObject(text);
            if (!"status".equals(o.optString("type")))
                return -1;
            final int v = o.optInt("viewers", -1);
            return v >= 0 ? v : -1;
        } catch (JSONException e) {
            return -1;
        }
    }

    /** Keys of the view state's params never shared: hosts, accounts, file names, addresses (privacy, section 5;
     *  the viewer sees the screen, never the settings behind it). */
    static final Pattern PRIVATE_KEY = Pattern.compile("(?i).*(ntrip|caster|mount|host|user|pass|token|secret|key|addr|path|file|uri|url|serial_).*");

    public static boolean private_key(String k) {
        return PRIVATE_KEY.matcher(k).matches();
    }

    /**
     * The params the app's screen shows (the viewer runs the app's own screen, clearevo_online_tools public/btgnss/app):
     * the glance tiles and Position, then Receiver details, its Qstarz form and Sent to Android (panels/connect-logic.js
     * DETAIL_ROWS, QSTARZ_ROWS, SENT_ROWS; panels/test/viewer_logic.test.mjs compares the lists). Nothing else of the
     * params leaves the phone.
     */
    public static final java.util.List<String> VIEW_PARAMS = java.util.List.of(
            "lat", "lon", "speed_kmh", "speed_mph", "speed_m_s", "mock_location_gnss_bearing", "mock_location_set_accuracy", "n_sats",
            "ANY_alt", "ANY_ellipsoidal_height", "ANY_geoidal_height", "ANY_rmc_ts", "ANY_status", "ANY_fix_quality", "fix_quality",
            "ANY_pdop", "hdop", "vdop", "accuracy_h_m", "accuracy_v_m", "accuracy_3d_m", "accuracy_h_src", "accuracy_v_src",
            "gnss_week_rollover",
            "GA_n_sats_used", "GP_n_sats_used", "GL_n_sats_used", "GB_n_sats_used", "GQ_n_sats_used",
            "UBX_POSITION_navStat", "UBX_POSITION_hAcc", "UBX_POSITION_vAcc", "gst_rms", "gst_lat_sd", "gst_lon_sd", "gst_alt_sd",
            "diff_age_s", "diff_station", "rx_rate_hz", "rx_bytes_per_s", "rx_battery_pct", "rx_pkts", "rx_bad",
            "rx_model", "rx_fw", "rx_hw", "rx_protver",
            "time", "fix_status_matched", "float_speed_kmh", "float_height_m", "heading_degrees", "g_sensor_x", "g_sensor_y",
            "g_sensor_z", "max_snr", "satellite_count_view", "satellite_count_used", "fix_quality_matched", "battery_percent",
            "mock_location_system_ts", "mock_location_gnss_ts", "mock_location_timestamp_use_system_time", "mock_location_base_ts",
            "mock_location_base_lat", "mock_location_base_lon", "mock_location_base_alt", "mock_timestamp_offset_secs",
            "mock_lat_offset_meters", "mock_lon_offset_meters", "mock_alt_offset_meters", "mock_location_set_ts",
            "mock_location_set_lat", "mock_location_set_lon", "mock_location_set_vaccuracy", "mock_location_set_alt",
            "mock_location_set_bearing", "alt_type", "mock_antenna_height_m", "mock_held", "mock_hold_kmh", "ALL_GGA_count", "ALL_RMC_count");
    /** The satellite fields the screen draws, at most SATS_MAX satellites, SIGS_MAX signals each. */
    static final java.util.List<String> SAT_KEYS = java.util.List.of("sys", "prn", "el", "az", "used", "cn0", "sigs");
    public static final int SATS_MAX = 160, SIGS_MAX = 8;
    /** One shared text (a param, a name) at most: a receiver's own text cannot make a state too big to send. */
    static final int TEXT_MAX = 200;
    static final java.util.List<String> TOP_KEYS = java.util.List.of("send", "mock_line", "position_live", "held_kmh", "track");
    static final java.util.List<String> TRIP_KEYS = java.util.List.of("distance_m", "session_ms", "moving_ms", "avg_moving_speed", "max_speed",
            "ascent_m", "descent_m");

    /** The view state alone, without the session beside it. */
    public static @Nullable String view_for_share(@Nullable String view_json) {
        return view_for_share(view_json, null);
    }

    /**
     * The view state as shared: only what the screen draws (review P46-O-b: the whole state with a full params map could
     * pass the engine's PLAIN_MAX and be dropped while the page said "Sharing live"). The antenna's own position, the
     * recording, corrections and output state stay on the phone (a key PRIVATE_KEY names never goes, whatever the list
     * says). extra: extra_json, put in as "x". Null for one that is not a view state (an empty or broken answer from the
     * engine is not sent).
     */
    public static @Nullable String view_for_share(@Nullable String view_json, @Nullable JSONObject extra) {
        if (view_json == null)
            return null;
        try {
            final JSONObject v = new JSONObject(view_json);
            if (v.optInt("view_v", -1) < 1)
                return null;
            final JSONObject o = new JSONObject();
            o.put("view_v", v.get("view_v"));
            copy(v, o, TOP_KEYS);
            final JSONObject pos = v.optJSONObject("pos");
            if (pos != null)
                o.put("pos", copy(pos, new JSONObject(), java.util.List.of("marker", "by_sys")));
            final JSONObject trip = v.optJSONObject("trip");
            if (trip != null)
                o.put("trip", copy(trip, new JSONObject(), TRIP_KEYS));
            final JSONObject sats = v.optJSONObject("sats");
            if (sats != null)
                o.put("sats", sats_for_share(sats));
            final JSONObject p = v.optJSONObject("params");
            if (p != null) {
                final JSONObject q = new JSONObject();
                for (String k : VIEW_PARAMS)
                    if (p.has(k) && !private_key(k))
                        q.put(k, short_text(p.get(k)));
                o.put("params", q);
            }
            if (extra != null)
                o.put("x", extra);
            return o.toString();
        } catch (JSONException e) {
            return null;
        }
    }

    static JSONObject copy(JSONObject from, JSONObject to, java.util.List<String> keys) throws JSONException {
        for (String k : keys)
            if (from.has(k))
                to.put(k, from.get(k));
        return to;
    }

    static Object short_text(Object v) {
        return v instanceof String t && t.length() > TEXT_MAX ? t.substring(0, TEXT_MAX) : v;
    }

    static JSONObject sats_for_share(JSONObject sats) throws JSONException {
        final JSONObject o = copy(sats, new JSONObject(), java.util.List.of("stale", "no_gsv", "used_prns"));
        final JSONArray list = sats.optJSONArray("list");
        if (list == null)
            return o;
        final JSONArray out = new JSONArray();
        for (int i = 0; i < list.length() && out.length() < SATS_MAX; i++) {
            final JSONObject e = list.optJSONObject(i);
            if (e == null)
                continue;
            final JSONObject t = copy(e, new JSONObject(), SAT_KEYS);
            if (t.opt("sigs") instanceof JSONArray a && a.length() > SIGS_MAX) {
                final JSONArray cut = new JSONArray();
                for (int j = 0; j < SIGS_MAX; j++)
                    cut.put(a.get(j));
                t.put("sigs", cut);
            }
            out.put(t);
        }
        return o.put("list", out);
    }

    /** What the session is doing beside the view state: the shell reads it from the service. */
    public static final class session {
        String link = "idle"; // web_logic.link_state
        String label = ""; // the receiver's name
        String source = "bt";
        String demo = ""; // connect_reach.demo_session
        int reconnect_secs = 15;
        boolean recording; // whether, never which files
        @Nullable Object mock; // session_info's "mock"
        @Nullable Object alarms; // alarm_shell.status's "active"
        boolean silenced;
        @Nullable Object look; // the phone's units and theme: LOOK_KEYS
    }

    static final java.util.List<String> LOOK_KEYS = java.util.List.of("len_unit", "speed_unit", "coord_format", "time_ref", "app_theme");

    /** trip-logic.js MPH_COUNTRIES (viewer_logic.test.mjs compares). */
    static final java.util.Set<String> MPH_COUNTRIES = java.util.Set.of("US", "GB", "LR", "MM", "PR", "VI", "GU", "AS", "MP", "BS", "BZ", "AG", "DM",
            "GD", "KN", "LC", "VC", "VG", "KY", "FK", "SH", "WS");

    /** "Automatic" is by the phone's region: decided here, so the region itself is not shared. */
    static String speed_unit_of(@Nullable String pref, String country) {
        if (pref != null && (pref.equals("kmh") || pref.equals("mph") || pref.equals("knots")))
            return pref;
        return MPH_COUNTRIES.contains(country.toUpperCase(java.util.Locale.ROOT)) ? "mph" : "kmh";
    }

    /** A write that stands while the relay has said nothing for DEAD_MS: the path is dead (it is pinged every 10 s). */
    static boolean write_stuck(long write_ms, long silent_ms) {
        return write_ms >= 5000 && silent_ms >= DEAD_MS;
    }

    /** The receiver as the viewer sees it: its Bluetooth or USB name; a network address or a device path stays here. */
    static String shared_name(String source, String label) {
        return switch (source) {
            case "bt", "usb" -> label.substring(0, Math.min(label.length(), 80));
            case "tcp" -> "Network receiver";
            case "serial" -> "Serial port";
            default -> "";
        };
    }

    /** The "x" of a shared view state (panels/viewer-logic.js reads it). */
    public static JSONObject extra_json(session s) {
        final JSONObject o = new JSONObject();
        try {
            o.put("link", s.link).put("source", s.source).put("name", shared_name(s.source, s.label))
                    .put("reconnect_secs", s.reconnect_secs).put("recording", s.recording).put("silenced", s.silenced);
            if (!s.demo.isEmpty())
                o.put("demo", s.demo);
            // wrap: Android's org.json writes a raw Map or List as quoted text
            if (s.mock != null)
                o.put("mock", JSONObject.wrap(s.mock));
            if (s.alarms != null)
                o.put("alarms", JSONObject.wrap(s.alarms));
            if (s.look instanceof java.util.Map<?, ?> m) {
                final JSONObject l = new JSONObject();
                for (String k : LOOK_KEYS)
                    if (m.get(k) instanceof String v)
                        l.put(k, short_text(v));
                o.put("look", l);
            }
        } catch (JSONException e) {
            // plain values always go into a JSONObject
        }
        return o;
    }

    /** The path of this session for a viewer who just opened (not kept by the relay): at most TRACK_MAX points, thinned
     *  evenly, a segment's start never lost; every TRACK_MS again while someone watches. */
    public static final int TRACK_MAX = 900;
    public static final long TRACK_MS = 60_000;
    public static final String KIND_TRACK = "track";

    /** rows_json: NativeParser.view_rows(1, -1): {"rows": [[lat, lon, ms, new_segment], ...]}. Null = nothing to send. */
    public static @Nullable String track_for_share(@Nullable String rows_json) {
        if (rows_json == null)
            return null;
        try {
            final JSONArray rows = new JSONObject(rows_json).optJSONArray("rows");
            if (rows == null || rows.length() == 0)
                return null;
            final int n = rows.length(), step = (n + TRACK_MAX - 1) / TRACK_MAX;
            final JSONArray out = new JSONArray();
            boolean seg = false;
            for (int i = 0; i < n; i++) {
                final JSONArray r = rows.getJSONArray(i);
                seg |= r.optBoolean(3, false);
                if ((n - 1 - i) % step != 0) // counted from the end: the newest point is always there
                    continue;
                out.put(new JSONArray().put(round6(r.getDouble(0))).put(round6(r.getDouble(1))).put(r.getLong(2)).put(seg));
                seg = false;
            }
            return out.toString();
        } catch (JSONException e) {
            return null;
        }
    }

    /** Each state carries the path of its last seconds: updates are not in step with the points, so with the newest one alone
     *  a point between two updates (or in a lost one) was missing on the viewer's map until the next whole path. */
    public static final long TAIL_MS = 10_000;
    public static final int TAIL_MAX = 30;

    /** The time after which the state's path tail starts, or -1 when it has no path. */
    public static long tail_after(@Nullable String view_json) {
        if (view_json == null)
            return -1;
        try {
            final JSONObject t = new JSONObject(view_json).optJSONObject("track");
            final JSONArray last = t == null ? null : t.optJSONArray("last");
            return last == null || last.length() < 3 ? -1 : Math.max(0, last.getLong(2) - TAIL_MS);
        } catch (JSONException e) {
            return -1;
        }
    }

    /** The shared state with its path's tail put in ("track": {..., "tail": [[lat, lon, ms, new_segment], ...]}): the
     *  points up to the state's own newest. The state as it was when there is none. */
    public static @Nullable String with_tail(@Nullable String shared, @Nullable String rows_json) {
        if (shared == null || rows_json == null)
            return shared;
        try {
            final JSONArray rows = new JSONObject(rows_json).optJSONArray("rows");
            final JSONObject v = new JSONObject(shared), t = v.optJSONObject("track");
            final JSONArray last = t == null ? null : t.optJSONArray("last");
            if (rows == null || t == null || last == null || last.length() < 3)
                return shared;
            final JSONArray tail = new JSONArray();
            for (int i = Math.max(0, rows.length() - TAIL_MAX); i < rows.length(); i++)
                if (rows.getJSONArray(i).getLong(2) <= last.getLong(2)) // one that came since belongs to the next state
                    tail.put(rows.getJSONArray(i));
            if (tail.length() == 0)
                return shared;
            t.put("tail", tail);
            return v.toString();
        } catch (JSONException e) {
            return shared;
        }
    }

    static double round6(double v) {
        return Math.round(v * 1e6) / 1e6; // 0.1 m: a line on a map
    }

    public static boolean track_due(long now, long last_ms, int viewers) {
        return viewers > 0 && (last_ms < 0 || now - last_ms >= TRACK_MS);
    }

    /** The hello envelope's value (BatRay: {channel, version}; the app name instead of a version). */
    public static String hello_json(String name) {
        try {
            return new JSONObject().put("channel", name).put("app", "Bluetooth GNSS").toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    /** The page's answer to share_status. link only while a share runs (the page shows it; never the trace). */
    public static JSONObject status_json(String state, int viewers, long since_ms, int sent, int dropped,
                                         @Nullable String link, @Nullable String name, @Nullable String why, boolean consent) {
        final JSONObject o = new JSONObject();
        try {
            o.put("state", state).put("viewers", viewers).put("sent", sent).put("dropped", dropped).put("consent", consent);
            if (since_ms > 0)
                o.put("since", since_ms);
            if (link != null)
                o.put("link", link);
            if (name != null)
                o.put("name", name);
            if (why != null)
                o.put("why", why);
        } catch (JSONException e) {
            // plain values always go into a JSONObject
        }
        return o;
    }

    /** One trace line's worth of a failure: its class only (a message can name the host or the room). */
    public static String fail_text(Throwable t) {
        return t.getClass().getSimpleName().toLowerCase(Locale.ROOT);
    }
}
