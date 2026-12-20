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

/**
 * Review round 7 (Sonnet) of batray_merge phase 7, offline maps, at 0ef9ec3 (engine aa23467).
 *
 * R7S-2  (offline_map.run, the final catch; page words ERRORS.network) A server that answers every request 503 (or 429)
 * is an answer: fetch() keeps the retry_exception as `last`, rethrows it, and run()'s catch-all reports every
 * non-cancel Throwable as "network". The page says "The download stopped: no answer from the server. Check the
 * connection and try again." - untrue for a server that answered "busy" three times (the person checks a connection
 * that is fine; CLAUDE.md: public words trace to what happened).
 */
public class test_review_r7s_offline {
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

    final List<String> seen = Collections.synchronizedList(new ArrayList<>());

    String serve_status(int status) throws Exception {
        srv = new java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"));
        final java.net.ServerSocket ss = srv;
        srv_thread = new Thread(() -> {
            while (!ss.isClosed()) {
                try (java.net.Socket c = ss.accept()) {
                    c.setSoTimeout(10000);
                    final java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream(), StandardCharsets.ISO_8859_1));
                    for (String l = in.readLine(); l != null && !l.isEmpty(); l = in.readLine())
                        ;
                    seen.add("request");
                    final OutputStream o = c.getOutputStream();
                    o.write(("HTTP/1.1 " + status + " Busy\r\nRetry-After: 0\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                } catch (Exception e) {
                    // closed
                }
            }
        }, "test_r7s_srv");
        srv_thread.start();
        offline_map.loopback_http_test = true;
        return "http://127.0.0.1:" + srv.getLocalPort() + "/m.pmtiles";
    }

    JSONObject download(String url) throws Exception {
        final List<JSONObject> got = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch done = new CountDownLatch(1);
        assertTrue(offline_map.start(dir, url, offline_map_logic.region(-10, 35, 30, 60, 2, 4), (o) -> {
            got.add(o);
            final String p = o.optString("phase");
            if (p.equals("done") || p.equals("error") || p.equals("cancelled"))
                done.countDown();
        }));
        assertTrue("the download ends", done.await(60, TimeUnit.SECONDS));
        return got.get(got.size() - 1);
    }

    @Test
    public void r7s_2_a_server_that_answers_busy_is_not_no_answer() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r7s_offline").toFile();
        for (int status : new int[]{503, 429}) {
            seen.clear();
            final JSONObject last = download(serve_status(status));
            assertEquals("premise: three tries were made", 3, seen.size());
            assertEquals("error", last.getString("phase"));
            assertNotEquals("status " + status + " was answered; the page words 'network' say no answer came: " + last, "network", last.getString("error"));
            end();
        }
    }
}
