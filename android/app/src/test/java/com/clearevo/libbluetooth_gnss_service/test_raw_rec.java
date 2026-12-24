package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.jspecify.annotations.Nullable;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.GZIPInputStream;

/** The raw recorder's shell over real files; most on a fake clock, turn by turn, without its thread. */
public class test_raw_rec {
    @Rule
    public final TemporaryFolder tmp = new TemporaryFolder();

    static final long T0 = System.currentTimeMillis();
    long wall = T0, mono = 5_000_000; // the fake clock, this thread's only
    volatile long free = 10_000_000_000L;
    volatile boolean keep = true;

    @Before
    public void none_runs() throws Exception {
        raw_rec.g_source = "bt";
        end();
    }

    @After
    public void end() throws Exception {
        final raw_rec.state s = raw_rec.CUR.get();
        if (s != null)
            assertTrue(raw_rec.stop(s, 10_000));
        raw_rec.CUR.set(null);
        raw_rec.g_on = null;
    }

    File dir() {
        return new File(tmp.getRoot(), "raw");
    }

    raw_rec.state fake() {
        final raw_rec.state s = new raw_rec.state(new raw_rec.env(dir(), () -> wall, () -> mono, () -> keep, () -> free, () -> 20_000_000L, () -> "1.2", () -> "7"));
        raw_rec.CUR.set(s); // no thread: the test is it
        raw_rec.step(s, null);
        return s;
    }

    raw_rec.state real() {
        final raw_rec.state s = raw_rec.start(new raw_rec.env(dir(), System::currentTimeMillis, () -> System.nanoTime() / 1_000_000, () -> keep, () -> free,
                () -> 20_000_000L, () -> "1.2", () -> "7"));
        assertNotNull(s);
        if (s == null)
            throw new AssertionError();
        return s;
    }

    void pass(long ms) {
        wall += ms;
        mono += ms;
    }

    static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    static void rx(String s) {
        final byte[] b = ascii(s);
        raw_rec.offer(raw_format.RX, 3, b, b.length);
    }

    List<raw_format.batch> batches() throws IOException {
        final ArrayList<raw_format.batch> l = new ArrayList<>();
        for (File f : raw_rec.in_order(dir()))
            try (InputStream in = raw_rec.open_segment(f)) {
                l.addAll(test_raw_format.read(new raw_format.reader(in)));
            }
        return l;
    }

    byte[] bytes_of(int kind) throws IOException {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (raw_format.batch b : batches())
            for (raw_format.rec r : b.recs)
                if (r.kind == kind)
                    o.writeBytes(r.bytes);
        return o.toByteArray();
    }

    List<String> marks() throws IOException {
        final ArrayList<String> l = new ArrayList<>();
        for (raw_format.batch b : batches())
            for (raw_format.rec r : b.recs)
                if (r.kind == raw_format.MARK)
                    l.add(new String(r.bytes, StandardCharsets.UTF_8));
        return l;
    }

    List<String> segs() {
        final ArrayList<String> l = new ArrayList<>();
        for (File f : raw_rec.files(dir()))
            if (!f.getName().equals(raw_rec.INSTALL))
                l.add(f.getName());
        l.sort(null);
        return l;
    }

    static final raw_rec.cmd SEAL() {
        return new raw_rec.cmd(raw_rec.what.SEAL);
    }

    @Test
    public void kinds_header_and_copied_buffers() throws Exception {
        final raw_rec.state s = fake();
        final byte[] b = ascii("$GPGGA,1");
        raw_rec.offer(raw_format.RX, 2, b, 6);
        Arrays.fill(b, (byte) 'x'); // the reader uses its buffer again
        raw_rec.offer(raw_format.CORR, 0, new byte[] {1, 2}, 2);
        raw_rec.tx(null, new byte[] {3}); // no link: nothing is sent
        raw_rec.mark("connected");
        pass(1000);
        raw_rec.step(s, null);
        assertEquals(1, segs().size());
        assertTrue(segs().toString(), segs().get(0).endsWith("_1.rawseg"));
        raw_rec.step(s, SEAL());
        assertTrue(segs().toString(), segs().size() == 1 && segs().get(0).endsWith("_1.rawseg.gz"));
        final List<raw_format.batch> l = batches();
        assertEquals(2, l.size());
        final String h = l.get(0).header;
        assertTrue(h, h != null && h.contains("\"source\":\"bt\"") && h.contains("\"boot\":\"7\"") && h.contains("\"version\":\"1.2\""));
        final List<raw_format.rec> r = l.get(1).recs;
        assertEquals(3, r.size());
        assertArrayEquals(ascii("$GPGGA"), r.get(0).bytes);
        assertEquals(2, r.get(0).flags);
        assertEquals(T0, l.get(1).wall_ms);
        assertEquals(List.of("connected"), marks());
    }

