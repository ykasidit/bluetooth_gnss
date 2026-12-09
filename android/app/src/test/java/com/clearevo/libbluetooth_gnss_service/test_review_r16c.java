package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Review round R16, reviewer C: threads that outlive their session, and receiver time.
 * Each test failed on the base (76fcacf) for the reason its comment gives; the *_guard tests
 * pass on it.
 */
public class test_review_r16c {

    @After
    public void tidy() {
        Log.logObserver = null;
        bluetooth_gnss_service.g_last_end_reason = "";
        bluetooth_gnss_service.g_last_end_ts = 0;
    }

    // ---- R16-C1 ----
    // rfcomm_conn_mgr.java, the Bluetooth Classic watcher's catch: "no !closed here ... the
    // service ignores the call during its own close()". The service's only guard is its
    // `closing` flag (bluetooth_gnss_service.on_rfcomm_disconnected), and the next start sets
    // that flag back to false. The watcher of a link the person closed still has to: come out
    // of its socket read, write its "ending with exception" line with a stack (Log.append_logfile
    // is synchronized file IO shared with every thread) and only then call the service. A
    // Disconnect followed at once by a Connect (Tasker's "reconnect" pair, the tile, a quick
    // second tap) lets the new session start meanwhile: the old watcher's late call is then
    // taken as the NEW link being lost - mock providers deactivated, the new link closed,
    // "Lost the connection" for a receiver that is fine. The old link has no generation.
    // Here: the real service, connect threads, rfcomm_conn_mgr and watcher; the old watcher is
    // held where it writes its last line (a slow trace write) until the new link is up.
    static test_review_ux7.svc7 two_sessions(CountDownLatch old_watcher_held, CountDownLatch release) throws Exception {
        final test_review_ux7.svc7 svc = test_review_ux7.svc(bluetooth_gnss_service.SOURCE_BT);
        final rfcomm_conn_mgr a = test_review_ux7.classic(svc);
        svc.g_rfcomm_mgr = a;
        svc.closing = false;
        svc.m_link_lost = false;
        svc.start_connecting_thread(a);
        final Thread ct_a = svc.m_connect_thread;
        test_review_ux7.wait_up(a);
        final Thread watcher_a = a.m_conn_state_watcher;
        Log.logObserver = (d, level, tag, msg) -> {
            if (Thread.currentThread() == watcher_a && msg.contains("m_conn_state_watcher ending with exception")) {
                old_watcher_held.countDown();
                try {
                    release.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    // released by the test only
                }
            }
        };

        svc.close(); // the person's Disconnect: the socket is closed, the old watcher's read throws
        assertTrue("the old watcher came out of its read", old_watcher_held.await(5, TimeUnit.SECONDS));
        ct_a.join(5000);
        assertFalse("the old connect thread ended", ct_a.isAlive());
        assertTrue("the old watcher is still on its way out", watcher_a.isAlive());
        assertEquals("premise: nothing reported for the person's own stop", 0, svc.loss_handled.get());

        // the next session, as the service starts it
        final rfcomm_conn_mgr b = test_review_ux7.classic(svc);
        svc.g_rfcomm_mgr = b;
        svc.closing = false;
        svc.m_link_lost = false;
        svc.start_connecting_thread(b);
        test_review_ux7.wait_up(b);
        assertTrue("premise: the new link is up", b.is_connected() && !svc.closing);

        release.countDown(); // the old watcher's line is written: it goes on
        watcher_a.join(5000);
        assertFalse("the old watcher ended", watcher_a.isAlive());
        Thread.sleep(300);
        return svc;
    }

    @Test
    public void r16c1_a_closed_links_late_end_is_not_the_next_sessions_loss() throws Exception {
        final test_review_ux7.svc7 svc = two_sessions(new CountDownLatch(1), new CountDownLatch(1));
        final gnss_link b = svc.g_rfcomm_mgr;
        try {
            assertEquals("the old link's watcher (closed by the person's Disconnect) reported a lost link into the session that followed",
                    0, svc.loss_handled.get());
            assertFalse("the new session was closed by it", svc.closing);
            assertFalse("and marked as a lost link", svc.m_link_lost);
            assertTrue("the new link is still up", b.is_connected() && b.is_conn_state_watcher_alive());
        } finally {
            svc.close();
        }
    }

    // guard: a receiver that goes away is still reported once (UX6-1 must stay fixed), also
    // when its watcher is slow on its way out and no new session started
    @Test
    public void r16c1_guard_a_lost_link_is_still_reported() throws Exception {
        final test_review_ux7.svc7 svc = test_review_ux7.svc(bluetooth_gnss_service.SOURCE_BT);
        final rfcomm_conn_mgr a = test_review_ux7.classic(svc);
        svc.g_rfcomm_mgr = a;
        svc.closing = false;
        svc.m_link_lost = false;
        svc.start_connecting_thread(a);
        final Thread ct = svc.m_connect_thread;
        test_review_ux7.wait_up(a);
        final Thread watcher = a.m_conn_state_watcher;
        test_review_ux6.link_dead.countDown(); // receiver off
        watcher.join(5000);
        ct.join(5000);
        assertEquals("the loss reached the service", 1, svc.loss_handled.get());
        assertTrue(svc.closing && svc.m_link_lost && a.isClosed());
    }

