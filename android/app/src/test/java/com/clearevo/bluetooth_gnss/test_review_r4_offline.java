package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;

/**
 * Review round 4 (Fable) of batray_merge phase 7, offline maps, at c260966 (engine 43bac0c).
 *
 * R4-P1  (engine pmtiles.rs decompress(), and offline_map.run()'s 64 MB bound on a leaf) DIR_MAX, 16 MB, bounds a
 * directory only when the file's header says its directories are gzip. With internal_compression 1 (none: the
 * header is the server's to write) a leaf directory is taken at any size the shell fetched, and the shell fetches
 * up to 64 MB: dir_parse then makes up to len / 4 entries of 24 bytes (a 64 MB leaf: 16.7 million entries, 400 MB in
 * one allocation, beside the copies of the 64 MB in Java, in JNI and in to_vec). A failed allocation in Rust is an
 * abort, not a panic pm_guard catches: the app dies in pm_leaf. Here a 20 MB leaf (5 million entries) is taken and
 * the download goes on. The engine half is review_r4_pmtiles_tests.rs r4_p1_*.
 *
 * R4-J1  offline_tiles.list() sweeps "only while no download runs": `if (!offline_map.running()) sweep(dir)` is a
 * check and then an act, with nothing between them and offline_map.start(). list() runs on a main_work thread
 * (web_activity.send_maps: at the page's "ready", after a Delete, at a download's end), start() on the main thread.
 * A list that read running() == false just before a start deletes the new download's tmp_<id>.ranges (and its
 * .part) when it reaches the files: the download then ends as "network" (the temp file is gone when write() opens
 * it) after everything was fetched. The test holds the list between its check and its listing.
 *
 * R4-J2  A refusal of the engine's layout (pm_head) reaches the person as "cannot_write": "The map could not be
 * written on the phone." pm_head answers null for every layout error, and run() turns null into "cannot_write";
 * offline_map_logic.engine_reason's "holds no tile" branch can never run (that text comes only from layout, which
 * only pm_head calls). So a source file whose tiles overlap (R3-P1's refusal, "tiles overlap in this file"), or
 * whose header says internal_compression 0, is downloaded whole (up to 2 GB of ranges: the refusal comes after
 * the last range) and then blamed on the phone's storage. The same words end the download of a file that is
 * shorter on the server than its header says (a copy still being uploaded, a cut one): fetch() takes the part
 * that ends at the file's end as whole for any range (R3-J2's rule, meant for the first read of a small file),
 * the temp file is short, and write() finds no bytes for the last tiles: "cannot_write".
 *
 * R4-J3  Nothing ties the parts of one download to one version of the file. A download is tens to thousands of
 * Range requests over minutes; fetch_once() sends no If-Match / If-Range and compares neither the ETag, the
 * Last-Modified nor the total length of Content-Range between answers (part_len reads the total only to accept a
 * short part). A file replaced on the server while a download runs (an address like .../latest.pmtiles that a
 * nightly build writes over) gives directories of the old file and tile bytes of the new one at the old offsets:
 * the map is written, renamed and told "Saved", and every tile fetched after the change is other bytes.
 */
public class test_review_r4_offline {
    java.net.ServerSocket srv;
    Thread srv_thread;
    File dir;
    final CountDownLatch never = new CountDownLatch(1);

