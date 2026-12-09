package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// Review round R30-B: the service's fixed age limits against receivers at 0.2 Hz and 0.1 Hz and a
// receiver whose RMC is slower than its GGA. Each finding's test failed on 68c8e9e for the reason
// it states; the tests named "still" are the other side of each rule.
public class test_review_r30b {

    static final long S = 1_000_000_000L;
    static final String NO_RMC_LINE = "sends GGA but no RMC";
    static final String PREV = "rmc_prev_at_ms"; // the parser's key: arrival of the previous RMC
    final StringBuilder lines = new StringBuilder();

    @Before
    public void observe() {
        Log.logObserver = (d, level, tag, msg) -> {
            synchronized (lines) {
                lines.append(msg).append('\n');
            }
        };
    }

    @After
    public void tidy() {
        Log.logObserver = null;
    }

    String text() {
        synchronized (lines) {
            return lines.toString();
        }
    }

    static test_review_ux4.recording_service svc() throws Exception {
        final test_review_ux4.recording_service svc = (test_review_ux4.recording_service) test_review_round1.alloc(test_review_ux4.recording_service.class);
        svc.events = new ArrayList<>();
        svc.gga_only_reset(); // as connect() does; the link is up from now
        return svc;
    }

    // the service reads System.nanoTime(): time passes by moving its stamps back
    static void advance(bluetooth_gnss_service svc, double secs) {
        final long d = (long) (secs * S);
        svc.m_session_ns -= d;
        if (svc.m_last_rmc_ns != 0)
            svc.m_last_rmc_ns -= d;
        if (svc.m_last_gga_only_ns != 0)
            svc.m_last_gga_only_ns -= d;
        if (svc.m_pvt_off_ns != 0)
            svc.m_pvt_off_ns -= d;
    }

    static JSONObject rmc() throws Exception {
        // the parser's object for an RMC: its "state" is what goes to onPositionUpdate
        return new JSONObject("{\"type\":\"nmea\",\"name\":\"RMC\",\"talker\":\"GP\",\"nmea\":\"$GPRMC\",\"state\":{\"status\":\"Valid\"}}");
    }

    static int gga_only(List<HashMap<String, Object>> events) {
        int n = 0;
        for (HashMap<String, Object> m : events)
            if (Boolean.TRUE.equals(m.get("gga_only")))
                n++;
        return n;
    }

    // R30-B1  bluetooth_gnss_service.java gga_only_due (GGA_ONLY_AFTER_NS 3 s, fixed) with
    // on_read_object's GGA branch. A receiver with GGA at 1 Hz and RMC every 5 s: every GGA that
    // comes 3 s or more after the last RMC (2 of every 5), and every GGA from 3 s after link-up
    // until the first RMC, sent the counts-only "GGA but no RMC" event (the screen: "The receiver
    // sends no RMC sentence") and the once-per-session trace line, which is false for the session.
    @Test
    public void r30_b1_rmc_every_5_s_beside_gga_at_1_hz_is_not_a_receiver_without_rmc() throws Exception {
        final test_review_ux4.recording_service svc = svc();
        for (int t = 1; t <= 60; t++) {
            advance(svc, 1);
            svc.on_read_object(test_review_log2.gga());
            if (t % 5 == 0)
                svc.on_read_object(rmc());
        }
        assertEquals("premise: the RMCs reached the screen", 12, svc.events.size() - gga_only(svc.events));
        assertEquals("a receiver whose RMC comes every 5 s was told to the screen as 'GGA but no RMC'", 0, gga_only(svc.events));
        assertFalse("and named so in the trace: " + text(), text().contains(NO_RMC_LINE));
    }

    // R30-B1, 0.2 Hz and 0.1 Hz with GGA before RMC in the epoch (GGA, GSA, GSV, RMC order): each
    // epoch's GGA comes a whole interval after the last RMC, so every epoch sent the event.
    @Test
    public void r30_b1_a_slow_receiver_with_gga_before_rmc_is_not_a_receiver_without_rmc() throws Exception {
        for (int every : new int[]{5, 10}) {
            final test_review_ux4.recording_service svc = svc();
            for (int e = 0; e < 12; e++) {
                advance(svc, every);
                svc.on_read_object(test_review_log2.gga());
                svc.on_read_object(rmc());
            }
            assertEquals("one epoch every " + every + " s, GGA then RMC: 'GGA but no RMC' events", 0, gga_only(svc.events));
            assertFalse(text(), text().contains(NO_RMC_LINE));
        }
    }