    // ---- R16-C2 ----
    // bluetooth_gnss_service.java setMock / rec_row / track files / datum epoch: the receiver's
    // date is used as it comes. A receiver past its GPS week rollover (the 10-bit week number:
    // receivers from before 2019 without a firmware fix) reports a date exactly 1024 weeks
    // (19.6 years) back with a correct position and time of day. With "phone clock" time off,
    // every fix sent to Android then carries a time 19.6 years old (apps that judge a fix by its
    // time take it as stale); the location CSV's gnss_time and every GPX / KML / GeoJSON point
    // are dated 19.6 years back without a note; the time-dependent datum (ETRF, opt-in) is
    // computed for the wrong epoch (about 2.5 cm a year: half a metre). gpsd and RTKLIB correct
    // this by the reference clock; here the phone's clock is the reference: a date that is a
    // whole number of 1024-week periods behind it, within a week, is that rollover.
    static final long ERA_MS = 1024L * 7 * 86_400_000L;

    static test_review_r3a.svc_clock rec_svc() throws Exception {
        final test_review_r3a.svc_clock svc = test_review_r5a.sending_svc();
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_BT);
        svc.m_demo_mock = false;
        return svc;
    }

    static long csv_gnss_ms(String row) {
        final String[] f = row.trim().split(",");
        assertEquals(row, 13, f.length);
        return java.time.Instant.parse(f[4]).toEpochMilli();
    }

    static String one_row(test_review_r3a.svc_clock svc, long rmc_ts, HashMap<String, Object> out) throws Exception {
        final ByteArrayOutputStream csv = new ByteArrayOutputStream();
        svc.m_log_bt_rx_csv_fos = csv;
        svc.now_ns += 1_000_000_000L;
        final HashMap<String, Object> e = test_review_r3a.epoch(true);
        e.put("ANY_rmc_ts", rmc_ts);
        svc.onPositionUpdate(e);
        out.putAll(e);
        final String s = csv.toString("US-ASCII");
        assertEquals("one fix, one row: " + s, 1, s.isEmpty() ? 0 : s.split("\n").length);
        return s;
    }

    @Test
    public void r16c2_a_week_rollover_receivers_date_is_corrected_by_the_phone_clock() throws Exception {
        final test_review_r3a.svc_clock svc = rec_svc();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            svc.mock_location_timestamp_use_system_time = false; // the person chose the receiver's time
            final long now = System.currentTimeMillis();
            for (int eras = 1; eras <= 2; eras++) {
                final HashMap<String, Object> out = new HashMap<>();
                final long rolled = now - eras * ERA_MS - 400; // the receiver's clock, 0.4 s behind the phone's
                final long got = csv_gnss_ms(one_row(svc, rolled, out));
                assertEquals("recorded gnss_time of a receiver " + eras + " x 1024 weeks behind (ms from the true time)", 0, got - (now - 400));
                assertEquals("the time base of the fix sent to Android", now - 400, ((Number) out.get("mock_location_base_ts")).longValue());
                assertEquals(now - 400, ((Number) out.get("mock_location_gnss_ts")).longValue());
            }
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }

    // negative: only an exact rollover is touched. A receiver's time that is right, a little
    // off, far off but not by whole 1024-week periods (a simulator, a replayed file, a phone
    // clock that is itself wrong), or missing (no date: the parser's -1) stays as it came.
    @Test
    public void r16c2_guard_any_other_receiver_time_is_left_alone() throws Exception {
        final test_review_r3a.svc_clock svc = rec_svc();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            svc.mock_location_timestamp_use_system_time = false;
            final long now = System.currentTimeMillis();
            final long day = 86_400_000L;
            final long[] as_is = {now - 400, now - 3 * day, now + 3 * day, now - 365 * day, now - ERA_MS - 8 * day, now - ERA_MS + 8 * day,
                    now - ERA_MS / 2, now + ERA_MS, now - 2 * ERA_MS - 8 * day, 946_684_800_000L};
            for (long t : as_is) {
                final HashMap<String, Object> out = new HashMap<>();
                assertEquals("receiver time " + (t - now) + " ms from the phone's", t, csv_gnss_ms(one_row(svc, t, out)));
                assertEquals(t, ((Number) out.get("mock_location_base_ts")).longValue());
            }
            // no date from the receiver: the time the position was parsed (the phone's clock), as before
            final HashMap<String, Object> out = new HashMap<>();
            final long got = csv_gnss_ms(one_row(svc, -1, out));
            assertTrue("no receiver date: " + (got - now), Math.abs(got - now) < 60_000);
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }

    // the default: the phone's clock is sent whatever the receiver's date
    @Test
    public void r16c2_guard_phone_clock_time_is_unchanged() throws Exception {
        final test_review_r3a.svc_clock svc = rec_svc();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            svc.mock_location_timestamp_use_system_time = true; // the default
            final long now = System.currentTimeMillis();
            final HashMap<String, Object> out = new HashMap<>();
            one_row(svc, now - ERA_MS, out);
            final long base = ((Number) out.get("mock_location_base_ts")).longValue();
            assertTrue("the phone's clock is what is sent: " + (base - now), Math.abs(base - now) < 60_000);
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }
}
