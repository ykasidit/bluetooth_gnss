package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;

/**
 * Review round 5 (Sonnet) of batray_merge phase 7, offline maps, at 5a0e3a1 (engine aa23467).
 *
 * R5S-J1  fetch_once() sends If-Match with the first answer's ETag as it came. RFC 9110 13.1.1: If-Match is compared
 * STRONGLY, a weak tag (W/"...") never matches, so a conforming server answers 412 to every later request and the
 * download ends "file_changed" although nothing changed. A weak tag is what many servers and CDNs write when they
 * transform a body (compression, edge rewriting).
 *
 * R5S-J2  A write failure on the phone is told as "network" ("no answer from the server. Check the connection").
 * run() catches Throwable and answers "network" for every IOException that is not its own refusal; the temp file, the
 * part file and every sink write (fetch() catches the sink's IOException as a failed read and retries it) go through
 * that. Here the temp file cannot be created (a directory stands where it goes).
 *
 * R5S-J3  429 Too Many Requests (and 408) are refused at once as "bad_answer" ("something other than the part
 * asked for") with no retry; only 5xx is retried. A download is thousands of Range requests against one address:
 * a public bucket or CDN that rate-limits answers 429 and the whole download is dropped at the first one.
 *
 * R5S-J4  Nothing bounds the bytes of directories a download fetches: BYTES_MAX (2 GB) bounds only the tile ranges,
 * after the directories; each leaf may be DIR_BYTES_MAX (16 MB) and the engine asks for up to 100000 of them. A server
 * that lists leaves of 16 MB each (zeros are a valid empty directory) makes the phone read and parse them all.
 */
public class test_review_r5s_offline {
    java.net.ServerSocket srv;
    Thread srv_thread;
    File dir;

    @After
    public void end() throws Exception {
        offline_map.cancel();
        for (int i = 0; i < 200 && offline_map.running(); i++)
            Thread.sleep(50);
        offline_map.loopback_http_test = false;
        if (srv != null)
            srv.close();
        if (srv_thread != null)
            srv_thread.join(5000);
        if (dir != null)
            rm(dir);
    }

    static void rm(File f) {
        final File[] c = f.listFiles();
        if (c != null)
            for (File x : c)
                rm(x);
        f.delete();
    }

    interface answer {
        /** null = answer normally; else the whole raw response. */
        String special(int n, long a, long b, String if_match);
    }

    final List<long[]> asked = Collections.synchronizedList(new ArrayList<>());
    final AtomicInteger count = new AtomicInteger();

    /** A file served by Range; `zero_after`: bytes from there on (up to `total`) are zeros, made on the fly. */
    String serve(byte[] prefix, long total, String etag_header, answer sp) throws Exception {
        srv = new java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"));
        final java.net.ServerSocket ss = srv;
        srv_thread = new Thread(() -> {
            while (!ss.isClosed()) {
                try (java.net.Socket c = ss.accept()) {
                    c.setSoTimeout(20000);
                    final java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream(), StandardCharsets.ISO_8859_1));
                    String range = null, if_match = null;
                    for (String l = in.readLine(); l != null && !l.isEmpty(); l = in.readLine()) {
                        final String low = l.toLowerCase(java.util.Locale.ROOT);
                        if (low.startsWith("range:"))
                            range = l.substring(6).trim();
                        if (low.startsWith("if-match:"))
                            if_match = l.substring(9).trim();
                    }
                    final OutputStream o = c.getOutputStream();
                    final Matcher m = range == null ? null : test_offline_map.RANGE.matcher(range);
                    if (m == null || !m.matches())
                        continue;
                    final long a = Long.parseLong(m.group(1));
                    final long b = Math.min(Long.parseLong(m.group(2)), total - 1);
                    final int n = count.incrementAndGet();
                    asked.add(new long[]{a, b - a + 1});
                    final String s = sp.special(n, a, b, if_match);
                    if (s != null) {
                        o.write(s.getBytes(StandardCharsets.ISO_8859_1));
                        continue;
                    }
                    final long len = b - a + 1;
                    o.write(("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + a + "-" + b + "/" + total + "\r\nContent-Length: " + len + "\r\n"
                            + (etag_header == null ? "" : etag_header + "\r\n") + "Connection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                    final byte[] chunk = new byte[1 << 16];
                    for (long at = a; at <= b; ) {
                        final int k = (int) Math.min(chunk.length, b - at + 1);
                        for (int i = 0; i < k; i++)
                            chunk[i] = at + i < prefix.length ? prefix[(int) (at + i)] : 0;
                        o.write(chunk, 0, k);
                        at += k;
                    }
                    o.flush();
                } catch (Exception e) {
                    // closed or the client went away
                }
            }
        }, "test_r5s_srv");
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
        assertTrue("the download ends", end.await(300, TimeUnit.SECONDS));
        for (int i = 0; i < 100 && offline_map.running(); i++)
            Thread.sleep(20);
        return got.get(got.size() - 1);
    }

