package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.clearevo.libbluetooth_gnss_service.ui_text;

import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * The fixes of final review round 3 (Opus): the pure rules (renderer remakes bounded, what onStart makes, the native
 * message's words) and the wiring the JVM cannot run (MainActivity's order, the unbind, the map file's owner, backup).
 */
public class test_review_final3_fixes {

    @After
    public void after() {
        map_file.owner.set(null);
        map_file.close();
    }

    static String read(String rel) throws Exception {
        File f = new File("src/main/" + rel);
        if (!f.isFile())
            f = new File("app/src/main/" + rel);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    static final long S = 1_000_000_000L;

    @Test
    public void remakes_are_bounded_to_3_in_60_s() {
        final long[] r = new long[web_logic.REMAKES_MAX];
        long now = 1000 * S;
        for (int i = 0; i < 3; i++) {
            assertTrue("remake " + (i + 1), web_logic.remake_due(r, now));
            web_logic.remake_note(r, now);
            now += 5 * S;
        }
        assertFalse("a fourth within 60 s is refused", web_logic.remake_due(r, now));
        // the first remake (at 1000 s) leaves the window at 1060 s: one more is allowed then, not before
        assertFalse(web_logic.remake_due(r, 1060 * S - 1));
        assertTrue(web_logic.remake_due(r, 1060 * S));
        web_logic.remake_note(r, 1060 * S);
        assertFalse("the note replaced the oldest: three inside the window again", web_logic.remake_due(r, 1061 * S));
        // a renderer lost once a minute is always made again
        final long[] slow = new long[web_logic.REMAKES_MAX];
        for (int i = 0; i < 100; i++) {
            assertTrue(web_logic.remake_due(slow, (2000 + 61L * i) * S));
            web_logic.remake_note(slow, (2000 + 61L * i) * S);
        }
        // the person's Try again clears the times
        java.util.Arrays.fill(r, 0);
        assertTrue(web_logic.remake_due(r, 1061 * S));
        assertTrue("no times kept: never refused", web_logic.remake_due(new long[0], 5));
    }

    @Test
    public void the_kind_and_what_onstart_makes() {
        assertEquals("crashed", web_logic.render_gone_kind(true));
        assertEquals("killed by Android", web_logic.render_gone_kind(false));
        assertTrue("no page: made", web_logic.start_makes(false, web_logic.NO_WEB_NONE));
        assertTrue("no WebView last time: tried again", web_logic.start_makes(false, web_logic.NO_WEB_MISSING));
        assertFalse("renderer past the bound: only Try again", web_logic.start_makes(false, web_logic.NO_WEB_RENDERER));
        assertFalse("a page: nothing made", web_logic.start_makes(true, web_logic.NO_WEB_NONE));
    }

    @Test
    public void the_message_words_in_english_and_japanese() throws Exception {
        assertEquals("", web_logic.no_web_text(web_logic.NO_WEB_NONE));
        assertEquals("", web_logic.no_web_text(99));
        final String missing = web_logic.no_web_text(web_logic.NO_WEB_MISSING);
        final String renderer = web_logic.no_web_text(web_logic.NO_WEB_RENDERER);
        assertNotEquals(missing, renderer);
        // the same words as the page's own message for a WebView too old (panels/index.html)
        final File page = new File(new File("../../panels").isDirectory() ? "../../panels/index.html" : "../panels/index.html");
        final String html = new String(Files.readAllBytes(page.toPath()), StandardCharsets.UTF_8);
        assertTrue(html.contains(missing));
        final String ja = ui_text.t_in("ja", missing);
        assertNotEquals(missing, ja);
        assertTrue("the page's Japanese too", html.contains(ja));
        for (final String s : new String[]{renderer, web_logic.TRY_AGAIN})
            assertNotEquals(s, ui_text.t_in("ja", s));
        assertEquals(missing, ui_text.t_in("en", missing));
    }

    @Test
    public void a_finished_screen_does_not_close_the_newer_screens_map_file() {
        final Object old_screen = new Object(), new_screen = new Object();
        map_file.owner.set(old_screen);
        map_file.owner.set(new_screen); // the newer screen's page opened its file
        final long gen = map_file.gens.get();
        assertFalse(map_file.close_owned(old_screen));
        assertEquals("the newer file's tiles still served", gen, map_file.gens.get());
        assertTrue(map_file.close_owned(new_screen));
        assertNotEquals(gen, map_file.gens.get());
        assertNull(map_file.owner.get());
        assertFalse("closed once", map_file.close_owned(new_screen));
    }

    @Test
    public void the_activity_wiring() throws Exception {
        final String main = read("java/com/clearevo/bluetooth_gnss/MainActivity.java");
        final String on_start = test_review_final3_opus.body_of(main, "protected void onStart(");
        assertTrue("bound before the page is made", on_start.indexOf("app.on_start()") >= 0
                && on_start.indexOf("app.on_start()") < on_start.indexOf("make_web()"));
        final String on_create = test_review_final3_opus.body_of(main, "protected void onCreate(");
        assertTrue("the launch intent before the WebView", on_create.indexOf("handleExternalIntent(getIntent())") < on_create.indexOf("make_web()"));
        final String gone = test_review_final3_opus.body_of(main, "public boolean onRenderProcessGone(");
        assertTrue(gone.contains("web_logic.remake_due(") && gone.contains("no_web_show(web_logic.NO_WEB_RENDERER)"));
        final String destroy = test_review_final3_opus.body_of(main, "protected void onDestroy(");
        assertTrue("detached before destroy()", destroy.indexOf("removeView(w)") >= 0 && destroy.indexOf("removeView(w)") < destroy.indexOf("w.destroy()"));
        assertTrue("only its own map file", destroy.contains("map_file.close_owned(") && !destroy.contains("map_file.close()"));
        final String calls = read("java/com/clearevo/bluetooth_gnss/app_calls.java");
        final String on_stop = test_review_final3_opus.body_of(calls, "public void on_stop(");
        assertTrue("unbinds only a connection it bound", on_stop.contains("if (m_bind_asked)") && on_stop.indexOf("if (m_bind_asked)") < on_stop.indexOf("act.unbindService("));
        assertTrue("no compass while stopped", on_stop.contains("m_compass.pause()"));
        assertTrue(test_review_final3_opus.body_of(calls, "public void on_start(").contains("m_compass.resume()"));
        final String shell = read("java/com/clearevo/bluetooth_gnss/shell_calls.java");
        assertTrue(shell.contains("map_file.owner.set(h)"));
    }

    @Test
    public void share_json_stays_out_of_backups() throws Exception {
        final String manifest = read("AndroidManifest.xml");
        assertTrue(manifest.contains("android:fullBackupContent=\"@xml/backup_rules\""));
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""));
        final String full = read("res/xml/backup_rules.xml");
        assertTrue(full.contains("<exclude domain=\"file\" path=\"" + share_store.FILE + "\" />"));
        assertFalse("everything else as before: no include list", full.contains("<include"));
        final String rules = read("res/xml/data_extraction_rules.xml");
        for (String big : new String[] {"maps", com.clearevo.libbluetooth_gnss_service.raw_rec.DIR, com.clearevo.libbluetooth_gnss_service.geoid_grid.DIR}) {
            // over the 25 MB quota Android backs up nothing, the settings included
            assertTrue(big, full.contains("<exclude domain=\"file\" path=\"" + big + "\" />"));
            assertTrue(big, rules.substring(0, rules.indexOf("</cloud-backup>")).contains("<exclude domain=\"file\" path=\"" + big + "\" />"));
        }
        for (final String part : new String[]{"cloud-backup", "device-transfer"}) {
            final int at = rules.indexOf("<" + part + ">"), end = rules.indexOf("</" + part + ">");
            assertTrue(part, at >= 0 && end > at);
            final String body = rules.substring(at, end);
            assertTrue(part, body.contains("<exclude domain=\"file\" path=\"" + share_store.FILE + "\" />"));
            assertTrue(part + ": the raw data holds positions", body.contains("<exclude domain=\"file\" path=\"" + com.clearevo.libbluetooth_gnss_service.raw_rec.DIR + "\" />"));
            assertFalse(part, body.contains("<include"));
        }
    }
}
