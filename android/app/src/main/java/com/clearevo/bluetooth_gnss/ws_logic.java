package com.clearevo.bluetooth_gnss;

import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;

// The few parts of RFC 6455 the share sender needs (batray_merge phase 6), pure: the client's opening request, the
// check of the server's answer, and the frame codec. A client masks every frame it sends (5.3); a frame from the
// server is refused when masked, fragmented (FIN clear or a continuation: the relay sends whole JSON messages),
// with RSV bits set (no extension was asked for), a control frame over 125 bytes or not final (5.5), an unknown
// opcode, or a payload over the caller's cap. No IO, no clock: share_sender is the shell.
public final class ws_logic {
    private ws_logic() {
    }

    public static final int OP_CONT = 0, OP_TEXT = 1, OP_BIN = 2, OP_CLOSE = 8, OP_PING = 9, OP_PONG = 10;
    static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    /** The longest header line, and how many lines, the answer to the opening request may have. */
    public static final int HEADER_LINE_MAX = 4096, HEADER_LINES_MAX = 64;

    /** The opening request. key16 = 16 random bytes from the caller. */
    public static String handshake(String host, String path, byte[] key16, String origin) {
        return "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + Base64.getEncoder().encodeToString(key16) + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "Origin: " + origin + "\r\n"
                + "User-Agent: BluetoothGNSS\r\n"
                + "\r\n";
    }

    /** The Sec-WebSocket-Accept the server must answer for our key (4.2.2). */
    public static String accept_of(byte[] key16) {
        try {
            final MessageDigest sha = MessageDigest.getInstance("SHA-1");
            final byte[] d = sha.digest((Base64.getEncoder().encodeToString(key16) + GUID).getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(d);
        } catch (NoSuchAlgorithmException e) {
            return ""; // every Java has SHA-1; an empty accept matches no answer
        }
    }

    /** Why the server's answer is not an accepted upgrade, or null when it is. headers: names in lower case. */
    public static @Nullable String handshake_error(String status_line, Map<String, String> headers, byte[] key16) {
        final String[] p = status_line.split(" ", 3);
        if (p.length < 2 || !p[0].startsWith("HTTP/1."))
            return "not http";
        if (!"101".equals(p[1]))
            return "status " + (p[1].matches("[0-9]{3}") ? p[1] : "?");
        final String up = headers.get("upgrade");
        if (up == null || !"websocket".equals(up.trim().toLowerCase(Locale.ROOT)))
            return "no upgrade";
        final String conn = headers.get("connection");
        if (conn == null || !conn.toLowerCase(Locale.ROOT).contains("upgrade"))
            return "no connection upgrade";
        final String acc = headers.get("sec-websocket-accept");
        if (acc == null || !acc.trim().equals(accept_of(key16)))
            return "bad accept";
        if (headers.containsKey("sec-websocket-extensions"))
            return "extension not asked for";
        return null;
    }

    /** One header line "Name: value" into the map (name lower-cased); false for a line that is not one. */
    public static boolean header_into(String line, Map<String, String> headers) {
        final int c = line.indexOf(':');
        if (c <= 0)
            return false;
        headers.put(line.substring(0, c).trim().toLowerCase(Locale.ROOT), line.substring(c + 1).trim());
        return true;
    }

    /** A final client frame: masked with mask4 (4 random bytes from the caller). */
    public static byte[] frame(int opcode, byte[] payload, byte[] mask4) {
        final int n = payload.length;
        final int hl = n < 126 ? 2 : n <= 0xffff ? 4 : 10;
        final byte[] out = new byte[hl + 4 + n];
        out[0] = (byte) (0x80 | (opcode & 0x0f));
        if (n < 126) {
            out[1] = (byte) (0x80 | n);
        } else if (n <= 0xffff) {
            out[1] = (byte) (0x80 | 126);
            out[2] = (byte) (n >>> 8);
            out[3] = (byte) n;
        } else {
            out[1] = (byte) (0x80 | 127);
            for (int i = 0; i < 8; i++)
                out[2 + i] = (byte) (((long) n) >>> (56 - 8 * i));
        }
        System.arraycopy(mask4, 0, out, hl, 4);
        for (int i = 0; i < n; i++)
            out[hl + 4 + i] = (byte) (payload[i] ^ mask4[i & 3]);
        return out;
    }

    public static byte[] text_frame(String s, byte[] mask4) {
        return frame(OP_TEXT, s.getBytes(StandardCharsets.UTF_8), mask4);
    }

    /** A close frame with its status code (and no reason text). */
    public static byte[] close_frame(int code, byte[] mask4) {
        return frame(OP_CLOSE, new byte[]{(byte) (code >>> 8), (byte) code}, mask4);
    }

    /** What the bytes at the head of a buffer hold: a whole frame, not yet one (need), or an error. */
    public static final class parsed {
        public static final int NEED = 0, FRAME = 1, ERROR = 2;
        public final int kind, opcode, used;
        public final byte[] payload;
        public final String error;

        parsed(int kind, int opcode, int used, byte[] payload, String error) {
            this.kind = kind;
            this.opcode = opcode;
            this.used = used;
            this.payload = payload;
            this.error = error;
        }
    }

    static final parsed NEED = new parsed(parsed.NEED, -1, 0, new byte[0], "");

    static parsed err(String why) {
        return new parsed(parsed.ERROR, -1, 0, new byte[0], why);
    }

    /** The first frame of buf[0, len) from the server. */
    public static parsed parse(byte[] buf, int len, int payload_max) {
        if (len < 2)
            return NEED;
        final int b0 = buf[0] & 0xff, b1 = buf[1] & 0xff;
        final boolean fin = (b0 & 0x80) != 0;
        final int op = b0 & 0x0f;
        if ((b0 & 0x70) != 0)
            return err("rsv bits");
        if ((b1 & 0x80) != 0)
            return err("masked frame from the server");
        if (op != OP_TEXT && op != OP_BIN && op != OP_CLOSE && op != OP_PING && op != OP_PONG)
            return err(op == OP_CONT ? "fragmented" : "opcode " + op);
        if (!fin)
            return err("fragmented");
        long n = b1 & 0x7f;
        int hl = 2;
        if (n == 126) {
            if (len < 4)
                return NEED;
            n = ((buf[2] & 0xffL) << 8) | (buf[3] & 0xffL);
            hl = 4;
        } else if (n == 127) {
            if (len < 10)
                return NEED;
            n = 0;
            for (int i = 0; i < 8; i++)
                n = (n << 8) | (buf[2 + i] & 0xffL);
            if (n < 0)
                return err("length");
            hl = 10;
        }
        if (op >= OP_CLOSE && n > 125)
            return err("control frame over 125 bytes");
        if (n > payload_max)
            return err("frame over " + payload_max + " bytes");
        if (len < hl + n)
            return NEED;
        final byte[] p = new byte[(int) n];
        System.arraycopy(buf, hl, p, 0, (int) n);
        return new parsed(parsed.FRAME, op, hl + (int) n, p, "");
    }

    /** The status code of a close frame's payload, 1005 (none given) when it has none. */
    public static int close_code(byte[] payload) {
        return payload.length >= 2 ? ((payload[0] & 0xff) << 8) | (payload[1] & 0xff) : 1005;
    }
}
