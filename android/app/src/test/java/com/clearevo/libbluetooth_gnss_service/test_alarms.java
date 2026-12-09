package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

// WP3 alarms: alarm_rules (pure) replayed second by second, and the service wiring
// (onPositionUpdate -> m_alarm_vals, note_fix_state -> m_alarm_pos_ns, watch loop tick).
public class test_alarms {
    static final long S = 1_000_000_000L;

    // ---- a replay: one simulated receiver session, one step per second ----
    static final class sim {
        final alarm_rules.state st = new alarm_rules.state();
        alarm_rules.cfg c;
        long now = 1000 * S;
        int session, stop, silence;
        boolean link_up = true, live = true, lost;
        long link_up_ns = now, last_pos_ns = now;
        boolean ntrip_wanted, ntrip_up;
        double ntrip_last = Double.NaN;
        String quality = "Autonomous";
        double acc = 2.0, pdop = 1.5, age = Double.NaN;
        int sats = 12;
        boolean fixes = true; // a position each second
        final List<String> lines = new ArrayList<>();
        int alerts;
        alarm_rules.outcome last;

        sim(alarm_rules.cfg c) {
            this.c = c;
        }

        alarm_rules.outcome tick() {
            now += S;
            if (link_up && fixes)
                last_pos_ns = now;
            final alarm_rules.vals v = link_up && fixes ? new alarm_rules.vals(now, quality, acc, pdop, age, sats) : st_vals;
            if (link_up && fixes)
                st_vals = v;
            last = alarm_rules.step(st, c, new alarm_rules.inputs(now, session, stop, silence, link_up, link_up ? link_up_ns : 0, live, lost,
                    last_pos_ns, ntrip_wanted, ntrip_up, ntrip_last, v));
            lines.addAll(last.lines);
            if (last.alert)
                alerts++;
            return last;
        }

        alarm_rules.vals st_vals;

        void run(int secs) {
            for (int i = 0; i < secs; i++)
                tick();
        }

        void link(boolean up) {
            if (up && !link_up)
                link_up_ns = now;
            link_up = up;
        }

        List<String> shown() {
            final List<String> ids = new ArrayList<>();
            for (alarm_rules.item i : last.view)
                ids.add(i.id);
            return ids;
        }
    }

    static Map<String, Object> args(Object... kv) {
        final HashMap<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2)
            m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    static alarm_rules.cfg cfg(Object... kv) {
        return alarm_rules.from_args(args(kv));
    }

    static int count(List<String> lines, String what) {
        int n = 0;
        for (String l : lines)
            if (l.contains(what))
                n++;
        return n;
    }

    // ---- settings ----

    @Test
    public void settings_from_dart_gson_and_tasker_values() {
        final alarm_rules.cfg c = cfg(alarm_rules.K_LINK, true, alarm_rules.K_NOFIX_S, 30, alarm_rules.K_ACC_M, 0.05,
                alarm_rules.K_PDOP, "4", alarm_rules.K_SATS_MIN, 6.0, alarm_rules.K_SOUND, "true", alarm_rules.K_REPEAT, Boolean.FALSE);
        assertTrue(c.link);
        assertEquals(30, c.nofix_s);
        assertEquals(0.05, c.acc_m, 1e-9);
        assertEquals(4.0, c.pdop, 1e-9);
        assertEquals(6, c.sats_min);
        assertTrue(c.sound);
        assertFalse(c.repeat);
        assertEquals("alarms: Receiver link lost, No position sent for 30 s, Accuracy worse than 0.05 m, PDOP above 4, Fewer than 6 satellites used"
                + " | sound on, vibration off, notification off, once", alarm_rules.cfg_text(c));
    }

