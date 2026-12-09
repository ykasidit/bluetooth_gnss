package com.clearevo.libbluetooth_gnss_service;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/*
 * NTRIP server output and the local caster (WP17), pure: options from the connect args, the
 * requests, how a caster's answer is read, the retry schedule, and the local caster's answers.
 *
 * Sources followed:
 *  - NTRIP 1.0 server request "SOURCE <password> /<mountpoint>" + "Source-Agent: NTRIP ..." and
 *    the answers "OK" / "ICY 200 OK" / "ERROR - Bad Password": BKG's NtripServer (GPL v2,
 *    ntripserver.c, the reference implementation of the NTRIP documents) and RTKLIB 2.4.3's
 *    stream.c reqntrip_s / rspntrip_s (BSD-2).
 *  - NTRIP 2.0 (RTCM 10410.1) server request "POST /<mountpoint> HTTP/1.1" with Host,
 *    Ntrip-Version: Ntrip/2.0, User-Agent, Authorization: Basic, Connection: close and
 *    Transfer-Encoding: chunked, data sent as HTTP chunks, answers "HTTP/1.1 200 OK" /
 *    "401 Unauthorized": BKG's NtripServer HTTP mode.
 *  - Local caster: a client's "GET /<mountpoint>" (with "Ntrip-Version: Ntrip/2.0" for 2.0),
 *    answered "ICY 200 OK" (1.0) or "HTTP/1.1 200 OK" + chunked gnss/data (2.0); "GET /" gets
 *    the sourcetable ("SOURCETABLE 200 OK" / Content-Type gnss/sourcetable) with one STR row
 *    (field order of the NTRIP 1.0 STR record) and ENDSOURCETABLE. Our own client
 *    (ntrip_conn_mgr) reads both forms.
 * Nothing here is logged with a host, mountpoint, user or password (for_log).
 */
public final class ntrip_server_rules {
    private ntrip_server_rules() {
    }

    public static final String ARG_ON = "ntrip_srv_on";
    public static final String ARG_HOST = "ntrip_srv_host";
    public static final String ARG_PORT = "ntrip_srv_port";
    public static final String ARG_MOUNT = "ntrip_srv_mount";
    public static final String ARG_USER = "ntrip_srv_user";
    public static final String ARG_PASS = "ntrip_srv_pass";
    public static final String ARG_VERSION = "ntrip_srv_version";
    public static final String ARG_TLS = "ntrip_srv_tls";
    public static final String ARG_CASTER_ON = "caster_on";
    public static final String ARG_CASTER_PORT = "caster_port";
    public static final String ARG_CASTER_LAN = "caster_lan";
    public static final String ARG_CASTER_MOUNT = "caster_mount";

    public static final int DEFAULT_PORT = 2101; // IANA "ntrip"
    public static final String DEFAULT_CASTER_MOUNT = "BTGNSS";
    public static final int MOUNT_MAX = 64;
    public static final int SECRET_MAX = 128;
    public static final String AGENT = "NTRIP BluetoothGNSS/1.0";

    public static final class config {
        public final boolean on, tls;
        public final int version; // 1 or 2
        public final String host, mount, user, pass; // never logged
        public final int port;

        config(boolean on, String host, int port, String mount, String user, String pass, int version, boolean tls) {
            this.on = on;
            this.host = host;
            this.port = port;
            this.mount = mount;
            this.user = user;
            this.pass = pass;
            this.version = version;
            this.tls = tls;
        }
    }

    public static final class caster_config {
        public final boolean on, lan;
        public final int port;
        public final String mount; // never logged

        caster_config(boolean on, boolean lan, int port, String mount) {
            this.on = on;
            this.lan = lan;
            this.port = port;
            this.mount = mount;
        }
    }

    /** A port 1..65535 for the caster we connect to; decimal digits only. */
    static int port_any(Object v) {
        final String s = v == null ? "" : v.toString().trim();
        if (s.isEmpty() || s.length() > 5)
            return -1;
        for (int i = 0; i < s.length(); i++)
            if (s.charAt(i) < '0' || s.charAt(i) > '9')
                return -1;
        final int p = Integer.parseInt(s);
        return p >= 1 && p <= 65535 ? p : -1;
    }

