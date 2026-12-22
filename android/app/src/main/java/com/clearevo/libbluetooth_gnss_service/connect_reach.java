package com.clearevo.libbluetooth_gnss_service;

import java.util.HashMap;
import java.util.Map;

// Connection reach (Dec 2026): reconnect interval and give-up count, "open an app after
// connecting", the DEMO source's labels and mock gate, the boot "tap to connect" notice, and a
// receiver found by a Bluetooth LE scan (not paired). Pure decisions; the service is the shell.
public final class connect_reach {

    private connect_reach() {
    }

    public static final String ARG_RECONNECT_SECS = "reconnect_interval_secs";
    public static final String ARG_RECONNECT_MAX = "reconnect_max_tries";
    public static final String ARG_OPEN_APP = "open_app";
    public static final String ARG_STARTED_BY = "started_by";
    public static final String STARTED_BY_BOOT = "boot";
    public static final String ARG_DEMO_URI = "demo_uri";
    public static final String ARG_DEMO_MOCK = "demo_mock";
    public static final String ARG_BT_LE = "bt_le";
    public static final String ARG_BT_NAME = "bt_name";
    public static final String ARG_USB_PORT = "usb_port";

    public static final int[] RECONNECT_SECS = {5, 15, 30, 60};
    public static final int DEFAULT_RECONNECT_SECS = 15;
    public static final int MAX_RECONNECT_TRIES = 1000; // 0 = never give up

    // one of the offered intervals; anything else (absent, Tasker typo) = the old fixed 15 s
    public static int reconnect_secs(Object v) {
        final long n = whole(v, DEFAULT_RECONNECT_SECS);
        for (int s : RECONNECT_SECS) {
            if (s == n)
                return s;
        }
        return DEFAULT_RECONNECT_SECS;
    }

    // 0..MAX_RECONNECT_TRIES; absent or bad = 0 (never give up, as before)
    public static int reconnect_max(Object v) {
        final long n = whole(v, 0);
        return n < 0 || n > MAX_RECONNECT_TRIES ? 0 : (int) n;
    }

    static long whole(Object v, long dflt) {
        if (v == null)
            return dflt;
        if (v instanceof Number) {
            final double d = ((Number) v).doubleValue();
            return d == Math.rint(d) ? (long) d : dflt;
        }
        try {
            return Long.parseLong(v.toString().trim());
        } catch (NumberFormatException e) {
            return dflt;
        }
    }

    // the try about to start is number <next> since the last link: past the limit, give up
    public static boolean give_up(int next, int max) {
        return max > 0 && next > max;
    }

    public static String reconnect_text(int secs) {
        return "Link lost. Trying again every " + secs + " seconds.";
    }

    public static String gave_up_text(int tries, String label) {
        return "Gave up after " + tries + (tries == 1 ? " try" : " tries") + " to reach " + label + ". Tap Connect to try again.";
    }

    // ---- open an app after connecting ----
    public static final int OPEN_NONE = 0;
    public static final int OPEN_NOW = 1;
    public static final int OPEN_NOTIFY = 2;

    // Once per session the person started, at its first link (not on auto-reconnect links).
    // Android 10+ lets an app start an activity only while it has a visible window: in front ->
    // open it, else a notification the person can tap (a tap may start an activity).
    public static int open_app_action(String pkg, boolean done, boolean app_in_front) {
        if (pkg == null || pkg.trim().isEmpty() || done)
            return OPEN_NONE;
        return app_in_front ? OPEN_NOW : OPEN_NOTIFY;
    }

    // what last_connect_dev.json keeps for Tasker / boot starts: not the person's "open an app"
    public static HashMap<String, Object> args_to_save(Map<String, Object> args) {
        final HashMap<String, Object> m = args == null ? new HashMap<>() : new HashMap<>(args);
        m.remove(ARG_OPEN_APP);
        m.remove(ARG_STARTED_BY);
        return m;
    }

    // ---- DEMO source ----
    public static final String DEMO_LABEL = "DEMO replay";

    public static boolean demo_may_mock(String source, boolean demo_mock) {
        return !bluetooth_gnss_service.SOURCE_DEMO.equals(source) || demo_mock;
    }

    // what the app labels the running session with: "" not a replay, "local" shown in the app
    // only, "sent" also sent to other apps (the app's own settings can differ from a session
    // the service started from the saved connection)
    public static String demo_session(String source, boolean demo_mock) {
        if (!bluetooth_gnss_service.SOURCE_DEMO.equals(source))
            return "";
        return demo_mock ? "sent" : "local";
    }

    // notification title once the link is up; send: "Send positions to Android"
    public static String connected_title(String source, boolean demo_mock, boolean send) {
        return demo_mock && !send && bluetooth_gnss_service.SOURCE_DEMO.equals(source) ? "DEMO - replaying a file" : connected_title(source, demo_mock);
    }

    public static String connected_title(String source, boolean demo_mock) {
        if (!bluetooth_gnss_service.SOURCE_DEMO.equals(source))
            return "Connected";
        return demo_mock ? "DEMO - replayed file sent to other apps" : "DEMO - replaying a file, nothing sent to other apps";
    }

    // ---- boot start refused (Android 14+ location FGS) ----
    public static boolean started_by_boot(Object v) {
        return v != null && STARTED_BY_BOOT.equals(v.toString());
    }

    // title, text of the refusal notification; a boot start offers a tap that connects
    public static String[] refusal_notice(boolean boot) {
        if (boot)
            return new String[] {"Tap to connect your receiver",
                    "Android did not let Bluetooth GNSS connect by itself after the restart. Tap here to connect."};
        return new String[] {"Bluetooth GNSS not connected",
                "Android did not allow the location service to start (app in the background, or location permission off) - open Bluetooth GNSS to connect"};
    }

    /** A Tasker broadcast on Android 12+: the app's screen may not open from it, a tapped notification may. */
    public static String[] broadcast_notice() {
        return new String[] {"Tap to connect your receiver",
                "Android does not let a broadcast start the app. In Tasker, set the intent's Target to Activity."};
    }

    // ---- Bluetooth LE receiver found by a scan ----
    // the name to use: the paired name when Android knows it, else the scanned one; "" = none
    public static String bt_name(String paired_name, boolean scanned_le, Object scanned_name) {
        if (paired_name != null && !paired_name.isEmpty())
            return paired_name;
        if (scanned_le && scanned_name != null)
            return scanned_name.toString().trim();
        return "";
    }
}
