package com.clearevo.libbluetooth_gnss_service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What the corrections stream carries, read from the RTCM 3 frames' headers (WP14, pure):
 * per system the frequency bands of its MSM signal mask (or of the legacy 1001-1012 messages) and
 * the highest MSM level, and the reference station's position from 1005 / 1006.
 *
 * Bit layouts and the signal-ID tables as RTKLIB (BSD-2) decodes them, src/rtcm3.c of
 * rtklibexplorer's demo5 branch (decode_msm_head, decode_type1005/1006, msm_sig_*; read 2026-12-08),
 * which cites RTCM 10403.3 tables 3.5-91 .. 3.5-108. Signal IDs that table marks "tentative from
 * the PocketSDR extensions" are not named here (counted as unknown). Bands are named as RINEX 3
 * names the frequency (GPS L1 = RINEX 1, Galileo E5b = 7, BeiDou B1I = 2 ...).
 * The station position goes to the screen only, never to the trace.
 */
public final class rtcm_summary {
    private rtcm_summary() {
    }

    public static final String[] SYSTEMS = {"GPS", "GLONASS", "Galileo", "SBAS", "QZSS", "BeiDou", "NavIC"};
    // band names per system, in the order the screen lists them; index = bit in state.bands
    static final String[][] BANDS = {
            {"L1", "L2", "L5"}, // GPS
            {"G1", "G2"}, // GLONASS
            {"E1", "E5a", "E5b", "E5", "E6"}, // Galileo (E5 = AltBOC, RINEX 8)
            {"L1", "L5"}, // SBAS
            {"L1", "L2", "L5", "L6"}, // QZSS
            {"B1I", "B1C", "B2a", "B2I", "B2b", "B3I"}, // BeiDou
            {"L5", "S"}, // NavIC
    };
    // signal ID (1..32) -> band index in BANDS[sys], -1 = not named (empty or tentative in RTKLIB's table)
    static final int[][] SIG_BAND = new int[SYSTEMS.length][33];

    static void sig(int sys, int band, int... ids) {
        for (int id : ids)
            SIG_BAND[sys][id] = band;
    }

    static {
        for (int[] r : SIG_BAND)
            java.util.Arrays.fill(r, -1);
        sig(0, 0, 2, 3, 4, 30, 31, 32); // GPS 1C 1P 1W 1S 1L 1X
        sig(0, 1, 8, 9, 10, 15, 16, 17); // 2C 2P 2W 2S 2L 2X
        sig(0, 2, 22, 23, 24); // 5I 5Q 5X
        sig(1, 0, 2, 3); // GLONASS 1C 1P
        sig(1, 1, 8, 9); // 2C 2P
        sig(2, 0, 2, 3, 4, 5, 6); // Galileo 1C 1A 1B 1X 1Z
        sig(2, 4, 8, 9, 10, 11, 12); // 6C 6A 6B 6X 6Z
        sig(2, 2, 14, 15, 16); // 7I 7Q 7X
        sig(2, 3, 18, 19, 20); // 8I 8Q 8X
        sig(2, 1, 22, 23, 24); // 5I 5Q 5X
        sig(3, 0, 2); // SBAS 1C
        sig(3, 1, 22, 23, 24); // 5I 5Q 5X
        sig(4, 0, 2, 30, 31, 32); // QZSS 1C 1S 1L 1X
        sig(4, 3, 9, 10, 11); // 6S 6L 6X
        sig(4, 1, 15, 16, 17); // 2S 2L 2X
        sig(4, 2, 22, 23, 24); // 5I 5Q 5X
        sig(5, 0, 2, 3, 4); // BeiDou 2I 2Q 2X
        sig(5, 5, 8, 9, 10); // 6I 6Q 6X
        sig(5, 3, 14, 15, 16); // 7I 7Q 7X
        sig(5, 2, 22, 23, 24); // 5D 5P 5X
        sig(5, 4, 25); // 7D
        sig(5, 1, 30, 31, 32); // 1D 1P 1X
        sig(6, 1, 8); // NavIC 9A
        sig(6, 0, 22); // 5A
    }

    public static final class state {
        final int[] bands = new int[SYSTEMS.length]; // bit per BANDS entry
        final int[] msm = new int[SYSTEMS.length]; // highest MSM level, 0 = none
        final boolean[] seen = new boolean[SYSTEMS.length];
        long unknown_signals;
        double base_x = Double.NaN, base_y, base_z;
    }

    public static void reset(state s) {
        java.util.Arrays.fill(s.bands, 0);
        java.util.Arrays.fill(s.msm, 0);
        java.util.Arrays.fill(s.seen, false);
        s.unknown_signals = 0;
        s.base_x = Double.NaN;
    }

    /** Unsigned bits [pos, pos+len) of b, MSB first (len <= 32); -1 when past the end. */
    static long bits(byte[] b, int pos, int len) {
        if (pos < 0 || len <= 0 || len > 32 || (pos + len + 7) / 8 > b.length)
            return -1;
        long v = 0;
        for (int i = pos; i < pos + len; i++)
            v = (v << 1) | ((b[i >> 3] >> (7 - (i & 7))) & 1);
        return v;
    }

    /** Signed 38-bit value (two's complement) at pos, as RTKLIB getbits_38; NaN past the end. */
    static double bits38(byte[] b, int pos) {
        final long hi = bits(b, pos, 32), lo = bits(b, pos + 32, 6);
        if (hi < 0 || lo < 0)
            return Double.NaN;
        long v = (hi << 6) | lo;
        if ((v & (1L << 37)) != 0)
            v -= 1L << 38;
        return v;
    }

