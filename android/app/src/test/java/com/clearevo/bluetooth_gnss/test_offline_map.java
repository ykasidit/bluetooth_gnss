package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.clearevo.libbluetooth_gnss_service.NativeParser;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Offline maps (phase 7): the pure rules, then a whole download through the real engine (JNI) from a local HTTP
// server that serves fixtures/region.pmtiles (the reference Python writer's file) by Range.
public class test_offline_map {
    java.net.ServerSocket srv;
    Thread srv_thread;
    File dir;

    @After
    public void end() throws Exception {
        offline_map.cancel();
        for (int i = 0; i < 100 && offline_map.running(); i++)
            Thread.sleep(50);
        offline_map.loopback_http_test = false;
        if (srv != null)
            srv.close();
        if (srv_thread != null)
            srv_thread.join(5000);
        if (dir != null) {
            final File[] f = dir.listFiles();
            if (f != null)
                for (File x : f)
                    assertTrue(x.delete());
            assertTrue(dir.delete());
        }
    }

    static boolean native_loaded() {
        try {
            NativeParser.reset();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // ---- pure rules ----

    @Test
    public void addresses_https_only_without_password() {
        assertNull(offline_map_logic.url_error("https://example.org/a/b.pmtiles"));
        assertEquals("url_not_https", offline_map_logic.url_error("http://example.org/a.pmtiles"));
        assertEquals("url_has_password", offline_map_logic.url_error("https://u:p@example.org/a.pmtiles"));
        assertEquals("no_url", offline_map_logic.url_error(""));
        assertEquals("url_bad_char", offline_map_logic.url_error("https://example.org/a b"));
        assertEquals("url_bad_char", offline_map_logic.url_error("https://example.org/\u00e9"));
        assertEquals("url_too_long", offline_map_logic.url_error("https://e.org/" + "a".repeat(3000)));
        assertEquals("url_not_https", offline_map_logic.url_error("file:///sdcard/a.pmtiles"));
    }

    @Test
    public void regions_are_checked() {
        assertNotNull(offline_map_logic.region(-10, 35, 30, 60, 2, 8));
        assertNull(offline_map_logic.region(Double.NaN, 35, 30, 60, 2, 8));
        assertNull(offline_map_logic.region(30, 35, -10, 60, 2, 8));
        assertNull(offline_map_logic.region(-10, 35, 30, 60, 8, 2));
        assertNull("more zoom levels than EXTRA_ZOOMS_MAX", offline_map_logic.region(-10, 35, 30, 60, 0, 7));
        assertNull(offline_map_logic.region(-10, 35, 30, 60, 15, 19));
        assertNull(offline_map_logic.region(-181, 35, 30, 60, 2, 3));
    }

    @Test
    public void a_part_must_be_the_range_asked_for() {
        assertEquals(100, offline_map_logic.part_len(206, "bytes 0-99/5000", 0, 100));
        assertEquals(40, offline_map_logic.part_len(206, "bytes 0-39/40", 0, 16384)); // a file under 16 KB
        assertEquals(-1, offline_map_logic.part_len(206, "bytes 0-39/5000", 0, 100)); // short, not at the end
        assertEquals(-1, offline_map_logic.part_len(206, "bytes 1-100/5000", 0, 100)); // another start
        assertEquals(-1, offline_map_logic.part_len(200, "bytes 0-99/5000", 0, 100));
        assertEquals(-1, offline_map_logic.part_len(206, null, 0, 100));
        assertEquals(-1, offline_map_logic.part_len(206, "bytes 0-199/5000", 0, 100)); // more than asked
        assertEquals(100, offline_map_logic.part_len(206, "bytes 0-99/*", 0, 100));
        assertEquals(-1, offline_map_logic.part_len(206, "bytes 0-39/*", 0, 100));
        assertEquals(-1, offline_map_logic.part_len(206, "garbage", 0, 100));
    }

    @Test
    public void blobs_are_found_in_the_fetched_ranges() {
        final long[][] r = {{100, 50}, {1000, 10}, {5000, 200}};
        final long[] s = offline_map_logic.starts(r);
        assertArrayEquals(new long[]{0, 50, 60}, s);
        assertEquals(0, offline_map_logic.locate(r, s, 100, 50));
        assertEquals(55, offline_map_logic.locate(r, s, 1005, 5));
        assertEquals(60 + 199, offline_map_logic.locate(r, s, 5199, 1));
        assertEquals(-1, offline_map_logic.locate(r, s, 1005, 6)); // runs past its range
        assertEquals(-1, offline_map_logic.locate(r, s, 50, 1)); // before every range
        assertEquals(-1, offline_map_logic.locate(r, s, 200, 1)); // in a gap
        assertEquals(-1, offline_map_logic.locate(new long[0][], new long[0], 0, 1));
    }

    @Test
    public void sizes_names_and_paths() {
        assertEquals(60, offline_map_logic.ranges_bytes(new long[][]{{0, 50}, {100, 10}}));
        assertEquals(-1, offline_map_logic.ranges_bytes(new long[][]{{0, offline_map_logic.BYTES_MAX + 1}}));
        assertEquals(-1, offline_map_logic.ranges_bytes(new long[][]{{0, -1}}));
        assertTrue(offline_map_logic.room_for(100, offline_map_logic.SPARE_BYTES + 200));
        assertFalse(offline_map_logic.room_for(100, offline_map_logic.SPARE_BYTES + 199));
        assertEquals(3, offline_map_logic.id_of(offline_map_logic.file_name(3)));
        assertEquals(-1, offline_map_logic.id_of("map_3.pmtiles.part"));
        assertEquals(-1, offline_map_logic.id_of("tmp_3.ranges"));
        assertEquals(8, offline_map_logic.next_id(new long[]{2, 7, 5}));
        assertEquals(1, offline_map_logic.next_id(new long[0]));
        assertArrayEquals(new long[]{4, 3, 2, 1}, offline_map_logic.tile_path("4/3/2/1"));
        assertNull(offline_map_logic.tile_path("4/3/8/1")); // x past 2^z
        assertNull(offline_map_logic.tile_path("4/31/0/0"));
        assertNull(offline_map_logic.tile_path("../4/3/2/1"));
        assertNull(offline_map_logic.tile_path("4/3/2/1.png"));
        assertEquals("image/png", offline_map_logic.mime_of(2));
        assertNull(offline_map_logic.mime_of(0));
    }

    // ---- a whole download ----

    static final Pattern RANGE = Pattern.compile("bytes=(\\d+)-(\\d+)");

    /** Serves the fixture by Range (one connection at a time, HTTP/1.0 style: closed after each answer);
     *  `ranges_ok` false answers 200 with the whole file, `fail_first` 500s first, reads after the third wait on hold. */
    String serve(byte[] file, boolean ranges_ok, AtomicInteger fail_first, List<long[]> asked, CountDownLatch hold) throws Exception {
        srv = new java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"));
        final java.net.ServerSocket ss = srv;
        srv_thread = new Thread(() -> {
            while (!ss.isClosed()) {
                try (java.net.Socket c = ss.accept()) {
                    c.setSoTimeout(10000);
                    final java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream(), java.nio.charset.StandardCharsets.ISO_8859_1));
                    String range = null;
                    for (String l = in.readLine(); l != null && !l.isEmpty(); l = in.readLine())
                        if (l.toLowerCase(java.util.Locale.ROOT).startsWith("range:"))
                            range = l.substring(6).trim();
                    final OutputStream o = c.getOutputStream();
                    final Matcher m = range == null ? null : RANGE.matcher(range);
                    if (fail_first.getAndDecrement() > 0) {
                        o.write("HTTP/1.1 500 Oops\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
                        continue;
                    }
                    if (!ranges_ok || m == null || !m.matches()) {
                        o.write(("HTTP/1.1 200 OK\r\nContent-Length: " + file.length + "\r\nConnection: close\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
                        o.write(file);
                        continue;
                    }
                    final long a = Long.parseLong(m.group(1));
                    final long b = Math.min(Long.parseLong(m.group(2)), file.length - 1);
                    asked.add(new long[]{a, b - a + 1});
                    if (asked.size() > 3)
                        hold.await(10, TimeUnit.SECONDS);
                    o.write(("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + a + "-" + b + "/" + file.length
                            + "\r\nContent-Length: " + (b - a + 1) + "\r\nConnection: close\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
                    o.write(file, (int) a, (int) (b - a + 1));
                } catch (Exception e) {
                    // closed (the test's end) or the client went away (a cancel)
                }
            }
        }, "test_offline_srv");
        srv_thread.start();
        offline_map.loopback_http_test = true;
        return "http://127.0.0.1:" + srv.getLocalPort() + "/m.pmtiles";
    }

    /** Runs one download to its end; returns its last report. */
    JSONObject download(String url, double[] region) throws Exception {
        final List<JSONObject> got = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch end = new CountDownLatch(1);
        assertTrue(offline_map.start(dir, url, region, (o) -> {
            got.add(o);
            final String p = o.optString("phase");
            if (p.equals("done") || p.equals("error") || p.equals("cancelled"))
                end.countDown();
        }));
        assertTrue("the download ends", end.await(120, TimeUnit.SECONDS));
        for (int i = 0; i < 100 && offline_map.running(); i++)
            Thread.sleep(20);
        return got.get(got.size() - 1);
    }

    static byte[] fixture() throws Exception {
        try (InputStream in = test_offline_map.class.getResourceAsStream("/offline_region.pmtiles")) {
            assertNotNull(in);
            return in.readAllBytes();
        }
    }

    /** A tile of an in-memory PMTiles file through the engine reader (null: the file has none). */
    static byte[] tile(long h, byte[] f, int z, int x, int y) {
        for (int s = 0; s < 8; s++) {
            final long[] st = NativeParser.pm_rstep(h, z, x, y);
            if (st[0] == 0)
                return null;
            final byte[] b = java.util.Arrays.copyOfRange(f, (int) st[1], (int) (st[1] + st[2]));
            if (st[0] == 1)
                return b;
            assertEquals(0, NativeParser.pm_rleaf(h, st[1], b));
        }
        throw new AssertionError("no answer");
    }

    static int tx(double lon, int z) {
        return (int) Math.floor((lon + 180) / 360 * (1 << z));
    }

    static int ty(double lat, int z) {
        final double r = Math.toRadians(lat);
        return (int) Math.floor((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * (1 << z));
    }

    void make_dir() throws Exception {
        dir = Files.createTempDirectory("offline_maps").toFile();
    }

    @Test
    public void a_region_download_holds_exactly_its_tiles_and_reads_back() throws Exception {
        assumeTrue("host librust_lib_bluetooth_gnss.so not on java.library.path (cargo build --release in rust/)", native_loaded());
        make_dir();
        final byte[] src = fixture();
        final List<long[]> asked = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch open = new CountDownLatch(0);
        final String url = serve(src, true, new AtomicInteger(1), asked, open); // one 500 first: retried
        final double[] reg = offline_map_logic.region(-10, 35, 30, 60, 2, 7);
        final JSONObject last = download(url, reg);
        assertEquals(last.toString(), "done", last.getString("phase"));
        assertTrue(last.getLong("tiles") > 0);
        final long[] ids = offline_tiles.ids(dir);
        assertArrayEquals(new long[]{1}, ids);
        assertEquals("no temp or part file left", 1, dir.listFiles().length);
        long bytes = 0;
        for (long[] a : asked)
            bytes += a[1];
        assertTrue("only parts of the file were read: " + bytes + " of " + src.length, bytes < src.length);

        final byte[] out = Files.readAllBytes(new File(dir, offline_map_logic.file_name(1)).toPath());
        final JSONObject so = new JSONObject(NativeParser.pm_ropen(java.util.Arrays.copyOf(src, 16384)));
        final JSONObject oo = new JSONObject(NativeParser.pm_ropen(java.util.Arrays.copyOf(out, Math.min(out.length, 16384))));
        try {
            int n = 0;
            for (int z = 2; z <= 7; z++)
                for (int x = tx(-10, z); x <= tx(30, z); x++)
                    for (int y = ty(60, z); y <= ty(35, z); y++) {
                        final byte[] want = tile(so.getLong("h"), src, z, x, y);
                        assertArrayEquals(z + "/" + x + "/" + y, want, tile(oo.getLong("h"), out, z, x, y));
                        n += want == null ? 0 : 1;
                    }
            assertTrue(n > 50);
            assertNull("outside the region", tile(oo.getLong("h"), out, 6, tx(-120, 6), ty(40, 6)));
            assertNull("a zoom not asked for", tile(oo.getLong("h"), out, 8, tx(0, 8), ty(50, 8)));
        } finally {
            NativeParser.pm_rclose(so.getLong("h"));
            NativeParser.pm_rclose(oo.getLong("h"));
        }
        assertEquals(1, offline_tiles.list(dir).length());
        assertTrue(offline_tiles.delete(dir, 1));
        assertEquals(0, offline_tiles.ids(dir).length);
    }

    @Test
    public void a_server_without_ranges_is_refused_not_downloaded_whole() throws Exception {
        assumeTrue(native_loaded());
        make_dir();
        final String url = serve(fixture(), false, new AtomicInteger(0), new ArrayList<>(), new CountDownLatch(0));
        final JSONObject last = download(url, offline_map_logic.region(-10, 35, 30, 60, 2, 4));
        assertEquals("error", last.getString("phase"));
        assertEquals("no_range_support", last.getString("error"));
        assertEquals(0, dir.listFiles().length);
    }

    @Test
    public void a_file_that_is_not_pmtiles_is_refused() throws Exception {
        assumeTrue(native_loaded());
        make_dir();
        final byte[] junk = "<html>sign in</html>".repeat(2000).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        final String url = serve(junk, true, new AtomicInteger(0), new ArrayList<>(), new CountDownLatch(0));
        final JSONObject last = download(url, offline_map_logic.region(-10, 35, 30, 60, 2, 4));
        assertEquals("error", last.getString("phase"));
        assertTrue(last.getString("error"), last.getString("error").startsWith("file: "));
        assertEquals(0, dir.listFiles().length);
    }

    @Test
    public void cancel_ends_a_download_and_leaves_no_file() throws Exception {
        assumeTrue(native_loaded());
        make_dir();
        final CountDownLatch hold = new CountDownLatch(1); // the server holds every read after the third
        final String url = serve(fixture(), true, new AtomicInteger(0), Collections.synchronizedList(new ArrayList<>()), hold);
        final List<JSONObject> got = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch end = new CountDownLatch(1);
        assertTrue(offline_map.start(dir, url, offline_map_logic.region(-179, -80, 179, 80, 0, 6), (o) -> {
            got.add(o);
            if (o.optString("phase").equals("cancelled") || o.optString("phase").equals("error") || o.optString("phase").equals("done"))
                end.countDown();
        }));
        Thread.sleep(500);
        assertFalse("a second download is refused while one runs", offline_map.start(dir, url, offline_map_logic.region(0, 0, 1, 1, 2, 3), (o) -> {
        }));
        final long t0 = System.nanoTime();
        offline_map.cancel();
        assertTrue(end.await(5, TimeUnit.SECONDS));
        hold.countDown();
        assertTrue("ends at once, not after the read timeout", System.nanoTime() - t0 < 3_000_000_000L);
        assertEquals("cancelled", got.get(got.size() - 1).getString("phase"));
        for (int i = 0; i < 100 && offline_map.running(); i++)
            Thread.sleep(20);
        assertFalse(offline_map.running());
        assertEquals(0, dir.listFiles().length);
    }

    // the sweep lock (offline_map.sweep_lock): screens' sweeps from many threads beside downloads' starts all end
    @Test
    public void sweeps_from_many_threads_end() throws Exception {
        make_dir();
        final Thread[] t = new Thread[8];
        for (int k = 0; k < t.length; k++) {
            t[k] = new Thread(() -> {
                for (int i = 0; i < 500; i++)
                    offline_map.sweep_idle(dir);
            });
            t[k].start();
        }
        for (Thread x : t) {
            x.join(20000);
            assertFalse("a sweep is stuck", x.isAlive());
        }
        assertFalse("a sweep is no download", offline_map.running());
    }
}