    @Test
    public void rolls_each_hour_at_32_mb_at_a_new_source_and_when_quiet() throws Exception {
        final raw_rec.state s = fake();
        for (int i = 0; i <= 3600; i++) {
            rx("a");
            pass(1000);
            raw_rec.step(s, null);
        }
        assertEquals(1, segs().size());
        assertNull("an hour: closed", s.os);
        raw_rec.source("demo");
        rx("b");
        raw_rec.source("usb");
        rx("c");
        raw_rec.step(s, null);
        assertEquals("one source a segment", 3, segs().size());
        pass(raw_rec.QUIET_SEAL_MS);
        raw_rec.step(s, null);
        assertNull("quiet: closed", s.os);
        final byte[] big = new byte[7_000_000];
        for (int i = 0; i < 6; i++) {
            raw_rec.offer(raw_format.RX, 0, big, big.length);
            pass(1000);
            raw_rec.step(s, null);
        }
        assertEquals(5, segs().size());
        assertEquals(3601 + 2 + 6 * big.length, bytes_of(raw_format.RX).length);
    }

    @Test
    public void off_keeps_nothing_new_and_delete_takes_all() throws Exception {
        keep = false;
        final raw_rec.state s = fake();
        rx("a");
        raw_rec.step(s, null);
        assertEquals(List.of(), segs());
        keep = true;
        raw_rec.step(s, null);
        rx("b");
        raw_rec.step(s, null);
        assertEquals(1, segs().size());
        keep = false;
        rx("c");
        raw_rec.step(s, null);
        rx("d");
        raw_rec.step(s, null);
        assertNull(s.os);
        assertEquals("b", new String(bytes_of(raw_format.RX), StandardCharsets.US_ASCII));
        keep = true;
        raw_rec.step(s, null);
        rx("e");
        final raw_rec.cmd d = new raw_rec.cmd(raw_rec.what.DELETE);
        raw_rec.step(s, d);
        assertEquals(List.of(), segs());
        assertTrue(d.bytes > 0 && d.done.getCount() == 0);
        rx("f");
        raw_rec.step(s, null);
        assertEquals("f", new String(bytes_of(raw_format.RX), StandardCharsets.US_ASCII));
        assertTrue("the number goes on", segs().get(0).contains("_2."));
    }

    @Test
    public void a_full_queue_is_counted_and_marked() throws Exception {
        final raw_rec.state s = fake();
        final byte[] b = new byte[raw_format.BYTES_MAX];
        for (int i = 0; i < 40; i++)
            raw_rec.offer(raw_format.RX, 0, b, b.length);
        final long took = raw_rec.QUEUE_BYTES_MAX / b.length;
        raw_rec.step(s, null);
        assertEquals(took * b.length, bytes_of(raw_format.RX).length);
        assertEquals(List.of("dropped " + (40 - took)), marks());
        assertEquals(0, s.q_bytes.get());
        for (int i = 0; i < raw_rec.QUEUE_MAX + 5; i++)
            rx("x");
        raw_rec.step(s, null);
        assertEquals(List.of("dropped " + (40 - took), "dropped 5"), marks());
    }

    @Test
    public void a_killed_run_is_closed_at_the_next_start_and_its_torn_tail_dropped() throws Exception {
        final raw_rec.state s = fake();
        for (int i = 0; i < 5; i++) {
            rx("line" + i);
            pass(1000);
            raw_rec.step(s, null);
        }
        final File f = s.file;
        if (f == null)
            throw new AssertionError();
        raw_rec.abandon(s); // the process is gone; the last batch is cut
        final byte[] a = Files.readAllBytes(f.toPath());
        Files.write(f.toPath(), Arrays.copyOf(a, a.length - 3));
        final File half = new File(dir(), raw_format.name_of(wall, 9) + ".gz.tmp"), empty = new File(dir(), raw_format.name_of(wall, 8));
        Files.write(half.toPath(), new byte[] {1});
        Files.write(empty.toPath(), raw_format.header("a", "", "", "", 8, 0, 0, ""));
        final raw_rec.state s2 = fake();
        assertEquals(List.of(f.getName() + ".gz"), segs());
        assertEquals("line0line1line2line3", new String(bytes_of(raw_format.RX), StandardCharsets.US_ASCII));
        rx("new");
        raw_rec.step(s2, null);
        assertTrue(segs().toString(), segs().stream().anyMatch(n -> n.endsWith("_10.rawseg")));
    }

