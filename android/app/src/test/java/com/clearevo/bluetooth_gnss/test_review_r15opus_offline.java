package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Review round 15 (Opus) of batray_merge phase 7, offline maps, at d48cb99.
 *
 * R15-1 offline_map_logic.url_error (R13-1) reads the port from java.net.URL and refuses it when
 * `port != -1 && (port < 1 || port > 65535)`. java.net.URL parses a typed ":-1" with Integer.parseInt and stores
 * -1, the same value as "no port", so "https://example.com:-1/m.pmtiles" is taken (java.net.URI has no host for it,
 * but the check reads URL's host) and the download then goes to port 443, not the port the person typed. A typed
 * port that is not 1..65535 must be refused like 0 and 70000. Minor: nobody types -1 for a real server, but the
 * check claims to refuse every bad port.
 */
public class test_review_r15opus_offline {
    @Test
    public void r15_1_a_typed_port_minus_one_is_refused() {
        assertEquals("port -1", "url_bad", offline_map_logic.url_error("https://example.com:-1/m.pmtiles"));
        assertEquals("port -1, host with _", "url_bad",
                offline_map_logic.url_error("https://tiles_x.example.com:-1/m.pmtiles"));
        // still taken: no port, a real port
        assertEquals(null, offline_map_logic.url_error("https://example.com/m.pmtiles"));
        assertEquals(null, offline_map_logic.url_error("https://example.com:8443/m.pmtiles"));
    }
}
