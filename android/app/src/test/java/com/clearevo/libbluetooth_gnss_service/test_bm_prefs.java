package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.ObjectInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/*
 * batray_merge phase 0, review gap (docs/batray_merge_plan.md "Open": upgrade from 2.1.5): the settings live
 * in Flutter's SharedPreferences file, shared_prefs/FlutterSharedPreferences.xml. The Java shell of phase 4
 * reads that file with Android's SharedPreferences("FlutterSharedPreferences"); this pins how each stored
 * value must be decoded. The decoding is main's flutter_prefs since phase 4/8 (the web screen's prefs_all);
 * these tests pin it.
 *
 * Encoding read in shared_preferences_android 2.5.5 (LegacySharedPreferencesPlugin.kt, strings.dart) and
 * pref 2.8.0 (PrefServiceShared: key = "pref_" + key; shared_preferences adds "flutter."):
 *   bool   -> <boolean name= value=/>
 *   int    -> <long name= value=/>            (never <int>: getInt() on it throws ClassCastException)
 *   String -> <string name=>text</string>
 *   double -> <string> DOUBLE_PREFIX + Double.toString
 *   List<String> -> <string> LIST_PREFIX + "!" + JSON array (2.4+), or LIST_PREFIX + Base64 (76-column
 *                   lines) of a Java-serialized ArrayList (older plugin versions)
 * The app stores bool, int and String only (test/golden/settings_contract.txt); double and list are pinned
 * so a reader does not hand one out as text.
 * The fixtures are written in the format Android writes, from the `prefs:` lines of
 * test/golden/connect_args.txt; they were NOT pulled from a phone (a real file from `adb` may replace them).
 */
public class test_bm_prefs {
    static final String KEY_PREFIX = flutter_prefs.KEY_PREFIX;

    /** A string as Flutter stored it -> String, Double or List<String> (the decoding is in main since phase 4/8). */
    static Object flutter_string(String s) throws Exception {
        return flutter_prefs.decode_string(s);
    }