    /** A mountpoint: 1..64 of A-Z a-z 0-9 _ - . (what casters list in their tables). */
    public static String mount(Object v) {
        if (!(v instanceof String))
            return "";
        final String s = ((String) v).trim();
        if (s.isEmpty() || s.length() > MOUNT_MAX)
            return "";
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.'))
                return "";
        }
        return s;
    }

    /** A password or user: printable ASCII; for 1.0 also no blank (it ends the SOURCE word). */
    static String secret(Object v, boolean no_blank) {
        if (!(v instanceof String))
            return "";
        final String s = (String) v;
        if (s.length() > SECRET_MAX)
            return "";
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c < 0x20 || c >= 0x7f || (no_blank && c == ' '))
                return "";
        }
        return s;
    }

    static int version(Object v) {
        return "1".equals(v == null ? null : v.toString().trim()) ? 1 : 2;
    }

    /** The session's NTRIP server; off when a field is not usable (the settings check them). */
    public static config from_args(Map<String, Object> a) {
        final int ver = version(a.get(ARG_VERSION));
        final String host = nmea_out_rules.host(a.get(ARG_HOST));
        final int port = port_any(a.get(ARG_PORT) == null ? DEFAULT_PORT : a.get(ARG_PORT));
        final String m = mount(a.get(ARG_MOUNT));
        final String pass = secret(a.get(ARG_PASS), ver == 1);
        final String user = ver == 1 ? "" : secret(a.get(ARG_USER), false);
        final boolean on = nmea_out_rules.flag(a.get(ARG_ON)) && !host.isEmpty() && port > 0 && !m.isEmpty() && !pass.isEmpty()
                && (ver == 1 || user.indexOf(':') < 0);
        return new config(on, host, port, m, user, pass, ver, nmea_out_rules.flag(a.get(ARG_TLS)));
    }

    public static caster_config caster_from_args(Map<String, Object> a) {
        final int port = nmea_out_rules.port(a.get(ARG_CASTER_PORT) == null ? DEFAULT_PORT : a.get(ARG_CASTER_PORT));
        String m = mount(a.get(ARG_CASTER_MOUNT));
        if (m.isEmpty())
            m = DEFAULT_CASTER_MOUNT;
        return new caster_config(nmea_out_rules.flag(a.get(ARG_CASTER_ON)) && port > 0, nmea_out_rules.flag(a.get(ARG_CASTER_LAN)), port, m);
    }

    /** For the trace: switches, version, port; never the host, mountpoint, user or password. */
    public static String for_log(config c) {
        return "ntrip server: " + (c.on ? "on, NTRIP " + c.version + ".0, host (set), port " + c.port + ", mountpoint (set), tls " + (c.tls ? "on" : "off") : "off");
    }

    public static String caster_for_log(caster_config c) {
        return "local caster: " + (c.on ? "on, port " + c.port + (c.lan ? ", other devices allowed" : ", this device only") + ", mountpoint (set)" : "off");
    }

    // ---- requests ----

    public static byte[] request(config c) {
        final String r;
        if (c.version == 1) {
            r = "SOURCE " + c.pass + " /" + c.mount + "\r\nSource-Agent: " + AGENT + "\r\n\r\n";
        } else {
            final String auth = Base64.encodeToString((c.user + ":" + c.pass).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            r = "POST /" + c.mount + " HTTP/1.1\r\nHost: " + c.host + (c.port == 80 ? "" : ":" + c.port) + "\r\nNtrip-Version: Ntrip/2.0\r\nUser-Agent: "
                    + AGENT + "\r\nAuthorization: Basic " + auth + "\r\nConnection: close\r\nTransfer-Encoding: chunked\r\n\r\n";
        }
        return r.getBytes(StandardCharsets.ISO_8859_1);
    }

    /** One HTTP chunk: hex length, CR LF, the bytes, CR LF. */
    public static byte[] chunk(byte[] b, int off, int n) {
        final byte[] h = (Integer.toHexString(n) + "\r\n").getBytes(StandardCharsets.ISO_8859_1);
        final byte[] out = new byte[h.length + n + 2];
        System.arraycopy(h, 0, out, 0, h.length);
        System.arraycopy(b, off, out, h.length, n);
        out[out.length - 2] = '\r';
        out[out.length - 1] = '\n';
        return out;
    }

    // ---- answers ----

    public static final String OK = "ok", BAD_PASSWORD = "bad_password", MOUNT_TAKEN = "mount_taken", NOT_FOUND = "not_found",
            REFUSED = "refused", NO_ANSWER = "no_answer", NOT_NTRIP = "not_ntrip";

    static int http_code(String l) {
        if (!l.startsWith("HTTP/1."))
            return -1;
        final String[] p = l.split(" ");
        if (p.length < 2 || p[1].length() != 3)
            return -1;
        try {
            return Integer.parseInt(p[1]);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** The caster's first answer line (CR LF cut), read as one of the codes above. */
    public static String answer(String line) {
        if (line == null)
            return NO_ANSWER;
        final String l = line.trim();
        if (l.isEmpty())
            return NO_ANSWER;
        final String u = l.toUpperCase(Locale.ROOT);
        if (u.contains("BAD PASSWORD"))
            return BAD_PASSWORD;
        if (u.contains("MOUNT POINT TAKEN") || u.contains("MOUNT POINT INVALID") || u.contains("MOUNTPOINT TAKEN"))
            return MOUNT_TAKEN;
        if (u.equals("OK") || u.startsWith("ICY 200 OK"))
            return OK;
        final int code = http_code(u);
        if (code == 200)
            return OK;
        if (code == 401 || code == 403)
            return BAD_PASSWORD;
        if (code == 409)
            return MOUNT_TAKEN;
        if (code == 404)
            return NOT_FOUND;
        if (code > 0 || u.startsWith("ERROR"))
            return REFUSED;
        return NOT_NTRIP;
    }

    /** The status line shown in Output status for an answer code. */
    public static String reason_text(String code) {
        switch (code) {
            case OK: return "accepted";
            case BAD_PASSWORD: return "the caster refused the password";
            case MOUNT_TAKEN: return "the mountpoint is taken or not allowed";
            case NOT_FOUND: return "the caster does not know this mountpoint";
            case NO_ANSWER: return "no answer from the caster";
            case NOT_NTRIP: return "the answer was not NTRIP";
            default: return "the caster refused";
        }
    }

    // ---- retries ----

    public static final long[] RETRY_MS = {5_000, 10_000, 20_000, 40_000, 60_000};
    public static final long STEADY_NS = 60_000_000_000L; // a stream that held this long starts the schedule again

    /** The wait after the fails-th failure in a row (1 = the first). */
    public static long retry_ms(int fails) {
        if (fails <= 0)
            return RETRY_MS[0];
        return RETRY_MS[Math.min(fails, RETRY_MS.length) - 1];
    }

    // ---- local caster ----

    public static final int REQUEST_LINES_MAX = 32;
    public static final int REQUEST_LINE_MAX = 1024;

    /** What a client asked for. */
    public static final class request {
        public final boolean ok, v2, table;
        public final String mount;

        request(boolean ok, boolean v2, boolean table, String mount) {
            this.ok = ok;
            this.v2 = v2;
            this.table = table;
            this.mount = mount;
        }
    }

    /** The client's request lines (up to the blank line): "GET /<mount> HTTP/1.x" + headers. */
    public static request parse_request(List<String> lines) {
        if (lines == null || lines.isEmpty())
            return new request(false, false, false, "");
        final String[] p = lines.get(0).trim().split(" +");
        if (p.length < 2 || !"GET".equals(p[0]) || !p[1].startsWith("/") || (p.length >= 3 && !p[2].startsWith("HTTP/1.")))
            return new request(false, false, false, "");
        boolean v2 = false;
        for (int i = 1; i < lines.size(); i++) {
            final String h = lines.get(i);
            final int c = h.indexOf(':');
            if (c > 0 && h.substring(0, c).trim().equalsIgnoreCase("Ntrip-Version") && h.substring(c + 1).trim().equalsIgnoreCase("Ntrip/2.0"))
                v2 = true;
        }
        String m = p[1].substring(1);
        final int q = m.indexOf('?');
        if (q >= 0)
            m = m.substring(0, q);
        if (m.isEmpty())
            return new request(true, v2, true, "");
        final String ok = mount(m);
        return new request(!ok.isEmpty(), v2, false, ok);
    }

    /** The answer before the data of mount. */
    public static byte[] answer_stream(boolean v2) {
        final String r = v2
                ? "HTTP/1.1 200 OK\r\nNtrip-Version: Ntrip/2.0\r\nServer: " + AGENT + "\r\nContent-Type: gnss/data\r\nCache-Control: no-store, no-cache, max-age=0\r\nConnection: close\r\nTransfer-Encoding: chunked\r\n\r\n"
                : "ICY 200 OK\r\nServer: " + AGENT + "\r\n\r\n";
        return r.getBytes(StandardCharsets.ISO_8859_1);
    }

    /** The sourcetable: one STR row for our mountpoint (no position: none is published). */
    public static byte[] answer_table(boolean v2, String mount, String types) {
        final String body = "STR;" + mount + ";" + mount + ";RTCM 3;" + (types == null || "none".equals(types) ? "" : types)
                + ";0;GNSS;none;;0.00;0.00;0;0;Bluetooth GNSS;none;N;N;0;\r\nENDSOURCETABLE\r\n";
        final int n = body.getBytes(StandardCharsets.ISO_8859_1).length;
        final String head = v2
                ? "HTTP/1.1 200 OK\r\nNtrip-Version: Ntrip/2.0\r\nServer: " + AGENT + "\r\nContent-Type: gnss/sourcetable\r\nContent-Length: " + n + "\r\nConnection: close\r\n\r\n"
                : "SOURCETABLE 200 OK\r\nServer: " + AGENT + "\r\nContent-Type: text/plain\r\nContent-Length: " + n + "\r\n\r\n";
        return (head + body).getBytes(StandardCharsets.ISO_8859_1);
    }

    /** CLIENTS_MAX clients are connected. */
    public static byte[] answer_full() {
        return "HTTP/1.1 503 Service Unavailable\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);
    }

    public static byte[] answer_bad() {
        return "HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);
    }
}