    @Test
    public void a_full_disk_stops_it_and_it_goes_on_later() throws Exception {
        final raw_rec.state s = fake();
        rx("a");
        raw_rec.step(s, null);
        free = 1000;
        pass(raw_rec.SPACE_MS);
        rx("b");
        raw_rec.step(s, null);
        assertTrue(s.full);
        assertNull(raw_rec.g_on);
        assertNull(s.os);
        assertEquals(Boolean.TRUE, raw_rec.status().get("full"));
        rx("c"); // not taken
        pass(1000);
        raw_rec.step(s, null);
        assertTrue("not before the minute", s.full && s.q.isEmpty());
        pass(raw_rec.RETRY_MS);
        raw_rec.step(s, null);
        assertTrue("still full", s.full && s.os == null);
        free = 10_000_000_000L;
        pass(raw_rec.RETRY_MS);
        raw_rec.step(s, null);
        assertFalse(s.full);
        rx("d");
        raw_rec.step(s, null);
        final String got = new String(bytes_of(raw_format.RX), StandardCharsets.US_ASCII);
        assertTrue(got, got.endsWith("d") && !got.contains("c"));
        assertEquals(1, marks().size());
    }

    @Test
    public void a_folder_that_cannot_be_made_is_an_error_not_a_crash() throws Exception {
        Files.write(dir().toPath(), new byte[] {1}); // a file stands there
        final raw_rec.state s = fake();
        assertTrue(s.full);
        assertNull(raw_rec.g_on);
        assertTrue(dir().delete());
        pass(raw_rec.RETRY_MS);
        raw_rec.step(s, null);
        assertFalse(s.full);
        rx("a");
        raw_rec.step(s, null);
        assertEquals("a", new String(bytes_of(raw_format.RX), StandardCharsets.US_ASCII));
    }

    @Test
    public void clock_jumps_in_a_run_delete_nothing_early() throws Exception {
        final raw_rec.state s = fake();
        final long year = 365 * 24 * 3600_000L;
        for (long jump : new long[] {0, year, -2 * year, year}) {
            wall += jump;
            rx("x");
            raw_rec.step(s, SEAL());
            pass(3600_000L);
        }
        assertEquals(4, segs().size());
        assertEquals("xxxx", new String(bytes_of(raw_format.RX), StandardCharsets.US_ASCII));
        pass(22 * 3600_000L);
        raw_rec.step(s, null);
        assertEquals("two are over 24 h old", 2, segs().size());
    }

    /** What a 10 Hz multi-band receiver may send in a second: about 6 KB of NMEA with changing numbers. */
    static byte[] epoch(Random rnd, long i) {
        final StringBuilder b = new StringBuilder();
        b.append(String.format(Locale.US, "$GNGGA,%06d.%d0,1845.%07d,N,09858.%07d,E,4,%02d,0.%02d,%d.%03d,M,-39.8,M,1.0,0001*5A\r\n", i / 10 % 240000, i % 10,
                rnd.nextInt(10_000_000), rnd.nextInt(10_000_000), 20 + rnd.nextInt(20), rnd.nextInt(100), 300 + rnd.nextInt(3), rnd.nextInt(1000)));
        b.append(String.format(Locale.US, "$GNRMC,%06d.%d0,A,1845.%07d,N,09858.%07d,E,%d.%03d,%d.%02d,241226,,,R*2B\r\n", i / 10 % 240000, i % 10,
                rnd.nextInt(10_000_000), rnd.nextInt(10_000_000), rnd.nextInt(60), rnd.nextInt(1000), rnd.nextInt(360), rnd.nextInt(100)));
        if (i % 10 == 0)
            for (int k = 0; k < 20; k++)
                b.append(String.format(Locale.US, "$GPGSV,5,%d,20,%02d,%02d,%03d,%02d,%02d,%02d,%03d,%02d,%02d,%02d,%03d,%02d*7%d\r\n", k % 5 + 1, k + 1, 10 + k, k * 17, 30 + rnd.nextInt(15),
                        k + 2, 20 + k, k * 11, 30 + rnd.nextInt(15), k + 3, 40 + k, k * 7, 30 + rnd.nextInt(15), k % 10));
        return b.toString().getBytes(StandardCharsets.US_ASCII);
    }

