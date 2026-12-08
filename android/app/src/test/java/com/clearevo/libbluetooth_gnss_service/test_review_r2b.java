package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// Review round R2, reviewer B (privacy across the three languages).
public class test_review_r2b {

    public static class svc_b extends test_review_ux7.svc7 {
        public List<String> sent;

        @Override
        void send_json_broadcast(String action, String json) {
            sent.add(action + " " + json);
        }
    }

    static svc_b svc(Map<String, Object> opts) throws Exception {
        final svc_b s = (svc_b) test_review_ux8.svc(svc_b.class, bluetooth_gnss_service.SOURCE_BT);
        s.sent = Collections.synchronizedList(new ArrayList<>());
        s.reach_args(new HashMap<>());
        s.m_mock_opts = mock_opts.from_args(opts);
        return s;
    }

    static HashMap<String, Object> fix() {
        final HashMap<String, Object> p = new HashMap<>(test_mock_opts.rmc());
        p.put("lat_ts", System.currentTimeMillis());
        return p;
    }

    // R2-B1  bluetooth_gnss_service.java setMock (POSITION_UPDATE) and onPositionUpdate
    // (PARSED_NMEA_UPDATE): both broadcasts went out with "Send positions to Android" off. The
    // switch says "Off: the receiver is connected and shown here only" (mock_options.dart), and
    // a broadcast reaches any app that registered for it. DEMO already treats the broadcasts
    // as "reaches other apps" (demo_may_mock).
    @Test
    public void r2b1_send_off_broadcasts_no_position() throws Exception {
        final Map<String, Object> o = new HashMap<>();
        o.put(mock_opts.ARG_SEND, false);
        final svc_b s = svc(o);
        final HashMap<String, Object> p = fix();
        s.onPositionUpdate(p);
        assertEquals("premise: the fix went through setMock", Boolean.TRUE, p.get("mock_send_off"));
        assertTrue("send off: nothing leaves the app, but it broadcast " + s.sent.size() + " intents", s.sent.isEmpty());
    }

    // positive: with the switch on, both broadcasts go out as before (Tasker, other apps)
    @Test
    public void r2b1_send_on_broadcasts_as_before() throws Exception {
        final svc_b s = svc(new HashMap<>());
        s.appop = test_review_ux7.svc7.APPOP_ERRORED; // no provider on the JVM: the broadcast does not depend on one
        final HashMap<String, Object> p = fix();
        s.onPositionUpdate(p);
        boolean parsed = false, pos = false;
        for (String x : s.sent) {
            parsed |= x.startsWith(bluetooth_gnss_service.PARSED_NMEA_UPDATE_INTENT_ACTION + " ");
            pos |= x.startsWith(bluetooth_gnss_service.POSITION_UPDATE_INTENT_ACTION + " ") && x.contains("\"latitude\":51.4");
        }
        assertTrue("parsed-NMEA broadcast: " + s.sent, parsed);
        assertTrue("position broadcast: " + s.sent, pos);
    }

    // R2-B5  bluetooth_gnss_service.java note_fix_state: with "Send positions to Android" off a
    // valid fix is state 4 ("not sent: sending to Android is off in Settings"), which did not
    // feed the "No position sent for N s" alarm's clock, so the alarm (tone every 15 s, in the
    // Navigation and Sub-metre presets) held for the whole session of a person who chose to
    // only watch the receiver. DEMO without mocking already counts a usable fix there.
    @Test
    public void r2b5_send_off_is_not_a_no_position_alarm() throws Exception {
        final Map<String, Object> o = new HashMap<>();
        o.put(mock_opts.ARG_SEND, false);
        final svc_b s = svc(o);
        s.set_alarms(test_alarms.args(alarm_rules.K_NOFIX_S, 5));
        s.m_link_up_ns = System.nanoTime() - 60 * S;
        final long t0 = System.nanoTime();
        final alarm_shell.loop l = new alarm_shell.loop();
        for (int i = 0; i < 8; i++) {
            s.onPositionUpdate(fix()); // a valid fix every tick
            alarm_shell.tick(s, l, System.nanoTime());
        }
        assertTrue("premise: the fixes were valid ones, not sent by choice", s.m_fix_state == 4);
        assertTrue("a valid fix with sending off feeds the alarm's clock", s.m_alarm_pos_ns >= t0);
        assertTrue("" + alarm_shell.status(s), ((List<?>) alarm_shell.status(s).get("active")).isEmpty());
    }

