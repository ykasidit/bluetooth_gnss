package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.clearevo.bluetooth_gnss.Util;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Ignore;
import org.junit.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/*
 * batray_merge phase 0, review gap: the connect args between the UI and the service. Today Dart builds them
 * (connect() / settingsConnectArgs, pinned in test/golden/connect_args.txt by test/bm_connect_args_test.dart);
 * the Java shell of phase 4 builds them instead. Here the service side of that contract runs on the JVM:
 *  - every scenario's args, with the types the method channel delivers, are taken by the service's arg
 *    readers without an exception;
 *  - the same args through last_connect_dev.json (Gson: every number comes back a Double) start the SAME
 *    session: a boot / Tasker / tile start equals the Connect tap;
 *  - a last_connect_dev.json written by 2.1.5 is still taken (boot start after the update, app not opened);
 *  - Tasker's bluetooth.CONNECT: saved args + the README's config JSON, executed (Util.apply_connect_overrides).
 * Ceiling: session() repeats onStartCommand's reading order by hand (the real one opens a Bluetooth link);
 * a reader added to onStartCommand joins it.
 */
public class test_bm_connect_args {

    static List<String> golden_lines() throws Exception {
        File f = new File("../../test/golden/connect_args.txt"); // the test JVM runs in android/app
        if (!f.isFile())
            f = new File("../test/golden/connect_args.txt");
        return Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
    }

    /** scenario -> the args of `what` ("connect" / "settings_args"), typed as StandardMessageCodec hands them to Java. */
    static Map<String, HashMap<String, Object>> golden_args(String what) throws Exception {
        final Map<String, HashMap<String, Object>> out = new LinkedHashMap<>();
        HashMap<String, Object> cur = null;
        for (String line : golden_lines()) {
            if (line.startsWith("## ")) {
                cur = new HashMap<>();
                out.put(line.substring(3), cur);
                continue;
            }
            final String[] c = line.split(" \\| ", 4);
            if (c.length < 4 || !c[0].equals(what))
                continue;
            final Object v = new JSONArray("[" + c[3] + "]").get(0);
            switch (c[2]) {
                case "bool":
                    cur.put(c[1], (Boolean) v);
                    break;
                case "int":
                    cur.put(c[1], ((Number) v).intValue()); // a Dart int under 2^31 arrives as Integer
                    break;
                case "double":
                    cur.put(c[1], ((Number) v).doubleValue());
                    break;
                case "String":
                    cur.put(c[1], (String) v);
                    break;
                default:
                    throw new AssertionError(c[1] + ": type " + c[2] + " - the channel has no such arg today");
            }
        }
        return out;
    }

    // ---- what a session is made of, as text

