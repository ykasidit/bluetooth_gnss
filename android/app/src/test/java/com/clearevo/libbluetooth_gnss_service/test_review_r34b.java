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
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Review round R34, reviewer B: regressions of R33-B's reconnect wake lock
 * (bluetooth_gnss_service.java reconnect_wake / reconnect_wake_lock and their call sites).
 *
 * R34-B1  start_auto_reconnect_thread's loop ends on its own when a new start (Tasker CONNECT
 * with other settings while the loop waits between two tries) turned auto-reconnect off: the
 * while test reads m_auto_reconnect false. Only its Throwable catch released the lock, so the
 * outage's lock stayed held (up to its 30 min cap) with no loop alive when the new start's
 * one connect failed. Failed on 7d5d821: "held with nothing retrying".
 *
 * R34-B2  reconnect_wake() is called from the link's watcher thread, the connect thread and the
 * main thread, and wrote its flag and asked PowerManager without a lock. A stop that ran between
 * "m_reconnect_wake_taken = true" and the acquire cleared the flag and released nothing; the
 * acquire then came, and the re-check's reconnect_wake(false) returned at the cleared flag: the
 * lock was held after the person's Disconnect until the cap. Failed on 7d5d821: "held after the
 * stop".
 *
 * R34-B3  on_rfcomm_disconnected and the connect thread's catch released the link's lock
 * before they took the reconnect lock: for that moment the app held no wake lock, and with the
 * screen off the phone may suspend there (then the retries wait for the next wake, which is
 * what R33-B1 was for). Failed on 7d5d821: "link off" came before "hold". Unverified on a phone.
 */
public class test_review_r34b {

    public static class svc_x extends test_review_r33b.svc_w {
        public volatile Runnable before_hold; // runs where another thread could: flag set, lock not yet asked

        @Override
        void reconnect_wake_lock(boolean hold) {
            final Runnable r = before_hold;
            if (hold && r != null) {
                before_hold = null;
                r.run();
            }
            super.reconnect_wake_lock(hold);
        }

        @Override
        void link_wake(boolean link_up) {
            lock.add(link_up ? "link on" : "link off");
            super.link_wake(link_up);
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

    static svc_x svc() throws Exception {
        final svc_x svc = (svc_x) test_review_ux8.svc(svc_x.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.links = Collections.synchronizedList(new ArrayList<>());
        svc.lock = Collections.synchronizedList(new ArrayList<>());
        svc.receiver_on = true;
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        test_review_ux3.set(svc, "m_reconnect_ms_test", 50L);
        test_review_ux3.set(svc, "m_created_ns", System.nanoTime());
        return svc;
    }

    static void post(Runnable r) {
        synchronized (test_review_ux5.posted) {
            test_review_ux5.posted.add(r);
        }
    }

    static Thread parked_loop(svc_x svc) throws Exception {
        final Thread loop = new Thread(() -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                // the stop
            }
        });
        loop.setDaemon(true);
        loop.start();
        test_review_ux3.set(svc, "m_auto_reconnect", true);
        svc.m_auto_reconnect_thread = loop;
        return loop;
    }

    // ---- R34-B1 ----
    @Test
    public void r34_b1_a_start_that_turns_auto_reconnect_off_mid_outage_leaves_no_lock_held() throws Exception {
        final svc_x svc = svc();
        svc.receiver_on = false;
        start_pump();
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, true), 1);
        try {
            assertTrue("premise: held while auto-reconnect retries: " + svc.lock, test_review_ux9.wait_until(() -> svc.held, 10_000));
            final Thread loop = svc.m_auto_reconnect_thread;
            // Tasker CONNECT with auto-reconnect off, on the main thread, between two tries
            final AtomicBoolean started = new AtomicBoolean();
            assertTrue("premise: the new start was taken up", test_review_ux9.wait_until(() -> {
                post(() -> {
                    if (started.get() || svc.link_busy())
                        return;
                    started.set(true);
                    try {
                        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, false), 2);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
                return started.get();
            }, 10_000));
            assertTrue("premise: the old loop ended on its own", test_review_ux9.wait_until(() -> !loop.isAlive(), 5000));
            assertTrue("premise: the one connect of the new start failed", test_review_ux9.wait_until(() -> !svc.is_trying_bt_connect(), 5000));
            Thread.sleep(200);
            assertFalse("premise: nothing retries", svc.is_auto_reconnecting() || svc.is_bt_connected());
            assertFalse("the reconnect wake lock is held with nothing retrying (until its 30 min cap): " + svc.lock, svc.held);
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
        assertFalse(svc.held);
    }

    // ---- R34-B2 ----
    @Test
    public void r34_b2_a_stop_that_meets_the_take_leaves_no_lock_held() throws Exception {
        final svc_x svc = svc();
        parked_loop(svc);
        assertTrue("premise: waiting between two tries", svc.is_auto_reconnecting());
        final Thread[] stop = new Thread[1];
        // the person's Disconnect on the main thread, while the link's thread is taking the lock
        svc.before_hold = () -> {
            stop[0] = new Thread(svc::stop_auto_reconnect_thread);
            stop[0].start();
            try {
                test_review_ux9.wait_until(() -> svc.m_auto_reconnect_thread == null, 2000);
                stop[0].join(500); // ends here when nothing makes it wait for the take
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        };
        svc.reconnect_wake(true); // a failed try / a lost link
        stop[0].join(3000);
        assertFalse("premise: the stop ran", stop[0].isAlive() || svc.is_auto_reconnecting());
        assertEquals("premise: the lock was asked for: " + svc.lock, 1, Collections.frequency(svc.lock, "hold"));
        assertFalse("the reconnect wake lock is held after the stop (until its 30 min cap): " + svc.lock, svc.held);
        assertFalse("the next outage starts clean", svc.m_reconnect_wake_taken);
    }

    // liveness: take and stop from two threads never hang, and never leave it held
    @Test
    public void r34_b2_take_and_stop_from_two_threads_never_hang_or_leave_it_held() throws Exception {
        for (int i = 0; i < 200; i++) {
            final svc_x svc = svc();
            parked_loop(svc);
            final Thread a = new Thread(() -> svc.reconnect_wake(true));
            final Thread b = new Thread(svc::stop_auto_reconnect_thread);
            a.start();
            b.start();
            a.join(5000);
            b.join(5000);
            assertFalse("hung", a.isAlive() || b.isAlive());
            assertFalse("held after the stop, pass " + i + ": " + svc.lock, svc.held);
        }
    }

    // ---- R34-B3 ----
    @Test
    public void r34_b3_a_lost_link_takes_the_reconnect_lock_before_it_lets_the_links_lock_go() throws Exception {
        final svc_x svc = svc();
        start_pump();
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, true), 1);
        try {
            assertTrue("the link is up", test_review_ux9.wait_until(svc::is_bt_connected, 5000));
            final int from = svc.lock.size();
            svc.receiver_on = false;
            svc.links.get(svc.links.size() - 1).lost();
            assertTrue("premise: held for the retries: " + svc.lock, test_review_ux9.wait_until(() -> svc.held, 5000));
            final List<String> after;
            synchronized (svc.lock) {
                after = new ArrayList<>(svc.lock.subList(from, svc.lock.size()));
            }
            assertTrue("premise: the link's lock was let go: " + after, after.contains("link off"));
            assertTrue("no wake lock at all between the link's release and the reconnect lock's take: " + after,
                    after.indexOf("hold") < after.indexOf("link off"));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
        assertFalse(svc.held);
    }
}
