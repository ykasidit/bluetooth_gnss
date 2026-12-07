package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

// Review round "log 6" of the trace-log work (commit 91b66e5), Java side. What rounds L4/L5
// changed (note_fix_state's settle line, ntrip_fail / ntrip_fail_keys_take, the NTRIP try
// generation, the manager's closed checks, the shared quiet switch) was read and exercised:
// no finding there (l6_checked_* pass and record it). The four findings are floods in parts
// of the trace the earlier rounds did not reach: the auto-reconnect loop, the NTRIP start
// and the watch loop's stall rule. Tests l6_j1..l6_j4 FAIL on 91b66e5 at their last
// assertion; production code is not changed here.
public class test_review_log6 {

    File trace;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l6", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void close_trace() throws Exception {
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
    }

    String text() throws Exception {
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    void wait_text(String what) throws Exception {
        for (int i = 0; i < 500 && !text().contains(what); i++)
            Thread.sleep(10);
        assertTrue("premise: the trace has \"" + what + "\": " + text(), text().contains(what));
    }

    // trace lines (a stack trace's "\tat ..." rows are lines of the file too)
    static int lines(String s) {
        int n = 0;
        for (String l : s.split("\n"))
            if (!l.trim().isEmpty())
                n++;
        return n;
    }

    static final long S = 1_000_000_000L;
    static final long TRIES_A_DAY = 24 * 3600 * 1000L / bluetooth_gnss_service.AUTO_RECONNECT_MILLIS;

    // L6-J1  bluetooth_gnss_service.java:455-475 (the auto-reconnect thread's loop: every
    // AUTO_RECONNECT_MILLIS it logs "auto-reconnect thread - likely already connecting or
    // already connected or no target dev" (:472) and "auto-reconnect thread: N - start sleep"
    // (:476), whatever the link does).
    // Scenario: the largest user group - a tablet as car navigation with "Auto-reconnect" on.
    // The receiver is connected and location is sent: the steady, working state, for the
    // whole drive (or for days on a tablet that stays powered). The loop that only has to
    // watch for a lost link writes two lines every 15 s: 11,520 lines a day that say nothing
    // changed. Rule (CLAUDE.md, Long-running service rules): "A steady state writes no trace
    // line except the watch loop's heartbeat (one hb: line per 15 min)".
    // The real service and its real auto-reconnect thread; the link is up the whole time.
    @Test
    public void l6_j1_auto_reconnect_writes_nothing_while_the_link_is_up() throws Exception {
        final test_review_ux7.svc7 svc = test_review_ux7.svc(bluetooth_gnss_service.SOURCE_BT);
        test_review_ux3.set(svc, "m_auto_reconnect", true);
        svc.g_rfcomm_mgr = new test_review_ux7.up_link();
        svc.start_auto_reconnect_thread(new HashMap<String, Object>());
        final Thread t = svc.m_auto_reconnect_thread;
        assertNotNull("premise: the auto-reconnect thread runs", t);
        final String later;
        try {
            wait_text(" START"); // the loop runs (its per-pass "start sleep" line is gone since this round)
            Thread.sleep(300); // its first pass
            final int before = text().length();
            assertTrue("premise: the link is up", svc.is_bt_connected());
            Thread.sleep(bluetooth_gnss_service.AUTO_RECONNECT_MILLIS + 1500); // its next pass
            later = text().substring(before);
            assertTrue("premise: the link stayed up and the loop is alive", svc.is_bt_connected() && t.isAlive());
        } finally {
            svc.stop_auto_reconnect_thread();
            t.join(3000);
        }
        assertEquals("connected and unchanged, and one pass of the auto-reconnect loop wrote " + lines(later) + " lines (x "
                + TRIES_A_DAY + " passes a day = " + lines(later) * TRIES_A_DAY + " lines a day in the steady state): ["
                + later.trim().replace("\n", " | ") + "]", 0, lines(later));
    }

    static int closed_port() throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return ss.getLocalPort();
        }
    }

    // L6-J2  bluetooth_gnss_service.java:459-470 (every 15 s the loop posts connect(args)),
    // :291-339 (connect(args): "onStartCommand got bdaddr", the six-key NTRIP check with its
    // two lines), :500-570 (connect: source / name / mode lines), :1200-1245 (the connect
    // thread: start, "start_connecting_thread exception: " + getStackTraceString(e) - the full
    // stack - and "done") and the link's own close lines. Nothing on this path goes through
    // Log.repeat, and connect() -> gga_only_reset() -> Log.repeat_clear() would wipe the
    // counts at every try anyway.
    // Scenario: the same car tablet, parked. The receiver is powered by the ignition and is
    // off overnight; the tablet stays on its charger with auto-reconnect on (what the option
    // is for: "Link lost. Trying again every 15 seconds."). Every try fails the same way,
    // 5,760 times a day, and every one writes the whole connect story again with the
    // exception's stack. Rule: "a repeating failure is one line per change plus a count";
    // "app_trace.txt must hold days, not hours".
    // The real service through connect(args) - what the loop posts - with a network receiver
    // (the path a JVM can run end to end; the Bluetooth path adds rfcomm_conn_mgr's own
    // "connect() exception" + full stack, rfcomm_conn_mgr.java:395). The loop's own three
    // lines per try are not counted here.
    @Test
    public void l6_j2_the_same_failed_reconnect_try_is_counted_not_written_again_each_time() throws Exception {
        final test_review_ux7.svc7 svc = test_review_ux7.svc(bluetooth_gnss_service.SOURCE_TCP);
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true); // the session is foreground since its first start
        test_review_ux3.set(svc, "m_auto_reconnect", true);
        final HashMap<String, Object> args = new HashMap<>();
        args.put(bluetooth_gnss_service.BT_ARG_SOURCE, bluetooth_gnss_service.SOURCE_TCP);
        args.put(bluetooth_gnss_service.BT_ARG_TCP_HOST, "127.0.0.1");
        args.put(bluetooth_gnss_service.BT_ARG_TCP_PORT, closed_port()); // the receiver is off
        final int tries = 20;
        final List<Integer> per_try = new ArrayList<>();
        String last_try = "";
        for (int i = 0; i < tries; i++) {
            final int before = text().length();
            svc.connect(args); // what the auto-reconnect loop posts every 15 s
            final Thread ct = svc.m_connect_thread;
            assertNotNull("premise: try " + (i + 1) + " started a connect thread", ct);
            ct.join(15000);
            assertFalse("premise: try " + (i + 1) + " ended", ct.isAlive());
            Thread.sleep(30); // the thread's last line
            last_try = text().substring(before);
            per_try.add(lines(last_try));
            assertFalse("premise: the receiver is off", svc.is_bt_connected());
        }
        int later = 0;
        for (int i = 10; i < tries; i++)
            later += per_try.get(i);
        // one line per try would already be 5,760 a day; allow that much and no more
        assertTrue("the receiver is off and tries 11-20 failed exactly like the ten before them, yet they wrote " + later
                + " lines (per try: " + per_try + "), about " + later / 10 * TRIES_A_DAY + " lines a day at one try every 15 s. Try "
                + tries + " in full: [" + last_try.trim().replace("\n", " | ") + "]", later <= 10);
    }

    // L6-J3  bluetooth_gnss_service.java:357-368 (start_ntrip_conn_if_specified_but_not_connected:
    // every 10 s while GGA arrives, "start_ntrip_conn_if_specified call connect_ntrip()..." and
    // Integer.parseInt((String) args.get(NTRIP_ARG_PORT)); its failure is written as "call
    // connect_ntrip exception: " + getStackTraceString(e) - never through ntrip_fail /
    // Log.repeat, so m_ntrip_last_fail stays null and nothing is ever counted or quiet).
    // Scenario: the person pastes or types the caster port with a space after it ("2101 ",
    // what a keyboard's suggestion bar or a copied line leaves). The settings field accepts
    // it: lib/settings_screen.dart:431-437 validates intParse(str), which trims, and pref's
    // PrefText then stores the text as typed. Java's Integer.parseInt does not trim, so no
    // NTRIP try ever starts, and for as long as the receiver is connected the trace gets the
    // call line and a NumberFormatException with its whole stack every 10 s (8,640 times a
    // day). Rule: "a repeating failure is one line per change plus a count".
    @Test
    public void l6_j3_an_ntrip_start_that_fails_the_same_way_every_10_s_is_counted() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        final HashMap<String, Object> args = new HashMap<>();
        args.put(bluetooth_gnss_service.NTRIP_ARG_HOST, "127.0.0.1");
        // "2101 " (as first found) is now trimmed and works; a letter O for a zero still fails, every 10 s
        args.put(bluetooth_gnss_service.NTRIP_ARG_PORT, "21O1");
        args.put(bluetooth_gnss_service.NTRIP_ARG_MOUNTPOINT, "MP");
        args.put(bluetooth_gnss_service.NTRIP_ARG_USER, "user");
        args.put(bluetooth_gnss_service.NTRIP_ARG_PASS, "pw");
        svc.m_start_connect_args = args;
        svc.m_all_ntrip_params_specified = true;
        svc.m_disable_ntrip = false;
        final int tries = 360; // one hour of GGA: a start every 10 s
        for (int i = 0; i < tries; i++) {
            svc.last_ntrip_connect_retry = 0; // 10 s later
            svc.start_ntrip_conn_if_specified_but_not_connected();
        }
        final String s = text();
        final int fails = test_review_log4.count(s, "call connect_ntrip exception");
        assertTrue("premise: the port as typed is refused: " + s.substring(0, Math.min(400, s.length())), fails > 0);
        assertTrue("premise: no NTRIP try ever ran", svc.m_ntrip_connecting_thread == null);
        // written once, then at the 10th and 100th: 3 in an hour
        // (the stack is deeper under JUnit than on a phone, so the count is of failures, not of lines)
        assertTrue("one hour with the caster port \"2101 \": the same NumberFormatException was written with its stack " + fails
                + " times (" + fails * 24 + " a day), each after a \"call connect_ntrip()\" line; the first: ["
                + s.substring(0, Math.min(700, s.length())).trim().replace("\n", " | ") + " ...]", fails <= 3);
    }

    // L6-J4  app_trace.java:227-236 (watch_step: "link: no data from the receiver for N s
    // (link still up)" once the last byte is STALL_NS = 5 s old, "link: data from the receiver
    // again after N s" at the next byte; both through plain lines, no count).
    // Scenario: a receiver set to a fix interval longer than 5 s (a logger or a power-saving
    // receiver at one fix every 10 s; CLAUDE.md round L3 already names receivers with "a 3-5 s
    // fix interval" for the Dart side). Nothing is wrong and nothing changes, yet every fix
    // is a "stall" and a "data again": two lines per fix, 17,280 a day at 10 s, in the steady
    // state. The stall rule knows no rhythm: the same receiver's first two lines say all
    // there is to say. Rule: "Log every state change, nothing per sentence or per fix."
    // Pure: the watch loop's own step on a simulated clock, one tick a second for an hour.
    @Test
    public void l6_j4_a_receiver_with_a_10_s_fix_interval_is_not_a_stall_per_fix() {
        final app_trace.watch w = new app_trace.watch(0);
        final List<String> out = new ArrayList<>();
        final long link_up = 1;
        long last_rx = 0;
        for (long t = 1; t <= 3600; t++) {
            if (t % 10 == 0)
                last_rx = t * S; // the receiver's burst of sentences for this fix
            out.addAll(app_trace.watch_step(w, t * S + S / 2, link_up * S, last_rx,
                    () -> "{\"v\":1,\"counts\":{\"nmea_ok\":3},\"events\":[],\"events_dropped\":0}", () -> "up"));
        }
        final List<String> stall = new ArrayList<>();
        for (String l : out)
            if (l.startsWith("link: "))
                stall.add(l);
        assertTrue("premise: the slow rhythm is noticed at all: " + out, !stall.isEmpty());
        // said once each, then counted (1st, 10th, 100th): 6 lines would do for the hour
        assertTrue("one hour of a healthy receiver that sends a fix every 10 s wrote " + stall.size() + " \"link:\" lines ("
                + stall.size() * 24 + " a day); the first four: " + stall.subList(0, Math.min(4, stall.size())), stall.size() <= 12);
    }

    static final String NOT_TAKEN = "no Android location provider took it";
    static final String NO_FIX = "no valid fix from the receiver";
    static final String SENT = "valid fix, sent to Android";

    // Checked and found right on 91b66e5 (PASSES): round L5's settle line in note_fix_state.
    // (a) After counted flips the state that holds 30 s is written exactly once, and the hours
    // after it write nothing. (b) A short dropout in an otherwise steady fix (40 s sent, 2 s
    // lost, for an hour) stays bounded: the loss, the first flip and the settled state, about
    // three lines per dropout, never one per fix. (c) A new session (gga_only_reset) starts
    // clean in the middle of flapping: its first two states are written, not counted.
    @Test
    public void l6_checked_the_settle_line_is_written_once_and_short_dropouts_stay_bounded() throws Exception {
        bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        svc.note_fix_state(true, true);
        svc.m_fix_state_ns -= 600 * S;
        svc.note_fix_state(false, false);
        for (int i = 0; i < 20; i++) {
            svc.m_fix_state_ns -= 3 * S;
            svc.note_fix_state(true, true);
            svc.m_fix_state_ns -= 3 * S;
            svc.note_fix_state(false, false);
        }
        svc.m_fix_state_ns -= 3 * S;
        svc.note_fix_state(true, false);
        for (int i = 0; i < 7200; i++) { // two hours at 1 Hz, not taken by Android
            svc.m_fix_state_ns -= S;
            svc.note_fix_state(true, false);
        }
        String s = text();
        assertEquals("(a) the settled state, once: " + s, 1, test_review_log4.count(s, NOT_TAKEN + " (steady for 30 s"));
        assertTrue("(a) 42 changes and two steady hours in a handful of lines: " + lines(s), lines(s) <= 6);
        assertFalse("(a) the flag is down again", svc.m_fix_flapping);

        // (b) 40 s sent, 2 s lost, for an hour
        int from = text().length();
        Log.repeat_clear();
        svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        svc.note_fix_state(true, true);
        int dropouts = 0;
        for (int sec = 0; sec < 3600; ) {
            for (int k = 0; k < 40; k++, sec++) {
                svc.m_fix_state_ns -= S;
                svc.note_fix_state(true, true);
            }
            for (int k = 0; k < 2; k++, sec++) {
                if (k > 0)
                    svc.m_fix_state_ns -= S;
                svc.note_fix_state(false, false);
            }
            svc.m_fix_state_ns -= S;
            dropouts++;
        }
        s = text().substring(from);
        assertTrue("(b) " + dropouts + " dropouts in an hour wrote " + lines(s) + " lines (at most 3 each): "
                + s.substring(0, Math.min(600, s.length())), lines(s) <= 3 * dropouts + 2);

        // (c) a new session in the middle of flapping
        svc.m_fix_state_ns -= S;
        svc.note_fix_state(true, true);
        assertTrue("premise: flapping", svc.m_fix_flapping);
        svc.gga_only_reset();
        from = text().length();
        svc.note_fix_state(false, false);
        svc.note_fix_state(true, true);
        s = text().substring(from);
        assertTrue("(c) the new session's first two states are written as themselves: " + s,
                s.contains(NO_FIX) && s.contains(SENT) && !s.contains("comes and goes"));
    }

    // Checked and found right on 91b66e5 (PASSES): the lock round L5 added. ntrip_fail and
    // ntrip_fail_keys_take synchronize on the static NTRIP_GEN updater and call Log.repeat
    // OUTSIDE it; Log.repeat takes app_trace.repeats' monitor, then (released) Log's class
    // monitor in append_logfile; ntrip_steady takes the keys, then resets them one by one. No
    // path holds two of the three at once, and none is held across a callback. Liveness:
    // failures from four threads (the connect thread and the stream watcher in the app),
    // "steady" from two, a new session (gga_only_reset) and Delete-the-log style writes from
    // two more, all at once; every thread must end, the key set must stay under its cap, and
    // close()'s generation bumps from two threads must all be counted.
    @Test
    public void l6_checked_ntrip_failure_bookkeeping_does_not_deadlock_and_stays_bounded() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        final AtomicReference<Throwable> err = new AtomicReference<>();
        final List<Thread> ts = new ArrayList<>();
        final int rounds = 3000;
        for (int k = 0; k < 4; k++) {
            final int id = k;
            ts.add(new Thread(() -> {
                try {
                    for (int i = 0; i < rounds; i++)
                        svc.ntrip_fail("l6 fail " + id + " " + (i % 100), "l6 failure text " + id);
                } catch (Throwable t) {
                    err.set(t);
                }
            }, "l6_fail_" + k));
        }
        for (int k = 0; k < 2; k++) {
            ts.add(new Thread(() -> {
                try {
                    for (int i = 0; i < rounds; i++) {
                        svc.m_ntrip_up_ns = System.nanoTime() - bluetooth_gnss_service.NTRIP_STEADY_NS - S;
                        svc.ntrip_steady();
                        bluetooth_gnss_service.NTRIP_GEN.incrementAndGet(svc);
                    }
                } catch (Throwable t) {
                    err.set(t);
                }
            }, "l6_steady_" + k));
        }
        ts.add(new Thread(() -> {
            try {
                for (int i = 0; i < rounds; i++)
                    svc.gga_only_reset();
            } catch (Throwable t) {
                err.set(t);
            }
        }, "l6_session"));
        ts.add(new Thread(() -> {
            try {
                for (int i = 0; i < rounds; i++)
                    Log.append_logfile("l6", "a line from another thread");
            } catch (Throwable t) {
                err.set(t);
            }
        }, "l6_writer"));
        for (Thread t : ts)
            t.start();
        for (Thread t : ts) {
            t.join(30000);
            assertFalse("thread " + t.getName() + " still runs after 30 s: a deadlock", t.isAlive());
        }
        assertEquals("no thread threw", null, err.get());
        assertEquals("every generation bump counted", 2 * rounds, svc.m_ntrip_gen);
        final int keys = svc.ntrip_fail_keys_take().size();
        assertTrue("the outage's key set stays under its cap: " + keys, keys <= bluetooth_gnss_service.NTRIP_FAIL_KEYS_MAX);
        assertFalse("this thread's quiet switch is untouched", Log.quiet());
    }
}
