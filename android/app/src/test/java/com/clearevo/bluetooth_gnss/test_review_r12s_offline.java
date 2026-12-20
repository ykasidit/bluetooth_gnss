package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Review round 12 (Sonnet) of batray_merge phase 7, offline maps, at 8b71799 (engine a4730b5).
 *
 * R12S-1 The page tells the person "The app downloads from the address you type and from nowhere else"
 * (panels/index.html #offline). offline_map.fetch_once sets setInstanceFollowRedirects(true): a server that
 * answers 3xx sends every later Range request (and so the area, as byte offsets) to whatever host its Location
 * names, and the download succeeds from there. Either the redirect is refused or the sentence is wrong.
 *
 * R12S-2 offline_map_logic.plain_text cuts at `max` with substring(0, max): a surrogate pair that straddles the
 * cut leaves a lone high surrogate, and a numeric reference (&#xD800;) decodes to one. The credit then holds
 * invalid UTF-16 that goes to the page in JSON.
 */
public class test_review_r12s_offline {
    @Test
    public void r12s_1_a_redirect_is_not_followed_to_another_host() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        final test_offline_map t = new test_offline_map();
        final AtomicInteger redirected = new AtomicInteger(0);
        try (ServerSocket a = new ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))) {
            t.make_dir();
            final String real = t.serve(test_offline_map.fixture(), true, new AtomicInteger(0), new ArrayList<>(), new CountDownLatch(0));
            final String first = "http://127.0.0.1:" + a.getLocalPort() + "/m.pmtiles";
            final Thread th = new Thread(() -> {
                while (!a.isClosed()) {
                    try (Socket c = a.accept()) {
                        c.setSoTimeout(5000);
                        final java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream(), StandardCharsets.ISO_8859_1));
                        for (String l = in.readLine(); l != null && !l.isEmpty(); l = in.readLine())
                            ;
                        redirected.incrementAndGet();
                        final OutputStream o = c.getOutputStream();
                        o.write(("HTTP/1.1 302 Found\r\nLocation: " + real + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                    } catch (Exception e) {
                        // closed
                    }
                }
            });
            th.start();
            final JSONObject last = t.download(first, offline_map_logic.region(-10, 35, 30, 60, 2, 4));
            a.close();
            th.join(5000);
            assertTrue("the typed address answered", redirected.get() > 0);
            assertFalse("the file came from another address than the one typed (last report " + last + ")", "done".equals(last.optString("phase")));
        } finally {
            t.end();
        }
    }

    @Test
    public void r12s_2_a_credit_never_holds_half_a_surrogate_pair() {
        final String cut = offline_map_logic.plain_text("a".repeat(199) + "\uD83D\uDE00 tail", 200);
        assertFalse("cut inside a pair: ends with a lone high surrogate", Character.isHighSurrogate(cut.charAt(cut.length() - 1)));
        final String ref = offline_map_logic.plain_text("x &#xD800; y &#xDC00;", 200);
        for (int i = 0; i < ref.length(); i++) {
            final char c = ref.charAt(i);
            if (Character.isHighSurrogate(c))
                assertTrue("lone high surrogate from a numeric reference", i + 1 < ref.length() && Character.isLowSurrogate(ref.charAt(i + 1)));
            else if (Character.isLowSurrogate(c))
                assertTrue("lone low surrogate from a numeric reference", i > 0 && Character.isHighSurrogate(ref.charAt(i - 1)));
        }
    }
}
