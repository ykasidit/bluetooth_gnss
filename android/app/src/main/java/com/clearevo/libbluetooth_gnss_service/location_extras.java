package com.clearevo.libbluetooth_gnss_service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/*
 * Extras on every mocked Location for GIS apps (WP6), pure: the parser's state in, key -> value out.
 *
 * Key names and value forms as Eos Positioning publishes them ("Using Android Location Extras with
 * Eos Tools Pro", rev 1.2, 2017: every value a string, read with Bundle.getString). Juniper's Geode
 * Connect lists the same names (support article 17090). "satellites" stays an int: Android's own
 * Location documentation names that extra as an int, and the app sent it so before.
 *
 * A value the receiver did not send is left out, never 0 or NaN. antHeight (metres, WP14) is the
 * antenna or pole height set in "Sent to Android", only while it is set (the altitude sent already
 * has it subtracted). Not sent: xOffset, yOffset, zOffset (WP20, decided): the Eos document lists
 * them as floats with no meaning, unit, frame or sign (re-read 2026-12-09), the app has no antenna
 * offset setting, and its test offset (mock_lat/lon/alt_offset_meters) is a test shift, not an
 * antenna offset; a guessed meaning would move a GIS app's points.
 */
public final class location_extras {
    private location_extras() {
    }

    public static final String MOCK_PROVIDER = "BluetoothGNSS";
    public static final int MODEL_MAX = 64; // chars of receiverModel
    // a GGA / GSV value older than this against the fix's own time is not this fix's, unless it
    // came since the previous RMC (a slow receiver that sends RMC first, R30-B3)
    public static final long FRESH_MS = 5000;
    static final String[] IN_VIEW_TALKERS = {"GP", "GL", "GA", "GB", "GQ", "GI"}; // nmea_parser.rs get_talker_id_for_gt
    static final String[] GGA_TALKERS = {"GN", "GP", "GL", "GA", "GB", "BD", "GQ", "GI"};

    static double num(Map<String, Object> p, String k) {
        return status_readouts.num(p, k);
    }