    @Test
    public void bad_settings_are_off_never_a_crash() {
        final alarm_rules.cfg c = cfg(alarm_rules.K_LINK, "yes", alarm_rules.K_NOFIX_S, "abc", alarm_rules.K_ACC_M, Double.NaN,
                alarm_rules.K_PDOP, -3, alarm_rules.K_SATS_MIN, 1e9, alarm_rules.K_CORR_AGE_S, Double.POSITIVE_INFINITY,
                alarm_rules.K_NTRIP_DOWN_S, "", alarm_rules.K_RTK_NOTFIXED_S, 99999, alarm_rules.K_RTK_LOST, 1);
        assertEquals("alarms: all off", alarm_rules.cfg_text(c));
        assertEquals("alarms: all off", alarm_rules.cfg_text(alarm_rules.from_args(null)));
        // all off at a start writes nothing; a change is written once
        final sim s = new sim(alarm_rules.OFF);
        s.run(3);
        assertTrue(s.lines.toString(), s.lines.isEmpty());
        s.c = cfg(alarm_rules.K_LINK, true);
        s.run(3);
        assertEquals(s.lines.toString(), 1, count(s.lines, "alarms: Receiver link lost"));
        s.c = alarm_rules.OFF;
        s.run(3);
        assertEquals(s.lines.toString(), 1, count(s.lines, "alarms: all off"));
    }

    @Test
    public void every_text_is_plain_ascii() {
        final alarm_rules.cfg c = cfg(alarm_rules.K_LINK, true, alarm_rules.K_NOFIX_S, 10, alarm_rules.K_RTK_LOST, true,
                alarm_rules.K_RTK_NOTFIXED_S, 60, alarm_rules.K_NTRIP_DOWN_S, 30, alarm_rules.K_CORR_AGE_S, 10, alarm_rules.K_ACC_M, 1,
                alarm_rules.K_PDOP, 4, alarm_rules.K_SATS_MIN, 6, alarm_rules.K_SOUND, true, alarm_rules.K_VIBRATE, true,
                alarm_rules.K_NOTIFY, true, alarm_rules.K_REPEAT, true);
        final String t = alarm_rules.cfg_text(c);
        for (String id : alarm_rules.IDS)
            assertTrue(t, t.contains(alarm_rules.text(c, id)));
        assertTrue(t, t.chars().allMatch(ch -> ch >= 32 && ch < 127));
    }

    // ---- link lost / back ----

    @Test
    public void link_lost_and_back_while_auto_reconnect_runs() {
        final sim s = new sim(cfg(alarm_rules.K_LINK, true));
        s.run(10);
        assertTrue(s.shown().isEmpty());
        s.link(false); // auto-reconnect: the session lives
        s.tick();
        assertTrue("the alarm starts at the first second", s.last.alert);
        assertEquals(List.of("link"), s.shown());
        assertEquals("Receiver link lost", s.last.view.get(0).text);
        s.run(41);
        assertEquals("one alert without repeat", 1, s.alerts);
        s.link(true);
        s.tick();
        assertTrue(s.shown().isEmpty());
        assertEquals("Receiver link back after 42 s", s.last.ended);
        assertEquals(s.lines.toString(), 1, count(s.lines, "alarm: Receiver link lost - started"));
        assertEquals(s.lines.toString(), 1, count(s.lines, "alarm: Receiver link back after 42 s"));
    }

    @Test
    public void a_connect_that_never_linked_is_not_a_lost_link() {
        final sim s = new sim(cfg(alarm_rules.K_LINK, true));
        s.link_up = false; // connecting, never up
        s.run(60);
        assertEquals(0, s.alerts);
        assertEquals(s.lines.toString(), 0, count(s.lines, "alarm: "));
    }

    @Test
    public void a_lost_link_without_reconnect_holds_until_the_next_session() {
        final sim s = new sim(cfg(alarm_rules.K_LINK, true));
        s.run(5);
        s.link(false);
        s.live = false;
        s.lost = true; // ended by the loss
        s.run(300);
        assertEquals(List.of("link"), s.shown());
        s.session++; // the person connects again
        s.lost = false;
        s.live = true;
        s.tick();
        assertTrue(s.shown().isEmpty());
        assertTrue(s.last.quiet_end);
        assertEquals(s.lines.toString(), 1, count(s.lines, "alarm: all cleared, a new session"));
    }

