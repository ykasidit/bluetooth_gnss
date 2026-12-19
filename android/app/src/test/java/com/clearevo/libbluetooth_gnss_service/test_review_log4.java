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
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

// Review round "log 4" of the trace-log work (commit ed3e356), Java side. Mostly the L3 quiet
// mechanism (Log.m_quiet inherited by threads, m_ntrip_last_fail, on_target_tcp_disconnected)
// and note_fix_state: cases where a line that matters is never written, a wrong line is
// written, or a state that alternates floods the trace. Every test FAILS on ed3e356 at its
// last assertion; production code is not changed here.
public class test_review_log4 {

    File trace;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l4", ".txt");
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

    static int count(String s, String what) {
        int n = 0;
        for (int i = s.indexOf(what); i >= 0; i = s.indexOf(what, i + 1))
            n++;
        return n;
    }

    static bluetooth_gnss_service service() throws Exception {
        return (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
    }

    static final String OK = "ICY 200 OK\r\n\r\n";
    static final String REFUSED = "HTTP/1.1 401 Unauthorized\r\n\r\n";

    // a local caster: the n-th connection gets answer(n) after the request's blank line and is
    // then kept (the test writes to it or closes it); null = no answer at all
    static class caster implements AutoCloseable {
        final ServerSocket ss = new ServerSocket(0, 16, InetAddress.getLoopbackAddress());
        final java.util.function.IntFunction<String> answer;
        final AtomicInteger conns = new AtomicInteger();
        final List<Socket> socks = new ArrayList<>();
        final Thread acc = new Thread(this::serve, "fake_caster_l4");

        caster(java.util.function.IntFunction<String> answer) throws Exception {
            this.answer = answer;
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
                    final int n = conns.get() + 1;
                    final String a = answer.apply(n);
                    if (a != null) {
                        final OutputStream os = c.getOutputStream();
                        os.write(a.getBytes(StandardCharsets.US_ASCII));
                        os.flush();
                    }
                    synchronized (socks) {
                        socks.add(c);
                    }
                    conns.set(n);
                    if (REFUSED.equals(a))
                        c.close();
                }
            } catch (Exception e) {
                // closed at the end of the test
            }
        }

        Socket last() throws Exception {
            synchronized (socks) {
                return socks.get(socks.size() - 1);
            }
        }

        void wait_conns(int n) throws Exception {
            for (int i = 0; i < 500 && conns.get() < n; i++)
                Thread.sleep(10);
            assertEquals("premise: the caster got connection " + n, n, conns.get());
        }

        int port() {
            return ss.getLocalPort();
        }

