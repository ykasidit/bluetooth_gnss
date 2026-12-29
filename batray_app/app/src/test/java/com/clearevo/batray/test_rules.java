package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/** Alerts, the saved settings, the day files, and what goes to the relay. */
public class test_rules {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    static alert_logic.sample s(double soc, double a, long age) {
        return new alert_logic.sample(soc, a, 0.01, 0, age);
    }

    static List<String> run(alert_logic.state st, alert_logic.sample s, long from, long to, double hour) {
        final List<String> o = new ArrayList<>();
        for (long t = from; t < to; t += 5)
            for (final alert_logic.event e : alert_logic.tick(st, "p0", "Bank", s, t, hour, List.of()))
                o.add((e.over ? "-" : "+") + e.rule);
        return o;
    }

    @Test
    public void low_battery_alerts_after_its_hold_repeats_and_ends_once() {
        final alert_logic.state st = new alert_logic.state();
        assertEquals(List.of(), run(st, s(39, -5, 1), 0, 300, 20));
        assertEquals(List.of("+soc_low"), run(st, s(39, -5, 1), 300, 400, 20));
        assertEquals(List.of("+soc_low"), run(st, s(39, -5, 1), 400, 2200, 20));
        assertEquals(List.of("-soc_low"), run(st, s(60, 5, 1), 2200, 2400, 20));
        assertEquals(List.of(), run(st, s(60, 5, 1), 2400, 9000, 20));
    }

    @Test
    public void silence_speaks_for_itself_and_an_old_reading_judges_nothing_else() {
        final alert_logic.state st = new alert_logic.state();
        assertEquals("no low battery from an old reading", List.of("+silent"), run(st, s(10, -5, 400), 0, 1000, 12));
        assertEquals(List.of("-silent"), run(st, s(80, 5, 1), 1000, 1100, 12));
    }

    @Test
    public void not_charging_is_told_in_daylight_only_and_not_when_full() {
        assertEquals(List.of("+no_charge"), run(new alert_logic.state(), s(60, 0, 1), 0, 1900, 10));
        assertEquals(List.of(), run(new alert_logic.state(), s(60, 0, 1), 0, 1900, 20));
        assertEquals(List.of(), run(new alert_logic.state(), s(97, 0, 1), 0, 1900, 10));
        assertEquals(List.of(), run(new alert_logic.state(), s(60, 5, 1), 0, 1900, 10));
    }

    @Test
    public void a_bms_fault_alerts_but_full_and_the_password_reminder_do_not() {
        final alert_logic.sample full = new alert_logic.sample(100, 0, 0, 1L << 4 | 1L << 19, 1), hot = new alert_logic.sample(80, 5, 0, 1L << 1, 1);
        assertEquals(List.of(), run(new alert_logic.state(), full, 0, 600, 20));
        assertEquals(List.of("+bms_alarm"), run(new alert_logic.state(), hot, 0, 600, 20));
        assertEquals("BMS alarm: MOSFET too hot", alert_logic.tick(seen(hot), "p0", "Bank", hot, 20, 20, List.of()).get(0).text);
    }

    private static alert_logic.state seen(alert_logic.sample s) {
        final alert_logic.state st = new alert_logic.state();
        alert_logic.tick(st, "p0", "Bank", s, 0, 20, List.of());
        return st;
    }

    @Test
    public void a_rule_switched_off_is_silent_and_an_unknown_value_never_alerts() {
        final alert_logic.state st = new alert_logic.state();
        assertTrue(alert_logic.tick(st, "p0", "B", s(5, 0, 9999), 0, 12, List.of("silent")).isEmpty());
        assertEquals(List.of(), run(new alert_logic.state(), alert_logic.sample_of(null, 10), 0, 1000, 12));
    }

    @Test
    public void the_phone_off_its_charger_is_told_once() {
        assertTrue(alert_logic.phone(80, true, 80, false).contains("off its charger"));
        assertNull(alert_logic.phone(80, false, 79, false));
        assertTrue(alert_logic.phone(21, false, 20, false).contains("low"));
        assertNull(alert_logic.phone(20, false, 19, false));
        assertNull(alert_logic.phone(15, true, 15, true));
    }

    @Test
    public void batteries_are_saved_whole_with_the_lowest_free_number() throws Exception {
        final File d = tmp.getRoot();
        assertTrue(store.update(d, (s) -> {
            assertTrue(store.add_pack(s, " NMC ", "AA:BB:CC:00:00:01"));
            assertTrue(store.add_pack(s, "", "AA:BB:CC:00:00:02"));
            assertFalse("twice", store.add_pack(s, "x", "AA:BB:CC:00:00:01"));
            assertFalse("not an address", store.add_pack(s, "x", "hello"));
        }));
        assertTrue(store.update(d, (s) -> store.remove_pack(s, 0)));
        assertTrue(store.update(d, (s) -> store.add_pack(s, "LFP", "AA:BB:CC:00:00:03")));
        final JSONArray a = store.packs(store.load(d));
        assertEquals("ids are used once, slots again", "1 1, 2 0", a.getJSONObject(0).getInt("id") + " " + a.getJSONObject(0).getInt("slot") + ", " + a.getJSONObject(1).getInt("id") + " " + a.getJSONObject(1).getInt("slot"));
        assertEquals("Battery 2", a.getJSONObject(0).getString("name"));
        Files.write(new File(d, store.FILE).toPath(), "{cut".getBytes(StandardCharsets.UTF_8));
        assertEquals("a damaged file: the copy before it", 1, store.packs(store.load(d)).length());
    }