    @Test
    public void the_persons_disconnect_ends_the_alarm_quietly() {
        final sim s = new sim(cfg(alarm_rules.K_LINK, true, alarm_rules.K_NOTIFY, true));
        s.run(5);
        s.link(false);
        s.run(20);
        s.stop++;
        s.live = false;
        s.tick();
        assertTrue(s.shown().isEmpty());
        assertTrue(s.last.quiet_end);
        assertNull("no 'cleared' notification after the person's own stop", s.last.ended);
        s.run(30);
        assertEquals(1, s.alerts);
    }

    @Test
    public void a_link_that_keeps_dropping_is_counted_not_alerted_every_time() {
        final sim s = new sim(cfg(alarm_rules.K_LINK, true, alarm_rules.K_SOUND, true));
        s.run(5);
        // 30 min: 3 s down every 20 s
        for (int i = 0; i < 90; i++) {
            s.link(false);
            s.run(3);
            s.link(true);
            s.run(17);
        }
        assertEquals("one alert for the whole episode", 1, s.alerts);
        assertEquals("shown through the episode", List.of("link"), s.shown());
        assertTrue(s.lines.toString(), s.lines.size() <= 6);
        assertEquals(1, count(s.lines, "comes and goes (1 times)"));
        assertEquals(1, count(s.lines, "comes and goes (10 times)"));
        s.run(61);
        assertTrue(s.shown().isEmpty());
        assertEquals(s.lines.toString(), 1, count(s.lines, "clear for 60 s after 89 changes"));
        // a drop an hour later is news again
        s.run(3600);
        s.link(false);
        s.tick();
        assertTrue(s.last.alert);
    }

    @Test
    public void a_flapping_alarm_that_then_holds_alerts_again() {
        final sim s = new sim(cfg(alarm_rules.K_LINK, true));
        s.run(5);
        s.link(false);
        s.run(2);
        s.link(true);
        s.run(10);
        s.link(false); // within 60 s of the end: counted
        s.tick();
        assertFalse(s.last.alert);
        s.run(60);
        assertEquals("held 60 s: a real alarm again", 2, s.alerts);
        assertEquals(s.lines.toString(), 1, count(s.lines, "holds for 60 s after 1 changes"));
    }

    @Test
    public void drops_two_minutes_apart_are_heard_each_time_and_counted_in_the_trace() {
        final sim s = new sim(cfg(alarm_rules.K_LINK, true));
        s.run(5);
        for (int i = 0; i < 30; i++) { // an hour
            s.link(false);
            s.run(5);
            s.link(true);
            s.run(115);
        }
        assertEquals("each drop is over a minute after the last end: heard", 30, s.alerts);
        assertEquals(s.lines.toString(), 1, count(s.lines, "Receiver link lost - started"));
        assertEquals(s.lines.toString(), 1, count(s.lines, "Receiver link back after 5 s"));
        assertEquals(s.lines.toString(), 1, count(s.lines, "started again 10 times within 10 min of its end (counted)"));
        assertTrue(s.lines.toString(), s.lines.size() <= 4);
        s.run(600); // 10 min clear: the next one is written in full with the count
        s.link(false);
        s.tick();
        assertEquals(s.lines.toString(), 1, count(s.lines, "Receiver link lost - started; 29 starts in its last episode were counted"));
    }

    // ---- no fix ----

