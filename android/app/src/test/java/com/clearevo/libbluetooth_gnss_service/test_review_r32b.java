package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.Locale;

/**
 * Review round R32, reviewer B: the road trip through the real service (the R24-B harness:
 * auto-reconnect loop, connect thread, recording, watch step, alarm tick, the Rust parser).
 */
public class test_review_r32b {

    final test_review_r24b h = new test_review_r24b();

    @Before
    public void open() throws Exception {
        h.open();
    }

    @After
    public void close() throws Exception {
        h.close();
    }

    // an epoch without a fix (a tunnel, a receiver just switched on)
    static String void_epoch(long t_ms) {
        final ZonedDateTime z = Instant.ofEpochMilli(t_ms).atZone(ZoneOffset.UTC);
        final String hms = String.format(Locale.ROOT, "%02d%02d%02d.00", z.getHour(), z.getMinute(), z.getSecond());
        final String date = String.format(Locale.ROOT, "%02d%02d%02d", z.getDayOfMonth(), z.getMonthValue(), z.getYear() % 100);
        return longrun_sim.ck("GPGGA," + hms + ",,,,,0,00,99.99,,,,,,")
                + longrun_sim.ck("GPGSA,A,1,,,,,,,,,,,,,99.99,99.99,99.99")
                + longrun_sim.ck("GPRMC," + hms + ",V,,,,,,," + date + ",,,N");
    }

    long t, t0;

    void fixes(test_review_r24b.svc_car svc, test_review_r24b.clock ck, int secs) throws Exception {
        for (int i = 0; i < secs; i++, t += 1000) {
            test_review_r24b.feed(svc, test_review_r24b.epoch(t, t0));
            ck.pass(1);
        }
    }

    void voids(test_review_r24b.svc_car svc, test_review_r24b.clock ck, int secs) throws Exception {
        for (int i = 0; i < secs; i++, t += 1000) {
            test_review_r24b.feed(svc, void_epoch(t));
            ck.pass(1);
        }
    }

    void mark(test_review_r24b.svc_car svc, String what) {
        h.lines.add("---- " + what);
        svc.notes.add("---- " + what);
    }

