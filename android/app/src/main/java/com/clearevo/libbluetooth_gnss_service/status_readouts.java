package com.clearevo.libbluetooth_gnss_service;

import java.util.Map;

/**
 * Accuracy policy and status readouts for the service (pure: no Android, no clock read here).
 * The Rust parser emits the values (status_fields.rs, keys gst_*, UBX_POSITION_*, hdop/vdop);
 * the policy of which one is sent to Android lives here, where it can change without a native
 * rebuild.
 */
public final class status_readouts {
    private status_readouts() {
    }

    public static final String SRC_GST = "GST";
    public static final String SRC_PUBX = "u-blox PUBX";
    public static final String SRC_PVT = "u-blox NAV-PVT";
    public static final String SRC_HNR = "u-blox HNR-PVT";
    public static final String SRC_RACEBOX = "RaceBox";
    public static final String SRC_DOP = "HDOP x CEP";
    public static final String SRC_VDOP = "VDOP x CEP";

    /** Accuracy in metres and where it came from; NaN / null when nothing gives one. */
    public static final class accuracy {
        public final double h, v;
        public final String h_src, v_src;

        accuracy(double h, String h_src, double v, String v_src) {
            this.h = h;
            this.h_src = h_src;
            this.v = v;
            this.v_src = v_src;
        }
    }

    static double num(Map<String, Object> p, String key) {
        final Object v = p.get(key);
        if (v instanceof String) {
            try {
                return Double.parseDouble(((String) v).trim());
            } catch (NumberFormatException e) {
                return Double.NaN;
            }
        }
        return v instanceof Number ? ((Number) v).doubleValue() : Double.NaN;
    }

