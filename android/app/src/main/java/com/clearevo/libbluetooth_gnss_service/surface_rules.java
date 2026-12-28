package com.clearevo.libbluetooth_gnss_service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

// The Quick Settings tile and the home-screen widget (WP19), the pure half: what the session's
// state looks like there, what a tap does, and whether a change is worth a redraw. The shells
// (bluetooth_gnss.quick_tile, bluetooth_gnss.status_widget, surface_shell) only read and draw.
// Texts are English here and translated by ui_text.t where they are shown.
public final class surface_rules {
    private surface_rules() {
    }

    public static final int IDLE = 0;
    public static final int CONNECTING = 1; // also between auto-reconnect tries
    public static final int CONNECTED = 2;

    // android.service.quicksettings.Tile.STATE_* (kept here so the rules run on a plain JVM)
    public static final int TILE_UNAVAILABLE = 0;
    public static final int TILE_INACTIVE = 1;
    public static final int TILE_ACTIVE = 2;

    public static final String ACT_CONNECT = "connect"; // MainActivity's bluetooth.CONNECT, as Tasker
    public static final String ACT_DISCONNECT = "disconnect"; // the notification's Disconnect path
    public static final String ACT_OPEN = "open"; // only open the app (nothing to connect, or gated)

    public static final String TITLE = "Bluetooth GNSS";
    public static final String NO_DATA = "No data"; // the link is up and the receiver sends nothing
    static final int RECEIVER_MAX = 40; // a name or label longer than this is cut on the tile

    /** The session as the service sees it; receiver and fix are what its notification shows. */
    public static final class snap {
        public final int state;
        public final String receiver; // "" when not connected
        public final String fix; // fix type word (status_readouts.fix_label), null = none known

        public snap(int state, String receiver, String fix) {
            this.state = state;
            this.receiver = state == CONNECTED ? clean(receiver) : "";
            this.fix = state == CONNECTED ? fix : null;
        }

        public String key() {
            return state + "|" + receiver + "|" + (fix == null ? "" : fix);
        }
    }

    public static final snap NONE = new snap(IDLE, "", null);

    public static int state_of(boolean connected, boolean trying, boolean reconnecting) {
        if (connected)
            return CONNECTED;
        return trying || reconnecting ? CONNECTING : IDLE;
    }

    /** What a Connect from the tile would start, read from the saved connect settings. */
    public static final class last {
        public final boolean saved;
        // the experimental features the service's connect() would refuse without, in its order
        public final List<String> features;
        public final String feature; // the first of them, null = none