    @Test
    public void thirty_hours_at_10_hz() throws Exception {
        final raw_rec.state s = fake();
        final Random rnd = new Random(5);
        long raw = 0, most = 0, last_day = 0;
        int files = 0;
        final long t0 = System.nanoTime(), start = mono;
        long heap0 = 0;
        for (long i = 0; i < 30 * 36_000L; i++) {
            final byte[] b = epoch(rnd, i);
            raw_rec.offer(raw_format.RX, 1, b, b.length);
            raw += b.length;
            last_day += i >= 6 * 36_000L ? b.length : 0;
            pass(100);
            if (i % 10 == 9)
                raw_rec.step(s, null);
            if (i % 36_000 == 35_999) {
                long disk = 0;
                for (File f : raw_rec.files(dir()))
                    disk += f.length();
                most = Math.max(most, disk);
                files = Math.max(files, segs().size());
                System.gc();
                final long heap = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
                if (heap0 == 0)
                    heap0 = heap;
                assertTrue("memory grew by " + (heap - heap0), heap - heap0 < 20_000_000);
            }
        }
        final List<raw_format.batch> l = batches();
        long first = Long.MAX_VALUE, got = 0;
        for (raw_format.batch b : l)
            for (raw_format.rec r : b.recs) {
                first = Math.min(first, r.at_ms);
                got += r.bytes.length;
            }
        final double kept_h = (mono - first) / 3600_000.0;
        System.out.printf(Locale.US, "RAW 30 h at 10 Hz: %.1f MB sent, %.1f MB a day; on disk at most %.1f MB in %d files; kept %.2f h; %d s of CPU time here%n",
                raw / 1e6, last_day / 1e6, most / 1e6, files, kept_h, (System.nanoTime() - t0) / 1_000_000_000L);
        assertTrue("" + kept_h, kept_h >= 24 && kept_h <= 25.1);
        assertTrue("" + most, most < raw_format.KEEP_BYTES);
        assertTrue(got >= last_day);
        assertTrue(mono - start == 30 * 3600_000L);
    }

    @Test
    public void the_size_cap_holds_with_data_that_does_not_compress() throws Exception {
        final raw_rec.state s = fake();
        final byte[] b = new byte[7_900_000];
        final Random rnd = new Random(6);
        rnd.nextBytes(b);
        for (int i = 0; i < 90; i++) { // 711 MB in 90 s
            b[rnd.nextInt(b.length)]++;
            raw_rec.offer(raw_format.RX, 0, b, b.length);
            pass(1000);
            raw_rec.step(s, null);
            long disk = 0;
            for (File f : raw_rec.files(dir()))
                disk += f.length();
            assertTrue("" + disk, disk <= raw_format.KEEP_BYTES);
        }
        assertTrue(segs().size() > 10);
    }

    @Test
    public void four_threads_hammer_it_and_it_ends() throws Exception {
        final raw_rec.state s = real();
        final long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (raw_rec.g_on == null && System.nanoTime() < until)
            Thread.sleep(5);
        final AtomicLong slowest = new AtomicLong();
        final AtomicInteger offered = new AtomicInteger();
        final ArrayList<Thread> ts = new ArrayList<>();
        for (int k = 0; k < 4; k++) {
            final int id = k;
            final Thread t = new Thread(() -> {
                final byte[] b = new byte[300];
                Arrays.fill(b, (byte) id);
                for (int i = 0; i < 40_000; i++) {
                    final long at = System.nanoTime();
                    raw_rec.offer(raw_format.RX, id, b, b.length);
                    slowest.accumulateAndGet(System.nanoTime() - at, Math::max);
                    offered.incrementAndGet();
                    if (i % 5000 == 0)
                        raw_rec.seal();
                }
            });
            ts.add(t);
            t.start();
        }
        for (Thread t : ts) {
            t.join(30_000);
            assertFalse(t.isAlive());
        }
        assertTrue(raw_rec.stop(s, 20_000));
        assertNull(raw_rec.CUR.get());
        long got = 0, dropped = 0;
        for (raw_format.batch b : batches())
            for (raw_format.rec r : b.recs) {
                if (r.kind != raw_format.RX) {
                    dropped += Long.parseLong(new String(r.bytes, StandardCharsets.UTF_8).substring("dropped ".length()));
                    continue;
                }
                got++;
                for (byte x : r.bytes)
                    assertEquals(r.flags, x);
            }
        assertEquals("each read is in the files or counted", offered.get(), got + dropped);
        assertTrue("an offer took " + slowest.get() / 1_000_000 + " ms", slowest.get() < 2_000_000_000L);
    }

