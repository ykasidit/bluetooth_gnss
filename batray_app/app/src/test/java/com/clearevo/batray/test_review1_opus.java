package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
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
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

/** Review round 1 (Opus): one failing test per finding. */
public class test_review1_opus {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    static final long W = 1_800_000_000_000L;

    static relay_logic.pack pack(int id, String name, boolean on, long at) {
        return new relay_logic.pack(id, id, name, on, "{\"soc\":55,\"packV\":51.8,\"current\":-10}", "{\"model\":\"JK\"}", "{\"cells\":14}", at, 0, 0, "");
    }

    /** O1. The room's token never leaves this phone, so a 4000 is this app's own late socket (its upgrade, sent again by
     *  TCP after an outage, arrives behind the newer one). The loop must not stand in a wait without end after it. */
    @Test
    public void o1_a_4000_does_not_end_the_share_until_somebody_comes_to_the_hut() throws Exception {
        final test_relay r = new test_relay();
        r.tmp.create();
        r.begin();
        try {
            r.sv.end = 4000;
            r.j = relay.start(r.dir(), "x", r.new now_source());
            test_link.until("4000", () -> r.j.shown.get().state.equals("replaced"));
            Thread.sleep(300);
            for (final Thread t : Thread.getAllStackTraces().keySet())
                if (t.getName().equals("relay") && t.isAlive())
                    assertNotEquals("the share waits for ever and is never tried again", Thread.State.WAITING, t.getState());
        } finally {
            r.end();
            r.tmp.delete();
        }
    }

    /** O2. The relay says "no such room" with 404 only; 403 to GET /room/ID comes from what stands before it (a bot
     *  check, a block): the room lives on and its link must be kept. */
    @Test
    public void o2_a_403_in_front_of_the_relay_does_not_lose_the_link() throws Exception {
        final test_relay r = new test_relay();
        r.tmp.create();
        r.begin();
        try {
            r.j = relay.start(r.dir(), "x", r.new now_source());
            test_link.until("live", () -> r.sv.sockets.get() == 1);
            final String key = store.share(store.load(r.dir())).getString("key");
            relay.stop(r.j);
            assertTrue(r.j.ended.await(5, TimeUnit.SECONDS));
            r.sv.status = 403;
            r.j = relay.start(r.dir(), "x", r.new now_source());
            test_link.until("tried again", () -> r.sv.sockets.get() == 2 || r.j.shown.get().state.equals("retry"));
            assertEquals("one room for good", 1, r.sv.made.get());
            assertEquals("the key of the link people have", key, store.share(store.load(r.dir())).getString("key"));
        } finally {
            r.end();
            r.tmp.delete();
        }
    }

    /** O3. Two banks of one model advertise the same name; readings are kept, charted and alerted by name alone. */
    @Test
    public void o3_two_batteries_of_one_name_are_not_mixed_in_the_chart() throws Exception {
        final File d = tmp.getRoot();
        assertTrue(store.update(d, (s) -> {
            store.add_pack(s, "JK_PB2A16S20P", "AA:BB:CC:00:00:01");
            store.add_pack(s, "JK_PB2A16S20P", "AA:BB:CC:00:00:02");
        }));
        final JSONArray p = store.packs(store.load(d));
        final String a = p.getJSONObject(0).getString("name"), b = p.getJSONObject(1).getString("name");
        assertTrue(history.open(d));
        for (long t = W - 3600_000; t < W; t += 3000) {
            history.reading(a, test_rules.reading(90, 54, 3.4).toString(), t);
            history.reading(b, test_rules.reading(10, 48, 2.9).toString(), t);
        }
        for (final double soc : test_rules.chart(a, W - 3600_000, W, (String) core.ask("day_key", W - 1), (String) core.ask("day_key", W - 3600_000)))
            assertEquals("the first battery is at 90 %", 90.0, soc, 0);
    }

    /** O4. The page knows a battery by its pack id: a new battery under the id of a removed one gets that one's last
     *  readings (the page's own, and the relay's kept data0) under its name. */
    @Test
    public void o4_a_new_battery_does_not_take_over_the_readings_of_a_removed_one() throws Exception {
        final File d = tmp.getRoot();
        store.update(d, (s) -> store.add_pack(s, "NMC", "AA:BB:CC:00:00:01"));
        final String was = listed_id(d);
        store.update(d, (s) -> store.remove_pack(s, 0));
        store.update(d, (s) -> store.add_pack(s, "LFP", "AA:BB:CC:00:00:02"));
        assertNotEquals("another battery, the same id on the page", was, listed_id(d));
    }

    private static String listed_id(File d) throws Exception {
        final JSONObject p = store.packs(store.load(d)).getJSONObject(0);
        final List<relay_logic.out> o = test_rules.due(new relay_logic.sent(), List.of(pack(p.getInt("id"), p.getString("name"), false, 0)), "x", 0, 0, W);
        for (final relay_logic.out x : o)
            if (x.kind.equals("packs"))
                return ((JSONArray) test_rules.val(x)).getJSONObject(0).getString("id");
        throw new AssertionError("no list");
    }

