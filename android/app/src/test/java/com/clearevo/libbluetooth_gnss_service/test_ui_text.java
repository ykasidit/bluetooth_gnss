package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

// Notification and toast texts in the language chosen in the app (WP10).
public class test_ui_text {

    @Test
    public void resolve_follows_the_choice_then_the_phone() {
        assertEquals("ja", ui_text.resolve("ja", "en"));
        assertEquals("en", ui_text.resolve("en", "ja"));
        assertEquals("ja", ui_text.resolve("auto", "ja"));
        assertEquals("en", ui_text.resolve("auto", "de"));
        assertEquals("en", ui_text.resolve(null, "fr"));
        assertEquals("en", ui_text.resolve("xx", "fr")); // unknown choice = auto
    }

    @Test
    public void english_is_unchanged() {
        assertEquals("Connected", ui_text.t_in("en", "Connected"));
        assertEquals("Could not connect to GPS 12", ui_text.t_in("en", "Could not connect to GPS 12"));
        assertEquals(null, ui_text.t_in("ja", null));
    }

    @Test
    public void exact_and_pattern_texts() {
        assertEquals("接続済み", ui_text.t_in("ja", "Connected"));
        assertEquals("切断", ui_text.t_in("ja", "Disconnect"));
        assertEquals("Garmin GLO 2 に接続できませんでした", ui_text.t_in("ja", "Could not connect to Garmin GLO 2"));
        // the label inside is translated one level
        assertEquals("受信機 に接続できませんでした", ui_text.t_in("ja", "Could not connect to your receiver"));
        assertEquals("RTK FIX - GLO から", ui_text.t_in("ja", status_readouts.notif_text("RTK fixed", "GLO")));
        assertEquals("GLO から", ui_text.t_in("ja", status_readouts.notif_text(null, "GLO")));
        assertEquals("接続が切れました。15 秒ごとに再試行しています。", ui_text.t_in("ja", connect_reach.reconnect_text(15)));
        assertEquals("精度が 0.05 m より悪い", ui_text.t_in("ja", "Accuracy worse than 0.05 m"));
        // the exact text wins over a pattern that also matches
        assertEquals("キャスターに接続できませんでした", ui_text.t_in("ja", "Could not connect to the caster"));
    }

    @Test
    public void unknown_text_comes_back_as_it_came() {
        assertEquals("Something new", ui_text.t_in("ja", "Something new"));
        assertEquals("", ui_text.t_in("ja", ""));
    }

    @Test
    public void every_service_notice_has_japanese() {
        for (final boolean boot : new boolean[]{true, false})
            for (final String s : connect_reach.refusal_notice(boot))
                assertNotEquals(s, ui_text.t_in("ja", s));
        for (final String s : new String[]{connect_reach.connected_title("bt", false), connect_reach.connected_title("demo", false),
                connect_reach.connected_title("demo", true)})
            assertNotEquals(s, ui_text.t_in("ja", s));
        for (final String s : bluetooth_gnss_service.start_text("No connect settings", "GLO"))
            assertNotEquals(s, ui_text.t_in("ja", s));
        for (final String src : new String[]{"bt", "usb", "tcp", "demo"})
            for (final boolean was : new boolean[]{true, false}) {
                final String r = bluetooth_gnss_service.end_reason_for(src, false, was, true, "GLO", new java.io.IOException("x"));
                assertNotEquals(r, ui_text.t_in("ja", r));
            }
        assertNotEquals("Bluetooth was turned off", ui_text.t_in("ja", "Bluetooth was turned off"));
    }

    @Test
    public void table_keys_are_unique_and_placeholders_kept() {
        final Set<String> seen = new HashSet<>();
        final java.util.regex.Pattern ph = java.util.regex.Pattern.compile("\\{([a-zA-Z0-9_]+)\\}");
        for (final String[] kv : ui_text_ja.PAIRS) {
            assertTrue("duplicate " + kv[0], seen.add(kv[0]));
            final java.util.regex.Matcher m = ph.matcher(kv[0]);
            while (m.find())
                assertTrue(kv[0], kv[1].contains(m.group()));
            assertFalse(kv[1].isEmpty());
        }
    }

    @Test
    public void alarm_notification_text() {
        assertEquals("10:00:01 から", ui_text.alarm_text_in("ja", "Since 10:00:01"));
        assertEquals("10:00:01 から、断続的に発生 (3 回)。ほかに: PDOP が 4 を超えています (消音中)",
                ui_text.alarm_text_in("ja", "Since 10:00:01, comes and goes (3 times); also: PDOP above 4 (silenced)"));
        // a form it does not know is passed through, never dropped
        assertEquals("odd text", ui_text.alarm_text_in("ja", "odd text"));
        assertEquals("アラーム: 受信機の接続切れ", ui_text.t_in("ja", "Alarm: Receiver link lost"));
    }

    @Test
    public void chinese_of_the_phone_or_the_choice() {
        final String[][] want = {{"zh", "zh-CN"}, {"zh-CN", "zh-CN"}, {"zh-Hans-HK", "zh-CN"}, {"yue-Hans-CN", "zh-CN"}, {"zh-TW", "zh-TW"},
                {"zh-Hant-TW", "zh-TW"}, {"zh-Hant", "zh-TW"}, {"zh-HK", "zh-HK"}, {"zh-Hant-MO", "zh-HK"}, {"yue-Hant-HK", "zh-HK"}, {"yue", "zh-HK"},
                {"zha", "en"}, {"", "en"}, {"ja-JP", "ja"}};
        for (final String[] w : want)
            assertEquals(w[0], w[1], ui_text.resolve("auto", w[0]));
        assertEquals("the first of the phone's languages the app has", "zh-CN", ui_text.resolve("auto", "ms-MY,zh-Hans-CN,en-US"));
        assertEquals("en", ui_text.resolve("auto", "en-GB,zh-CN"));
        assertEquals("zh-TW", ui_text.resolve("zh-TW", "ja-JP"));
        assertEquals("en", ui_text.resolve("auto", null));
    }

    @Test
    public void chinese_table_is_whole() {
        final java.util.regex.Pattern ph = java.util.regex.Pattern.compile("\\{([a-zA-Z0-9_]+)\\}");
        assertEquals(ui_text_ja.PAIRS.length, ui_text_zh.ROWS.length);
        for (final String[] r : ui_text_zh.ROWS) {
            assertEquals(r[0], 4, r.length);
            final java.util.regex.Matcher m = ph.matcher(r[0]);
            while (m.find())
                for (int i = 1; i < 4; i++)
                    assertTrue(r[0], r[i].contains(m.group()));
        }
        for (final String l : new String[]{"zh-CN", "zh-TW", "zh-HK"}) {
            assertNotEquals("Receiver link lost", ui_text.t_in(l, "Receiver link lost"));
            assertNotEquals("Alarm: Receiver link lost", ui_text.t_in(l, "Alarm: Receiver link lost"));
            assertFalse(ui_text.t_in(l, "Alarm: Receiver link lost").contains("Receiver"));
        }
        assertEquals("自 10:00:01 起，时有时无（3 次）；另有：" + ui_text.t_in("zh-CN", "PDOP above 4") + "（已静音）",
                ui_text.alarm_text_in("zh-CN", "Since 10:00:01, comes and goes (3 times); also: PDOP above 4 (silenced)"));
    }
}