    static boolean finite(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v);
    }

    /** A plain decimal string, rounded, without trailing zeros: 1.4, 12.345, 0. */
    static String dec(double v, int scale) {
        final String s = BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        return "-0".equals(s) ? "0" : s;
    }

    // NMEA state carries "<key>_ts" (system ms of the put); Qstarz packets are one snapshot (no "lat_ts")
    // a binary position's state (pvt_fix.rs) is one snapshot too: Rust checked each frame's age
    static boolean snapshot(Map<String, Object> p) {
        return !p.containsKey("lat_ts") || p.get("pvt_source") != null;
    }

    static boolean fresh(Map<String, Object> p, String key) {
        final double ref = num(p, "lat_ts");
        if (!finite(ref) || snapshot(p))
            return true;
        final double ts = num(p, key + "_ts");
        return finite(ts) && (Math.abs(ref - ts) <= FRESH_MS || status_readouts.since_prev_rmc(p, ref, ts));
    }

    /** Eos diffStatus: 1 GPS, 2 DGPS, 4 RTK fixed, 5 RTK float (the GGA quality numbers); null for the rest. */
    static Integer diff_status(Map<String, Object> p) {
        Object q = null;
        if (p.get("pvt_source") != null) {
            q = p.get("ANY_fix_quality"); // NAV-PVT / HNR-PVT / RaceBox: this frame's
        } else if (!p.containsKey("lat_ts")) {
            q = p.get("fix_quality"); // Qstarz
        } else {
            // the newest GGA's, by talker (ANY_fix_quality carries no time of its own)
            double best = Double.NaN;
            for (String t : GGA_TALKERS) {
                final String k = t + "_fix_quality";
                final double ts = num(p, k + "_ts");
                if (p.get(k) != null && fresh(p, k) && !(ts <= best)) {
                    best = ts;
                    q = p.get(k);
                }
            }
        }
        final Integer n = status_readouts.fix_num(q);
        return n != null && (n == 1 || n == 2 || n == 4 || n == 5) ? n : null;
    }

    /** Satellites in view: the per-system counts of this fix (NMEA), or the Qstarz packet's. */
    static int in_view(Map<String, Object> p) {
        int n = 0;
        for (String t : IN_VIEW_TALKERS) {
            final String k = t + "_n_sats_in_view";
            final double v = num(p, k);
            if (finite(v) && v > 0 && fresh(p, k))
                n += (int) v;
        }
        if (n == 0 && !p.containsKey("lat_ts")) {
            final double v = num(p, "satellite_count_view");
            if (finite(v) && v > 0)
                n = (int) v;
        }
        return n;
    }

    /** hhmmss.ss of the receiver's own time, or null (Eos utcTime). */
    static String utc_time(Map<String, Object> p) {
        long ms = -1;
        final double rmc = num(p, "ANY_rmc_ts");
        if (finite(rmc) && rmc > 0)
            ms = (long) rmc;
        else if (!p.containsKey("lat_ts")) {
            final double s = num(p, "timestamp_s"), m = num(p, "millisecond"); // Qstarz
            if (finite(s) && s > 0)
                ms = (long) s * 1000L + (finite(m) && m >= 0 && m < 1000 ? (long) m : 0);
        }
        if (ms <= 0)
            return null;
        final long day = ms % 86_400_000L;
        final long h = day / 3_600_000L, mi = day / 60_000L % 60;
        final long cs = day % 60_000L / 10; // cut, never rounded: .995 s is not "60.00"
        return String.format(Locale.US, "%02d%02d%02d.%02d", h, mi, cs / 100, cs % 100);
    }

    static boolean from_receiver(String src) {
        return status_readouts.SRC_GST.equals(src) || status_readouts.SRC_PUBX.equals(src)
                || status_readouts.SRC_PVT.equals(src) || status_readouts.SRC_HNR.equals(src)
                || status_readouts.SRC_RACEBOX.equals(src); // the frame's own hAcc / vAcc
    }

    static String model(Object v) {
        if (!(v instanceof String))
            return null;
        final StringBuilder b = new StringBuilder();
        for (char c : ((String) v).trim().toCharArray()) {
            if (c >= 0x20 && c < 0x7f)
                b.append(c);
            if (b.length() >= MODEL_MAX)
                break;
        }
        final String s = b.toString().trim();
        return s.isEmpty() ? null : s;
    }

    /**
     * The extras of one fix. p = the parser's state at the RMC (or the Qstarz packet), n_sats = the
     * satellites used (as mocked before), acc = the accuracy rule's answer (status_readouts.pick).
     * Values: String, except "satellites" (Integer).
     */
    public static Map<String, Object> of(Map<String, Object> p, int n_sats, status_readouts.accuracy acc) {
        final LinkedHashMap<String, Object> x = new LinkedHashMap<>();
        if (n_sats > 0)
            x.put("satellites", n_sats);
        final int view = in_view(p);
        if (view > 0)
            x.put("totalSatInView", Integer.toString(view));
        for (String k : new String[]{"pdop", "hdop", "vdop"}) {
            final double v = num(p, k);
            if (finite(v) && v > 0 && v < 100)
                x.put(k, dec(v, 2));
        }
        final double age = num(p, "diff_age_s");
        if (finite(age) && age >= 0)
            x.put("diffAge", dec(age, 2));
        final Integer st = diff_status(p);
        if (st != null)
            x.put("diffStatus", Integer.toString(st));
        final double id = num(p, "diff_station");
        if (finite(id) && id >= 0)
            x.put("diffID", Long.toString((long) id));
        // receiver error estimates only (GST, u-blox PUBX, a binary fix's hAcc / vAcc): "HDOP x CEP" is our guess, not an RMS
        final boolean h = acc != null && finite(acc.h) && acc.h > 0 && from_receiver(acc.h_src);
        final boolean v = acc != null && finite(acc.v) && acc.v > 0 && from_receiver(acc.v_src);
        if (h && v)
            x.put("3drms", dec(Math.sqrt(acc.h * acc.h + acc.v * acc.v), 3));
        if (v)
            x.put("vrms", dec(acc.v, 3));
        if (h)
            x.put("hrms", dec(acc.h, 3));
        final double msl = num(p, "alt"), und = num(p, "geoidal_height");
        if (finite(msl))
            x.put("mslHeight", dec(msl, 3));
        if (finite(und))
            x.put("undulation", dec(und, 3));
        final String m = model(p.get("rx_model"));
        if (m != null)
            x.put("receiverModel", m);
        final double ant = num(p, "mock_antenna_height_m");
        if (finite(ant) && ant > 0 && ant <= mock_opts.ANTENNA_H_MAX_M)
            x.put("antHeight", dec(ant, 3));
        x.put("mockProvider", MOCK_PROVIDER);
        final String t = utc_time(p);
        if (t != null)
            x.put("utcTime", t);
        return x;
    }
}