    @Test
    public void no_position_for_n_seconds() {
        final sim s = new sim(cfg(alarm_rules.K_NOFIX_S, 10));
        s.run(20);
        s.fixes = false;
        s.run(9);
        assertTrue(s.shown().isEmpty());
        final long last_fix = s.last_pos_ns;
        s.tick();
        assertEquals(List.of("nofix"), s.shown());
        assertEquals("since = the last position", last_fix, s.last.view.get(0).since_ns);
        s.fixes = true;
        s.run(5);
        assertEquals("ends after 5 s of positions", List.of("nofix"), s.shown());
        s.tick();
        assertTrue(s.shown().isEmpty());
        assertEquals("No position sent for 10 s: cleared after 11 s", s.last.ended);
    }

    @Test
    public void no_position_counts_from_link_up_and_not_while_the_link_is_down() {
        final sim s = new sim(cfg(alarm_rules.K_NOFIX_S, 10));
        s.fixes = false;
        s.last_pos_ns = 0;
        s.link_up_ns = s.now;
        s.run(9);
        assertTrue(s.shown().isEmpty());
        s.tick();
        assertEquals(List.of("nofix"), s.shown());
        s.link(false);
        s.run(6);
        assertTrue("the link alarm's job, not this one", s.shown().isEmpty());
    }

    // ---- RTK ----

    @Test
    public void rtk_fixed_lost_needs_a_fix_first_and_two_seconds() {
        final sim s = new sim(cfg(alarm_rules.K_RTK_LOST, true));
        s.quality = "RTK float";
        s.run(30);
        assertTrue("never fixed: nothing lost", s.shown().isEmpty());
        s.quality = "RTK fixed";
        s.run(10);
        s.quality = "RTK float";
        s.tick();
        s.quality = "RTK fixed"; // a one-epoch blip
        s.run(5);
        assertTrue(s.shown().isEmpty());
        s.quality = "RTK float";
        s.run(3);
        assertEquals(List.of("rtk_lost"), s.shown());
        assertEquals(s.lines.toString(), 1, count(s.lines, "alarm: RTK fixed lost - started (now RTK float)"));
        s.quality = null; // unknown quality is not "lost"
        s.run(6);
        assertTrue(s.shown().isEmpty());
    }

    @Test
    public void rtk_not_fixed_for_n_seconds() {
        final sim s = new sim(cfg(alarm_rules.K_RTK_NOTFIXED_S, 60));
        s.quality = "RTK float";
        s.run(59);
        assertTrue(s.shown().isEmpty());
        s.tick();
        assertEquals(List.of("rtk_notfixed"), s.shown());
        s.quality = "RTK fixed";
        s.run(6);
        assertTrue(s.shown().isEmpty());
    }

    // ---- corrections ----

    @Test
    public void corrections_stream_down_for_n_seconds() {
        final sim s = new sim(cfg(alarm_rules.K_NTRIP_DOWN_S, 10));
        s.ntrip_wanted = false;
        s.run(60);
        assertTrue("corrections off: no alarm", s.shown().isEmpty());
        s.ntrip_wanted = true;
        s.ntrip_up = true;
        s.run(10);
        s.ntrip_up = false;
        s.run(10);
        assertTrue(s.shown().isEmpty());
        s.tick();
        assertEquals(List.of("ntrip_down"), s.shown());
        s.ntrip_up = true;
        s.run(6);
        assertTrue(s.shown().isEmpty());
    }

    @Test
    public void corrections_age_from_the_receiver_else_the_stream() {
        final sim s = new sim(cfg(alarm_rules.K_CORR_AGE_S, 10));
        s.age = 3;
        s.run(10);
        s.age = 12.5;
        s.run(1);
        assertTrue("two seconds over the threshold first", s.shown().isEmpty());
        s.run(2);
        assertEquals(List.of("corr_age"), s.shown());
        assertEquals(s.lines.toString(), 1, count(s.lines, "Corrections older than 10 s - started (now 12.5 s)"));
        s.age = Double.NaN; // no GGA age: the stream's last data, only while it is up
        s.ntrip_wanted = true;
        s.ntrip_up = true;
        s.ntrip_last = 0.4;
        s.run(6);
        assertTrue(s.shown().isEmpty());
        s.ntrip_last = 30;
        s.run(3);
        assertEquals(List.of("corr_age"), s.shown());
        assertTrue("back within a minute of its end: counted", s.last.view.get(0).flapping);
        assertEquals("not heard again", 1, s.alerts);
        s.ntrip_up = false; // down is the other alarm's job
        s.run(60);
        assertEquals("a counted alarm ends after a minute clear", List.of("corr_age"), s.shown());
        s.run(1);
        assertTrue(s.shown().isEmpty());
    }

