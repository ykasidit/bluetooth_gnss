package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONArray;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/*
 * batray_merge phase 0 (docs/batray_merge_plan.md): the contracts the UI is built on, pinned before the
 * Flutter UI is replaced (phase 4) and the parser moves (phase 2):
 *  - the event map the service gives the UI for each fix: every key and its Java type (values depend on
 *    time; types and presence are the contract the web view state will be built from);
 *  - the method channel: every method name MainActivity answers (the web bridge must offer each, or
 *    drop it on purpose).
 * Regenerate only on purpose: -Dbm.golden.write=1 (gradle: GOLDEN_WRITE=1 in the environment), then review
 * the diff in src/test/resources/bm_golden/.
 */
public class test_bm_contract {

    static File golden(String name) {
        // the test JVM runs in android/app (gradle) or android (an IDE)
        final File d = new File(new File("src/test/java").isDirectory() ? "src/test/resources/bm_golden" : "app/src/test/resources/bm_golden");
        return new File(d, name);
    }

    static void check(String name, String got) throws Exception {
        final File f = golden(name);
        if (System.getenv("GOLDEN_WRITE") != null || System.getProperty("bm.golden.write") != null) {
            f.getParentFile().mkdirs();
            Files.write(f.toPath(), got.getBytes(StandardCharsets.UTF_8));
            return;
        }
        assertTrue(f + " missing: GOLDEN_WRITE=1 ./gradlew :app:testBtgnssDebugUnitTest --tests '*test_bm_contract*'", f.isFile());
        final String want = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        if (!want.equals(got)) {
            final String[] w = want.split("\n", -1), g = got.split("\n", -1);
            int i = 0;
            while (i < w.length && i < g.length && w[i].equals(g[i]))
                i++;
            fail(name + " changed at line " + (i + 1) + ":\n- " + (i < w.length ? w[i] : "") + "\n+ " + (i < g.length ? g[i] : "")
                    + "\n(GOLDEN_WRITE=1 only if the change is meant; the web view state follows it)");
        }
    }

    // ---- the event map

    /** The service on the JVM (test_review_r3a's setup), keeping a copy of every map handed to the UI. */
    public static class svc_events extends test_review_r3a.svc_clock {
        volatile boolean allow_binary;
        List<Map<String, Object>> to_ui;

        @Override
        boolean exp_allows(String id) {
            return allow_binary || !(experimental.UBX_ONLY.equals(id) || experimental.RACEBOX.equals(id));
        }

        @Override
        public void onPositionUpdate(HashMap<String, Object> m) {
            super.onPositionUpdate(m);
            to_ui.add(new HashMap<>(m)); // after the service added its own keys: what the activity gets
        }
    }

