package com.clearevo.libbluetooth_gnss_service;

import java.util.Locale;
import java.util.Map;

/**
 * One corrections source as the service uses it, read once from the connect args (pure: no IO).
 * The app keeps several saved profiles; the active one arrives here as the flat ntrip_* args,
 * so Tasker's `config` keeps working on it. A missing key keeps the behaviour from before
 * profiles (NTRIP 1.0 request, TLS on port 443, GGA from the receiver every 29 s).
 */
public final class ntrip_cfg {
    public static final String TYPE_NTRIP = "ntrip";
    public static final String TYPE_TCP = "tcp"; // a raw TCP corrections stream: no request, no login

    public static final int V_AUTO = 0, V1 = 1, V2 = 2;
    public static final int GGA_RX = 0, GGA_FIXED = 1, GGA_PHONE = 2;
    public static final long GGA_EVERY_DEF_MS = 29_000;
    public static final long GGA_EVERY_MIN_MS = 1_000;
    public static final long GGA_EVERY_MAX_MS = 600_000;

    public static final String K_TYPE = "ntrip_type";
    public static final String K_TLS = "ntrip_tls";
    public static final String K_VERSION = "ntrip_version";
    public static final String K_GGA = "ntrip_gga";
    public static final String K_GGA_SRC = "ntrip_gga_src";
    public static final String K_GGA_POS = "ntrip_gga_pos";
    public static final String K_GGA_EVERY = "ntrip_gga_every";

    public final String type, host, mount, user, pass;
    public final int port; // -1 when not a port number
    public final boolean tls;
    public final int version;
    public final boolean gga_on;
    public final int gga_src;
    public final double gga_lat, gga_lon; // NaN when not typed or not valid
    public final long gga_every_ms;

    ntrip_cfg(String type, String host, int port, String mount, String user, String pass, boolean tls, int version,
              boolean gga_on, int gga_src, double gga_lat, double gga_lon, long gga_every_ms) {
        this.type = type;
        this.host = host;
        this.port = port;
        this.mount = mount;
        this.user = user;
        this.pass = pass;
        this.tls = tls;
        this.version = version;
        this.gga_on = gga_on;
        this.gga_src = gga_src;
        this.gga_lat = gga_lat;
        this.gga_lon = gga_lon;
        this.gga_every_ms = gga_every_ms;
    }

    /** The source as before profiles: an NTRIP 1.0 request, TLS only on 443, receiver GGA every 29 s. */
    public static ntrip_cfg of(String host, int port, String mount, String user, String pass) {
        return new ntrip_cfg(TYPE_NTRIP, trim(host), port, trim(mount), str(user), str(pass), port == 443, V1,
                true, GGA_RX, Double.NaN, Double.NaN, GGA_EVERY_DEF_MS);
    }

    static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    static String trim(Object o) {
        return str(o).trim();
    }

