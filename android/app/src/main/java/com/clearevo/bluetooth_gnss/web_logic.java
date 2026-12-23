package com.clearevo.bluetooth_gnss;

import org.jspecify.annotations.Nullable;

// The web screen's decisions (MainActivity, batray_merge phases 4 and 8), pure: no Android, clock or IO.
public final class web_logic {
    private web_logic() {
    }

    /** At most this many view states a second reach the page (the screen redraws no faster). */
    public static final long MIN_GAP_NS = 50_000_000L;

    /** A new view state goes to the page: the view moved, the page is up, and the last one is old enough. */
    public static boolean send_due(long version, long sent_version, long now_ns, long sent_ns, boolean ready, boolean visible) {
        return ready && visible && version != sent_version && (sent_ns == 0 || now_ns - sent_ns >= MIN_GAP_NS);
    }

    /** The link as the page shows it: "connected", "connecting", "reconnecting" or "idle". */
    public static String link_state(boolean service, boolean connected, boolean trying, boolean reconnecting) {
        if (!service)
            return "idle";
        if (connected)
            return "connected";
        if (reconnecting)
            return "reconnecting";
        return trying ? "connecting" : "idle";
    }

    /** The page's commands; anything else is ignored. */
    public static final java.util.Set<String> COMMANDS = java.util.Set.of("ready", "connect", "disconnect", "back_done",
            "loop_error", "offline_get", "offline_cancel", "offline_delete", "call", "listen");

    public static String command_of(String k) {
        return k != null && COMMANDS.contains(k) ? k : "";
    }

    static final java.util.regex.Pattern LOOP_NAME = java.util.regex.Pattern.compile("[a-z_]{1,32}");
    static final java.util.regex.Pattern URL = java.util.regex.Pattern.compile("(?i)\\b(?:https?|wss?|ntrip|ftp|blob|data)://[^\\s\"'<>]*");

    /** A page loop's name as logged: its own if plain, else "other" (the page is not trusted with the trace). */
    public static String loop_name(@org.jspecify.annotations.Nullable String loop) {
        return loop != null && LOOP_NAME.matcher(loop).matches() ? loop : "other";
    }

    /**
     * A page loop's error as logged (P46-O2): every address cut out (a map error can carry a tile's z/x/y, which is
     * a position), one line, at most 120 characters. Log.scrub runs on top when it is written.
     */
    public static String loop_error_text(@org.jspecify.annotations.Nullable String error) {
        final String one = URL.matcher(error == null ? "" : error).replaceAll("<url>").replaceAll("[\\r\\n\\t]+", " ").trim();
        return one.length() > 120 ? one.substring(0, 120) : one;
    }

    /**
     * Android's Back closes the screen at once (instead of asking the page) while the page is not up, or
     * when the page left an earlier Back unanswered for wait_ns: a page that hangs never traps the person.
     */
    public static boolean back_leaves(boolean page_ready, long asked_ns, long now_ns, long wait_ns) {
        return !page_ready || (asked_ns != 0 && now_ns - asked_ns >= wait_ns);
    }

    // ---- the bridge to app_calls (docs/web_bridge.md)

    /** The web screen's own methods (its settings store); every other name goes to app_calls.handle. */
    public static final String PREFS_ALL = "prefs_all";
    public static final String PREFS_SET = "prefs_set";

    /** The event streams a page can listen to. */
    public static final java.util.Set<String> CHANNELS = java.util.Set.of("engine", "settings", "compass");

    /** A call message larger than this is refused (a u-center file is at most 256 KB, base64 4/3 of it). */
    public static final int CALL_MAX_CHARS = 4 * 1024 * 1024;
    static final java.util.regex.Pattern METHOD = java.util.regex.Pattern.compile("[A-Za-z0-9_]{1,64}");

    public static String channel_of(@org.jspecify.annotations.Nullable Object c) {
        return c instanceof String s && CHANNELS.contains(s) ? s : "";
    }

    /** Engine events go out at most once per MIN_GAP_NS (the newest one waiting wins). */
    public static boolean event_due(long now_ns, long sent_ns) {
        return sent_ns == 0 || now_ns - sent_ns >= MIN_GAP_NS;
    }

    /** One call from the page: {"k":"call","id":<int>,"method":"...","args":<json or null>}. */
    public static final class call_msg {
        public final int id;
        public final String method;
        public final @org.jspecify.annotations.Nullable Object args;
        /** Why it is refused ("" = taken): bad_json, bad_id, bad_method, too_big. */
        public final String error;

