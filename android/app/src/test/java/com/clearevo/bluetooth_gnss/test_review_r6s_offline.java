package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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

/**
 * Review round 6 (Sonnet) of batray_merge phase 7, offline maps, at 1c2a978 (engine aa23467).
 *
 * R6S-1  (offline_map.sweep_idle, added by 1c2a978) The sweep a screen runs at its list holds the job slot with a
 * marker job, and running() / start() cannot tell that marker from a download: while a list sweeps, running() is true
 * (MainActivity.send_maps then tells the page "running" with no job, the page shows "Reading the map file's index..."
 * with a Cancel that cancels nothing and a disabled Download, until the next list), and a Download tapped at that
 * moment is answered "A download is already running." although none runs.
 *
 * R6S-2  (offline_map.fetch) The three tries of a range are the three attempts, however much each one fetched. A
 * range is one request of up to 2 GB (neighbouring tiles' blobs are merged), and a mobile link that breaks every few
 * tens of MB cannot finish it: each try gets further, the third ends the download "network". The bytes already
 * written are kept (R3-J1) but the budget is not given back for progress.
 */
public class test_review_r6s_offline {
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

    /** A folder whose listing waits (only on the thread named r6s_idle) until released. */
    static final class held_dir extends File {
        final transient CountDownLatch in_list = new CountDownLatch(1), go = new CountDownLatch(1);

        held_dir(String path) {
            super(path);
        }

        @Override
        public File[] listFiles() {
            if (Thread.currentThread().getName().equals("r6s_idle")) {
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

    held_dir hold_a_sweep() throws Exception {
        final held_dir d = new held_dir(Files.createTempDirectory("r6s_offline").toFile().getPath());
        dir = d;
        final Thread t = new Thread(() -> offline_map.sweep_idle(d), "r6s_idle");
        t.start();
        assertTrue("premise: the sweep is inside the folder", d.in_list.await(10, TimeUnit.SECONDS));
        return d;
    }

    @Test
    public void r6s_1_a_sweep_is_not_a_running_download() throws Exception {
        final held_dir d = hold_a_sweep();
        try {
            assertFalse("a screen's sweep shows as a running download (the page would say running, with no job)", offline_map.running());
        } finally {
            d.go.countDown();
        }
    }

    @Test
    public void r6s_1b_a_download_asked_during_a_sweep_starts() throws Exception {
        final held_dir d = hold_a_sweep();
        try {
            final boolean started = offline_map.start(d, "https://127.0.0.1:9/m.pmtiles", offline_map_logic.region(-10, 35, 30, 60, 2, 7), (o) -> {
            });
            assertTrue("start() answered 'already running' while only a sweep held the slot", started);
        } finally {
            d.go.countDown();
        }
    }

    // ---- R6S-2 ----

    final List<long[]> asked = Collections.synchronizedList(new ArrayList<>());

    /** The fixture by Range; an answer for the tile data is cut after `cut` bytes (the link broke), the header says
     *  the whole part. Every try therefore fetches `cut` bytes more. */
    String serve_breaking(byte[] file, long data_offset, int cut) throws Exception {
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
                    final Matcher m = range == null ? null : test_offline_map.RANGE.matcher(range);
                    if (m == null || !m.matches())
                        continue;
                    final long a = Long.parseLong(m.group(1));
                    final long b = Math.min(Long.parseLong(m.group(2)), file.length - 1);
                    final long len = b - a + 1;
                    asked.add(new long[]{a, len});
                    final OutputStream o = c.getOutputStream();
                    o.write(("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + a + "-" + b + "/" + file.length
                            + "\r\nContent-Length: " + len + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                    o.write(file, (int) a, (int) (a >= data_offset ? Math.min(len, cut) : len));
                    o.flush();
                } catch (Exception e) {
                    // closed or the client went away
                }
            }
        }, "test_r6s_srv");
        srv_thread.start();
        offline_map.loopback_http_test = true;
        return "http://127.0.0.1:" + srv.getLocalPort() + "/m.pmtiles";
    }

    @Test
    public void r6s_2_a_range_that_gets_further_each_try_is_not_given_up_after_three() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r6s_offline").toFile();
        final byte[] src = test_offline_map.fixture();
        final long data_offset = test_review_r3_offline.u64(src, 56);
        final String url = serve_breaking(src, data_offset, 4096);
        final List<JSONObject> got = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch done = new CountDownLatch(1);
        assertTrue(offline_map.start(dir, url, offline_map_logic.region(-10, 35, 30, 60, 2, 7), (o) -> {
            got.add(o);
            final String p = o.optString("phase");
            if (p.equals("done") || p.equals("error") || p.equals("cancelled"))
                done.countDown();
        }));
        assertTrue("the download ends", done.await(120, TimeUnit.SECONDS));
        long biggest = 0;
        for (long[] a : asked)
            if (a[0] >= data_offset)
                biggest = Math.max(biggest, a[1]);
        assertTrue("premise: a tile range longer than three cuts (" + biggest + " bytes)", biggest > 3 * 4096);
        final JSONObject last = got.get(got.size() - 1);
        assertEquals("every try of the range fetched 4096 bytes more: " + last, "done", last.getString("phase"));
    }
}
