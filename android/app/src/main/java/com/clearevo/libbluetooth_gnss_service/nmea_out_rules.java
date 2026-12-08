package com.clearevo.libbluetooth_gnss_service;

import java.io.ByteArrayOutputStream;
import java.util.Map;

/*
 * NMEA output to other apps and devices (WP6), pure: the options from the connect args, which
 * sentences go out, and the line cutter that takes whole, checksummed NMEA lines out of the
 * receiver's byte stream (binary UBX / RTCM between them is skipped). nmea_out.java is the shell.
 */
public final class nmea_out_rules {
    private nmea_out_rules() {
    }

    public static final String ARG_SERVER = "nmea_out_server";
    public static final String ARG_LAN = "nmea_out_lan";
    public static final String ARG_PORT = "nmea_out_port";
    public static final String ARG_CLIENT = "nmea_out_client";
    public static final String ARG_CLIENT_HOST = "nmea_out_client_host";
    public static final String ARG_CLIENT_PORT = "nmea_out_client_port";
    public static final String ARG_SENTENCES = "nmea_out_sentences";

    public static final int DEFAULT_PORT = 10110; // IANA "nmea-0183"
    public static final int PORT_MIN = 1024; // lower ports need root on Android
    public static final int LINE_MAX = 256; // as rx_frames: NMEA allows 82, proprietary lines run longer
    public static final int HOST_MAX = 253;

    // switchable sentence kinds; OTHER = everything else (GST, ZDA, GNS, TXT, $P... proprietary)
    public static final String[] KINDS = {"GGA", "RMC", "VTG", "GSA", "GSV", "GLL", "OTHER"};
    public static final int OTHER = KINDS.length - 1;
    public static final int ALL = (1 << KINDS.length) - 1;

    public static final class config {
        public final boolean server, lan, client;
        public final int port, client_port, mask;
        public final String host; // the TCP client's host: never logged

        config(boolean server, boolean lan, int port, boolean client, String host, int client_port, int mask) {
            this.server = server;
            this.lan = lan;
            this.port = port;
            this.client = client;
            this.host = host;
            this.client_port = client_port;
            this.mask = mask;
        }

        public boolean any() {
            return (server || client) && mask != 0;
        }
    }

    static boolean flag(Object v) {
        return Boolean.TRUE.equals(v) || (v instanceof String && "true".equalsIgnoreCase(((String) v).trim()));
    }

    /** A port 1024..65535 from an int or a string, else -1. */
    public static int port(Object v) {
        long p = -1;
        if (v instanceof Number)
            p = ((Number) v).longValue();
        else if (v instanceof String) {
            try {
                p = Long.parseLong(((String) v).trim());
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        return p >= PORT_MIN && p <= 65535 ? (int) p : -1;
    }

    /** "GGA,RMC,OTHER" -> mask; null (not sent) = all; unknown names are ignored. */
    public static int mask(Object v) {
        if (v == null)
            return ALL;
        int m = 0;
        for (String s : v.toString().split(",")) {
            final String k = s.trim().toUpperCase(java.util.Locale.ROOT);
            for (int i = 0; i < KINDS.length; i++)
                if (KINDS[i].equals(k))
                    m |= 1 << i;
        }
        return m;
    }

    public static String mask_text(int m) {
        final StringBuilder b = new StringBuilder();
        for (int i = 0; i < KINDS.length; i++) {
            if ((m & (1 << i)) == 0)
                continue;
            if (b.length() > 0)
                b.append(',');
            b.append(KINDS[i]);
        }
        return b.length() == 0 ? "none" : b.toString();
    }

    static String host(Object v) {
        if (!(v instanceof String))
            return "";
        final String s = ((String) v).trim();
        if (s.length() > HOST_MAX)
            return "";
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c <= ' ' || c >= 0x7f || c == '/' || c == '@')
                return ""; // a name or an address, not a URL
        }
        return s;
    }

    /** The options of a session; a switch whose port or host is not usable is off. */
    public static config from_args(Map<String, Object> a) {
        final int port = port(a.get(ARG_PORT) == null ? DEFAULT_PORT : a.get(ARG_PORT));
        final int cport = port(a.get(ARG_CLIENT_PORT) == null ? DEFAULT_PORT : a.get(ARG_CLIENT_PORT));
        final String h = host(a.get(ARG_CLIENT_HOST));
        final boolean server = flag(a.get(ARG_SERVER)) && port > 0;
        final boolean client = flag(a.get(ARG_CLIENT)) && cport > 0 && !h.isEmpty();
        return new config(server, flag(a.get(ARG_LAN)), port, client, h, cport, mask(a.get(ARG_SENTENCES)));
    }

