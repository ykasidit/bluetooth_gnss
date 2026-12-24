package com.clearevo.libbluetooth_gnss_service;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/**
 * The raw recorder's file format and rules (docs/live_data_spec.md section 3), pure: raw_rec is the shell.
 * A segment = batches: magic "RB01", u32 payload length, u32 CRC-32 of the payload, payload; little-endian.
 * The first batch's payload is the header (JSON), the others are u64 wall ms, u64 monotonic ms, then records:
 * u32 ms since the batch start, u8 kind, u8 channel, u16 flags, u32 length, bytes.
 */
public final class raw_format {
    private raw_format() {
    }

    // record kinds
    public static final int RX = 1; // from the receiver; flags = the parser's protocol hint
    public static final int CORR = 2; // corrections that came in
    public static final int TX = 3; // sent to the receiver (never the forwarded corrections)
    public static final int UP = 4; // sent to the caster
    public static final int MARK = 5; // UTF-8: connected, link lost, dropped N ...

    static final byte[] MAGIC = {'R', 'B', '0', '1'};
    static final int FRAME = 12; // magic, length, CRC
    static final int TIMES = 16; // a data batch's two clocks
    static final int REC = 12; // a record before its bytes
    /** A batch's payload at most: the writer splits, the reader takes a longer length for damage. */
    static final int PAYLOAD_MAX = 1 << 20;
    /** One record's bytes at most (a longer read becomes several records of its kind). */
    static final int BYTES_MAX = 256 * 1024;

    public static final long SEGMENT_BYTES = 32L * 1000 * 1000;
    public static final long SEGMENT_MS = 3600_000L;
    public static final long KEEP_MS = 24 * 3600_000L;
    public static final long KEEP_BYTES = 500L * 1000 * 1000;

    /** One record: `at_ms` on the monotonic clock. */
    public static final class rec {
        public final long at_ms;
        public final int kind;
        public final int channel;
        public final int flags;
        public final byte[] bytes;

        public rec(long at_ms, int kind, int channel, int flags, byte[] bytes) {
            this.at_ms = at_ms;
            this.kind = kind;
            this.channel = channel;
            this.flags = flags;
            this.bytes = bytes;
        }
    }

    /** A batch as read: the header's text, or the records with the batch's two clocks. */
    public static final class batch {
        public final @Nullable String header;
        public final long wall_ms;
        public final long mono_ms;
        public final List<rec> recs;

        batch(@Nullable String header, long wall_ms, long mono_ms, List<rec> recs) {
            this.header = header;
            this.wall_ms = wall_ms;
            this.mono_ms = mono_ms;
            this.recs = recs;
        }
    }

    // ---- writing ----

    static byte[] frame(byte[] payload) {
        final CRC32 c = new CRC32();
        c.update(payload, 0, payload.length);
        return ByteBuffer.allocate(FRAME + payload.length).order(ByteOrder.LITTLE_ENDIAN)
                .put(MAGIC).putInt(payload.length).putInt((int) c.getValue()).put(payload).array();
    }

    public static byte[] header(String app, String version, String install, String boot, long seq, long wall_ms, long mono_ms, String source) {
        final String j = "{\"v\":1,\"app\":" + quoted(app) + ",\"version\":" + quoted(version) + ",\"install\":" + quoted(install)
                + ",\"boot\":" + quoted(boot) + ",\"seq\":" + seq + ",\"wall_ms\":" + wall_ms + ",\"mono_ms\":" + mono_ms
                + ",\"source\":" + quoted(source) + "}";
        return frame(j.getBytes(StandardCharsets.UTF_8));
    }

    /** A segment of a DEMO replay, by its header. */
    public static boolean is_demo(String header) {
        return header.endsWith(",\"source\":\"" + bluetooth_gnss_service.SOURCE_DEMO + "\"}");
    }