    @Test
    public void the_thread_wakes_for_data_and_answers_delete() throws Exception {
        real();
        assertNull("one a process", raw_rec.start(new raw_rec.env(dir(), () -> 0, () -> 0, () -> true, () -> 0, () -> 0, () -> "", () -> "")));
        until(() -> raw_rec.g_on != null);
        rx("hello"); // it waits for up to a minute when idle: an offer wakes it
        until(() -> ((Long) value(raw_rec.status(), "bytes")) > 0);
        assertEquals(1, value(raw_rec.status(), "files"));
        assertTrue(raw_rec.delete_now() > 0);
        assertEquals(0L, value(raw_rec.status(), "bytes"));
        keep = false;
        assertEquals(Boolean.FALSE, value(raw_rec.status(), "on"));
        until(() -> raw_rec.g_on == null); // the page's question makes it read the setting
    }

    static Object value(Map<String, Object> m, String k) {
        final Object v = m.get(k);
        if (v == null)
            throw new AssertionError(k);
        return v;
    }

    static void until(java.util.function.BooleanSupplier c) throws InterruptedException {
        for (int i = 0; i < 2000 && !c.getAsBoolean(); i++)
            Thread.sleep(5);
        assertTrue(c.getAsBoolean());
    }

    @Test
    public void the_shared_copy_is_the_receivers_bytes_only() throws Exception {
        assertEquals(raw_rec.E_EMPTY, raw_rec.export(tmp.getRoot(), 0).get("error"));
        final raw_rec.state s = fake();
        final File out = new File(tmp.getRoot(), "share_tmp");
        assertEquals(raw_rec.E_EMPTY, raw_rec.export(out, 0).get("error"));
        rx("one ");
        raw_rec.offer(raw_format.CORR, 0, ascii("RTCM"), 4);
        raw_rec.mark("connected");
        raw_rec.offer(raw_format.UP, 0, ascii("GGA"), 3);
        raw_rec.step(s, SEAL());
        rx("two "); // in the open one
        raw_rec.step(s, null);
        final Map<String, Object> m = raw_rec.export(out, 0);
        assertNull(m.get("error"));
        assertEquals(8L, value(m, "bytes"));
        final File f = new File(out, (String) value(m, "name"));
        assertTrue(f.getName(), f.getName().startsWith(raw_rec.SHARE_PREFIX) && f.getName().endsWith("_UTC.log.gz"));
        try (InputStream in = new GZIPInputStream(new FileInputStream(f))) {
            assertEquals("one two ", new String(in.readAllBytes(), StandardCharsets.US_ASCII));
        }
        assertTrue(f.delete());
        assertEquals(raw_rec.E_FULL, raw_rec.export(out, Long.MAX_VALUE).get("error"));
        final raw_rec.job j = new raw_rec.job();
        raw_rec.JOB.set(j);
        assertEquals(raw_rec.E_BUSY, raw_rec.export(out, 0).get("error"));
        raw_rec.export_cancel();
        assertTrue(j.cancelled.get());
        raw_rec.JOB.set(null);
        assertArrayEquals("nothing half made stays", new String[0], out.list());
    }

    static List<String> fixes(List<byte[]> reads) {
        NativeParser.reset();
        final ArrayList<String> l = new ArrayList<>();
        for (byte[] b : reads) {
            final String j = NativeParser.feed_bytes(b, b.length, 0);
            l.add(j == null ? "" : j.replaceAll("\"[^\"]*(_ts|_ms|_at)\":[0-9]+", "")); // arrival times
        }
        return l;
    }

