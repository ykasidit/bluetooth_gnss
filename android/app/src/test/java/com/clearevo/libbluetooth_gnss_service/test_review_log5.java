package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

// Review round "log 5" of the trace-log work (commit a73d317), Java side: what round L4
// changed (the shared quiet switch, m_ntrip_gen, the two-failure counts, the fix flap
// limiter). Tests l5_j1..l5_j3 FAIL on a73d317 at their last assertion; l5_checked_* pass
// and record what was checked. Production code is not changed here.
public class test_review_log5 {

    File trace;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l5", ".txt");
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

    static List<String> lines_with(String s, String what) {
        return test_review_log4.lines_with(s, what);
    }

    static void wait_dropped(bluetooth_gnss_service svc) throws Exception {
        test_review_log4.wait_up(svc, false);
        for (int w = 0; w < 300 && svc.m_ntrip_up_ns != 0; w++)
            Thread.sleep(10);
        assertEquals("premise: the drop reached the service", 0, svc.m_ntrip_up_ns);
    }

    static final long S = 1_000_000_000L;
    static final String NOT_TAKEN = "no Android location provider took it";
    static final String NO_FIX = "no valid fix from the receiver";
    static final String SENT = "valid fix, sent to Android";

    // L5-J1  bluetooth_gnss_service.java:745-765 (note_fix_state: a change away from a state
    // that held under FIX_STEADY_NS goes to Log.repeat(FIX_FLAP_KEY, ...), which writes the
    // 1st, 10th, 100th... only, and the state the flapping ENDS in is never written: nothing
    // looks at the state again until it changes).
    // Scenario: the car tablet leaves a car park. The fix comes and goes for half a minute
    // (sent / no fix every few seconds), then the receiver has a steady fix - but Android
    // has stopped taking it (the mock-location app was changed, a provider vanished): state
    // 3, "valid fix, but no Android location provider took it", for the next two hours. That
    // change came under 30 s after the last flip, so it is flap number 13: counted, not
    // written. The trace's last word on the position is the first flap line ("... now:
    // position: valid fix, sent to Android") and "again (10 times)"; the one line that says
    // why no app gets a location is never written, for as long as the state lasts. The same
    // holds for any state the flapping settles in (no fix for hours while the trace's last
    // line says "sent"). L4-J5 asked for one line per change plus a count; the count must
    // not swallow the change that stays.
    @Test
    public void l5_j1_the_state_a_flapping_fix_settles_in_is_written() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        svc.note_fix_state(true, true); // the session's first fix: sent
        svc.m_fix_state_ns -= 600 * S; // ten minutes of driving
        svc.note_fix_state(false, false); // into the car park
        for (int i = 0; i < 6; i++) { // the fix comes and goes, a few seconds each
            svc.m_fix_state_ns -= 3 * S;
            svc.note_fix_state(true, true);
            svc.m_fix_state_ns -= 3 * S;
            svc.note_fix_state(false, false);
        }
        svc.m_fix_state_ns -= 3 * S;
        svc.note_fix_state(true, false); // a steady fix again, but no provider takes it
        for (int i = 0; i < 7200; i++) { // ... for two hours at 1 Hz
            svc.m_fix_state_ns -= S;
            svc.note_fix_state(true, false);
        }
        final String s = text();
        assertTrue("premise: the first fix and the loss were written: " + s, s.contains(SENT) && s.contains(NO_FIX));
        assertTrue("premise: the flapping was counted: " + s, s.contains("comes and goes"));
        assertEquals("premise: the service knows the state", 3, svc.m_fix_state);
        final List<String> pos = lines_with(s, "position");
        assertTrue("two hours in \"valid fix, but no Android location provider took it\" and the trace never says so; its position lines: ["
                + String.join(" | ", pos) + "]", s.contains(NOT_TAKEN));
    }

    static final String OK = test_review_log4.OK;
    static final String REFUSED = test_review_log4.REFUSED;
    // the answer and a first data byte: the blank line alone is skipped since L16-J2
    static final String OK_DATA = OK + "X";
    static final String DROPPED = test_review_log4.DROPPED;

    // L5-J2  bluetooth_gnss_service.java:577-586 (ntrip_steady: when a stream proves steady
    // only the LAST failure's count is reset, Log.repeat_reset(fail)) with :659-662 and
    // :1359-1361 (since L4-J3 a change of failure no longer resets the one it replaces).
    // Every other failure of that outage keeps its count across the recovery.
    // Scenario: RTK over mobile data. An outage: the caster accepts and cuts the stream
    // (written in full, count 1), then refuses a login (written, count 1), then the stream
    // comes back and stays: "ntrip: stream up for a minute after failing with: ...401...",
    // the refusal's count is reset, the drop's is not. Hours later the caster starts cutting
    // the stream again: Log.repeat counts it as the 2nd of its kind and writes nothing,
    // m_ntrip_last_fail is set, so every retry from there is quiet. The new outage is not
    // named in the trace until its 9th cut ("again (10 times)", minutes later) - and never
    // if it ends before that. app_trace.repeat_reset: "the failure stopped: its next
    // occurrence is written in full".
    @Test
    public void l5_j2_a_failure_that_returns_after_the_stream_recovered_is_written_in_full_again() throws Exception {
        final bluetooth_gnss_service svc = test_review_log4.service();
        svc.g_rfcomm_mgr = new test_review_log4.no_write_link();
        try (test_review_log4.caster c = new test_review_log4.caster(n -> n == 2 ? REFUSED : OK)) {
            test_review_log4.ntrip_try(svc, c.port()); // accepted ...
            test_review_log4.wait_up(svc, true);
            c.last().close(); // ... and cut
            wait_dropped(svc);
            test_review_log4.ntrip_try(svc, c.port()); // refused
            assertTrue("premise: the refusal is the last failure: " + svc.m_ntrip_last_fail, svc.m_ntrip_last_fail.contains("Unauthorized"));
            test_review_log4.ntrip_try(svc, c.port()); // accepted, and this one stays
            test_review_log4.wait_up(svc, true);
            svc.m_ntrip_up_ns = System.nanoTime() - bluetooth_gnss_service.NTRIP_STEADY_NS - S;
            OutputStream os = c.last().getOutputStream();
            os.write(new byte[]{(byte) 0xD3, 0, 0});
            os.flush();
            wait_text("stream up for a minute");
            assertNull("premise: the outage is over", svc.m_ntrip_last_fail);
            c.last().close(); // hours later the steady stream ends
            wait_dropped(svc);
            wait_text("on_target_tcp_disconnected()");

            test_review_log4.ntrip_try(svc, c.port()); // the new outage: accepted ...
            test_review_log4.wait_up(svc, true);
            c.last().close(); // ... and cut within the minute
            wait_dropped(svc);
            for (int i = 0; i < 300 && svc.m_ntrip_last_fail == null; i++)
                Thread.sleep(10);
        }
        assertTrue("premise: the service took the cut as a failure (its retries are quiet now): " + svc.m_ntrip_last_fail,
                svc.m_ntrip_last_fail != null && svc.m_ntrip_last_fail.contains("dropped the stream"));
        final String s = text();
        final String after = s.substring(s.indexOf("stream up for a minute"));
        assertTrue("the stream had recovered; the caster then cut a new stream within a minute, the retries went quiet, and the trace does not "
                + "name the new failure (its count from the outage before was kept). NTRIP lines of the service after the recovery: ["
                + String.join(" | ", lines_with(after, "btgnss_service")) + "]", after.contains(DROPPED));
    }

    // L5-J3  ntrip_conn_mgr.java:232-236 (connect_or_get_mount_point_list's own catch:
    // Log.d "connect() exception: " + the whole stack, with no idea that close() caused it)
    // with bluetooth_gnss_service.java:812-817 (close() closes the manager under the try).
    // Scenario (L4-J4's): the caster is slow or silent after the TCP connect and the person
    // taps Disconnect while the first try waits. L4 made the service's thread silent for a
    // stopped try (m_ntrip_gen), but the manager's line is still written: after the person's
    // own stop the trace has "connect() exception: java.net.SocketException: Socket closed"
    // and its stack (15+ lines), which reads as an NTRIP failure. CLAUDE.md L4: "the
    // person's Disconnect during a try is not an NTRIP failure (no line, ...)".
    @Test
    public void l5_j3_the_persons_disconnect_during_an_ntrip_try_writes_no_exception_at_all() throws Exception {
        final bluetooth_gnss_service svc = test_review_log1.svc();
        try (test_review_log4.caster c = new test_review_log4.caster(n -> null)) {
            svc.connect_ntrip("127.0.0.1", c.port(), "MP", "user", "pw");
            final Thread t = svc.m_ntrip_connecting_thread;
            c.wait_conns(1);
            Thread.sleep(100);
            assertTrue("premise: the try is waiting for the caster's answer", t.isAlive());
            svc.close(); // the person's Disconnect
            t.join(10000);
            assertFalse("premise: close() ended the try", t.isAlive());
        }
        final String s = text();
        assertTrue("premise: close() ran: " + s, s.contains("close()0"));
        final String after = s.substring(s.indexOf("close()0"));
        assertFalse("premise: the service's own thread reports nothing (L4-J4)", after.contains("m_ntrip_conn_mgr.connect() exception"));
        final List<String> ex = lines_with(after, "xception");
        assertTrue("the person disconnected, and the trace then has " + after.split("\n").length + " lines, among them an exception with its stack: ["
                + String.join(" | ", ex) + "]", ex.isEmpty());
    }

    // the receiver link fails with an Error (not an Exception) when corrections are written to it
    static class dying_link extends test_review_log4.no_write_link {
        @Override
        public void add_send_buffer(byte[] buffer) {
            throw new OutOfMemoryError("l5 test: no memory for the correction buffer");
        }
    }

    // L5-J4  Log.java:199-203 (the crash handler writes through _log, which returns at once
    // on a quiet thread, Log.java:270-272) with bluetooth_gnss_service.java:647 (a retry's
    // connect thread is quiet, and so are the stream's watcher and reader threads it starts,
    // until the stream held a minute).
    // Scenario: the first NTRIP try of the session fails, a retry gets the stream, and inside
    // its first minute something on the stream's thread dies with an Error (out of memory on
    // a small tablet, a NoClassDefFoundError, a StackOverflowError: on_read and the watcher
    // catch Exception only). The app dies, as it must - and "CRASH: uncaught exception in
    // thread ..." is not in the trace, because the thread that died was quiet. The control
    // (a stream that came up at the first try) writes it. CLAUDE.md "What the trace covers":
    // uncaught Java exceptions.
    @Test
    public void l5_j4_a_crash_on_a_quiet_thread_is_still_written() throws Exception {
        // another test class may have put the JVM's default handler back: install ours afresh
        final Thread.UncaughtExceptionHandler saved = Thread.getDefaultUncaughtExceptionHandler();
        Log.m_crash_handler = false;
        try {
            l5_j4_body();
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(saved);
        }
    }

    void l5_j4_body() throws Exception {
        Log.install_crash_handler();
        // control: the stream came up at the first try; its first bytes (the blank line
        // after "ICY 200 OK", the blank line skipped since L16-J2) go to the receiver link, which dies
        bluetooth_gnss_service svc = test_review_log4.service();
        svc.g_rfcomm_mgr = new dying_link();
        try (test_review_log4.caster c = new test_review_log4.caster(n -> OK_DATA)) {
            test_review_log4.ntrip_try(svc, c.port());
            wait_text("CRASH: uncaught exception");
        }
        assertEquals("premise: a crash on a first-try stream's thread is written", 1, lines_with(text(), "CRASH: uncaught exception").size());

        // the same crash on a stream that came up on the retry after one failure
        svc = test_review_log4.service();
        svc.g_rfcomm_mgr = new dying_link();
        try (test_review_log4.caster c = new test_review_log4.caster(n -> n == 1 ? REFUSED : OK_DATA)) {
            test_review_log4.ntrip_try(svc, c.port());
            assertNotNull("premise: the first try failed", svc.m_ntrip_last_fail);
            test_review_log4.ntrip_try(svc, c.port());
            final Thread watcher = svc.m_ntrip_conn_mgr.m_conn_state_watcher;
            assertNotNull("premise: the retry got the stream", watcher);
            watcher.join(5000);
            assertFalse("premise: the Error ended the stream's watcher thread", watcher.isAlive());
            assertTrue("premise: it died in the receiver link's write: " + svc.m_ntrip_cb_count, svc.m_ntrip_cb_count == 1 && svc.m_ntrip_cb_count_added_to_send_buffer == 0);
            Thread.sleep(100);
        }
        final String s = text();
        assertEquals("an Error ended the NTRIP stream's thread (on a phone: the app) and the trace has no CRASH line for it: the thread was quiet. "
                + "CRASH lines: " + lines_with(s, "CRASH"), 2, lines_with(s, "CRASH: uncaught exception").size());
    }

    // a caster that accepts the login and closes the stream at once, n times
    static class cut_caster implements AutoCloseable {
        final ServerSocket ss = new ServerSocket(0, 16, InetAddress.getLoopbackAddress());
        final AtomicInteger conns = new AtomicInteger();
        final Thread acc = new Thread(this::serve, "fake_caster_l5");

        cut_caster() throws Exception {
            acc.setDaemon(true);
            acc.start();
        }

        void serve() {
            try {
                while (true) {
                    final Socket c = ss.accept();
                    final InputStream is = c.getInputStream();
                    int b, run = 0;
                    while (run < 4 && (b = is.read()) >= 0)
                        run = (b == '\r' || b == '\n') ? run + 1 : 0;
                    final OutputStream os = c.getOutputStream();
                    os.write(OK.getBytes(StandardCharsets.US_ASCII));
                    os.flush();
                    c.close();
                    conns.incrementAndGet();
                }
            } catch (Exception e) {
                // closed at the end of the test
            }
        }

        @Override
        public void close() throws Exception {
            ss.close();
        }
    }

    // bluetooth_gnss_service.java connect_ntrip: m_ntrip_up_ns was set on the connect thread AFTER
    // mgr.connect() returned, while the watcher thread started inside connect()
    // (ntrip_conn_mgr.java) can report a dead reader at once; a report that came first saw
    // up == 0, wrote the uncounted line "on_target_tcp_disconnected()" instead of the counted
    // "dropped within a minute", left no failure (the next try loud again), and the connect
    // thread then marked the dead stream as up. Round L5 saw the window by reading and let 2 of
    // 40 through; it is a finding since R6 (R6-C3): the watcher's report now waits for the try's
    // own bookkeeping, and this test reads each try's outcome from the service's state after
    // both threads ended (no sleeps, no lines other tests' threads can add to).
    static final String DROP_KEY = "ntrip: the caster dropped the stream within a minute of accepting it";

    @Test
    public void l5_checked_a_stream_cut_right_after_it_was_accepted_is_counted() throws Exception {
        final bluetooth_gnss_service svc = test_review_log4.service();
        final int tries = 40;
        int uncounted = 0, stale_up = 0, accepted = 0;
        try (cut_caster c = new cut_caster()) {
            for (int i = 0; i < tries; i++) {
                final long counted = Log.repeat_count(DROP_KEY);
                test_review_log4.ntrip_try(svc, c.ss.getLocalPort()); // joins the connect thread
                final Thread watcher = svc.m_ntrip_conn_mgr.m_conn_state_watcher;
                if (watcher == null)
                    continue; // the cut came before the answer was read: a failed try, not an accepted stream
                accepted++;
                watcher.join(10000); // the reader meets the cut, the watcher reports and ends
                assertFalse("premise: the watcher ended", watcher.isAlive());
                if (Log.repeat_count(DROP_KEY) <= counted)
                    uncounted++;
                if (svc.m_ntrip_up_ns != 0)
                    stale_up++;
            }
        }
        assertTrue("premise: most tries were accepted before the cut: " + accepted + " of " + tries, accepted >= tries / 2);
        assertEquals(accepted + " tries accepted and cut at once: " + uncounted + " were not counted as a drop (the watcher reported before the "
                + "connect thread had noted the stream), " + stale_up + " left the dead stream marked up", 0, uncounted + stale_up);
        assertEquals("the failure is known: the next try is a quiet retry", DROP_KEY, svc.m_ntrip_last_fail);
    }

    // Checked and found right on a73d317 (these PASS):
    // - Log.java:247-258: every thread's default switch is one shared object (inherited from
    //   the first thread that read it), but nothing ever sets an existing switch to true:
    //   set_quiet makes a new one, lift_ntrip_quiet only writes false. A quiet NTRIP retry
    //   does not quiet the thread that called connect_ntrip (the receiver's read thread),
    //   threads that thread starts later, or a thread started before.
    // - Log.repeat writes on a quiet thread; Log.d does not.
    @Test
    public void l5_checked_a_quiet_retry_quiets_only_its_own_threads() throws Exception {
        final AtomicBoolean before = Log.quiet_switch();
        final Thread[] child = new Thread[1];
        final boolean[] seen = new boolean[4];
        final Thread retry = new Thread(() -> {
            final AtomicBoolean sw = Log.set_quiet(true);
            child[0] = new Thread(() -> {
                seen[0] = Log.quiet_switch() == sw; // the stream's threads share the retry's switch
                Log.d("l5", "quiet child line");
                Log.repeat("l5", "l5 key", "repeat on a quiet thread");
            });
            child[0].start();
            try {
                child[0].join(5000);
            } catch (InterruptedException e) {
                // the test fails below
            }
            Log.set_quiet(false); // the retry's own thread, as connect_ntrip's thread does
            seen[1] = sw.get(); // ... which leaves the stream's threads quiet
        });
        retry.start();
        retry.join(10000);
        final Thread later = new Thread(() -> seen[2] = !Log.quiet());
        later.start();
        later.join(5000);
        seen[3] = Log.quiet_switch() == before && !Log.quiet();
        Log.d("l5", "caller line");
        final String s = text();
        assertTrue("the stream's threads share the retry's switch", seen[0]);
        assertTrue("un-quieting the retry's own thread leaves them quiet", seen[1]);
        assertTrue("a thread the caller starts later is not quiet", seen[2]);
        assertTrue("the caller's switch is untouched", seen[3]);
        assertFalse(s, s.contains("quiet child line"));
        assertTrue(s, s.contains("repeat on a quiet thread") && s.contains("caller line"));
    }

    // - Log.scrub over what an NTRIP failure can carry into fail_key / short_stack / the toast
    //   line: Android's connect and resolver messages (host, both addresses), IPv6.
    // - fail_key: the same failure with other ports / timings is the same key.
    @Test
    public void l5_checked_ntrip_failure_texts_carry_no_host_or_address() {
        final String[] msgs = {
                "java.net.ConnectException: failed to connect to base.example.org/203.0.113.7 (port 2101) from /192.168.1.23 (port 40512) after 10000ms: isConnected failed: ECONNREFUSED (Connection refused)",
                "java.net.UnknownHostException: Unable to resolve host \"base.example.org\": No address associated with hostname",
                "java.net.SocketTimeoutException: failed to connect to base.example.org/2001:db8::17 (port 2101) from /fe80::1c2d:3eff:fe4f:5a6b%wlan0 (port 40512) after 10000ms",
                "java.net.UnknownHostException: base.example.org",
        };
        for (String m : msgs) {
            final String out = Log.scrub("m_ntrip_conn_mgr.connect() exception: " + m);
            assertFalse(out, out.contains("example") || out.contains("203.") || out.contains("192.168") || out.contains("2001:") || out.contains("fe80"));
        }
        final String a = bluetooth_gnss_service.fail_key(new java.net.ConnectException("failed to connect to base.example.org/203.0.113.7 (port 2101) from /192.168.1.23 (port 40512) after 10000ms"));
        final String b = bluetooth_gnss_service.fail_key(new java.net.ConnectException("failed to connect to base.example.org/203.0.113.7 (port 2101) from /192.168.1.23 (port 51877) after 10003ms"));
        assertEquals(a, b);
        assertFalse(a, a.contains("example") || a.contains("203"));
    }
}
