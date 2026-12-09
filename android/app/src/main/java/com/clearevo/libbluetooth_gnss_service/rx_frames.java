package com.clearevo.libbluetooth_gnss_service;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/*
 * The Receiver data page's framer: the bytes the receiver sent, cut into lines for a person to
 * read. Pure (no IO, no clock): the state struct is passed in, the caller owns it and feeds it
 * from one thread. NMEA / text lines as text; UBX (checksum checked) and RTCM 3 (CRC-24Q
 * checked) frames as hex with their name; anything else as hex runs. A few UBX replies a person
 * reads after sending a command are decoded here (ACK, MON-VER, INF); NAV-PVT and Qstarz come
 * decoded from the Rust parser's objects (summary()).
 *
 * The lines can hold positions: they go to the page only, never to the trace or logcat.
 */
public final class rx_frames {

    public static final int PEND_MAX = 16 * 1024; // > the largest UBX frame we take (8 + 8192)
    public static final int UBX_PAYLOAD_MAX = 8192; // as the Rust parser (gnss_parser.rs)
    public static final int LINE_MAX = 256; // NMEA allows 82; proprietary lines run longer
    public static final int BIN_RUN_MAX = 32; // bytes per hex line of unframed binary
    public static final int HEX_MAX = 64; // bytes shown per frame, the rest counted
    // whole frames for the messages the page decodes on a tap (WP15, Dart rx_decode.dart): NAV-PVT
    // (100 B), NAV-SAT (16 + 12 per satellite), MON-VER (48 + 30 per extension), ACK; bounded so
    // the page's 2000 lines stay a few MB at most
    public static final int HEX_DECODE_MAX = 1024;

    static boolean ubx_decoded(int cls, int id) {
        return (cls == 0x01 && (id == 0x07 || id == 0x35)) || (cls == 0x0a && id == 0x04) || cls == 0x05;
    }

    public static final int CS_NONE = 0, CS_OK = 1, CS_BAD = -1;

    // one line for the page
    public static final class item {
        public final String kind; // nmea text ubx rtcm qstarz bin decoded
        public final String id; // GPGGA, UBX NAV-PVT, RTCM3 1005, text, binary ...
        public final String text; // the line, or hex for binary
        public final String info; // decoded summary, "" when none
        public final long ts; // wall-clock ms of the read (shown only)
        public final int cs; // NMEA checksum: CS_OK, CS_BAD, CS_NONE
        public final int n; // bytes on the wire

        public item(String kind, String id, String text, String info, long ts, int cs, int n) {
            this.kind = kind;
            this.id = id;
            this.text = text;
            this.info = info;
            this.ts = ts;
            this.cs = cs;
            this.n = n;
        }
    }

    public static final class state {
        final byte[] buf = new byte[PEND_MAX];
        int len = 0;
    }

    public static void reset(state s) {
        s.len = 0;
    }

    static final int NEED = 0, NOT = -1;

    /** Bytes as read from the receiver; complete lines and frames are added to out. */
    public static void feed(state s, byte[] data, int n, int hint, long ts, List<item> out) {
        if (data == null || n <= 0)
            return;
        n = Math.min(n, data.length);
        if (hint == 1) {
            // Qstarz BLE: one notification is one chunk of a binary packet
            out.add(new item("qstarz", "QSTARZ BLE", hex(data, 0, n), "", ts, CS_NONE, n));
            return;
        }
        int off = 0;
        while (off < n) {
            final int k = Math.min(n - off, PEND_MAX - s.len);
            System.arraycopy(data, off, s.buf, s.len, k);
            s.len += k;
            off += k;
            process(s, ts, out);
        }
    }

    static boolean printable(int b) {
        return b >= 0x20 && b <= 0x7e;
    }

    static void process(state s, long ts, List<item> out) {
        final byte[] b = s.buf;
        int i = 0;
        int js = -1; // start of a run of unframed bytes
        while (i < s.len) {
            final int r = frame_len(b, i, s.len);
            if (r == NEED && s.len < PEND_MAX)
                break; // wait for more bytes
            if (r > 0) {
                if (js >= 0)
                    add(out, run_item(b, js, i, ts));
                js = -1;
                out.add(frame_item(b, i, r, ts));
                i += r;
                continue;
            }
            // not a frame start (or one that cannot fit): an unframed byte
            if (js < 0)
                js = i;
            final int c = b[i] & 0xff;
            i++;
            if (c == '\n') {
                add(out, run_item(b, js, i, ts));
                js = -1;
            } else if (i - js >= LINE_MAX || (i - js >= BIN_RUN_MAX && !all_printable(b, js, i))) {
                add(out, run_item(b, js, i, ts));
                js = -1;
            }
        }
        final int keep = js >= 0 ? js : i;
        System.arraycopy(b, keep, b, 0, s.len - keep);
        s.len -= keep;
    }

