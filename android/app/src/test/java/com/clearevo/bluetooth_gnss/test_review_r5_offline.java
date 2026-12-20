package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

/**
 * Review round 5 (Opus) of batray_merge phase 7, offline maps, at 5a0e3a1 (engine aa23467).
 *
 * R5-J1  (offline_map.fetch_once, R4-J3's If-Match) The first answer's ETag is sent back as If-Match on every later
 * request, as it came, weak or strong. RFC 9110 13.1.1: an origin server MUST use the strong comparison function for
 * If-Match, and a weak entity tag never matches strongly (8.8.3.2). A server that names its files with weak ETags
 * (W/"size-mtime", the default of several file servers) therefore answers 412 to the second request of every
 * download, and every download from it ends "The file on the server changed during the download" after the first
 * read: no map can ever be saved from such a server, though the file never changed. Before 5a0e3a1 they downloaded.
 *
 * R5-J2  (offline_tiles.ids / list, offline_map.run's FILES_MAX check) A saved file that the engine reader refuses
 * (damaged on the phone, or written by an earlier build that a later engine refuses) is counted by ids() but left out
 * of list(). The page never sees it, so it can never be deleted from the app; it keeps its space, and FILES_MAX counts
 * it: with ten such files the page shows no saved map and every download is refused "Ten maps are saved: delete one
 * first." with nothing to delete.
 *
 * R5-J3  (offline_tiles.gunzip, under serve) A gzip tile is inflated into a ByteArrayOutputStream pre-sized to three
 * times the stored tile: 189 MB for a 63 MB tile (TILE_BYTES_MAX is 64 MB), beside the 63 MB read. A heap of 256 MB
 * (a common Android per-app limit, dalvik.vm.heapgrowthlimit; many tablets have less) cannot hold it, and the
 * OutOfMemoryError is an Error: serve's catch (IOException | RuntimeException) lets it out of WebView's request
 * handling (R3-T3's rule: nothing may leave it), which ends the app. One tile is served here in a child JVM with
 * -Xmx256m; without the pre-size the same tile is served (inflating needs about 190 MB at its peak).
 */
public class test_review_r5_offline {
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

    final List<String> if_match = Collections.synchronizedList(new ArrayList<>());
    final List<Integer> statuses = Collections.synchronizedList(new ArrayList<>());

    /** Serves file with the given ETag and RFC 9110 If-Match: strong comparison (a weak tag never matches). */
    String serve(byte[] file, String etag) throws Exception {
        srv = new java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"));
        final java.net.ServerSocket ss = srv;
        srv_thread = new Thread(() -> {
            while (!ss.isClosed()) {
                try (java.net.Socket c = ss.accept()) {
                    c.setSoTimeout(10000);
                    final java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream(), StandardCharsets.ISO_8859_1));
                    String range = null, im = null;
                    for (String l = in.readLine(); l != null && !l.isEmpty(); l = in.readLine()) {
                        final String low = l.toLowerCase(Locale.ROOT);
                        if (low.startsWith("range:"))
                            range = l.substring(6).trim();
                        if (low.startsWith("if-match:"))
                            im = l.substring(9).trim();
                    }
                    if_match.add(im == null ? "-" : im);
                    final OutputStream o = c.getOutputStream();
                    // RFC 9110 13.1.1: strong comparison; both tags must be strong and equal
                    if (im != null && !im.equals("*") && (im.startsWith("W/") || etag.startsWith("W/") || !im.equals(etag))) {
                        statuses.add(412);
                        o.write("HTTP/1.1 412 Precondition Failed\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                        continue;
                    }
                    final Matcher m = range == null ? null : test_offline_map.RANGE.matcher(range);
                    if (m == null || !m.matches())
                        continue;
                    final long a = Long.parseLong(m.group(1));
                    if (a >= file.length) {
                        o.write(("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */" + file.length + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                                .getBytes(StandardCharsets.ISO_8859_1));
                        continue;
                    }
                    final long b = Math.min(Long.parseLong(m.group(2)), file.length - 1);
                    final long len = b - a + 1;
                    statuses.add(206);
                    o.write(("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + a + "-" + b + "/" + file.length + "\r\nContent-Length: " + len
                            + "\r\nETag: " + etag + "\r\nLast-Modified: Sat, 19 Dec 2026 01:00:00 GMT\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                    o.write(file, (int) a, (int) len);
                    o.flush();
                } catch (Exception e) {
                    // closed (the test's end) or the client went away
                }
            }
        }, "test_r5_srv");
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

    // ---- R5-J1 ----

    @Test
    public void r5_j1_premise_a_strong_etag_downloads() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r5_offline").toFile();
        final String url = serve(test_offline_map.fixture(), "\"v1\"");
        final JSONObject last = download(dir, url, offline_map_logic.region(-10, 35, 30, 60, 2, 5));
        assertEquals("a strong ETag, unchanged file: " + last, "done", last.optString("phase"));
        assertTrue("premise: If-Match was sent after the first answer: " + if_match, if_match.contains("\"v1\""));
    }

    @Test
    public void r5_j1_a_server_with_weak_etags_is_downloaded_from() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r5_offline").toFile();
        final String url = serve(test_offline_map.fixture(), "W/\"5d1-17a3\"");
        final JSONObject last = download(dir, url, offline_map_logic.region(-10, 35, 30, 60, 2, 5));
        assertEquals("the file never changed; the requests after the first carried If-Match " + if_match + " and were answered "
                + statuses + " (a weak tag never matches under If-Match's strong comparison): " + last, "done", last.optString("phase"));
    }

    // ---- R5-J2 ----

    @Test
    public void r5_j2_maps_the_page_cannot_see_do_not_fill_the_ten_places() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r5_offline").toFile();
        // ten saved files the engine reader refuses (damaged on the phone: their first bytes are not a header)
        for (int id = 1; id <= offline_map_logic.FILES_MAX; id++)
            Files.write(new File(dir, offline_map_logic.file_name(id)).toPath(), new byte[4096]);
        final JSONArray shown = offline_tiles.list(dir);
        assertEquals("premise: the page's list holds none of them (so none can be deleted from the page)", 0, shown.length());
        assertEquals("premise: they are counted", offline_map_logic.FILES_MAX, offline_tiles.ids(dir).length);
        final String url = serve(test_offline_map.fixture(), "\"v1\"");
        final JSONObject last = download(dir, url, offline_map_logic.region(-10, 35, 30, 60, 2, 5));
        assertNotEquals("the page lists no saved map and offers nothing to delete, yet the download is refused as "
                + "\"Ten maps are saved: delete one first.\": " + last, "too_many_maps", last.optString("error"));
    }