    /** MSM system index from the message number, -1 when not MSM 1-7. */
    static int msm_sys(int type) {
        if (type < 1071 || type > 1137 || type % 10 < 1 || type % 10 > 7)
            return -1;
        final int s = type / 10 - 107;
        return s >= 0 && s < SYSTEMS.length ? s : -1;
    }

    /**
     * One whole frame (0xD3, length, payload, CRC; checked by the caller's framer). Frames too
     * short for what they claim are ignored.
     */
    public static void note(state s, byte[] f) {
        if (f == null || f.length < 6 || (f[0] & 0xff) != 0xd3)
            return;
        final int type = (int) bits(f, 24, 12);
        final int sys = msm_sys(type);
        if (sys >= 0) {
            // header: type 12, station 12, epoch 30 (GLONASS 3+27), sync 1, IODS 3, reserved 7,
            // clock steering 2, external clock 2, smoothing 1, interval 3, satellite mask 64, signal mask 32
            final int sig_pos = 24 + 12 + 12 + 30 + 1 + 3 + 7 + 2 + 2 + 1 + 3 + 64;
            final long mask = bits(f, sig_pos, 32);
            if (mask < 0)
                return;
            s.seen[sys] = true;
            s.msm[sys] = Math.max(s.msm[sys], type % 10);
            for (int id = 1; id <= 32; id++) {
                if ((mask & (1L << (32 - id))) == 0)
                    continue;
                final int band = SIG_BAND[sys][id];
                if (band < 0)
                    s.unknown_signals++;
                else
                    s.bands[sys] |= 1 << band;
            }
            return;
        }
        switch (type) {
            case 1001:
            case 1002:
                legacy(s, 0, false);
                return;
            case 1003:
            case 1004:
                legacy(s, 0, true);
                return;
            case 1009:
            case 1010:
                legacy(s, 1, false);
                return;
            case 1011:
            case 1012:
                legacy(s, 1, true);
                return;
            case 1005:
            case 1006: {
                // station 12, ITRF year 6, 4 indicator bits, X 38, 2 bits, Y 38, 2 bits, Z 38
                final int p = 24 + 12 + 12 + 6 + 4;
                final double x = bits38(f, p), y = bits38(f, p + 40), z = bits38(f, p + 80);
                if (Double.isNaN(z))
                    return;
                s.base_x = x * 0.0001;
                s.base_y = y * 0.0001;
                s.base_z = z * 0.0001;
                return;
            }
            default:
        }
    }

    static void legacy(state s, int sys, boolean l2) {
        s.seen[sys] = true;
        s.bands[sys] |= l2 ? 3 : 1; // L1 (G1), and L2 (G2)
    }

    /** WGS84 latitude, longitude (degrees) and height of an ECEF position (Bowring); null if unusable. */
    static double[] geodetic(double x, double y, double z) {
        if (Double.isNaN(x) || Double.isNaN(y) || Double.isNaN(z))
            return null;
        final double a = 6378137.0, f = 1 / 298.257223563, b = a * (1 - f);
        final double e2 = f * (2 - f), ep2 = (a * a - b * b) / (b * b);
        final double p = Math.hypot(x, y);
        if (p < 1000 && Math.abs(z) < 1000)
            return null; // 0,0,0: a base that did not set its position
        final double th = Math.atan2(z * a, p * b);
        final double lat = Math.atan2(z + ep2 * b * Math.pow(Math.sin(th), 3), p - e2 * a * Math.pow(Math.cos(th), 3));
        final double lon = Math.atan2(y, x);
        final double n = a / Math.sqrt(1 - e2 * Math.sin(lat) * Math.sin(lat));
        final double h = p / Math.cos(lat) - n;
        return new double[]{Math.toDegrees(lat), Math.toDegrees(lon), h};
    }

    /** Bands of one system in screen order. */
    static List<String> bands_of(state s, int sys) {
        final List<String> out = new ArrayList<>();
        for (int i = 0; i < BANDS[sys].length; i++) {
            if ((s.bands[sys] & (1 << i)) != 0)
                out.add(BANDS[sys][i]);
        }
        return out;
    }

    /**
     * For the app: "systems" {name: {"bands": [..], "msm": level}} and, once a 1005 / 1006 came,
     * "base_lat" / "base_lon" (screen only).
     */
    public static void put(state s, Map<String, Object> m) {
        final HashMap<String, Object> sys = new HashMap<>();
        for (int i = 0; i < SYSTEMS.length; i++) {
            if (!s.seen[i])
                continue;
            final HashMap<String, Object> e = new HashMap<>();
            e.put("bands", bands_of(s, i));
            e.put("msm", s.msm[i]);
            sys.put(SYSTEMS[i], e);
        }
        m.put("systems", sys);
        if (s.unknown_signals > 0)
            m.put("unknown_signals", s.unknown_signals);
        final double[] g = geodetic(s.base_x, s.base_y, s.base_z);
        if (g != null) {
            m.put("base_lat", g[0]);
            m.put("base_lon", g[1]);
        }
    }

    /** "C0 FF ..." as rx_frames shows a frame (at most HEX_MAX bytes) back to bytes; null if not hex. */
    static byte[] unhex(String hex) {
        if (hex == null)
            return null;
        final int cut = hex.indexOf(" ...");
        final String h = (cut >= 0 ? hex.substring(0, cut) : hex).trim();
        if (h.isEmpty())
            return null;
        final String[] p = h.split(" ");
        final byte[] b = new byte[p.length];
        try {
            for (int i = 0; i < p.length; i++)
                b[i] = (byte) Integer.parseInt(p[i], 16);
        } catch (NumberFormatException e) {
            return null;
        }
        return b;
    }
}
