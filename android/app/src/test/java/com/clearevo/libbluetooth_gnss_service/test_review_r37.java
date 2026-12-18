package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;


import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Review round R37, from a trace of a real phone over Bluetooth Classic.
 *
 * R37-1: every failed connect in the trace was ONE BluetoothSocket.connect() throwing "read
 * failed, socket might closed or timeout" after 4-6.5 s, and the next tap (or the one after)
 * connected: the person tapped Connect 3-4 times. A Classic connect now makes up to
 * connect_retry.TRIES socket tries, a new socket each, connect_retry.GAP_MS apart, and only the
 * last failure is the connect's failure.
 *
 * R37-2: after a failed connect with auto-reconnect off nothing ended the started foreground
 * service: the trace has three days of "hb: service up ..., link down" lines until Android
 * killed the process. A started service with no session now leaves the foreground and stops
 * itself after bluetooth_gnss_service.IDLE_STOP_NS.
 *
 * The real rfcomm_conn_mgr and the real service over the fake BluetoothSocket of test_review_ux6.
 */
public class test_review_r37 {

    static final String READ_FAILED = "read failed, socket might closed or timeout, read ret: -1";

    PrintStream out0;
    ByteArrayOutputStream trace;
    volatile Thread pump;
    final AtomicInteger creates = new AtomicInteger(), connects = new AtomicInteger(), closes = new AtomicInteger();

    @Before
    public void open() throws Exception {
        out0 = System.out;
        trace = new ByteArrayOutputStream();
        System.setOut(new PrintStream(trace, true, "UTF-8"));
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        test_review_ux6.out_hook = null;
        test_review_ux6.on_connect = null;
        test_review_ux6.close_hook = closes::incrementAndGet;
        // a new socket each try: the fake's state is the socket's own
        test_review_ux6.step_hook = at -> {
            if (!"create".equals(at))
                return;
            creates.incrementAndGet();
            test_review_ux6.link_dead = new CountDownLatch(1);
            test_review_ux6.sock_closed.set(false);
        };
        connect_retry.gap_ms_test = 30;
        connect_evidence.probe_test = null; // no Bluetooth audio known: the three-try rule (R39-1 keeps it)
        bluetooth_gnss_service.g_last_end_reason = "";
    }

