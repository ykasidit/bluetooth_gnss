package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;

/**
 * Review round 10 (Sonnet) of batray_merge phase 7, offline maps, at 9fb3884 (engine a4730b5).
 *
 * R10S-1 (offline_tiles.serve, web_activity's "/offline/" path handler) serve() answers null for "not ours / cannot be
 * served" (a deleted map the page still asks for, a damaged or truncated file, a tile past the size limit, a gzip
 * error), and the tests read null as "404". It is not a 404: androidx.webkit 1.18 WebViewAssetLoader.
 * shouldInterceptRequest skips a handler that returns null and, with none left, returns null, which makes WebView load
 * the URL from the NETWORK (javap -c of shouldInterceptRequest: `ifnonnull ... goto next; ... aconst_null; areturn`).
 * So a tile request of the offline map - z/x/y is a position - goes out as an HTTPS request to
 * appassets.androidplatform.net, and the web screen sets no network block. A handler must answer such a request with
 * its own 404 response.
 *
 * R10S-3 (offline_map_logic.url_error) java.net.URI.getHost() is null for a host name with an underscore, so
 * "https://my_server.example.com/a.pmtiles" is refused as "url_bad" ("That is not an address.") although java.net.URL
 * (which the download uses) and every browser take it.
 */
public class test_review_r10s_offline {
    @Test
    public void r10s_1_a_tile_of_a_map_that_is_not_there_gets_an_answer_not_the_network() throws Exception {
        final File dir = Files.createTempDirectory("r10s").toFile();
        try {
            assertNotNull("serve() returned null for a map that is not saved: the asset loader then loads the URL from the network",
                    offline_tiles.serve(dir, "99/0/0/0"));
        } finally {
            dir.delete();
        }
    }

    @Test
    public void r10s_3_a_host_name_with_an_underscore_is_an_address() throws Exception {
        assertEquals("premise: java.net.URL takes the host (the download opens it with URL)", "my_server.example.com",
                new java.net.URL("https://my_server.example.com/a.pmtiles").getHost());
        assertNull("url_error refused an address the download could open", offline_map_logic.url_error("https://my_server.example.com/a.pmtiles"));
    }
}
