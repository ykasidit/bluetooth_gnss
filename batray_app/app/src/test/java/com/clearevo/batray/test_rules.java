package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Alerts, the saved settings, the day files, and what goes to the relay. */
public class test_rules {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    static JSONObject s(double soc, double a, double age) throws Exception {
        return alerts.sample(new JSONObject().put("soc", soc).put("current", a).put("cellDelta", 0.01).put("errors", 0), age);
    }

    static JSONObject bits(double soc, double a, long errors) throws Exception {
        return alerts.sample(new JSONObject().put("soc", soc).put("current", a).put("errors", errors), 1);
    }

    static List<String> run(alerts st, JSONObject set, JSONObject s, long from_s, long to_s, double hour) throws Exception {
        final List<String> o = new ArrayList<>();
        for (long t = from_s; t < to_s; t += 5) {
            final JSONArray l = st.look(set, "p0", "Bank", s, t * 1000, hour, "en");
            for (int i = 0; i < l.length(); i++)
                o.add((l.getJSONObject(i).getString("event").equals("recover") ? "-" : "+") + l.getJSONObject(i).getString("rule"));
        }
        return o;
    }

    static JSONObject set() throws Exception {
        return alerts.settings(new JSONObject());
    }

    @Test
    public void low_battery_alerts_after_its_hold_repeats_and_ends_once() throws Exception {
        final alerts st = new alerts();
        assertEquals(List.of(), run(st, set(), s(39, -5, 1), 0, 300, 20));
        assertEquals(List.of("+socLow"), run(st, set(), s(39, -5, 1), 300, 400, 20));
        assertEquals(List.of("+socLow"), run(st, set(), s(39, -5, 1), 400, 2200, 20));
        assertEquals(List.of("-socLow"), run(st, set(), s(60, 5, 1), 2200, 2400, 20));
        assertEquals(List.of(), run(st, set(), s(60, 5, 1), 2400, 9000, 20));
    }

    @Test
    public void silence_speaks_for_itself_and_an_old_reading_judges_nothing_else() throws Exception {
        final alerts st = new alerts();
        assertEquals("no low battery from an old reading", List.of("+silent"), run(st, set(), s(10, -5, 400), 0, 1000, 12));
        assertEquals(List.of("-silent"), run(st, set(), s(80, 5, 1), 1000, 1100, 12));
    }

    @Test
    public void not_charging_is_told_in_daylight_only_and_not_when_full() throws Exception {
        assertEquals(List.of("+noCharge"), run(new alerts(), set(), s(60, 0, 1), 0, 1900, 10));
        assertEquals(List.of(), run(new alerts(), set(), s(60, 0, 1), 0, 1900, 20));
        assertEquals(List.of(), run(new alerts(), set(), s(97, 0, 1), 0, 1900, 10));
        assertEquals(List.of(), run(new alerts(), set(), s(60, 5, 1), 0, 1900, 10));
    }

    @Test
    public void a_bms_fault_alerts_in_the_persons_language_but_full_and_the_password_reminder_do_not() throws Exception {
        assertEquals(List.of(), run(new alerts(), set(), bits(100, 0, 1L << 4 | 1L << 19), 0, 600, 20));
        assertEquals(List.of("+bmsAlarm"), run(new alerts(), set(), bits(80, 5, 1L << 1), 0, 600, 20));
        final alerts st = new alerts();
        st.look(set(), "p", "Bank", bits(80, 5, 1L << 1), 0, 20, "en");
        final JSONObject e = st.look(set(), "p", "Bank", bits(80, 5, 1L << 1), 20_000, 20, "th").getJSONObject(0);
        assertTrue(e.toString(), e.getString("body").contains("MOSFET overtemperature") && e.getString("body").contains("BMS") && !e.getString("body").startsWith("BMS alarm"));
        assertEquals(5, e.getInt("priority"));
    }

    @Test
    public void limits_can_be_changed_a_rule_switched_off_is_silent_and_an_unknown_value_never_alerts() throws Exception {
        final JSONObject cfg = new JSONObject("{\"alerts\":{\"rules\":{\"silent\":{\"on\":false},\"socLow\":{\"on\":true,\"value\":70,\"holdS\":0},\"socCritical\":{\"on\":false}},\"events\":{\"phone\":false}}}");
        final JSONObject set = alerts.settings(cfg);
        assertFalse(set.getJSONObject("events").getBoolean("phone"));
        assertEquals(List.of(), run(new alerts(), set, s(5, 0, 9999), 0, 1000, 20));
        assertEquals(List.of("+socLow"), run(new alerts(), set, s(69, 0, 1), 0, 100, 20));
        assertEquals(List.of(), run(new alerts(), set(), alerts.sample(null, 10), 0, 1000, 12));
    }

    @Test
    public void the_rules_switched_off_in_the_first_versions_stay_off_and_notifications_stay_on() throws Exception {
        final JSONObject set = alerts.settings(new JSONObject("{\"off\":[\"soc_low\",\"cell_spread\",\"phone\",\"hello\"]}"));
        assertFalse(set.getJSONObject("rules").getJSONObject("socLow").getBoolean("on"));
        assertFalse(set.getJSONObject("rules").getJSONObject("cellDelta").getBoolean("on"));
        assertTrue(set.getJSONObject("rules").getJSONObject("bmsAlarm").getBoolean("on"));
        assertFalse(set.getJSONObject("events").getBoolean("phone"));
        assertTrue(set.getJSONObject("channels").getBoolean("chrome"));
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
        return new JSONObject().put("soc", soc).put("packV", v).put("current", -10.0).put("power", -520.0).put("errors", 0).put("cellDelta", 0.1)
                .put("cells", new JSONArray().put(new JSONObject().put("n", 1).put("v", low)));
    }