    // negative: no valid fix at all still alarms with sending off (the receiver has no position)
    @Test
    public void r2b5_send_off_without_a_fix_still_alarms() throws Exception {
        final Map<String, Object> o = new HashMap<>();
        o.put(mock_opts.ARG_SEND, false);
        final svc_b s = svc(o);
        s.set_alarms(test_alarms.args(alarm_rules.K_NOFIX_S, 5));
        s.m_link_up_ns = System.nanoTime() - 60 * S;
        final alarm_shell.loop l = new alarm_shell.loop();
        final long t0 = System.nanoTime();
        for (int i = 0; i < 3; i++)
            alarm_shell.tick(s, l, t0 + i * S);
        final List<?> active = (List<?>) alarm_shell.status(s).get("active");
        assertEquals("" + active, 1, active.size());
        assertEquals(alarm_rules.NOFIX, ((Map<?, ?>) active.get(0)).get("id"));
        s.alarm_user_stop();
        alarm_shell.tick(s, l, t0 + 4 * S);
    }

    static final long S = 1_000_000_000L;

    // R2-B2  bluetooth_gnss_service.java args_for_log: the typed antenna height went into the
    // trace with the connect args (MainActivity "MethodChannel method: connect args:", Util
    // "connect(): args:", "onStartCommand args:"). Dart's secretSettings and mock_opts.for_log
    // write only "set".
    @Test
    public void r2b2_antenna_height_is_only_set_in_the_connect_args() {
        final Map<String, Object> a = new HashMap<>();
        a.put(mock_opts.ARG_ANTENNA_H, 1.837);
        a.put(mock_opts.ARG_HOLD_KMH, 2);
        final String t = bluetooth_gnss_service.args_for_log(a);
        assertFalse(t, t.contains("1.837"));
        assertTrue(t, t.contains(mock_opts.ARG_ANTENNA_H + "=(set)"));
        assertTrue("a choice from a list stays readable: " + t, t.contains(mock_opts.ARG_HOLD_KMH + "=2"));
        a.put(mock_opts.ARG_ANTENNA_H, "junk 9.99");
        final String j = bluetooth_gnss_service.args_for_log(a);
        assertFalse("garbage is not echoed: " + j, j.contains("9.99"));
    }

    // R2-B3  Log.P_URI: a corrections link (ntrip://user:pass@host:port/MOUNT, tcp://host:port)
    // inside any line (an exception text, a Dart error through dlog) kept its account, password,
    // host and mountpoint; http(s), content and file URLs were masked.
    @Test
    public void r2b3_corrections_links_are_masked_like_other_urls() {
        final String a = Log.scrub("import failed: FormatException in ntrip://alice:s3cret@caster.example.org:2101/MOUNT1?tls=1 at 7");
        for (String leak : new String[]{"alice", "s3cret", "caster.example.org", "MOUNT1"})
            assertFalse(a, a.contains(leak));
        assertTrue(a, a.startsWith("import failed: FormatException in ntrip://..") && a.endsWith(" at 7"));
        final String b = Log.scrub("bad link TCP://base.home.lan:5017 given");
        assertFalse(b, b.contains("base.home.lan"));
        assertTrue(b, b.endsWith(" given"));
        // negative: text that only looks similar is not eaten
        assertEquals("ntrip: connected, tcp: ok, rate 1://2", Log.scrub("ntrip: connected, tcp: ok, rate 1://2"));
    }
}
