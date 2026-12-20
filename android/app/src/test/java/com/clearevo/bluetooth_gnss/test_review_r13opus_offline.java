package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Review round 13 (Opus) of batray_merge phase 7, offline maps, at ec7ec80 (engine a4730b5).
 *
 * R13-1 (offline_map_logic.url_error, R12S-2) The port check reads java.net.URI's port. For a host name with "_"
 * (the case R10S-3 found: URI keeps such an authority registry-based) URI has no host and no port (-1), while the
 * download's java.net.URL reads host "tiles_x.example.com" and port 70000. So "https://tiles_x.example.com:70000/"
 * passes url_error, and the download then fails inside the connect (IllegalArgumentException "port out of range",
 * caught as a Throwable in run()) and the page says "The download stopped: no answer from the server. Check the
 * connection" for an address that cannot work. The same for port 0 with any host (URI and URL both read 0; nothing
 * listens on port 0). The port should be read from the java.net.URL already parsed there (getPort(): -1 = the
 * default, else 1..65535).
 */
public class test_review_r13opus_offline {
    @Test
    public void r13_1_a_port_out_of_range_is_a_bad_address_whatever_the_host() {
        assertEquals("port 70000 behind a host with '_' (URI reads no port)", "url_bad",
                offline_map_logic.url_error("https://tiles_x.example.com:70000/m.pmtiles"));
        assertEquals("port 0", "url_bad", offline_map_logic.url_error("https://example.com:0/m.pmtiles"));
        // what is taken stays taken
        assertEquals(null, offline_map_logic.url_error("https://tiles_x.example.com:8443/m.pmtiles"));
        assertEquals(null, offline_map_logic.url_error("https://example.com/m.pmtiles"));
    }
}
