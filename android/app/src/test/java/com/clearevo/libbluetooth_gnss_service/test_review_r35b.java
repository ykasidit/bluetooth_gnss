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
 * Review round R35, reviewer B: regressions of R34-B (the reconnect wake lock's static lock,
 * the release at the auto-reconnect loop's end, the take before the link's lock goes).
 *
 * R35-B1  R34-B1's release at the loop's end tested "m_auto_reconnect_thread == this &&
 * !m_auto_reconnect" on the loop's thread OUTSIDE the lock RECONNECT_WAKE and released
 * afterwards. A start with auto-reconnect on that came between the test and the release (the
 * main thread: stop the old loop, start a new one, its first try fails and takes the lock for
 * the new outage) had its lock released by the old loop. Failed on 4591cda: two releases, the
 * second one after the new outage's take. Needs the old loop's thread held up between two
 * statements for a whole connect try: remote on a phone, and the next failed try takes the
 * lock again.
 */
public class test_review_r35b {

    public static class svc_y extends test_review_r34b.svc_x {
        public volatile Thread stall; // this thread's release waits for go
        public CountDownLatch at_release, go; // set in svc(): the service is built without its constructor

        @Override
        void reconnect_wake(boolean want) {
            if (!want && Thread.currentThread() == stall) {
                at_release.countDown();
                // a thread held up between two statements: the stop's interrupt does not move it
                final long end = System.nanoTime() + 20_000_000_000L;
                while (go.getCount() > 0 && System.nanoTime() < end) {
                    try {
                        go.await(100, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException e) {
                        // still held up
                    }
                }
            }
            super.reconnect_wake(want);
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

    static svc_y svc() throws Exception {
        final svc_y svc = (svc_y) test_review_ux8.svc(svc_y.class, bluetooth_gnss_service.SOURCE_TCP);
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

    // a start on the main thread, between two tries
    static void start_between_tries(svc_y svc, boolean auto, int id) throws Exception {
        final AtomicBoolean started = new AtomicBoolean();
        assertTrue("premise: start " + id + " was taken up", test_review_ux9.wait_until(() -> {
            test_review_r34b.post(() -> {
                if (started.get() || svc.link_busy())
                    return;
                started.set(true);
                try {
                    test_review_ux9.start(svc, test_review_ux9.tcp_args(1, auto), id);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            return started.get();
        }, 10_000));
    }

    @Test
    public void r35_b1_an_old_loops_end_does_not_release_the_next_outages_lock() throws Exception {
        final svc_y svc = svc();
        start_pump();
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, true), 1);
        try {
            assertTrue("premise: held while auto-reconnect retries: " + svc.lock, test_review_ux9.wait_until(() -> svc.held, 10_000));
            final Thread old = svc.m_auto_reconnect_thread;
            svc.stall = old;
            // Tasker CONNECT with auto-reconnect off: the old loop ends on its own (R34-B1)
            start_between_tries(svc, false, 2);
            assertTrue("premise: the old loop came to its release", svc.at_release.await(5, TimeUnit.SECONDS));
            assertTrue("premise: the one connect of start 2 failed", test_review_ux9.wait_until(() -> !svc.is_trying_bt_connect(), 5000));
            // ... and right then a start with auto-reconnect on: a new loop, a new outage
            start_between_tries(svc, true, 3);
            // 4591cda: the new outage's take comes while the old loop still stands before its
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
            assertEquals("the old loop's end released the next outage's lock (held again only at the next failed try): " + seen,
                    Arrays.asList("hold", "release", "hold"), seen);
            assertTrue(svc.held);
        } finally {
            svc.go.countDown();
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
        assertFalse(svc.held);
    }
}
