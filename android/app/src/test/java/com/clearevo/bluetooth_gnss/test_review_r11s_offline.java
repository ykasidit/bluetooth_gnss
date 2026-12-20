package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.ArrayList;

/**
 * Review round 11 (Sonnet) of batray_merge phase 7, offline maps, at 1712f12 (engine a4730b5).
 *
 * R11S-1 (MainActivity.shouldOverrideUrlLoading) "no navigation away" is `!url.startsWith(ORIGIN)`. ORIGIN has no
 * trailing "/", so "https://appassets.androidplatform.net.attacker.example/" and
 * "https://appassets.androidplatform.net@attacker.example/" both start with it and the navigation is allowed. The
 * page the WebView then shows is not ours and, on the fallback bridge (addJavascriptInterface, which exposes
 * `btgnss` to whatever page is loaded), it can post connect / disconnect / offline_* commands. The decision must
 * compare scheme and host, not a string prefix. (The shell cannot be built in a JVM test: this reads the source, as
 * test_review_r10opus_offline does, and replays the check on two addresses.)
 *
 * R11S-2 (offline_tiles.open_file) One FileChannel per saved map is shared by every tile request and kept in `open`
 * for the life of the process. A FileChannel is closed for good when a thread that is in (or enters) a read has its
 * interrupt flag set (ClosedByInterruptException): one interrupted request thread leaves a dead channel in the
 * cache, and every later tile of that map answers 404 until the map is deleted or the process restarts, with
 * nothing in the trace (serve_tile catches the IOException and returns null). get() must notice a closed channel
 * and open the file again (or read through a path that interrupts do not close).
 */
public class test_review_r11s_offline {
    @Test
    public void r11s_1_a_host_that_only_starts_with_the_origin_is_not_the_origin() throws Exception {
        File f = new File("src/main/java/com/clearevo/bluetooth_gnss/MainActivity.java");
        if (!f.isFile())
            f = new File("app/src/main/java/com/clearevo/bluetooth_gnss/MainActivity.java");
        final String src = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        final String origin = "https://appassets.androidplatform.net";
        // the shipped check, replayed
        final boolean prefix_check = src.contains("startsWith(ORIGIN)");
        for (String evil : new String[]{origin + ".attacker.example/x", origin + "@attacker.example/x"}) {
            final boolean refused = !(prefix_check ? evil.startsWith(origin) : false);
            assertTrue("shouldOverrideUrlLoading uses startsWith(ORIGIN): " + evil + " is let through (navigation away)", prefix_check ? refused : true);
        }
    }

    @Test
    public void r11s_2_one_interrupted_request_does_not_kill_the_map_for_good() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        final test_offline_map t = new test_offline_map();
        try {
            t.make_dir();
            final String url = t.serve(test_offline_map.fixture(), true, new AtomicInteger(0), new ArrayList<>(), new CountDownLatch(0));
            final org.json.JSONObject last = t.download(url, offline_map_logic.region(-10, 35, 30, 60, 2, 7));
            org.junit.Assert.assertEquals(last.toString(), "done", last.getString("phase"));
            final offline_tiles.open_file o = offline_tiles.get(t.dir, 1);
            assertTrue(o != null && o.ch.isOpen());
            // a request thread whose interrupt flag is set (any thread of WebView's pool that was interrupted)
            final Thread th = new Thread(() -> {
                Thread.currentThread().interrupt();
                for (int z = 2; z <= 7; z++)
                    for (int x = test_offline_map.tx(-10, z); x <= test_offline_map.tx(30, z); x++)
                        for (int y = test_offline_map.ty(60, z); y <= test_offline_map.ty(35, z); y++)
                            offline_tiles.serve(t.dir, "1/" + z + "/" + x + "/" + y);
            });
            th.start();
            th.join(60000);
            final offline_tiles.open_file again = offline_tiles.get(t.dir, 1);
            assertTrue("the cached channel is closed for good after one interrupted read: every later tile of this map is a 404",
                    again != null && again.ch.isOpen());
        } finally {
            t.end();
        }
    }
}