    /** O5. A weak link: half a minute of readings (cells 250 mV apart), then 3 1/2 min of failed tries, all night. The
     *  gap is too short for "no reading" (5 min) and long enough (over 2 min) to start every hold again. */
    @Test
    public void o5_cells_far_apart_on_a_weak_link_are_told_within_eight_hours() throws Exception {
        final alerts st = new alerts();
        final List<String> got = new ArrayList<>();
        final JSONObject r = new JSONObject().put("soc", 35).put("current", -20).put("cellDelta", 0.25);
        for (long t = 0; t < 8 * 3600; t += 5) {
            final long in = t % 240, age = in < 30 ? 0 : in - 30;
            final JSONArray l = st.look(test_rules.set(), "p0", "Bank", alerts.sample(r, (double) age), t * 1000, 22, "en");
            for (int i = 0; i < l.length(); i++)
                got.add(l.getJSONObject(i).getString("rule"));
        }
        assertTrue("120 looks in a row at 35 % and 250 mV, and no alert of any kind: " + got, got.contains("cellDelta") || got.contains("socLow") || got.contains("silent"));
    }

    /** O6. The page takes any fresh message of a battery as "it is live": info / settings of one that is off, sent on a
     *  new socket after the list that says it is off, make it live with its old reading until the next list (10 s). */
    @Test
    public void o6_a_battery_that_is_off_sends_nothing_after_the_list_that_says_so() throws Exception {
        final List<relay_logic.out> o = test_rules.due(new relay_logic.sent(), List.of(pack(0, "NMC", false, W - 86_400_000)), "x", 1, 0, W);
        int list = -1;
        for (int i = 0; i < o.size(); i++) {
            if (o.get(i).kind.equals("packs"))
                list = i;
            else if (o.get(i).text.contains("\"id\":\"android-0\",\"name\":\"NMC\"},"))
                assertTrue("a fresh '" + o.get(i).kind + "' of a battery that is off, behind the list", list < 0);
        }
    }

    /** O7. The clock was ahead and is set right (the internet came back, which also makes the new socket): a reading
     *  of an hour ago is "less than 8 s old", and the relay stamps it as new. */
    @Test
    public void o7_an_old_reading_from_before_the_clock_was_set_back_is_not_sent_as_new() throws Exception {
        final List<String> k = test_rules.kinds(test_rules.due(new relay_logic.sent(), List.of(pack(0, "NMC", false, W + 600_000)), "x", 1, 0, W));
        assertFalse("sent: " + k, k.contains("data0"));
    }

    /** O8. The room keeps 24 slots (relay room.rs MAX_SLOTS) and drops what comes after: the last batteries' kept
     *  reading, info and settings never reach a viewer who opens the page later. */
    @Test
    public void o8_a_full_list_of_batteries_fits_the_rooms_slots() throws Exception {
        final List<relay_logic.pack> l = new ArrayList<>();
        for (int i = 0; i < store.PACKS_MAX; i++)
            l.add(pack(i, "B" + i, true, W));
        final Set<String> slots = new TreeSet<>(test_rules.kinds(test_rules.due(new relay_logic.sent(), l, "x", 0, 0, W)));
        assertTrue(slots.size() + " slots: " + slots, slots.size() <= 24);
    }

    /** O9. A read that fails is taken for "nothing is saved", and the next change writes that over the batteries, the
     *  room and its key. */
    @Test
    public void o9_a_change_after_a_failed_read_does_not_wipe_what_is_saved() throws Exception {
        final File d = tmp.getRoot(), f = new File(d, store.FILE);
        Files.createSymbolicLink(f.toPath(), new File("/proc/self/mem").toPath()); // a regular file whose read is an I/O error
        assertTrue(f.isFile());
        final boolean ok = store.update(d, (s) -> s.put("off", new JSONArray().put("silent")));
        assertFalse("kept: " + (ok ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : ""), ok);
    }

    /** O10 (read from the source: Android's adapter cannot be faked here). Between "off" and "on again" the process can
     *  end; the promise to switch Bluetooth on is only in memory, and the next run takes it for the person's wish. */
    @Test
    public void o10_the_promise_to_switch_bluetooth_on_again_outlives_the_process() throws Exception {
        final String s = new String(Files.readAllBytes(new File("src/main/java/com/clearevo/batray/watcher.java").toPath()), StandardCharsets.UTF_8);
        final int from = s.indexOf("private void bluetooth("), off = s.indexOf("a.disable()", from);
        assertTrue(from > 0 && off > from);
        assertTrue("nothing is saved before Bluetooth is switched off", s.substring(from, off).contains("store.update("));
    }
}
