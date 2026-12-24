package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.jspecify.annotations.Nullable;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** The raw recorder's format and rules (docs/live_data_spec.md section 3). */
public class test_raw_format {
    static final long H = 3600_000L, MB = 1000_000L, WALL = 1_798_100_000_000L;

    static byte[] segment(int batches, int recs, Random rnd, List<raw_format.rec> made) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(raw_format.header("A \"q\"\\\n", "1", "i", "7", 3, WALL, 1000, "demo"));
        for (int b = 0; b < batches; b++) {
            final ArrayList<raw_format.rec> l = new ArrayList<>();
            for (int i = 0; i < recs; i++) {
                final byte[] v = new byte[rnd.nextInt(40)];
                rnd.nextBytes(v);
                if (v.length > 8 && i % 3 == 0)
                    System.arraycopy(raw_format.MAGIC, 0, v, 2, 4); // the magic may stand in the data too
                l.add(new raw_format.rec(1000 + b * 1000L + i * 7L, 1 + rnd.nextInt(5), 0, rnd.nextInt(65536), v));
            }
            made.addAll(l);
            o.writeBytes(raw_format.data(l, 0, l.size(), WALL - 1000));
        }
        return o.toByteArray();
    }

    static List<raw_format.batch> read(raw_format.reader r) {
        final ArrayList<raw_format.batch> l = new ArrayList<>();
        for (raw_format.batch b = raw_format.next(r); b != null; b = raw_format.next(r))
            l.add(b);
        return l;
    }

    static List<raw_format.batch> read(byte[] a) {
        return read(new raw_format.reader(new ByteArrayInputStream(a)));
    }

    static void same(raw_format.rec a, raw_format.rec b) {
        assertEquals(a.at_ms, b.at_ms);
        assertEquals(a.kind, b.kind);
        assertEquals(a.flags, b.flags);
        assertArrayEquals(a.bytes, b.bytes);
    }

    /** Hands out 1..k bytes a read. */
    static InputStream dribble(byte[] a, int k, Random rnd) {
        return new ByteArrayInputStream(a) {
            @Override
            public synchronized int read(byte[] b, int off, int len) {
                return super.read(b, off, Math.min(len, 1 + rnd.nextInt(k)));
            }
        };
    }

    @Test
    public void round_trip_with_random_splits() {
        final Random rnd = new Random(1);
        for (int round = 0; round < 60; round++) {
            final ArrayList<raw_format.rec> made = new ArrayList<>();
            final byte[] a = segment(1 + rnd.nextInt(6), 1 + rnd.nextInt(20), rnd, made);
            final raw_format.reader r = new raw_format.reader(dribble(a, 1 + rnd.nextInt(50), rnd));
            final List<raw_format.batch> l = read(r);
            assertEquals("{\"v\":1,\"app\":\"A \\\"q\\\"\\\\\\u000a\",\"version\":\"1\",\"install\":\"i\",\"boot\":\"7\",\"seq\":3,\"wall_ms\":" + WALL
                    + ",\"mono_ms\":1000,\"source\":\"demo\"}", l.get(0).header);
            final ArrayList<raw_format.rec> got = new ArrayList<>();
            for (raw_format.batch b : l)
                got.addAll(b.recs);
            assertEquals(made.size(), got.size());
            for (int i = 0; i < made.size(); i++)
                same(made.get(i), got.get(i));
            assertEquals(0, r.skipped);
            assertEquals(a.length, r.good_end);
            assertEquals(WALL, l.get(1).wall_ms);
            assertEquals(1000, l.get(1).mono_ms);
        }
    }

    @Test
    public void cut_at_every_byte_keeps_every_whole_batch() {
        final byte[] a = segment(4, 5, new Random(2), new ArrayList<>());
        final ArrayList<Long> ends = new ArrayList<>(List.of(0L));
        final raw_format.reader w = new raw_format.reader(new ByteArrayInputStream(a));
        while (raw_format.next(w) != null)
            ends.add(w.good_end);
        assertEquals(6, ends.size());
        for (int cut = 0; cut <= a.length; cut++) {
            final raw_format.reader r = new raw_format.reader(new ByteArrayInputStream(a, 0, cut));
            final int n = read(r).size();
            int want = 0;
            while (want + 1 < ends.size() && ends.get(want + 1) <= cut)
                want++;
            assertEquals("cut " + cut, want, n);
            assertEquals("cut " + cut, (long) ends.get(want), r.good_end);
            assertEquals("cut " + cut, cut - ends.get(want), r.skipped);
        }
    }

    @Test
    public void every_byte_damaged_costs_one_batch_only() {
        final ArrayList<raw_format.rec> made = new ArrayList<>();
        final byte[] a = segment(4, 5, new Random(3), made);
        for (int i = 0; i < a.length; i++)
            for (int bit : new int[] {1, 0x80, 0xff}) {
                final byte[] d = a.clone();
                d[i] ^= (byte) bit;
                final List<raw_format.batch> l = read(d);
                assertEquals("byte " + i, 4, l.size());
                for (raw_format.batch b : l)
                    for (raw_format.rec x : b.recs)
                        assertTrue("nothing invented, byte " + i, made.stream().anyMatch(m -> m.at_ms == x.at_ms && Arrays.equals(m.bytes, x.bytes)));
            }
    }

    @Test
    public void junk_and_malformed_payloads_are_refused() {
        final Random rnd = new Random(4);
        for (int i = 0; i < 300; i++) {
            final byte[] j = new byte[rnd.nextInt(400)];
            rnd.nextBytes(j);
            assertEquals(0, read(j).size());
            // a right CRC over junk: whatever comes out, nothing throws, and a good batch after it is read
            final ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.writeBytes(raw_format.frame(j));
            o.writeBytes(raw_format.data(List.of(new raw_format.rec(5, 1, 0, 0, new byte[] {9})), 0, 1, 0));
            final List<raw_format.batch> l = read(o.toByteArray());
            assertArrayEquals(new byte[] {9}, l.get(l.size() - 1).recs.get(0).bytes);
        }
    }

    @Test
    public void a_batch_never_passes_its_cap() {
        final ArrayList<raw_format.rec> l = new ArrayList<>();
        for (int i = 0; i < 9; i++)
            l.add(new raw_format.rec(i, 1, 0, 0, new byte[raw_format.BYTES_MAX]));
        int at = 0, n = 0;
        while (at < l.size()) {
            final int k = raw_format.batch_fit(l, at);
            final byte[] b = raw_format.data(l, at, at + k, 0);
            assertTrue(b.length <= raw_format.PAYLOAD_MAX + raw_format.FRAME);
            assertEquals(k, read(b).get(0).recs.size());
            at += k;
            n++;
        }
        assertEquals(3, n);
    }

    @Test
    public void names() {
        final String s = raw_format.name_of(WALL, 12);
        assertTrue(s, s.matches("raw_\\d{8}-\\d{6}_12\\.rawseg"));
        final raw_format.name p = parsed(s), g = parsed(s + ".gz"), t = parsed(s + ".gz.tmp");
        assertEquals(WALL, p.start_ms);
        assertEquals(12, p.seq);
        assertTrue(!p.gz && !p.tmp && g.gz && !g.tmp && t.gz && t.tmp);
        for (String bad : new String[] {"", "install_id", "raw_.rawseg", "raw_20261399-000000_1.rawseg", "raw_20261224-000000_1.rawseg.zip",
                "x" + s, s + "x", "raw_20261224-000000_-1.rawseg", "raw_20261224-000000_9999999999999999999.rawseg"})
            assertNull(bad, raw_format.parse_name(bad));
    }

    static raw_format.name parsed(String s) {
        final raw_format.@Nullable name n = raw_format.parse_name(s);
        assertNotNull(s, n);
        if (n == null)
            throw new AssertionError(s);
        return n;
    }

    static raw_format.seg seg(long seq, double hours_ago, long mb) {
        return new raw_format.seg("s" + seq, seq, mb * MB, WALL - (long) (hours_ago * H), false);
    }

    static List<String> keep_rule(List<raw_format.seg> l, long free_mb) {
        return raw_format.retention(l, WALL, raw_format.KEEP_MS, raw_format.KEEP_BYTES, free_mb * MB, 20 * MB);
    }

    @Test
    public void retention_table() {
        assertEquals(List.of(), keep_rule(List.of(), 1000));
        assertEquals("24 h", List.of("s1", "s2"), keep_rule(List.of(seg(4, 0, 1), seg(2, 24.01, 1), seg(1, 30, 1), seg(3, 23.99, 1)), 1000));
        assertEquals("500 MB, the oldest first", List.of("s1", "s2"), keep_rule(List.of(seg(1, 5, 200), seg(2, 4, 200), seg(3, 3, 200), seg(4, 2, 200)), 1000));
        assertEquals("free space", List.of("s1", "s2"), keep_rule(List.of(seg(1, 5, 10), seg(2, 4, 10), seg(3, 3, 10)), 5));
        assertEquals("a full disk takes all but the open one", List.of("s1", "s2"),
                raw_format.retention(List.of(seg(1, 5, 1), seg(2, 4, 1), new raw_format.seg("open", 3, 900 * MB, WALL - 40 * H, true)), WALL, raw_format.KEEP_MS,
                        raw_format.KEEP_BYTES, 0, 20 * MB));
        assertEquals("the clock was ahead, then right: it is older than the next one, which is 2 h old", List.of(), keep_rule(List.of(seg(1, -1000, 1), seg(2, 2, 1)), 1000));
        assertEquals("ahead, and the next one is over 24 h old", List.of("s1", "s2"), keep_rule(List.of(seg(1, -1000, 1), seg(2, 25, 1), seg(3, 1, 1)), 1000));
        assertEquals("the clock was years behind for one: no older than the one before it", List.of(), keep_rule(List.of(seg(1, 3, 1), seg(2, 9000, 1), seg(3, 1, 1)), 1000));
        assertEquals("all ahead of now (the clock was set back): nothing goes early", List.of(), keep_rule(List.of(seg(1, -50, 1), seg(2, -49, 1)), 1000));
    }
}