    // ---- values ----

    @Test
    public void accuracy_pdop_and_satellites() {
        final sim s = new sim(cfg(alarm_rules.K_ACC_M, 1.0, alarm_rules.K_PDOP, 4, alarm_rules.K_SATS_MIN, 6));
        s.acc = 0.8;
        s.run(10);
        assertTrue(s.shown().isEmpty());
        s.acc = 1.4;
        s.pdop = 6.2;
        s.sats = 5;
        s.run(3);
        assertEquals(List.of("accuracy", "pdop", "sats"), s.shown());
        assertEquals("one sound for the three", 1, s.alerts);
        assertEquals(s.lines.toString(), 1, count(s.lines, "Accuracy worse than 1 m - started (now 1.4 m)"));
        assertEquals(s.lines.toString(), 1, count(s.lines, "PDOP above 4 - started (now 6.2)"));
        assertEquals(s.lines.toString(), 1, count(s.lines, "Fewer than 6 satellites used - started (now 5)"));
        // unknown values (NaN, -1) end them, they never start them
        s.acc = Double.NaN;
        s.pdop = Double.NaN;
        s.sats = -1;
        s.run(6);
        assertTrue(s.shown().isEmpty());
        s.run(60);
        assertTrue(s.shown().isEmpty());
    }

    @Test
    public void old_values_are_unknown() {
        final sim s = new sim(cfg(alarm_rules.K_ACC_M, 1.0));
        s.acc = 5;
        s.run(5);
        assertEquals(List.of("accuracy"), s.shown());
        s.fixes = false; // the last values stay, getting older
        s.run(30);
        assertEquals(List.of("accuracy"), s.shown());
        s.run(6);
        assertTrue("30 s old values are not judged", s.shown().isEmpty());
    }

    // ---- sound once / repeat / silence ----

    @Test
    public void repeat_while_it_lasts_and_silence() {
        final sim s = new sim(cfg(alarm_rules.K_LINK, true, alarm_rules.K_ACC_M, 1, alarm_rules.K_REPEAT, true));
        s.acc = 3;
        s.run(3);
        assertEquals(1, s.alerts);
        s.run(60);
        assertEquals("every 15 s", 5, s.alerts);
        s.silence++;
        s.run(60);
        assertEquals("silenced", 5, s.alerts);
        assertTrue(alarm_rules.silenced(s.st));
        s.link(false); // a new alarm is heard again
        s.tick();
        assertTrue(s.last.alert);
        assertFalse(alarm_rules.silenced(s.st));
        assertEquals(s.lines.toString(), 1, count(s.lines, "silenced by the person"));
    }

    @Test
    public void silence_with_nothing_shown_does_nothing() {
        final sim s = new sim(cfg(alarm_rules.K_LINK, true));
        s.silence++;
        s.run(3);
        assertFalse(alarm_rules.silenced(s.st));
        s.link(false);
        s.tick();
        assertTrue(s.last.alert);
    }

    @Test
    public void an_alarm_switched_off_while_shown_ends() {
        final sim s = new sim(cfg(alarm_rules.K_LINK, true));
        s.run(1);
        s.link(false);
        s.run(3);
        assertEquals(List.of("link"), s.shown());
        s.c = alarm_rules.OFF;
        s.tick();
        assertTrue(s.shown().isEmpty());
        assertEquals(s.lines.toString(), 1, count(s.lines, "Receiver link lost - switched off"));
    }

