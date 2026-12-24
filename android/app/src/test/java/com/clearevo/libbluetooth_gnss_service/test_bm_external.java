package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/*
 * batray_merge phase 0, review gap: what leaves the app for other apps and what binds Java to Rust.
 *  - the two position broadcasts (Tasker, other apps register for them): action names, the extra's name,
 *    the JSON's keys and types (test_review_r2b pins only WHEN they are sent);
 *  - the JNI symbols: phase 2 moves the parser into another crate and keeps the JNI glue in this repo's
 *    rust/; a native method without its symbol is an UnsatisfiedLinkError on the phone only.
 */
public class test_bm_external {

    public static class svc_out extends test_bm_contract.svc_events {
        public List<String[]> sent;

        @Override
        void send_json_broadcast(String action, String json) {
            sent.add(new String[]{action, json});
        }
    }

    /** key: type over every broadcast of that action (sorted; "a|b" when it varied; "(n of m)" when not in all). */
    static String key_types(List<String[]> sent, String action) throws Exception {
        final TreeMap<String, TreeSet<String>> t = new TreeMap<>();
        final TreeMap<String, Integer> seen = new TreeMap<>();
        int n = 0;
        for (String[] s : sent) {
            if (!s[0].equals(action))
                continue;
            n++;
            final JSONObject o = new JSONObject(s[1]);
            for (final java.util.Iterator<String> it = o.keys(); it.hasNext(); ) { // android.jar's JSONObject has no keySet()
                final String k = it.next();
                // read back from JSON text, a whole number has no decimals: every number is "number"
                t.computeIfAbsent(k, x -> new TreeSet<>()).add(o.get(k) instanceof Number ? "number" : test_bm_contract.type_of(o.get(k)));
                seen.merge(k, 1, Integer::sum);
            }
        }
        final StringBuilder b = new StringBuilder();
        for (String k : t.keySet())
            b.append(k).append(": ").append(String.join("|", t.get(k))).append(seen.get(k) == n ? "" : " (not in every broadcast)").append('\n');
        return b.toString();
    }

    @Test
    public void bm_x1_the_position_broadcasts_names_and_json() throws Exception {
        assertEquals("com.clearevo.libbluetooth_gnss_service.POSITION_UPDATE", bluetooth_gnss_service.POSITION_UPDATE_INTENT_ACTION);
        assertEquals("com.clearevo.libbluetooth_gnss_service.PARSED_NMEA_UPDATE", bluetooth_gnss_service.PARSED_NMEA_UPDATE_INTENT_ACTION);
        assertEquals("data_json", bluetooth_gnss_service.INTENT_EXTRA_DATA_JSON_KEY);
        test_binary_position.native_needed();
        final svc_out svc = (svc_out) test_review_round1.alloc(svc_out.class);
        svc.notes = Collections.synchronizedList(new ArrayList<>());
        svc.to_ui = Collections.synchronizedList(new ArrayList<>());
        svc.sent = Collections.synchronizedList(new ArrayList<>());
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_BT);
        test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2");
        svc.now_ns = 1_000_000_000_000L;
        NativeParser.reset();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            test_bm_contract.feed(svc, test_bm_contract.demo_epochs(20));
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
        int pos = 0, parsed = 0;
        for (String[] s : svc.sent) {
            pos += s[0].equals(bluetooth_gnss_service.POSITION_UPDATE_INTENT_ACTION) ? 1 : 0;
            parsed += s[0].equals(bluetooth_gnss_service.PARSED_NMEA_UPDATE_INTENT_ACTION) ? 1 : 0;
        }
        assertTrue("one of each per fix: " + pos + " / " + parsed + " for " + svc.to_ui.size() + " events", pos >= 19 && parsed >= 19);
        test_bm_contract.check("broadcast_contract.txt", "# POSITION_UPDATE\n" + key_types(svc.sent, bluetooth_gnss_service.POSITION_UPDATE_INTENT_ACTION)
                + "# PARSED_NMEA_UPDATE\n" + key_types(svc.sent, bluetooth_gnss_service.PARSED_NMEA_UPDATE_INTENT_ACTION));
    }

    static String read(String a, String b) throws Exception {
        File f = new File(a);
        if (!f.isFile())
            f = new File(b);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void bm_x2_every_native_method_has_its_jni_symbol_and_no_symbol_is_left_over() throws Exception {
        final String java = read("src/main/java/com/clearevo/libbluetooth_gnss_service/NativeParser.java", "app/src/main/java/com/clearevo/libbluetooth_gnss_service/NativeParser.java");
        final String rust = read("../../rust/src/lib.rs", "../rust/src/lib.rs");
        final TreeSet<String> want = new TreeSet<>(), got = new TreeSet<>();
        final Matcher m = Pattern.compile("\\bnative\\s+[\\w\\[\\]]+\\s+(\\w+)\\s*\\(").matcher(java);
        while (m.find()) // JNI mangling: "_" in a name is "_1"
            want.add("Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_" + m.group(1).replace("_", "_1"));
        final Matcher r = Pattern.compile("fn\\s+(Java_\\w+)\\s*\\(").matcher(rust);
        while (r.find())
            got.add(r.group(1));
        assertEquals("the natives the service calls (NativeParser.java): " + want.size(), 29, want.size()); // 7 + the view state's 5 and the web screen's view_rows / view_clear (phase 4) + the map extract's 6 and reader's 4 (phase 7) + share's 3 (phase 6) + the live data's 2
        assertEquals("rust/src/lib.rs exports exactly those", want, got);
        assertTrue("the library name System.loadLibrary asks for", java.contains("\"rust_lib_bluetooth_gnss\""));
    }
}