    @Test
    public void the_demo_track_read_back_decodes_to_the_same_fixes() throws Exception {
        System.loadLibrary("rust_lib_bluetooth_gnss");
        File d = new File("../../assets/demo/demo_track.nmea");
        if (!d.isFile())
            d = new File("../assets/demo/demo_track.nmea");
        final byte[] a = Files.readAllBytes(d.toPath());
        final raw_rec.state s = fake();
        final Random rnd = new Random(8);
        final ArrayList<byte[]> reads = new ArrayList<>();
        for (int at = 0; at < a.length; ) {
            final int n = Math.min(a.length - at, 1 + rnd.nextInt(700));
            final byte[] b = Arrays.copyOfRange(a, at, at + n);
            reads.add(b);
            raw_rec.offer(raw_format.RX, 0, b, n);
            at += n;
            pass(300);
            if (rnd.nextInt(3) == 0)
                raw_rec.step(s, rnd.nextInt(40) == 0 ? SEAL() : null);
        }
        raw_rec.step(s, SEAL());
        assertArrayEquals(a, bytes_of(raw_format.RX));
        final ArrayList<byte[]> back = new ArrayList<>();
        for (raw_format.batch b : batches())
            for (raw_format.rec r : b.recs)
                back.add(r.bytes);
        assertEquals(reads.size(), back.size());
        final List<String> want = fixes(reads);
        assertTrue("premise: it decodes", want.stream().anyMatch(x -> x.contains("lat")));
        assertEquals(want, fixes(back));
    }

    @Test
    public void a_read_and_a_command_go_in_through_the_real_paths() throws Exception {
        final raw_rec.state s = fake();
        final byte[] b = ascii("$GP");
        final rfcomm_conn_callbacks cb = (rfcomm_conn_callbacks) java.lang.reflect.Proxy.newProxyInstance(test_raw_rec.class.getClassLoader(),
                new Class<?>[] {rfcomm_conn_callbacks.class}, (p, m, a) -> null);
        rfcomm_conn_mgr.deliver_rx(b, 2, 4, cb, (x, n, h) -> "");
        for (boolean writes : new boolean[] {true, false}) {
            final gnss_link l = (gnss_link) java.lang.reflect.Proxy.newProxyInstance(test_raw_rec.class.getClassLoader(), new Class<?>[] {gnss_link.class},
                    (p, m, a) -> m.getName().equals("takes_writes") ? writes : null);
            assertEquals(1, raw_rec.tx(l, new byte[] {(byte) (writes ? 7 : 8)}).length);
        }
        raw_rec.step(s, null);
        assertEquals("$G", new String(bytes_of(raw_format.RX), StandardCharsets.US_ASCII));
        assertArrayEquals("a Bluetooth LE link writes nothing", new byte[] {7}, bytes_of(raw_format.TX));
        assertEquals(4, batches().get(1).recs.get(0).flags);
    }

    @Test
    public void the_service_hooks_are_there_once() throws Exception {
        final String svc = src("bluetooth_gnss_service.java"), mgr = src("rfcomm_conn_mgr.java"), ntrip = src("ntrip_conn_mgr.java");
        assertEquals(1, count(mgr, "raw_rec.offer(raw_format.RX, protocol_hint, buf, n)"));
        assertEquals(1, count(ntrip, "raw_rec.offer(raw_format.UP, "));
        assertEquals("the caster and the USB radio", 2, count(svc, "raw_rec.offer(raw_format.CORR, "));
        // every write to the receiver is recorded or is the forwarded corrections
        for (String line : svc.split("\n", -1)) {
            final boolean send = line.contains(".add_send_buffer(") && !line.trim().startsWith("//");
            assertTrue(line, !send || line.contains("raw_rec.tx(") || line.contains("read_buff") || line.contains("(b)") || line.contains("rtcm"));
        }
        final String rec = src("raw_rec.java");
        assertEquals("no lock", 0, count(rec, "synchronized"));
        for (String line : rec.split("\n", -1))
            assertFalse("the trace holds no names or paths: " + line, line.contains("Log.") && ((line.contains("getName()") && !line.contains("getSimpleName()")) || line.contains("getMessage") || line.contains("getPath")));
    }

    static int count(String s, String what) {
        return s.split(java.util.regex.Pattern.quote(what), -1).length - 1;
    }

    static String src(String name) throws IOException {
        final String p = "src/main/java/com/clearevo/libbluetooth_gnss_service/" + name;
        final @Nullable File f = new File(p).isFile() ? new File(p) : new File("app/" + p);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }
}
