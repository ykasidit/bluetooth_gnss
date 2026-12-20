package com.clearevo.bluetooth_gnss;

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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Review round 8 (Sonnet) of batray_merge phase 7, offline maps, at a8bfd77 (engine e97633d).
 *
 * R8S-2  (offline_map.run, the tile-data loop) A progress report is made only when a whole merged range has arrived:
 * `fetch(j, url, r[0], r[1], o); done += r[1]; tell(...)`. The engine merges wanted blobs less than 64 KB apart into one
 * range, so a range can be megabytes (up to BYTES_MAX 2 GB over the whole download); the page shows "Downloading: 0 KB
 * of N MB" with a bar at 0 for the minutes that range takes on a phone, and cannot tell it from a stalled download.
 */
public class test_review_r8s_offline {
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
        if (dir != null) {
            final File[] f = dir.listFiles();
            if (f != null)
                for (File x : f)
                    x.delete();
            dir.delete();
        }
    }

    static final Pattern RANGE = Pattern.compile("bytes=(\\d+)-(\\d+)");

    /** Serves `file` by Range; an answer longer than BIG bytes sends its first half, then waits for `hold`. */
    String serve(byte[] file, long big, CountDownLatch hold, List<long[]> asked) throws Exception {
        srv = new java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"));
        final java.net.ServerSocket ss = srv;
        srv_thread = new Thread(() -> {
            while (!ss.isClosed()) {
                try (java.net.Socket c = ss.accept()) {
                    c.setSoTimeout(10000);
                    final java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream(), StandardCharsets.ISO_8859_1));
                    String range = null;
                    for (String l = in.readLine(); l != null && !l.isEmpty(); l = in.readLine())
                        if (l.toLowerCase(java.util.Locale.ROOT).startsWith("range:"))
                            range = l.substring(6).trim();
                    final Matcher m = range == null ? null : RANGE.matcher(range);
                    if (m == null || !m.matches())
                        continue;
                    final long a = Long.parseLong(m.group(1));
                    final long b = Math.min(Long.parseLong(m.group(2)), file.length - 1);
                    asked.add(new long[]{a, b - a + 1});
                    final OutputStream o = c.getOutputStream();
                    o.write(("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + a + "-" + b + "/" + file.length
                            + "\r\nContent-Length: " + (b - a + 1) + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                    final int n = (int) (b - a + 1);
                    if (n > big) {
                        o.write(file, (int) a, n / 2);
                        o.flush();
                        hold.await(8, TimeUnit.SECONDS);
                        o.write(file, (int) a + n / 2, n - n / 2);
                    } else {
                        o.write(file, (int) a, n);
                    }
                } catch (Exception e) {
                    // closed
                }
            }
        }, "test_r8s_srv");
        srv_thread.start();
        offline_map.loopback_http_test = true;
        return "http://127.0.0.1:" + srv.getLocalPort() + "/m.pmtiles";
    }

    /**
     * R8S-2a  The same loop: from the end of the index until the FIRST merged range has arrived whole, no "tiles" report
     * is made; the last report is still {"phase":"index"}, and the page (jobText) says "Reading the map file's index..."
     * with a bar that has no value while megabytes of tile data are being downloaded. A forced tiles report with the
     * total (done 0) before the loop is what the person needs to see the phase change.
     */
    @Test
    public void r8s_2a_the_page_is_told_tiles_before_the_first_range_ends() throws Exception {
        assumeTrue(test_offline_map.native_loaded());
        dir = Files.createTempDirectory("offline_r8s").toFile();
        final byte[] src = test_offline_map.fixture();
        final CountDownLatch hold = new CountDownLatch(1);
        final List<long[]> asked = Collections.synchronizedList(new ArrayList<>());
        final String url = serve(src, 100_000, hold, asked);
        final List<JSONObject> got = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch tiles = new CountDownLatch(1);
        assertTrue(offline_map.start(dir, url, offline_map_logic.region(-179, -80, 179, 80, 0, 6), (o) -> {
            got.add(o);
            if (o.optString("phase").equals("tiles"))
                tiles.countDown();
        }));
        final boolean told = tiles.await(4, TimeUnit.SECONDS);
        hold.countDown();
        assertTrue("the big range was half sent for 4 s and no tiles report came; reports " + got, told);
    }

    @Test
    public void r8s_2_progress_moves_while_one_big_range_arrives() throws Exception {
        assumeTrue(test_offline_map.native_loaded());
        dir = Files.createTempDirectory("offline_r8s").toFile();
        final byte[] src = test_offline_map.fixture();
        final CountDownLatch hold = new CountDownLatch(1);
        final List<long[]> asked = Collections.synchronizedList(new ArrayList<>());
        final String url = serve(src, 100_000, hold, asked);
        final List<JSONObject> got = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch half = new CountDownLatch(1);
        // the whole world, z0..6: the tile data comes as a few large merged ranges
        assertTrue(offline_map.start(dir, url, offline_map_logic.region(-179, -80, 179, 80, 0, 6), (o) -> {
            got.add(o);
            if (o.optString("phase").equals("tiles") && o.optLong("done") > 0)
                half.countDown();
        }));
        // while the first big range is half sent (the server waits up to 8 s), a report of bytes so far must come
        final boolean moved = half.await(4, TimeUnit.SECONDS);
        hold.countDown();
        StringBuilder sb = new StringBuilder();
        for (long[] a : asked)
            sb.append(a[0]).append("+").append(a[1]).append(" ");
        assertTrue("no tiles report with done > 0 while a range was arriving; asked " + sb + "; reports " + got, moved);
    }
}