        call_msg(int id, String method, @org.jspecify.annotations.Nullable Object args, String error) {
            this.id = id;
            this.method = method;
            this.args = args;
            this.error = error;
        }
    }

    /** NO_ID: the page gave no usable id, so no answer can name the call. */
    public static final int NO_ID = Integer.MIN_VALUE;

    public static call_msg call_of(String raw) {
        if (raw.length() > CALL_MAX_CHARS)
            return new call_msg(NO_ID, "", null, "too_big");
        final Object o;
        try {
            o = com.clearevo.libbluetooth_gnss_service.json_value.parse(raw);
        } catch (IllegalArgumentException e) {
            return new call_msg(NO_ID, "", null, "bad_json");
        }
        if (!(o instanceof java.util.Map<?, ?> m))
            return new call_msg(NO_ID, "", null, "bad_json");
        if (!(m.get("id") instanceof Integer id) || id == NO_ID)
            return new call_msg(NO_ID, "", null, "bad_id");
        if (!(m.get("method") instanceof String method) || !METHOD.matcher(method).matches())
            return new call_msg(id, "", null, "bad_method");
        return new call_msg(id, method, m.get("args"), "");
    }

    /** {"k":"answer","id":N,"ok":true,"value":...}; a value with no JSON form is an error answer instead. */
    public static String answer_ok(int id, @org.jspecify.annotations.Nullable Object value) {
        final StringBuilder b = new StringBuilder("{\"k\":\"answer\",\"id\":").append(id).append(",\"ok\":true,\"value\":");
        try {
            com.clearevo.libbluetooth_gnss_service.json_value.write(b, value, 0);
        } catch (IllegalArgumentException e) {
            return answer_error(id, "encode_failed", e.getMessage());
        }
        return b.append('}').toString();
    }

    /** {"k":"answer","id":N,"ok":false,"code":"...","message":"..."}; not implemented is code "not_implemented". */
    public static String answer_error(int id, String code, @org.jspecify.annotations.Nullable String message) {
        final StringBuilder b = new StringBuilder("{\"k\":\"answer\",\"id\":").append(id).append(",\"ok\":false,\"code\":");
        com.clearevo.libbluetooth_gnss_service.json_value.quote(b, code);
        b.append(",\"message\":");
        com.clearevo.libbluetooth_gnss_service.json_value.quote(b, message == null ? "" : message);
        return b.append('}').toString();
    }

    public static final String NOT_IMPLEMENTED = "not_implemented";

    /** {"k":"event","channel":"...","data":...}; throws IllegalArgumentException for data with no JSON form. */
    public static String event(String channel, @org.jspecify.annotations.Nullable Object data) {
        final StringBuilder b = new StringBuilder("{\"k\":\"event\",\"channel\":");
        com.clearevo.libbluetooth_gnss_service.json_value.quote(b, channel);
        b.append(",\"data\":");
        com.clearevo.libbluetooth_gnss_service.json_value.write(b, data, 0);
        return b.append('}').toString();
    }

