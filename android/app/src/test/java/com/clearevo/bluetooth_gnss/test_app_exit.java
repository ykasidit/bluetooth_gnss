package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import com.clearevo.libbluetooth_gnss_service.ui_text;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Exit app, the screen Android makes anew when a system setting changes, and the crash guard (owner, 2026-12-23).
public class test_app_exit {
    static String src(String rel) throws Exception {
        Path p = Paths.get("src/main/" + rel);
        if (!Files.exists(p))
            p = Paths.get("app/src/main/" + rel);
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    @Test
    public void a_screen_made_again_opens_at_the_page_it_was_on() {
        assertEquals("#/guide", web_logic.page_kept("https://appassets.androidplatform.net/assets/web/index.html#/guide"));
        assertEquals("#/settings/look", web_logic.page_kept("https://x/index.html#/settings/look"));
        assertEquals("a file's name is not kept", "#/fullmap", web_logic.page_kept("https://x/i.html#/fullmap?file=my%20trip.gpx"));
        for (String u : new String[]{null, "", "https://x/index.html", "https://x/i.html#", "https://x/i.html#/", "https://x/i.html#/<b>", "#//evil", "about:blank", "x#/" + "a".repeat(41)})
            assertEquals(String.valueOf(u), "", web_logic.page_kept(u));
    }

    /** Turning Developer options off changed the system's configuration in a way the screen had not declared: Android closed
     *  it and made it anew twice in the owner's log. Every kind Android knows is declared, so the screen stays. */
    @Test
    public void every_configuration_change_leaves_the_screen_as_it_is() throws Exception {
        final Matcher m = Pattern.compile("android:configChanges=\"([^\"]+)\"").matcher(src("AndroidManifest.xml"));
        assertTrue(m.find());
        final java.util.Set<String> have = new java.util.TreeSet<>(java.util.List.of(m.group(1).split("\\|")));
        assertEquals(new java.util.TreeSet<>(java.util.List.of("mcc", "mnc", "locale", "touchscreen", "keyboard", "keyboardHidden", "navigation", "orientation",
                "screenLayout", "uiMode", "screenSize", "smallestScreenSize", "density", "layoutDirection", "colorMode", "grammaticalGender", "fontScale",
                "fontWeightAdjustment", "assetsPaths", "resourcesUnused")), have);
    }

    @Test
    public void the_crash_guard_is_the_first_thing_of_the_process() throws Exception {
        assertTrue(src("AndroidManifest.xml").contains("android:name=\".gnss_app\""));
        final String s = src("java/com/clearevo/bluetooth_gnss/gnss_app.java");
        assertTrue(s.contains("extends Application") && s.contains("trace_shell.crash_guard(this)"));
        assertTrue(src("java/com/clearevo/libbluetooth_gnss_service/trace_shell.java").matches("(?s).*void crash_guard\\(Context ctx\\) \\{.*?Log\\.install_crash_handler\\(\\);.*"));
    }

    @Test
    public void exit_app_is_on_every_notification_and_only_ours_can_send_it() throws Exception {
        final String svc = src("java/com/clearevo/libbluetooth_gnss_service/bluetooth_gnss_service.java");
        final int at = svc.indexOf("builder.addAction(0, ui_text.t(\"Exit app\")");
        assertTrue(at > 0);
        final String before = svc.substring(svc.lastIndexOf("addAction(0, ui_text.t(\"Disconnect\")", at), at);
        assertTrue("outside the 'a session lives' condition", before.contains("\n        }\n"));
        assertTrue(src("AndroidManifest.xml").contains("<receiver android:name=\".exit_receiver\" android:exported=\"false\" />"));
    }

    @Test
    public void the_words_fit_a_toast_of_two_lines_and_have_their_japanese() {
        assertTrue(app_exit.TOLD, app_exit.TOLD.length() <= 80);
        final String was = ui_text.lang();
        try {
            ui_text.set_lang("ja");
            assertNotEquals("Exit app", ui_text.t("Exit app"));
            assertNotEquals(app_exit.TOLD, ui_text.t(app_exit.TOLD));
        } finally {
            ui_text.set_lang(was);
        }
        assertFalse(app_exit.TOLD.isEmpty());
    }

    @Test
    public void the_menu_s_call_is_answered_and_ends_the_app() throws Exception {
        final test_shell_calls.fake_host h = new test_shell_calls.fake_host();
        assertEquals(Boolean.TRUE, test_shell_calls.call(h, "exit_app", null).value);
        assertTrue(h.seen.toString(), h.seen.contains("exit"));
    }

    @Test
    public void the_screen_reads_a_crash_once() throws Exception {
        final test_shell_calls.fake_host h = new test_shell_calls.fake_host();
        assertEquals(null, test_shell_calls.call(h, "crash_last", null).value);
        h.crash = new long[]{1766480000000L, 1};
        assertEquals(java.util.Map.of("ms", 1766480000000L, "froze", true), test_shell_calls.call(h, "crash_last", null).value);
        test_shell_calls.call(h, "crash_told", null);
        assertEquals(null, test_shell_calls.call(h, "crash_last", null).value);
    }
}
