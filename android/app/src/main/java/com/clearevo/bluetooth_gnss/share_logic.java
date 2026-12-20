package com.clearevo.bluetooth_gnss;

import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.util.Iterator;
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

    /** What GET /room/<id> tells about a saved room (live.js Publisher.start): reuse on 200 and on no answer (the
     *  relay remembers rooms; only a 404 says it is gone), a new room on 404. status < 0 = no answer. */
    public static boolean room_reuse(int status) {
        return status != 404 && status != 400;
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

    /** The view state as shared: the same JSON without the params PRIVATE_KEY names. Null for one that is not a
     *  view state (an empty or broken answer from the engine is not sent). */
    public static @Nullable String view_for_share(@Nullable String view_json) {
        if (view_json == null)
            return null;
        try {
            final JSONObject v = new JSONObject(view_json);
            if (v.optInt("view_v", -1) < 1)
                return null;
            final JSONObject p = v.optJSONObject("params");
            if (p != null) {
                final java.util.List<String> drop = new java.util.ArrayList<>();
                for (Iterator<String> it = p.keys(); it.hasNext(); ) {
                    final String k = it.next();
                    if (private_key(k))
                        drop.add(k);
                }
                if (drop.isEmpty())
                    return view_json; // as the engine wrote it (org.json would rewrite 5.0 as 5)
                for (String k : drop)
                    p.remove(k);
            }
            return v.toString();
        } catch (JSONException e) {
            return null;
        }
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