    static final double[] REGION = offline_map_logic.region(-10, 35, 30, 60, 2, 5);

    @Test
    public void r5s_j1_a_weak_etag_is_not_sent_back_as_if_match() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r5s_offline").toFile();
        final byte[] src = test_offline_map.fixture();
        // a server that follows RFC 9110: If-Match is a strong comparison, a weak tag never matches
        final String url = serve(src, src.length, "ETag: W/\"v1\"", (n, a, b, im) ->
                im != null ? "HTTP/1.1 412 Precondition Failed\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" : null);
        final JSONObject last = download(dir, url, REGION);
        assertEquals("a file that never changed, behind a weak ETag, was refused: " + last, "done", last.optString("phase"));
    }

    @Test
    public void r5s_j2_a_temp_file_that_cannot_be_written_is_not_told_as_a_network_failure() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r5s_offline").toFile();
        final File blocker = new File(dir, "tmp_1.ranges"); // where the download's temp file goes
        assertTrue(blocker.mkdir());
        assertTrue(new File(blocker, "x").createNewFile()); // not empty: the sweep cannot remove it
        final byte[] src = test_offline_map.fixture();
        final String url = serve(src, src.length, "ETag: \"v1\"", (n, a, b, im) -> null);
        final JSONObject last = download(dir, url, REGION);
        assertEquals("premise: the download fails: " + last, "error", last.optString("phase"));
        assertNotEquals("the phone could not write the file; the person is told \"no answer from the server. Check the connection\"",
                "network", last.optString("error"));
        assertEquals("cannot_write", last.optString("error"));
    }

    @Test
    public void r5s_j3_a_429_from_the_server_is_retried_not_the_end_of_the_download() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r5s_offline").toFile();
        final byte[] src = test_offline_map.fixture();
        final String url = serve(src, src.length, "ETag: \"v1\"", (n, a, b, im) ->
                n == 3 ? "HTTP/1.1 429 Too Many Requests\r\nRetry-After: 1\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" : null);
        final JSONObject last = download(dir, url, REGION);
        assertTrue("premise: the third request was reached", count.get() >= 3);
        assertEquals("one 429 among the answers ended the download: " + last, "done", last.optString("phase"));
    }

    @Test
    public void r5s_j4_the_bytes_of_directories_a_download_fetches_are_bounded() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r5s_offline").toFile();
        final int leaves = 40;
        final long leaf = 16L << 20; // DIR_BYTES_MAX
        final long[][] root = new long[leaves][];
        for (int k = 0; k < leaves; k++)
            root[k] = new long[]{2L * k, k * leaf, leaf, 0}; // ids 0..78 in 40 leaves, each a 16 MB directory of zeros
        final byte[] rootb = test_review_r4_offline.dir_of(root);
        final byte[] prefix = test_review_r4_offline.pmtiles(1, rootb, new byte[0], new byte[0]);
        // the header's leaf section is leaves * 16 MB (the file is as long as that, zeros after the root)
        final java.nio.ByteBuffer hb = java.nio.ByteBuffer.wrap(prefix).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        final long leaf_off = 127 + rootb.length;
        hb.putLong(48, leaves * leaf); // leaf_length
        hb.putLong(56, leaf_off + leaves * leaf); // data_offset
        hb.putLong(64, 1000); // data_length
        final long total = leaf_off + leaves * leaf + 1000;
        final String url = serve(prefix, total, "ETag: \"v1\"", (n, a, b, im) -> null);
        final JSONObject last = download(dir, url, offline_map_logic.region(-170, -80, 170, 80, 0, 3));
        long dir_bytes = 0;
        for (long[] a : asked)
            if (a[1] == leaf)
                dir_bytes += a[1];
        assertTrue("premise: the download read directories (" + last + ")", dir_bytes > 0);
        assertTrue("the download fetched " + (dir_bytes >> 20) + " MB of directories (no bound; the tile ranges have BYTES_MAX 2 GB) before it ended: " + last,
                dir_bytes <= 256L << 20);
    }
}
