package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Review round R5, reviewer C: the Java service over days to months. Each test failed on the
 * base (2226f51) for the reason its comment gives; the *_guard tests pass on it.
 */
public class test_review_r5c {

    volatile Thread pump;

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
                        Thread.sleep(5);
                } catch (Throwable tr) {
                    // a posted runnable that needs a phone
                }
            }
        }, "r5c_main");
        pump = t;
        t.start();
    }

    @After
    public void stop_pump() throws Exception {
        final Thread t = pump;
        pump = null;
        if (t != null)
            t.join(3000);
        test_review_ux6.on_connect = null;
        Log.logObserver = null;
        bluetooth_gnss_service.g_last_end_reason = "";
        bluetooth_gnss_service.g_last_end_ts = 0;
    }

    // ---- R5-C1 ----
    // bluetooth_gnss_service.java:416 (connect_session: m_link_gen++ and the closing /
    // m_link_lost resets BEFORE the busy check at :429). The auto-reconnect loop posts
    // connect() to the main thread and sleeps the reconnect interval (5 s at the least); when
    // the main thread is held longer than that (a slow Bluetooth call on it, a busy device) the
    // next pass posts a second one and both run in a row: the first starts the connect thread
    // with generation N, the second bumps the generation to N+1 and returns ("already
    // connecting"). The live thread then no longer owns its link: when that link is lost it
    // "ended after a newer link started - not reported": no end reason, no notification from
    // the thread, the failure not counted. The second connect() must change nothing.
    // the end-of-session runnable the connect thread posted (it captures by_user), or null.
    // On a JVM it cannot run to its end (is_bluetooth_on() is an android.jar stub).
    static Runnable end_report() throws Exception {
        synchronized (test_review_ux5.posted) {
            for (Runnable r : test_review_ux5.posted)
                if (test_review_ux3.captured(r, "by_user") != null)
                    return r;
        }
        return null;
    }

    // no pump here: what the service posts stays in the list to be read
    static test_review_r4c.svc_hang connected_then_second_connect() throws Exception {
        final test_review_r4c.svc_hang svc = test_review_r4c.svc(test_review_r4c.OK);
        svc.connect(test_review_r4c.args(false));
        assertTrue("the link is up", test_review_ux9.wait_until(() -> svc.links.size() == 1 && svc.is_bt_connected(), 5000));
        svc.connect(test_review_r4c.args(false)); // the queued duplicate: a session is connected
        assertEquals("no second link", 1, svc.links.size());
        assertTrue("still connected", svc.is_bt_connected());
        Thread.sleep(200);
        synchronized (test_review_ux5.posted) {
            test_review_ux5.posted.clear();
        }
        svc.wake.clear();
        return svc;
    }

    @Test
    public void a_second_connect_while_busy_leaves_the_live_link_its_end_report() throws Exception {
        final test_review_r4c.svc_hang svc = connected_then_second_connect();
        try {
            final int gen = svc.m_link_gen;
            final Thread ct = svc.m_connect_thread;
            svc.on_rfcomm_disconnected(); // the receiver went away: what the manager's watcher calls
            ct.join(5000);
            assertFalse("the connect thread ended", ct.isAlive());
            final Runnable r = end_report();
            assertTrue("the lost link's connect thread posted no end report (end reason + notification); link generation now " + gen
                    + "; wake lock calls " + svc.wake, r != null);
            assertEquals("a lost link, not the person's stop", Boolean.FALSE, test_review_ux3.captured(r, "by_user"));
        } finally {
            svc.close();
        }
    }

    // the person's Disconnect after a queued duplicate connect ran is still theirs
    @Test
    public void a_disconnect_after_a_second_connect_is_the_persons() throws Exception {
        final test_review_r4c.svc_hang svc = connected_then_second_connect();
        try {
            final Thread ct = svc.m_connect_thread;
            svc.close();
            ct.join(5000);
            assertFalse("the connect thread ended", ct.isAlive());
            final Runnable r = end_report();
            assertTrue("the stopped link's connect thread posted no end report", r != null);
            assertEquals("the person's own stop", Boolean.TRUE, test_review_ux3.captured(r, "by_user"));
        } finally {
            svc.close();
        }
    }

    // ---- R5-C3 ----
    // bluetooth_gnss_service.java connect_give_up (R4-C1): a try given up after its bound is
    // forgotten and the next auto-reconnect pass starts a new one. On a Bluetooth stack so wedged
    // that closing the socket does not end connect() (the case R4's own second test stands for)
    // every given-up try leaves its connect thread, socket and manager behind for good: one per
    // bound + reconnect interval (about 1150 a day at 60 s + 15 s), no number stated anywhere,
    // until the process cannot start a thread. Bounded: no new try while 8 given-up ones live.
    public static class svc_wedged extends test_review_r4c.svc_hang {
        public volatile int wedged_first; // links that never return; later ones connect

        @Override
        gnss_link stream_link(String source, java.util.Map<String, Object> args, android.content.Context ctx) {
            final test_review_r4c.fake_link l = new test_review_r4c.fake_link(this, links.size() < wedged_first ? test_review_r4c.WEDGED : test_review_r4c.OK);
            links.add(l);
            return l;
        }
    }

    static svc_wedged wedged(int n) throws Exception {
        final svc_wedged svc = (svc_wedged) test_review_ux8.svc(svc_wedged.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.fg = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        svc.wake = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        svc.links = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        svc.wedged_first = n;
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        test_review_ux3.set(svc, "m_reconnect_ms_test", 50L);
        test_review_ux3.set(svc, "m_connect_give_up_ms_test", 100L);
        return svc;
    }

    static int live(svc_wedged svc) {
        int n = 0;
        synchronized (svc.links) {
            for (test_review_r4c.fake_link l : svc.links)
                if (!l.returned)
                    n++;
        }
        return n;
    }

    static void release_all(svc_wedged svc) {
        synchronized (svc.links) {
            for (test_review_r4c.fake_link l : svc.links)
                l.release.countDown();
        }
    }

    @Test
    public void given_up_connect_threads_that_never_end_are_bounded() throws Exception {
        final svc_wedged svc = wedged(1000);
        test_review_ux3.set(svc, "m_auto_reconnect", true);
        start_pump();
        svc.start_auto_reconnect_thread(test_review_r4c.args(true));
        try {
            assertTrue("tries are made", test_review_ux9.wait_until(() -> svc.links.size() >= 9, 10000));
            Thread.sleep(3000); // 20 more bounds + passes
            final int stuck = live(svc);
            assertTrue("after about 30 bounds on a stack whose connect() never returns, " + stuck
                    + " connect threads are blocked in connect() at once (" + svc.links.size() + " tries made); the bound is 8 given up + the one trying", stuck <= 9);
            // one of them ends at last: trying goes on (a refusal that can repeat must re-admit)
            final int made = svc.links.size();
            svc.links.get(0).release.countDown();
            assertTrue("no new try after a given-up one ended: " + svc.links.size() + " tries", test_review_ux9.wait_until(() -> svc.links.size() > made, 5000));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
            release_all(svc);
        }
    }

    // under the bound nothing changes: two wedged tries, then the third connects (guard)
    @Test
    public void a_few_wedged_tries_do_not_stop_the_next_one_guard() throws Exception {
        final svc_wedged svc = wedged(2);
        test_review_ux3.set(svc, "m_auto_reconnect", true);
        start_pump();
        svc.start_auto_reconnect_thread(test_review_r4c.args(true));
        try {
            assertTrue("the third try connected; tries: " + svc.links.size(),
                    test_review_ux9.wait_until(() -> svc.links.size() == 3 && svc.is_bt_connected(), 8000));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
            release_all(svc);
        }
    }

    // ---- R5-C2 ----
    // stream_conn.java:64-80 (connect) with :144-147 (close runs once). close() during the
    // opener (the person's Disconnect, the connect watchdog, a second start while a USB open
    // is in its control transfers) finds no pair yet and closes only what the opener handed
    // over; when the opener then returns, connect() sees `closed`, throws, and its catch calls
    // close() again - which returns at once (m_close_started). The pair just opened is never
    // closed: for USB the UsbDeviceConnection with its claimed interface and the registered
    // detach receiver stay for the life of the process (one per such stop).
    @Test
    public void a_link_opened_after_close_is_closed() throws Exception {
        final CountDownLatch in_open = new CountDownLatch(1), go = new CountDownLatch(1);
        final AtomicInteger closes = new AtomicInteger();
        final stream_conn c = new stream_conn("usb", on -> {
            in_open.countDown(); // nothing for on_opening: USB and the demo file have nothing to hand over
            go.await();
            return new stream_conn.pair(new ByteArrayInputStream(new byte[0]), new ByteArrayOutputStream(), closes::incrementAndGet);
        }, null, null);
        final Throwable[] thrown = {null};
        final Thread t = new Thread(() -> {
            try {
                c.connect();
            } catch (Throwable tr) {
                thrown[0] = tr;
            }
        });
        t.start();
        assertTrue(in_open.await(3, TimeUnit.SECONDS));
        c.close();
        go.countDown();
        t.join(5000);
        assertFalse(t.isAlive());
        assertTrue("connect() failed: " + thrown[0], thrown[0] != null);
        assertFalse(c.is_connected());
        assertEquals("the device the opener opened after close() was closed this many times", 1, closes.get());
    }

    // a link closed after it came up: its device closed once, however often close() runs (guard)
    @Test
    public void a_link_closed_after_it_came_up_is_closed_once_guard() throws Exception {
        final AtomicInteger closes = new AtomicInteger();
        final CountDownLatch hold = new CountDownLatch(1);
        final stream_conn c = new stream_conn("usb", on -> new stream_conn.pair(new java.io.InputStream() {
            @Override
            public int read() {
                try {
                    hold.await();
                } catch (InterruptedException e) {
                    // closed
                }
                return -1;
            }
        }, new ByteArrayOutputStream(), closes::incrementAndGet), null, null);
        c.connect();
        assertTrue(c.is_connected());
        c.close();
        c.close();
        hold.countDown();
        assertEquals(1, closes.get());
    }
}