    @After
    public void end() throws Exception {
        never.countDown();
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
            final File[] f = new File(dir.getPath()).listFiles();
            if (f != null)
                for (File x : f)
                    x.delete();
            dir.delete();
        }
    }

    interface gate {
        /** Called before a part is answered (may wait). */
        void at(long start, long len) throws Exception;
    }

    final List<long[]> asked = Collections.synchronizedList(new ArrayList<>());

    /** As serve(file, g), but a part that starts at or past `from` comes from `later` (the file as replaced on the
     *  server: another ETag, another total length). */
    String serve_replaced(byte[] file, byte[] later, long from) throws Exception {
        this.later = later;
        this.later_from = from;
        return serve(file, (a, len) -> {
        });
    }

    byte[] later;
    long later_from = Long.MAX_VALUE;

    String serve(byte[] first_file, gate g) throws Exception {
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
                    final Matcher m = range == null ? null : test_offline_map.RANGE.matcher(range);
                    if (m == null || !m.matches())
                        continue;
                    final long a = Long.parseLong(m.group(1));
                    final boolean new_file = a >= later_from;
                    final byte[] file = new_file ? later : first_file;
                    if (a >= file.length) {
                        o.write(("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */" + file.length + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
                        continue;
                    }
                    final long b = Math.min(Long.parseLong(m.group(2)), file.length - 1);
                    final long len = b - a + 1;
                    asked.add(new long[]{a, len});
                    g.at(a, len);
                    o.write(("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + a + "-" + b + "/" + file.length + "\r\nContent-Length: " + len
                            + "\r\nETag: \"" + (new_file ? "v2" : "v1") + "\"\r\nLast-Modified: " + (new_file ? "Sun, 20 Dec 2026 01:00:00 GMT" : "Sat, 19 Dec 2026 01:00:00 GMT")
                            + "\r\nConnection: close\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
                    o.write(file, (int) a, (int) len);
                    o.flush();
                } catch (Exception e) {
                    // closed (the test's end) or the client went away
                }
            }
        }, "test_r4_srv");
        srv_thread.start();
        offline_map.loopback_http_test = true;
        return "http://127.0.0.1:" + srv.getLocalPort() + "/m.pmtiles";
    }

    JSONObject download(File into, String url, double[] region) throws Exception {
        final List<JSONObject> got = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch end = new CountDownLatch(1);
        assertTrue(offline_map.start(into, url, region, (o) -> {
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

    // ---- a PMTiles v3 file made here: directories stored without compression ----

    static void varint(ByteArrayOutputStream o, long v) {
        while ((v & ~0x7fL) != 0) {
            o.write((int) ((v & 0x7f) | 0x80));
            v >>>= 7;
        }
        o.write((int) v);
    }

    /** entries: {tile_id, offset, length, run_length} (run_length 0: a leaf), ascending ids. */
    static byte[] dir_of(long[][] e) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        varint(o, e.length);
        long last = 0;
        for (long[] x : e) {
            varint(o, x[0] - last);
            last = x[0];
        }
        for (long[] x : e)
            varint(o, x[3]);
        for (long[] x : e)
            varint(o, x[2]);
        for (long[] x : e)
            varint(o, x[1] + 1);
        return o.toByteArray();
    }

    /** header + root + leaves + data; png tiles, nothing compressed, the whole world at zoom 0 to 14. */
    static byte[] pmtiles(int internal_compression, byte[] root, byte[] leaves, byte[] data) {
        final ByteBuffer b = ByteBuffer.allocate(127 + root.length + leaves.length + data.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put("PMTiles".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).put((byte) 3);
        b.putLong(127).putLong(root.length); // root
        b.putLong(127 + root.length).putLong(0); // metadata: none
        b.putLong(127 + root.length).putLong(leaves.length);
        b.putLong(127 + root.length + leaves.length).putLong(data.length);
        b.putLong(0).putLong(0).putLong(0); // addressed tiles, tile entries, tile contents
        b.put((byte) 1).put((byte) internal_compression).put((byte) 1).put((byte) 2); // clustered, internal, tile compression none, png
        b.put((byte) 0).put((byte) 14);
        b.putInt(-1_800_000_000).putInt(-850_000_000).putInt(1_800_000_000).putInt(850_000_000);
        b.put((byte) 0).putInt(0).putInt(0);
        assertEquals(127, b.position());
        b.put(root).put(leaves).put(data);
        return b.array();
    }

    // ---- R4-P1 ----

    @Test
    public void r4_p1_a_20_mb_leaf_directory_stored_without_compression_is_refused() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r4_offline").toFile();
        final int n = 5_000_000; // entries: ids 1.., run 1, length 1, each tile one byte after the one before
        final ByteArrayOutputStream lo = new ByteArrayOutputStream(4 * n + 8);
        varint(lo, n);
        final byte[] ones = new byte[3 * n];
        java.util.Arrays.fill(ones, (byte) 1);
        lo.write(ones);
        lo.write(1);
        lo.write(new byte[n - 1]);
        final byte[] leaf = lo.toByteArray();
        assertTrue("premise: the leaf is larger than the engine's DIR_MAX (16 MB)", leaf.length > 16 << 20);
        final byte[] src = pmtiles(1, dir_of(new long[][]{{0, 0, leaf.length, 0}}), leaf, new byte[n]);
        final String url = serve(src, (a, len) -> {
        });
        final JSONObject last = download(dir, url, offline_map_logic.region(-170, -80, 170, 80, 0, 1));
        long leaf_asked = 0;
        for (long[] a : asked)
            if (a[1] == leaf.length)
                leaf_asked++;
        assertTrue("premise: the download reached the leaf directory", leaf_asked > 0 || "error".equals(last.optString("phase")));
        assertEquals("a " + (leaf.length >> 20) + " MB leaf directory (5 million entries; DIR_MAX is 16 MB) was taken and the download went on: " + last,
                "error", last.optString("phase"));
        final String why = last.optString("error");
        assertTrue("refused as a file the app cannot read: " + why, why.startsWith("file: ") || why.equals("bad_directory"));
    }

    // ---- R4-J1 ----

    /** A folder whose listing can be held for one thread (the list's sweep, between its check and its act). */
    static final class held_dir extends File {
        final transient CountDownLatch in_list = new CountDownLatch(1), go = new CountDownLatch(1);
        final transient AtomicBoolean held = new AtomicBoolean(false);

        held_dir(String path) {
            super(path);
        }

        @Override
        public File[] listFiles() {
            if (Thread.currentThread().getName().equals("r4_list") && held.compareAndSet(false, true)) {
                in_list.countDown();
                try {
                    go.await(60, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return super.listFiles();
        }
    }

    @Test
    public void r4_j1_a_list_that_began_before_a_download_does_not_remove_the_downloads_files() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        final held_dir d = new held_dir(Files.createTempDirectory("r4_offline").toFile().getPath());
        dir = d;
        final byte[] src = test_offline_map.fixture();
        final long data_offset = test_review_r3_offline.u64(src, 56);
        final CountDownLatch at_data = new CountDownLatch(1), data_go = new CountDownLatch(1);
        final String url = serve(src, (a, len) -> {
            if (a >= data_offset) { // the tile data: the temp file is open by now
                at_data.countDown();
                data_go.await(60, TimeUnit.SECONDS);
            }
        });
        // the page's list (web_activity.send_maps on a main_work thread): no download runs, so it goes on to sweep
        assertFalse(offline_map.running());
        final Thread list = new Thread(() -> offline_tiles.list(d), "r4_list");
        list.start();
        assertTrue("premise: the list is past its running() check, at the folder", d.in_list.await(10, TimeUnit.SECONDS));
        // the person taps Download (the main thread): a download starts and reaches its tile data
        final List<JSONObject> got = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch end = new CountDownLatch(1);
        assertTrue(offline_map.start(d, url, offline_map_logic.region(-10, 35, 30, 60, 2, 5), (o) -> {
            got.add(o);
            final String p = o.optString("phase");
            if (p.equals("done") || p.equals("error") || p.equals("cancelled"))
                end.countDown();
        }));
        assertTrue("premise: the download reached its tile data", at_data.await(30, TimeUnit.SECONDS));
        final File tmp = new File(d.getPath(), "tmp_1.ranges");
        assertTrue("premise: the download's temp file is there", tmp.isFile());
        // the list goes on
        d.go.countDown();
        list.join(10000);
        assertFalse(list.isAlive());
        final boolean swept = !tmp.exists();
        data_go.countDown();
        assertTrue("the download ends", end.await(60, TimeUnit.SECONDS));
        final JSONObject last = got.get(got.size() - 1);
        assertFalse("the list's sweep removed the running download's temp file", swept);
        assertEquals("the download a list ran beside: " + last, "done", last.optString("phase"));
    }

    // ---- R4-J2 ----

    @Test
    public void r4_j2_a_file_the_engine_refuses_to_lay_out_is_not_told_as_a_write_failure() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r4_offline").toFile();
        // two tiles (zoom 1) whose bytes overlap: 0..1000 and 500..1500 (a damaged file; R3-P1 refuses it)
        final byte[] src = pmtiles(1, dir_of(new long[][]{{1, 0, 1000, 1}, {2, 500, 1000, 1}}), new byte[0], new byte[1500]);
        final String url = serve(src, (a, len) -> {
        });
        final JSONObject last = download(dir, url, offline_map_logic.region(-170, -80, 170, 80, 0, 1));
        assertEquals("premise: the download is refused: " + last, "error", last.optString("phase"));
        final String why = last.optString("error");
        assertNotEquals("the engine refused the file's tiles (they overlap); the person is told \"The map could not be written on the phone.\"",
                "cannot_write", why);
        assertTrue("the reason names the file: " + why, why.startsWith("file: "));
    }

    @Test
    public void r4_j2_a_file_cut_short_on_the_server_is_not_told_as_a_write_failure() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r4_offline").toFile();
        final byte[] src = test_offline_map.fixture();
        final long data_offset = test_review_r3_offline.u64(src, 56);
        final double[] region = offline_map_logic.region(-10, 35, 30, 60, 2, 5);
        // the whole file first: where the last tile range of this area ends
        String url = serve(src, (a, len) -> {
        });
        JSONObject last = download(dir, url, region);
        assertEquals("premise: the whole file downloads: " + last, "done", last.optString("phase"));
        long data_end = 0;
        for (long[] a : asked)
            if (a[0] >= data_offset)
                data_end = Math.max(data_end, a[0] + a[1]);
        assertTrue("premise: tile data was read", data_end > data_offset + 200);
        srv.close();
        srv_thread.join(5000);
        asked.clear();
        // the same file, cut 100 bytes before that end (a copy still being uploaded)
        url = serve(java.util.Arrays.copyOf(src, (int) data_end - 100), (a, len) -> {
        });
        last = download(dir, url, region);
        assertEquals("premise: a cut file is not saved: " + last, "error", last.optString("phase"));
        assertNotEquals("the server's file ends before the tiles its own directory names; the person is told \"The map could not be written on the phone.\"",
                "cannot_write", last.optString("error"));
    }

    // ---- R4-J3 ----

    @Test
    public void r4_j3_a_file_replaced_on_the_server_during_a_download_is_not_saved_as_a_map() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r4_offline").toFile();
        final byte[] src = test_offline_map.fixture();
        final long data_offset = test_review_r3_offline.u64(src, 56);
        // the file as replaced while the download read its index: other tile bytes, another length, another ETag
        final byte[] later = java.util.Arrays.copyOf(src, src.length + 4096);
        for (int i = (int) data_offset; i < later.length; i++)
            later[i] = (byte) (later[i] ^ 0x5a);
        final String url = serve_replaced(src, later, data_offset);
        final JSONObject last = download(dir, url, offline_map_logic.region(-10, 35, 30, 60, 2, 5));
        boolean data_asked = false;
        for (long[] a : asked)
            data_asked |= a[0] >= data_offset;
        assertTrue("premise: tile data was asked for (and answered from the replaced file): " + last, data_asked);
        assertNotEquals("directories of the first file, tile bytes of the file that replaced it (ETag \"v1\" then \"v2\", total "
                + src.length + " then " + later.length + "): told as saved, ids " + java.util.Arrays.toString(offline_tiles.ids(dir)), "done", last.optString("phase"));
        assertEquals("no map is kept", 0, offline_tiles.ids(dir).length);
    }
}
