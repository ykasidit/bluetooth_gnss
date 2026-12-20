package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Pattern;

// Review round P46 (Opus), phases 4 and 6: the web screen's Java shell (review-p46-opus 1f63341, parts O1 and O2,
// moved from web_activity to MainActivity: phase 8 merged the web host into it). Each test failed on 040daf2.
public class test_review_p46_opus {
    static String src(String name) throws Exception {
        File f = new File("src/main/java/com/clearevo/bluetooth_gnss/" + name);
        if (!f.isFile())
            f = new File("app/src/main/java/com/clearevo/bluetooth_gnss/" + name);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    /**
     * P46-O1: Android's Back never reaches the page. nav.js waits for {k:"back"} and answers {k:"back_done", leave}
     * (router-logic.js backAction: close the dialog, the menu, go back a page, then leave), but the host sent no
     * "back" (no onBackPressed / back callback) and web_logic.command_of dropped "back_done". So Back on any page,
     * with a dialog open or in Settings > a sub-page, closed the whole web screen.
     */
    @Test
    public void p46_o1_back_goes_to_the_page_first() throws Exception {
        assertEquals("the page's answer to Back is dropped as an unknown command", "back_done", web_logic.command_of("back_done"));
        final String w = src("MainActivity.java");
        assertTrue("MainActivity never hands Back to the page (no onBackPressed / OnBackPressedCallback / OnBackInvokedCallback)",
                Pattern.compile("onBackPressed|OnBackPressedCallback|OnBackInvokedCallback").matcher(w).find());
        assertTrue("MainActivity never sends {k:\"back\"}", Pattern.compile("\\\\\"back\\\\\"").matcher(w).find());
        assertTrue("leave closes the screen", w.contains("if (leave)\n            finish();"));
        // the page not up, or silent for about a second after a Back: the next Back leaves (never trapped)
        assertTrue(w.contains("BACK_WAIT_NS = 1_000_000_000L"));
        assertTrue(web_logic.back_leaves(false, 0, 1, 1_000_000_000L));
        assertTrue(web_logic.back_leaves(true, 1, 1 + 1_000_000_000L, 1_000_000_000L));
    }

    /**
     * P46-O2: the map loops' failure report never reaches the trace. app.js and pages/map.js post
     * {k:"loop_error", loop, error} when a supervised map loop throws; web_logic.command_of dropped it, so a map that
     * keeps failing on a phone leaves no line (section 5: the trace covers uncaught errors).
     */
    @Test
    public void p46_o2_a_map_loop_error_is_taken() throws Exception {
        assertEquals("loop_error", web_logic.command_of("loop_error"));
        final String w = src("MainActivity.java");
        assertTrue("counted, not one line per throw", w.contains("case \"loop_error\" -> on_loop_error(")
                && w.contains("Log.repeat(TAG, \"loop_error \" + name,"));
        // an error may carry a tile address (z/x/y = a position): never in the trace
        final String t = web_logic.loop_error_text("Failed to fetch https://tiles.example/14/13645/7712.pbf?key=s3cret\nat x");
        assertFalse(t, t.contains("13645") || t.contains("tiles.example") || t.contains("s3cret") || t.contains("\n"));
        assertTrue(t, t.startsWith("Failed to fetch <url>"));
        assertTrue(web_logic.loop_error_text("x".repeat(500)).length() <= 120);
        assertEquals("", web_logic.loop_error_text(null));
        assertEquals("map", web_logic.loop_name("map"));
        assertEquals("fullmap", web_logic.loop_name("fullmap"));
        assertEquals("other", web_logic.loop_name("map\nhttps://x/1/2/3"));
        assertEquals("other", web_logic.loop_name(null));
    }
}