    // the verdict still comes, within a bounded time, for a receiver that really sends no RMC
    @Test
    public void r30_b1_a_receiver_without_rmc_is_still_told_within_12_s() throws Exception {
        final test_review_ux4.recording_service svc = svc();
        int first = 0;
        for (int t = 1; t <= 12 && first == 0; t++) {
            advance(svc, 1);
            svc.on_read_object(test_review_log2.gga());
            if (gga_only(svc.events) > 0)
                first = t;
        }
        assertTrue("GGA at 1 Hz and never an RMC: told after " + first + " s (0 = never in 12 s)", first >= 3 && first <= 12);
        assertTrue(text(), text().contains(NO_RMC_LINE));
        final int n = gga_only(svc.events);
        for (int t = 0; t < 10; t++) {
            advance(svc, 1);
            svc.on_read_object(test_review_log2.gga());
        }
        assertEquals("then once a second, so the screen's verdict stays", n + 10, gga_only(svc.events));
        assertEquals("the trace line once", 1, text().split(NO_RMC_LINE, -1).length - 1);
    }

    // a 1 Hz receiver whose RMC stops (switched off on the receiver) is told as before, 3 s later
    @Test
    public void r30_b1_rmc_that_stops_at_1_hz_is_still_told_after_3_s() throws Exception {
        final test_review_ux4.recording_service svc = svc();
        for (int t = 0; t < 10; t++) {
            advance(svc, 1);
            svc.on_read_object(test_review_log2.gga());
            svc.on_read_object(rmc());
        }
        assertEquals(0, gga_only(svc.events));
        // the service reads the real clock too: the interval it learned is 1 s plus the real time
        // between the last two RMC, and a stall of this JVM there (a full parallel run) made the
        // wait 3 s + twice that stall, so the verdict came at 4 s (R33-B2). Learned at all, and
        // as a 1 Hz interval, is the premise; the rule is then asked with exactly 1 s.
        assertTrue("premise: the interval was learned from the RMCs: " + svc.m_rmc_gap_ns, svc.m_rmc_gap_ns >= S && svc.m_rmc_gap_ns <= bluetooth_gnss_service.RMC_RHYTHM_MAX_NS);
        svc.m_rmc_gap_ns = S;
        int first = 0;
        for (int t = 1; t <= 6 && first == 0; t++) {
            advance(svc, 1);
            svc.on_read_object(test_review_log2.gga());
            if (gga_only(svc.events) > 0)
                first = t;
        }
        assertEquals("seconds after the last RMC", 3, first);
    }

    // and a slow one whose RMC stops: after two of its intervals and a second, not never
    @Test
    public void r30_b1_rmc_that_stops_at_a_5_s_rate_is_still_told() throws Exception {
        final test_review_ux4.recording_service svc = svc();
        for (int t = 1; t <= 30; t++) {
            advance(svc, 1);
            svc.on_read_object(test_review_log2.gga());
            if (t % 5 == 0)
                svc.on_read_object(rmc());
        }
        final int before = gga_only(svc.events);
        int first = 0;
        for (int t = 1; t <= 15 && first == 0; t++) {
            advance(svc, 1);
            svc.on_read_object(test_review_log2.gga());
            if (gga_only(svc.events) > before)
                first = t;
        }
        assertTrue("seconds after the last RMC of a 5 s receiver: " + first, first >= 3 && first <= 12);
    }