    static void add(List<item> out, item x) {
        if (x != null)
            out.add(x);
    }

    static boolean all_printable(byte[] b, int from, int to) {
        for (int i = from; i < to; i++) {
            final int c = b[i] & 0xff;
            if (!printable(c) && c != '\r' && c != '\n')
                return false;
        }
        return true;
    }

    /** > 0: a complete frame of that length at i; NEED: may be one, more bytes needed; NOT. */
    static int frame_len(byte[] b, int i, int len) {
        final int c = b[i] & 0xff;
        if (c == '$' || c == '!') {
            final int end = Math.min(len, i + LINE_MAX);
            for (int k = i + 1; k < end; k++) {
                final int x = b[k] & 0xff;
                if (x == '\n')
                    return k + 1 - i;
                if (!printable(x) && x != '\r')
                    return NOT;
            }
            return end == i + LINE_MAX ? NOT : NEED;
        }
        if (c == 0xb5) {
            if (len - i < 2)
                return NEED;
            if ((b[i + 1] & 0xff) != 0x62)
                return NOT;
            if (len - i < 6)
                return NEED;
            final int pl = (b[i + 4] & 0xff) | ((b[i + 5] & 0xff) << 8);
            if (pl > UBX_PAYLOAD_MAX)
                return NOT;
            final int total = 8 + pl;
            if (len - i < total)
                return NEED;
            final int[] ck = ubx_ck(b, i + 2, 4 + pl);
            if ((b[i + 6 + pl] & 0xff) != ck[0] || (b[i + 7 + pl] & 0xff) != ck[1])
                return NOT;
            return total;
        }
        if (c == 0xd3) {
            if (len - i < 3)
                return NEED;
            if ((b[i + 1] & 0xfc) != 0)
                return NOT;
            final int pl = ((b[i + 1] & 0x03) << 8) | (b[i + 2] & 0xff);
            final int total = 6 + pl;
            if (len - i < total)
                return NEED;
            final int crc = crc24q(b, i, 3 + pl);
            final int got = ((b[i + 3 + pl] & 0xff) << 16) | ((b[i + 4 + pl] & 0xff) << 8) | (b[i + 5 + pl] & 0xff);
            return crc == got ? total : NOT;
        }
        return NOT;
    }

    static item frame_item(byte[] b, int i, int n, long ts) {
        final int c = b[i] & 0xff;
        if (c == '$' || c == '!') {
            int e = i + n - 1; // the LF
            while (e > i && ((b[e - 1] & 0xff) == '\r'))
                e--;
            final String line = new String(b, i, e - i, StandardCharsets.US_ASCII);
            return new item("nmea", nmea_id(line), line, "", ts, nmea_cs(line), n);
        }
        if (c == 0xb5) {
            final int cls = b[i + 2] & 0xff, id = b[i + 3] & 0xff;
            final int pl = n - 8;
            return new item("ubx", "UBX " + ubx_name(cls, id), hex(b, i, n, ubx_decoded(cls, id) ? HEX_DECODE_MAX : HEX_MAX),
                    ubx_info(cls, id, b, i + 6, pl), ts, CS_OK, n);
        }
        final int pl = n - 6;
        final String id = pl >= 2 ? "RTCM3 " + ((((b[i + 3] & 0xff) << 4) | ((b[i + 4] & 0xff) >> 4))) : "RTCM3";
        return new item("rtcm", id, hex(b, i, n), "", ts, CS_OK, n);
    }

    // a run of unframed bytes: a text line when all printable, else hex; null when only CR/LF
    static item run_item(byte[] b, int from, int to, long ts) {
        int e = to;
        while (e > from && ((b[e - 1] & 0xff) == '\n' || (b[e - 1] & 0xff) == '\r'))
            e--;
        if (e == from)
            return null;
        if (all_printable(b, from, e) && !has(b, from, e, '\n'))
            return new item("text", "text", new String(b, from, e - from, StandardCharsets.US_ASCII), "", ts, CS_NONE, to - from);
        return new item("bin", "binary", hex(b, from, to - from), "", ts, CS_NONE, to - from);
    }

    static boolean has(byte[] b, int from, int to, int c) {
        for (int i = from; i < to; i++)
            if ((b[i] & 0xff) == c)
                return true;
        return false;
    }