    /** The chart's battery % of one battery over the whole of `days`: every bucket's mean. */
    static List<Double> chart(String name, long from, long to, String... days) throws Exception {
        final JSONObject r = (JSONObject) history.call(history.op("query").put("p", name).put("from", from).put("to", to).put("stepMs", 600_000).put("days", new JSONArray(List.of(days))));
        final List<Double> o = new ArrayList<>();
        for (int i = 0; i < r.getJSONArray("parts").length(); i++)
            for (int k = 0; k < r.getJSONArray("parts").getJSONObject(i).getJSONArray("soc").length(); k++)
                o.add(r.getJSONArray("parts").getJSONObject(i).getJSONArray("soc").getDouble(k));
        return o;
    }

    @Test
    public void readings_are_kept_numbered_and_make_a_chart_across_midnight() throws Exception {
        final File d = tmp.getRoot();
        assertTrue(history.open(d));
        assertTrue("again = the same store", history.open(d));
        final long mid = 1_798_502_400_000L;
        for (long t = mid - 1200_000; t < mid + 1200_000; t += 3000) {
            final String r = history.reading("A, \"x\" แบต", reading(50, 52, 3.6).toString(), t);
            assertEquals("A, \"x\" แบต", new JSONObject(r).getString("p"));
            assertEquals("the second within 3 s is not stored", "", history.reading("A, \"x\" แบต", reading(51, 52, 3.6).toString(), t + 1000));
        }
        assertTrue(history.flush());
        assertEquals(List.of(50.0, 50.0, 50.0, 50.0), chart("A, \"x\" แบต", mid - 1200_000, mid + 1200_000, "2026-12-28", "2026-12-29"));
        assertEquals(List.of(), chart("nobody", mid - 1200_000, mid + 1200_000, "2026-12-28", "2026-12-29"));
        assertEquals(400, ((JSONObject) history.call(history.op("info").put("day", "2026-12-29"))).getInt("maxId"));
        assertEquals("", history.reading("A", "{cut", mid));
        assertTrue(new File(history.dir(d), "2026-12-29.sqlite").isFile());
    }

    static relay_logic.pack pack(long at) {
        return new relay_logic.pack(0, 0, "NMC", true, "{\"soc\":55,\"packV\":51.8,\"current\":-10}", "{\"model\":\"JK\"}", null, at, 1, 2, "{\"id\":7,\"t\":" + at + "}");
    }

    static Object val(relay_logic.out o) throws Exception {
        return new JSONObject(o.text).get("v");
    }

    static List<relay_logic.out> due(relay_logic.sent s, List<relay_logic.pack> l, String name, int viewers, long now, long wall) throws Exception {
        return relay_logic.due(s, l, PH, name, null, viewers, now, wall);
    }

    static final JSONObject PH = facts();

    static JSONObject facts() {
        try {
            return new JSONObject("{\"ver\":\"0.1\",\"sid\":\"android\",\"batt\":{\"level\":0.8,\"charging\":true},\"wake\":true,\"sharing\":true}");
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
    }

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
        final List<relay_logic.out> first = due(s, List.of(pack(w)), "Sea hut", 0, 0, w);
        assertEquals(List.of("hello", "packs", "status", "info0", "data0"), kinds(first));
        assertEquals("Sea hut", ((JSONObject) val(first.get(0))).getString("channel"));
        final JSONObject p = ((JSONArray) val(first.get(1))).getJSONObject(0);
        final JSONObject data = new JSONObject(first.get(4).text);
        assertEquals(data.getJSONObject("p").getString("id"), p.getString("id"));
        assertEquals("the stored row goes with it", 7, data.getJSONObject("r").getInt("id"));
        assertTrue(p.getBoolean("connected"));
        assertEquals("online", ((JSONObject) val(first.get(2))).getString("why"));
        assertEquals("the same reading is sent once", List.of(), kinds(due(s, List.of(pack(w)), "Sea hut", 3, 5000, w + 5000)));
        assertEquals("nobody watches: one every 3 s", List.of(), kinds(due(s, List.of(pack(w + 1)), "Sea hut", 0, 2000, w + 2000)));
        assertEquals("someone does: every second", List.of("data0"), kinds(due(s, List.of(pack(w + 1)), "Sea hut", 1, 2000, w + 2000)));
        assertEquals(List.of("hello", "packs"), kinds(due(s, List.of(pack(w + 1)), "Sea hut", 1, 12_000, w + 12_000)));
    }

    @Test
    public void an_old_reading_never_looks_new_at_the_relay() throws Exception {
        final long w = 1_800_000_000_000L;
        assertFalse(kinds(due(new relay_logic.sent(), List.of(pack(w - 60_000)), "x", 1, 0, w)).contains("data0"));
    }

    @Test
    public void only_a_room_the_relay_forgot_is_replaced() {
        assertTrue(relay_logic.room_gone(404, "{\"error\":\"no such room\"}"));
        assertFalse(relay_logic.room_gone(404, "<html>"));
        for (final int s : new int[]{200, 403, 410, 429, 500, 502, 503})
            assertFalse(relay_logic.room_gone(s, "no such room"));
    }
}