    // R30-B2  pvt_rules.decide (RMC_WINS_NS 3 s, fixed) with on_pvt. A u-blox receiver that sends
    // NAV-PVT every second beside an RMC every 5 s, experimental features off: the NAV-PVT frames
    // 3 s and 4 s after each RMC wrote "the receiver sends u-blox NAV-PVT ... and no NMEA RMC ...
    // nothing is sent to Android" (false: its RMC positions are sent) and a counts-only event.
    @Test
    public void r30_b2_nav_pvt_beside_a_slow_rmc_is_not_a_receiver_without_rmc() throws Exception {
        assumeTrue("host librust_lib_bluetooth_gnss.so not on java.library.path (cargo build --release in rust/)", test_longrun.native_loaded());
        NativeParser.reset();
        final test_binary_position.svc_pvt svc = test_binary_position.svc(false);
        svc.gga_only_reset();
        svc.on_read_object(rmc());
        for (int t = 1; t <= 30; t++) {
            advance(svc, 1);
            if (t % 5 == 0)
                svc.on_read_object(rmc());
            test_binary_position.feed(svc, test_binary_position.nav_pvt(35.6812345, 139.7671234, 3, 0x01, 1500));
        }
        int off = 0;
        for (HashMap<String, Object> m : svc.got)
            if (m.get("pvt_off") != null)
                off++;
        assertEquals("premise: the RMCs reached the screen", 7, svc.got.size() - off);
        assertEquals("NAV-PVT beside an RMC every 5 s, feature off: 'no NMEA RMC' events", 0, off);
        assertFalse(text(), text().contains("no NMEA RMC"));
        // the RMC stops: the binary positions are named within a bounded time
        for (int t = 1; t <= 12; t++) {
            advance(svc, 1);
            test_binary_position.feed(svc, test_binary_position.nav_pvt(35.6812345, 139.7671234, 3, 0x01, 1500));
        }
        assertTrue("12 s after the last RMC it is still told: " + text(), text().contains("no NMEA RMC"));
    }

    // ---- R30-B3: values of the previous epoch at a slow receiver ----

    static String nmea(String body) {
        int c = 0;
        for (byte b : body.getBytes(StandardCharsets.US_ASCII))
            c ^= b;
        return "$" + body + String.format("*%02X\r\n", c);
    }

    static void feed(bluetooth_gnss_service svc, String s) throws Exception {
        final byte[] b = s.getBytes(StandardCharsets.US_ASCII);
        final JSONArray a = new JSONArray(NativeParser.feed_bytes(b, b.length, 0));
        for (int i = 0; i < a.length(); i++)
            svc.on_read_object(a.getJSONObject(i));
    }

    // one epoch in u-blox's order: RMC first, then GGA and PUBX,00 (so at an RMC both are the previous epoch's)
    static String rmc_line(int sec) {
        return nmea(String.format("GNRMC,1235%02d.00,A,4807.03800,N,01131.00000,E,0.022,,091226,,,D", sec));
    }

    static String rest_of_epoch(int sec, boolean pubx) {
        String s = nmea(String.format("GNGGA,1235%02d.00,4807.03800,N,01131.00000,E,2,08,0.90,545.4,M,46.9,M,,0000", sec));
        if (pubx)
            s += nmea(String.format("PUBX,00,1235%02d.00,4807.03800,N,01131.00000,E,592.300,D3,2.1,3.2,0.022,77.52,0.007,,0.90,1.19,0.77,8,0,0", sec));
        return s;
    }

    // the same state had its epochs been `every_ms` apart: this RMC's stamps stay, older ones move back
    static HashMap<String, Object> spread(HashMap<String, Object> st, long every_ms) {
        final HashMap<String, Object> out = new HashMap<>(st);
        final long ref = ((Number) st.get("lat_ts")).longValue();
        for (Map.Entry<String, Object> e : st.entrySet()) {
            final String k = e.getKey();
            if (!(e.getValue() instanceof Number) || !(k.endsWith("_ts") || k.equals(PREV)) || k.endsWith("rmc_ts"))
                continue;
            final long ts = ((Number) e.getValue()).longValue();
            // an RMC puts its keys within a few ms of lat_ts; the test's epochs are 80 ms apart
            if (ts > 0 && ts <= ref && ref - ts > 15)
                out.put(k, ts - every_ms);
        }
        return out;
    }

    List<HashMap<String, Object>> epochs(int n, int pubx_until) throws Exception {
        assumeTrue("host librust_lib_bluetooth_gnss.so not on java.library.path (cargo build --release in rust/)", test_longrun.native_loaded());
        NativeParser.reset();
        final test_review_ux4.recording_service svc = svc();
        for (int e = 0; e < n; e++) {
            feed(svc, rmc_line(10 + e * 10));
            Thread.sleep(40);
            feed(svc, rest_of_epoch(10 + e * 10, e < pubx_until));
            Thread.sleep(40);
        }
        final List<HashMap<String, Object>> st = new ArrayList<>();
        for (HashMap<String, Object> m : svc.events)
            if (m.containsKey("lat_ts"))
                st.add(m);
        assertEquals("premise: one state per RMC", n, st.size());
        return st;
    }