    /** "GPGGA" from "$GPGGA,...", "PUBX" from "$PUBX,00,...", "?" when not a sentence name. */
    public static String nmea_id(String line) {
        int e = 1;
        while (e < line.length() && e <= 12 && line.charAt(e) != ',' && line.charAt(e) != '*')
            e++;
        final String id = line.substring(1, Math.min(e, line.length()));
        if (id.isEmpty() || id.length() > 10)
            return "?";
        for (int k = 0; k < id.length(); k++) {
            final char ch = id.charAt(k);
            if (!((ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9')))
                return "?";
        }
        return id;
    }

    /** The NMEA checksum: CS_OK / CS_BAD when the line ends in *hh, else CS_NONE. */
    public static int nmea_cs(String line) {
        final int star = line.lastIndexOf('*');
        if (star < 1 || star != line.length() - 3)
            return CS_NONE;
        final int want;
        try {
            want = Integer.parseInt(line.substring(star + 1), 16);
        } catch (NumberFormatException e) {
            return CS_NONE;
        }
        int x = 0;
        for (int k = 1; k < star; k++)
            x ^= line.charAt(k);
        return x == want ? CS_OK : CS_BAD;
    }

    /** UBX checksum (8-bit Fletcher) over n bytes from off: {CK_A, CK_B}. */
    public static int[] ubx_ck(byte[] b, int off, int n) {
        int a = 0, c = 0;
        for (int k = 0; k < n; k++) {
            a = (a + (b[off + k] & 0xff)) & 0xff;
            c = (c + a) & 0xff;
        }
        return new int[]{a, c};
    }

    /** CRC-24Q (RTCM 3), polynomial 0x1864CFB. */
    public static int crc24q(byte[] b, int off, int n) {
        int crc = 0;
        for (int k = 0; k < n; k++) {
            crc ^= (b[off + k] & 0xff) << 16;
            for (int j = 0; j < 8; j++) {
                crc <<= 1;
                if ((crc & 0x1000000) != 0)
                    crc ^= 0x1864cfb;
            }
        }
        return crc & 0xffffff;
    }

    static final char[] HEXC = "0123456789ABCDEF".toCharArray();

    /** "B5 62 01 07 ..." up to HEX_MAX bytes, then how many more. */
    public static String hex(byte[] b, int off, int n) {
        return hex(b, off, n, HEX_MAX);
    }

    public static String hex(byte[] b, int off, int n, int max) {
        final int m = Math.min(n, max);
        final StringBuilder sb = new StringBuilder(m * 3 + 24);
        for (int k = 0; k < m; k++) {
            if (k > 0)
                sb.append(' ');
            final int v = b[off + k] & 0xff;
            sb.append(HEXC[v >> 4]).append(HEXC[v & 15]);
        }
        if (n > m)
            sb.append(" ... (+").append(n - m).append(" bytes)");
        return sb.toString();
    }

    // u-blox protocol names (class, id) of the messages receivers commonly send or answer
    static final Object[][] UBX_NAMES = {
            {0x01, 0x02, "NAV-POSLLH"}, {0x01, 0x03, "NAV-STATUS"}, {0x01, 0x04, "NAV-DOP"},
            {0x01, 0x06, "NAV-SOL"}, {0x01, 0x07, "NAV-PVT"}, {0x01, 0x12, "NAV-VELNED"},
            {0x01, 0x14, "NAV-HPPOSLLH"}, {0x01, 0x21, "NAV-TIMEUTC"}, {0x01, 0x22, "NAV-CLOCK"},
            {0x01, 0x30, "NAV-SVINFO"}, {0x01, 0x35, "NAV-SAT"}, {0x01, 0x3c, "NAV-RELPOSNED"},
            {0x01, 0x43, "NAV-SIG"}, {0x01, 0x61, "NAV-EOE"},
            {0x02, 0x13, "RXM-SFRBX"}, {0x02, 0x15, "RXM-RAWX"}, {0x02, 0x32, "RXM-RTCM"},
            {0x04, 0x00, "INF-ERROR"}, {0x04, 0x01, "INF-WARNING"}, {0x04, 0x02, "INF-NOTICE"},
            {0x04, 0x03, "INF-TEST"}, {0x04, 0x04, "INF-DEBUG"},
            {0x05, 0x00, "ACK-NAK"}, {0x05, 0x01, "ACK-ACK"},
            {0x06, 0x00, "CFG-PRT"}, {0x06, 0x01, "CFG-MSG"}, {0x06, 0x08, "CFG-RATE"},
            {0x06, 0x09, "CFG-CFG"}, {0x06, 0x24, "CFG-NAV5"}, {0x06, 0x3e, "CFG-GNSS"},
            {0x06, 0x8a, "CFG-VALSET"}, {0x06, 0x8b, "CFG-VALGET"}, {0x06, 0x8c, "CFG-VALDEL"},
            {0x0a, 0x04, "MON-VER"}, {0x0a, 0x09, "MON-HW"}, {0x0a, 0x28, "MON-GNSS"},
            {0x0a, 0x36, "MON-COMMS"}, {0x0a, 0x38, "MON-RF"},
            {0x0d, 0x01, "TIM-TP"}, {0x10, 0x02, "ESF-MEAS"}, {0x10, 0x10, "ESF-STATUS"},
            {0x10, 0x15, "ESF-INS"}, {0x27, 0x03, "SEC-UNIQID"}, {0x28, 0x00, "HNR-PVT"},
    };

    public static String ubx_name(int cls, int id) {
        for (Object[] e : UBX_NAMES)
            if ((int) e[0] == cls && (int) e[1] == id)
                return (String) e[2];
        return String.format(Locale.US, "%02X-%02X", cls, id);
    }

    // the replies a person reads after sending a command; "" for the rest
    static String ubx_info(int cls, int id, byte[] b, int off, int n) {
        if (cls == 0x05 && (id == 0x00 || id == 0x01) && n == 2)
            return (id == 0x01 ? "accepted: " : "refused: ") + ubx_name(b[off] & 0xff, b[off + 1] & 0xff);
        if (cls == 0x0a && id == 0x04 && n >= 40) {
            final StringBuilder sb = new StringBuilder("software ").append(cstr(b, off, 30)).append(", hardware ").append(cstr(b, off + 30, 10));
            for (int k = off + 40; k + 30 <= off + n; k += 30) {
                final String ext = cstr(b, k, 30);
                if (!ext.isEmpty())
                    sb.append(", ").append(ext);
            }
            return sb.toString();
        }
        if (cls == 0x04 && n > 0)
            return cstr(b, off, Math.min(n, LINE_MAX));
        return "";
    }

    // a NUL-terminated ASCII field; anything not printable becomes '?'
    static String cstr(byte[] b, int off, int n) {
        final StringBuilder sb = new StringBuilder(n);
        for (int k = 0; k < n; k++) {
            final int c = b[off + k] & 0xff;
            if (c == 0)
                break;
            sb.append(printable(c) ? (char) c : '?');
        }
        return sb.toString().trim();
    }

    /** True for the parser objects the page shows decoded: UBX NAV-PVT and Qstarz packets. */
    public static boolean decoded_kind(JSONObject o) {
        if (o == null)
            return false;
        if ("ubx".equals(o.optString("type")) && "NAV-PVT".equals(o.optString("ubx_type")))
            return true;
        return o.has("fix_status") && o.has("rcr") && o.has("satellite_count_used");
    }

    /** One line from a decoded parser object (decoded_kind()); unknown values are "-". */
    public static item summary(JSONObject o, long ts) {
        if ("ubx".equals(o.optString("type"))) {
            final String t = String.format(Locale.US, "%s, %s sats, %s, MSL %s m, hAcc %s m, pDOP %s, %s",
                    o.optString("fix_type", "-"), num(o, "num_sv", 1, 0), latlon(o, "lat", "lon"),
                    num(o, "h_msl_mm", 1e-3, 1), num(o, "h_acc_mm", 1e-3, 2), num(o, "p_dop", 1, 2), utc(o));
            return new item("decoded", "NAV-PVT", t, "", ts, CS_NONE, 0);
        }
        final String fix = o.optString("fix_status_matched", num(o, "fix_status", 1, 0));
        final String t = String.format(Locale.US, "%s, %s of %s sats used, %s, height %s m, speed %s km/h, battery %s %%",
                fix, num(o, "satellite_count_used", 1, 0), num(o, "satellite_count_view", 1, 0), latlon(o, "latitude", "longitude"),
                num(o, "float_height_m", 1, 1), num(o, "float_speed_kmh", 1, 1), num(o, "battery_percent", 1, 0));
        return new item("decoded", "QSTARZ", t, "", ts, CS_NONE, 0);
    }

    static String num(JSONObject o, String key, double scale, int dec) {
        final double v = o.optDouble(key, Double.NaN);
        if (Double.isNaN(v) || Double.isInfinite(v))
            return "-";
        return String.format(Locale.US, "%." + dec + "f", v * scale);
    }

    static String latlon(JSONObject o, String lat_key, String lon_key) {
        final double lat = o.optDouble(lat_key, Double.NaN), lon = o.optDouble(lon_key, Double.NaN);
        if (Double.isNaN(lat) || Double.isNaN(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180)
            return "position -";
        return String.format(Locale.US, "%.7f %s %.7f %s", Math.abs(lat), lat < 0 ? "S" : "N", Math.abs(lon), lon < 0 ? "W" : "E");
    }

    static String utc(JSONObject o) {
        if (!o.has("year") || !o.has("month") || !o.has("day") || !o.has("hour") || !o.has("min") || !o.has("sec"))
            return "time -";
        return String.format(Locale.US, "%04d-%02d-%02d %02d:%02d:%02d UTC", o.optInt("year"), o.optInt("month"), o.optInt("day"),
                o.optInt("hour"), o.optInt("min"), o.optInt("sec"));
    }
}
