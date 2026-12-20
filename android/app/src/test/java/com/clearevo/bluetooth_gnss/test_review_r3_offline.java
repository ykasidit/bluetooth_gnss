package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.clearevo.libbluetooth_gnss_service.NativeParser;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;

/**
 * Review round 3 (Fable) of batray_merge phase 7, offline maps: the download loop and the tile server.
 *
 * R3-J1  offline_map.fetch(): `got += fetch_once(...)` counts a try's bytes only when the try returns. A try that
 * ends in an IOException after it wrote part of the body into the sink (a read timeout or a reset in the middle of
 * a range: the usual failure on a phone's network; on Android also every body that ends before its Content-Length,
 * which OkHttp's HttpURLConnection throws for and the JDK's reads as an end) leaves those bytes in the sink and `got` unchanged, so the retry
 * asks for the same range again and writes it after them. For a tile range the temp file is then longer than the
 * ranges, every later range sits at a wrong place, and the map is saved ("done") with other tiles' bytes; for a
 * leaf directory or the metadata the bytes given to the engine are a cut copy followed by a whole one.
 *
 * R3-J2  offline_map.fetch(): `got == len || len == FIRST_READ && got > 0` takes ANY short answer of a 16384-byte
 * request as whole, not only the first read of a file under 16 KB: a leaf directory or a merged tile range that is
 * exactly 16384 bytes long and whose body ends early without an error (a close-delimited body) is taken as it came.
 *
 * R3-J3  offline_map.run() never looks at the header's tile_type / tile_compression (pm_open answers both): a file
 * whose tiles the page cannot draw (tile_type 0 or 5, or tiles compressed with brotli / zstd, which offline_tiles
 * serves as stored) is downloaded whole and told "Saved. Choose Map: Offline to show it". For tile_type 0 / 5 the
 * page then leaves the file out of its list (app.js: offFiles = drawable(o.files)), so it has no Delete button
 * while it still counts against FILES_MAX.
 *
 * R3-J4  An area where the file has no tile (outside its coverage, or zoom levels it does not hold) ends as
 * "cannot_write": "The map could not be written on the phone." The engine's reason (layout: "the area holds no
 * tile of this map") is dropped by pm_head's null.
 *
 * R3-J5  tmp_<id>.ranges (up to 2 GB) and map_<id>.pmtiles.part are removed only by the finally of the run that
 * made them. A process that ends during a download (killed in the background, a crash, the phone switched off)
 * leaves them for good: nothing looks for them at a start, at a list or at the next download, the page does not
 * show them, and a later download removes them only if it happens to get the same id and reach the same step.
 *
 * R3-T1  offline_tiles.list() opens every saved map (get), FILES_MAX is 10, the glue keeps at most PMR_OPEN_MAX 8
 * readers: with nine or ten saved maps the ninth and tenth answer "too many map files open", are left out of the
 * list (no Delete button, never drawn) and still count for "too_many_maps".
 *
 * R3-T2  offline_tiles.delete() takes the file out of `open` under open_lock and deletes the file after it left
 * the lock. A tile request for that map in between (the map on screen asks for tiles in parallel) opens the file
 * again in get(): the deleted file's descriptor and its engine reader (one of 8) stay in `open` for the life of
 * the process, and a later download that gets the same id (next_id reuses the highest id once it is deleted) is
 * served from the deleted file.
 *
 * R3-T3  offline_tiles.serve() runs on WebView's request threads and catches IOException only. The engine's
 * offsets are u64, handed over as `o as i64`: a saved file whose header went bad on the phone (leaf or data offset
 * with its top bit set) answers a negative position, FileChannel.read(buffer, negative) throws
 * IllegalArgumentException, and that leaves shouldInterceptRequest uncaught (WebViewAssetLoader catches nothing).
 */