    // R30-B3  status_readouts.pubx_fresh (PUBX_FRESH_MS 5 s) and location_extras.fresh (FRESH_MS
    // 5 s), both against the RMC's arrival. A u-blox receiver sends RMC first in its epoch, GGA and
    // PUBX,00 after it: at each RMC they are one interval old. At one fix every 10 s the receiver's
    // own hAcc / vAcc was never used (the accuracy shown, mocked and alarmed on was HDOP x CEP, no
    // hrms / vrms extras) and diffStatus was never sent; at one every 5 s both came and went with
    // the arrival jitter (5000 ms against a limit of 5000 ms).
    @Test
    public void r30_b3_a_slow_u_blox_receivers_pubx_accuracy_and_gga_quality_are_this_fixs() throws Exception {
        final List<HashMap<String, Object>> st = epochs(4, 4);
        final status_readouts.accuracy now = status_readouts.pick(st.get(3), 4.0);
        assertEquals("premise: at this test's own rate the PUBX accuracy is used", status_readouts.SRC_PUBX, now.h_src);
        assertEquals("premise", "2", location_extras.of(st.get(3), 8, now).get("diffStatus"));
        for (long every : new long[]{1000, 5100, 10000, 30000}) {
            final HashMap<String, Object> p = spread(st.get(3), every);
            final status_readouts.accuracy a = status_readouts.pick(p, 4.0);
            assertEquals("one fix every " + every + " ms: horizontal accuracy from", status_readouts.SRC_PUBX, a.h_src);
            assertEquals(2.1, a.h, 1e-9);
            assertEquals(status_readouts.SRC_PUBX, a.v_src);
            final Map<String, Object> x = location_extras.of(p, 8, a);
            assertEquals("one fix every " + every + " ms: " + x, "2", x.get("diffStatus"));
            assertEquals("2.1", x.get("hrms"));
        }
    }

    // a PUBX,00 that stopped (switched off on the receiver) still falls back, at any rate (R17-C)
    @Test
    public void r30_b3_a_pubx_that_stopped_is_still_not_kept() throws Exception {
        final List<HashMap<String, Object>> st = epochs(4, 2); // PUBX in epochs 0 and 1 only
        for (long every : new long[]{5100, 10000, 30000}) {
            final HashMap<String, Object> p = spread(st.get(3), every);
            // epoch 3's RMC: the PUBX is two intervals old
            p.put("UBX_POSITION_hAcc_ts", ((Number) p.get("UBX_POSITION_hAcc_ts")).longValue() - every);
            p.put("UBX_POSITION_vAcc_ts", ((Number) p.get("UBX_POSITION_vAcc_ts")).longValue() - every);
            assertEquals("one fix every " + every + " ms, PUBX stopped two epochs ago", status_readouts.SRC_DOP, status_readouts.pick(p, 4.0).h_src);
        }
    }

    @Test
    public void r30_b3_the_previous_epoch_rule_is_bounded_and_refuses_garbage() {
        final long now = 1_800_000_000_000L;
        final HashMap<String, Object> p = new HashMap<>();
        p.put("lat_ts", now);
        p.put("hdop", 1.0);
        p.put("UBX_POSITION_hAcc", 2.1);
        p.put("UBX_POSITION_hAcc_ts", now - 40_000);
        p.put(PREV, now - 40_001);
        assertEquals("epochs 40 s apart are not a fix interval", status_readouts.SRC_DOP, status_readouts.pick(p, 4.0).h_src);
        p.put(PREV, "x");
        p.put("UBX_POSITION_hAcc_ts", now - 10_000);
        assertEquals(status_readouts.SRC_DOP, status_readouts.pick(p, 4.0).h_src);
        p.put(PREV, now + 5);
        assertEquals("a previous RMC after this one", status_readouts.SRC_DOP, status_readouts.pick(p, 4.0).h_src);
        p.put("UBX_POSITION_hAcc_ts", now + 10_000);
        p.put(PREV, now - 10_001);
        assertEquals("a value stamped after the fix", status_readouts.SRC_DOP, status_readouts.pick(p, 4.0).h_src);
        p.remove(PREV);
        p.put("UBX_POSITION_hAcc_ts", now - 10_000);
        assertEquals("no previous RMC known", status_readouts.SRC_DOP, status_readouts.pick(p, 4.0).h_src);
    }