    @After
    public void close() throws Exception {
        Thread.sleep(300); // a closed session's connect thread posts its end report: not into the next test's list
        final Thread t = pump;
        pump = null;
        if (t != null)
            t.join(3000);
        test_review_ux6.out_hook = null;
        test_review_ux6.on_connect = null;
        test_review_ux6.close_hook = null;
        test_review_ux6.step_hook = null;
        connect_retry.gap_ms_test = 0;
        System.setOut(out0);
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    int lines_with(String what) throws Exception {
        int n = 0;
        for (String l : trace.toString("UTF-8").split("\n")) {
            if (l.contains(what))
                n++;
        }
        return n;
    }

    // the socket's connect fails the first `n` times (0 = never, -1 = always)
    void fail_first(int n) {
        connects.set(0);
        test_review_ux6.on_connect = () -> {
            final int k = connects.incrementAndGet();
            if (n < 0 || k <= n)
                throw new IOException(READ_FAILED);
        };
    }

    // ---- the pure rules ----

    @Test
    public void r37_1_rules_three_tries_then_no_more() {
        assertTrue("a first failure is tried again", connect_retry.again(1, false, 5000, 1500, false));
        assertTrue("a second failure is tried again", connect_retry.again(2, false, 12_000, 1500, false));
        assertFalse("the third failure is the connect's failure", connect_retry.again(3, false, 18_000, 1500, false));
        assertFalse(connect_retry.again(4, false, 0, 0, false));
        assertFalse("nothing was tried", connect_retry.again(0, false, 0, 0, false));
        assertFalse(connect_retry.again(-1, false, 0, 0, false));
    }

    @Test
    public void r37_1_rules_a_closed_link_or_a_spent_budget_ends_the_tries() {
        assertFalse("closed: Disconnect, the watchdog, onDestroy", connect_retry.again(1, true, 0, 0, false));
        assertFalse("past the budget no new try starts", connect_retry.again(1, false, connect_retry.BUDGET_MS, 1500, false));
        assertTrue(connect_retry.again(1, false, connect_retry.BUDGET_MS - 1, 1500, false));
        assertFalse("a clock that went back starts nothing", connect_retry.again(1, false, -1, 1500, false));
        // the budget, one more try and its gap stay under the service's connect watchdog
        assertTrue(connect_retry.BUDGET_MS + connect_retry.GAP_MS + 20_000 < bluetooth_gnss_service.CONNECT_GIVE_UP_NS / 1_000_000L);
    }

    @Test
    public void r37_1_rules_gap_and_texts() {
        assertEquals(1500, connect_retry.gap_ms(0, false, false));
        assertEquals(connect_retry.JVM_TEST_GAP_MS, connect_retry.gap_ms(0, true, false));
        assertEquals(700, connect_retry.gap_ms(700, false, false));
        assertEquals(1500, connect_retry.gap_ms(-5, false, false));
        final String line = connect_retry.try_line(1, new IOException("secret 12.345678"), 1500, false);
        assertEquals("connect: socket try 1 of 3 failed (IOException), trying again in 1500 ms", line);
        assertEquals("connect: socket try 2 of 3 failed (unknown), trying again in 20 ms", connect_retry.try_line(2, null, 20, false));
        assertEquals("Try 2 of 3", connect_retry.status_text(2, false));
        assertEquals("the notification's words are in the Japanese table", "試行 2 / 3", ui_text.t_in(ui_text.JA, "Try 2 of 3"));
    }

    // ---- the real manager ----

    static class cb_t extends test_review_ux6.counting_cb {
        final List<String> retries = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void on_connect_retry(int next_try, boolean audio) {
            retries.add(next_try + "/" + (audio ? "audio" : "3"));
        }
    }

    rfcomm_conn_mgr mgr(rfcomm_conn_callbacks cb) throws Exception {
        final rfcomm_conn_mgr m = test_review_ux7.classic(cb);
        creates.set(0);
        closes.set(0);
        return m;
    }

    @Test
    public void r37_1_two_failed_socket_tries_then_the_third_connects() throws Exception {
        final cb_t cb = new cb_t();
        final rfcomm_conn_mgr m = mgr(cb);
        fail_first(2);
        try {
            m.connect(); // on the base: threw at the first socket failure
            assertEquals("three sockets, a new one each try", 3, creates.get());
            assertEquals(3, connects.get());
            assertEquals("each failed try's socket was closed", 2, closes.get());
            assertEquals("told connected once", 1, cb.connected.get());
            assertEquals("each later try was announced", "[2/3, 3/3]", cb.retries.toString());
            assertTrue("the link is up on the third socket", m.is_connected());
            assertEquals("one trace line per failed try", 2, lines_with("connect: socket try"));
            assertEquals("no connect failure was written", 0, lines_with("connect() exception"));
            assertEquals(0, cb.lost.get());
        } finally {
            m.close();
        }
    }

    @Test
    public void r37_1_three_failed_socket_tries_are_one_failed_connect() throws Exception {
        final cb_t cb = new cb_t();
        final rfcomm_conn_mgr m = mgr(cb);
        fail_first(-1);
        final long t0 = System.nanoTime();
        try {
            m.connect();
            fail("three failed tries are a failed connect");
        } catch (IOException e) {
            assertEquals("the last try's own failure", READ_FAILED, e.getMessage());
        }
        assertTrue("two gaps were waited", System.nanoTime() - t0 >= 2 * 30 * 1_000_000L);
        assertEquals("three tries, no fourth", 3, creates.get());
        assertEquals(3, connects.get());
        assertEquals(0, cb.connected.get());
        assertEquals("two lines for the tries that were followed by another", 2, lines_with("connect: socket try"));
        assertEquals("one failure for the connect", 1, lines_with("connect() exception"));
        assertTrue("closed, no socket left", m.isClosed() && m.m_bluetooth_socket == null);
        assertEquals("no socket left open: every socket made was closed", 3, closes.get());
    }

    @Test
    public void r37_1_a_first_try_that_connects_makes_no_other() throws Exception {
        final cb_t cb = new cb_t();
        final rfcomm_conn_mgr m = mgr(cb);
        fail_first(0);
        try {
            m.connect();
            assertEquals(1, creates.get());
            assertEquals("[]", cb.retries.toString());
            assertEquals(0, lines_with("connect: socket try"));
        } finally {
            m.close();
        }
    }

    // runs connect() on its own thread; the result is the exception it ended with (null = connected)
    Thread connect_on_thread(rfcomm_conn_mgr m, AtomicReference<Throwable> end, CountDownLatch done) {
        final Thread t = new Thread(() -> {
            try {
                m.connect();
            } catch (Throwable tr) {
                end.set(tr);
            }
            done.countDown();
        }, "r37_connect");
        t.start();
        return t;
    }

    @Test
    public void r37_1_close_in_the_gap_between_two_tries_ends_the_connect_at_once() throws Exception {
        connect_retry.gap_ms_test = 20_000;
        final cb_t cb = new cb_t();
        final rfcomm_conn_mgr m = mgr(cb);
        fail_first(-1);
        final AtomicReference<Throwable> end = new AtomicReference<>();
        final CountDownLatch done = new CountDownLatch(1);
        connect_on_thread(m, end, done);
        assertTrue("premise: the first try failed", test_review_ux9.wait_until(() -> connects.get() == 1, 3000));
        Thread.sleep(150); // it waits in the gap
        assertEquals("premise: still in the gap", 1, done.getCount());
        final long t0 = System.nanoTime();
        m.close(); // the person's Disconnect, the watchdog's give-up, onDestroy
        assertTrue("connect() ended at once, not after the 20 s gap", done.await(2, TimeUnit.SECONDS));
        assertTrue(System.nanoTime() - t0 < 2_000_000_000L);
        assertTrue("it ended as closed", end.get() != null && String.valueOf(end.get().getMessage()).contains("closed while connecting"));
        Thread.sleep(100);
        assertEquals("no socket was made after the close", 1, creates.get());
        assertEquals(1, connects.get());
        assertEquals(0, cb.connected.get());
        assertEquals("no later try was announced", "[]", cb.retries.toString());
    }

    @Test
    public void r37_1_an_interrupt_in_the_gap_ends_the_connect() throws Exception {
        connect_retry.gap_ms_test = 20_000;
        final rfcomm_conn_mgr m = mgr(new cb_t());
        fail_first(-1);
        final AtomicReference<Throwable> end = new AtomicReference<>();
        final CountDownLatch done = new CountDownLatch(1);
        final Thread t = connect_on_thread(m, end, done);
        assertTrue(test_review_ux9.wait_until(() -> connects.get() == 1, 3000));
        Thread.sleep(100);
        t.interrupt();
        assertTrue(done.await(2, TimeUnit.SECONDS));
        assertTrue(String.valueOf(end.get()), end.get() instanceof InterruptedException);
        assertEquals(1, creates.get());
        assertTrue("the manager is closed", m.isClosed());
    }

    @Test
    public void r37_1_close_during_the_second_trys_connect_makes_no_third() throws Exception {
        final cb_t cb = new cb_t();
        final rfcomm_conn_mgr m = mgr(cb);
        final CountDownLatch in_second = new CountDownLatch(1);
        connects.set(0);
        test_review_ux6.on_connect = () -> {
            if (connects.incrementAndGet() == 1)
                throw new IOException(READ_FAILED);
            in_second.countDown();
            try {
                test_review_ux6.link_dead.await(); // blocked until the socket is closed
            } catch (InterruptedException e) {
                // falls through
            }
            throw new IOException(READ_FAILED);
        };
        final AtomicReference<Throwable> end = new AtomicReference<>();
        final CountDownLatch done = new CountDownLatch(1);
        connect_on_thread(m, end, done);
        assertTrue("premise: the second try is in its connect", in_second.await(3, TimeUnit.SECONDS));
        m.close();
        assertTrue(done.await(2, TimeUnit.SECONDS));
        Thread.sleep(100);
        assertEquals("the second try's socket was the last", 2, creates.get());
        assertEquals(0, cb.connected.get());
    }

    // ---- the real service over the real manager ----

    public static class svc_t extends test_review_r25b.svc_bt {
        public List<Integer> stops;
        public List<Boolean> kept;

        @Override
        void stop_started(int start_id, boolean keep_note) {
            stops.add(start_id);
            kept.add(keep_note);
        }
    }

    svc_t svc(boolean with_pump) throws Exception {
        final svc_t svc = (svc_t) test_review_ux8.svc(svc_t.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.links = new AtomicInteger();
        svc.ntrip_closed = new AtomicInteger();
        svc.stops = Collections.synchronizedList(new ArrayList<>());
        svc.kept = Collections.synchronizedList(new ArrayList<>());
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        test_review_ux3.set(svc, "m_reconnect_ms_test", 50L);
        test_review_ux3.set(svc, "m_created_ns", System.nanoTime());
        creates.set(0);
        closes.set(0);
        if (with_pump)
            start_pump();
        return svc;
    }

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
        }, "r37_main");
        pump = t;
        t.start();
    }

    // by_user of each end report the connect threads posted
    static List<Boolean> ends() throws Exception {
        final List<Boolean> out = new ArrayList<>();
        synchronized (test_review_ux5.posted) {
            for (Runnable r : test_review_ux5.posted) {
                final Object by_user = test_review_ux3.captured(r, "by_user");
                if (by_user != null)
                    out.add((Boolean) by_user);
            }
        }
        return out;
    }

    static int count(List<String> notes, String start) {
        int n = 0;
        synchronized (notes) {
            for (String s : notes) {
                if (s.startsWith(start))
                    n++;
            }
        }
        return n;
    }

    @Test
    public void r37_1_service_two_failed_socket_tries_are_not_a_failed_connect() throws Exception {
        final svc_t svc = svc(true);
        fail_first(2);
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, false), 1);
        try {
            assertTrue("the link came up on the third socket try: " + svc.notes,
                    test_review_ux9.wait_until(() -> svc.is_bt_connected() && svc.m_link_up_ns != 0, 5000));
            assertTrue(test_review_ux9.wait_until(() -> count(svc.notes, "Connected") + count(svc.notes, "Sending") > 0
                    || svc.notes.size() >= 4, 3000));
            assertEquals("one connect of the service", 1, svc.links.get());
            assertEquals("three socket tries", 3, creates.get());
            assertEquals("no failure was shown: " + svc.notes, 0, count(svc.notes, "Could not connect"));
            assertEquals("no end reason", "", bluetooth_gnss_service.g_last_end_reason);
            assertEquals("no failure for the retries' quiet rules", null, svc.m_link_last_fail);
            assertEquals(0, lines_with("start_connecting_thread exception"));
            assertEquals("the later tries were said: " + svc.notes, 1, count(svc.notes, "Connecting... | Try 2 of 3"));
            assertEquals(1, count(svc.notes, "Connecting... | Try 3 of 3"));
            assertEquals("one line per failed try", 2, lines_with("connect: socket try"));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    @Test
    public void r37_1_service_three_failed_socket_tries_are_one_failure() throws Exception {
        // no pump: on a JVM the connect thread's end report cannot run (is_bluetooth_on() is a
        // stub), so it is read as the posted runnable that carries by_user
        final svc_t svc = svc(false);
        fail_first(-1);
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, false), 1);
        try {
            assertTrue("the connect ended", test_review_ux9.wait_until(() -> !svc.is_trying_bt_connect(), 5000));
            Thread.sleep(100);
            assertEquals(3, creates.get());
            assertEquals("one end report, a failure that is not the person's stop", "[false]", ends().toString());
            assertEquals("one failure written", 1, lines_with("start_connecting_thread exception"));
            assertEquals("no later try is said as a failure: " + svc.notes, 0, count(svc.notes, "Could not connect"));
            assertTrue("the failure key is the last try's", svc.m_link_last_fail != null && svc.m_link_last_fail.startsWith("link: "));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    @Test
    public void r37_1_service_each_auto_reconnect_try_is_three_socket_tries_and_one_count() throws Exception {
        connect_retry.gap_ms_test = 5;
        final svc_t svc = svc(true);
        fail_first(-1);
        final java.util.HashMap<String, Object> args = test_review_ux9.tcp_args(1, true);
        test_review_ux9.start(svc, args, 1);
        try {
            assertTrue("reconnect tries ran", test_review_ux9.wait_until(() -> svc.links.get() >= 3, 10_000));
            svc.stop_auto_reconnect_thread();
            svc.close();
            assertTrue(test_review_ux9.wait_until(() -> !svc.is_trying_bt_connect(), 3000));
            final int links = svc.links.get(), socks = creates.get();
            assertTrue("each connect made three socket tries (the one the stop met may be short): " + socks + " sockets for " + links + " connects",
                    socks >= 3 * (links - 1) && socks <= 3 * links);
            assertTrue("the give-up count is per connect, not per socket: " + svc.m_reconnect_tries + " for " + links, svc.m_reconnect_tries <= links);
            assertTrue("only the session's first connect says its later tries, the reconnects keep the notification: " + svc.notes,
                    count(svc.notes, "Connecting... | Try") <= 2);
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    @Test
    public void r37_1_service_disconnect_between_two_socket_tries_stops_them() throws Exception {
        connect_retry.gap_ms_test = 20_000;
        final svc_t svc = svc(false);
        fail_first(-1);
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, false), 1);
        try {
            assertTrue("premise: the first socket try failed", test_review_ux9.wait_until(() -> connects.get() == 1, 3000));
            Thread.sleep(150);
            assertTrue("premise: the connect waits for its second try", svc.is_trying_bt_connect());
            svc.stop_auto_reconnect_thread(); // the person's Disconnect, as MainActivity does it
            svc.close();
            assertTrue("the connect thread ended at once", test_review_ux9.wait_until(() -> !svc.is_trying_bt_connect(), 2000));
            Thread.sleep(200);
            assertEquals("no socket was made after the Disconnect", 1, creates.get());
            assertEquals("one end report, the person's stop (no failure, no end reason)", "[true]", ends().toString());
            run_posted();
            assertEquals("no later try was said after the stop: " + svc.notes, 0, count(svc.notes, "Connecting... | Try"));
        } finally {
            svc.close();
        }
    }

    // the person's Disconnect in the gap, then Connect at once: the stopped connect makes no
    // further socket try and says nothing on the new session, whose link comes up and stays
    @Test
    public void r37_1_service_disconnect_then_connect_in_the_gap_the_old_tries_end() throws Exception {
        connect_retry.gap_ms_test = 20_000;
        final svc_t svc = svc(true);
        fail_first(1); // only the first socket try fails
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, false), 1);
        try {
            assertTrue("premise: the first socket try failed", test_review_ux9.wait_until(() -> connects.get() == 1, 3000));
            Thread.sleep(150);
            final Thread old_try = svc.m_connect_thread;
            svc.stop_auto_reconnect_thread();
            svc.close();
            test_review_ux9.start(svc, test_review_ux9.tcp_args(1, false), 2);
            assertTrue("the new session's link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected() && svc.m_link_up_ns != 0, 5000));
            old_try.join(3000);
            assertFalse("the stopped connect ended", old_try.isAlive());
            Thread.sleep(300);
            assertTrue("the new link stays up", svc.is_bt_connected() && svc.g_rfcomm_mgr.is_conn_state_watcher_alive());
            assertEquals("two connects of the service", 2, svc.links.get());
            assertEquals("one socket each: the stopped connect made no second try", 2, creates.get());
            assertEquals("no failure and no later try was said: " + svc.notes, 0, count(svc.notes, "Could not connect") + count(svc.notes, "Connecting... | Try"));
            assertEquals("", bluetooth_gnss_service.g_last_end_reason);
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    @Test
    public void r37_1_service_watchdog_give_up_in_the_gap_ends_the_tries() throws Exception {
        connect_retry.gap_ms_test = 20_000;
        final svc_t svc = svc(true);
        test_review_ux3.set(svc, "m_connect_give_up_ms_test", 300L);
        fail_first(-1);
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, false), 1);
        try {
            assertTrue(test_review_ux9.wait_until(() -> connects.get() == 1, 3000));
            final Thread try_thread = svc.m_connect_thread;
            Thread.sleep(400);
            svc.connect_watch(System.nanoTime()); // the watch loop's step
            assertTrue("given up: " + svc.notes, test_review_ux9.wait_until(() -> count(svc.notes, "Could not connect") == 1, 3000));
            try_thread.join(3000);
            assertFalse("the try's thread ended, it did not wait out the gap", try_thread.isAlive());
            assertEquals(1, creates.get());
            Thread.sleep(100);
            assertEquals("the given-up try reported nothing more: " + svc.notes, 1, count(svc.notes, "Could not connect"));
        } finally {
            svc.close();
        }
    }

    // ---- R37-2 ----

    @Test
    public void r37_2_rule() {
        final long S = 1_000_000_000L, T0 = 500 * S;
        assertArrayEquals("not started (bound only): never", new long[] {0, 0}, bluetooth_gnss_service.idle_step(false, false, false, T0, T0 + 100 * S));
        assertArrayEquals("a live session: never", new long[] {0, 0}, bluetooth_gnss_service.idle_step(true, true, false, T0, T0 + 100 * S));
        assertArrayEquals("an alarm shows: never", new long[] {0, 0}, bluetooth_gnss_service.idle_step(true, false, true, T0, T0 + 100 * S));
        assertArrayEquals("idle starts now", new long[] {T0, 0}, bluetooth_gnss_service.idle_step(true, false, false, 0, T0));
        assertArrayEquals("held under the limit", new long[] {T0, 0}, bluetooth_gnss_service.idle_step(true, false, false, T0, T0 + bluetooth_gnss_service.IDLE_STOP_NS - 1));
        assertArrayEquals("held for the limit: stop", new long[] {T0, 1}, bluetooth_gnss_service.idle_step(true, false, false, T0, T0 + bluetooth_gnss_service.IDLE_STOP_NS));
        assertArrayEquals("a clock at 0 still starts the count", new long[] {1, 0}, bluetooth_gnss_service.idle_step(true, false, false, 0, 0));
    }

    // the watch loop's step at simulated times; the posted stop runs on the test's "main thread"
    static void run_posted() {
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
                // a posted runnable that needs a phone
            }
        }
    }

    @Test
    public void r37_2_a_failed_connect_without_auto_reconnect_stops_the_started_service() throws Exception {
        final svc_t svc = svc(false);
        fail_first(-1);
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, false), 7);
        try {
            assertTrue("premise: started", svc.m_started);
            final long t0 = System.nanoTime();
            svc.idle_watch(t0);
            run_posted();
            assertEquals("not while the connect is being tried", 0, svc.stops.size());
            assertTrue("premise: the connect failed", test_review_ux9.wait_until(() -> !svc.is_trying_bt_connect(), 5000));
            run_posted();
            assertFalse("premise: no session", svc.session_live());
            final long t1 = System.nanoTime();
            svc.idle_watch(t1);
            svc.idle_watch(t1 + bluetooth_gnss_service.IDLE_STOP_NS - 1_000_000L);
            run_posted();
            assertEquals("not before the state held 10 s", 0, svc.stops.size());
            svc.idle_watch(t1 + bluetooth_gnss_service.IDLE_STOP_NS);
            run_posted();
            assertEquals("the started service was stopped, with its own start id", "[7]", svc.stops.toString());
            assertFalse(svc.m_started);
            assertEquals("why the session ended stays as a notification", "[true]", svc.kept.toString());
            assertEquals(1, lines_with("service: no session for 10 s"));
            // once: the watch loop goes on while the app keeps the service bound
            svc.idle_watch(t1 + 5 * bluetooth_gnss_service.IDLE_STOP_NS);
            svc.idle_watch(t1 + 7 * bluetooth_gnss_service.IDLE_STOP_NS);
            run_posted();
            assertEquals("[7]", svc.stops.toString());
        } finally {
            svc.close();
        }
    }

    @Test
    public void r37_2_a_session_or_a_new_start_or_an_alarm_keeps_the_service() throws Exception {
        final svc_t svc = svc(false);
        fail_first(0);
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, false), 1);
        try {
            assertTrue("the link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            run_posted();
            final long t0 = System.nanoTime();
            svc.idle_watch(t0);
            svc.idle_watch(t0 + 100 * bluetooth_gnss_service.IDLE_STOP_NS);
            run_posted();
            assertEquals("a connected session is never stopped", 0, svc.stops.size());

            // the link ends (the receiver is switched off), auto-reconnect off
            test_review_ux6.link_dead.countDown();
            assertTrue(test_review_ux9.wait_until(() -> !svc.session_live(), 5000));
            run_posted();
            // an alarm shows (link lost): it sounds from the watch loop, the service stays
            final List<alarm_rules.item> shown = new ArrayList<>();
            shown.add(null);
            svc.m_alarm_view = shown;
            final long t1 = System.nanoTime();
            svc.idle_watch(t1);
            svc.idle_watch(t1 + 2 * bluetooth_gnss_service.IDLE_STOP_NS);
            run_posted();
            assertEquals("not while an alarm shows", 0, svc.stops.size());
            svc.m_alarm_view = null;

            // a new start lands between the watch loop's look and the main thread's stop
            svc.idle_watch(t1 + 3 * bluetooth_gnss_service.IDLE_STOP_NS);
            svc.idle_watch(t1 + 5 * bluetooth_gnss_service.IDLE_STOP_NS);
            assertFalse("premise: the stop is posted", test_review_ux5.posted.isEmpty());
            final List<Runnable> held;
            synchronized (test_review_ux5.posted) {
                held = new ArrayList<>(test_review_ux5.posted);
                test_review_ux5.posted.clear();
            }
            fail_first(0);
            test_review_ux9.start(svc, test_review_ux9.tcp_args(1, false), 2);
            for (Runnable r : held) {
                try {
                    r.run();
                } catch (Throwable tr) {
                    // needs a phone
                }
            }
            assertEquals("the new start keeps the service", 0, svc.stops.size());
            assertTrue(svc.m_started);
        } finally {
            svc.close();
        }
    }

    @Test
    public void r37_2_after_the_persons_disconnect_the_started_state_goes_and_no_notification_stays() throws Exception {
        assertTrue("could not connect: kept", bluetooth_gnss_service.idle_keeps_note(false, false));
        assertTrue("link lost: kept", bluetooth_gnss_service.idle_keeps_note(true, true));
        assertFalse("the person's Disconnect: nothing left behind", bluetooth_gnss_service.idle_keeps_note(true, false));
        final svc_t svc = svc(false);
        fail_first(0);
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, false), 3);
        assertTrue("the link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
        svc.stop_auto_reconnect_thread(); // the person's Disconnect, as MainActivity does it
        svc.close();
        assertTrue(test_review_ux9.wait_until(() -> !svc.session_live(), 3000));
        run_posted();
        final int notes = svc.notes.size();
        final long t0 = System.nanoTime();
        svc.idle_watch(t0);
        svc.idle_watch(t0 + bluetooth_gnss_service.IDLE_STOP_NS);
        run_posted();
        assertEquals("[3]", svc.stops.toString());
        assertEquals("[false]", svc.kept.toString());
        assertEquals("no notification is posted again after the person's stop", notes, svc.notes.size());
    }

    @Test
    public void r37_2_waiting_to_reconnect_keeps_the_service() throws Exception {
        final svc_t svc = svc(false);
        test_review_ux3.set(svc, "m_reconnect_ms_test", 60_000L);
        fail_first(-1);
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, true), 1);
        try {
            assertTrue("premise: auto-reconnect waits", test_review_ux9.wait_until(() -> svc.is_auto_reconnecting(), 5000));
            Thread.sleep(300);
            final long t0 = System.nanoTime();
            svc.idle_watch(t0);
            svc.idle_watch(t0 + 10 * bluetooth_gnss_service.IDLE_STOP_NS);
            run_posted();
            assertEquals(0, svc.stops.size());
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    @Test
    public void r37_2_a_bound_only_service_is_not_stopped() throws Exception {
        final svc_t svc = svc(false);
        final long t0 = System.nanoTime();
        svc.idle_watch(t0);
        svc.idle_watch(t0 + 10 * bluetooth_gnss_service.IDLE_STOP_NS);
        run_posted();
        assertEquals("never started: nothing to stop", 0, svc.stops.size());
    }
}
