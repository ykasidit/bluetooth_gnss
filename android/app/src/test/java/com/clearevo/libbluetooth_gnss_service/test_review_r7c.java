package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.After;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Review round R7, reviewer C: the Java service over days to months. Each test failed on the
 * base (cad069d) for the reason its comment gives; the *_guard tests pass on it.
 */
public class test_review_r7c {

    @After
    public void tidy() {
        test_review_ux6.on_connect = null;
        Log.logObserver = null;
        bluetooth_gnss_service.g_last_end_reason = "";
        bluetooth_gnss_service.g_last_end_ts = 0;
    }

    // a link whose connect() only ends when released and whose close() blocks like it; close()
    // runs once, as rfcomm_conn_mgr's and stream_conn's do (m_close_started)
    static final class wedged_link implements gnss_link {
        final CountDownLatch release;
        final AtomicBoolean close_started = new AtomicBoolean(false);

        wedged_link(CountDownLatch release) {
            this.release = release;
        }

        @Override
        public void connect() throws Exception {
            test_review_r4c.fake_link.await(release);
            throw new IOException("read failed, socket might closed or timeout, read ret: -1");
        }

        @Override
        public boolean is_connected() {
            return false;
        }

        @Override
        public boolean is_conn_state_watcher_alive() {
            return false;
        }

        @Override
        public void add_send_buffer(byte[] buffer) {
        }

        @Override
        public void close() {
            if (close_started.getAndSet(true))
                return;
            test_review_r4c.fake_link.await(release); // the stack does not answer
        }
    }

    public static class svc_wedged extends test_review_ux9.svc9 {
        public List<wedged_link> links;
        public volatile CountDownLatch release;

        @Override
        gnss_link stream_link(String source, Map<String, Object> args, Context ctx) {
            final wedged_link l = new wedged_link(release);
            links.add(l);
            return l;
        }
    }

    static svc_wedged wedged() throws Exception {
        final svc_wedged svc = (svc_wedged) test_review_ux8.svc(svc_wedged.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.fg = Collections.synchronizedList(new ArrayList<>());
        svc.wake = Collections.synchronizedList(new ArrayList<>());
        svc.links = Collections.synchronizedList(new ArrayList<>());
        svc.release = new CountDownLatch(1);
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        return svc;
    }

    static int alive(String name) {
        int n = 0;
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.isAlive() && name.equals(t.getName()))
                n++;
        }
        return n;
    }

    // ---- R7-C1 ----
    // bluetooth_gnss_service.java close_link() (R6-C1): a close that the stack does not answer
    // is "left to end on its own" on a daemon thread, and close() then forgets the connect
    // thread (m_connect_thread = null). Nothing counts either of them: connect_give_up's bound
    // (CONNECT_ABANDONED_MAX, R5-C3) only sees tries the watchdog gave up. So on a stack that
    // answers neither connect() nor close(), every Disconnect + Connect (the person, or Tasker's
    // CONNECT / DISCONNECT at ignition on / off) leaves two more threads for good: the hung
    // closer and its connect thread, each holding its manager. The same bound applies now:
    // while CONNECT_ABANDONED_MAX closers are still alive a start opens no new link.
    @Test
    public void a_stack_that_never_answers_close_leaves_a_bounded_number_of_threads() throws Exception {
        final svc_wedged svc = wedged();
        final int before = alive("link_close");
        final int cycles = bluetooth_gnss_service.CONNECT_ABANDONED_MAX + 4;
        try {
            for (int i = 0; i < cycles; i++) {
                final int had = svc.links.size();
                svc.connect(test_review_r4c.args(false));
                if (svc.links.size() == had)
                    continue; // refused: no new link, no new thread
                assertTrue("premise: a connect try is in flight", test_review_ux9.wait_until(svc::is_trying_bt_connect, 5000));
                svc.close(); // the person's Disconnect; waits LINK_CLOSE_WAIT_MS for the wedged close
                assertFalse("the session is over for the service", svc.is_trying_bt_connect());
            }
            final int hung = alive("link_close") - before;
            assertTrue(cycles + " Disconnect + Connect cycles on a stack that answers neither connect() nor close() left " + hung
                    + " link_close threads alive (and as many connect threads): one pair per cycle, no bound; the bound is "
                    + bluetooth_gnss_service.CONNECT_ABANDONED_MAX, hung <= bluetooth_gnss_service.CONNECT_ABANDONED_MAX);
            assertEquals("no link was opened past the bound", bluetooth_gnss_service.CONNECT_ABANDONED_MAX, svc.links.size());
            assertFalse("a refused start is not a try in flight", svc.is_trying_bt_connect());
        } finally {
            svc.release.countDown();
        }
        // the stack answers again: the hung closers end and a start opens a link as before
        assertTrue("the closers ended once the stack answered", test_review_ux9.wait_until(() -> alive("link_close") - before <= 0, 5000));
        final int had = svc.links.size();
        svc.release = new CountDownLatch(1);
        try {
            svc.connect(test_review_r4c.args(false));
            assertEquals("a start after the stack recovered opens a link", had + 1, svc.links.size());
            assertTrue("and its try is in flight", test_review_ux9.wait_until(svc::is_trying_bt_connect, 5000));
        } finally {
            svc.release.countDown();
        }
    }

    // a stack that answers close (every healthy one): any number of Disconnect + Connect cycles
    // during a connect leave no closer behind and are never refused
    @Test
    public void disconnects_during_a_connect_on_a_healthy_stack_are_never_refused_guard() throws Exception {
        final svc_wedged svc = wedged();
        final int before = alive("link_close");
        final int cycles = bluetooth_gnss_service.CONNECT_ABANDONED_MAX * 3;
        for (int i = 0; i < cycles; i++) {
            svc.release = new CountDownLatch(1);
            svc.connect(test_review_r4c.args(false));
            assertEquals("cycle " + i + " opened its link", i + 1, svc.links.size());
            assertTrue("premise: a connect try is in flight", test_review_ux9.wait_until(svc::is_trying_bt_connect, 5000));
            final Thread ct = svc.m_connect_thread;
            final CountDownLatch rel = svc.release;
            // the stack answers the close 50 ms after it was asked
            final Thread stack = new Thread(() -> {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    // released below either way
                }
                rel.countDown();
            }, "r7c_stack");
            stack.start();
            svc.close();
            stack.join(5000);
            ct.join(5000);
            assertFalse("the connect thread ended", ct.isAlive());
        }
        assertTrue("no closer left behind", test_review_ux9.wait_until(() -> alive("link_close") - before <= 0, 5000));
    }
}