    // the receiver loses power for `tries` reconnect tries, then is back
    void power_cycle(test_review_r24b.svc_car svc, test_review_r24b.clock ck, int tries) throws Exception {
        svc.receiver_on = false;
        svc.links.get(svc.links.size() - 1).lost();
        for (int i = 0; i < tries; i++) {
            final int n = svc.links.size();
            assertTrue("retry " + i, test_review_ux9.wait_until(() -> svc.links.size() > n, 5000));
            ck.pass(15);
            t += 15_000;
        }
        svc.receiver_on = true;
        assertTrue("the link is back", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
    }

    // The drive: read with R24B_DUMP=<dir> (trace, notifications, files).
    @Test
    public void the_road_trip() throws Exception {
        final test_review_r24b.svc_car svc = h.svc();
        final test_review_r24b.clock ck = h.new clock(svc);
        h.start_pump();
        test_review_ux9.start(svc, test_review_r24b.args(), 1);
        h.listen();
        try {
            assertTrue("the first link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            t0 = System.currentTimeMillis() / 1000 * 1000;
            t = t0;
            fixes(svc, ck, 90);
            mark(svc, "TUNNEL 60 s");
            voids(svc, ck, 60);
            mark(svc, "OUT OF THE TUNNEL");
            fixes(svc, ck, 60);
            mark(svc, "POWER CYCLE 1: off for 3 tries, cold start 30 s");
            power_cycle(svc, ck, 3);
            voids(svc, ck, 30);
            fixes(svc, ck, 300);
            mark(svc, "POWER CYCLE 2: back at the first try");
            power_cycle(svc, ck, 0);
            fixes(svc, ck, 240);
            mark(svc, "POWER CYCLE 3: back at the first try");
            power_cycle(svc, ck, 0);
            fixes(svc, ck, 700);
            mark(svc, "POWER CYCLE 4: off for 2 tries");
            power_cycle(svc, ck, 2);
            fixes(svc, ck, 120);
            mark(svc, "DISCONNECT");
            bluetooth_gnss_service.user_stop();
            svc.alarm_user_stop();
            svc.stop_auto_reconnect_thread();
            svc.close();
            ck.tick();
            mark(svc, "CONNECT");
            final HashMap<String, Object> a = test_review_r24b.args();
            bluetooth_gnss_service.start_mark(a);
            Thread.sleep(1100);
            test_review_ux9.start(svc, a, 2);
            h.listen();
            assertTrue("the new session's link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            ck.tick();
            t += 3000;
            fixes(svc, ck, 70);
            Thread.sleep(100);
            h.dump("r32b_trip", svc);
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    static int count(String text, String what) {
        return text.split(java.util.regex.Pattern.quote(what), -1).length - 1;
    }

    StringBuilder watch() {
        final StringBuilder sb = new StringBuilder();
        Log.logObserver = (d, level, tag, msg) -> {
            synchronized (sb) {
                sb.append(msg).append('\n');
            }
        };
        return sb;
    }

    static final String PVT_OFF = "experimental feature ubx_only is off";

    // R32-B1  bluetooth_gnss_service.java m_pvt_off_told ("the feature already named in the trace
    // this session") was never reset: Disconnect, Connect, and the second session of a receiver
    // that sends only NAV-PVT wrote no line saying why nothing is sent (such a receiver has no
    // GGA, so no other line names it either).
    @Test
    public void r32_b1_a_new_session_says_again_that_binary_positions_are_off() throws Exception {
        final StringBuilder sb = watch();
        final test_binary_position.svc_pvt svc = test_binary_position.svc(false);
        final org.json.JSONObject pvt = new org.json.JSONObject("{\"type\":\"ubx\",\"name\":\"NAV-PVT\"}");
        svc.gga_only_reset(); // as connect() does
        for (int i = 0; i < 5; i++)
            svc.on_pvt(pvt);
        assertEquals("premise: told once in the first session:\n" + sb, 1, count(sb.toString(), PVT_OFF));
        assertEquals("premise: the screen's event", "ubx_only", svc.got.get(0).get("pvt_off"));
        svc.m_link_last_fail = null; // the person's Disconnect, then Connect
        svc.gga_only_reset();
        for (int i = 0; i < 5; i++)
            svc.on_pvt(pvt);
        assertEquals("the second session's trace names it too:\n" + sb, 2, count(sb.toString(), PVT_OFF));
    }

    // negative: a retry of a failed link (auto-reconnect) is the same session and tells nothing again
    @Test
    public void r32_b1_a_reconnect_does_not_repeat_it() throws Exception {
        final StringBuilder sb = watch();
        final test_binary_position.svc_pvt svc = test_binary_position.svc(false);
        final org.json.JSONObject pvt = new org.json.JSONObject("{\"type\":\"ubx\",\"name\":\"NAV-PVT\"}");
        svc.gga_only_reset();
        svc.on_pvt(pvt);
        for (int r = 0; r < 20; r++) {
            svc.m_link_last_fail = "lost";
            svc.m_link_came_ns = System.nanoTime();
            svc.gga_only_reset();
            svc.on_pvt(pvt);
        }
        assertEquals("20 reconnects:\n" + sb, 1, count(sb.toString(), PVT_OFF));
    }

    static final String NOT_SELECTED = "not the selected mock location app";

    // R32-B2  m_mock_gate_logged was cleared only once the app became the selected mock location
    // app: a second session on a phone still not set up wrote no reason, only "no Android
    // location provider took it".
    @Test
    public void r32_b2_a_new_session_says_again_why_no_provider_took_the_fix() throws Exception {
        final StringBuilder sb = watch();
        final test_review_log7.svc_l7 svc = test_review_log7.svc();
        bluetooth_gnss_service.g_mock_location_active = false;
        svc.gga_only_reset();
        for (int i = 0; i < 10; i++) {
            test_review_ux3.set(svc, "m_next_mock_activation_ms", 0L); // each fix 5 s after the last
            svc.onPositionUpdate(test_review_r1.rmc_params());
        }
        assertEquals("premise: once in the first session:\n" + sb, 1, count(sb.toString(), NOT_SELECTED));
        assertFalse("premise: setMock ran to its end:\n" + sb, sb.toString().contains("onPositionUpdate exception"));
        test_review_ux3.set(svc, "m_link_last_fail", null); // Disconnect, Connect
        svc.gga_only_reset();
        for (int i = 0; i < 10; i++) {
            test_review_ux3.set(svc, "m_next_mock_activation_ms", 0L);
            svc.onPositionUpdate(test_review_r1.rmc_params());
        }
        assertEquals("the second session's trace has the reason too:\n" + sb, 2, count(sb.toString(), NOT_SELECTED));
        // negative: retries of a failed link keep it told
        for (int r = 0; r < 20; r++) {
            test_review_ux3.set(svc, "m_link_last_fail", "lost");
            test_review_ux3.set(svc, "m_link_came_ns", System.nanoTime());
            svc.gga_only_reset();
            test_review_ux3.set(svc, "m_next_mock_activation_ms", 0L);
            svc.onPositionUpdate(test_review_r1.rmc_params());
        }
        assertEquals("20 reconnects repeat nothing:\n" + sb, 2, count(sb.toString(), NOT_SELECTED));
    }
}
