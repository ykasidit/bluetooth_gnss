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
        // WP2 status fields: GST in even hours only (so its keys come and go), sigmas in metres
        public boolean gst;
        public double lat_sd, lon_sd, alt_sd;
    }

    public static final String MODEL = "ZED-F9P";
    public static final long MON_VER_EVERY_MS = 60_000;

    // UBX-MON-VER (class 0x0A id 0x04): 30 bytes software, 10 hardware, 30 per extension
    public static byte[] mon_ver() {
        final String[] ext = {"ROM BASE 0x118B2060", "FWVER=HPG 1.32", "PROTVER=27.31", "MOD=" + MODEL};
        final byte[] f = new byte[6 + 40 + 30 * ext.length + 2];
        f[0] = (byte) 0xB5;
        f[1] = 0x62;
        f[2] = 0x0A;
        f[3] = 0x04;
        final int len = f.length - 8;
        f[4] = (byte) (len & 0xFF);
        f[5] = (byte) (len >> 8);
        put(f, 6, "EXT CORE 1.00 (f10c36)");
        put(f, 36, "00190000");
        for (int i = 0; i < ext.length; i++)
            put(f, 46 + 30 * i, ext[i]);
        int a = 0, b = 0;
        for (int i = 2; i < f.length - 2; i++) {
            a = (a + (f[i] & 0xFF)) & 0xFF;
            b = (b + a) & 0xFF;
        }
        f[f.length - 2] = (byte) a;
        f[f.length - 1] = (byte) b;
        return f;
    }

    // R12-C: the binary position path (WP16 / WP20) and per-signal GSV (WP15) in the long run
    static byte[] ubx(int cls, int id, byte[] payload) {
        final byte[] f = new byte[payload.length + 8];
        f[0] = (byte) 0xB5;
        f[1] = 0x62;
        f[2] = (byte) cls;
        f[3] = (byte) id;
        f[4] = (byte) (payload.length & 0xFF);
        f[5] = (byte) (payload.length >> 8);
        System.arraycopy(payload, 0, f, 6, payload.length);
        int a = 0, b = 0;
        for (int i = 2; i < f.length - 2; i++) {
            a = (a + (f[i] & 0xFF)) & 0xFF;
            b = (b + a) & 0xFF;
        }
        f[f.length - 2] = (byte) a;
        f[f.length - 1] = (byte) b;
        return f;
    }

    static void le(byte[] p, int at, long v, int n) {
        for (int i = 0; i < n; i++)
            p[at + i] = (byte) (v >> (8 * i));
    }

    static long itow(long t_ms) {
        return Math.floorMod(t_ms - 315_964_800_000L + 18_000L, 604_800_000L);
    }

    // UBX-NAV-DOP (0x01 0x04, 18 bytes), NAV-SAT (0x01 0x35, once a second) and NAV-PVT (0x01 0x07, 92 bytes)
    public static byte[] nav_frames(long t_ms, truth r, ZonedDateTime z) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream(400);
        final long tow = itow(t_ms);
        final byte[] d = new byte[18];
        le(d, 0, tow, 4);
        le(d, 6, Math.round(r.pdop * 100), 2);
        le(d, 10, Math.round(r.vdop * 100), 2);
        le(d, 12, Math.round(r.hdop * 100), 2);
        o.write(ubx(0x01, 0x04, d), 0, 26);
        if (z.getNano() == 0) {
            final int n = 24;
            final byte[] v = new byte[8 + 12 * n];
            le(v, 0, tow, 4);
            v[4] = 1;
            v[5] = (byte) n;
            final int hour = z.getHour();
            for (int i = 0; i < n; i++) {
                final int b = 8 + 12 * i;
                v[b] = (byte) (i % 4 == 3 ? 6 : i % 4); // GPS, SBAS, Galileo, GLONASS
                v[b + 1] = (byte) (i % 4 == 1 ? 120 + i / 4 : 1 + (i / 4 + hour) % 24); // the sky turns with the hour
                v[b + 2] = (byte) (25 + i);
                v[b + 3] = (byte) (5 + 3 * i);
                le(v, b + 4, (i * 15 + z.getMinute()) % 360, 2);
                le(v, b + 8, i < r.n_sats ? 0x08 : 0, 4);
            }
            final byte[] f = ubx(0x01, 0x35, v);
            o.write(f, 0, f.length);
        }
        final byte[] p = new byte[92];
        le(p, 0, tow, 4);
        le(p, 4, z.getYear(), 2);
        p[6] = (byte) z.getMonthValue();
        p[7] = (byte) z.getDayOfMonth();
        p[8] = (byte) z.getHour();
        p[9] = (byte) z.getMinute();
        p[10] = (byte) z.getSecond();
        p[11] = 0x07;
        le(p, 16, z.getNano(), 4);
        p[20] = (byte) (r.valid ? 3 : 0);
        p[21] = (byte) (r.valid ? 1 : 0);
        p[23] = (byte) r.n_sats;
        le(p, 24, Math.round(r.lon * 1e7), 4);
        le(p, 28, Math.round(r.lat * 1e7), 4);
        le(p, 32, Math.round((r.alt_msl + r.geoid) * 1000), 4);
        le(p, 36, Math.round(r.alt_msl * 1000), 4);
        le(p, 40, Math.round(Math.hypot(r.lat_sd, r.lon_sd) * 1000), 4);
        le(p, 44, Math.round(r.alt_sd * 1000), 4);
        le(p, 60, Math.round(r.speed_kn * 0.514444 * 1000), 4);
        le(p, 64, Math.round(r.course * 1e5), 4);
        le(p, 76, Math.round(r.pdop * 100), 2);
        final byte[] f = ubx(0x01, 0x07, p);
        o.write(f, 0, f.length);
        return o.toByteArray();
    }

    static void put(byte[] f, int at, String text) {
        final byte[] t = text.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(t, 0, f, at, t.length);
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
        r.gst = ((long) (t_s / 3600)) % 2 == 0;
        r.lat_sd = q(0.5 + 0.4 * Math.sin(TAU * t_s / 700), 0.001);
        r.lon_sd = q(0.6 + 0.3 * Math.cos(TAU * t_s / 500), 0.001);
        r.alt_sd = q(1.2 + 0.5 * Math.sin(TAU * t_s / 400), 0.001);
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
        if (r.gst)
            b.append(ck(String.format(Locale.ROOT, "GNGST,%s,%.3f,,,,%.3f,%.3f,%.3f", hms, Math.hypot(r.lat_sd, r.lon_sd), r.lat_sd, r.lon_sd, r.alt_sd)));
        if (z.getNano() == 0) {
            String[] talkers = {"GP", "GL", "GA", "GB"};
            for (String tk : talkers)
                for (int page = 1; page <= 3; page++) {
                    StringBuilder v = new StringBuilder(tk + "GSV,3," + page + ",12");
                    for (int k = 0; k < 4; k++)
                        v.append(String.format(Locale.ROOT, ",%02d,%02d,%03d,%02d", (tk.equals("GL") ? 65 : 1) + (page - 1) * 4 + k, 10 + k * 15, (int) ((k * 90 + t_s) % 360), 30 + k));
                    // NMEA 4.10 signal ID (WP15 gsv_signals): a second band on the third page, another one each hour
                    v.append(',').append(page < 3 ? "1" : Integer.toHexString(2 + z.getHour() % 12).toUpperCase(Locale.ROOT));
                    b.append(ck(v.toString()));
                }
        }
        b.append(ck(String.format(Locale.ROOT, "GNRMC,%s,%s,%s,%s,%.3f,%.2f,%s,,,%s", hms, r.valid ? "A" : "V", la, lo, r.speed_kn, r.course, date, r.valid ? "A" : "N")));
        b.append(ck(String.format(Locale.ROOT, "GNVTG,%.2f,T,,M,%.3f,N,%.3f,K,A", r.course, r.speed_kn, r.speed_kn * 1.852)));
        final byte[] text = b.toString().getBytes(StandardCharsets.US_ASCII);
        // a u-blox receiver sending its binary position beside NMEA (the RMC decides: pvt_rules)
        final byte[] nav = nav_frames(t_ms, r, z), nmea = new byte[nav.length + text.length];
        System.arraycopy(nav, 0, nmea, 0, nav.length);
        System.arraycopy(text, 0, nmea, nav.length, text.length);
        if (t_ms % MON_VER_EVERY_MS != 0)
            return nmea;
        // a u-blox receiver's version answer between its sentences, once a minute
        final byte[] mv = mon_ver(), all = new byte[mv.length + nmea.length];
        System.arraycopy(mv, 0, all, 0, mv.length);
        System.arraycopy(nmea, 0, all, mv.length, nmea.length);
        return all;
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