        @Override
        public void close() throws Exception {
            ss.close();
            synchronized (socks) {
                for (Socket s : socks)
                    s.close();
            }
        }
    }

    static void ntrip_try(bluetooth_gnss_service svc, int port) throws Exception {
        svc.connect_ntrip("127.0.0.1", port, "MP", "user", "pw");
        final Thread t = svc.m_ntrip_connecting_thread;
        assertNotNull("premise: the try runs on the service's NTRIP thread", t);
        t.join(10000);
        assertFalse("premise: the try ended", t.isAlive());
    }

    static void wait_up(bluetooth_gnss_service svc, boolean up) throws Exception {
        for (int i = 0; i < 500 && svc.is_ntrip_connected() != up; i++)
            Thread.sleep(10);
        assertEquals("premise: NTRIP stream up", up, svc.is_ntrip_connected());
    }

    void wait_text(String what) throws Exception {
        for (int i = 0; i < 500 && !text().contains(what); i++)
            Thread.sleep(10);
        assertTrue("premise: the trace has \"" + what + "\": " + text(), text().contains(what));
    }

    // the receiver link as stream_conn.add_send_buffer (stream_conn.java:139-140) does it
    static class no_write_link implements gnss_link {
        final LinkedBlockingQueue<byte[]> q = new LinkedBlockingQueue<>();

        public void connect() {
        }

        public boolean is_connected() {
            return true;
        }

        public boolean is_conn_state_watcher_alive() {
            return true;
        }

        public void add_send_buffer(byte[] buffer) {
            rfcomm_conn_mgr.offer_bounded(q, buffer, 4);
        }

        public void close() {
        }
    }

    static final String READER_END = "ntrip reader loop"; // phase 5: the one reader loop writes why the stream ended

    // L4-J1  Log.java:245-251 (m_quiet is inherited when a thread is CREATED) with
    // ntrip_conn_mgr.java:189-191 (the stream's reader thread is created on the connecting
    // thread, which bluetooth_gnss_service.java:633 made quiet for a retry) and :583 / :1319
    // (set_quiet(false) is only ever called on the watcher thread). Nothing lifts the flag on
    // the reader thread: it is silent for its whole life.
    // Scenario: RTK on a tablet that runs for days. The first NTRIP try of the session fails
    // (mobile data not up yet, a 401 while the account is still in use elsewhere) - the common
    // case - and the retry 10 s later gets the stream, which then runs for hours. When that
    // stream ends, the one line that says WHY (inputstream_to_queue_reader_thread.java:76:
    // "ending with exception: SocketTimeoutException" = no data for 20 s, "invalid n_read -1"
    // = the caster closed it, "Connection reset" = the network) is not written; the trace has
    // only the watcher's "sock_is_reader_thread died" and "on_target_tcp_disconnected()".
    // A stream that came up at the first try writes the reason (the control below), so the
    // same loss is explained or not depending on a failure hours earlier.
    @Test
    public void l4_j1_a_stream_that_came_up_on_a_retry_still_says_why_it_ended() throws Exception {
        // control: first try accepted, the caster closes the stream later
        bluetooth_gnss_service svc = service();
        try (caster c = new caster(n -> OK)) {
            ntrip_try(svc, c.port());
            wait_up(svc, true);
            c.last().close();
            wait_up(svc, false);
            wait_text(READER_END);
        }
        assertEquals("premise: a first-try stream writes why its reader ended", 1, count(text(), READER_END));

        // the same loss on a stream that came up on the retry after one failure
        svc = service();
        svc.g_rfcomm_mgr = new no_write_link();
        try (caster c = new caster(n -> n == 1 ? REFUSED : OK)) {
            ntrip_try(svc, c.port());
            assertNotNull("premise: the first try failed", svc.m_ntrip_last_fail);
            ntrip_try(svc, c.port());
            wait_up(svc, true);
            svc.m_ntrip_up_ns = System.nanoTime() - bluetooth_gnss_service.NTRIP_STEADY_NS - 1_000_000_000L; // it held over a minute
            final OutputStream os = c.last().getOutputStream();
            os.write(new byte[]{(byte) 0xD3, 0, 0});
            os.flush();
            wait_text("stream up for a minute"); // the failure is over, the watcher is no longer quiet
            c.last().close();
            wait_up(svc, false);
            wait_text("on_target_tcp_disconnected()");
            Thread.sleep(200); // the reader's last lines
        }
        final String s = text();
        assertEquals("the stream ran over a minute, the failure before it was declared over, and when the caster closed it the reader's "
                + "reason line is missing (its thread inherited the retry's quiet flag for good). Lines after the stream proved steady: ["
                + s.substring(s.indexOf("stream up for a minute")).trim() + "]", 2, count(s, READER_END));
    }

    // L4-J2  Log.java:214-218 (repeat: repeat_line counts the occurrence, THEN d() drops the
    // line on a quiet thread) with bluetooth_gnss_service.java:685-689 (on_read runs on the
    // stream's watcher thread, quiet for the first minute of a stream that followed a failure)
    // and rfcomm_conn_mgr.java:509-519 (offer_bounded: Log.repeat "rtcm dropped").
    // Scenario: corrections to a receiver that takes no writes (a BLE receiver without a
    // write characteristic, a TCP / USB bridge that is read-only, a stalled SPP link), on a
    // stream that came up on the retry after one failed try. The queue (256) fills inside the
    // first minute at a few RTCM reads a second. The first "rtcm: the receiver takes no
    // writes, N buffers queued: oldest correction dropped unsent" is counted but swallowed by
    // the quiet flag; every later one is "again": the trace only ever gets "again (10
    // times): rtcm dropped" - the full text that says what is wrong is never written in this
    // session. The same holds for any Log.repeat first seen on a quiet thread.
    @Test
    public void l4_j2_a_repeating_failure_first_seen_on_a_quiet_thread_is_still_written_in_full_once() throws Exception {
        final bluetooth_gnss_service svc = service();
        svc.g_rfcomm_mgr = new no_write_link();
        try (caster c = new caster(n -> n == 1 ? REFUSED : OK)) {
            ntrip_try(svc, c.port());
            assertNotNull("premise: the first try failed", svc.m_ntrip_last_fail);
            ntrip_try(svc, c.port());
            wait_up(svc, true);
            final OutputStream os = c.last().getOutputStream();
            for (int i = 0; i < 12; i++) { // the stream's first seconds: reads the receiver does not take
                os.write(new byte[]{(byte) 0xD3, 0, 0});
                os.flush();
                Thread.sleep(30);
            }
            for (int i = 0; i < 300 && svc.m_ntrip_cb_count < 6; i++)
                Thread.sleep(10);
            assertTrue("premise: more reads arrived than the link's queue holds: " + svc.m_ntrip_cb_count, svc.m_ntrip_cb_count >= 6);
            svc.m_ntrip_up_ns = System.nanoTime() - bluetooth_gnss_service.NTRIP_STEADY_NS - 1_000_000_000L; // a minute later
            for (int i = 0; i < 40; i++) {
                os.write(new byte[]{(byte) 0xD3, 0, 0});
                os.flush();
                Thread.sleep(30);
            }
            wait_text("stream up for a minute");
            Thread.sleep(200);
            svc.m_ntrip_conn_mgr.close();
        }
        final String s = text();
        assertTrue("corrections were dropped unsent for the whole stream and the trace never says so in words; all it has about it: ["
                + String.join(" | ", lines_with(s, "rtcm")) + "]", s.contains("takes no writes"));
    }

    static List<String> lines_with(String s, String what) {
        final List<String> out = new ArrayList<>();
        for (String l : s.split("\n"))
            if (l.contains(what))
                out.add(l.trim());
        return out;
    }

    static final String DROPPED = "the caster dropped the stream within a minute of accepting it";

    // L4-J3  bluetooth_gnss_service.java:1323-1326 (on_target_tcp_disconnected: the "dropped
    // within a minute" key replaces m_ntrip_last_fail WITHOUT Log.repeat_reset of the failure
    // it replaces) against :642-647 (the connect thread's catch: a different key resets the
    // old one, so "dropped" starts at 1 again each time).
    // Scenario: two failures taking turns - a caster that lets the login in and closes the
    // stream, then refuses the next login (one session per account while the old one is
    // still being torn down; a ban that alternates; mobile data that comes and goes: resolve
    // failure, then accepted-and-cut). Each refusal resets the "dropped" count, so "dropped"
    // is written in full on every cycle (one line per 20 s for as long as it lasts), while
    // the refusal, never reset, is counted silently: after its first line the trace reads as
    // if only drops happened. One line per change plus a count is the rule for both.
    @Test
    public void l4_j3_two_ntrip_failures_taking_turns_do_not_write_one_of_them_in_full_each_cycle() throws Exception {
        final bluetooth_gnss_service svc = service();
        final int cycles = 6;
        try (caster c = new caster(n -> n % 2 == 1 ? REFUSED : OK)) {
            for (int i = 0; i < cycles; i++) {
                ntrip_try(svc, c.port()); // refused
                ntrip_try(svc, c.port()); // accepted ...
                wait_up(svc, true);
                c.last().close();         // ... and dropped
                wait_up(svc, false);
                for (int w = 0; w < 300 && svc.m_ntrip_up_ns != 0; w++)
                    Thread.sleep(10);
                assertEquals("premise: the drop reached the service", 0, svc.m_ntrip_up_ns);
            }
        }
        final String s = text();
        int full = 0;
        for (String l : lines_with(s, DROPPED))
            if (!l.contains("again ("))
                full++;
        final int refusals = lines_with(s, "m_ntrip_conn_mgr.connect() exception").size() + lines_with(s, "again (").size() - (lines_with(s, DROPPED).size() - full);
        assertTrue(cycles + " cycles of refused / accepted-then-dropped: \"dropped\" written in full " + full + " times (once per cycle), the refusal (which came back "
                + (cycles - 1) + " times) has " + refusals + " line(s)", full <= 2);
    }

    // L4-J4  bluetooth_gnss_service.java:639-647 (the NTRIP thread's catch reports whatever
    // ends connect(), with no check that its try was stopped: no generation, `closing` not
    // read) with :777-783 (close() closes the manager under the running try).
    // Scenario: the caster is slow or silent after the TCP connect (a busy caster, a captive
    // portal, a wrong port that accepts) and the person taps Disconnect while the try waits
    // (up to 20 s). close() closes the socket; the try then "fails" with "Socket closed" and
    // the trace - after the person's own stop - gets "m_ntrip_conn_mgr.connect() exception:
    // java.net.SocketException: Socket closed" with its whole stack (getStackTraceString, not
    // the 6 frames of short_stack), a toast "NTRIP Connect Failed" is posted, and
    // m_ntrip_last_fail is left set by a session that is over. House rule: "A result that
    // arrives after its attempt was stopped or replaced reports nothing"; the receiver link
    // does this (m_link_gen, UX round 5: the person's Disconnect is never a failure).
    @Test
    public void l4_j4_the_persons_disconnect_during_an_ntrip_try_is_not_written_as_an_ntrip_failure() throws Exception {
        final bluetooth_gnss_service svc = test_review_log1.svc(); // the real service; close() runs as on a phone
        try (caster c = new caster(n -> null)) {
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
        assertFalse("the person disconnected, and the trace then reports an NTRIP failure (m_ntrip_last_fail=" + svc.m_ntrip_last_fail + "): ["
                + String.join(" | ", lines_with(after, "exception")) + "]", after.contains("m_ntrip_conn_mgr.connect() exception"));
    }

    // L4-J5  bluetooth_gnss_service.java:723-733 (note_fix_state: one line per change of the
    // fix state, no limit) called per RMC at :2656.
    // Scenario: a receiver at the edge of a fix - the car tablet parked in a garage or under
    // a roof, a receiver on a window sill, a walk under trees: RMC status goes A, V, A, V for
    // as long as it stays there (hours, for the parked car). Each flip is "a change", so the
    // trace gets "position: no valid fix from the receiver, nothing sent" / "position: valid
    // fix, ..." in turn: up to one line a second at 1 Hz (86400 a day), ten at 10 Hz. L3-D1
    // found the same for Dart's sending / stale; the rule ("a repeating failure is one line
    // per change plus a count", app_trace.txt holds days) applies to a state that alternates.
    // (In this JVM setMock cannot run, so the valid side is state 3 "no provider took it";
    // the flapping and the lines are the same for state 2.)
    @Test
    public void l4_j5_a_receiver_at_the_edge_of_a_fix_does_not_write_a_position_line_per_flip() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(test_review_log3.svc_no_ctx.class);
        final HashMap<String, Object> p = new HashMap<>();
        p.put("lat_ts", System.currentTimeMillis());
        p.put("lat", 48.1173);
        p.put("lon", 11.5167);
        p.put("hdop", 0.9);
        p.put("GN_RMC_count", 1);
        final HashMap<String, Object> ok = new HashMap<>(p), bad = new HashMap<>(p);
        ok.put("status", "Valid");
        bad.put("status", "Invalid");
        assertNotNull("premise: the valid RMC gives a fix", bluetooth_gnss_service.fix_from_params(ok, 5.0, new String[]{}));
        assertTrue("premise: the void RMC gives none", bluetooth_gnss_service.fix_from_params(bad, 5.0, new String[]{}) == null);
        final int secs = 600; // ten minutes at 1 Hz, the status flipping every 3 s
        for (int i = 0; i < secs; i++)
            svc.onPositionUpdate(new HashMap<>(i / 3 % 2 == 0 ? ok : bad));
        final int n = lines_with(text(), "position: ").size();
        assertTrue(n + " \"position:\" lines in " + secs + " s of a fix that comes and goes every 3 s (" + (n * 86400L / secs) + " lines a day)", n <= 20);
    }
}
