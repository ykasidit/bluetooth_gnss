package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// batray_merge phase 4: the service's events reach the Rust view state as JSON that keeps Java's
// int and double apart (the view's rules test "is double", as the Dart code did on Flutter's channel).
public class test_view_feed {
    @Test
    public void doubles_stay_doubles_and_ints_stay_ints() {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("lat", 48.0);
        m.put("speed", 1.5f);
        m.put("n", 7);
        m.put("ts", 1700000000123L);
        m.put("big", 1e10);
        m.put("ok", true);
        m.put("none", null);
        assertEquals("{\"lat\":48.0,\"speed\":1.5,\"n\":7,\"ts\":1700000000123,\"big\":1.0E10,\"ok\":true,\"none\":null}", view_feed.json_of(m));
    }

    @Test
    public void unknown_numbers_and_odd_text_are_still_json() throws Exception {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("nan", Double.NaN);
        m.put("inf", Double.POSITIVE_INFINITY);
        m.put("s", "a\"b\\c\n\u0001");
        final String j = view_feed.json_of(m);
        final JSONObject o = new JSONObject(j); // parses
        assertTrue(o.isNull("nan"));
        assertTrue(o.isNull("inf"));
        assertEquals("a\"b\\c\n\u0001", o.getString("s"));
    }

    @Test
    public void nested_maps_lists_and_org_json_keep_their_types() throws Exception {
        final List<Object> sats = new ArrayList<>();
        final Map<String, Object> s = new HashMap<>();
        s.put("prn", 5);
        s.put("cn0", 40.0);
        sats.add(s);
        final JSONObject used = new JSONObject("{\"GP\":[2,5]}");
        final JSONArray arr = new JSONArray().put(1.0).put(2); // typed values: the JVM org.json reads "1.0" back as 1, Android's as a double
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("sats", sats);
        m.put("used_prns", used);
        m.put("a", arr);
        m.put("jnull", JSONObject.NULL);
        final String j = view_feed.json_of(m);
        assertTrue(j, j.contains("\"cn0\":40.0"));
        assertTrue(j, j.contains("\"prn\":5"));
        assertTrue(j, j.contains("\"used_prns\":{\"GP\":[2,5]}"));
        assertTrue(j, j.contains("\"a\":[1.0,2]"));
        assertTrue(j, j.contains("\"jnull\":null"));
    }

    @Test
    public void a_deep_or_self_referencing_value_ends() {
        final List<Object> l = new ArrayList<>();
        l.add(l); // a list holding itself
        final Map<String, Object> m = new HashMap<>();
        m.put("x", l);
        final String j = view_feed.json_of(m);
        assertTrue(j.length() < 200);
        assertTrue(j.endsWith("null]]]]]]]]]]]]]]]]}"));
    }

    @Test
    public void without_the_native_library_nothing_throws() {
        view_feed.event(new HashMap<String, Object>());
        view_feed.tick();
        view_feed.reset(3);
    }
}
