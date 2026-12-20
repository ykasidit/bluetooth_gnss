package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The web screen's settings store (prefs_all / prefs_set): flutter_prefs against the phase 0 fixtures. */
public class test_flutter_prefs {

    /** What prefs_set puts in the store for a value: a fake editor, as SharedPreferences keeps it. */
    static void put(Map<String, Object> store, String key, Object value) {
        assertNull(key + " is writable", flutter_prefs.set_error(key, value));
        final String name = flutter_prefs.store_key(key);
        if (value == null)
            store.remove(name);
        else
            store.put(name, flutter_prefs.store_value(value));
    }

    @Test
    public void every_fixture_value_written_back_reads_the_same() throws Exception {
        for (String fx : new String[] {"FlutterSharedPreferences_2.1.5.xml", "FlutterSharedPreferences_current.xml"}) {
            final Map<String, Object> raw = test_bm_prefs.store_map(test_bm_prefs.fixture(fx));
            final TreeMap<String, Object> first = flutter_prefs.decode(raw, null);
            assertTrue(fx, first.size() > 10);
            final Map<String, Object> store = new HashMap<>();
            store.put("flutter.other_plugin_key", "kept"); // not ours: never read, never written
            for (Map.Entry<String, Object> e : first.entrySet())
                put(store, e.getKey(), e.getValue());
            assertEquals(fx + ": decode(encode(x)) == x", first, flutter_prefs.decode(store, null));
            for (Map.Entry<String, Object> e : first.entrySet())
                assertEquals(fx + " " + e.getKey() + " is stored as Android does", raw.get(flutter_prefs.KEY_PREFIX + e.getKey()), store.get(flutter_prefs.KEY_PREFIX + e.getKey()));
        }
    }

    @Test
    public void an_int_from_a_page_is_stored_as_a_long_and_null_removes() {
        final Map<String, Object> store = new HashMap<>();
        put(store, "rec_interval_s", 5);
        assertEquals(5L, store.get("flutter.pref_rec_interval_s"));
        put(store, "big", 1765000000000L);
        put(store, "on", true);
        put(store, "name", "Garmin GLO 2 #\u65e5\u672c");
        put(store, "empty", "");
        final TreeMap<String, Object> got = flutter_prefs.decode(store, null);
        assertEquals(5L, got.get("rec_interval_s"));
        assertEquals("", got.get("empty"));
        put(store, "on", null);
        assertTrue(!flutter_prefs.decode(store, null).containsKey("on"));
    }

    @Test
    public void bad_keys_and_values_are_refused_without_quoting_them() {
        assertEquals("bad_key", flutter_prefs.set_error(null, true));
        assertEquals("bad_key", flutter_prefs.set_error("", true));
        assertEquals("bad_key", flutter_prefs.set_error("flutter.pref_x", true));
        assertEquals("bad_key", flutter_prefs.set_error("a-b", true));
        assertEquals("bad_key", flutter_prefs.set_error("../x", true));
        assertEquals("bad_key", flutter_prefs.set_error(new String(new char[flutter_prefs.KEY_MAX + 1]).replace('\0', 'a'), true));
        assertEquals("bad_key", flutter_prefs.set_error(5, true));
        assertEquals("bad_type", flutter_prefs.set_error("x", 2.5));
        assertEquals("bad_type", flutter_prefs.set_error("x", new ArrayList<String>()));
        assertEquals("bad_type", flutter_prefs.set_error("x", new HashMap<String, Object>()));
        assertEquals("bad_type", flutter_prefs.set_error("x", new byte[1]));
        assertEquals("too_long", flutter_prefs.set_error("x", new String(new char[flutter_prefs.STRING_MAX + 1])));
        assertNull(flutter_prefs.set_error("x", new String(new char[flutter_prefs.STRING_MAX])));
        assertEquals("a text Flutter would read back as a list", "reserved_prefix", flutter_prefs.set_error("x", flutter_prefs.LIST_PREFIX + "!" + "[]"));
        assertEquals("reserved_prefix", flutter_prefs.set_error("x", flutter_prefs.DOUBLE_PREFIX + "1.0"));
        assertEquals("reserved_prefix", flutter_prefs.set_error("x", flutter_prefs.BIG_INTEGER_PREFIX + "1"));
        try {
            flutter_prefs.store_key("a.b");
            fail("store_key takes only a checked key");
        } catch (IllegalArgumentException expected) {
        }
    }

    @Test
    public void lenient_decode_leaves_out_and_names_what_flutter_never_writes() {
        final Map<String, Object> store = new HashMap<>();
        store.put("flutter.pref_ok", "yes");
        store.put("flutter.pref_an_int", 5);
        store.put("flutter.pref_a_float", 1.5f);
        store.put("flutter.pref_a_set", new java.util.HashSet<String>());
        store.put("flutter.pref_big", flutter_prefs.BIG_INTEGER_PREFIX + "123");
        store.put("flutter.pref_bad_double", flutter_prefs.DOUBLE_PREFIX + "x");
        store.put("flutter.pref_bad_list", flutter_prefs.JSON_LIST_PREFIX + "[1,");
        store.put("flutter.pref_num_list", flutter_prefs.JSON_LIST_PREFIX + "[1]");
        store.put("flutter.pref_garbage_legacy", flutter_prefs.LIST_PREFIX + "AAAA");
        final List<String> refused = new ArrayList<>();
        final TreeMap<String, Object> got = flutter_prefs.decode(store, refused);
        assertEquals("yes", got.get("ok"));
        assertEquals(1, got.size());
        java.util.Collections.sort(refused);
        assertEquals(java.util.Arrays.asList("a_float", "a_set", "an_int", "bad_double", "bad_list", "big", "garbage_legacy", "num_list"), refused);
    }

    @Test
    public void a_legacy_list_reads_back_lists_of_text_only() throws Exception {
        final ArrayList<String> ok = new ArrayList<>(java.util.Arrays.asList("GGA", "RMC"));
        assertEquals(ok, flutter_prefs.decode_string(flutter_prefs.LIST_PREFIX + b64(ok)));
        // any other serialized class is refused before it is made
        final HashMap<String, String> other = new HashMap<>();
        other.put("a", "b");
        try {
            flutter_prefs.decode_string(flutter_prefs.LIST_PREFIX + b64(other));
            fail("a HashMap was read from the store");
        } catch (IllegalArgumentException expected) {
        }
        final ArrayList<Object> mixed = new ArrayList<>();
        mixed.add(java.util.Collections.singletonList("x"));
        try {
            flutter_prefs.decode_string(flutter_prefs.LIST_PREFIX + b64(mixed));
            fail("a list of lists was read");
        } catch (IllegalArgumentException expected) {
        }
    }

    static String b64(Object o) throws Exception {
        final ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bo)) {
            out.writeObject(o);
        }
        return java.util.Base64.getMimeEncoder().encodeToString(bo.toByteArray());
    }

    @Test
    public void the_encodings_fixture_decodes_through_main() throws Exception {
        final File f = test_bm_prefs.fixture("FlutterSharedPreferences_encodings.xml");
        final TreeMap<String, Object> p = flutter_prefs.decode(test_bm_prefs.store_map(f), null);
        assertEquals(2.5, (Double) p.get("a_double"), 0);
        assertEquals(p.get("a_list_json"), p.get("a_list_legacy"));
    }
}
