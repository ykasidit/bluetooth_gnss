package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Review round R38: the R37 change (socket tries, a started service with no session stops
 * itself) read again. The real service over the fake BluetoothSocket of test_review_ux6, as
 * test_review_r37.
 *
 * R38-1: "nothing after the person's own Disconnect" was decided as `closing && !m_link_lost`.
 * A link lost with auto-reconnect on keeps m_link_lost until the next try, so a Disconnect in
 * that wait (the receiver switched off, then Disconnect) was taken for a session that ended on
 * its own: "Disconnected" was posted again 10 s later and left behind for good.
 *
 * R38-2: a start refused for an experimental feature with auto-reconnect on stops the loop
 * without a close(), so "the wait was ended" stayed set. The idle stop then ended the service
 * and the close() of its end wrote "Disconnected" over the reason the idle stop had just left.
 */
public class test_review_r38 {

    public static class svc38 extends test_review_r37.svc_t {
        public volatile boolean exp_off;

        @Override
        boolean exp_allows(String id) {
            return !exp_off;
        }
    }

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
        test_review_ux6.close_hook = null;
        test_review_ux6.step_hook = at -> {
            if (!"create".equals(at))
                return;
            test_review_ux6.link_dead = new CountDownLatch(1);
            test_review_ux6.sock_closed.set(false);
        };
        connect_retry.gap_ms_test = 30;
        bluetooth_gnss_service.g_last_end_reason = "";
    }

    @After
    public void close() throws Exception {
        Thread.sleep(300); // a closed session's connect thread posts its end report first
        final Thread t = pump;
        pump = null;
        if (t != null)
            t.join(3000);
        test_review_ux6.step_hook = null;
        connect_retry.gap_ms_test = 0;
        System.setOut(out0);
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    svc38 svc() throws Exception {
        final svc38 svc = (svc38) test_review_ux8.svc(svc38.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.links = new AtomicInteger();
        svc.ntrip_closed = new AtomicInteger();
        svc.stops = Collections.synchronizedList(new ArrayList<>());
        svc.kept = Collections.synchronizedList(new ArrayList<>());
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        test_review_ux3.set(svc, "m_reconnect_ms_test", 60_000L); // one try, then a long wait
        test_review_ux3.set(svc, "m_created_ns", System.nanoTime());
        // the test's "main thread"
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
        }, "r38_main");
        pump = t;
        t.start();
        return svc;
    }

    static boolean drained() {
        synchronized (test_review_ux5.posted) {
            return test_review_ux5.posted.isEmpty();
        }
    }

    // the watch loop's idle step over 10 simulated seconds; the stop runs on the pump
    void idle_10_s(svc38 svc) throws Exception {
        assertTrue(test_review_ux9.wait_until(test_review_r38::drained, 3000));
        Thread.sleep(50);
        final long t0 = System.nanoTime();
        svc.idle_watch(t0);
        svc.idle_watch(t0 + bluetooth_gnss_service.IDLE_STOP_NS);
        assertTrue("premise: the idle stop ran", test_review_ux9.wait_until(() -> !svc.stops.isEmpty(), 3000));
    }

    @Test
    public void r38_1_rule() {
        assertTrue("could not connect: kept", bluetooth_gnss_service.idle_keeps_note(false, false, false));
        assertTrue("link lost: kept", bluetooth_gnss_service.idle_keeps_note(true, true, false));
        assertTrue("gave up reconnecting: kept", bluetooth_gnss_service.idle_keeps_note(false, true, false));
        assertFalse("the person's Disconnect", bluetooth_gnss_service.idle_keeps_note(true, false, false));
        assertFalse("the person's Disconnect after the link was lost", bluetooth_gnss_service.idle_keeps_note(true, true, true));
        assertFalse("the person's Disconnect after a failed connect", bluetooth_gnss_service.idle_keeps_note(false, false, true));
    }

    @Test
    public void r38_1_disconnect_while_waiting_to_reconnect_after_a_lost_link_leaves_no_notification() throws Exception {
        final svc38 svc = svc();
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, true), 4);
        try {
            assertTrue("premise: the link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            test_review_ux6.link_dead.countDown(); // the receiver is switched off
            assertTrue("premise: the link is lost and auto-reconnect waits for its next try",
                    test_review_ux9.wait_until(() -> svc.m_link_lost && !svc.link_busy() && svc.is_auto_reconnecting(), 5000));
            // the person's Disconnect, as MainActivity does it
            bluetooth_gnss_service.user_stop();
            svc.alarm_user_stop();
            svc.stop_auto_reconnect_thread();
            svc.close();
            assertTrue(test_review_ux9.wait_until(() -> !svc.session_live(), 3000));
            assertTrue("premise: the lost link's mark is still set (no try reset it)", svc.m_link_lost);
            assertTrue(test_review_ux9.wait_until(test_review_r38::drained, 3000));
            Thread.sleep(50);
            final int notes = svc.notes.size();
            idle_10_s(svc);
            assertEquals("[4]", svc.stops.toString());
            assertEquals("nothing is left behind after the person's Disconnect", "[false]", svc.kept.toString());
            assertEquals("no notification is posted again: " + svc.notes, notes, svc.notes.size());
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    // a session that ended on its own keeps its reason also when an earlier session was stopped by the person
    @Test
    public void r38_1_a_lost_link_after_an_earlier_disconnect_still_keeps_its_reason() throws Exception {
        final svc38 svc = svc();
        bluetooth_gnss_service.user_stop(); // an earlier session's Disconnect
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, false), 6);
        try {
            assertTrue("premise: the link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            test_review_ux6.link_dead.countDown();
            assertTrue(test_review_ux9.wait_until(() -> svc.m_link_lost && !svc.session_live(), 5000));
            idle_10_s(svc);
            assertEquals("[6]", svc.stops.toString());
            assertEquals("[true]", svc.kept.toString());
        } finally {
            svc.close();
        }
    }

    @Test
    public void r38_2_the_reason_of_a_refused_start_is_not_replaced_when_the_idle_service_ends() throws Exception {
        final svc38 svc = svc();
        svc.exp_off = true;
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, true), 5);
        try {
            assertTrue("premise: the start was refused and no session is left: " + svc.notes,
                    test_review_ux9.wait_until(() -> !svc.session_live() && !svc.notes.isEmpty()
                            && svc.notes.get(svc.notes.size() - 1).startsWith("Not connected"), 5000));
            final String reason = svc.notes.get(svc.notes.size() - 1);
            idle_10_s(svc);
            assertEquals("[5]", svc.stops.toString());
            assertEquals("the reason stays", "[true]", svc.kept.toString());
            assertEquals("premise: the idle stop left the reason", reason, svc.notes.get(svc.notes.size() - 1));
            // nothing binds the service (a Tasker / boot start): Android destroys it, onDestroy closes
            svc.close();
            assertTrue(test_review_ux9.wait_until(test_review_r38::drained, 3000));
            Thread.sleep(50);
            assertEquals("the reason is still what the notification says: " + svc.notes, reason, svc.notes.get(svc.notes.size() - 1));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }
}