    // ---- R5-J3 ----

    /** A PMTiles v3 file with one gzip png tile at z0 holding `raw` bytes, stored (deflate level 0). */
    static File big_gzip_tile_file(File into, int raw) throws Exception {
        final File gz = new File(into, "tile.gz");
        try (OutputStream o = new GZIPOutputStream(new FileOutputStream(gz), 1 << 16) {
            {
                def.setLevel(Deflater.NO_COMPRESSION);
            }
        }) {
            final byte[] z = new byte[1 << 20];
            for (int left = raw; left > 0; left -= z.length)
                o.write(z, 0, Math.min(left, z.length));
        }
        final long tlen = gz.length();
        final ByteArrayOutputStream ro = new ByteArrayOutputStream();
        test_review_r4_offline.varint(ro, 1);
        test_review_r4_offline.varint(ro, 0); // tile id 0
        test_review_r4_offline.varint(ro, 1); // run 1
        test_review_r4_offline.varint(ro, tlen);
        test_review_r4_offline.varint(ro, 1); // offset 0 (+1)
        final byte[] root = ro.toByteArray();
        final ByteBuffer b = ByteBuffer.allocate(127 + root.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put("PMTiles".getBytes(StandardCharsets.US_ASCII)).put((byte) 3);
        b.putLong(127).putLong(root.length);
        b.putLong(127 + root.length).putLong(0); // metadata
        b.putLong(127 + root.length).putLong(0); // leaves
        b.putLong(127 + root.length).putLong(tlen); // data
        b.putLong(1).putLong(1).putLong(1);
        b.put((byte) 1).put((byte) 1).put((byte) 2).put((byte) 2); // clustered, internal none, tile gzip, png
        b.put((byte) 0).put((byte) 0);
        b.putInt(-1_800_000_000).putInt(-850_000_000).putInt(1_800_000_000).putInt(850_000_000);
        b.put((byte) 0).putInt(0).putInt(0);
        b.put(root);
        final File out = new File(into, offline_map_logic.file_name(1));
        try (OutputStream o = new FileOutputStream(out); InputStream in = Files.newInputStream(gz.toPath())) {
            o.write(b.array());
            in.transferTo(o);
        }
        assertTrue(gz.delete());
        return out;
    }

    /** The child JVM: serves tile 0/0/0 of map 1 in args[0]; prints what serve() did. */
    public static void main(String[] args) {
        try {
            final Object r = offline_tiles.serve(new File(args[0]), "1/0/0/0");
            System.out.println("R5J3 RETURNED " + (r == null ? "null" : "response"));
        } catch (Throwable t) {
            System.out.println("R5J3 THROWN " + t.getClass().getName());
        }
    }

    String child_serve(File d) throws Exception {
        final String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
        final ProcessBuilder pb = new ProcessBuilder(java, "-Xmx256m", "-Djava.library.path=" + System.getProperty("java.library.path"),
                "-cp", System.getProperty("java.class.path"), test_review_r5_offline.class.getName(), d.getPath());
        pb.redirectErrorStream(true);
        final Process p = pb.start();
        final String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue("the child ends", p.waitFor(120, TimeUnit.SECONDS));
        return out;
    }

    static String tail(String s) {
        final String t = s.trim();
        return t.length() > 1200 ? t.substring(t.length() - 1200) : t;
    }

    @Test
    public void r5_j3_a_large_gzip_tile_is_served_within_a_256_mb_heap() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r5_offline").toFile();
        final int raw = 63 << 20;
        final File f = big_gzip_tile_file(dir, raw);
        assertTrue("premise: the stored tile is under TILE_BYTES_MAX", f.length() - 200 < offline_map_logic.TILE_BYTES_MAX);
        final String out = child_serve(dir);
        assertTrue("premise: the child ran serve(): " + tail(out), out.contains("R5J3 "));
        assertTrue("a 63 MB gzip tile, served in a 256 MB heap: serve() must answer (a response or null), never throw out of "
                + "WebView's request handling: " + tail(out), out.contains("R5J3 RETURNED"));
    }
}