    /** An intent the activity was created with is the person's (or Tasker's) only on a fresh launch: not with a
     *  saved state, not when Android replays the task's base intent from Recents (FR1-O1). */
    public static boolean fresh_launch(boolean restored, int flags) {
        return !restored && (flags & android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0;
    }

    /** The bottom padding of the screen: the keyboard while it is up, else the navigation bar. */
    public static int bottom_inset(int bars, int ime) {
        return Math.max(Math.max(0, bars), Math.max(0, ime));
    }

    /** A track file another app hands us: content:// of another app only. A file:// path or our own provider would
     *  copy one of the app's private files (share.json, the settings with the caster password) into the layer cache. */
    public static boolean track_uri_ok(@org.jspecify.annotations.Nullable String scheme, @org.jspecify.annotations.Nullable String authority, String pkg) {
        if (scheme == null || !"content".equalsIgnoreCase(scheme) || authority == null || authority.isEmpty())
            return false;
        // ContentResolver strips a "userId@" prefix up to the last '@' (ContentProvider.getAuthorityWithoutUserId):
        // the provider it opens is what follows, so that is what is compared (FR2-O2, FR2-F5); another app's
        // provider behind a user id (a work-profile file the system hands over) stays allowed
        final String a = authority.substring(authority.lastIndexOf('@') + 1).toLowerCase(java.util.Locale.ROOT);
        if (a.isEmpty())
            return false;
        final String p = pkg.toLowerCase(java.util.Locale.ROOT);
        return !(a.equals(p) || a.startsWith(p + "."));
    }

    /**
     * The WebView package's version as written once in the trace (final 2 F3): its versionName cut to the
     * characters a version has (digits, letters, dot, dash, underscore, blank), at most 40; "unknown" without one.
     */
    public static String webview_version_text(@org.jspecify.annotations.Nullable String version_name) {
        final String v = version_name == null ? "" : version_name.replaceAll("[^0-9A-Za-z._ -]", "").trim();
        if (v.isEmpty())
            return "unknown";
        return v.length() > 40 ? v.substring(0, 40) : v;
    }

    // ---- no WebView (FR3-O1) and a renderer that keeps going (FR3-O2)

    /** What the screen shows instead of the page: nothing (the page is there or being made), the WebView could not
     *  be made, or the renderer went too often. */
    public static final int NO_WEB_NONE = 0, NO_WEB_MISSING = 1, NO_WEB_RENDERER = 2;

    /** At most REMAKES_MAX pages are made again after a lost renderer within REMAKE_WINDOW_NS (3 in 60 s, monotonic
     *  clock); past that the screen shows a message with Try again instead of a loop of WebViews made and lost. */
    public static final int REMAKES_MAX = 3;
    public static final long REMAKE_WINDOW_NS = 60_000_000_000L;

    /** Another page may be made now: fewer than REMAKES_MAX of the times in `remakes_ns` (0 = none) are inside the
     *  window before now. */
    public static boolean remake_due(long[] remakes_ns, long now_ns) {
        int n = 0;
        for (final long t : remakes_ns)
            if (t != 0 && now_ns - t < REMAKE_WINDOW_NS)
                n++;
        return n < REMAKES_MAX;
    }

    /** Notes a remake at now_ns in place of the oldest time kept. */
    public static void remake_note(long[] remakes_ns, long now_ns) {
        if (remakes_ns.length == 0)
            return;
        int oldest = 0;
        for (int i = 1; i < remakes_ns.length; i++)
            if (remakes_ns[i] < remakes_ns[oldest])
                oldest = i;
        remakes_ns[oldest] = now_ns;
    }

    /** Why the renderer went, as the trace says it (RenderProcessGoneDetail.didCrash). */
    public static String render_gone_kind(boolean crashed) {
        return crashed ? "crashed" : "killed by Android";
    }

    /** onStart makes the page again when there is none, except after a renderer that went too often: then only the
     *  person's Try again does (a hidden-shown cycle would be the loop the bound stops). A WebView that could not be
     *  made is tried again at every start (an update of Android System WebView may have finished). */
    public static boolean start_makes(boolean have_web, int no_web) {
        return !have_web && no_web != NO_WEB_RENDERER;
    }

    /** The English text of the screen's native message (ui_text translates it); "" for none. The missing-WebView
     *  words are the page's own (panels/index.html, a WebView too old). */
    public static String no_web_text(int no_web) {
        if (no_web == NO_WEB_MISSING)
            return NO_WEB_MISSING_TEXT;
        if (no_web == NO_WEB_RENDERER)
            return NO_WEB_RENDERER_TEXT;
        return "";
    }

    public static final String NO_WEB_MISSING_TEXT = "This screen needs a newer Android System WebView. Update it from the Play Store (Android System WebView or Chrome), then open the app again.";
    public static final String NO_WEB_RENDERER_TEXT = "The screen stopped several times in a minute. Tap Try again. If it keeps stopping, update Android System WebView from the Play Store.";
    public static final String TRY_AGAIN = "Try again";

    /** The page part of the web screen's address ("#/guide", "#/settings/look"), or "" for the main screen and for
     *  anything that is not one of our addresses. What follows a "?" is left out: it may name a file. */
    static String page_kept(@Nullable String url) {
        if (url == null)
            return "";
        final int at = url.indexOf('#');
        if (at < 0)
            return "";
        final String f = url.substring(at).split("\\?", 2)[0];
        return f.matches("#/[a-z0-9_]{1,40}(/[a-z0-9_]{1,40}){0,3}") ? f : "";
    }
}
