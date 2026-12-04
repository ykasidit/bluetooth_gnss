package com.clearevo.libbluetooth_gnss_service;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Locale;

// The long-run receiver: truth is a pure function of time (sine waves), quantised exactly as the
// NMEA fields carry it, so every logged row can be checked against truth(row's GNSS time).
public final class longrun_sim {
    static final double DAY = 86400, MONTH = 30 * DAY, TAU = 2 * Math.PI;

    public static final class truth {
        public double lat, lon, alt_msl, geoid, hdop, pdop, vdop, speed_kn, course;
        public int n_sats;
        public boolean valid;
    }

    static double q(double v, double unit) {
        return Math.round(v / unit) * unit;
    }

    // degrees -> what ddmm.mmmmmm carries
    static double q_deg(double d) {
        double a = Math.abs(d);
        int deg = (int) a;
        double min = Math.round((a - deg) * 60 * 1e6) / 1e6;
        double v = deg + min / 60;
        return d < 0 ? -v : v;
    }

    // t_s: seconds since the start. Crosses the equator (month) and the antimeridian (daily).
    public static truth truth_at(double t_s) {
        truth r = new truth();
        double lat = 10 * Math.sin(TAU * t_s / MONTH) + 0.01 * Math.sin(TAU * t_s / 600);
        double lon = 180 + 0.5 * Math.sin(TAU * t_s / DAY) + 0.01 * Math.cos(TAU * t_s / 600);
        if (lon > 180)
            lon -= 360;
        r.lat = q_deg(lat);
        r.lon = q_deg(lon);
        r.alt_msl = q(30 + 80 * Math.sin(TAU * t_s / 7200), 0.001); // goes below sea level
        r.geoid = q(20 + 10 * Math.sin(TAU * t_s / DAY), 0.001);
        double s = Math.sin(TAU * t_s / 300);
        r.hdop = q(0.6 + 2.0 * s * s, 0.01);
        r.vdop = q(r.hdop + 0.3, 0.01);
        r.pdop = q(r.hdop + 0.6, 0.01);
        r.n_sats = 8 + (int) Math.round(4 * Math.sin(TAU * t_s / 900));
        r.speed_kn = q(20 + 15 * Math.sin(TAU * t_s / 1800), 0.001);
        r.course = q((t_s * 0.7) % 360, 0.01);
        // a 30 s tunnel every 6 h: void RMC, GGA quality 0
        r.valid = (t_s % (6 * 3600)) >= 30;
        return r;
    }

    // every 8 h the receiver is off for 5 s (no bytes, parser reset on reconnect as the service does)
    public static boolean receiver_off(double t_s) {
        double m = t_s % (8 * 3600);
        return m >= 4 * 3600 && m < 4 * 3600 + 5;
    }

    static String ck(String body) {
        int c = 0;
        for (int i = 0; i < body.length(); i++)
            c ^= body.charAt(i);
        return String.format(Locale.ROOT, "$%s*%02X\r\n", body, c);
    }

    static String dm(double deg, boolean is_lat) {
        double a = Math.abs(deg);
        int d = (int) a;
        double m = Math.round((a - d) * 60 * 1e6) / 1e6;
        String hemi = is_lat ? (deg < 0 ? "S" : "N") : (deg < 0 ? "W" : "E");
        return (is_lat ? String.format(Locale.ROOT, "%02d%09.6f", d, m) : String.format(Locale.ROOT, "%03d%09.6f", d, m)) + "," + hemi;
    }

    // one epoch of what a receiver sends at time t_ms (UTC); GSV once a second
    public static byte[] epoch(long t_ms, double t_s) {
        truth r = truth_at(t_s);
        ZonedDateTime z = Instant.ofEpochMilli(t_ms).atZone(ZoneOffset.UTC);
        String hms = String.format(Locale.ROOT, "%02d%02d%02d.%02d", z.getHour(), z.getMinute(), z.getSecond(), (z.getNano() / 10_000_000));
        String date = String.format(Locale.ROOT, "%02d%02d%02d", z.getDayOfMonth(), z.getMonthValue(), z.getYear() % 100);
        String la = dm(r.lat, true), lo = dm(r.lon, false);
        StringBuilder b = new StringBuilder(1600);
        b.append(ck(String.format(Locale.ROOT, "GNGGA,%s,%s,%s,%d,%02d,%.2f,%.3f,M,%.3f,M,,", hms, la, lo, r.valid ? 1 : 0, r.n_sats, r.hdop, r.alt_msl, r.geoid)));
        StringBuilder g = new StringBuilder("GNGSA,A,3");
        for (int i = 1; i <= 12; i++)
            g.append(i <= r.n_sats ? String.format(Locale.ROOT, ",%02d", i) : ",");
        g.append(String.format(Locale.ROOT, ",%.2f,%.2f,%.2f,1", r.pdop, r.hdop, r.vdop));
        b.append(ck(g.toString()));
        if (z.getNano() == 0) {
            String[] talkers = {"GP", "GL", "GA", "GB"};
            for (String tk : talkers)
                for (int page = 1; page <= 3; page++) {
                    StringBuilder v = new StringBuilder(tk + "GSV,3," + page + ",12");
                    for (int k = 0; k < 4; k++)
                        v.append(String.format(Locale.ROOT, ",%02d,%02d,%03d,%02d", (tk.equals("GL") ? 65 : 1) + (page - 1) * 4 + k, 10 + k * 15, (int) ((k * 90 + t_s) % 360), 30 + k));
                    b.append(ck(v.toString()));
                }
        }
        b.append(ck(String.format(Locale.ROOT, "GNRMC,%s,%s,%s,%s,%.3f,%.2f,%s,,,%s", hms, r.valid ? "A" : "V", la, lo, r.speed_kn, r.course, date, r.valid ? "A" : "N")));
        b.append(ck(String.format(Locale.ROOT, "GNVTG,%.2f,T,,M,%.3f,N,%.3f,K,A", r.course, r.speed_kn, r.speed_kn * 1.852)));
        return b.toString().getBytes(StandardCharsets.US_ASCII);
    }

    long seed;

    public longrun_sim(long seed) {
        this.seed = seed;
    }

    public int rnd(int n) {
        seed ^= seed << 13;
        seed ^= seed >>> 7;
        seed ^= seed << 17;
        return (int) ((seed & Long.MAX_VALUE) % n);
    }

    // the Bluetooth link: now and then dropped bytes or a garbage burst in front
    public byte[] damage(byte[] e) {
        int r = rnd(1000);
        if (r >= 5)
            return e;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        if (r < 3) {
            int a = rnd(e.length), n = 1 + rnd(40);
            o.write(e, 0, a);
            if (a + n < e.length)
                o.write(e, a + n, e.length - a - n);
        } else {
            for (int i = 0, n = 50 + rnd(400); i < n; i++)
                o.write(rnd(256));
            o.write('$');
            o.write(0xB5);
            o.write(0x62);
            o.write(e, 0, e.length);
        }
        return o.toByteArray();
    }
}
