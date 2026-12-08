package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Review round R6, reviewer C: the Java service over days to months. Each test failed on the
 * base (207bb52) for the reason its comment gives; the *_guard tests pass on it.
 */
public class test_review_r6c {

    @After
    public void tidy() {
        test_review_ux6.on_connect = null;
        Log.logObserver = null;
        bluetooth_gnss_service.g_last_end_reason = "";
        bluetooth_gnss_service.g_last_end_ts = 0;
    }

    // ---- R6-C1 ----
    // bluetooth_gnss_service.java close() (:1482 on the base): "g_rfcomm_mgr.close()" on the
    // caller's thread. The person's Disconnect (and Cancel on the Connecting screen) runs close()
    // on the main thread; rfcomm_conn_mgr.close() calls BluetoothSocket.close() (and
    // BluetoothGatt.disconnect()/close()), which are binder calls into the Bluetooth stack. With
    // a connect in flight on a stack that is wedged (the case connect_give_up already closes off
    // the main thread for: "a wedged stack may block it too") that call does not return, and the
    // main thread with it: the app stops responding to the very tap meant to get out of the hung
    // connect. Bounded: the link is closed off the caller's thread and waited for at most
    // LINK_CLOSE_WAIT_MS.
    // a link whose connect() only ends when released, and whose close() blocks like it
    static final class stuck_link implements gnss_link {
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch close_entered = new CountDownLatch(1);
        final AtomicInteger closes = new AtomicInteger();
        volatile Thread closer;
        volatile boolean close_blocks = true;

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
            closes.incrementAndGet();
            closer = Thread.currentThread();
            close_entered.countDown();
            if (close_blocks)
                test_review_r4c.fake_link.await(release); // the stack does not answer
            else
                release.countDown(); // closing the socket ends the blocked connect()
        }
    }

    public static class svc_stuck extends test_review_ux9.svc9 {
        public List<stuck_link> links;
        public volatile boolean close_blocks;

        @Override
        gnss_link stream_link(String source, Map<String, Object> args, Context ctx) {
            final stuck_link l = new stuck_link();
            l.close_blocks = close_blocks;
            links.add(l);
            return l;
        }
    }

    static svc_stuck stuck(boolean close_blocks) throws Exception {
        final svc_stuck svc = (svc_stuck) test_review_ux8.svc(svc_stuck.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.fg = Collections.synchronizedList(new ArrayList<>());
        svc.wake = Collections.synchronizedList(new ArrayList<>());
        svc.links = Collections.synchronizedList(new ArrayList<>());
        svc.close_blocks = close_blocks;
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        return svc;
    }

    @Test
    public void a_disconnect_during_a_hung_connect_does_not_block_its_caller() throws Exception {
        final svc_stuck svc = stuck(true);
        svc.connect(test_review_r4c.args(false));
        assertTrue("premise: a connect try is in flight", test_review_ux9.wait_until(() -> svc.links.size() == 1 && svc.is_trying_bt_connect(), 5000));
        final stuck_link l = svc.links.get(0);
        final Thread main = new Thread(svc::close, "r6c_main"); // the person's Disconnect
        main.start();
        try {
            assertTrue("premise: the link's close() was called", l.close_entered.await(5, TimeUnit.SECONDS));
            main.join(5000);
            assertFalse("close() of the service is still blocked 5 s after the Disconnect, inside the link's close() (called on thread \""
                    + l.closer.getName() + "\"): on a phone this is the main thread, the app does not respond", main.isAlive());
            assertFalse("the session is over for the service: not trying", svc.is_trying_bt_connect());
            assertTrue("closing", svc.closing);
        } finally {
            l.release.countDown();
            main.join(5000);
        }
    }

    // a close that answers (every healthy stack) still ends before the service's close() returns:
    // the old socket is closed before a Connect right after the Disconnect opens the next one
    @Test
    public void a_disconnect_during_a_connect_closes_the_link_before_it_returns_guard() throws Exception {
        final svc_stuck svc = stuck(false);
        svc.connect(test_review_r4c.args(false));
        assertTrue("premise: a connect try is in flight", test_review_ux9.wait_until(() -> svc.links.size() == 1 && svc.is_trying_bt_connect(), 5000));
        final stuck_link l = svc.links.get(0);
        final Thread ct = svc.m_connect_thread;
        svc.close();
        assertTrue("the link's close() ran before the service's close() returned", l.closes.get() >= 1 && l.release.getCount() == 0);
        ct.join(5000);
        assertFalse("the connect thread ended", ct.isAlive());
        final Runnable r = test_review_r5c.end_report();
        assertTrue("the stopped try posted its end report", r != null);
        assertEquals("the person's own stop", Boolean.TRUE, test_review_ux3.captured(r, "by_user"));
    }

    // ---- R6-C2 ----
    // stream_conn.java connect() (USB, TCP): R5-C2 closes a pair opened after close() ran, checked
    // BEFORE m_cb.on_rfcomm_connected() and before the writer and reader threads exist. A
    // close() that runs after that check and before "m_writer = w" (the callback takes the
    // service's wake lock and posts the notification: the widest step of connect()) finds no
    // writer and no reader, and runs once. The reader ends on its own (it reads "closed"); the
    // writer thread was started after its only closer ran and polls its queue once a second
    // for good, holding the closed stream and the queue: one thread per Disconnect / give-up /
    // link loss that lands there.
    @Test
    public void a_stream_link_closed_while_it_reports_connected_leaves_no_writer_thread() throws Exception {
        final stream_conn[] conn = new stream_conn[1];
        final rfcomm_conn_callbacks cb = new rfcomm_conn_callbacks() {
            @Override
            public void on_rfcomm_connected() {
                // the main thread's half of the race: Disconnect while the link reports connected
                final Thread t = new Thread(() -> conn[0].close(), "r6c_disconnect");
                t.start();
                try {
                    t.join(5000);
                } catch (InterruptedException e) {
                    // the test fails below
                }
            }

            @Override
            public void on_rfcomm_disconnected() {
            }

            @Override
            public void on_target_tcp_connected() {
            }

            @Override
            public void on_target_tcp_disconnected() {
            }

            @Override
            public void on_read_object(org.json.JSONObject object) {
            }
        };
        final InputStream never = new InputStream() {
            volatile boolean closed;

            @Override
            public synchronized int read() throws IOException {
                while (!closed) {
                    try {
                        wait(50);
                    } catch (InterruptedException e) {
                        throw new IOException("interrupted");
                    }
                }
                throw new IOException("closed");
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                return read();
            }

            @Override
            public void close() {
                closed = true;
            }
        };
        conn[0] = new stream_conn("tcp", on_opening -> new stream_conn.pair(never, new ByteArrayOutputStream(), null), cb, (buf, n, hint) -> "[]");
        try {
            conn[0].connect();
        } catch (Exception e) {
            // closed while connecting: a failed connect is a fine answer too
        }
        final Thread w = conn[0].m_writer, r = conn[0].m_reader;
        if (r != null)
            r.join(5000);
        assertTrue("premise: the reader ended on its own", r == null || !r.isAlive());
        if (w != null)
            w.join(3000);
        assertTrue("the writer thread started after close() ran is still alive 3 s later (it polls its queue for good)", w == null || !w.isAlive());
        assertFalse("not connected", conn[0].is_connected());
    }
}