    // ---- R30-B4: the "no position" alarm at the receiver's own interval ----

    static final class rx {
        final alarm_rules.state st = new alarm_rules.state();
        final alarm_rules.cfg c;
        long now = 1000 * S, link_up_ns = now, last_pos_ns;
        alarm_rules.vals v;
        int starts;
        boolean shown;

        rx(int nofix_s) {
            final HashMap<String, Object> a = new HashMap<>();
            a.put(alarm_rules.K_NOFIX_S, nofix_s);
            c = alarm_rules.from_args(a);
        }

        // one epoch arrives at `at`, with a position or void
        void epoch(long at, boolean pos) {
            v = new alarm_rules.vals(at, pos ? "Autonomous" : null, 2.0, 1.5, Double.NaN, 9);
            if (pos)
                last_pos_ns = at;
        }

        void tick(long to) {
            now = to;
            final alarm_rules.outcome o = alarm_rules.step(st, c,
                    new alarm_rules.inputs(now, 0, 0, 0, true, link_up_ns, true, false, last_pos_ns, false, false, Double.NaN, v));
            boolean on = false;
            for (alarm_rules.item i : o.view)
                on |= alarm_rules.NOFIX.equals(i.id);
            if (on && !shown)
                starts++;
            shown = on;
        }
    }

    // R30-B4  alarm_rules NOFIX: `now - last position >= N s`, N from Settings (5 / 10 / ...; the
    // Navigation and RTK presets set 10). A receiver with one fix every 10 s is never more than
    // its own interval without a position, but each fix that arrived a few ms late met a watch
    // tick first: "Alarm: No position sent for 10 s" while every epoch brought its position.
    @Test
    public void r30_b4_a_receiver_as_slow_as_the_alarms_seconds_does_not_alarm_between_its_fixes() {
        for (int every : new int[]{5, 10}) {
            final rx r = new rx(every);
            long t = r.now;
            r.epoch(t, true);
            r.tick(t);
            for (int e = 0; e < 60; e++) {
                if (e == 3) {
                    // the first intervals: the receiver's rate is not known yet
                    assertFalse("premise: no alarm stands when the count starts", r.shown);
                    r.starts = 0;
                }
                final long at = t + every * S + (e % 3) * S / 4; // arrives 0 / 250 / 500 ms late
                for (long k = t + S; k < at + S; k += S) {
                    if (k >= at)
                        r.epoch(at, true);
                    r.tick(k);
                }
                t += every * S;
            }
            assertEquals("a fix every " + every + " s, alarm at " + every + " s: alarms started", 0, r.starts);
        }
    }

    // the alarm still means what it says
    @Test
    public void r30_b4_a_slow_receiver_that_stops_and_epochs_without_a_fix_still_alarm() {
        // 10 s receiver, alarm 10 s: it stops -> within one interval and 2 s
        final rx r = new rx(10);
        long t = r.now;
        for (int e = 0; e < 6; e++) {
            t += 10 * S;
            for (long k = t - 9 * S; k < t; k += S)
                r.tick(k);
            r.epoch(t, true);
            r.tick(t);
        }
        assertEquals(0, r.starts);
        int at = 0;
        for (int s = 1; s <= 15 && at == 0; s++) {
            r.tick(t + s * S);
            if (r.shown)
                at = s;
        }
        assertTrue("silent: alarm after " + at + " s", at >= 10 && at <= 12);
        // 1 Hz epochs, a fix only every 8 s, alarm 5 s: the stretches without a fix are real
        final rx q = new rx(5);
        t = q.now;
        boolean later = false;
        for (int s = 1; s <= 80; s++) {
            q.epoch(t + s * S, s % 8 == 0);
            q.tick(t + s * S);
            later |= s > 16 && q.shown;
        }
        assertTrue("epochs every second, a position every 8 s, alarm at 5 s: it must alarm", later);
        // 10 s receiver whose epochs go void: alarms once an interval and a second passed without a position
        final rx w = new rx(10);
        t = w.now;
        w.epoch(t, true);
        w.tick(t);
        w.starts = 0;
        for (int e = 1; e <= 8; e++) {
            for (long k = t + S; k < t + 10 * S; k += S)
                w.tick(k);
            t += 10 * S;
            w.epoch(t, e <= 4);
            w.tick(t);
            if (e == 4)
                w.starts = 0;
        }
        assertTrue("void epochs of a 10 s receiver alarm", w.starts >= 1);
    }