    static void dump(StringBuilder b, String name, Object o, int depth) throws Exception {
        if (o == null || o instanceof Number || o instanceof Boolean || o instanceof String || o instanceof Character || o.getClass().isEnum()) {
            b.append(name).append('=').append(o).append('\n');
            return;
        }
        if (o.getClass().isArray()) {
            for (int i = 0; i < java.lang.reflect.Array.getLength(o); i++)
                dump(b, name + "[" + i + "]", java.lang.reflect.Array.get(o, i), depth + 1);
            return;
        }
        if (o instanceof java.util.Collection) {
            int i = 0;
            for (Object x : (java.util.Collection<?>) o)
                dump(b, name + "[" + i++ + "]", x, depth + 1);
            return;
        }
        if (depth > 4 || !o.getClass().getName().startsWith("com.clearevo.")) {
            b.append(name).append("=<").append(o.getClass().getSimpleName()).append(">\n");
            return;
        }
        for (Field f : o.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic())
                continue;
            f.setAccessible(true);
            dump(b, name + "." + f.getName(), f.get(o), depth + 1);
        }
    }

    static final String[] SVC_FIELDS = {"m_reconnect_secs", "m_reconnect_max", "m_open_app", "m_started_by_boot", "m_demo_mock", "m_gsv_ask_on",
            "m_gsv_off", "m_bt_le", "m_bt_scan_name", "m_rec_interval_s", "m_rec_min_kmh", "m_rec_max_file_mb", "m_rec_space_mb", "m_rec_formats",
            "m_rec_rtcm", "m_rec_gate"};

    /** The session these args start, read as onStartCommand reads them (same order, same casts). */
    static String session(HashMap<String, Object> a) throws Exception {
        final test_review_ux7.svc7 svc = test_review_ux8.svc(test_review_ux7.svc7.class, bluetooth_gnss_service.SOURCE_BT);
        final StringBuilder b = new StringBuilder();
        b.append("source=").append(bluetooth_gnss_service.parse_source(a.get(bluetooth_gnss_service.BT_ARG_SOURCE))).append('\n');
        b.append("bdaddr=").append(bluetooth_gnss_service.normalize_bdaddr((String) a.get(bluetooth_gnss_service.BT_ARG_BDADDR))).append('\n');
        b.append("secure=").append(bluetooth_gnss_service.arg_bool(a, bluetooth_gnss_service.BT_ARG_SECURE, true)).append('\n');
        b.append("reconnect=").append(bluetooth_gnss_service.arg_bool(a, bluetooth_gnss_service.BT_ARG_RECONNECT, false)).append('\n');
        svc.reach_args(a);
        svc.rec_args(a);
        for (String f : SVC_FIELDS) {
            final Field fld = bluetooth_gnss_service.class.getDeclaredField(f);
            fld.setAccessible(true);
            dump(b, f, fld.get(svc), 0);
        }
        dump(b, "nmea_out", nmea_out_rules.from_args(a), 0);
        dump(b, "udp_bt", out_udp_bt_rules.from_args(a), 0);
        dump(b, "ntrip_server", ntrip_server_rules.from_args(a), 0);
        dump(b, "alarm", alarm_rules.from_args(a), 0);
        b.append("log_uri=").append((String) a.get(bluetooth_gnss_service.BT_ARG_LOG_BT_RX_URI)).append('\n');
        b.append("disable_ntrip=").append(bluetooth_gnss_service.arg_bool(a, bluetooth_gnss_service.NTRIP_ARG_DISABLE, false)).append('\n');
        double cep = Double.NaN;
        try {
            cep = Double.parseDouble((String) a.get(bluetooth_gnss_service.BT_ARG_DEVICE_CEP));
        } catch (Exception e) { // as the service: a missing or non-text CEP keeps the default
        }
        b.append("device_cep=").append(cep).append('\n');
        // setLiveArgs
        b.append("use_system_time=").append(bluetooth_gnss_service.arg_bool(a, bluetooth_gnss_service.BT_ARG_MOCK_USE_SYSTEM_TIMESTAMP, true)).append('\n');
        for (String k : new String[]{bluetooth_gnss_service.BT_ARG_MOCK_TIMESTAMP_OFFSET_SECS, bluetooth_gnss_service.BT_ARG_MOCK_LAT_OFFSET_METERS,
                bluetooth_gnss_service.BT_ARG_MOCK_LON_OFFSET_METERS, bluetooth_gnss_service.BT_ARG_MOCK_ALT_OFFSET_METERS})
            b.append(k).append('=').append(bluetooth_gnss_service.arg_double(a, k, 0)).append('\n');
        dump(b, "mock", mock_opts.from_args(a), 0);
        dump(b, "datum", datum.from_args(a), 0);
        // connect()
        dump(b, "ntrip", ntrip_cfg.from_args(a), 0);
        dump(b, "radio", usb_radio.from_args(a), 0);
        return b.toString();
    }

    static String line(String session, String name) {
        for (String l : session.split("\n"))
            if (l.startsWith(name + "="))
                return l.substring(name.length() + 1);
        return "<absent: " + name + ">";
    }

    static test_review_log13.dirs_context ctx(String name) throws Exception {
        final test_review_log13.dirs_context c = (test_review_log13.dirs_context) test_review_round1.alloc(test_review_log13.dirs_context.class);
        c.files = Files.createTempDirectory(name).toFile();
        return c;
    }

    static HashMap<String, Object> through_the_file(String name, HashMap<String, Object> args) throws Exception {
        final test_review_log13.dirs_context c = ctx(name);
        Util.save_connect_args(c, args);
        return Util.load_last_connect_args(c);
    }

    // ---- tests

    @Test
    public void bm_a1_the_service_takes_what_the_ui_sends_in_every_scenario() throws Exception {
        final Map<String, HashMap<String, Object>> all = golden_args("connect");
        assertEquals("[fresh, upgrade_215_plain, upgrade_215, current]", all.keySet().toString());
        for (Map.Entry<String, HashMap<String, Object>> e : all.entrySet()) {
            final HashMap<String, Object> a = e.getValue();
            assertTrue(e.getKey() + ": the args were read: " + a.size(), a.size() > 90);
            // the service casts these three to String: another type is "Could not read the connect settings"
            for (String k : new String[]{"bdaddr", "log_bt_rx_log_uri", "device_cep"})
                assertTrue(e.getKey() + " " + k + " is text", a.get(k) instanceof String);
            final String s = session(a);
            assertEquals(e.getKey(), "bt", line(s, "source"));
            assertEquals(e.getKey(), "00:11:22:33:44:55", line(s, "bdaddr"));
        }
    }

    @Test
    public void bm_a2_a_start_from_the_saved_file_is_the_same_session_as_the_connect_tap() throws Exception {
        for (Map.Entry<String, HashMap<String, Object>> e : golden_args("connect").entrySet()) {
            final HashMap<String, Object> saved = through_the_file("bm_a2_" + e.getKey(), e.getValue());
            assertEquals(e.getKey() + ": every arg is in the file", e.getValue().keySet(), saved.keySet());
            assertEquals(e.getKey() + ": boot / Tasker / tile start (args from last_connect_dev.json) against the Connect tap",
                    session(e.getValue()), session(saved));
        }
    }

    /** Settings pushed between two Connect taps ("settings_args") end in the session a Connect tap would start. */
    @Test
    public void bm_a3_settings_args_carry_the_values_connect_sends() throws Exception {
        final Map<String, HashMap<String, Object>> c = golden_args("connect"), s = golden_args("settings_args");
        for (String sc : c.keySet()) {
            final HashMap<String, Object> merged = new HashMap<>(c.get(sc));
            assertTrue(sc + ": settings_args read", s.get(sc).size() > 60);
            merged.putAll(s.get(sc));
            merged.remove("corr_src"); // "ntrip" said so a saved radio does not stay (R12); connect() leaves it out
            merged.remove("demo_mock"); // false; connect() sends it only inside reachArgs
            final HashMap<String, Object> plain = new HashMap<>(c.get(sc));
            plain.remove("demo_mock");
            assertEquals(sc, session(plain), session(merged));
        }
    }

    @Test
    public void bm_a4_an_install_upgraded_from_2_1_5_starts_the_session_it_had() throws Exception {
        final String s = session(golden_args("connect").get("upgrade_215"));
        assertEquals("false", line(s, "secure"));
        assertEquals("true", line(s, "reconnect"));
        assertEquals("false", line(s, "disable_ntrip"));
        assertEquals("caster.example.org", line(s, "ntrip.host"));
        assertEquals("2101", line(s, "ntrip.port"));
        assertEquals("NEAR & FAR", line(s, "ntrip.mount"));
        assertEquals("user@example.org", line(s, "ntrip.user"));
        assertEquals("p<a>s\"s", line(s, "ntrip.pass"));
        assertEquals("a stream set up before stays on NTRIP 1.0, what 2.1.5 sent", "" + ntrip_cfg.V1, line(s, "ntrip.version"));
        assertEquals("1.5", line(s, "mock_lat_offset_meters"));
        assertEquals("-18.0", line(s, "mock_timestamp_offset_secs"));
        assertEquals("true", line(s, "use_system_time"));
        assertEquals("true", line(s, "mock.send"));
        assertEquals("the reconnect rhythm 2.1.5 had no setting for", "15", line(s, "m_reconnect_secs"));
        // the plain upgrade: 2.1.5 wrote its default caster host into the store; no stream = corrections off
        final String plain = session(golden_args("connect").get("upgrade_215_plain"));
        assertEquals("true", line(plain, "disable_ntrip"));
        assertEquals("true", line(plain, "secure"));
        assertEquals("false", line(plain, "reconnect"));
    }

    /** What 2.1.5's Connect tap saved (git show v2.1.5:lib/connect.dart; Gson leaves a null value out). */
    static final String SAVED_215 = "{\"ntrip_mountpoint\":\"NEAR\",\"secure\":true,\"autostart\":true,\"ntrip_pass\":\"pass\",\"ble_gap_scan_mode\":false,"
            + "\"reconnect\":true,\"log_bt_rx_log_uri\":\"\",\"mock_timestamp_use_system_time\":true,\"mock_timestamp_offset_secs\":0.0,"
            + "\"mock_lat_offset_meters\":1.5,\"mock_lon_offset_meters\":0.0,\"mock_alt_offset_meters\":0.0,\"bdaddr\":\"00:11:22:33:44:55\","
            + "\"ntrip_host\":\"caster.example.org\",\"ntrip_port\":\"2101\",\"ntrip_user\":\"user\",\"disable_ntrip\":false}";

    @Test
    public void bm_a5_a_saved_file_written_by_2_1_5_still_starts_at_boot() throws Exception {
        final test_review_log13.dirs_context c = ctx("bm_a5");
        Files.write(new File(c.files, Util.LAST_CONN_FILE_NAME).toPath(), SAVED_215.getBytes(StandardCharsets.UTF_8));
        assertEquals("the file name Autostart, Tasker, tile and widget read", "last_connect_dev.json", Util.LAST_CONN_FILE_NAME);
        final HashMap<String, Object> a = Util.load_last_connect_args(c);
        assertEquals("Autostart unboxes this: (boolean) args.get(\"autostart\")", Boolean.TRUE, a.get("autostart"));
        final String s = session(a);
        assertEquals("bt", line(s, "source"));
        assertEquals("00:11:22:33:44:55", line(s, "bdaddr"));
        assertEquals("true", line(s, "reconnect"));
        assertEquals("15", line(s, "m_reconnect_secs"));
        assertEquals("false", line(s, "disable_ntrip"));
        assertEquals("caster.example.org", line(s, "ntrip.host"));
        assertEquals("NEAR", line(s, "ntrip.mount"));
        assertEquals("1.5", line(s, "mock_lat_offset_meters"));
        assertEquals("sending is on when the file has no such key", "true", line(s, "mock.send"));
        assertEquals("recording off: the file has an empty folder", "", line(s, "log_uri"));
    }

    // ---- Tasker: bluetooth.CONNECT with a config extra, as MainActivity.handleExternalIntent and
    // StartConnectionReceiver do it: load the saved args, apply the config, start

    /** README "json string in Extra field", %bt_address filled in. */
    static final String README_CONFIG = "{\"bdaddr\": \"aa:bb:cc:dd:ee:ff\", \"secure\": false, \"reconnect\": true, \"log_bt_rx\": true, \"disable_ntrip\": true,"
            + " \"extra\": {\"ntrip_user\": \"taskeruser\", \"ntrip_mountpoint\": \"taskermount\", \"ntrip_host\": \"taskerhost\", \"ntrip_port\": \"2000\","
            + " \"ntrip_pass\": \"taskerpass\"}}";

    static HashMap<String, Object> tasker(String scenario, String config) throws Exception {
        final HashMap<String, Object> a = through_the_file("bm_tasker_" + scenario, golden_args("connect").get(scenario));
        Util.apply_connect_overrides(a, new JSONObject(config));
        bluetooth_gnss_service.start_mark(a);
        return a;
    }

    @Test
    public void bm_a6_tasker_connect_with_the_readme_config_starts_the_session_it_describes() throws Exception {
        final HashMap<String, Object> a = tasker("current", README_CONFIG);
        final String s = session(a);
        assertEquals("Android wants upper case", "AA:BB:CC:DD:EE:FF", line(s, "bdaddr"));
        assertEquals("false", line(s, "secure"));
        assertEquals("true", line(s, "reconnect"));
        assertEquals("true", line(s, "disable_ntrip"));
        assertEquals("taskerhost", line(s, "ntrip.host"));
        assertEquals("2000", line(s, "ntrip.port"));
        assertEquals("taskermount", line(s, "ntrip.mount"));
        assertEquals("taskeruser", line(s, "ntrip.user"));
        assertEquals("taskerpass", line(s, "ntrip.pass"));
        // what the config did not name stays as saved
        assertEquals("30", line(s, "m_reconnect_secs"));
        assertEquals("-2.25", line(s, "mock_alt_offset_meters"));
        assertEquals("true", line(s, "alarm.link"));
        assertFalse("a start marked now is not cancelled", bluetooth_gnss_service.start_cancelled(a));
    }

    @Test
    public void bm_a6_tasker_bdaddr_only_and_a_config_that_does_not_parse() throws Exception {
        final String saved = session(through_the_file("bm_a6_saved", golden_args("connect").get("current")));
        final String s = session(tasker("current", "{bdaddr:\"00:1B:C1:07:AA:01\"}")); // README: keys without quotes
        assertEquals("00:1B:C1:07:AA:01", line(s, "bdaddr"));
        assertEquals("only the receiver changed", saved.replace("bdaddr=00:11:22:33:44:55", "bdaddr=00:1B:C1:07:AA:01"), s);
        // "config: {...}" pasted with its label, as the README shows it: both callers catch and connect with the saved args
        try {
            new JSONObject("config: {bdaddr:\"x\"}");
            org.junit.Assert.fail("premise: that text is not JSON");
        } catch (org.json.JSONException expected) {
        }
    }

    @Test
    public void bm_a6_tasker_disconnect_cancels_a_start_marked_before_it() throws Exception {
        final HashMap<String, Object> a = tasker("current", "{}");
        assertFalse(bluetooth_gnss_service.start_cancelled(a));
        bluetooth_gnss_service.user_stop(); // bluetooth.DISCONNECT
        assertTrue("CONNECT then DISCONNECT before the service took the start: not started", bluetooth_gnss_service.start_cancelled(a));
        assertFalse("the next CONNECT starts", bluetooth_gnss_service.start_cancelled(tasker("current", "{}")));
        // a boot / broadcast start carries no mark and is never cancelled
        assertFalse(bluetooth_gnss_service.start_cancelled(through_the_file("bm_a6_boot", golden_args("connect").get("current"))));
    }

    // REAL GAP, kept as a test: the README's config example has "log_bt_rx": true, but no reader takes that
    // key (BT_CONNECT_ARGS has log_bt_rx_log_uri only; the same in v2.1.5's StartConnectionReceiver), so a
    // Tasker config cannot turn recording on as the README shows.
    @Ignore("README promises config key log_bt_rx; apply_connect_overrides has never read it (also not in 2.1.5): fix the README or the reader")
    @Test
    public void bm_a7_every_key_of_the_readme_config_changes_the_start() throws Exception {
        final HashMap<String, Object> a = through_the_file("bm_a7", golden_args("connect").get("fresh"));
        final String before = line(session(a), "log_uri");
        Util.apply_connect_overrides(a, new JSONObject(README_CONFIG));
        assertFalse("log_bt_rx: true in the config and recording is as before (\"" + before + "\")", line(session(a), "log_uri").equals(before));
    }
}
