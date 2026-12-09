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
import java.util.HashMap;
import java.util.List;

/**
 * Review round R33, reviewer B.
 *
 * R33-B1  bluetooth_gnss_service.java on_rfcomm_disconnected / the connect thread's catch
 * (link_wake(false)) with start_auto_reconnect_thread (Thread.sleep(reconnect_ms()) and
 * m_handler.post). The link's partial wake lock is released when the link is lost, and the
 * auto-reconnect loop holds none: with the screen off the CPU may suspend, and Thread.sleep and
 * the main Handler count uptime, which stops in deep sleep ("if the device enters sleep, the
 * remainder of the time will be postponed until the device wakes up", SystemClock reference).
 * A receiver that was power cycled or out of range was retried only when something else woke
 * the phone. The service now holds its own lock while auto-reconnect has no link, once per
 * outage and for at most RECONNECT_WAKE_MAX_MS. These tests failed on d27b75a (with only the
 * seam reconnect_wake_lock added, never called): "no wake lock while auto-reconnect retries".
 */
public class test_review_r33b {

    public static class svc_w extends test_review_r24b.svc_car {
        public List<String> lock; // "hold" / "release", as the PowerManager half is asked
        public volatile boolean held;

        @Override
        void reconnect_wake_lock(boolean hold) {
            lock.add(hold ? "hold" : "release");
            held = hold;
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
    }