    // ---- notification text ----

    @Test
    public void notice_text() {
        final sim s = new sim(cfg(alarm_rules.K_LINK, true, alarm_rules.K_NOFIX_S, 10));
        s.run(3);
        assertNull(alarm_rules.notice(s.last.view, s.now, 0, java.time.ZoneOffset.UTC, false));
        s.fixes = false;
        s.run(10);
        s.link(false);
        s.tick();
        final long now_ms = 12 * 3600_000L; // 12:00:00 UTC
        final String[] n = alarm_rules.notice(s.last.view, s.now, now_ms, java.time.ZoneOffset.UTC, true);
        assertNotNull(n);
        assertEquals("Alarm: Receiver link lost", n[0]);
        assertEquals("Since 12:00:00; also: No position sent for 10 s (silenced)", n[1]);
        assertEquals("the wall clock of a monotonic time", now_ms - 5000, alarm_rules.wall_ms(s.now - 5 * S, s.now, now_ms));
    }

    // ---- values from a position event ----

    @Test
    public void values_from_the_event_map() {
        final HashMap<String, Object> p = new HashMap<>();
        p.put("ANY_fix_quality", "Rtk");
        p.put("ANY_pdop", 1.7);
        p.put("accuracy_h_m", 0.014);
        p.put("diff_age_s", 1.0);
        p.put("n_sats", 21);
        final alarm_rules.vals v = alarm_rules.vals_from(p, -1, 7);
        assertEquals("RTK fixed", v.quality);
        assertEquals(1.7, v.pdop, 1e-9);
        assertEquals(0.014, v.acc_h, 1e-9);
        assertEquals(1.0, v.diff_age, 1e-9);
        assertEquals(21, v.sats);
        assertEquals(7, v.at_ns);
        // Qstarz / no mock: fix_quality number, pdop key, satellites from the fix
        final HashMap<String, Object> q = new HashMap<>();
        q.put("fix_quality", 5);
        q.put("pdop", 2.0);
        final alarm_rules.vals w = alarm_rules.vals_from(q, 9, 0);
        assertEquals("RTK float", w.quality);
        assertEquals(2.0, w.pdop, 1e-9);
        assertEquals(9, w.sats);
        // garbage types stay unknown
        final HashMap<String, Object> g = new HashMap<>();
        g.put("ANY_fix_quality", new Object());
        g.put("ANY_pdop", "x");
        g.put("accuracy_h_m", "1");
        g.put("n_sats", -4);
        final alarm_rules.vals z = alarm_rules.vals_from(g, -7, 0);
        assertNull(z.quality);
        assertTrue(Double.isNaN(z.pdop) && Double.isNaN(z.acc_h) && Double.isNaN(z.diff_age));
        assertEquals(-1, z.sats);
        assertNull(alarm_rules.vals_from(null, -1, 0).quality);
    }

    // ---- a day of a bad receiver: bounded trace, no throw ----

