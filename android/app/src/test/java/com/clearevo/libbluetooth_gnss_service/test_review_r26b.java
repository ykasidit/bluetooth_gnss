package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Review round R26, reviewer B: the Classic connect order after R25-B1, over the real
 * rfcomm_conn_mgr and a fake BluetoothSocket.
 */
public class test_review_r26b {

    PrintStream out0;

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
    }

    @After
    public void close() throws Exception {
        test_review_ux6.out_hook = null;
        test_review_ux6.on_connect = null;
        test_review_ux6.close_hook = null;
        System.setOut(out0);
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    // ---- R26-B1 ----
    // R25-B1 moved on_rfcomm_connected() from right behind the "closed while connecting" check
    // to after the streams, the writer start and the 100 ms writer check, without a check of its
    // own. close() (the person's Disconnect, the connect watchdog) sets `closed` first and ends
    // the writer last, after BluetoothSocket.close(): a close that began after the socket
    // connected and is still in the socket's close when the 100 ms end finds the writer alive,
    // and the service is told "connected" by a link its owner has closed (wake lock taken,
    // "Connected" notification and open-app posted, link-up time set after the Disconnect).
    @Test
    public void a_classic_link_closed_while_it_is_set_up_never_reports_connected() throws Exception {
        final test_review_ux6.counting_cb cb = new test_review_ux6.counting_cb();
        final rfcomm_conn_mgr mgr = test_review_ux7.classic(cb);
        final CountDownLatch in_sock_close = new CountDownLatch(1), release = new CountDownLatch(1);
        test_review_ux6.close_hook = () -> {
            in_sock_close.countDown();
            try {
                release.await(10, TimeUnit.SECONDS); // a Bluetooth stack that takes its time to close
            } catch (InterruptedException e) {
                // released
            }
        };
        final Thread[] closer = new Thread[1];
        final boolean[] premise = new boolean[1];
        // getOutputStream() runs after the socket connected and after the "closed" check
        test_review_ux6.out_hook = () -> {
            closer[0] = new Thread(mgr::close, "r26b_disconnect");
            closer[0].start();
            try {
                premise[0] = in_sock_close.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                // premise stays false
            }
            return new ByteArrayOutputStream();
        };
        Exception thrown = null;
        try {
            mgr.connect();
        } catch (Exception e) {
            thrown = e;
        } finally {
            release.countDown();
        }
        assertTrue("premise: close() was inside the socket's close while connect() went on", premise[0]);
        closer[0].join(5000);
        assertEquals("a link its owner closed during set-up told the service it was connected", 0, cb.connected.get());
        assertNotNull("connect() on a closed link fails", thrown);
        assertEquals(0, cb.lost.get());
        assertTrue("no watcher is left behind", test_review_ux9.wait_until(() -> !mgr.is_conn_state_watcher_alive(), 5000));
    }

    // negative: a close that comes after the link reported connected is not a failed connect
    @Test
    public void a_classic_link_closed_after_it_reported_is_a_link_that_was_up() throws Exception {
        final test_review_ux6.counting_cb cb = new test_review_ux6.counting_cb();
        final rfcomm_conn_mgr mgr = test_review_ux7.classic(cb);
        mgr.connect();
        assertEquals(1, cb.connected.get());
        assertTrue(mgr.is_connected() && mgr.is_conn_state_watcher_alive());
        mgr.close();
        assertTrue(test_review_ux9.wait_until(() -> !mgr.is_conn_state_watcher_alive(), 5000));
        assertEquals("the owner's close is not a loss", 0, cb.lost.get());
        assertEquals(1, cb.connected.get());
    }
}
