package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Review round 11 (Opus) of batray_merge phase 7, offline maps, at 1712f12 (engine a4730b5).
 *
 * R11-J1 (offline_map_logic.url_error, R10S-3) The user:password rule reads java.net.URI's user info, but since
 * R10S-3 the host is java.net.URL's. For a host with "_" URI falls back to a registry authority: getHost() and
 * getRawUserInfo() are both null, so "https://user:pass@a_b.example/m.pmtiles" passes as an address without a password
 * (URL itself reads user info "user:pass"). The page's rule "An address with a user name and password is not taken"
 * holds only for hosts without "_".
 *
 * R11-J2 (offline_map_logic.plain_text, R10-W1) The attribution is made plain text by dropping tags, but HTML
 * character references stay as they are, and the page then escapes the "&" (offlineStyle escapeHtml): the credit is
 * shown as the literal text "&copy; OpenMapTiles &copy; OpenStreetMap contributors". That is the attribution
 * OpenMapTiles-schema files carry (Planetiler's OpenMapTiles profile writes "&copy;"), a schema the page draws
 * (vectorLayers).
 *
 * R11-J3 (offline_tiles.attribution_of / get / serve_tile, R10-W1) The metadata is parsed with org.json, which on
 * Android (AOSP libcore's JSONTokener: nextValue -> readObject / readArray -> nextValue, no depth limit) recurses once
 * per nesting level. The metadata is the source server's bytes, stored unparsed (engine extract_layout); a deep one
 * throws StackOverflowError, which no catch on this path takes: attribution_of (IOException | JSONException |
 * RuntimeException), get (same), serve_tile (IOException | RuntimeException | OutOfMemoryError). From serve_tile it
 * leaves WebView's request thread (the app dies); from list() / unreadable() / readable_count() each call leaves the
 * engine reader (PMR, PMR_OPEN_MAX 16) and the RandomAccessFile open, so after 16 lists every map reads as
 * "too many map files open" and is offered for Delete as damaged. The JVM's org.json 20240303 turns deep nesting into
 * a JSONException itself ("JSON Array or Object depth too large to process"), so this reads the source (as R10-J2).
 */
public class test_review_r11opus_offline {
    static String src(String name) throws Exception {
        File f = new File("src/main/java/com/clearevo/bluetooth_gnss/" + name);
        if (!f.isFile())
            f = new File("app/src/main/java/com/clearevo/bluetooth_gnss/" + name);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void r11_j1_an_address_with_a_password_is_refused_whatever_its_host() throws Exception {
        assertEquals("premise: refused for a plain host", "url_has_password",
                offline_map_logic.url_error("https://user:pass@ab.example/m.pmtiles"));
        assertEquals("premise: a host with \"_\" is taken since R10S-3", null, offline_map_logic.url_error("https://a_b.example/m.pmtiles"));
        assertEquals("premise: the download's URL reads the password", "user:pass",
                new java.net.URL("https://user:pass@a_b.example/m.pmtiles").getUserInfo());
        assertEquals("an address with a user name and password is taken when its host has \"_\"",
                "url_has_password", offline_map_logic.url_error("https://user:pass@a_b.example/m.pmtiles"));
    }

    static final String OMT_ATTR = "<a href=\"https://www.openmaptiles.org/\" target=\"_blank\">&copy; OpenMapTiles</a> "
            + "<a href=\"https://www.openstreetmap.org/copyright\" target=\"_blank\">&copy; OpenStreetMap contributors</a>";

    @Test
    public void r11_j2_a_character_reference_in_the_attribution_is_shown_as_its_character() throws Exception {
        final String t = offline_map_logic.plain_text(OMT_ATTR, 200);
        assertTrue("premise: tags are dropped: " + t, !t.contains("<") && t.contains("OpenStreetMap contributors"));
        assertTrue("the credit keeps \"&copy;\" as text (" + t + "); the page escapes it, so the map shows "
                + "\"&copy; OpenMapTiles\" instead of \"\u00a9 OpenMapTiles\"", !t.contains("&copy;") && t.contains("\u00a9 OpenMapTiles"));
    }

    @Test
    public void r11_j2_a_saved_open_map_tiles_file_is_credited_with_the_copyright_sign() throws Exception {
        org.junit.Assume.assumeTrue("host librust_lib_bluetooth_gnss.so (cargo build --release in rust/)", test_offline_map.native_loaded());
        final String json = new org.json.JSONObject().put("name", "r11").put("attribution", OMT_ATTR).toString();
        final byte[] src = test_review_r10opus_offline.with_metadata(test_offline_map.fixture(), json);
        final test_offline_map t = new test_offline_map();
        try {
            t.make_dir();
            final String url = t.serve(src, true, new java.util.concurrent.atomic.AtomicInteger(0),
                    java.util.Collections.synchronizedList(new java.util.ArrayList<>()), new java.util.concurrent.CountDownLatch(0));
            final org.json.JSONObject last = t.download(url, offline_map_logic.region(-10, 35, 30, 60, 2, 4));
            assertEquals(last.toString(), "done", last.getString("phase"));
            final org.json.JSONArray list = offline_tiles.list(t.dir);
            assertEquals(1, list.length());
            final String a = list.getJSONObject(0).getString("attribution");
            assertTrue("the page is given \"" + a + "\": shown escaped, the credit reads \"&copy; OpenMapTiles\"",
                    !a.contains("&copy;") && a.contains("\u00a9 OpenStreetMap contributors"));
        } finally {
            t.end();
        }
    }

    static String body(String file, String sig) {
        final Matcher m = Pattern.compile(Pattern.quote(sig) + "(.*?)\\n    \\}\\n", Pattern.DOTALL).matcher(file);
        assertTrue("premise: " + sig, m.find());
        return m.group(1);
    }

    @Test
    public void r11_j3_a_deep_metadata_never_throws_out_of_reading_a_saved_map() throws Exception {
        final String ot = src("offline_tiles.java");
        final String attr = body(ot, "static String attribution_of(FileChannel ch, JSONObject info) {");
        assertTrue("premise: the metadata is parsed with org.json", attr.contains("new JSONObject(new String(b"));
        final boolean attr_takes_all = Pattern.compile("catch \\([^)]*\\b(Throwable|Error|StackOverflowError)\\b").matcher(attr).find();
        final String get = body(ot, "static @Nullable open_file get(File dir, long id) {");
        final boolean get_takes_all = Pattern.compile("catch \\([^)]*\\b(Throwable|Error|StackOverflowError)\\b").matcher(get).find();
        assertTrue("attribution_of catches only IOException | JSONException | RuntimeException, and get() the same: a "
                        + "StackOverflowError from Android's org.json on a deeply nested metadata leaves get() with the engine "
                        + "reader and the file open (16 such and every map is unreadable), and leaves serve_tile "
                        + "(IOException | RuntimeException | OutOfMemoryError) onto WebView's request thread",
                attr_takes_all || get_takes_all);
    }
}
