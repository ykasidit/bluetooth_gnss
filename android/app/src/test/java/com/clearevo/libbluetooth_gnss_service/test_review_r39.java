package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Review round R39, from a second trace of the same phone and receiver over Bluetooth Classic.
 *
 * R39-1: after long sessions ended by the person's Disconnect, every socket try failed for about
 * three minutes (6 taps x 3 tries) while the phone was connected to Bluetooth audio (the car's),
 * then a later try connected. While A2DP or a headset is connected (asked before each further
 * try) a connect now tries longer: until one try connects, no new try can start inside
 * connect_retry.AUDIO_BUDGET_MS, or connect_retry.AUDIO_TRIES_MAX were made. Without audio (or
 * when the phone will not say) the R37 rule stays: three tries.
 *
 * R39-2: a connect whose tries are all spent writes one line of evidence (this receiver's
 * previous link, Bluetooth audio connected yes / no, the adapter's state), and the try that
 * connects says the audio state too. In the longer mode the notification and the Connecting
 * screen (session_info "bt_audio_retry") carry a hedged warning.
 *
 * The real rfcomm_conn_mgr and the real service over the fake BluetoothSocket of test_review_ux6.
 */
public class test_review_r39 {

    static final String READ_FAILED = "read failed, socket might closed or timeout, read ret: -1";

    PrintStream out0;
    ByteArrayOutputStream trace;
    final AtomicInteger creates = new AtomicInteger(), connects = new AtomicInteger();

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
        test_review_ux6.close_hook = null;
        test_review_ux6.step_hook = at -> {
            if (!"create".equals(at))
                return;
            creates.incrementAndGet();
            test_review_ux6.link_dead = new CountDownLatch(1);
            test_review_ux6.sock_closed.set(false);
        };
        connect_retry.gap_ms_test = 30;
        connect_retry.audio_budget_ms_test = 0;
        connect_evidence.probe_test = null;
        connect_evidence.prev_clear();
        bluetooth_gnss_service.g_last_end_reason = "";
    }

    @After
    public void close() throws Exception {
        Thread.sleep(300);
        test_review_ux6.on_connect = null;
        test_review_ux6.step_hook = null;
        connect_retry.gap_ms_test = 0;
        connect_retry.audio_budget_ms_test = 0;
        connect_evidence.probe_test = null;
        connect_evidence.prev_clear();
        System.setOut(out0);
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    String line_with(String what) throws Exception {
        String found = null;
        for (String l : trace.toString("UTF-8").split("\n")) {
            if (l.contains(what)) {
                assertNull("one such line: " + what, found);
                found = l;
            }
        }
        return found;
    }

    int lines_with(String what) throws Exception {
        int n = 0;
        for (String l : trace.toString("UTF-8").split("\n")) {
            if (l.contains(what))
                n++;
        }
        return n;
    }

    void fail_first(int n, long each_ms) {
        connects.set(0);
        test_review_ux6.on_connect = () -> {
            final int k = connects.incrementAndGet();
            if (each_ms > 0) {
                try {
                    Thread.sleep(each_ms);
                } catch (InterruptedException e) {
                    // falls through
                }
            }
            if (n < 0 || k <= n)
                throw new IOException(READ_FAILED);
        };
    }

    static class cb_t extends test_review_ux6.counting_cb {
        final java.util.List<String> retries = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

        @Override
        public void on_connect_retry(int next_try, boolean audio) {
            retries.add(next_try + "/" + (audio ? "audio" : "3"));
        }
    }

    rfcomm_conn_mgr mgr() throws Exception {
        return mgr(new cb_t());
    }

    rfcomm_conn_mgr mgr(rfcomm_conn_callbacks cb) throws Exception {
        final rfcomm_conn_mgr m = test_review_ux7.classic(cb);
        creates.set(0);
        return m;
    }

    static connect_evidence.bt bt(int a2dp, int headset, String adapter) {
        return new connect_evidence.bt(a2dp, headset, adapter);
    }

    static final connect_evidence.probe AUDIO = () -> bt(connect_evidence.YES, connect_evidence.NO, "on");
    static final connect_evidence.probe NO_AUDIO = () -> bt(connect_evidence.NO, connect_evidence.NO, "on");

    // ---- R39-1: the rule ----

    @Test
    public void r39_1_rule_without_audio_three_tries_as_before() {
        assertTrue(connect_retry.again(1, false, 5000, connect_retry.GAP_MS, false));
        assertTrue(connect_retry.again(2, false, 12_000, connect_retry.GAP_MS, false));
        assertFalse("the third failure is the connect's failure", connect_retry.again(3, false, 18_000, connect_retry.GAP_MS, false));
        assertFalse(connect_retry.again(1, false, connect_retry.BUDGET_MS, connect_retry.GAP_MS, false));
        assertEquals(3, connect_retry.TRIES);
        assertEquals(1500, connect_retry.GAP_MS);
        assertEquals(1500, connect_retry.gap_ms(0, false, false));
        assertEquals(2000, connect_retry.gap_ms(0, false, true));
        assertEquals(connect_retry.JVM_TEST_GAP_MS, connect_retry.gap_ms(0, true, true));
        assertEquals(700, connect_retry.gap_ms(700, false, true));
    }

    // the trace: six taps of three tries each failed, the 20th socket try or so connected. With
    // audio connected one connect makes more than three tries (on the base: never a fourth)
    @Test
    public void r39_1_rule_with_audio_a_fourth_and_later_try_is_made() {
        for (int done = 1; done < connect_retry.AUDIO_TRIES_MAX; done++)
            assertTrue("try " + (done + 1) + " is made", connect_retry.again(done, false, done * 3_500L, connect_retry.AUDIO_GAP_MS, true));
        assertFalse("the hard cap", connect_retry.again(connect_retry.AUDIO_TRIES_MAX, false, 0, connect_retry.AUDIO_GAP_MS, true));
        assertEquals(10, connect_retry.AUDIO_TRIES_MAX);
        assertFalse("closed", connect_retry.again(1, true, 0, 0, true));
        assertFalse("nothing was tried", connect_retry.again(0, false, 0, 0, true));
    }

    // no try starts at or after the budget, whatever the gap, and the last try keeps 15 s before
    // the service's 60 s connect watchdog (the longest try in the traces took 9.2 s)
    @Test
    public void r39_1_rule_the_audio_budget_and_the_watchdog_margin() {
        final long give_up_ms = bluetooth_gnss_service.CONNECT_GIVE_UP_NS / 1_000_000L;
        assertEquals(45_000, connect_retry.AUDIO_BUDGET_MS);
        assertTrue("the last try has at least 15 s to end by itself", give_up_ms - connect_retry.AUDIO_BUDGET_MS >= 15_000);
        for (long elapsed = 0; elapsed < give_up_ms + 5000; elapsed += 250) {
            for (long gap : new long[]{0, 20, connect_retry.AUDIO_GAP_MS, 5000}) {
                final boolean again = connect_retry.again(1, false, elapsed, gap, true);
                assertEquals("elapsed " + elapsed + " gap " + gap, elapsed + gap < connect_retry.AUDIO_BUDGET_MS, again);
            }
        }
        // tries of 7.7 s (the trace's slowest failure): the simulated connect ends under the watchdog
        long t = 0;
        int done = 0;
        while (true) {
            t += 7700;
            done++;
            if (!connect_retry.again(done, false, t, connect_retry.AUDIO_GAP_MS, true))
                break;
            t += connect_retry.AUDIO_GAP_MS;
        }
        assertEquals("five tries of 7.7 s fit", 5, done);
        assertTrue("ended at " + t + " ms", t < give_up_ms - 10_000);
        assertFalse("garbage", connect_retry.again(1, false, Long.MAX_VALUE, 1, true));
        assertFalse(connect_retry.again(1, false, 0, Long.MIN_VALUE, true));
        assertFalse(connect_retry.again(1, false, -1, 0, true));
    }

    @Test
    public void r39_1_texts() {
        assertEquals("connect: socket try 1 of 3 failed (IOException), trying again in 1500 ms",
                connect_retry.try_line(1, new IOException("secret 12.345678"), 1500, false));
        assertEquals("connect: socket try 4 failed (IOException), trying again in 2000 ms (bt audio connected: trying longer)",
                connect_retry.try_line(4, new IOException("secret 12.345678"), 2000, true));
        assertEquals("Try 2 of 3", connect_retry.status_text(2, false));
        final String t = connect_retry.status_text(4, true);
        assertEquals("Try 4 - Bluetooth audio is connected, trying longer: it can make connecting slow", t);
        assertEquals("試行 4 - Bluetooth オーディオ接続中のため長めに試行します (接続が遅くなることがあります)", ui_text.t_in(ui_text.JA, t));
        assertEquals("試行 2 / 3", ui_text.t_in(ui_text.JA, "Try 2 of 3"));
    }

    // the real manager, audio connected: slow failing tries end at the budget, before the cap
    @Test
    public void r39_1_audio_the_budget_ends_the_tries_before_the_cap() throws Exception {
        connect_evidence.probe_test = AUDIO;
        connect_retry.audio_budget_ms_test = 400;
        final rfcomm_conn_mgr m = mgr();
        fail_first(-1, 100);
        final long t0 = System.nanoTime();
        try {
            m.connect();
            fail("a failed connect");
        } catch (IOException e) {
            assertEquals(READ_FAILED, e.getMessage());
        }
        final long ms = (System.nanoTime() - t0) / 1_000_000L;
        assertTrue("more than one try, fewer than the cap: " + creates.get(), creates.get() >= 2 && creates.get() < connect_retry.AUDIO_TRIES_MAX);
        assertTrue("no try started at or after the budget: ended after " + ms + " ms", ms < 400 + 100 + 300);
        assertEquals("one evidence line", 1, lines_with("connect: failed after " + creates.get() + " socket tries in "));
        assertTrue(m.isClosed());
        assertFalse("the longer mode ended with the connect", m.m_audio_retry);
    }

    @Test
    public void r39_1_audio_the_tries_end_at_the_cap() throws Exception {
        connect_evidence.probe_test = AUDIO;
        final cb_t cb = new cb_t();
        final rfcomm_conn_mgr m = mgr(cb);
        fail_first(-1, 0);
        try {
            m.connect();
            fail("a failed connect");
        } catch (IOException e) {
            assertEquals(READ_FAILED, e.getMessage());
        }
        assertEquals(connect_retry.AUDIO_TRIES_MAX, creates.get());
        assertEquals("[2/audio, 3/audio, 4/audio, 5/audio, 6/audio, 7/audio, 8/audio, 9/audio, 10/audio]", cb.retries.toString());
        assertEquals(9, lines_with("(bt audio connected: trying longer)"));
        assertEquals("one failure for the connect", 1, lines_with("connect() exception"));
    }

    @Test
    public void r39_1_audio_the_seventh_try_connects() throws Exception {
        connect_evidence.probe_test = AUDIO;
        final rfcomm_conn_mgr m = mgr();
        fail_first(6, 0);
        try {
            m.connect(); // on the base: failed at the third try
            assertEquals(7, creates.get());
            assertTrue(m.is_connected());
            assertEquals(6, lines_with("connect: socket try "));
            assertEquals(1, lines_with("connect: socket connected on try 7 after "));
            assertEquals(0, lines_with("connect: failed after"));
            assertFalse("connected: no longer trying", m.m_audio_retry);
        } finally {
            m.close();
        }
    }

    @Test
    public void r39_1_no_audio_three_tries_and_no_fourth() throws Exception {
        connect_evidence.probe_test = NO_AUDIO;
        final cb_t cb = new cb_t();
        final rfcomm_conn_mgr m = mgr(cb);
        fail_first(-1, 0);
        try {
            m.connect();
            fail("a failed connect");
        } catch (IOException e) {
            assertEquals(READ_FAILED, e.getMessage());
        }
        assertEquals(3, creates.get());
        assertEquals("[2/3, 3/3]", cb.retries.toString());
        assertEquals(0, lines_with("trying longer"));
        final String l = line_with("connect: failed after");
        assertTrue(l, l.contains("failed after 3 socket tries") && l.endsWith("bt audio: a2dp no, headset no | adapter on"));
        assertFalse(m.m_bt_audio);
    }

    // a phone that will not say (SecurityException) is treated as no audio: the short mode
    @Test
    public void r39_1_a_refused_question_is_the_short_mode() throws Exception {
        connect_evidence.probe_test = () -> {
            throw new SecurityException("Need BLUETOOTH_CONNECT for AA:BB:CC:DD:EE:FF");
        };
        final cb_t cb = new cb_t();
        final rfcomm_conn_mgr m = mgr(cb);
        fail_first(-1, 0);
        try {
            m.connect();
            fail("a failed connect");
        } catch (IOException e) {
            assertEquals("the connect's own failure, not the probe's", READ_FAILED, e.getMessage());
        }
        assertEquals(3, creates.get());
        assertEquals("[2/3, 3/3]", cb.retries.toString());
        final String l = line_with("connect: failed after");
        assertTrue(l, l.endsWith("| previous link: none | bt audio: a2dp unknown, headset unknown | adapter unknown"));
        assertFalse(trace.toString("UTF-8").contains("EE:FF"));
        assertFalse(m.m_bt_audio || m.m_audio_retry);
    }

    // the mode is asked before each further try: audio that connects mid-connect lengthens it ...
    @Test
    public void r39_1_audio_that_connects_mid_connect_switches_to_the_longer_mode() throws Exception {
        connect_evidence.probe_test = () -> connects.get() >= 3 ? AUDIO.now() : NO_AUDIO.now();
        final cb_t cb = new cb_t();
        final rfcomm_conn_mgr m = mgr(cb);
        fail_first(5, 0);
        try {
            assertFalse("premise: the connect starts in the short mode", connect_evidence.audio_connected(connect_evidence.now()));
            m.connect();
            assertEquals("a sixth try was made and connected", 6, creates.get());
            assertEquals("[2/3, 3/3, 4/audio, 5/audio, 6/audio]", cb.retries.toString());
            assertTrue(m.is_connected());
        } finally {
            m.close();
        }
    }

    // ... and audio that goes away ends the longer mode: past three tries no further one is made
    @Test
    public void r39_1_audio_that_goes_away_mid_connect_ends_the_longer_mode() throws Exception {
        connect_evidence.probe_test = () -> connects.get() < 5 ? AUDIO.now() : NO_AUDIO.now();
        final cb_t cb = new cb_t();
        final rfcomm_conn_mgr m = mgr(cb);
        fail_first(-1, 0);
        try {
            m.connect();
            fail("a failed connect");
        } catch (IOException e) {
            assertEquals(READ_FAILED, e.getMessage());
        }
        assertEquals("the fifth try's failure met no audio: the connect's failure", 5, creates.get());
        assertEquals("[2/audio, 3/audio, 4/audio, 5/audio]", cb.retries.toString());
        final String l = line_with("connect: failed after");
        assertTrue(l, l.contains("failed after 5 socket tries") && l.contains("a2dp no"));
        assertFalse("no audio at the end: no note on the failure", m.m_bt_audio);
    }

    // ---- R39-2: the evidence ----

    @Test
    public void r39_2_lines() {
        assertEquals("connect: failed after 6 socket tries in 44100 ms | previous link: ended 12 s ago, was up 403 s"
                        + " | bt audio: a2dp yes, headset no | adapter on",
                connect_evidence.fail_line(6, 44_100, new long[]{12_900, 403_200}, bt(connect_evidence.YES, connect_evidence.NO, "on")));
        assertEquals("connect: failed after 1 socket try in 5 ms | previous link: none | bt audio: a2dp unknown, headset unknown | adapter unknown",
                connect_evidence.fail_line(1, 5, null, null));
        assertEquals("connect: failed after 2 socket tries in 9 ms | previous link: none | bt audio: a2dp no, headset yes | adapter unknown",
                connect_evidence.fail_line(2, 9, null, bt(connect_evidence.NO, connect_evidence.YES, null)));
        assertEquals("connect: socket connected on try 2 after 9200 ms | bt audio: a2dp yes, headset yes",
                connect_evidence.up_line(2, 9200, bt(connect_evidence.YES, connect_evidence.YES, "on")));
        assertEquals("unknown", connect_evidence.adapter_text(-7));
        assertEquals("unknown", connect_evidence.yn(99));
        final String l = connect_evidence.fail_line(6, 44_100, new long[]{12_900, 403_200}, bt(1, 0, "on"));
        assertEquals("the scrubber leaves it whole", l, Log.scrub(l));
        assertTrue(connect_evidence.audio_connected(bt(connect_evidence.NO, connect_evidence.YES, "on")));
        assertFalse("unknown is not yes", connect_evidence.audio_connected(bt(connect_evidence.UNKNOWN, connect_evidence.NO, "on")));
        assertFalse(connect_evidence.audio_connected(null));
    }

    @Test
    public void r39_2_previous_link_is_per_receiver_and_bounded() {
        final long now = System.nanoTime();
        assertNull("none in this process", connect_evidence.prev("AA", now));
        connect_evidence.link_ended("AA", 403_000, now);
        final long[] p = connect_evidence.prev("AA", now + 3_000_000_000L);
        assertEquals(3000, p[0]);
        assertEquals(403_000, p[1]);
        assertNull("another receiver", connect_evidence.prev("BB", now));
        connect_evidence.link_ended("BB", -5, now);
        assertNull("one entry: the last link", connect_evidence.prev("AA", now));
        assertEquals("a negative time is 0", 0, connect_evidence.prev("BB", now - 1_000_000_000L)[1]);
        assertEquals(0, connect_evidence.prev("BB", now - 1_000_000_000L)[0]);
        connect_evidence.link_ended(null, 1, now);
        assertEquals(1, connect_evidence.prev(null, now)[1]);
    }

    // without a probe on a JVM the Android stubs throw: unknown, never an exception
    @Test
    public void r39_2_a_phone_that_refuses_the_question_is_unknown() throws Exception {
        final connect_evidence.bt b = connect_evidence.now();
        assertEquals(connect_evidence.UNKNOWN, b.a2dp);
        assertEquals(connect_evidence.UNKNOWN, b.headset);
        assertEquals("unknown", b.adapter);
        connect_evidence.probe_test = () -> {
            throw new SecurityException("refused");
        };
        final connect_evidence.bt r = connect_evidence.now();
        assertEquals(connect_evidence.UNKNOWN, r.a2dp);
        assertFalse(connect_evidence.audio_connected(r));
    }

    // the trace's sequence: a link that was up, the person's Disconnect, then connects that fail
    @Test
    public void r39_2_a_failed_connect_writes_one_line_with_the_previous_link_and_audio() throws Exception {
        connect_evidence.probe_test = () -> bt(connect_evidence.YES, connect_evidence.NO, "on");
        final rfcomm_conn_mgr first = mgr();
        fail_first(0, 0);
        first.connect();
        final String up = line_with("connect: socket connected on try 1 after ");
        assertTrue(up, up.endsWith(" ms | bt audio: a2dp yes, headset no"));
        assertTrue("premise: no previous link yet", connect_evidence.prev(first.dev_key(), System.nanoTime()) == null);
        Thread.sleep(120);
        first.close(); // the person's Disconnect
        final long[] p = connect_evidence.prev(first.dev_key(), System.nanoTime());
        assertTrue("the link's time up was kept: " + (p == null ? null : p[1]), p != null && p[1] >= 100 && p[1] < 5000);

        final rfcomm_conn_mgr m = mgr();
        fail_first(-1, 0);
        try {
            m.connect();
            fail("a failed connect");
        } catch (IOException e) {
            // the connect's failure
        }
        final String l = line_with("connect: failed after");
        assertTrue(l, l.contains("connect: failed after " + connect_retry.AUDIO_TRIES_MAX + " socket tries in "));
        assertTrue(l, l.contains(" ms | previous link: ended 0 s ago, was up 0 s | bt audio: a2dp yes, headset no | adapter on"));
        assertTrue("for the service's reason", m.m_bt_audio);
        m.close();
        assertTrue("a manager whose link never came up is no previous link", connect_evidence.prev(m.dev_key(), System.nanoTime())[1] == p[1]);
    }

    @Test
    public void r39_2_a_connect_ended_by_close_writes_no_evidence_line() throws Exception {
        connect_retry.gap_ms_test = 20_000;
        connect_evidence.probe_test = () -> bt(connect_evidence.YES, connect_evidence.YES, "on");
        final rfcomm_conn_mgr m = mgr();
        fail_first(-1, 0);
        final CountDownLatch done = new CountDownLatch(1);
        new Thread(() -> {
            try {
                m.connect();
            } catch (Throwable tr) {
                // closed while connecting
            }
            done.countDown();
        }, "r39_connect").start();
        assertTrue(test_review_ux9.wait_until(() -> connects.get() == 1, 3000));
        Thread.sleep(100);
        m.close();
        assertTrue(done.await(2, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals("the person's stop is not a failed connect", 0, lines_with("connect: failed after"));
    }

    // ---- the note for the person ----

    @Test
    public void r39_hint_texts() {
        final String plain = bluetooth_gnss_service.end_reason(false, false, true, "your receiver", new IOException(READ_FAILED));
        assertEquals("no audio: unchanged", plain, connect_retry.fail_reason(plain, false));
        final String hinted = connect_retry.fail_reason(plain, true);
        assertEquals("Could not reach your receiver. Is it switched on and near this device? This device is also connected to Bluetooth audio,"
                + " which can make a receiver take several tries to connect.", hinted);
        final String ja = ui_text.t_in(ui_text.JA, hinted);
        assertTrue("in the Japanese table: " + ja, !ja.equals(hinted) && ja.contains("Bluetooth オーディオ") && ja.startsWith("受信機"));
        assertNull(connect_retry.fail_reason(null, true));
        final String lost = bluetooth_gnss_service.end_reason(false, true, true, "X", new IOException("x"));
        assertEquals("a lost link gets no note", lost, connect_retry.fail_reason(lost, true));
        assertEquals("Bluetooth was turned off", connect_retry.fail_reason("Bluetooth was turned off", true));
    }

    // the real service: the later tries' notification and the end report carry the note
    @Test
    public void r39_service_with_audio_connected_the_tries_and_the_failure_say_so() throws Exception {
        connect_evidence.probe_test = AUDIO;
        connect_retry.gap_ms_test = 150;
        final test_review_r37 h = new test_review_r37();
        final test_review_r37.svc_t svc = h.svc(false);
        fail_first(-1, 0);
        assertEquals("no session: no warning", Boolean.FALSE, svc.session_info().get("bt_audio_retry"));
        test_review_ux9.start(svc, test_review_ux9.tcp_args(1, false), 1);
        try {
            assertTrue("while the longer tries run the Connecting screen is told",
                    test_review_ux9.wait_until(() -> Boolean.TRUE.equals(svc.session_info().get("bt_audio_retry")), 1000));
            assertTrue("the connect ended", test_review_ux9.wait_until(() -> !svc.is_trying_bt_connect(), 5000));
            Thread.sleep(100);
            Runnable end = null;
            synchronized (test_review_ux5.posted) {
                for (Runnable r : test_review_ux5.posted) {
                    if (test_review_ux3.captured(r, "by_user") != null)
                        end = r;
                }
            }
            assertTrue("one end report", end != null);
            assertEquals("the failure carries the audio state", Boolean.TRUE, test_review_ux3.captured(end, "bt_audio"));
            assertEquals("one evidence line", 1, lines_with("connect: failed after"));
            assertEquals(connect_retry.AUDIO_TRIES_MAX, creates.get());
            assertEquals("the connect is over: no warning", Boolean.FALSE, svc.session_info().get("bt_audio_retry"));
            // the posted "Try N" steps (the session is over, so they are run by hand here)
            synchronized (test_review_ux5.posted) {
                test_review_ux5.posted.clear();
            }
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    @Test
    public void r39_service_the_try_notification_says_audio_only_when_connected() throws Exception {
        final test_review_r37 h = new test_review_r37();
        try {
            for (final boolean audio : new boolean[]{true, false}) {
                connect_evidence.probe_test = () -> bt(audio ? connect_evidence.YES : connect_evidence.NO, connect_evidence.NO, "on");
                final test_review_r37.svc_t svc = h.svc(true);
                fail_first(2, 0);
                test_review_ux9.start(svc, test_review_ux9.tcp_args(1, false), 1);
                try {
                    assertTrue("the link came up: " + svc.notes, test_review_ux9.wait_until(() -> svc.is_bt_connected() && svc.m_link_up_ns != 0, 5000));
                    final String want = "Connecting... | Try 3" + (audio ? " - Bluetooth audio is connected, trying longer: it can make connecting slow" : " of 3");
                    assertTrue(want + " in " + svc.notes, test_review_ux9.wait_until(() -> svc.notes.stream().anyMatch(s -> s.startsWith(want)), 3000));
                    if (!audio)
                        assertEquals("no note without audio: " + svc.notes, 0, svc.notes.stream().filter(s -> s.contains("audio")).count());
                    assertEquals("no failure", "", bluetooth_gnss_service.g_last_end_reason);
                    assertEquals("connected: the Connecting screen's warning is off", Boolean.FALSE, svc.session_info().get("bt_audio_retry"));
                } finally {
                    svc.stop_auto_reconnect_thread();
                    svc.close();
                    Thread.sleep(300);
                }
            }
        } finally {
            final Thread t = h.pump;
            h.pump = null;
            if (t != null)
                t.join(3000);
        }
    }
}
