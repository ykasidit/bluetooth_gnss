// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
package com.clearevo.btgnss_pilot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.clearevo.libbluetooth_gnss_service.NativeParser;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * view_logic.state (docs/pilot_spec.md "Data path" 3, amendments A12, A17).
 *
 * The "real parser" tests feed demo_10hz through NativeParser over JNI. JVM setup: the host library
 * rust/target/release/librust_lib_bluetooth_gnss.so must exist (cd rust && cargo build --release) and be on
 * java.library.path (the pilot's Gradle test task sets it, as android/app/build.gradle does); without it every
 * test of this class fails with UnsatisfiedLinkError, which is the missing library, not the code. org.json comes
 * from testImplementation 'org.json:json' (android.jar has stubs only). The parser is one global: the tests of
 * this class reset it and must not run in parallel with another class that feeds it.
 */
public class test_view_logic {
    static List<String> run(long from_ms, long to_ms, view_logic.memo m) {
        NativeParser.reset();
        List<String> out = new ArrayList<>();
        for (long t = from_ms; t < to_ms; t += 100) {
            byte[] b = demo_10hz.epoch(t);
            out.add(view_logic.state(NativeParser.feed_bytes(b, b.length, 0), t, m));
        }
        return out;
    }

    static void no_unknowns(String state) {
        assertFalse("one line", state.contains("\n") || state.contains("\r"));
        assertFalse("unknown is absent, never null: " + state, state.contains("null"));
        assertFalse("never NaN: " + state, state.contains("NaN") || state.contains("Infinity"));
    }

    @Test
    public void the_real_parser_gives_a_fix_every_epoch_for_10_s() throws Exception {
        List<String> states = run(0, 10_000, new view_logic.memo());
        assertEquals(100, states.size());
        for (int i = 0; i < 100; i++) {
            String s = states.get(i);
            assertNotNull("epoch " + i + " gave no state", s);
            no_unknowns(s);
            JSONObject o = new JSONObject(s);
            assertEquals(1, o.getInt("v"));
            assertTrue("DEMO is said in the state", o.getBoolean("demo"));
            assertEquals("t is the now_ms given", i * 100L, o.getLong("t"));
            assertEquals("seq counts states from 1", i + 1, o.getInt("seq"));
            JSONObject fix = o.getJSONObject("fix");
            String[] rmc = nmea_t.of(demo_10hz.epoch(i * 100L), "RMC").get(0);
            assertEquals("this epoch's latitude", nmea_t.deg(rmc[3], rmc[4]), fix.getDouble("lat"), 1e-6);
            assertEquals("this epoch's longitude", nmea_t.deg(rmc[5], rmc[6]), fix.getDouble("lon"), 1e-6);
            String status = fix.getString("status");
            assertFalse("a status word: " + status, status.isEmpty() || status.equals("Invalid") || status.equals("Void"));
        }
    }

    @Test
    public void satellites_arrive_once_a_second_and_are_kept_between() throws Exception {
        List<String> states = run(0, 10_000, new view_logic.memo());
        Set<Long> arrivals = new TreeSet<>();
        JSONObject first = new JSONObject(states.get(0));
        assertEquals("sats and sats_t come together", first.has("sats"), first.has("sats_t"));
        for (int i = 1; i < 100; i++) {
            JSONObject o = new JSONObject(states.get(i));
            assertTrue("state " + (i + 1) + " has the kept list", o.has("sats"));
            JSONArray sats = o.getJSONArray("sats");
            assertEquals("state " + (i + 1), 24, sats.length());
            long sats_t = o.getLong("sats_t"), t = o.getLong("t");
            assertTrue("the list is not from the future", sats_t <= t);
            assertTrue("the list is at most a second and an epoch old: " + (t - sats_t), t - sats_t <= 1100);
            arrivals.add(sats_t);
        }
        assertTrue("a new list about once a second, not once an epoch: " + arrivals, arrivals.size() >= 9 && arrivals.size() <= 11);
    }

    @Test
    public void each_satellite_carries_its_position_level_use_and_signals() throws Exception {
        List<String> states = run(0, 3000, new view_logic.memo());
        JSONObject o = new JSONObject(states.get(states.size() - 1));
        JSONArray sats = o.getJSONArray("sats");
        Set<String> ids = new HashSet<>(), systems = new TreeSet<>();
        int used = 0, l5 = 0;
        for (int i = 0; i < sats.length(); i++) {
            JSONObject s = sats.getJSONObject(i);
            String sys = s.getString("sys");
            int prn = s.getInt("prn");
            assertTrue("each satellite once: " + sys + prn, ids.add(sys + prn));
            systems.add(sys);
            double el = s.getDouble("el"), az = s.getDouble("az"), cn0 = s.getDouble("cn0");
            assertTrue("el " + el, el >= 0 && el <= 90);
            assertTrue("az " + az, az >= 0 && az < 360);
            assertTrue("cn0 " + cn0, cn0 >= 25 && cn0 <= 50);
            if (s.getBoolean("used"))
                used++;
            JSONArray sigs = s.getJSONArray("sigs");
            Set<Integer> sig_ids = new TreeSet<>();
            for (int k = 0; k < sigs.length(); k++) {
                JSONArray pair = sigs.getJSONArray(k);
                assertEquals("[id, cn0]", 2, pair.length());
                assertTrue("signal ids ascending, each once", sig_ids.add(pair.getInt(0)));
                assertTrue("signal cn0 " + pair, pair.getDouble(1) >= 25 && pair.getDouble(1) <= 50);
            }
            switch (sys) {
            case "GP":
                assertTrue("GPS L1 C/A is id 1: " + sig_ids, sig_ids.contains(1));
                assertTrue("GPS ids are 1 and 8: " + sig_ids, Set.of(1, 8).containsAll(sig_ids));
                if (sig_ids.contains(8))
                    l5++;
                break;
            case "GA":
                assertEquals("Galileo E1 is id 7", Set.of(7), sig_ids);
                break;
            default:
                assertEquals(sys + " L1 / B1I is id 1", Set.of(1), sig_ids);
            }
        }
        assertEquals(new TreeSet<>(Set.of("GP", "GL", "GA", "GB")), systems);
        assertTrue("some GPS satellites are on L5", l5 >= 1);
        JSONObject fix = o.getJSONObject("fix");
        assertEquals("fix.used is the receiver's count and the used flags agree", fix.getInt("used"), used);
        assertTrue("some satellites are not used", used >= 4 && used < 24);
        double hdop = fix.getDouble("hdop");
        assertTrue("hdop " + hdop, hdop > 0.0 && hdop < 20.0);
    }

    @Test
    public void a_second_memo_starts_its_own_count() throws Exception {
        view_logic.memo a = new view_logic.memo(), b = new view_logic.memo();
        run(0, 500, a);
        List<String> again = run(0, 300, b);
        assertEquals(3, new JSONObject(again.get(2)).getInt("seq"));
        NativeParser.reset();
        byte[] e = demo_10hz.epoch(500);
        assertEquals("the first memo goes on from 5", 6,
                new JSONObject(view_logic.state(NativeParser.feed_bytes(e, e.length, 0), 500, a)).getInt("seq"));
    }

    @Test
    public void the_same_input_gives_the_same_states() {
        assertEquals(run(0, 2000, new view_logic.memo()), run(0, 2000, new view_logic.memo()));
    }

    /** The 24 h soak crosses midnight: no epoch may be refused there, and the sky must keep arriving. */
    @Test
    public void the_parser_takes_the_demo_across_midnight() throws Exception {
        List<String> states = run(86_390_000L, 86_410_000L, new view_logic.memo());
        for (int i = 0; i < states.size(); i++) {
            assertNotNull("no state " + (86_390_000L + i * 100L) + " ms into the soak", states.get(i));
            assertTrue(new JSONObject(states.get(i)).getJSONObject("fix").has("lat"));
        }
        JSONObject last = new JSONObject(states.get(states.size() - 1));
        assertEquals(24, last.getJSONArray("sats").length());
        assertTrue("the list after midnight is fresh", last.getLong("t") - last.getLong("sats_t") <= 1100);
    }

    /** An hour of soak in one go: every epoch a state, the satellite list never grows. */
    @Test
    public void an_hour_at_10_hz_gives_36000_states_and_a_flat_list() throws Exception {
        view_logic.memo m = new view_logic.memo();
        NativeParser.reset();
        int longest = 0;
        String last = null;
        for (long t = 0; t < 3_600_000L; t += 100) {
            byte[] b = demo_10hz.epoch(t);
            last = view_logic.state(NativeParser.feed_bytes(b, b.length, 0), t, m);
            assertNotNull("t=" + t, last);
            longest = Math.max(longest, last.length());
        }
        JSONObject o = new JSONObject(last);
        assertEquals(36_000, o.getInt("seq"));
        assertEquals(24, o.getJSONArray("sats").length());
        assertTrue("a state stays a small message: " + longest + " chars", longest < 8192);
    }

    // ---- hand-made parser output: no JNI below this line ----

    static String rmc_event(String state_json) {
        return "{\"name\":\"RMC\",\"nmea\":\"$GNRMC,...\",\"state\":" + state_json + ",\"talker\":\"GN\",\"type\":\"nmea\"}";
    }

    static String sat(String sys, int prn) {
        return "{\"sys\":\"" + sys + "\",\"prn\":" + prn + ",\"el\":45.0,\"az\":120.0,\"cn0\":40.0,\"used\":true}";
    }

    static final String FIX = "\"lat\":13.75,\"lon\":100.5,\"status\":\"Autonomous\",\"n_sats_used\":9,\"hdop\":0.8";

    @Test
    public void the_fix_fields_are_renamed_and_nothing_else_leaks() throws Exception {
        String feed = "[" + rmc_event("{" + FIX + ",\"lat_ts\":1766000000000,\"GP_RMC_count\":7,\"alt\":3.5}") + "]";
        JSONObject o = new JSONObject(view_logic.state(feed, 1234, new view_logic.memo()));
        assertEquals(Set.of("v", "demo", "t", "seq", "fix"), nmea_t.keys(o));
        assertEquals(1234, o.getLong("t"));
        assertEquals(1, o.getInt("seq"));
        JSONObject fix = o.getJSONObject("fix");
        assertEquals(Set.of("lat", "lon", "status", "used", "hdop"), nmea_t.keys(fix));
        assertEquals(13.75, fix.getDouble("lat"), 0);
        assertEquals(100.5, fix.getDouble("lon"), 0);
        assertEquals("Autonomous", fix.getString("status"));
        assertEquals(9, fix.getInt("used"));
        assertEquals(0.8, fix.getDouble("hdop"), 1e-12);
    }

    @Test
    public void unknown_values_are_absent_never_0_or_null() throws Exception {
        String feed = "[" + rmc_event("{\"lat\":13.75,\"lon\":100.5,\"status\":\"Autonomous\",\"n_sats_used\":null,\"hdop\":null}") + "]";
        String s = view_logic.state(feed, 0, new view_logic.memo());
        no_unknowns(s);
        JSONObject fix = new JSONObject(s).getJSONObject("fix");
        assertEquals(Set.of("lat", "lon", "status"), nmea_t.keys(fix));

        feed = "[" + rmc_event("{\"lat\":null,\"lon\":null,\"status\":\"Invalid\"}") + "]";
        s = view_logic.state(feed, 0, new view_logic.memo());
        assertNotNull("an RMC state without a position is still a state", s);
        no_unknowns(s);
        assertEquals(Set.of("status"), nmea_t.keys(new JSONObject(s).getJSONObject("fix")));

        feed = "[" + rmc_event("{\"lat\":\"13.75\",\"lon\":true,\"status\":5,\"n_sats_used\":\"9\",\"hdop\":[1]}") + "]";
        s = view_logic.state(feed, 0, new view_logic.memo());
        no_unknowns(s);
        assertEquals("a value of the wrong type is unknown", 0, new JSONObject(s).getJSONObject("fix").length());

        feed = "[" + rmc_event("{\"lat\":13.75,\"lon\":100.5,\"status\":\"Autonomous\",\"n_sats_used\":0,\"hdop\":0.8}") + "]";
        assertEquals("a real 0 from the receiver is a value", 0,
                new JSONObject(view_logic.state(feed, 0, new view_logic.memo())).getJSONObject("fix").getInt("used"));
    }

    @Test
    public void no_rmc_state_is_no_view_state_and_seq_does_not_move() throws Exception {
        view_logic.memo m = new view_logic.memo();
        String gga = "{\"name\":\"GGA\",\"nmea\":\"$GNGGA,...\",\"talker\":\"GN\",\"type\":\"nmea\"}";
        for (String feed : new String[] { null, "", " ", "[]", "{}", "null", "not json", "[1,2", "[null,5,\"x\",[]]",
                "[" + gga + "]", "[{\"name\":\"RMC\"}]", "[{\"name\":\"RMC\",\"state\":null}]",
                "[{\"name\":\"RMC\",\"state\":\"x\"}]", "[{\"name\":\"GGA\",\"state\":{" + FIX + "}}]", "\u0000\u00ff", "[" })
            assertNull("feed " + feed, view_logic.state(feed, 5, m));
        JSONObject o = new JSONObject(view_logic.state("[" + rmc_event("{" + FIX + "}") + "]", 6, m));
        assertEquals("refused feeds did not count", 1, o.getInt("seq"));
    }

    @Test
    public void a_null_memo_is_refused_loudly() {
        try {
            view_logic.state("[" + rmc_event("{" + FIX + "}") + "]", 0, null);
            org.junit.Assert.fail("returned");
        } catch (NullPointerException | IllegalArgumentException expected) {
            // a caller's bug, not data
        }
    }

    @Test
    public void the_rmc_state_is_found_among_other_events_and_the_last_one_wins() throws Exception {
        view_logic.memo m = new view_logic.memo();
        String gga = "{\"name\":\"GGA\",\"nmea\":\"$GNGGA,...\",\"talker\":\"GN\",\"type\":\"nmea\"}";
        String a = rmc_event("{\"lat\":1.0,\"lon\":2.0,\"status\":\"Autonomous\"}");
        String b = rmc_event("{\"lat\":3.0,\"lon\":4.0,\"status\":\"Autonomous\"}");
        JSONObject o = new JSONObject(view_logic.state("[" + gga + "," + a + "," + gga + "," + b + "," + gga + "]", 0, m));
        assertEquals("two epochs in one read: the newest position", 3.0, o.getJSONObject("fix").getDouble("lat"), 0);
        assertEquals("one state, one count", 1, o.getInt("seq"));
    }

    @Test
    public void the_list_is_kept_until_a_new_one_comes_and_says_when_it_came() throws Exception {
        view_logic.memo m = new view_logic.memo();
        String no_sats = "[" + rmc_event("{" + FIX + "}") + "]";
        JSONObject o = new JSONObject(view_logic.state(no_sats, 100, m));
        assertFalse("nothing to keep yet", o.has("sats") || o.has("sats_t"));

        String with = "[" + rmc_event("{" + FIX + ",\"sats\":[" + sat("GP", 5) + "," + sat("GA", 11) + "],\"sats_keys_v\":2}") + "]";
        o = new JSONObject(view_logic.state(with, 200, m));
        assertEquals(2, o.getJSONArray("sats").length());
        assertEquals(200, o.getLong("sats_t"));

        o = new JSONObject(view_logic.state(no_sats, 300, m));
        assertEquals("kept between lists", 2, o.getJSONArray("sats").length());
        assertEquals("and still dated by its arrival", 200, o.getLong("sats_t"));
        assertEquals(3, o.getInt("seq"));

        o = new JSONObject(view_logic.state(no_sats, 60_000, m));
        assertEquals("the page decides when a list is old, from sats_t", 200, o.getLong("sats_t"));

        String one = "[" + rmc_event("{" + FIX + ",\"sats\":[" + sat("GL", 70) + "]}") + "]";
        o = new JSONObject(view_logic.state(one, 61_000, m));
        assertEquals("replaced, not merged", 1, o.getJSONArray("sats").length());
        assertEquals("GL", o.getJSONArray("sats").getJSONObject(0).getString("sys"));
        assertEquals(61_000, o.getLong("sats_t"));

        String none = "[" + rmc_event("{" + FIX + ",\"sats\":[]}") + "]";
        o = new JSONObject(view_logic.state(none, 62_000, m));
        assertEquals("an empty list from the receiver is a list: the sky is empty now", 0, o.getJSONArray("sats").length());
        assertEquals(62_000, o.getLong("sats_t"));

        String bad = "[" + rmc_event("{" + FIX + ",\"sats\":\"x\"}") + "]";
        o = new JSONObject(view_logic.state(with, 63_000, m));
        o = new JSONObject(view_logic.state(bad, 64_000, m));
        assertEquals("sats that is no list changes nothing", 2, o.getJSONArray("sats").length());
        assertEquals(63_000, o.getLong("sats_t"));
    }

    @Test
    public void a_satellite_keeps_only_what_the_receiver_sent() throws Exception {
        String sats = "[{\"sys\":\"GP\",\"prn\":5,\"el\":62.0,\"az\":45.0,\"cn0\":44.0,\"used\":true,\"sigs\":[[1,42.0],[8,38.5]]},"
                + "{\"sys\":\"GA\",\"prn\":11,\"used\":false},"
                + "{\"sys\":\"GB\",\"prn\":7,\"el\":null,\"az\":\"x\",\"cn0\":30.0,\"used\":false,\"extra\":1},"
                + "{\"prn\":3,\"el\":10.0},{\"sys\":\"GP\"},{\"sys\":5,\"prn\":4},{\"sys\":\"GP\",\"prn\":\"x\"},null,7,\"s\",[]]";
        String s = view_logic.state("[" + rmc_event("{" + FIX + ",\"sats\":" + sats + "}") + "]", 0, new view_logic.memo());
        no_unknowns(s);
        JSONArray out = new JSONObject(s).getJSONArray("sats");
        assertEquals("entries without sys or prn, and things that are no entry, are skipped", 3, out.length());
        JSONObject a = out.getJSONObject(0);
        assertEquals(Set.of("sys", "prn", "el", "az", "cn0", "used", "sigs"), nmea_t.keys(a));
        assertEquals("[[1,42],[8,38.5]]", a.getJSONArray("sigs").toString().replace(".0", ""));
        assertEquals("no position, no level: only what is known", Set.of("sys", "prn", "used"), nmea_t.keys(out.getJSONObject(1)));
        assertEquals("a null or wrong-typed field is absent, unknown keys are not copied",
                Set.of("sys", "prn", "cn0", "used"), nmea_t.keys(out.getJSONObject(2)));
    }

    @Test
    public void at_most_128_satellites_the_first_ones() throws Exception {
        assertEquals(128, view_logic.SATS_MAX);
        StringBuilder sats = new StringBuilder("[");
        for (int i = 1; i <= 300; i++)
            sats.append(i > 1 ? "," : "").append(sat("GP", i));
        sats.append("]");
        view_logic.memo m = new view_logic.memo();
        JSONObject o = new JSONObject(view_logic.state("[" + rmc_event("{" + FIX + ",\"sats\":" + sats + "}") + "]", 0, m));
        JSONArray out = o.getJSONArray("sats");
        assertEquals(128, out.length());
        assertEquals(1, out.getJSONObject(0).getInt("prn"));
        assertEquals(128, out.getJSONObject(127).getInt("prn"));
        o = new JSONObject(view_logic.state("[" + rmc_event("{" + FIX + "}") + "]", 100, m));
        assertEquals("the kept list is capped too", 128, o.getJSONArray("sats").length());
    }

    @Test
    public void text_from_the_receiver_cannot_break_the_json() throws Exception {
        String feed = "[" + rmc_event("{\"lat\":1.0,\"lon\":2.0,\"status\":\"a\\\"b\\\\c\\n</script>\\u2028\"}") + "]";
        String s = view_logic.state(feed, 0, new view_logic.memo());
        assertFalse(s.contains("\n"));
        assertEquals("a\"b\\c\n</script>\u2028", new JSONObject(s).getJSONObject("fix").getString("status"));
    }
}
