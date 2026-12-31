package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashSet;
import java.util.List;

/** An old or missing WebView: the person reads which version it has and gets the button that fits the phone. */
public class test_webview_help {
    static final String G = "com.google.android.webview";

    @Test
    public void the_version_is_chromiums() {
        assertEquals(74, webview_help.chromium_of("Mozilla/5.0 (Linux; Android 10; wv) AppleWebKit/537.36 Version/4.0 Chrome/74.0.3729.186 Mobile Safari/537.36"));
        assertEquals(99, webview_help.chromium_of("(HUAWEI) Chrome/99.0.4844.88 Mobile"));
        for (final String s : new String[]{null, "", "Chrome/", "Chrome/x.1", "Chrome/99999999999.1", "Firefox/120.0"})
            assertEquals(0, webview_help.chromium_of(s));
    }

    @Test
    public void the_way_fits_the_phone() {
        assertEquals(G, webview_help.store_package(G, true, 30));
        assertEquals("com.android.chrome", webview_help.store_package("com.android.chrome", true, 28));
        assertEquals("com.chrome.beta", webview_help.store_package("com.chrome.beta", true, 28));
        assertEquals("none works, Android 10+", G, webview_help.store_package(null, true, 29));
        assertEquals("none works, Android 8", "com.android.chrome", webview_help.store_package(null, true, 26));
        for (final String own : new String[]{"com.android.webview", "com.huawei.webview", "app.vanadium.webview"})
            assertEquals("came with the system", "", webview_help.store_package(own, true, 30));
        for (final String any : new String[]{G, "com.android.chrome", null})
            assertEquals("no Play Store", "", webview_help.store_package(any, false, 30));
    }

    @Test
    public void the_language() {
        assertEquals("es", webview_help.lang_of("auto", "es-MX,en-US"));
        assertEquals("the first there are words for", "pt", webview_help.lang_of("auto", "sw-KE,pt-BR"));
        assertEquals("id", webview_help.lang_of("auto", "in-ID"));
        assertEquals("zh-HK", webview_help.lang_of("auto", "yue-HK"));
        assertEquals("the person's choice first", "ja", webview_help.lang_of("ja", "es-ES"));
        assertEquals("en", webview_help.lang_of("en", "es-ES"));
        for (final String none : new String[]{"", "sw-KE", ","})
            assertEquals("en", webview_help.lang_of("auto", none));
    }

    @Test
    public void the_words() {
        final String old = String.join("|", webview_help.lines("en", web_logic.NO_WEB_OLD, 74, G));
        assertTrue(old, old.contains("version 74") && old.contains("version 83") && old.contains("Android System WebView in the Play Store"));
        final String sys = String.join("|", webview_help.lines("en", web_logic.NO_WEB_OLD, 74, ""));
        assertFalse("no Play Store named on a phone without it", sys.contains("Play Store"));
        assertTrue(sys.contains("Phone settings") && sys.contains("cannot show its screen"));
        assertTrue(String.join("|", webview_help.lines("en", web_logic.NO_WEB_OLD, 74, "com.android.chrome")).contains("Google Chrome"));
        for (final int v : new int[]{0, 83, 120})
            assertFalse("no version line that explains nothing", String.join("|", webview_help.lines("en", web_logic.NO_WEB_OLD, v, G)).contains("has version"));
        assertEquals(List.of(), webview_help.lines("en", web_logic.NO_WEB_NONE, 74, G));
        assertEquals(List.of(), webview_help.lines("en", 99, 74, G));
    }

    @Test
    public void every_language_has_every_word() {
        final String[][] rows = {webview_help.OLD, webview_help.VERSION, webview_help.MISSING, webview_help.RENDERER, webview_help.PLAY,
            webview_help.SYSTEM, webview_help.NO_WAY, webview_help.BTN_PLAY, webview_help.BTN_SYSTEM, webview_help.BTN_RETRY,
            webview_help.BTN_REPORT, webview_help.REPORT};
        for (final String[] r : rows)
            assertEquals(webview_help.COLUMN.size(), r.length);
        assertEquals("a column each", webview_help.COLUMN.size(), new HashSet<>(webview_help.COLUMN.values()).size());
        for (final java.util.Map.Entry<String, Integer> l : webview_help.COLUMN.entrySet()) {
            final int c = l.getValue();
            assertTrue(l.getKey(), webview_help.VERSION[c].contains("{v}") && webview_help.VERSION[c].contains("{min}"));
            assertTrue(l.getKey(), webview_help.PLAY[c].contains("{app}") && webview_help.PLAY[c].contains(webview_help.BTN_PLAY[c]));
            assertTrue("the button it names: " + l.getKey(), webview_help.SYSTEM[c].contains(webview_help.BTN_SYSTEM[c]));
            assertTrue("the button it names: " + l.getKey(), webview_help.RENDERER[c].contains(webview_help.BTN_RETRY[c]));
            assertTrue("the button it names: " + l.getKey(), webview_help.REPORT[c].contains(webview_help.BTN_REPORT[c]));
            for (final String[] r : new String[][]{webview_help.OLD, webview_help.MISSING, webview_help.RENDERER})
                assertTrue(l.getKey(), r[c].contains(webview_help.WEBVIEW_NAME));
        }
    }

    @Test
    public void a_screenshot_tells_us_everything_in_english() {
        final String t = webview_help.technical(web_logic.NO_WEB_OLD, "missing: ES2020", 74, G, "74.0.3729.186", G, "10 (API 29)", "Maker Model", "armeabi-v7a", "2026.12.310");
        for (final String s : new String[]{"WebView too old - missing: ES2020", G + " 74.0.3729.186", "Chromium: 74, needed: 83+",
            "Android 10 (API 29), Maker Model, armeabi-v7a", "Technical details: Bluetooth GNSS 2026.12.310", "Play Store > " + G})
            assertTrue(s, t.contains(s));
        final String none = webview_help.technical(web_logic.NO_WEB_MISSING, "AndroidRuntimeException", 0, "", "", "", "8.1", "M", "arm64-v8a", "1");
        assertTrue(none, none.contains("no WebView could be made - AndroidRuntimeException") && none.contains("WebView: none")
                && none.contains("Chromium: unknown") && !none.contains("Play Store"));
        assertTrue(webview_help.technical(web_logic.NO_WEB_RENDERER, "crashed", 99, G, "1", "", "8", "M", "a", "1").contains("renderer stopped - crashed"));
    }

    @Test
    public void the_report() {
        final java.util.function.UnaryOperator<String> enc = (x) -> java.net.URLEncoder.encode(x, java.nio.charset.StandardCharsets.UTF_8);
        final String mail = webview_help.report_uri(true, "a&b\nc", enc), web = webview_help.report_uri(false, "a&b\nc", enc);
        assertTrue(mail, mail.startsWith("mailto:support@clearevo.com?subject=") && mail.endsWith("&body=%0A%0Aa%26b%0Ac"));
        assertTrue(web, web.startsWith("https://github.com/ykasidit/bluetooth_gnss/issues/new?title=") && web.contains("a%26b%0Ac"));
    }
}
