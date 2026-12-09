package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Review round R25, reviewer B: the core service path over Bluetooth Classic, experimental
 * features off. The real service, its auto-reconnect loop and connect thread; R25-B1 also the
 * real rfcomm_conn_mgr over a fake BluetoothSocket.
 */
public class test_review_r25b {

    PrintStream out0;
    volatile Thread pump;

    @Before
    public void open() throws Exception {
        out0 = System.out;
        System.setOut(new PrintStream(new ByteArrayOutputStream(), true, "UTF-8"));
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        test_review_ux6.out_hook = null;
        test_review_ux6.on_connect = null;
    }

    @After
    public void close() throws Exception {
        final Thread t = pump;
        pump = null;
        if (t != null)
            t.join(3000);
        test_review_ux6.out_hook = null;
        test_review_ux6.on_connect = null;
        System.setOut(out0);
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    // the main thread: runs what the service posts, in order
    void start_pump() {
        final Thread t = new Thread(() -> {
            while (pump == Thread.currentThread()) {
                Runnable r = null;
                synchronized (test_review_ux5.posted) {
                    if (!test_review_ux5.posted.isEmpty())
                        r = test_review_ux5.posted.remove(0);
                }
                try {
                    if (r != null)
                        r.run();
                    else
                        Thread.sleep(2);
                } catch (Throwable tr) {
                    // a posted runnable that needs a phone
                }
            }
        }, "r25b_main");
        pump = t;
        t.start();
    }

    void stop_pump() throws Exception {
        final Thread t = pump;
        pump = null;
        if (t != null)
            t.join(3000);
    }

    // the receiver went away between the socket's connect and the first write: the write fails
    static OutputStream broken_out() {
        return new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                test_review_ux6.link_dead.countDown();
                throw new IOException("Broken pipe");
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                write(0);
            }
        };
    }

    // ---- R25-B1 ----
    // rfcomm_conn_mgr.java connect(): on_rfcomm_connected() was called right after
    // BluetoothSocket.connect(), before the streams were taken, the writer thread started and
    // checked alive ("outgoing_thread died - not opening client socket..."). The service queues
    // its UBX queries from on_rfcomm_connected(), so a link that dropped at once kills the writer
    // and connect() throws: a failed connect that had already told the service "connected".
    // No watcher exists yet, so nobody ever tells the service of a loss.
    @Test
    public void a_classic_connect_that_fails_never_told_the_service_it_was_connected() throws Exception {
        final rfcomm_conn_mgr[] mgr = new rfcomm_conn_mgr[1];
        final test_review_ux6.counting_cb cb = new test_review_ux6.counting_cb() {
            @Override
            public void on_rfcomm_connected() {
                super.on_rfcomm_connected();
                mgr[0].add_send_buffer(new byte[]{(byte) 0xB5, 0x62}); // as the service's UBX queries
            }
        };
        mgr[0] = test_review_ux7.classic(cb);
        test_review_ux6.out_hook = test_review_r25b::broken_out;
        Exception thrown = null;
        try {
            mgr[0].connect();
        } catch (Exception e) {
            thrown = e;
        }
        if (thrown != null) {
            assertEquals("connect() failed (" + thrown.getMessage() + ") and had told the service it was connected", 0, cb.connected.get());
            assertEquals(0, cb.lost.get());
        } else {
            // connected, then the first write failed: a link that was up and is lost, told once
            assertEquals(1, cb.connected.get());
            assertTrue("the loss is reported", test_review_ux9.wait_until(() -> cb.lost.get() == 1, 5000));
        }
        mgr[0].close();
    }

    // negative: a connect that works reports once, and what the callback queued is written
    @Test
    public void a_classic_connect_that_succeeds_reports_once_and_sends_what_the_callback_queued() throws Exception {
        final rfcomm_conn_mgr[] mgr = new rfcomm_conn_mgr[1];
        final ByteArrayOutputStream sent = new ByteArrayOutputStream();
        final test_review_ux6.counting_cb cb = new test_review_ux6.counting_cb() {
            @Override
            public void on_rfcomm_connected() {
                super.on_rfcomm_connected();
                mgr[0].add_send_buffer(new byte[]{(byte) 0xB5, 0x62});
            }
        };
        mgr[0] = test_review_ux7.classic(cb);
        test_review_ux6.out_hook = () -> sent;
        mgr[0].connect();
        try {
            assertEquals(1, cb.connected.get());
            assertTrue(mgr[0].is_connected() && mgr[0].is_conn_state_watcher_alive());
            assertTrue("the queued bytes reach the socket", test_review_ux9.wait_until(() -> sent.size() == 2, 5000));
            assertEquals(0, cb.lost.get());
        } finally {
            mgr[0].close();
        }
        assertEquals(1, cb.connected.get());
    }

    // the service over the real Classic manager; a caster's stream that the test switches
    public static class svc_bt extends test_review_ux7.svc7 {
        public AtomicInteger links, ntrip_closed;
        public volatile boolean caster_up;

        @Override
        gnss_link stream_link(String source, Map<String, Object> args, Context ctx) {
            try {
                links.incrementAndGet();
                return test_review_ux7.classic(this);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }

        @Override
        public boolean is_ntrip_connected() {
            return caster_up;
        }

        @Override
        void close_ntrip() {
            ntrip_closed.incrementAndGet();
            caster_up = false;
            m_ntrip_away_ns = 0;
        }
    }

    // R25-B1 in the service: with auto-reconnect on, a lost link keeps the caster (WP14) for at
    // most 10 min (m_ntrip_away_ns). A reconnect try that reports connected and then fails ran
    // ntrip_receiver_back() (away = 0) and no close() follows it: the stream is "not away" with
    // no receiver, so it is never closed after 10 min (ntrip_tick) nor at give-up
    // (reconnect_gave_up closes only when away != 0).
    @Test
    public void a_kept_caster_is_still_closed_after_10_min_when_a_reconnect_try_broke_at_once() throws Exception {
        final svc_bt svc = (svc_bt) test_review_ux8.svc(svc_bt.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.links = new AtomicInteger();
        svc.ntrip_closed = new AtomicInteger();
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        test_review_ux3.set(svc, "m_reconnect_ms_test", 50L);
        test_review_ux3.set(svc, "m_created_ns", System.nanoTime());
        start_pump();
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, true), 1);
        try {
            assertTrue("the first link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected() && svc.g_rfcomm_mgr.is_conn_state_watcher_alive(), 5000));
            Thread.sleep(200); // the watcher sits in the socket read
            svc.caster_up = true;
            // every further try: the socket connects, taking its streams fails
            test_review_ux6.out_hook = () -> {
                throw new IllegalStateException("socket closed");
            };
            final int n0 = svc.links.get();
            test_review_ux6.link_dead.countDown(); // the receiver is switched off
            assertTrue("premise: the loss kept the caster", test_review_ux9.wait_until(() -> svc.m_ntrip_away_ns != 0 || svc.links.get() > n0, 5000));
            assertTrue("premise: reconnect tries ran", test_review_ux9.wait_until(() -> svc.links.get() >= n0 + 3, 10_000));
            // then the receiver is out of reach: the socket's connect fails
            test_review_ux6.on_connect = () -> {
                throw new IOException("read failed, socket might closed or timeout, read ret: -1");
            };
            final int n1 = svc.links.get();
            assertTrue(test_review_ux9.wait_until(() -> svc.links.get() >= n1 + 2, 10_000));
            // waited for: the fake socket reads as connected from its making to its failed connect,
            // and a retry is made every 50 ms (R29-B: failed once on the read alone)
            assertTrue("premise: no link", test_review_ux9.wait_until(() -> !svc.is_bt_connected(), 3000));
            assertEquals("premise: the caster is still kept", 0, svc.ntrip_closed.get());
            assertTrue("the caster is kept for a receiver that is away, and the service holds it as not away"
                    + " (a failed connect had reported connected)", svc.m_ntrip_away_ns != 0);
            svc.ntrip_tick(System.nanoTime() + ntrip_link_rules.KEEP_AWAY_MAX_NS + 1_000_000_000L);
            assertEquals("closed after 10 min without the receiver", 1, svc.ntrip_closed.get());
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    // ---- R25-B2 ----
    // The person's Disconnect while auto-reconnect waits between two tries (MainActivity:
    // user_stop, alarm_user_stop, stop_auto_reconnect_thread, close; the bound service is not
    // destroyed while the app is open). No link and no connect thread exist, so nobody posted a
    // notification: it kept the last try's text with its Disconnect action, and the tile and
    // widget (redrawn only with the notification) kept saying "connecting".
    public static class svc_note extends test_review_r24b.svc_car {
        public List<Integer> surface;

        @Override
        void updateNotification(String title, String text, String ticker) {
            super.updateNotification(title, text, ticker);
            surface.add(surface_snap().state);
        }
    }

    svc_note note_svc() throws Exception {
        final svc_note svc = (svc_note) test_review_ux8.svc(svc_note.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.links = Collections.synchronizedList(new ArrayList<>());
        svc.surface = Collections.synchronizedList(new ArrayList<>());
        svc.receiver_on = true;
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        test_review_ux3.set(svc, "m_reconnect_ms_test", 50L);
        test_review_ux3.set(svc, "m_created_ns", System.nanoTime());
        return svc;
    }

    static int last(List<Integer> l) {
        synchronized (l) {
            return l.isEmpty() ? -1 : l.get(l.size() - 1);
        }
    }

    void run_posted() {
        while (true) {
            final Runnable r;
            synchronized (test_review_ux5.posted) {
                if (test_review_ux5.posted.isEmpty())
                    return;
                r = test_review_ux5.posted.remove(0);
            }
            try {
                r.run();
            } catch (Throwable tr) {
                // needs a phone
            }
        }
    }

    // MainActivity's "disconnect" / bluetooth.DISCONNECT
    static void disconnect(bluetooth_gnss_service svc) {
        bluetooth_gnss_service.user_stop();
        svc.alarm_user_stop();
        svc.stop_auto_reconnect_thread();
        svc.close();
    }

    @Test
    public void disconnect_between_two_reconnect_tries_updates_the_notification_and_the_tile() throws Exception {
        final svc_note svc = note_svc();
        start_pump();
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, true), 1);
        try {
            assertTrue("the first link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            svc.receiver_on = false;
            final int n = svc.links.size();
            svc.links.get(n - 1).lost();
            assertTrue("reconnect tries ran", test_review_ux9.wait_until(() -> svc.links.size() >= n + 2, 10_000));
            stop_pump();
            assertTrue(test_review_ux9.wait_until(() -> !svc.is_trying_bt_connect(), 5000));
            run_posted();
            assertTrue("premise: waiting between two tries", svc.is_auto_reconnecting() && !svc.is_bt_connected());
            assertEquals("premise: the tile says connecting", surface_rules.CONNECTING, last(svc.surface));
            final int notes0 = svc.notes.size();
            disconnect(svc);
            run_posted();
            assertFalse(svc.session_live());
            assertEquals("the person disconnected and the tile / widget still show " + last(svc.surface) + " (1 = connecting);"
                    + " notifications since: " + svc.notes.subList(notes0, svc.notes.size()), surface_rules.IDLE, last(svc.surface));
            assertEquals("one notification for the Disconnect", notes0 + 1, svc.notes.size());
            assertEquals("Disconnected | " + svc.dev_label(), svc.notes.get(notes0));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    // negative: the other closes post nothing more than before
    @Test
    public void other_closes_post_no_extra_notification() throws Exception {
        final svc_note svc = note_svc();
        start_pump();
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, true), 1);
        try {
            assertTrue("the first link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            stop_pump();
            run_posted();
            // Disconnect while connected: the connect thread tells it (posted), close() itself does not
            int n = svc.notes.size();
            disconnect(svc);
            assertEquals("close() of a connected session posts nothing itself", n, svc.notes.size());
            run_posted();
            // a second close with nothing running
            n = svc.notes.size();
            svc.stop_auto_reconnect_thread();
            svc.close();
            run_posted();
            assertEquals(n, svc.notes.size());

            // a new session; the loop is restarted (as each start does) and the link is then lost
            svc.receiver_on = true;
            final HashMap<String, Object> a = test_review_ux9.tcp_args(1, true);
            bluetooth_gnss_service.start_mark(a);
            start_pump();
            test_review_ux9.start(svc, a, 2);
            assertTrue("the second link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            stop_pump();
            run_posted();
            svc.receiver_on = false;
            n = svc.notes.size();
            svc.links.get(svc.links.size() - 1).lost();
            run_posted();
            assertEquals("a lost link: its own one notification " + svc.notes.subList(n, svc.notes.size()), n + 1, svc.notes.size());

            // a refused foreground start stops and closes with its own notification, not "Disconnected"
            assertTrue(test_review_ux9.wait_until(() -> svc.is_auto_reconnecting(), 5000));
            test_review_ux3.set(svc, "m_fgs_refused", true);
            assertTrue(test_review_ux9.wait_until(() -> !svc.is_trying_bt_connect(), 5000));
            run_posted();
            n = svc.notes.size();
            svc.stop_auto_reconnect_thread();
            svc.close();
            run_posted();
            assertEquals(n, svc.notes.size());
        } finally {
            test_review_ux3.set(svc, "m_fgs_refused", false);
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    // ---- R24-B1 re-read (guard, passes on 56db508) ----
    // After a give-up m_link_lost stays true; the person's next Connect (a start that is not
    // busy) resets it, and a Disconnect of that session is the person's, not a lost link.
    @Test
    public void after_a_give_up_the_next_session_is_not_a_lost_link_guard() throws Exception {
        final svc_note svc = note_svc();
        start_pump();
        final HashMap<String, Object> a = test_review_ux9.tcp_args(1, true);
        a.put(connect_reach.ARG_RECONNECT_MAX, 2);
        test_review_ux9.start(svc, a, 1);
        try {
            assertTrue("the first link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            svc.receiver_on = false;
            svc.links.get(svc.links.size() - 1).lost();
            assertTrue("gave up: " + svc.notes, test_review_ux9.wait_until(() -> svc.notes.toString().contains("Not connected"), 10_000));
            assertTrue("premise (R24-B1)", svc.m_link_lost);
            assertFalse(svc.session_live());
            assertEquals(surface_rules.IDLE, last(svc.surface));

            svc.receiver_on = true;
            final HashMap<String, Object> b = test_review_ux9.tcp_args(1, true);
            bluetooth_gnss_service.start_mark(b);
            test_review_ux9.start(svc, b, 2);
            assertTrue("the next session's link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            assertFalse("a new session is not a lost link", svc.m_link_lost);
            stop_pump();
            run_posted();
            disconnect(svc);
            final Runnable end = test_review_ux7.end_runnable();
            assertTrue("the connect thread reported its end", end != null);
            assertEquals("the person's Disconnect", Boolean.TRUE, test_review_ux3.captured(end, "by_user"));
            assertEquals(null, test_review_ux7.reason_of(end, bluetooth_gnss_service.SOURCE_TCP));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }
}