    // ---- the pure rules ----

    @Test
    public void r30_b1_the_wait_is_bounded_and_ignores_gaps_that_are_no_rhythm() {
        final long S = 1_000_000_000L, t = 1000 * S;
        final long first = bluetooth_gnss_service.GGA_ONLY_FIRST_NS;
        assertEquals("no interval known", first, bluetooth_gnss_service.rmc_wait_ns(0, first));
        assertEquals(first, bluetooth_gnss_service.rmc_wait_ns(-5, first));
        assertEquals("10 Hz: the old 3 s", 3 * S, bluetooth_gnss_service.rmc_wait_ns(S / 10, first));
        assertEquals("1 Hz", 3 * S, bluetooth_gnss_service.rmc_wait_ns(S, first));
        assertEquals("one RMC per 5 s", 11 * S, bluetooth_gnss_service.rmc_wait_ns(5 * S, first));
        assertEquals("one RMC per 10 s", 21 * S, bluetooth_gnss_service.rmc_wait_ns(10 * S, first));
        assertEquals("the longest wait", 61 * S, bluetooth_gnss_service.rmc_wait_ns(bluetooth_gnss_service.RMC_RHYTHM_MAX_NS, first));

        assertEquals("the first RMC teaches nothing", 0, bluetooth_gnss_service.rmc_gap_step(0, 0, t));
        assertEquals(5 * S, bluetooth_gnss_service.rmc_gap_step(0, t - 5 * S, t));
        assertEquals("a fast receiver that slowed down", 10 * S, bluetooth_gnss_service.rmc_gap_step(S, t - 10 * S, t));
        assertEquals(30 * S, bluetooth_gnss_service.rmc_gap_step(S, t - 30 * S, t));
        assertEquals("a stop is not an interval", S, bluetooth_gnss_service.rmc_gap_step(S, t - 31 * S, t));
        assertEquals("a clock that did not move", S, bluetooth_gnss_service.rmc_gap_step(S, t, t));
        assertEquals("a clock that went back", S, bluetooth_gnss_service.rmc_gap_step(S, t + S, t));

        // one RMC ever, then GGA only: told after the first wait, not kept waiting for a rhythm
        assertFalse(bluetooth_gnss_service.gga_only_due(t - 10 * S, t - 60 * S, 0, t, 0));
        assertTrue(bluetooth_gnss_service.gga_only_due(t - 11 * S, t - 60 * S, 0, t, 0));
        // before the first RMC a gap left from elsewhere is not used
        assertFalse(bluetooth_gnss_service.gga_only_due(0, t - 4 * S, 0, t, S));
    }

    @Test
    public void r30_b2_decide_with_the_receivers_own_rmc_interval() {
        final long S = 1_000_000_000L, t = 1000 * S;
        final long wait = bluetooth_gnss_service.rmc_wait_ns(5 * S, bluetooth_gnss_service.GGA_ONLY_FIRST_NS);
        assertEquals(pvt_rules.NMEA_PRESENT, pvt_rules.decide(false, t - 4 * S, t, wait));
        assertEquals(pvt_rules.NMEA_PRESENT, pvt_rules.decide(true, t - 10 * S, t, wait));
        assertEquals("the RMC stopped: the feature decides", pvt_rules.OFF, pvt_rules.decide(false, t - 11 * S, t, wait));
        assertEquals(pvt_rules.USE, pvt_rules.decide(true, t - 11 * S, t, wait));
        assertEquals("no RMC ever", pvt_rules.OFF, pvt_rules.decide(false, 0, t, wait));
        assertEquals("the three-argument form keeps 3 s", pvt_rules.USE, pvt_rules.decide(true, t - 3 * S, t));
    }
}
