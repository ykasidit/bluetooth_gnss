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
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Review round R36, reviewer B: regressions of R35-B (the auto-reconnect loop's end tests and
 * releases the reconnect wake lock under RECONNECT_WAKE).
 *
 * R36-B1  R35-B1 moved the test of the loop's normal end under the lock, but the loop's catch
 * (the loop threw) still tested "m_auto_reconnect_thread == this" OUTSIDE the lock and released
 * afterwards. A start with auto-reconnect on that came between the two (the main thread: stop
 * the old loop, start a new one, its first try fails and takes the lock for the new outage) had
 * its lock released by the old loop. Failed on 7ea8c22: hold, release, hold, release - the last
 * one the old loop's, after the new outage's take. Needs the loop to throw and its thread held
 * up between two statements for a whole connect try: remote on a phone, and the next failed try
 * takes the lock again.
 */
public class test_review_r36b {

    public static class svc_z extends test_review_r35b.svc_y {
        public volatile Thread boom; // this loop's next pass throws

        @Override
        void connect_watch(long now_ns) {
            if (Thread.currentThread() == boom)
                throw new IllegalStateException("test: the loop throws");
            super.connect_watch(now_ns);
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

    static svc_z svc() throws Exception {
        final svc_z svc = (svc_z) test_review_ux8.svc(svc_z.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.links = Collections.synchronizedList(new ArrayList<>());
        svc.lock = Collections.synchronizedList(new ArrayList<>());
        svc.receiver_on = false;
        svc.at_release = new CountDownLatch(1);
        svc.go = new CountDownLatch(1);
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        test_review_ux3.set(svc, "m_reconnect_ms_test", 50L);
        test_review_ux3.set(svc, "m_created_ns", System.nanoTime());
        return svc;
    }

    // a start with auto-reconnect on, on the main thread, between two tries
    static void start_between_tries(svc_z svc, int id) throws Exception {
        final AtomicBoolean started = new AtomicBoolean();
        assertTrue("premise: start " + id + " was taken up", test_review_ux9.wait_until(() -> {
            test_review_r34b.post(() -> {
                if (started.get() || svc.link_busy())
                    return;
                started.set(true);
                try {
                    test_review_ux9.start(svc, test_review_ux9.tcp_args(1, true), id);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            return started.get();
        }, 10_000));
    }

    @Test
    public void r36_b1_a_loop_that_threw_does_not_release_the_next_outages_lock() throws Exception {
        final svc_z svc = svc();
        start_pump();
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, true), 1);
        try {
            assertTrue("premise: held while auto-reconnect retries: " + svc.lock, test_review_ux9.wait_until(() -> svc.held, 10_000));
            final Thread old = svc.m_auto_reconnect_thread;
            svc.stall = old;
            svc.boom = old; // its next pass throws: the loop's catch
            assertTrue("premise: the old loop came to its catch's release", svc.at_release.await(5, TimeUnit.SECONDS));
            assertTrue("premise: the old loop is still the current one", svc.m_auto_reconnect_thread == old);
            // ... and right then a start with auto-reconnect on: a new loop, a new outage
            start_between_tries(svc, 2);
            // 7ea8c22: the new outage's take comes while the old loop still stands before its
            // release; fixed: the main thread waits for the old loop (no second hold yet)
            test_review_ux9.wait_until(() -> Collections.frequency(svc.lock, "hold") >= 2, 1500);
            svc.go.countDown();
            old.join(5000);
            assertFalse("premise: the old loop ended", old.isAlive());
            assertTrue("premise: the new outage has its lock: " + svc.lock,
                    test_review_ux9.wait_until(() -> Collections.frequency(svc.lock, "hold") >= 2 && svc.held, 5000));
            assertTrue("premise: the new loop retries", svc.m_auto_reconnect_thread != old && svc.session_live());
            Thread.sleep(300); // a few more failed tries
            final List<String> seen;
            synchronized (svc.lock) {
                seen = new ArrayList<>(svc.lock);
            }
            seen.removeIf(x -> x.startsWith("link "));
            assertEquals("the old loop's catch released the next outage's lock (held again only at the next failed try): " + seen,
                    Arrays.asList("hold", "release", "hold"), seen);
            assertTrue(svc.held);
        } finally {
            svc.go.countDown();
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
        assertFalse(svc.held);
    }

    // a loop that threw while it was the current one still lets the outage's lock go
    @Test
    public void r36_b1_a_loop_that_threw_on_its_own_releases_the_lock() throws Exception {
        final svc_z svc = svc();
        start_pump();
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, true), 1);
        try {
            assertTrue("premise: held while auto-reconnect retries: " + svc.lock, test_review_ux9.wait_until(() -> svc.held, 10_000));
            final Thread old = svc.m_auto_reconnect_thread;
            svc.boom = old;
            old.join(5000);
            assertFalse("premise: the loop ended", old.isAlive());
            assertFalse("nothing retries: the lock is let go: " + svc.lock, svc.held);
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
        assertFalse(svc.held);
    }

    // a loop that threw after a stop forgot it releases nothing (the stop already did)
    @Test
    public void r36_b1_a_forgotten_loop_that_threw_releases_nothing() throws Exception {
        final svc_z svc = svc();
        final Thread other = new Thread(() -> {
        });
        svc.m_reconnect_wake_taken = true;
        svc.held = true;
        svc.m_auto_reconnect_thread = other;
        svc.reconnect_wake_loop_threw(Thread.currentThread());
        assertTrue("another loop is the current one: its lock stays: " + svc.lock, svc.held);
        svc.reconnect_wake_loop_threw(other);
        assertFalse(svc.held);
    }
}