    @After
    public void close() throws Exception {
        final Thread t = pump;
        pump = null;
        if (t != null)
            t.join(3000);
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
        });
        pump = t;
        t.start();
    }

    static svc_w svc() throws Exception {
        final svc_w svc = (svc_w) test_review_ux8.svc(svc_w.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.links = Collections.synchronizedList(new ArrayList<>());
        svc.lock = Collections.synchronizedList(new ArrayList<>());
        svc.receiver_on = true;
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        test_review_ux3.set(svc, "m_reconnect_ms_test", 50L);
        test_review_ux3.set(svc, "m_created_ns", System.nanoTime());
        return svc;
    }

    static int count(List<String> l, String what) {
        synchronized (l) {
            return Collections.frequency(l, what);
        }
    }

    static boolean up(svc_w svc) {
        return svc.is_bt_connected();
    }

    static void lose(svc_w svc) {
        svc.receiver_on = false;
        svc.links.get(svc.links.size() - 1).lost();
    }

    // MainActivity's "disconnect" / bluetooth.DISCONNECT
    static void disconnect(bluetooth_gnss_service svc) {
        bluetooth_gnss_service.user_stop();
        svc.alarm_user_stop();
        svc.stop_auto_reconnect_thread();
        svc.close();
    }

    // the receiver is switched off and on again twice: the lock covers each outage, once
    @Test
    public void r33_b1_the_cpu_is_kept_awake_while_auto_reconnect_retries_a_lost_link() throws Exception {
        final svc_w svc = svc();
        start_pump();
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, true), 1);
        try {
            assertTrue("the first link is up", test_review_ux9.wait_until(() -> up(svc), 5000));
            assertFalse("no reconnect lock while the link is up (the link has its own): " + svc.lock, svc.held);
            for (int outage = 1; outage <= 2; outage++) {
                final int n = svc.links.size();
                lose(svc);
                assertTrue("premise: reconnect tries ran", test_review_ux9.wait_until(() -> svc.links.size() >= n + 4, 10_000));
                assertTrue("premise: still retrying, no link", svc.is_auto_reconnecting() && !up(svc));
                assertTrue("outage " + outage + ": no wake lock while auto-reconnect retries the lost link"
                        + " (its waits and tries then run only when the phone happens to be awake): " + svc.lock, svc.held);
                assertEquals("taken once per outage, not per try (the 30 min cap is per outage): " + svc.lock, outage, count(svc.lock, "hold"));
                svc.receiver_on = true;
                assertTrue("the link is back", test_review_ux9.wait_until(() -> up(svc), 5000));
                assertTrue("released when the link is back: " + svc.lock, test_review_ux9.wait_until(() -> !svc.held, 2000));
            }
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
        assertFalse(svc.held);
    }

    // the receiver is off when the session starts (boot, Tasker, screen then off): the same
    @Test
    public void r33_b1_a_start_that_finds_no_receiver_keeps_the_cpu_for_its_retries() throws Exception {
        final svc_w svc = svc();
        svc.receiver_on = false;
        start_pump();
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, true), 1);
        try {
            assertTrue("premise: tries ran", test_review_ux9.wait_until(() -> svc.links.size() >= 4, 10_000));
            assertTrue("no wake lock while auto-reconnect retries: " + svc.lock, svc.held);
            assertEquals(1, count(svc.lock, "hold"));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
        assertFalse("stopped: released", svc.held);
    }

    @Test
    public void r33_b1_the_persons_disconnect_between_two_tries_releases_it() throws Exception {
        final svc_w svc = svc();
        start_pump();
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, true), 1);
        try {
            assertTrue(test_review_ux9.wait_until(() -> up(svc), 5000));
            final int n = svc.links.size();
            lose(svc);
            assertTrue(test_review_ux9.wait_until(() -> svc.links.size() >= n + 2, 10_000));
            assertTrue("premise: held while retrying: " + svc.lock, svc.held);
            disconnect(svc);
            assertFalse("the lock outlived the person's Disconnect: " + svc.lock, svc.held);
            final int holds = count(svc.lock, "hold");
            Thread.sleep(300); // a try that was in flight ends: it takes nothing for a stopped session
            assertFalse(svc.held);
            assertEquals(holds, count(svc.lock, "hold"));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    @Test
    public void r33_b1_giving_up_releases_it() throws Exception {
        final svc_w svc = svc();
        start_pump();
        final HashMap<String, Object> a = test_review_ux9.tcp_args(1, true);
        a.put(connect_reach.ARG_RECONNECT_MAX, 3);
        test_review_ux9.start(svc, a, 1);
        try {
            assertTrue(test_review_ux9.wait_until(() -> up(svc), 5000));
            lose(svc);
            assertTrue("it is held for the retries: " + svc.lock, test_review_ux9.wait_until(() -> count(svc.lock, "hold") == 1, 5000));
            assertTrue("premise: gave up", test_review_ux9.wait_until(() -> !svc.is_auto_reconnecting() && !svc.is_trying_bt_connect(), 10_000));
            assertTrue("the lock outlived the give-up: " + svc.lock, test_review_ux9.wait_until(() -> !svc.held, 2000));
            assertEquals(1, count(svc.lock, "hold"));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    // negative: nothing retries, nothing is held
    @Test
    public void r33_b1_without_auto_reconnect_a_lost_link_takes_no_lock() throws Exception {
        final svc_w svc = svc();
        start_pump();
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, false), 1);
        try {
            assertTrue(test_review_ux9.wait_until(() -> up(svc), 5000));
            lose(svc);
            assertTrue(test_review_ux9.wait_until(() -> !svc.is_trying_bt_connect(), 5000));
            Thread.sleep(200);
            assertEquals("no retries: " + svc.lock, 0, count(svc.lock, "hold"));
            assertFalse(svc.held);
        } finally {
            svc.close();
        }
    }

    // the rule and its cap
    @Test
    public void r33_b1_rule_and_cap() throws Exception {
        assertTrue(bluetooth_gnss_service.reconnect_wake_due(true, true, false));
        assertFalse("once per outage", bluetooth_gnss_service.reconnect_wake_due(true, true, true));
        assertFalse("nothing retries", bluetooth_gnss_service.reconnect_wake_due(true, false, false));
        assertFalse(bluetooth_gnss_service.reconnect_wake_due(false, true, false));
        assertEquals("the stated cap: 30 min per outage", 30L * 60 * 1000, bluetooth_gnss_service.RECONNECT_WAKE_MAX_MS);
        final String s = new String(java.nio.file.Files.readAllBytes(new java.io.File("src/main/java/com/clearevo/libbluetooth_gnss_service/bluetooth_gnss_service.java").toPath()), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue("Android releases it at the cap", s.contains("m_reconnect_wake.acquire(RECONNECT_WAKE_MAX_MS)"));
        assertFalse("never acquired without a timeout", s.contains("m_reconnect_wake.acquire()"));
    }
}