    static svc_events svc(boolean allow_binary) throws Exception {
        final svc_events svc = (svc_events) test_review_round1.alloc(svc_events.class);
        svc.notes = java.util.Collections.synchronizedList(new ArrayList<>());
        svc.to_ui = java.util.Collections.synchronizedList(new ArrayList<>());
        svc.allow_binary = allow_binary;
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_BT);
        test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2");
        svc.now_ns = 1_000_000_000_000L;
        NativeParser.reset(); // the parser is one per process: each scenario starts from a fresh link
        return svc;
    }

    static void feed(svc_events svc, byte[] bytes) throws Exception {
        final String out = NativeParser.feed_bytes(bytes, bytes.length, 0);
        final JSONArray a = new JSONArray(out);
        for (int i = 0; i < a.length(); i++)
            svc.on_read_object(a.getJSONObject(i));
    }

    static String type_of(Object v) {
        if (v == null)
            return "null";
        if (v == org.json.JSONObject.NULL)
            return "JSONObject.NULL";
        return v.getClass().getSimpleName();
    }

    /** key -> the types it had over the scenario's events (sorted; "a|b" when it varied). */
    static String key_types(List<Map<String, Object>> events) {
        final TreeMap<String, java.util.TreeSet<String>> t = new TreeMap<>();
        for (Map<String, Object> m : events)
            for (Map.Entry<String, Object> e : m.entrySet())
                t.computeIfAbsent(e.getKey(), k -> new java.util.TreeSet<>()).add(type_of(e.getValue()));
        final StringBuilder b = new StringBuilder();
        for (Map.Entry<String, java.util.TreeSet<String>> e : t.entrySet())
            b.append(e.getKey()).append(": ").append(String.join("|", e.getValue())).append('\n');
        return b.toString();
    }

    static byte[] demo_epochs(int n) throws Exception {
        File f = new File("../../assets/demo/demo_track.nmea");
        if (!f.isFile())
            f = new File("../assets/demo/demo_track.nmea");
        final String all = new String(Files.readAllBytes(f.toPath()), StandardCharsets.US_ASCII);
        final StringBuilder b = new StringBuilder();
        int rmc = 0;
        for (String line : all.split("\n")) {
            if (line.contains("RMC,") && rmc++ == n)
                break;
            b.append(line).append('\n');
        }
        return b.toString().getBytes(StandardCharsets.US_ASCII);
    }

    @Test
    public void bm_c1_the_nmea_fix_event_keys_and_types() throws Exception {
        test_binary_position.native_needed();
        final svc_events svc = svc(false);
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            feed(svc, demo_epochs(20));
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
        assertTrue("events reached the UI: " + svc.to_ui.size(), svc.to_ui.size() >= 19);
        check("event_contract_nmea.txt", key_types(svc.to_ui));
    }

    @Test
    public void bm_c2_the_binary_position_event_keys_and_types() throws Exception {
        test_binary_position.native_needed();
        final svc_events svc = svc(true);
        for (int i = 0; i < 5; i++)
            feed(svc, test_binary_position.nav_pvt(48.1173, 11.5167, 3, 0x01, 900));
        assertFalse("events reached the UI", svc.to_ui.isEmpty());
        check("event_contract_pvt.txt", key_types(svc.to_ui));
    }

    @Test
    public void bm_c3_the_event_contract_is_stable_run_to_run() throws Exception {
        test_binary_position.native_needed();
        String first = null;
        for (int r = 0; r < 3; r++) {
            final svc_events svc = svc(false);
            feed(svc, demo_epochs(20));
            final String k = key_types(svc.to_ui);
            if (first == null)
                first = k;
            assertEquals("run " + r + ": the same keys and types each time (else the golden is flaky)", first, k);
        }
    }

    // ---- the method channel

    static String main_activity_src() throws Exception {
        // the handler moved from MainActivity to app_calls (phase 4/8: one handler for the Flutter and web screens)
        File f = new File("src/main/java/com/clearevo/bluetooth_gnss/app_calls.java");
        if (!f.isFile())
            f = new File("app/src/main/java/com/clearevo/bluetooth_gnss/app_calls.java");
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    /** Every method name the channel handler compares call.method with (an if / else chain), deduplicated. */
    static List<String> methods(String src) {
        final java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        final Matcher m = Pattern.compile("call\\.method\\.equals\\(\"([a-zA-Z0-9_]+)\"\\)").matcher(src);
        while (m.find())
            out.add(m.group(1));
        return new ArrayList<>(out);
    }

    @Test
    public void bm_c4_every_method_the_channel_answers() throws Exception {
        final List<String> got = methods(main_activity_src());
        assertTrue("found " + got.size(), got.size() >= 70);
        final List<String> sorted = new ArrayList<>(got);
        java.util.Collections.sort(sorted);
        check("method_channel.txt", String.join("\n", sorted) + "\n");
    }

    // ---- what other apps rely on: the manifest's components and the external intents

    static String manifest_contract() throws Exception {
        File f = new File("src/main/AndroidManifest.xml");
        if (!f.isFile())
            f = new File("app/src/main/AndroidManifest.xml");
        final org.w3c.dom.Document d = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f);
        final String A = "android:";
        final StringBuilder b = new StringBuilder();
        final org.w3c.dom.NodeList perms = d.getElementsByTagName("uses-permission");
        final List<String> ps = new ArrayList<>();
        for (int i = 0; i < perms.getLength(); i++) {
            final org.w3c.dom.Element e = (org.w3c.dom.Element) perms.item(i);
            ps.add("permission " + e.getAttribute(A + "name") + (e.hasAttribute(A + "maxSdkVersion") ? " maxSdk=" + e.getAttribute(A + "maxSdkVersion") : ""));
        }
        java.util.Collections.sort(ps);
        for (String x : ps)
            b.append(x).append('\n');
        for (String tag : new String[]{"activity", "service", "receiver", "provider"}) {
            final org.w3c.dom.NodeList l = d.getElementsByTagName(tag);
            for (int i = 0; i < l.getLength(); i++) {
                final org.w3c.dom.Element e = (org.w3c.dom.Element) l.item(i);
                b.append(tag).append(' ').append(e.getAttribute(A + "name")).append(" exported=").append(e.getAttribute(A + "exported"));
                for (String a : new String[]{"launchMode", "foregroundServiceType", "permission", "enabled"})
                    if (e.hasAttribute(A + a))
                        b.append(' ').append(a).append('=').append(e.getAttribute(A + a));
                b.append('\n');
                final org.w3c.dom.NodeList fs = e.getElementsByTagName("intent-filter");
                for (int k = 0; k < fs.getLength(); k++) {
                    final org.w3c.dom.Element ff = (org.w3c.dom.Element) fs.item(k);
                    final List<String> parts = new ArrayList<>();
                    for (String t : new String[]{"action", "category", "data"}) {
                        final org.w3c.dom.NodeList xs = ff.getElementsByTagName(t);
                        for (int j = 0; j < xs.getLength(); j++) {
                            final org.w3c.dom.Element x = (org.w3c.dom.Element) xs.item(j);
                            final org.w3c.dom.NamedNodeMap at = x.getAttributes();
                            final List<String> kv = new ArrayList<>();
                            for (int q = 0; q < at.getLength(); q++)
                                kv.add(at.item(q).getNodeName().replace(A, "") + "=" + at.item(q).getNodeValue());
                            java.util.Collections.sort(kv);
                            parts.add(t + "(" + String.join(",", kv) + ")");
                        }
                    }
                    b.append("  filter ").append(String.join(" ", parts)).append('\n');
                }
            }
        }
        return b.toString();
    }

    @Test
    public void bm_c5_the_manifest_components_permissions_and_intent_filters() throws Exception {
        final String got = manifest_contract();
        assertTrue(got, got.contains("action(name=bluetooth.CONNECT)") && got.contains("action(name=tasker.MOCK)") && got.contains("action(name=bluetooth.DISCONNECT)"));
        check("manifest_contract.txt", got);
    }

    /** Tasker / Automate: bluetooth.CONNECT with a "config" JSON extra, tasker.MOCK, bluetooth.DISCONNECT (README). */
    @Test
    public void bm_c6_the_external_intent_actions_and_the_config_extra() throws Exception {
        final String src = main_activity_src();
        final int at = src.indexOf("void handleExternalIntent(");
        assertTrue("handleExternalIntent exists", at > 0);
        final String body = src.substring(at, src.indexOf("\n    }\n", at));
        for (String s : new String[]{"\"bluetooth.CONNECT\"", "\"tasker.MOCK\"", "\"bluetooth.DISCONNECT\"", "extras.getString(\"config\")", "\"ntrip\".equalsIgnoreCase"})
            assertTrue(s + " handled", body.contains(s));
    }
}
