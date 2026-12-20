package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

/** Final review round 2, the fixes' own cases: the WebView version line (F3) and the user-id authority rule (FR2-F5). */
public class test_final2_fixes {
    @Test
    public void webview_version_is_a_version_only() {
        assertEquals("120.0.6099.230", web_logic.webview_version_text("120.0.6099.230"));
        assertEquals("unknown", web_logic.webview_version_text(null));
        assertEquals("unknown", web_logic.webview_version_text("  "));
        assertEquals("99.0.4844.88 beta", web_logic.webview_version_text("99.0.4844.88 beta\n/<>"));
        assertEquals(40, web_logic.webview_version_text("1".repeat(100)).length());
    }

    @Test
    public void an_authority_that_is_only_a_user_id_is_refused() {
        final String pkg = "com.clearevo.bluetooth_gnss";
        assertFalse(web_logic.track_uri_ok("content", "0@", pkg));
        assertFalse(web_logic.track_uri_ok("content", "@", pkg));
        assertFalse(web_logic.track_uri_ok("content", "0@COM.clearevo.bluetooth_gnss.files", pkg));
    }
}