        public last(boolean saved, List<String> features) {
            this.saved = saved;
            this.features = features == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(features));
            this.feature = this.features.isEmpty() ? null : this.features.get(0);
        }
    }

    /**
     * The features a link to this receiver needs, as bluetooth_gnss_service.connect() refuses them:
     * the source's (USB, network, serial port), Bluetooth LE (asked for, a QSTARZ name, or a paired
     * LE-only device) and RaceBox (by name). Corrections from a USB radio, u-blox without NMEA and
     * the outputs never stop a link: the session starts and leaves them off.
     */
    public static List<String> link_needs(String source, boolean ble, String name, boolean le_type) {
        final List<String> out = new ArrayList<>();
        final String src = experimental.feature_of(source, false);
        if (src != null) {
            out.add(src);
            return out;
        }
        if (!bluetooth_gnss_service.SOURCE_BT.equals(source))
            return out;
        final String n = name == null ? "" : name;
        if (ble || le_type || n.startsWith("QSTARZ"))
            out.add(experimental.BLE);
        if (pvt_rules.is_racebox_name(n))
            out.add(experimental.RACEBOX);
        return out;
    }

    public static last last_of(Map<String, Object> args) {
        return last_of(args, null, false);
    }

    /**
     * null args (no file, unreadable) = nothing saved; an unknown source is not offered either.
     * paired_name / le_type: what Android says of the saved address (null / false when unknown);
     * the paired name wins over a scan name, as in the service.
     */
    public static last last_of(Map<String, Object> args, String paired_name, boolean le_type) {
        if (args == null || args.isEmpty())
            return new last(false, null);
        final String source;
        try {
            source = bluetooth_gnss_service.parse_source(args.get(bluetooth_gnss_service.BT_ARG_SOURCE));
        } catch (IllegalArgumentException e) {
            return new last(false, null);
        }
        if (bluetooth_gnss_service.SOURCE_BT.equals(source)) {
            final Object a = args.get(bluetooth_gnss_service.BT_ARG_BDADDR);
            if (!(a instanceof String) || ((String) a).trim().isEmpty())
                return new last(false, null);
        }
        final Object le = args.get(connect_reach.ARG_BT_LE);
        final boolean ble = Boolean.TRUE.equals(le) || "true".equals(le);
        final Object scan = args.get(connect_reach.ARG_BT_NAME);
        final String name = paired_name != null ? paired_name : scan instanceof String ? (String) scan : null;
        return new last(true, link_needs(source, ble, name, le_type));
    }

    /** All of the features this link needs are allowed (allowed: experimental_store.allows per id). */
    public static boolean all_allowed(last l, java.util.function.Predicate<String> allowed) {
        if (l == null)
            return true;
        for (String f : l.features)
            if (!allowed.test(f))
                return false;
        return true;
    }

    /** One drawing of the tile or widget: state, title, second line and what a tap does. */
    public static final class view {
        public final int tile_state;
        public final String label; // English, translated where shown
        public final String who; // the receiver's name as the notification shows it, never translated; "" = none
        public final String text; // English, translated where shown; null = only the name
        public final String action;

        view(int tile_state, String who, String text, String action) {
            this.tile_state = tile_state;
            this.label = TITLE;
            this.who = who;
            this.text = text;
            this.action = action;
        }
    }

    /**
     * exp_allowed: whether every experimental switch the last receiver needs is on (all_allowed;
     * ignored when it needs none). A gated receiver is never connected from here: the tap opens the app.
     */
    public static view view_of(snap s, last l, boolean exp_allowed) {
        if (s == null)
            s = NONE;
        if (s.state == CONNECTED) {
            if (s.receiver.isEmpty())
                return new view(TILE_ACTIVE, "", s.fix == null ? "Connected" : s.fix, ACT_DISCONNECT);
            return new view(TILE_ACTIVE, s.receiver, s.fix, ACT_DISCONNECT);
        }
        if (s.state == CONNECTING)
            return new view(TILE_ACTIVE, "", "Connecting...", ACT_DISCONNECT);
        if (l == null || !l.saved)
            return new view(TILE_INACTIVE, "", "Choose a receiver in the app", ACT_OPEN);
        if (!l.features.isEmpty() && !exp_allowed)
            return new view(TILE_INACTIVE, "", "Needs an experimental feature", ACT_OPEN);
        return new view(TILE_INACTIVE, "", "Not connected", ACT_CONNECT);
    }

    /** The second line in the chosen language: "<name> - <fix word>", the name as it is. */
    public static String shown(view v) {
        final String t = v.text == null ? "" : ui_text.t(v.text);
        if (v.who.isEmpty())
            return t;
        return t.isEmpty() ? v.who : v.who + " - " + t;
    }

    /** Everything one drawing shows and does: two views with one key need no redraw. */
    public static String view_key(view v) {
        return v == null ? "" : ui_text.lang() + "|" + v.tile_state + "|" + v.who + "|" + (v.text == null ? "" : v.text) + "|" + v.action;
    }

    /** Redraw only when what is shown changes (a 10 Hz fix must not redraw anything). */
    public static boolean changed(String last_key, snap s) {
        return !Objects.equals(last_key, (s == null ? NONE : s).key());
    }

    /** Every English text view_of can show besides a receiver name and a fix word. */
    public static String[] texts() {
        return new String[]{"Connected", "Connecting...", "Choose a receiver in the app", "Needs an experimental feature", "Not connected",
                NO_DATA};
    }

    static String clean(String r) {
        if (r == null)
            return "";
        final String t = r.replaceAll("[\\p{Cntrl}]", " ").trim();
        return t.length() > RECEIVER_MAX ? t.substring(0, RECEIVER_MAX) : t;
    }
}
