package com.clearevo.bluetooth_gnss;

import com.clearevo.libbluetooth_gnss_service.surface_rules;
import com.clearevo.libbluetooth_gnss_service.ui_text;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

// Review zh round 1 (Fable), the Java side.
public class test_review_zh1 {
    static String src(String rel) throws Exception {
        Path p = Paths.get("src/main/" + rel);
        if (!Files.exists(p))
            p = Paths.get("app/src/main/" + rel);
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    // Finding 5: the widget and the Quick Settings tile keep the old language after Settings > Look and
    // language > Language changes it: set_app_lang only stores the choice, and what decides a redraw
    // (surface_rules.view_key) has no language in it, so "Not connected" / "Choose a receiver in the app"
    // stays English (or Japanese) on the home screen until the session's state next changes.
    @Test
    public void the_widget_and_tile_are_drawn_again_when_the_language_changes() throws Exception {
        final String was = ui_text.lang();
        try {
            ui_text.set_lang(ui_text.EN);
            final surface_rules.view idle = surface_rules.view_of(surface_rules.NONE, null, true);
            final String english = surface_rules.shown(idle);
            surface_shell.s_view.set(null);
            assertTrue("premise: a new process draws", surface_shell.refresh_due(idle));
            assertFalse("premise: nothing changed, no redraw", surface_shell.refresh_due(idle));
            ui_text.set_lang(ui_text.CN);
            assertNotEquals("premise: the idle line has its Chinese", english, surface_rules.shown(idle));
            final String calls = src("java/com/clearevo/bluetooth_gnss/app_calls.java");
            final int at = calls.indexOf("call.method.equals(\"set_app_lang\")");
            assertTrue(at > 0);
            final String branch = calls.substring(at, calls.indexOf("call.method.equals(", at + 20));
            // either way is a fix: the redraw gate sees the language, or the handler draws them itself
            assertTrue("the language changed: the widget and tile are drawn again",
                    surface_shell.refresh_due(idle) || branch.contains("surface_shell.") || branch.contains("status_widget."));
        } finally {
            ui_text.set_lang(was);
            surface_shell.s_view.set(null);
        }
    }

    // Finding 3 (panels/test/review_zh1_tags.test.mjs has the screen's copies): "the script goes before the
    // region", but Traditional with the region CN gets Simplified.
    @Test
    public void a_tag_that_names_the_traditional_script_is_not_given_simplified() {
        for (final String tag : new String[]{"zh-Hant-CN", "yue-Hant-CN", "zh_Hant_CN"})
            assertNotEquals(tag, ui_text.CN, ui_text.resolve(ui_text.AUTO, tag));
        // premises
        assertEquals(ui_text.CN, ui_text.resolve(ui_text.AUTO, "zh-Hans-TW"));
        assertEquals(ui_text.TW, ui_text.resolve(ui_text.AUTO, "zh-Hant-TW"));
    }
}
