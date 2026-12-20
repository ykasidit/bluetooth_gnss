package com.clearevo.bluetooth_gnss;

// The web screen's decisions (batray_merge phase 4), pure: no Android, clock or IO.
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
    public static final java.util.Set<String> COMMANDS = java.util.Set.of("ready", "connect", "disconnect", "classic",
            "offline_get", "offline_cancel", "offline_delete", "call");

    public static String command_of(String k) {
        return k != null && COMMANDS.contains(k) ? k : "";
    }
}