    @Test
    public void a_day_of_random_trouble_writes_a_bounded_trace() {
        final sim s = new sim(cfg(alarm_rules.K_LINK, true, alarm_rules.K_NOFIX_S, 5, alarm_rules.K_RTK_LOST, true, alarm_rules.K_RTK_NOTFIXED_S, 30,
                alarm_rules.K_NTRIP_DOWN_S, 10, alarm_rules.K_CORR_AGE_S, 5, alarm_rules.K_ACC_M, 0.05, alarm_rules.K_PDOP, 3,
                alarm_rules.K_SATS_MIN, 8, alarm_rules.K_SOUND, true, alarm_rules.K_REPEAT, true));
        s.ntrip_wanted = true;
        final Random r = new Random(42);
        for (int i = 0; i < 86400; i++) {
            if (r.nextInt(200) == 0)
                s.link(!s.link_up);
            if (r.nextInt(50) == 0)
                s.fixes = r.nextInt(4) != 0;
            if (r.nextInt(10) == 0)
                s.quality = r.nextBoolean() ? "RTK fixed" : "RTK float";
            s.ntrip_up = r.nextInt(30) != 0 ? s.ntrip_up : !s.ntrip_up;
            s.acc = r.nextInt(5) == 0 ? Double.NaN : r.nextDouble() * 0.1;
            s.pdop = 1 + r.nextDouble() * 3;
            s.sats = 5 + r.nextInt(10);
            s.age = r.nextInt(3) == 0 ? Double.NaN : r.nextDouble() * 8;
            s.tick();
        }
        // a flapping alarm is one episode: at most a few lines per hour each
        final java.util.TreeMap<String, Integer> kinds = new java.util.TreeMap<>();
        for (String l : s.lines)
            kinds.merge(l.replaceAll("[0-9.]+", "#"), 1, Integer::sum);
        assertTrue(s.lines.size() + " lines in a day: " + kinds, s.lines.size() < 2000);
        // repeat on and trouble all day: a sound every 15 s (5760) plus the starts that are news
        assertTrue(s.alerts + " alerts in a day", s.alerts < 8640);
    }

    // ---- the service: values and positions reach the watch loop's tick ----

    File trace;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_alarms", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void close_trace() throws Exception {
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.repeat_clear();
        trace.delete();
    }

    @Test
    public void service_wiring_from_position_events_to_the_alarm() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(test_review_log3.svc_no_ctx.class);
        svc.set_alarms(args(alarm_rules.K_ACC_M, 1.0, alarm_rules.K_NOFIX_S, 5, alarm_rules.K_SOUND, true));
        svc.m_link_up_ns = System.nanoTime();
        svc.m_device_cep = 5.0; // no constructor ran
        final HashMap<String, Object> p = new HashMap<>();
        p.put("lat_ts", System.currentTimeMillis());
        p.put("lat", 48.1173);
        p.put("lon", 11.5167);
        p.put("hdop", 9.0); // DOP x CEP: 45 m
        p.put("status", "Valid");
        p.put("GN_RMC_count", 1);
        svc.onPositionUpdate(new HashMap<>(p));
        assertNotNull("onPositionUpdate keeps the values", svc.m_alarm_vals);
        assertTrue(svc.m_alarm_vals.acc_h > 1.0);
        final alarm_shell.loop l = new alarm_shell.loop();
        final long t0 = System.nanoTime();
        for (int i = 0; i < 3; i++)
            alarm_shell.tick(svc, l, t0 + i * S);
        final Map<String, Object> st = alarm_shell.status(svc);
        final List<?> active = (List<?>) st.get("active");
        assertEquals(st.toString(), 1, active.size());
        assertEquals("accuracy", ((Map<?, ?>) active.get(0)).get("id"));
        assertEquals(Boolean.FALSE, st.get("silenced"));
        final String t = new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
        assertTrue(t, t.contains("alarm: Accuracy worse than 1 m - started"));
        assertFalse("no position in the trace: " + t, trace_leak.holds(t, "48.11") || trace_leak.holds(t, "11.51"));
        // the person's Disconnect ends it quietly
        svc.alarm_user_stop();
        alarm_shell.tick(svc, l, t0 + 4 * S);
        assertTrue(((List<?>) alarm_shell.status(svc).get("active")).isEmpty());
        assertTrue(((List<?>) alarm_shell.status(null).get("active")).isEmpty());
    }

    @Test
    public void no_alarm_settings_means_nothing_happens() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(test_review_log3.svc_no_ctx.class);
        final alarm_shell.loop l = new alarm_shell.loop();
        for (int i = 0; i < 5; i++)
            alarm_shell.tick(svc, l, i * S);
        assertTrue(((List<?>) alarm_shell.status(svc).get("active")).isEmpty());
        alarm_shell.end(svc, l); // never throws without a context
    }
}
