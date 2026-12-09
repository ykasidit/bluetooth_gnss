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
import java.util.function.IntFunction;

/*
 * Trace review round L15 (Dec 2026). The real service over a loopback TCP receiver, its watch
 * loop and (where loaded) the real Rust parser.
 *
 * l15_j1: FAILS on 2b57c35 - the heartbeat says "ntrip on" for a session with corrections off.
 * l15_checked_*: pass - behaviour verified in this round and pinned.
 */
public class test_review_log15 {

    File trace;
    final List<AutoCloseable> to_close = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l15", ".txt");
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
        return ckc('$', body);
    }

    static String ckc(char lead, String body) {
        int c = 0;
        for (byte b : body.getBytes(StandardCharsets.US_ASCII))
            c ^= b;
        return lead + body + String.format("*%02X\r\n", c);
    }

    // a network receiver that sends one epoch every `every_ms` to whoever connects
    static final class receiver implements AutoCloseable {
        final ServerSocket ss;
        final Thread t;

        receiver(final IntFunction<String> epoch, final long every_ms) throws Exception {
            ss = new ServerSocket();
            ss.bind(new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 8);
            t = new Thread(() -> {
                int n = 0;
                try {
                    while (true) {
                        final Socket c = ss.accept();
                        try (OutputStream os = c.getOutputStream()) {
                            while (true) {
                                os.write(epoch.apply(n++).getBytes(StandardCharsets.ISO_8859_1));
                                os.flush();
                                Thread.sleep(every_ms);
                            }
                        } catch (Throwable gone) {
                        }
                        c.close();
                    }
                } catch (Throwable ended) {
                }
            }, "l15_receiver");
            t.setDaemon(true);
            t.start();
        }

        @Override
        public void close() throws Exception {
            ss.close();
            t.join(3000);
        }
    }

    static String t(int n) {
        return String.format("10%02d%02d.00", n / 60 % 60, n % 60);
    }

    static String fix_epoch(int n) {
        return ck("GPRMC," + t(n) + ",A,4807.038,N,01131.000,E,5.5,084.4,230394,003.1,W,A")
                + ck("GPGGA," + t(n) + ",4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,");
    }

    static int lines(String s) {
        int n = 0;
        for (String l : s.split("\n"))
            if (l.matches("^\\d{4}-\\d\\d-\\d\\d .*"))
                n++;
        return n;
    }

    // L15-J1. Corrections were on in one session (the caster could not be reached), the person
    // switches them off in Settings and connects again while the app stays open (same service).
    // close() closes the NTRIP manager but never forgets it, and a session with corrections off
    // never touches it, so every heartbeat of the new session says "ntrip on, 0 reads": a
    // developer reading a "no RTK" report takes it for a caster that sends nothing.
    @Test
    public void l15_j1_heartbeat_says_ntrip_on_in_a_session_with_corrections_off() throws Exception {
        final test_review_log7.svc_l7 svc = test_review_log7.svc();
        test_review_ux3.set(svc, "m_auto_reconnect", false);
        final receiver rx = new receiver(test_review_log15::fix_epoch, 200);
        to_close.add(rx);
        final HashMap<String, Object> args = test_review_log7.tcp_args(rx.ss.getLocalPort());
        final int dead;
        try (ServerSocket tmp = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            dead = tmp.getLocalPort();
        }
        svc.connect(args);
        Thread.sleep(500);
        svc.connect_ntrip("127.0.0.1", dead, "MP", "u", "p"); // what the GGA handler calls with corrections on
        Thread.sleep(1500);
        assertTrue("premise: the first session had corrections on: " + svc.hb_facts(), svc.hb_facts().contains("ntrip on"));
        svc.close();
        Thread.sleep(1500);
        final String idle = svc.hb_facts();
        final HashMap<String, Object> args2 = new HashMap<>(args);
        args2.put(bluetooth_gnss_service.NTRIP_ARG_DISABLE, true);
        test_review_ux3.set(svc, "m_disable_ntrip", true); // onStartCommand reads the arg into this
        test_review_ux3.set(svc, "m_all_ntrip_params_specified", false);
        svc.connect(args2);
        Thread.sleep(1500);
        final String hb = svc.hb_facts();
        final boolean ntrip_up = svc.is_ntrip_connected();
        svc.close();
        Thread.sleep(300);
        assertTrue("premise: the second link is up: " + hb, hb.contains("link up"));
        assertFalse("premise: no NTRIP stream is up", ntrip_up);
        assertTrue("corrections are off in this session and nothing was started for them, yet its heartbeat says [" + hb
                + "] (and with no session at all: [" + idle + "])", hb.contains("ntrip off"));
    }

    // Checked: a boat's NMEA 0183 gateway (wind, depth, heading, AIS beside the GPS) for 25 s:
    // the other instruments' sentences are counted, never quoted; no position; a bounded story.
    @Test
    public void l15_checked_marine_gateway_is_counted_not_quoted() throws Exception {
        assumeTrue(test_longrun.native_loaded());
        final test_review_log7.svc_l7 svc = test_review_log7.svc();
        test_review_ux3.set(svc, "m_auto_reconnect", false);
        final receiver rx = new receiver(n -> fix_epoch(n)
                + ck("IIMWV,045.0,R,10.5,N,A") + ck("SDDBT,12.3,f,3.7,M,2.0,F") + ck("WIMDA,29.9,I,1.01,B,20.0,C,,,,,,,,,,,,,,")
                + ck("HCHDG,101.1,,,7.1,W") + ck("YXXDR,C,19.5,C,AIRTEMP") + ckc('!', "AIVDM,1,1,,A,13aEOK?P00PD2wVMdLDRhgvL289?,0")
                + ck("IIVHW,,T,,M,5.1,N,9.4,K") + ck("GPGLL,4807.038,N,01131.000,E," + t(n) + ",A,A"), 1000);
        to_close.add(rx);
        svc.start_watch();
        try {
            svc.connect(test_review_log7.tcp_args(rx.ss.getLocalPort()));
            Thread.sleep(25000);
            svc.close();
            Thread.sleep(1500);
        } finally {
            svc.stop_watch();
        }
        final String all = text();
        // WP7: the fixes went through activation (chosen outcome: not the selected mock app) to setMock's end
        assertFalse("setMock ended in an exception (an android.jar stub?):\n" + all, all.contains("onPositionUpdate exception"));
        assertEquals("the mock outcome, once:\n" + all, 1, test_review_r1.count(all, "not the selected mock location app"));
        assertEquals("what became of the fixes, once:\n" + all, 1, test_review_r1.count(all, "position: valid fix, but no Android location provider took it"));
        assertTrue("premise: the link ended with its counts: " + all, all.contains("link: ended | parser: "));
        assertTrue("the sentences nobody parses are counted: " + all, all.matches("(?s).*link: ended \\| parser: [^\n]*nmea_unsupported=\\d+.*"));
        for (String bad : new String[]{"4807", "01131", "AIVDM", "13aEOK", "IIMWV", "SDDBT", "WIMDA", "HCHDG", "YXXDR", "127.0.0.1"})
            assertFalse("[" + bad + "] is in the trace: " + all, trace_leak.holds(all, bad));
        assertTrue("25 epochs of 10 sentences wrote " + lines(all) + " lines: " + all, lines(all) <= 60);
    }

    // Checked: the app's 2 s questions, asked 500 times of a connected session and 500 times
    // after it closed, write nothing.
    @Test
    public void l15_checked_questions_write_nothing() throws Exception {
        final test_review_log7.svc_l7 svc = test_review_log7.svc();
        test_review_ux3.set(svc, "m_auto_reconnect", false);
        final receiver rx = new receiver(n -> "", 1000);
        to_close.add(rx);
        svc.connect(test_review_log7.tcp_args(rx.ss.getLocalPort()));
        Thread.sleep(1000);
        assertTrue("premise: connected: " + text(), svc.is_bt_connected());
        for (int round = 0; round < 2; round++) {
            Thread.sleep(500);
            final String before = text();
            for (int i = 0; i < 500; i++) {
                svc.is_bt_connected();
                svc.is_trying_bt_connect();
                svc.is_ntrip_connected();
                svc.is_auto_reconnecting();
                svc.get_ntrip_cb_count();
                svc.link_busy();
                svc.hb_facts();
            }
            assertEquals("500 rounds of questions wrote lines (" + (round == 0 ? "connected" : "closed") + ")", before, text());
            if (round == 0)
                svc.close();
        }
    }
}