    static String quoted(String s) {
        final StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c == '"' || c == '\\')
                b.append('\\').append(c);
            else if (c < 0x20)
                b.append(String.format(Locale.US, "\\u%04x", (int) c));
            else
                b.append(c);
        }
        return b.append('"').toString();
    }

    /** How many of recs[from..] fit one batch; at least one (a record's bytes are at most BYTES_MAX). */
    static int batch_fit(List<rec> recs, int from) {
        int n = 0;
        long size = TIMES;
        for (int i = from; i < recs.size(); i++) {
            size += REC + recs.get(i).bytes.length;
            if (size > PAYLOAD_MAX && n > 0)
                break;
            n++;
        }
        return n;
    }

    /** One batch of recs[from, to); wall_minus_mono: the phone's clock less the monotonic one now. */
    public static byte[] data(List<rec> recs, int from, int to, long wall_minus_mono) {
        int size = TIMES;
        long start = Long.MAX_VALUE; // the producers are several threads: the first in the queue may not be the oldest
        for (rec r : recs.subList(from, to)) {
            size += REC + r.bytes.length;
            start = Math.min(start, r.at_ms);
        }
        final ByteBuffer b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        b.putLong(start + wall_minus_mono).putLong(start);
        for (rec r : recs.subList(from, to))
            b.putInt((int) Math.min(r.at_ms - start, 0xffffffffL)).put((byte) r.kind).put((byte) r.channel).putShort((short) r.flags)
                    .putInt(r.bytes.length).put(r.bytes);
        return frame(b.array());
    }

    // ---- reading ----

    /** A segment being read, plain (the caller inflates a .gz). Memory: two batches at most. */
    public static final class reader {
        final InputStream in;
        byte[] buf = new byte[64 * 1024];
        int pos; // the next byte to look at
        int end; // the bytes held
        long at; // the stream's offset of buf[0]
        boolean eof;
        /** Bytes that belong to no good batch. */
        public long skipped;
        /** The offset just after the last good batch. */
        public long good_end;

        public reader(InputStream in) {
            this.in = in;
        }
    }

    /** Makes n bytes available at r.pos; false at the stream's end, or where a damaged .gz ends. */
    static boolean need(reader r, int n) {
        if (r.end - r.pos >= n)
            return true;
        if (r.pos > 0 && (r.buf.length - r.pos < n || r.pos == r.end)) {
            System.arraycopy(r.buf, r.pos, r.buf, 0, r.end - r.pos);
            r.at += r.pos;
            r.end -= r.pos;
            r.pos = 0;
        }
        if (r.buf.length < n)
            r.buf = java.util.Arrays.copyOf(r.buf, Math.max(n, r.buf.length * 2));
        while (!r.eof && r.end - r.pos < n) {
            int k;
            try {
                k = r.in.read(r.buf, r.end, r.buf.length - r.end);
            } catch (IOException e) {
                k = -1; // a cut or damaged .gz: what came before stands
            }
            if (k < 0)
                r.eof = true;
            else
                r.end += k;
        }
        return r.end - r.pos >= n;
    }

    /** The next good batch, null at the end. Torn and damaged batches are skipped by looking for the next magic. */
    public static @Nullable batch next(reader r) {
        while (need(r, FRAME)) {
            if (r.buf[r.pos] != MAGIC[0] || r.buf[r.pos + 1] != MAGIC[1] || r.buf[r.pos + 2] != MAGIC[2] || r.buf[r.pos + 3] != MAGIC[3]) {
                skip(r, 1);
                continue;
            }
            final ByteBuffer f = ByteBuffer.wrap(r.buf, r.pos, FRAME).order(ByteOrder.LITTLE_ENDIAN);
            final int len = f.getInt(r.pos + 4), crc = f.getInt(r.pos + 8);
            if (len < 0 || len > PAYLOAD_MAX || !need(r, FRAME + len)) {
                skip(r, 1); // a false length: the batches it covers are looked for from here
                continue;
            }
            final CRC32 c = new CRC32();
            c.update(r.buf, r.pos + FRAME, len);
            final batch b = (int) c.getValue() == crc ? payload(r.buf, r.pos + FRAME, len, r.at + r.pos == 0) : null;
            if (b == null) {
                skip(r, 1);
                continue;
            }
            r.pos += FRAME + len;
            r.good_end = r.at + r.pos;
            return b;
        }
        r.skipped += r.end - r.pos;
        r.pos = r.end;
        return null;
    }

    static void skip(reader r, int n) {
        r.pos += n;
        r.skipped += n;
    }

    static @Nullable batch payload(byte[] a, int off, int len, boolean first) {
        final ByteBuffer b = ByteBuffer.wrap(a, off, len).order(ByteOrder.LITTLE_ENDIAN);
        if (first && len > 4 && a[off] == '{' && a[off + 1] == '"' && a[off + 2] == 'v' && a[off + 3] == '"')
            return new batch(new String(a, off, len, StandardCharsets.UTF_8), 0, 0, List.of());
        if (len < TIMES)
            return null;
        final long wall = b.getLong(), mono = b.getLong();
        final ArrayList<rec> l = new ArrayList<>();
        while (b.hasRemaining()) {
            if (b.remaining() < REC)
                return null;
            final long ms = b.getInt() & 0xffffffffL;
            final int kind = b.get() & 0xff, channel = b.get() & 0xff, flags = b.getShort() & 0xffff, n = b.getInt();
            if (n < 0 || n > b.remaining())
                return null;
            final byte[] v = new byte[n];
            b.get(v);
            l.add(new rec(mono + ms, kind, channel, flags, v));
        }
        return new batch(null, wall, mono, l);
    }

    // ---- names ----

    public static final String PLAIN = ".rawseg", GZ = ".rawseg.gz", TMP = ".rawseg.gz.tmp";
    static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss", Locale.US);
    static final Pattern NAME = Pattern.compile("raw_(\\d{8}-\\d{6})_(\\d{1,18})\\.rawseg(\\.gz(?:\\.tmp)?)?");

    public static final class name {
        public final long start_ms; // the phone's clock as the segment was opened
        public final long seq;
        public final boolean gz;
        public final boolean tmp;

        name(long start_ms, long seq, boolean gz, boolean tmp) {
            this.start_ms = start_ms;
            this.seq = seq;
            this.gz = gz;
            this.tmp = tmp;
        }
    }

    public static String name_of(long wall_ms, long seq) {
        return "raw_" + STAMP.format(LocalDateTime.ofEpochSecond(Math.floorDiv(wall_ms, 1000L), 0, ZoneOffset.UTC)) + "_" + seq + PLAIN;
    }

    /** What a file name says, null when it is no segment's. */
    public static @Nullable name parse_name(String s) {
        final Matcher m = NAME.matcher(s);
        if (!m.matches())
            return null;
        final String stamp = m.group(1), seq = m.group(2), ext = m.group(3);
        if (stamp == null || seq == null)
            return null;
        try {
            return new name(LocalDateTime.parse(stamp, STAMP).toEpochSecond(ZoneOffset.UTC) * 1000L, Long.parseLong(seq),
                    ext != null, ext != null && ext.endsWith(".tmp"));
        } catch (DateTimeException e) {
            return null;
        }
    }

    // ---- what is kept ----

    /** A segment on disk; end_ms: when its last data came, on the clock `now` of retention() is read from. */
    public static final class seg {
        public final String name;
        public final long seq;
        public final long bytes;
        public final long end_ms;
        public final boolean open;

        public seg(String name, long seq, long bytes, long end_ms, boolean open) {
            this.name = name;
            this.seq = seq;
            this.bytes = bytes;
            this.end_ms = end_ms;
            this.open = open;
        }
    }

    /**
     * When each segment (in seq order) really ended, as far as can be told: the phone's clock may have been wrong
     * while one was written, their order never is. One dated earlier than a segment before it ended no earlier than that
     * one (the clock was behind); one dated ahead of `now` ended before the next one did, and is taken for new when
     * there is none.
     */
    static long[] ends(List<seg> l, long now) {
        final long[] e = new long[l.size()];
        long run = Long.MIN_VALUE;
        for (int i = 0; i < e.length; i++)
            if (l.get(i).end_ms <= now)
                e[i] = run = Math.max(run, l.get(i).end_ms);
        long next = now;
        for (int i = e.length - 1; i >= 0; i--) {
            if (l.get(i).end_ms > now)
                e[i] = next;
            next = e[i];
        }
        return e;
    }

    /**
     * The segments to delete, oldest (lowest seq) first: whose last data is over keep_ms old, then the oldest until
     * the rest is within `cap` and `free` (now) reaches `floor`. The open one never.
     */
    public static List<String> retention(List<seg> all, long now, long keep_ms, long cap, long free, long floor) {
        final ArrayList<seg> l = new ArrayList<>(all);
        l.sort((a, b) -> Long.compare(a.seq, b.seq));
        final long[] e = ends(l, now);
        long total = 0;
        for (seg s : l)
            total += s.bytes;
        final ArrayList<String> out = new ArrayList<>();
        long room = free;
        for (int i = 0; i < l.size(); i++) {
            final seg s = l.get(i);
            if (s.open)
                continue;
            if (now - e[i] <= keep_ms && total <= cap && room >= floor)
                break;
            out.add(s.name);
            total -= s.bytes;
            room += s.bytes;
        }
        return out;
    }
}