    /** The XML as Android's SharedPreferences.getAll() hands it out: name -> Boolean, Long, String, Integer, Float or Set. */
    static Map<String, Object> store_map(File f) throws Exception {
        final org.w3c.dom.Document d = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f);
        final java.util.LinkedHashMap<String, Object> out = new java.util.LinkedHashMap<>();
        final org.w3c.dom.NodeList l = d.getDocumentElement().getChildNodes();
        for (int i = 0; i < l.getLength(); i++) {
            if (!(l.item(i) instanceof org.w3c.dom.Element))
                continue;
            final org.w3c.dom.Element e = (org.w3c.dom.Element) l.item(i);
            final String name = e.getAttribute("name");
            switch (e.getTagName()) {
                case "boolean":
                    out.put(name, Boolean.valueOf(e.getAttribute("value")));
                    break;
                case "long":
                    out.put(name, Long.valueOf(e.getAttribute("value")));
                    break;
                case "int":
                    out.put(name, Integer.valueOf(e.getAttribute("value")));
                    break;
                case "float":
                    out.put(name, Float.valueOf(e.getAttribute("value")));
                    break;
                case "string":
                    out.put(name, e.getTextContent());
                    break;
                default: // <set>
                    out.put(name, new java.util.HashSet<String>());
            }
        }
        return out;
    }

    /** The app's settings in a FlutterSharedPreferences.xml: key (without "flutter.pref_") -> Boolean, Long, String, Double or List<String>. */
    static Map<String, Object> flutter_prefs(File f) throws Exception {
        return com.clearevo.libbluetooth_gnss_service.flutter_prefs.decode(store_map(f), null);
    }

    static File fixture(String name) {
        return test_bm_contract.golden(name);
    }

    /** The `prefs:` line of a scenario in test/golden/connect_args.txt (what the Dart side starts from). */
    static JSONObject dart_prefs(String scenario) throws Exception {
        boolean in = false;
        for (String line : test_bm_connect_args.golden_lines()) {
            if (line.startsWith("## "))
                in = line.equals("## " + scenario);
            else if (in && line.startsWith("prefs: "))
                return new JSONObject(line.substring(7));
        }
        throw new AssertionError("no scenario " + scenario + " in test/golden/connect_args.txt");
    }

    static void same_as_dart(String scenario, Map<String, Object> got) throws Exception {
        final JSONObject want = dart_prefs(scenario);
        final java.util.TreeSet<String> keys = new java.util.TreeSet<>();
        want.keys().forEachRemaining(keys::add); // android.jar's JSONObject has no keySet()
        assertEquals(scenario + ": the keys", keys, got.keySet());
        for (String k : keys) {
            final Object w = want.get(k), g = got.get(k);
            if (w instanceof Boolean || w instanceof String)
                assertEquals(scenario + " " + k, w, g);
            else if (w instanceof Integer || w instanceof Long)
                assertEquals(scenario + " " + k + " (an int is stored as a long)", Long.valueOf(((Number) w).longValue()), g);
            else
                fail(scenario + " " + k + ": a " + w.getClass().getSimpleName() + " - the app stores bool, int and String only");
        }
    }

    @Test
    public void bm_p1_a_2_1_5_store_is_read_with_every_value_and_type() throws Exception {
        final Map<String, Object> p = flutter_prefs(fixture("FlutterSharedPreferences_2.1.5.xml"));
        assertEquals("the 23 keys 2.1.5 stored (bm_settings_contract_test keys215)", 23, p.size());
        same_as_dart("upgrade_215", p);
        // the ones a careless reader loses
        assertEquals("the offsets are text in the store, never numbers", "1.5", p.get("mock_lat_offset_meters"));
        assertEquals("-18", p.get("mock_timestamp_offset_secs"));
        assertEquals("the port is text", "2101", p.get("ntrip_port"));
        assertEquals("XML entities in a password", "p<a>s\"s", p.get("ntrip_pass"));
        assertEquals("NEAR & FAR", p.get("ntrip_mountpoint"));
        assertEquals(Boolean.FALSE, p.get("secure"));
        assertEquals(Boolean.TRUE, p.get("autostart"));
        assertEquals("00:11:22:33:44:55", p.get("target_bdaddr"));
    }

    @Test
    public void bm_p2_this_builds_store_is_read_with_every_value_and_type() throws Exception {
        final Map<String, Object> p = flutter_prefs(fixture("FlutterSharedPreferences_current.xml"));
        same_as_dart("current", p);
        assertEquals("a Dart int is a <long>", Long.valueOf(30), p.get("reconnect_interval_secs"));
        assertEquals(Long.valueOf(50), p.get("alarm_acc_cm"));
        assertEquals("ja", p.get("app_lang"));
    }

    @Test
    public void bm_p3_doubles_lists_and_foreign_keys() throws Exception {
        final Map<String, Object> p = flutter_prefs(fixture("FlutterSharedPreferences_encodings.xml"));
        assertEquals(2.5, (Double) p.get("a_double"), 0);
        assertEquals(-1.0e-7, (Double) p.get("a_negative_double"), 0);
        final List<String> want = Arrays.asList("GGA", "RMC & VTG", "日本語");
        assertEquals("JSON list (shared_preferences_android 2.4+)", want, p.get("a_list_json"));
        assertEquals("Java-serialized list (older plugin), Base64 with line breaks", want, p.get("a_list_legacy"));
        assertEquals("Garmin GLO 2 #日本語", p.get("a_name"));
        assertEquals("an empty text is stored and stays empty (not absent)", "", p.get("empty"));
        assertEquals(Long.valueOf(1765000000000L), p.get("big"));
        assertEquals(Boolean.FALSE, p.get("off"));
        assertFalse("keys of other plugins are not settings", p.containsKey("other_plugin_key") || p.containsKey("flutter.other_plugin_key"));
        assertEquals(8, p.size());
    }

    @Test
    public void bm_p3_a_type_flutter_never_writes_is_refused_not_guessed() throws Exception {
        final File f = File.createTempFile("bm_prefs", ".xml");
        try {
            Files.write(f.toPath(), "<map><int name=\"flutter.pref_rec_interval_s\" value=\"5\" /></map>".getBytes(StandardCharsets.UTF_8));
            try {
                flutter_prefs(f);
                fail("an <int> was taken: Flutter reads the key with getLong and would throw on it");
            } catch (IllegalArgumentException expected) {
            }
        } finally {
            f.delete();
        }
    }

    /** The stored type of every fixture key is the type of its default in the Dart settings table. */
    @Test
    public void bm_p4_stored_types_match_the_settings_contract() throws Exception {
        File g = new File("../../test/golden/settings_contract.txt");
        if (!g.isFile())
            g = new File("../test/golden/settings_contract.txt");
        final TreeMap<String, String> type = new TreeMap<>();
        for (String line : Files.readAllLines(g.toPath(), StandardCharsets.UTF_8)) {
            final String[] c = line.split(" \\| ");
            if (!line.startsWith("#") && c.length >= 3)
                type.put(c[0], c[2]);
        }
        assertTrue("the table was read: " + type.size(), type.size() > 100);
        int checked = 0;
        for (String name : new String[]{"FlutterSharedPreferences_2.1.5.xml", "FlutterSharedPreferences_current.xml"}) {
            for (Map.Entry<String, Object> e : flutter_prefs(fixture(name)).entrySet()) {
                final String t = type.get(e.getKey());
                assertTrue(name + " " + e.getKey() + ": a stored key the app no longer knows", t != null);
                if (t.equals("-"))
                    continue; // no default: any type
                final String got = e.getValue() instanceof Boolean ? "bool" : e.getValue() instanceof Long ? "int" : e.getValue() instanceof String ? "String" : "?";
                assertEquals(name + " " + e.getKey(), t, got);
                checked++;
            }
        }
        assertTrue("checked " + checked, checked > 35);
    }
}
