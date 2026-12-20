package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Review round 13 (Sonnet) of batray_merge phase 7, offline maps, at ec7ec80.
 *
 * R13S-1 offline_map_logic.plain_text runs `<[^>]*>` over the whole metadata attribution before it cuts: a string
 * of '<' with no '>' costs O(n^2) in Java's regex (80k characters: 8 s; the 1 MB META_MAX the reader accepts: about
 * 20 minutes). offline_tiles.get() reads it while holding open_lock, so one hostile map file (its metadata is
 * the server's bytes) freezes every tile request and the page's list.
 *
 * R13S-2 url_error checks `u.getPort() > 65535` on the java.net.URI, but a host with "_" has no host in URI (R10S-3)
 * and its port reads -1 there; the download's java.net.URL reads 99999, so the address passes and the connect
 * throws IllegalArgumentException ("network") instead of "url_bad".
 */
public class test_review_r13s_offline {
    @Test
    public void r13s_1_plain_text_is_not_quadratic_in_unclosed_tags() {
        final String s = "<".repeat(60_000);
        final long t0 = System.nanoTime();
        final String out = offline_map_logic.plain_text(s, 200);
        final long ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue("an attribution of 60000 '<' took " + ms + " ms (result length " + out.length() + ")", ms < 1000);
    }

    @Test
    public void r13s_1b_attribution_of_a_hostile_metadata_returns_at_once() throws Exception {
        final String json = "{\"attribution\":\"" + "<".repeat(60_000) + "\"}";
        final byte[] b = json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        final java.io.File f = java.io.File.createTempFile("r13s", ".bin");
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "rw")) {
            raf.write(b);
            final org.json.JSONObject info = new org.json.JSONObject().put("meta", new org.json.JSONArray().put(0).put(b.length));
            final long t0 = System.nanoTime();
            offline_tiles.attribution_of(raf.getChannel(), info);
            final long ms = (System.nanoTime() - t0) / 1_000_000;
            assertTrue("reading the credit took " + ms + " ms, under open_lock", ms < 1000);
        } finally {
            f.delete();
        }
    }

    @Test
    public void r13s_2_port_above_65535_on_a_host_with_underscore_is_refused() {
        assertEquals("url_bad", offline_map_logic.url_error("https://my_host:99999/m.pmtiles"));
        assertEquals("url_bad", offline_map_logic.url_error("https://example.com:99999/m.pmtiles"));
    }
}