    static int port_of(Object o) {
        try {
            final int p = Integer.parseInt(trim(o)); // the settings screen accepts "2101 " (L6)
            return p >= 1 && p <= 65535 ? p : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static boolean bool_of(Object v, boolean def) {
        if (v instanceof Boolean)
            return (Boolean) v;
        if (v instanceof String) {
            final String s = ((String) v).trim();
            if (s.equalsIgnoreCase("true") || s.equals("1"))
                return true;
            if (s.equalsIgnoreCase("false") || s.equals("0"))
                return false;
        }
        return def;
    }

    static int version_of(Object v) {
        final String s = trim(v).toLowerCase(Locale.ROOT);
        if (s.equals("2") || s.equals("2.0") || s.equals("v2"))
            return V2;
        if (s.equals("auto"))
            return V_AUTO;
        return V1; // absent or unknown: the request sent before profiles
    }

    /** "lat,lon" in decimal degrees; null when not two numbers in range. */
    public static double[] pos_of(Object v) {
        final String s = trim(v);
        final String[] p = s.split(",");
        if (p.length != 2)
            return null;
        try {
            final double la = Double.parseDouble(p[0].trim()), lo = Double.parseDouble(p[1].trim());
            if (Double.isNaN(la) || Double.isNaN(lo) || Math.abs(la) > 90 || Math.abs(lo) > 180)
                return null;
            return new double[]{la, lo};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static long every_of(Object v) {
        double s;
        if (v instanceof Number)
            s = ((Number) v).doubleValue();
        else {
            try {
                s = Double.parseDouble(trim(v));
            } catch (NumberFormatException e) {
                return GGA_EVERY_DEF_MS;
            }
        }
        if (Double.isNaN(s) || Double.isInfinite(s))
            return GGA_EVERY_DEF_MS;
        final long ms = Math.round(s * 1000);
        return Math.max(GGA_EVERY_MIN_MS, Math.min(GGA_EVERY_MAX_MS, ms));
    }

    /** "fixed", "phone", else the receiver (absent or unknown: as before these choices). */
    static int src_of(Object v) {
        final String s = trim(v);
        if ("fixed".equalsIgnoreCase(s))
            return GGA_FIXED;
        if ("phone".equalsIgnoreCase(s))
            return GGA_PHONE;
        return GGA_RX;
    }

    public static ntrip_cfg from_args(Map<String, ?> a) {
        if (a == null)
            return of("", -1, "", "", "");
        final String type = TYPE_TCP.equals(trim(a.get(K_TYPE)).toLowerCase(Locale.ROOT)) ? TYPE_TCP : TYPE_NTRIP;
        final int port = port_of(a.get(bluetooth_gnss_service.NTRIP_ARG_PORT));
        final boolean tls = bool_of(a.get(K_TLS), port == 443);
        final double[] pos = pos_of(a.get(K_GGA_POS));
        final int src = src_of(a.get(K_GGA_SRC));
        return new ntrip_cfg(type, trim(a.get(bluetooth_gnss_service.NTRIP_ARG_HOST)), port,
                trim(a.get(bluetooth_gnss_service.NTRIP_ARG_MOUNTPOINT)),
                str(a.get(bluetooth_gnss_service.NTRIP_ARG_USER)), str(a.get(bluetooth_gnss_service.NTRIP_ARG_PASS)),
                tls, version_of(a.get(K_VERSION)), bool_of(a.get(K_GGA), true), src,
                pos == null ? Double.NaN : pos[0], pos == null ? Double.NaN : pos[1], every_of(a.get(K_GGA_EVERY)));
    }

    /** Enough to try: host and port, and a stream for NTRIP. User and password are optional. */
    public static boolean ready(ntrip_cfg c) {
        if (c == null || c.host.isEmpty() || c.port < 0)
            return false;
        return TYPE_TCP.equals(c.type) || !c.mount.isEmpty();
    }

    /** The first try waits for the receiver's GGA: a VRS caster needs a position at once. */
    public static boolean starts_on_receiver_gga(ntrip_cfg c) {
        return c == null || (c.gga_on && c.gga_src == GGA_RX && !TYPE_TCP.equals(c.type));
    }

    /** The GGA the receiver sends is forwarded to the caster. */
    public static boolean forwards_receiver_gga(ntrip_cfg c) {
        return c == null || (c.gga_on && c.gga_src == GGA_RX);
    }

    /** A GGA from the typed position is sent. */
    public static boolean sends_fixed_gga(ntrip_cfg c) {
        return c != null && c.gga_on && c.gga_src == GGA_FIXED && !Double.isNaN(c.gga_lat);
    }

    /** A GGA from the phone's own position (phone_fix) is sent. */
    public static boolean sends_phone_gga(ntrip_cfg c) {
        return c != null && c.gga_on && c.gga_src == GGA_PHONE;
    }

    /** For the trace: kinds and switches only, never host, stream, user, password or position. */
    public static String for_log(ntrip_cfg c) {
        if (c == null)
            return "ntrip: none";
        return "ntrip: " + c.type + (TYPE_TCP.equals(c.type) ? "" : ", version " + (c.version == V_AUTO ? "auto" : c.version == V2 ? "2.0" : "1.0"))
                + ", TLS " + (c.tls ? "on" : "off") + ", GGA " + (!c.gga_on ? "off" : (c.gga_src == GGA_FIXED
                ? (Double.isNaN(c.gga_lat) ? "fixed position (none typed)" : "fixed position")
                : c.gga_src == GGA_PHONE ? "the phone's position" : "from the receiver")
                + " every " + (c.gga_every_ms / 1000) + " s")
                + ", user " + (c.user.isEmpty() ? "(empty)" : "(set)");
    }
}