    static boolean usable(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v) && v > 0;
    }

    /**
     * The rule: the receiver's own error estimate first, then the DOP guess.
     * Horizontal: GST sqrt(lat_sd^2 + lon_sd^2) (DRMS, about the 63-68 % radius Android's
     * getAccuracy() means), else u-blox PUBX,00 hAcc, else HDOP x the receiver's CEP setting.
     * Vertical: GST alt_sd, else PUBX vAcc, else VDOP x CEP.
     * The parser removes gst_* 5 s (of the receiver's time) after the last GST, so a receiver
     * that stops sending GST falls back, as for PUBX below. 0 is "unknown", never "perfect".
     */
    public static accuracy pick(Map<String, Object> p, double cep) {
        double h = Double.NaN, v = Double.NaN;
        String hs = null, vs = null;
        final double la = num(p, "gst_lat_sd"), lo = num(p, "gst_lon_sd");
        if (usable(la) && usable(lo)) {
            h = Math.sqrt(la * la + lo * lo);
            hs = SRC_GST;
        } else if (usable(num(p, "UBX_POSITION_hAcc")) && pubx_fresh(p, "UBX_POSITION_hAcc")) {
            h = num(p, "UBX_POSITION_hAcc");
            hs = SRC_PUBX;
        } else if (usable(num(p, "pvt_hacc_m"))) {
            h = num(p, "pvt_hacc_m"); // a binary position's own estimate (pvt_fix.rs)
            hs = pvt_src(p);
        } else if (usable(num(p, "hdop") * cep)) {
            h = num(p, "hdop") * cep;
            hs = SRC_DOP;
        }
        if (usable(num(p, "gst_alt_sd"))) {
            v = num(p, "gst_alt_sd");
            vs = SRC_GST;
        } else if (usable(num(p, "UBX_POSITION_vAcc")) && pubx_fresh(p, "UBX_POSITION_vAcc")) {
            v = num(p, "UBX_POSITION_vAcc");
            vs = SRC_PUBX;
        } else if (usable(num(p, "pvt_vacc_m"))) {
            v = num(p, "pvt_vacc_m");
            vs = pvt_src(p);
        } else if (usable(num(p, "vdop") * cep)) {
            v = num(p, "vdop") * cep;
            vs = SRC_VDOP;
        }
        return new accuracy(h, hs, v, vs);
    }

    static final long PUBX_FRESH_MS = 5000; // as location_extras.FRESH_MS

    // The parser keeps a PUBX,00 value for the whole link; a receiver that stopped sending it
    // (switched off on the u-blox card) must fall back, not keep its last estimate. A value
    // without a time (Qstarz, no position time) is taken as before.
    static boolean pubx_fresh(Map<String, Object> p, String key) {
        final double ref = num(p, "lat_ts"), ts = num(p, key + "_ts");
        if (Double.isNaN(ref) || Double.isNaN(ts))
            return true;
        return Math.abs(ref - ts) <= PUBX_FRESH_MS || since_prev_rmc(p, ref, ts);
    }

    public static final String K_PREV_RMC = "rmc_prev_at_ms"; // nmea_parser.rs: when the previous RMC arrived
    public static final long EPOCH_MAX_MS = 31_000; // RMC further apart are not a fix interval (30 s and its jitter)

    /**
     * A value stamped `ts` arrived since the previous RMC, so at this RMC (`ref`) it is this or the
     * previous epoch's, as Rust `still_fresh` counts: a receiver that sends RMC first has its GGA
     * and PUBX,00 one whole interval old at each RMC (R30-B3: never fresh at one fix per 10 s).
     */
    static boolean since_prev_rmc(Map<String, Object> p, double ref, double ts) {
        final double prev = num(p, K_PREV_RMC);

        return !Double.isNaN(prev) && prev > 0 && prev < ref && ref - prev <= EPOCH_MAX_MS && ts >= prev && ts <= ref;
    }

    static String pvt_src(Map<String, Object> p) {
        final Object src = p.get("pvt_source");
        if ("RaceBox".equals(src))
            return SRC_RACEBOX;
        return "HNR-PVT".equals(src) ? SRC_HNR : SRC_PVT;
    }

    /** The UI's keys for an accuracy: values only when known, the source beside them. */
    public static void put_accuracy(accuracy a, Map<String, Object> out) {
        if (a == null)
            return;
        if (a.h_src != null) {
            out.put("accuracy_h_m", a.h);
            out.put("accuracy_h_src", a.h_src);
        }
        if (a.v_src != null) {
            out.put("accuracy_v_m", a.v);
            out.put("accuracy_v_src", a.v_src);
        }
        if (a.h_src != null && a.v_src != null)
            out.put("accuracy_3d_m", Math.sqrt(a.h * a.h + a.v * a.v));
    }

    /** GGA fix quality (number, or the Rust parser's nmea FixType name) as words; null if unknown. */
    public static String fix_label(Object q) {
        final String[] by_num = {"No fix", "Autonomous", "DGNSS", "PPS", "RTK fixed", "RTK float", "Dead reckoning", "Manual", "Simulation"};
        final Integer i = fix_num(q);
        return i != null && i >= 0 && i < by_num.length ? by_num[i] : null;
    }

    /** fix_label()'s word for quality 0. */
    public static boolean is_no_fix_label(String label) {
        return "No fix".equals(label);
    }

    /** The GGA quality number of a fix type (number, or the parser's FixType name); null if unknown. */
    public static Integer fix_num(Object q) {
        Integer i = null;
        if (q instanceof Number) {
            i = ((Number) q).intValue();
        } else if (q instanceof String) {
            final String s = ((String) q).trim().toLowerCase(java.util.Locale.ROOT);
            switch (s) {
                case "invalid": i = 0; break;
                case "gps": i = 1; break;
                case "dgps": i = 2; break;
                case "pps": i = 3; break;
                case "rtk": i = 4; break;
                case "floatrtk": i = 5; break;
                case "estimated": i = 6; break;
                case "manual": i = 7; break;
                case "simulation": i = 8; break;
                default:
                    try {
                        i = Integer.parseInt(s);
                    } catch (NumberFormatException e) {
                        return null;
                    }
            }
        }
        return i;
    }

    /** Notification text while sending: "RTK fixed - from NAME", or "From NAME" without a fix type. */
    public static final long NOTIF_NO_FIX_NS = 5_000_000_000L;

    // bad_ns: monotonic time of the first epoch without a usable fix, 0 = none
    public static boolean no_fix_held(long bad_ns, long now_ns) {
        return bad_ns != 0 && now_ns - bad_ns >= NOTIF_NO_FIX_NS;
    }

    public static String notif_title(boolean no_fix) {
        return no_fix ? "No fix - no location sent to your apps" : "Sending location to your apps";
    }

    // silent: the link is up but the receiver sends nothing (the watch loop's stop)
    public static String notif_title(boolean no_fix, boolean silent) {
        return silent ? "No data from the receiver - no location sent to your apps" : notif_title(no_fix);
    }

    public static String notif_text(String fix, String dev) {
        return fix == null ? "From " + dev : fix + " - from " + dev;
    }

    /** Arrival times and the byte count at each fix, over a short window: update rate and data rate. */
    public static final long RATE_WINDOW_NS = 5_000_000_000L;
    /** At most this many fixes in the window (20 Hz x 5 s = 100). */
    public static final int RATE_MAX = 128;

    public static final class rates {
        final long[] t = new long[RATE_MAX];
        final long[] b = new long[RATE_MAX];
        int head, n; // head = next slot
    }

    public static void rate_add(rates r, long now_ns, long bytes) {
        r.t[r.head] = now_ns;
        r.b[r.head] = bytes;
        r.head = (r.head + 1) % RATE_MAX;
        if (r.n < RATE_MAX)
            r.n++;
    }

    /** The longest gap between two fixes still taken as a receiver's interval (as the stall watch's rhythm). */
    public static final long RATE_SLOW_NS = 30_000_000_000L;

    /**
     * Index of the oldest sample still inside the window ending at the newest; -1 if none.
     * A receiver slower than the window (a fix every 5 s or more) is measured over its last
     * interval: it had no rate, or one that came and went with the arrival jitter.
     */
    static int oldest_in_window(rates r) {
        if (r.n < 2)
            return -1;
        final int newest = (r.head - 1 + RATE_MAX) % RATE_MAX;
        int k = -1;
        for (int j = 1; j < r.n; j++) {
            final int i = (newest - j + RATE_MAX) % RATE_MAX;
            if (r.t[newest] - r.t[i] > RATE_WINDOW_NS)
                break;
            k = i;
        }
        if (k < 0) {
            final int prev = (newest - 1 + RATE_MAX) % RATE_MAX;
            if (r.t[newest] - r.t[prev] <= RATE_SLOW_NS)
                k = prev;
        }
        return k;
    }

    /** Fixes per second over the window; NaN with under two fixes in it. */
    public static double rate_hz(rates r) {
        final int o = oldest_in_window(r);
        if (o < 0)
            return Double.NaN;
        final int newest = (r.head - 1 + RATE_MAX) % RATE_MAX;
        final long dt = r.t[newest] - r.t[o];
        final int count = (newest - o + RATE_MAX) % RATE_MAX; // intervals
        return dt <= 0 ? Double.NaN : count * 1e9 / dt;
    }

    /** Receiver bytes per second over the window; NaN when unknown (or the counter went back). */
    public static double rate_bps(rates r) {
        final int o = oldest_in_window(r);
        if (o < 0)
            return Double.NaN;
        final int newest = (r.head - 1 + RATE_MAX) % RATE_MAX;
        final long dt = r.t[newest] - r.t[o];
        final long db = r.b[newest] - r.b[o];
        return dt <= 0 || db < 0 ? Double.NaN : db * 1e9 / dt;
    }

    /** rx_rate_hz / rx_bytes_per_s for the UI, only when known. */
    public static void put_rates(rates r, Map<String, Object> out) {
        final double hz = rate_hz(r), bps = rate_bps(r);
        if (!Double.isNaN(hz))
            out.put("rx_rate_hz", hz);
        if (!Double.isNaN(bps))
            out.put("rx_bytes_per_s", bps);
    }
}