public class test_review_r3_offline {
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
            for (long id : offline_tiles.ids(dir))
                offline_tiles.delete(dir, id);
            final File[] f = dir.listFiles();
            if (f != null)
                for (File x : f)
                    x.delete();
            dir.delete();
        }
    }

    interface how {
        /** 0 = the part as asked; 1 = Content-Length of the whole part, half of it, then the connection is reset;
         *  2 = no Content-Length, half of the part, then a clean end. */
        int of(int n, long start, long len);
    }

    final List<long[]> asked = Collections.synchronizedList(new ArrayList<>());

    String serve(byte[] file, how h) throws Exception {
        srv = new java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"));
        final java.net.ServerSocket ss = srv;
        final AtomicInteger n = new AtomicInteger(0);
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
                    final Matcher m = range == null ? null : test_offline_map.RANGE.matcher(range);
                    if (m == null || !m.matches())
                        continue;
                    final long a = Long.parseLong(m.group(1));
                    final long b = Math.min(Long.parseLong(m.group(2)), file.length - 1);
                    final long len = b - a + 1;
                    asked.add(new long[]{a, len});
                    final int mode = h.of(n.getAndIncrement(), a, len);
                    final String head = "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + a + "-" + b + "/" + file.length + "\r\n"
                            + (mode == 2 ? "" : "Content-Length: " + len + "\r\n") + "Connection: close\r\n\r\n";
                    o.write(head.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
                    o.write(file, (int) a, (int) (mode == 0 ? len : len / 2));
                    o.flush();
                    if (mode == 1) { // the client has the half; then the connection is reset under its read
                        Thread.sleep(300);
                        c.setSoLinger(true, 0);
                    }
                } catch (Exception e) {
                    // closed (the test's end) or the client went away
                }
            }
        }, "test_r3_srv");
        srv_thread.start();
        offline_map.loopback_http_test = true;
        return "http://127.0.0.1:" + srv.getLocalPort() + "/m.pmtiles";
    }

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

    void make_dir() throws Exception {
        dir = Files.createTempDirectory("r3_offline").toFile();
    }

    static long u64(byte[] b, int at) {
        return java.nio.ByteBuffer.wrap(b, at, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong();
    }

    // ---- R3-J1 ----

    @Test
    public void r3_j1_a_retry_after_a_read_that_broke_midway_does_not_write_the_part_twice() throws Exception {
        final byte[] file = test_offline_map.fixture();
        final String url = serve(file, (n, a, len) -> n == 0 ? 1 : 0); // the first answer breaks after half its body
        final offline_map.job j = new offline_map.job((o) -> {
        });
        final ByteArrayOutputStream sink = new ByteArrayOutputStream();
        offline_map.fetch(j, url, 300000, 50000, sink);
        assertTrue("premise: the range was asked for more than once (the first read broke): " + asked.size(), asked.size() >= 2);
        assertEquals("the sink holds the range once", 50000, sink.size());
        assertArrayEquals(Arrays.copyOfRange(file, 300000, 350000), sink.toByteArray());
    }

    @Test
    public void r3_j1_a_download_whose_tile_read_broke_once_saves_the_right_tiles() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        make_dir();
        final byte[] src = test_offline_map.fixture();
        final long data_offset = u64(src, 56);
        final AtomicBoolean cut = new AtomicBoolean(false);
        // the first read of tile data breaks after half its body; everything else is served as asked
        final String url = serve(src, (n, a, len) -> a >= data_offset && len > 4096 && cut.compareAndSet(false, true) ? 1 : 0);
        final JSONObject last = download(url, offline_map_logic.region(-10, 35, 30, 60, 2, 7));
        assertTrue("premise: a tile read broke once", cut.get());
        if (!"done".equals(last.getString("phase")))
            return; // a download that fails after a broken read saves nothing wrong
        final byte[] out = Files.readAllBytes(new File(dir, offline_map_logic.file_name(1)).toPath());
        final JSONObject so = new JSONObject(NativeParser.pm_ropen(Arrays.copyOf(src, 16384)));
        final JSONObject oo = new JSONObject(NativeParser.pm_ropen(Arrays.copyOf(out, Math.min(out.length, 16384))));
        try {
            int wrong = 0, n = 0;
            for (int z = 2; z <= 7; z++)
                for (int x = test_offline_map.tx(-10, z); x <= test_offline_map.tx(30, z); x++)
                    for (int y = test_offline_map.ty(60, z); y <= test_offline_map.ty(35, z); y++) {
                        final byte[] want = test_offline_map.tile(so.getLong("h"), src, z, x, y);
                        byte[] got;
                        try {
                            got = test_offline_map.tile(oo.getLong("h"), out, z, x, y);
                        } catch (RuntimeException e) {
                            got = null; // bytes past the saved file's end
                        }
                        n++;
                        if (!Arrays.equals(want, got))
                            wrong++;
                    }
            assertEquals("tiles of the saved map (told \"done\") that are not the source's, of " + n, 0, wrong);
        } finally {
            NativeParser.pm_rclose(so.getLong("h"));
            NativeParser.pm_rclose(oo.getLong("h"));
        }
    }

    // ---- R3-J2 ----

    @Test
    public void r3_j2_a_short_body_of_a_16384_byte_range_is_not_taken_as_whole() throws Exception {
        final byte[] file = test_offline_map.fixture();
        final String url = serve(file, (n, a, len) -> 2); // every answer: half the part, no Content-Length, a clean end
        final offline_map.job j = new offline_map.job((o) -> {
        });
        final ByteArrayOutputStream sink = new ByteArrayOutputStream();
        try {
            offline_map.fetch(j, url, 300000, offline_map.FIRST_READ, sink); // a leaf directory or a tile range of that length
        } catch (IOException e) {
            return; // refused: nothing short is used
        }
        assertEquals("fetch() returned as done: the bytes it wrote for a 16384-byte range not at the file's end", 16384, sink.size());
    }

    // ---- R3-J3 ----

    JSONObject download_with_header_byte(int at, int v) throws Exception {
        make_dir();
        final byte[] src = test_offline_map.fixture();
        src[at] = (byte) v;
        final String url = serve(src, (n, a, len) -> 0);
        return download(url, offline_map_logic.region(-10, 35, 30, 60, 2, 4));
    }

    @Test
    public void r3_j3_a_file_of_a_tile_type_the_page_cannot_draw_is_not_saved() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        final JSONObject last = download_with_header_byte(99, 5); // AVIF: offline_map_logic.mime_of gives null, the page's drawable() leaves it out
        assertEquals("a map no screen can draw or list was downloaded and told as saved: " + last + ", saved ids "
                + Arrays.toString(offline_tiles.ids(dir)), "error", last.getString("phase"));
    }

    @Test
    public void r3_j3_a_file_whose_tiles_are_brotli_compressed_is_not_saved() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        final JSONObject last = download_with_header_byte(98, 3); // offline_tiles.serve inflates gzip only: these go out as stored
        assertEquals("a map whose tiles are served still compressed was downloaded and told as saved: " + last, "error", last.getString("phase"));
    }

    // ---- R3-J4 ----

    @Test
    public void r3_j4_an_area_without_tiles_is_not_told_as_a_write_failure() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        make_dir();
        final String url = serve(test_offline_map.fixture(), (n, a, len) -> 0);
        final JSONObject last = download(url, offline_map_logic.region(-10, 35, 30, 60, 10, 12)); // the file ends at zoom 8
        assertEquals("error", last.getString("phase"));
        assertNotEquals("\"The map could not be written on the phone.\" for an area the file has no tiles for", "cannot_write", last.getString("error"));
    }

    // ---- R3-J5 ----

    @Test
    public void r3_j5_files_left_by_a_download_that_died_are_removed() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        make_dir();
        // a process that ended in the middle of download 3 (maps 1 and 2 deleted since)
        Files.write(new File(dir, "tmp_3.ranges").toPath(), new byte[100000]);
        Files.write(new File(dir, offline_map_logic.file_name(3) + ".part").toPath(), new byte[50000]);
        offline_tiles.list(dir); // the web screen opens: "ready" -> send_maps
        final String url = serve(test_offline_map.fixture(), (n, a, len) -> 0);
        final JSONObject last = download(url, offline_map_logic.region(-10, 35, 30, 60, 2, 4));
        assertEquals(last.toString(), "done", last.getString("phase"));
        final String[] names = dir.list();
        Arrays.sort(names);
        assertArrayEquals("after the web screen listed the maps and a whole download ran, the dead download's files are still there: "
                + Arrays.toString(names), new String[]{offline_map_logic.file_name(1)}, names);
    }

    // ---- R3-T1 ----

    @Test
    public void r3_t1_ten_saved_maps_are_all_listed() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        make_dir();
        final byte[] head = Arrays.copyOf(test_offline_map.fixture(), 16384); // header and root: all a list needs
        for (int id = 1; id <= offline_map_logic.FILES_MAX; id++)
            Files.write(new File(dir, offline_map_logic.file_name(id)).toPath(), head);
        assertEquals(offline_map_logic.FILES_MAX, offline_tiles.ids(dir).length);
        assertEquals("maps in the page's list (a map left out has no Delete button and still counts for \"too_many_maps\")",
                offline_map_logic.FILES_MAX, offline_tiles.list(dir).length());
    }

    // ---- R3-T2 ----

    @SuppressWarnings("unchecked")
    static Map<String, Object> open_map() throws Exception {
        final java.lang.reflect.Field f = offline_tiles.class.getDeclaredField("open");
        f.setAccessible(true);
        return (Map<String, Object>) f.get(null);
    }

    static Object open_lock() throws Exception {
        final java.lang.reflect.Field f = offline_tiles.class.getDeclaredField("open_lock");
        f.setAccessible(true);
        return f.get(null);
    }

    @Test
    public void r3_t2_a_tile_request_during_delete_does_not_keep_the_deleted_file_open() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        make_dir();
        final byte[] head = Arrays.copyOf(test_offline_map.fixture(), 16384);
        final File f = new File(dir, offline_map_logic.file_name(1));
        final AtomicBoolean go = new AtomicBoolean(true);
        final Thread[] t = new Thread[3]; // the page's tile requests for map 1 (WebView's worker threads)
        for (int k = 0; k < t.length; k++) {
            t[k] = new Thread(() -> {
                while (go.get())
                    offline_tiles.get(dir, 1);
            }, "r3_tiles");
            t[k].start();
        }
        int kept = 0, rounds = 0;
        try {
            final long end = System.nanoTime() + 20_000_000_000L;
            for (; rounds < 3000 && kept == 0 && System.nanoTime() < end; rounds++) {
                Files.write(f.toPath(), head);
                while (offline_tiles.get(dir, 1) == null)
                    Thread.yield();
                assertTrue(offline_tiles.delete(dir, 1));
                Thread.sleep(1); // a request that was inside get() ends
                final boolean still;
                synchronized (open_lock()) {
                    still = open_map().containsKey(new File(dir, offline_map_logic.file_name(1)).getPath()); // keyed by path since R11
                }
                if (still && !f.exists())
                    kept++;
                offline_tiles.delete(dir, 1); // closes what a late request opened
            }
        } finally {
            go.set(false);
            for (Thread x : t)
                x.join(5000);
            offline_tiles.delete(dir, 1);
        }
        assertEquals("deletes (of " + rounds + ") after which the deleted file was still open in offline_tiles.open, its reader held", 0, kept);
    }

    // ---- R3-T3 ----

    @Test
    public void r3_t3_a_saved_file_with_a_bad_offset_answers_no_tile_and_throws_nothing() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        make_dir();
        final byte[] f = test_offline_map.fixture();
        assertTrue("premise: the fixture's tiles are behind leaf directories", u64(f, 48) > 0);
        f[47] |= (byte) 0x80; // leaf_offset, top bit
        f[63] |= (byte) 0x80; // data_offset, top bit
        Files.write(new File(dir, offline_map_logic.file_name(1)).toPath(), f);
        try {
            offline_tiles.serve(dir, "1/3/4/2"); // null (404) or a 204: both are answers
        } catch (RuntimeException e) {
            throw new AssertionError("serve() threw on WebView's request thread: " + e, e);
        }
    }
}
