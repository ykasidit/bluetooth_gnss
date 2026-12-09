package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

// Review round "log 12" of the trace-log work (commit 56fe8a8), Java side. Read and run for
// this round: every Log line of the service, the link managers, the NTRIP manager, MainActivity,
// the two receivers and Util against Log.scrub; the per-read / per-fix catch sites; the mock
// activation and Play services retry lines; the quiet retries with DATA flowing (rounds L6-L8
// drove them with a receiver that sends nothing). l12_j1 FAILS on 56fe8a8 at its last
// assertion; l12_checked PASSES and records what was found right. Production code is not
// changed here. Both need the host parser library (cargo build --release in rust/).
public class test_review_log12 {

    File trace;
    final List<AutoCloseable> to_close = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l12", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void close_trace() throws Exception {
        for (AutoCloseable c : to_close) {
            try {
                c.close();
            } catch (Throwable ignored) {
            }
        }
        Thread.sleep(50);
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        bluetooth_gnss_service.g_last_end_reason = "";
        bluetooth_gnss_service.g_last_end_ts = 0;
        trace.delete();
    }

    String text() throws Exception {
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    static String ck(String body) {
        int c = 0;
        for (byte b : body.getBytes(StandardCharsets.US_ASCII))
            c ^= b;
        return "$" + body + String.format("*%02X\r\n", c);
    }

    // one epoch of a receiver set up for RTK work: the usual six plus GST and ZDA
    static String epoch(int n) {
        final String t = String.format("10%02d%02d.00", n / 60 % 60, n % 60);
        return ck("GNRMC," + t + ",A,4807.03800,N,01131.00000,E,0.020,,230394,,,A,V")
                + ck("GNVTG,,T,,M,0.020,N,0.037,K,A")
                + ck("GNGGA," + t + ",4807.03800,N,01131.00000,E,1,12,0.80,545.4,M,46.9,M,,")
                + ck("GNGSA,A,3,01,02,03,04,05,06,07,08,09,10,11,12,1.5,0.8,1.2,1")
                + ck("GPGSV,1,1,04,01,40,083,46,02,17,308,41,03,07,344,39,04,22,228,45,1")
                + ck("GNGLL,4807.03800,N,01131.00000,E," + t + ",A,A")
                + ck("GNGST," + t + ",0.5,1.2,0.9,45.0,0.9,1.0,1.5")
                + ck("GNZDA," + t + ",23,03,1994,00,00");
    }

    // a receiver that takes the connection, sends for up_ms, then drops it
    static final class receiver implements AutoCloseable {
        final ServerSocket ss;
        final Thread t;
        volatile int accepted = 0;

        receiver(final long up_ms) throws Exception {
            ss = new ServerSocket();
            ss.bind(new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 8);
            t = new Thread(() -> {
                int n = 0;
                try {
                    while (true) {
                        final Socket c = ss.accept();
                        accepted++;
                        try (OutputStream os = c.getOutputStream()) {
                            final long end = System.currentTimeMillis() + up_ms;
                            while (System.currentTimeMillis() < end) {
                                os.write(epoch(n++).getBytes(StandardCharsets.US_ASCII));
                                os.flush();
                                Thread.sleep(100);
                            }
                        } catch (Throwable gone) {
                        }
                        c.close();
                    }
                } catch (Throwable ended) {
                }
            }, "l12_receiver");
            t.setDaemon(true);
            t.start();
        }

        @Override
        public void close() throws Exception {
            ss.close();
            t.join(3000);
        }
    }

    void pass_until_down(test_review_log7.svc_l7 svc, HashMap<String, Object> args) throws Exception {
        svc.connect(args);
        final Thread ct = svc.m_connect_thread;
        final gnss_link link = svc.g_rfcomm_mgr;
        final long t0 = System.nanoTime();
        while (System.nanoTime() - t0 < 15_000_000_000L) {
            final Thread r = link instanceof stream_conn ? ((stream_conn) link).m_reader : null;
            final boolean ct_done = ct == null || !ct.isAlive();
            final boolean r_done = r == null || !r.isAlive();
            if (ct_done && r_done && !svc.is_bt_connected() && !svc.is_trying_bt_connect())
                break;
            Thread.sleep(5);
        }
        assertFalse("premise: the try ended", svc.is_bt_connected() || svc.is_trying_bt_connect());
    }

    static int count(String s, String what) {
        int n = 0;
        for (String l : s.split("\n"))
            if (l.contains(what))
                n++;
        return n;
    }

    // passes of the auto-reconnect loop against a receiver that sends for 2.5 s and drops,
    // with the service's real watch loop running; returns the trace written after pass `from`
    String flapping_passes(int passes, int from) throws Exception {
        final test_review_log7.svc_l7 svc = test_review_log7.svc();
        final receiver rx = new receiver(2500);
        to_close.add(rx);
        final HashMap<String, Object> args = test_review_log7.tcp_args(rx.ss.getLocalPort());
        int mark = 0;
        svc.start_watch();
        try {
            for (int i = 0; i < passes; i++) {
                final int ups = rx.accepted;
                pass_until_down(svc, args);
                assertEquals("premise: pass " + (i + 1) + " reached the receiver", ups + 1, rx.accepted);
                Thread.sleep(1500); // the watch loop's 1 s tick sees the link gone
                if (i + 1 == from)
                    mark = text().length();
            }
        } finally {
            svc.stop_watch();
        }
        Thread.sleep(100);
        return text().substring(mark);
    }

    // L12-J1  bluetooth_gnss_service.java:1269 (the connect thread calls NativeParser.reset()
    // for every try, a quiet retry included) -> rust/src/lib.rs:83 (reset() runs diag_session,
    // which forgets every first-seen event) -> app_trace.java diag_add (writes each event the
    // parser hands over as "parser: first ...") on the watch thread, which no quiet switch
    // covers (bluetooth_gnss_service.java:1539-1540).
    // Rounds L6-L8 made a link that comes up and drops every pass quiet and counted, and drove
    // it with a receiver that sends nothing. A Bluetooth receiver at the edge of range does send
    // while the link is up. If it sends even one sentence kind the parser does not take (ZDA here; GST
    // until WP2 read it; GNS, GBS, HDT, a QZSS GSV, a vendor sentence count the same - 12 kinds in the
    // Rust test of this round), every pass tells every one of them again as "first": K lines
    // per pass on top of "link: ended", for as long as the outage lasts. With GST and ZDA that
    // is 2 x 5760 passes = 11,520 lines a day saying "first"; the Log page holds 10,000 lines.
    // Rule: "a repeating failure is one line per change plus a count"; an event is "one per
    // kind and sentence id per session" - an outage's 500th try is not a new session.
    // The real service through connect(args), the real connect thread, stream_conn, the real
    // parser over JNI, on_read_object and the service's own watch loop.
    @Test
    public void l12_j1_a_link_that_drops_every_pass_tells_the_parsers_first_events_again_on_every_pass() throws Exception {
        assumeTrue("host librust_lib_bluetooth_gnss.so not on java.library.path (cargo build --release in rust/)", test_longrun.native_loaded());
        final int passes = 8, from = 3;
        final String later = flapping_passes(passes, from);
        final String all = text();
        assertTrue("premise: the parser's events reach the trace: " + all, all.contains("parser: first nmea_unsupported on ZDA"));
        assertTrue("premise: the retries are the quiet, counted ones of round L7: " + all,
                all.contains("the receiver dropped the link within a minute of connecting"));
        assertEquals("premise: one end line per pass after pass " + from + ": " + later, passes - from, count(later, "link: ended | parser:"));
        final int firsts = count(later, "parser: first ");
        assertTrue("passes " + (from + 1) + "-" + passes + " of one outage (the receiver took the link, sent for 2.5 s and dropped it,"
                + " every pass) went like the passes before them, yet the trace says \"first\" " + firsts + " times in them ("
                + firsts / (passes - from) + " per pass, about " + firsts / (passes - from) * test_review_log7.TRIES_A_DAY
                + " lines a day at one pass every 15 s). After pass " + from + ": [" + later.trim().replace("\n", " | ") + "]",
                firsts <= 2);
    }

    // The same run, read for what is right. With fixes flowing at 10 Hz through the real
    // on_read_object on every pass (here every fix fails further down: the JVM has no Android
    // location or broadcast), the per-fix failures are counted ("again (N times)"), the fix
    // state is told once, the retries after the first drop write no connect story, and no
    // coordinate, sentence body or loopback address is in the trace.
    @Test
    public void l12_checked_fixes_at_10_hz_on_quiet_retries_are_counted_and_leave_no_position() throws Exception {
        assumeTrue("host librust_lib_bluetooth_gnss.so not on java.library.path (cargo build --release in rust/)", test_longrun.native_loaded());
        final String later = flapping_passes(5, 2);
        final String all = text();
        assertTrue("premise: fixes reached the service: " + all, all.contains("position: valid fix"));
        assertEquals("the fix state is told once for the outage: " + all, 1, count(all, "position: valid fix"));
        assertEquals("a per-fix failure is written in full once: " + all, 1, count(all, "WARNING: broadcast position intent failed"));
        assertEquals("the drop is written in full once: " + all, 1, count(all, "link: the receiver dropped the link within a minute of connecting: "));
        assertEquals("a quiet retry writes no connect story: " + later, 0, count(later, "start_connecting_thread"));
        assertEquals(later, 0, count(later, "on_rfcomm_connected()"));
        assertEquals(later, 0, count(later, "close()"));
        for (String secret : new String[] {"4807", "01131", "$GN", "127.0.0.1", "545.4"})
            assertFalse("the trace holds [" + secret + "]: " + all, trace_leak.holds(all, secret));
    }
}