    /** For the trace: switches and ports, never the client's host. */
    public static String for_log(config c) {
        return "output: server " + (c.server ? "on, port " + c.port + (c.lan ? ", other devices allowed" : ", this device only") : "off")
                + "; client " + (c.client ? "on, host (set), port " + c.client_port : "off") + "; sentences " + mask_text(c.mask);
    }

    /** The kind of a whole line "$TTSSS,...*hh": GGA .. GLL by its last three name letters, else OTHER. */
    static int kind(byte[] b, int n) {
        int e = 1;
        while (e < n && b[e] != ',' && b[e] != '*')
            e++;
        final int len = e - 1;
        if (len == 5 && b[1] != 'P') {
            for (int i = 0; i < OTHER; i++) {
                final String k = KINDS[i];
                if (b[3] == k.charAt(0) && b[4] == k.charAt(1) && b[5] == k.charAt(2))
                    return i;
            }
        }
        return OTHER;
    }

    static int hex(int c) {
        if (c >= '0' && c <= '9')
            return c - '0';
        if (c >= 'A' && c <= 'F')
            return c - 'A' + 10;
        if (c >= 'a' && c <= 'f')
            return c - 'a' + 10;
        return -1;
    }

    /** "$...*hh" (no line end) with a matching checksum and a sentence name of A-Z / 0-9. */
    static boolean valid(byte[] b, int n) {
        if (n < 7 || b[0] != '$' || b[n - 3] != '*')
            return false;
        final int h1 = hex(b[n - 2]), h2 = hex(b[n - 1]);
        if (h1 < 0 || h2 < 0)
            return false;
        int x = 0;
        for (int i = 1; i < n - 3; i++)
            x ^= b[i];
        if (x != (h1 << 4 | h2))
            return false;
        int e = 1;
        while (e < n - 3 && b[e] != ',') {
            final byte c = b[e];
            if (!((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')))
                return false;
            e++;
        }
        return e - 1 >= 2 && e - 1 <= 10;
    }

    /** Line cutter state: the reader thread's only. */
    public static final class cutter {
        final byte[] line = new byte[LINE_MAX];
        int n = -1; // -1 = not in a line
        // written by the reader thread only, read for the status
        public volatile long lines_out, lines_bad, lines_off; // sent; damaged or too long; switched off
    }

    /** A new receiver link: the half line the old one ended in is not this link's (R10-C2). */
    public static void reset(cutter c) {
        if (c.n > 1)
            c.lines_bad++;
        c.n = -1;
    }

    /**
     * One read: the whole lines it completes, of the kinds in mask, appended to out as "...*hh\r\n".
     * A line longer than LINE_MAX, or with a byte that is not printable ASCII, is dropped; a '$'
     * inside a line starts a new one (a line cut short by the link).
     */
    public static void cut(cutter c, byte[] buf, int len, int mask, ByteArrayOutputStream out) {
        for (int i = 0; i < len; i++) {
            final byte b = buf[i];
            if (b == '$') {
                if (c.n > 1)
                    c.lines_bad++;
                c.line[0] = b;
                c.n = 1;
                continue;
            }
            if (c.n < 0)
                continue;
            if (b == '\r' || b == '\n') {
                if (c.n > 1) {
                    if (!valid(c.line, c.n)) {
                        c.lines_bad++;
                    } else if ((mask & (1 << kind(c.line, c.n))) == 0) {
                        c.lines_off++;
                    } else {
                        out.write(c.line, 0, c.n);
                        out.write('\r');
                        out.write('\n');
                        c.lines_out++;
                    }
                }
                c.n = -1;
                continue;
            }
            if (b < 0x20 || b >= 0x7f || c.n >= LINE_MAX) {
                c.lines_bad++;
                c.n = -1;
                continue;
            }
            c.line[c.n++] = b;
        }
    }

    /** A client whose buffer stayed full this long is closed (it takes nothing). */
    public static final long STUCK_NS = 30_000_000_000L;

    public static boolean stuck(long full_since_ns, long now_ns) {
        return full_since_ns != 0 && now_ns - full_since_ns >= STUCK_NS;
    }
}
