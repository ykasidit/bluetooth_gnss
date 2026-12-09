package com.clearevo.libbluetooth_gnss_service;

import java.util.List;

/*
 * RTCM 3 frame cutter (WP17), pure: takes whole, CRC-24Q-checked RTCM 3 frames out of the
 * receiver's byte stream (NMEA and UBX between them are skipped). A frame is 0xD3, 6 reserved
 * bits (0), a 10-bit length, the payload and a 24-bit CRC-24Q over header + payload (RTCM
 * 10403.x; the same framing as rx_frames.frame_len). The state is the reader thread's only.
 */
public final class rtcm_cut {
    private rtcm_cut() {
    }

    public static final int PAYLOAD_MAX = 1023;
    public static final int FRAME_MAX = PAYLOAD_MAX + 6;
    public static final int TYPES_MAX = 64; // message types counted per stream; more are "other"

    public static final class state {
        final byte[] buf = new byte[FRAME_MAX * 2];
        int n;
        // written by the reader thread only, read for the status
        public volatile long frames, bad, bytes;
        public final int[] type_ids = new int[TYPES_MAX];
        public final long[] type_counts = new long[TYPES_MAX];
        public volatile int types;
        public volatile long other_types;
    }

    /** A new receiver link: a half frame from the old one is not this link's. */
    public static void reset(state s) {
        s.n = 0;
    }

    /** The message number of a whole frame (first 12 bits of the payload), or -1. */
    public static int type_of(byte[] f) {
        if (f == null || f.length < 8)
            return -1;
        return ((f[3] & 0xff) << 4) | ((f[4] & 0xff) >> 4);
    }

    static void count(state s, int type) {
        for (int i = 0; i < s.types; i++) {
            if (s.type_ids[i] == type) {
                s.type_counts[i]++;
                return;
            }
        }
        if (s.types < TYPES_MAX) {
            s.type_ids[s.types] = type;
            s.type_counts[s.types] = 1;
            s.types++;
            return;
        }
        s.other_types++;
    }

    /** "1005,1074,1084" in the order first seen; "none" when none. */
    public static String types_text(state s) {
        final StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.types; i++) {
            if (b.length() > 0)
                b.append(',');
            b.append(s.type_ids[i]);
        }
        return b.length() == 0 ? "none" : b.toString();
    }

    /** One read: every whole frame it completes is appended to out as its own array. */
    public static void feed(state s, byte[] data, int len, List<byte[]> out) {
        int i = 0;
        while (i < len) {
            final int take = Math.min(len - i, s.buf.length - s.n);
            System.arraycopy(data, i, s.buf, s.n, take);
            s.n += take;
            i += take;
            scan(s, out);
        }
    }

    static void scan(state s, List<byte[]> out) {
        int p = 0;
        while (true) {
            while (p < s.n && (s.buf[p] & 0xff) != 0xd3)
                p++;
            if (s.n - p < 3)
                break;
            if ((s.buf[p + 1] & 0xfc) != 0) { // reserved bits must be 0: not a frame start
                p++;
                continue;
            }
            final int plen = ((s.buf[p + 1] & 0x03) << 8) | (s.buf[p + 2] & 0xff);
            final int total = plen + 6;
            if (s.n - p < total)
                break;
            final int crc = ((s.buf[p + 3 + plen] & 0xff) << 16) | ((s.buf[p + 4 + plen] & 0xff) << 8) | (s.buf[p + 5 + plen] & 0xff);
            if (plen < 2 || rx_frames.crc24q(s.buf, p, plen + 3) != crc) {
                s.bad++;
                p++;
                continue;
            }
            final byte[] f = new byte[total];
            System.arraycopy(s.buf, p, f, 0, total);
            out.add(f);
            s.frames++;
            s.bytes += total;
            count(s, type_of(f));
            p += total;
        }
        // keep from p: a frame start still waiting for its bytes
        if (p > 0) {
            System.arraycopy(s.buf, p, s.buf, 0, s.n - p);
            s.n -= p;
        }
    }

    /** A test and caster helper: a frame of type with payload filler bytes. */
    public static byte[] frame(int type, byte[] rest) {
        final int plen = 2 + (rest == null ? 0 : rest.length);
        final byte[] f = new byte[plen + 6];
        f[0] = (byte) 0xd3;
        f[1] = (byte) ((plen >> 8) & 0x03);
        f[2] = (byte) plen;
        f[3] = (byte) (type >> 4);
        f[4] = (byte) ((type & 0x0f) << 4);
        if (rest != null)
            System.arraycopy(rest, 0, f, 5, rest.length);
        final int crc = rx_frames.crc24q(f, 0, plen + 3);
        f[plen + 3] = (byte) (crc >> 16);
        f[plen + 4] = (byte) (crc >> 8);
        f[plen + 5] = (byte) crc;
        return f;
    }
}