    static JSONObject reading(double soc, double v, double low) throws Exception {
        return new JSONObject().put("soc", soc).put("packV", v).put("current", -10.0).put("cellMin", low).put("cellMax", 3.8).put("cellDelta", 0.1)
                .put("cells", new JSONArray().put(new JSONObject().put("n", 1).put("v", 3.7)));
    }

    @Test
    public void a_day_of_readings_makes_a_day_of_chart() throws Exception {
        final File d = tmp.getRoot();
        final long end = 1_798_502_400_000L + 7 * 3600_000L; // across midnight UTC
        StringBuilder b = new StringBuilder();
        String day = "";
        for (long t = end - 30 * 3600_000L; t < end; t += 10_000) {
            if (!day_log.day(t).equals(day) && b.length() > 0) {
                day_log.append(d, b.toString(), t - 10_000);
                b = new StringBuilder();
            }
            day = day_log.day(t);
            b.append(day_log.row("A, \"x\"", reading(50, 52, t == end - 3600_000L ? 3.1 : 3.6), t));
            b.append(day_log.row("other", reading(9, 9, 1), t));
        }
        day_log.append(d, b.toString(), end - 10_000);
        assertTrue(day_log.days(d).size() >= 2);
        Files.write(day_log.days(d).get(1).toPath(), "2026-12-29T0".getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND); // a power loss
        final JSONObject h = day_log.history(d, "A, \"x\"", 24, end);
        for (int i = 0; i < day_log.BUCKETS; i++)
            assertEquals("step " + i, 50.0, h.getJSONArray("soc").getDouble(i), 0);
        double low = 9;
        for (int i = 0; i < day_log.BUCKETS; i++)
            low = Math.min(low, h.getJSONArray("low").getDouble(i));
        assertEquals("a dip of one reading is in the chart", 3.1, low, 0);
        final JSONObject none = day_log.history(d, "nobody", 24, end);
        assertTrue(none.getJSONArray("soc").isNull(0));
    }

    @Test
    public void unknown_values_are_empty_not_zero() throws Exception {
        final String r = day_log.row("B", new JSONObject().put("soc", JSONObject.NULL), 0);
        assertTrue(r, r.startsWith("1970-01-01T00:00:00Z,B,,,,,"));
        assertEquals(18, r.split(",", -1).length);
    }

    static relay_logic.pack pack(long at) {
        return new relay_logic.pack(0, 0, "NMC", true, "{\"soc\":55,\"packV\":51.8,\"current\":-10}", "{\"model\":\"JK\"}", null, at, 1, 2);
    }

    static final relay_logic.phone PH = new relay_logic.phone(80, true, 60, "0.1", "Android 12", true);

    static List<String> kinds(List<relay_logic.out> l) {
        final List<String> o = new ArrayList<>();
        for (final relay_logic.out x : l)
            o.add(x.slot);
        return o;
    }

    @Test
    public void the_relay_gets_what_the_page_reads() throws Exception {
        final relay_logic.sent s = new relay_logic.sent();
        final long w = 1_800_000_000_000L;
        final List<relay_logic.out> first = relay_logic.due(s, List.of(pack(w)), PH, "Sea hut", 0, 0, w);
        assertEquals(List.of("hello", "packs", "status", "info0", "data0"), kinds(first));
        assertEquals("Sea hut", new JSONObject(first.get(0).value).getString("channel"));
        final JSONObject p = new JSONArray(first.get(1).value).getJSONObject(0);
        assertEquals(first.get(4).id, p.getString("id"));
        assertTrue(p.getBoolean("connected"));
        assertEquals("online", new JSONObject(first.get(2).value).getString("why"));
        assertEquals("the same reading is sent once", List.of(), kinds(relay_logic.due(s, List.of(pack(w)), PH, "Sea hut", 3, 5000, w + 5000)));
        assertEquals("nobody watches: one every 3 s", List.of(), kinds(relay_logic.due(s, List.of(pack(w + 1)), PH, "Sea hut", 0, 2000, w + 2000)));
        assertEquals("someone does: every second", List.of("data0"), kinds(relay_logic.due(s, List.of(pack(w + 1)), PH, "Sea hut", 1, 2000, w + 2000)));
        assertEquals(List.of("hello", "packs"), kinds(relay_logic.due(s, List.of(pack(w + 1)), PH, "Sea hut", 1, 12_000, w + 12_000)));
    }

    @Test
    public void an_old_reading_never_looks_new_at_the_relay() throws Exception {
        final long w = 1_800_000_000_000L;
        assertFalse(kinds(relay_logic.due(new relay_logic.sent(), List.of(pack(w - 60_000)), PH, "x", 1, 0, w)).contains("data0"));
    }

    @Test
    public void only_a_room_the_relay_forgot_is_replaced() {
        assertTrue(relay_logic.room_gone(404, "{\"error\":\"no such room\"}"));
        assertFalse(relay_logic.room_gone(404, "<html>"));
        for (final int s : new int[]{200, 403, 410, 429, 500, 502, 503})
            assertFalse(relay_logic.room_gone(s, "no such room"));
    }
}
