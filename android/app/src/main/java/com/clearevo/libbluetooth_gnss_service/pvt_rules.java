package com.clearevo.libbluetooth_gnss_service;

import java.util.Locale;
import java.util.Map;

// Positions from binary frames (WP16, experimental), pure: the Rust parser gives a NAV-PVT, an
// HNR-PVT (WP20) or a RaceBox data message as `pvt_state` with the keys of an RMC's state (clearevo_engine pvt_fix.rs);
// this decides whether it is used. NMEA RMC wins while it arrives (a receiver that sends both
// keeps its NMEA position, as before); otherwise only with the experimental feature on.
public final class pvt_rules {
    private pvt_rules() {
    }

    public static final int USE = 0, NMEA_PRESENT = 1, OFF = 2;
    // an RMC within this long means the receiver sends NMEA: its position is the one used
    static final long RMC_WINS_NS = 3_000_000_000L;

    /** The experimental feature a binary position needs. */
    public static String feature(String parser_type) {
        return "racebox".equals(parser_type) ? experimental.RACEBOX : experimental.UBX_ONLY;
    }

    /** RaceBox units advertise as "RaceBox Mini ...", "RaceBox Micro ..." (the cited client matches the prefix). */
    public static boolean is_racebox_name(String name) {
        return name != null && name.trim().toLowerCase(Locale.ROOT).startsWith("racebox");
    }

    public static int decide(boolean allowed, long last_rmc_ns, long now_ns) {
        return decide(allowed, last_rmc_ns, now_ns, RMC_WINS_NS);
    }

    /** wins_ns: how long after an RMC the receiver still counts as sending NMEA (its own RMC interval, R30-B2). */
    public static int decide(boolean allowed, long last_rmc_ns, long now_ns, long wins_ns) {
        if (last_rmc_ns != 0 && now_ns - last_rmc_ns < wins_ns)
            return NMEA_PRESENT;
        return allowed ? USE : OFF;
    }

    /** The once-per-session trace line for a feature that is off: ids only. */
    public static String off_line(String feature) {
        return "position: the receiver sends " + (experimental.RACEBOX.equals(feature) ? "RaceBox" : "u-blox NAV-PVT / HNR-PVT")
                + " positions and no NMEA RMC, and the experimental feature " + feature + " is off: nothing is sent to Android";
    }

    /**
     * RaceBox battery byte (as the ESP32-RaceBox client reads RaceBox's protocol description):
     * Mini / Mini S = bit 7 charging, bits 0-6 percent; Micro = input voltage x 10. The frame does
     * not say which: the name does. Puts rx_battery_pct / rx_charging or rx_input_v, removes the raw byte.
     */
    public static void racebox_battery(Map<String, Object> state, String dev_name) {
        final Object raw = state.remove("racebox_battery_raw");
        if (!(raw instanceof Number))
            return;
        final int b = ((Number) raw).intValue() & 0xff;
        final String n = dev_name == null ? "" : dev_name.toLowerCase(Locale.ROOT);
        if (n.contains("micro")) {
            state.put("rx_input_v", b / 10.0);
        } else if (n.contains("mini")) {
            final int pct = b & 0x7f;
            if (pct <= 100) {
                state.put("rx_battery_pct", pct);
                state.put("rx_charging", (b & 0x80) != 0);
            }
        }
        // another name: the byte's meaning is unknown, nothing shown
    }
}
