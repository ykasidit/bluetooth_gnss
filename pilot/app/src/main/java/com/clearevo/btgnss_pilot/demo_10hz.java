package com.clearevo.btgnss_pilot;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Locale;

/**
 * DEMO receiver at 10 Hz: NMEA bytes of the epoch at t_ms (pure, deterministic, no clock).
 * RMC + GGA + GSA every epoch, GSV (NMEA 4.11 signal IDs) once a second. Position on a 200 m circle
 * around 13.7563 N 100.5018 E at 10 m/s; 24 satellites over GPS / GLONASS / Galileo / BeiDou.
 */
public final class demo_10hz {
    private demo_10hz() {
    }

    public static final long EPOCH_MS = 100;
    public static final double LAT0 = 13.7563, LON0 = 100.5018;
    public static final double RADIUS_M = 200, SPEED_MS = 10;
    public static final int SATS = 24;

    /** System of satellite i: GP 0-7, GL 8-13, GA 14-19, GB 20-23. */
    static final String[] SYS = {"GP", "GL", "GA", "GB"};
    static final int[] SYS_FIRST = {0, 8, 14, 20, 24};
    /** NMEA 4.11 system IDs (GSA field 18, GSV last field context) */
    static final int[] SYS_ID = {1, 2, 3, 4};
    /** GSV signal IDs sent per system: GPS L1 C/A 1 + L5 8, GLONASS L1 1, Galileo E1 7, BeiDou B1I 1 */
    static final int[][] SIGS = {{1, 8}, {1}, {7}, {1}};

    static int sys_of(int i) {
        for (int s = 0; s < 4; s++)
            if (i < SYS_FIRST[s + 1])
                return s;
        return 3;
    }

    static int prn_of(int i) {
        final int s = sys_of(i);
        final int k = i - SYS_FIRST[s];
        switch (s) {
        case 0:
            return 2 + 3 * k; // GPS 2..23
        case 1:
            return 65 + 2 * k; // GLONASS 65..
        case 2:
            return 3 + 4 * k; // Galileo
        default:
            return 6 + 5 * k; // BeiDou
        }
    }

    /** Elevation, degrees 5..85, slowly moving. */
    static int el_of(int i, long t_ms) {
        final double ph = i * 0.7 + t_ms / 600_000.0;
        return (int) Math.round(45 + 40 * Math.sin(ph));
    }

    static int az_of(int i, long t_ms) {
        final double a = (i * 15 + t_ms / 20_000.0) % 360;
        return (int) Math.floor(a) % 360;
    }

    static int cn0_of(int i, int sig_k, long t_ms) {
        final int el = el_of(i, t_ms);
        return 28 + (int) Math.round(el * 0.2) - 3 * sig_k + (i % 3); // 25..47
    }

    /** used = elevation above 20 degrees */
    static boolean used(int i, long t_ms) {
        return el_of(i, t_ms) > 20;
    }

    static String checksum(String body) {
        int c = 0;
        for (int k = 0; k < body.length(); k++)
            c ^= body.charAt(k);
        return String.format(Locale.US, "$%s*%02X\r\n", body, c);
    }

    static final long DAY_MS = 86_400_000L;
    static final LocalDate DAY0 = LocalDate.of(2026, 1, 1); // the clock starts 2026-01-01 00:00:00 UTC

    static String hms(long t_ms) {
        final long s = (t_ms / 1000) % 86400;
        final long cs = (t_ms % 1000) / 10;
        return String.format(Locale.US, "%02d%02d%02d.%02d", s / 3600, (s / 60) % 60, s % 60, cs);
    }

    static String dmy(long t_ms) {
        final LocalDate d = DAY0.plusDays(t_ms / DAY_MS);
        return String.format(Locale.US, "%02d%02d%02d", d.getDayOfMonth(), d.getMonthValue(), d.getYear() % 100);
    }

    static String lat_field(double lat) {
        final double a = Math.abs(lat);
        final int d = (int) a;
        return String.format(Locale.US, "%02d%010.7f,%s", d, (a - d) * 60, lat >= 0 ? "N" : "S");
    }

    static String lon_field(double lon) {
        final double a = Math.abs(lon);
        final int d = (int) a;
        return String.format(Locale.US, "%03d%010.7f,%s", d, (a - d) * 60, lon >= 0 ? "E" : "W");
    }

    /** {lat, lon, course deg} on the circle at t_ms */
    static double[] pos(long t_ms) {
        final double ang = SPEED_MS * (t_ms / 1000.0) / RADIUS_M; // radians travelled
        final double n = RADIUS_M * Math.cos(ang), e = RADIUS_M * Math.sin(ang);
        final double lat = LAT0 + n / 111_320.0;
        final double lon = LON0 + e / (111_320.0 * Math.cos(Math.toRadians(LAT0)));
        final double course = (Math.toDegrees(ang) + 90) % 360; // direction of travel, clockwise from north
        return new double[] {lat, lon, course};
    }

    public static byte[] epoch(long t_ms) {
        if (t_ms < 0 || t_ms % EPOCH_MS != 0)
            throw new IllegalArgumentException("t_ms must be a non-negative multiple of " + EPOCH_MS);
        final StringBuilder b = new StringBuilder(2048);
        final double[] p = pos(t_ms);
        final String t = hms(t_ms);
        final double kn = SPEED_MS * 1.943844;
        int n_used = 0;
        for (int i = 0; i < SATS; i++)
            if (used(i, t_ms))
                n_used++;
        b.append(checksum(String.format(Locale.US, "GNRMC,%s,A,%s,%s,%.3f,%.1f,%s,,,A,V", t, lat_field(p[0]), lon_field(p[1]), kn, p[2], dmy(t_ms))));
        b.append(checksum(String.format(Locale.US, "GNGGA,%s,%s,%s,1,%02d,0.8,12.0,M,-28.0,M,,", t, lat_field(p[0]), lon_field(p[1]), Math.min(n_used, 99))));
        for (int s = 0; s < 4; s++) {
            final StringBuilder g = new StringBuilder(SYS[s] + "GSA,A,3");
            int n = 0;
            for (int i = SYS_FIRST[s]; i < SYS_FIRST[s + 1]; i++)
                if (used(i, t_ms)) {
                    g.append(',').append(prn_of(i));
                    n++;
                }
            for (; n < 12; n++)
                g.append(',');
            g.append(",1.4,0.8,1.1,").append(SYS_ID[s]);
            b.append(checksum(g.toString()));
        }
        if (t_ms % 1000 == 0) {
            for (int s = 0; s < 4; s++) {
                final int first = SYS_FIRST[s], count = SYS_FIRST[s + 1] - first;
                final int pages = (count + 3) / 4;
                for (int sk = 0; sk < SIGS[s].length; sk++) {
                    for (int pg = 0; pg < pages; pg++) {
                        final StringBuilder g = new StringBuilder();
                        g.append(SYS[s]).append("GSV,").append(pages).append(',').append(pg + 1).append(',').append(String.format(Locale.US, "%02d", count));
                        for (int k = pg * 4; k < Math.min(count, pg * 4 + 4); k++) {
                            final int i = first + k;
                            g.append(String.format(Locale.US, ",%02d,%02d,%03d,%02d", prn_of(i), el_of(i, t_ms), az_of(i, t_ms), cn0_of(i, sk, t_ms)));
                        }
                        g.append(',').append(Integer.toHexString(SIGS[s][sk]).toUpperCase(Locale.US));
                        b.append(checksum(g.toString()));
                    }
                }
            }
        }
        return b.toString().getBytes(StandardCharsets.US_ASCII);
    }
}
