package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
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
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/*
 * Trace review round L16 (Dec 2026, on ae3722c). The real service over a loopback TCP receiver,
 * the real Rust parser and a loopback NTRIP caster (ICY 200 OK, RTCM, 401, sourcetable, drop,
 * silence).
 *
 * l16_j1: FAILS - a caster that accepts and then sends nothing is ended by the app's own 20 s
 *         read timeout, and the trace says "the caster dropped the stream".
 * l16_j2: FAILS - the blank line that ends the caster's answer is counted as a correction read
 *         (heartbeat "N reads", the screen's packet count) and written to the receiver.
 * l16_checked_*: pass - behaviour verified in this round and pinned.
 */
public class test_review_log16 {

    File trace;
    final List<AutoCloseable> to_close = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l16", ".txt");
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

    static int lines(String s) {
        return test_review_log15.lines(s);
    }

    // a loopback NTRIP caster; `mode` decides what the next client gets
    static final class caster implements AutoCloseable {
        final ServerSocket ss;
        final Thread t;
        volatile String mode = "ok";
        final AtomicInteger accepted = new AtomicInteger();
        final List<Socket> clients = Collections.synchronizedList(new ArrayList<>());
        final ByteArrayOutputStream from_client = new ByteArrayOutputStream();

        caster() throws Exception {
            this(0);
        }

        caster(int port) throws Exception {
            ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), port), 8);
            t = new Thread(() -> {
                try {
                    while (true) {
                        final Socket c = ss.accept();
                        accepted.incrementAndGet();
                        clients.add(c);
                        final String m = mode;
                        final Thread ct = new Thread(() -> serve(c, m), "l16_caster_client");
                        ct.setDaemon(true);
                        ct.start();
                    }
                } catch (Throwable ended) {
                }
            }, "l16_caster");
            t.setDaemon(true);
            t.start();
        }

        void serve(Socket c, String m) {
            try {
                final InputStream is = c.getInputStream();
                final OutputStream os = c.getOutputStream();
                // the request, up to its blank line
                final StringBuilder req = new StringBuilder();
                while (!req.toString().endsWith("\r\n\r\n")) {
                    final int b = is.read();
                    if (b < 0)
                        return;
                    req.append((char) b);
                }
                synchronized (from_client) {
                    from_client.write(req.toString().getBytes(StandardCharsets.ISO_8859_1));
                }
                if (m.equals("401")) {
                    os.write(("HTTP/1.1 401 Unauthorized\r\nServer: NTRIP Caster 2.0.45/2.0\r\nWWW-Authenticate: Basic realm=\"/MYBASE01\"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    os.flush();
                    return;
                }
                if (m.equals("sourcetable")) {
                    os.write(("SOURCETABLE 200 OK\r\nServer: NTRIP Caster 2.0.45/2.0\r\nContent-Type: text/plain\r\nContent-Length: 93\r\n\r\n"
                            + "STR;OTHERBASE;Springfield;RTCM 3.2;1005(10),1077(1);2;GPS;SNIP;USA;39.80;-89.64;1;0;sNTRIP;none;B;N;0;\r\nENDSOURCETABLE\r\n").getBytes(StandardCharsets.US_ASCII));
                    os.flush();
                    return;
                }
                if (m.equals("drop"))
                    return;
                os.write("ICY 200 OK\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                os.flush();
                final Thread rd = new Thread(() -> {
                    try {
                        final byte[] b = new byte[512];
                        int n;
                        while ((n = is.read(b)) > 0)
                            synchronized (from_client) {
                                from_client.write(b, 0, n);
                            }
                    } catch (Throwable gone) {
                    }
                });
                rd.setDaemon(true);
                rd.start();
                final byte[] rtcm = new byte[120];
                rtcm[0] = (byte) 0xD3;
                while (!m.equals("silent")) {
                    os.write(rtcm);
                    os.flush();
                    Thread.sleep(1000);
                }
                Thread.sleep(600_000);
            } catch (Throwable gone) {
            } finally {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }

        void drop_clients() {
            synchronized (clients) {
                for (Socket c : clients)
                    try {
                        c.close();
                    } catch (Throwable ignored) {
                    }
                clients.clear();
            }
        }

        String got() {
            synchronized (from_client) {
                return new String(from_client.toByteArray(), StandardCharsets.ISO_8859_1);
            }
        }

        @Override
        public void close() throws Exception {
            ss.close();
            drop_clients();
            t.join(3000);
        }
    }

    static final String USER = "jane.roe@example.org";
    static final String PASS = "s3cretPw";
    static final String MOUNT = "MYBASE01";

    static HashMap<String, Object> ntrip_args(int rx_port, String host, int caster_port) {
        final HashMap<String, Object> a = test_review_log7.tcp_args(rx_port);
        a.put(bluetooth_gnss_service.NTRIP_ARG_HOST, host);
        a.put(bluetooth_gnss_service.NTRIP_ARG_PORT, String.valueOf(caster_port));
        a.put(bluetooth_gnss_service.NTRIP_ARG_MOUNTPOINT, MOUNT);
        a.put(bluetooth_gnss_service.NTRIP_ARG_USER, USER);
        a.put(bluetooth_gnss_service.NTRIP_ARG_PASS, PASS);
        a.put(bluetooth_gnss_service.NTRIP_ARG_DISABLE, false);
        return a;
    }

    test_review_log7.svc_l7 session(HashMap<String, Object> args) throws Exception {
        final test_review_log7.svc_l7 svc = test_review_log7.svc();
        test_review_ux3.set(svc, "m_auto_reconnect", false);
        test_review_ux3.set(svc, "m_disable_ntrip", false);
        test_review_ux3.set(svc, "m_send_gga_to_ntrip", true);
        svc.connect(args);
        test_review_ux3.set(svc, "m_all_ntrip_params_specified", true); // onStartCommand: every NTRIP arg is set
        return svc;
    }

    static String ubx(int cls, int id, byte[] payload) {
        final byte[] f = new byte[8 + payload.length];
        f[0] = (byte) 0xB5;
        f[1] = 0x62;
        f[2] = (byte) cls;
        f[3] = (byte) id;
        f[4] = (byte) (payload.length & 0xFF);
        f[5] = (byte) (payload.length >> 8);
        System.arraycopy(payload, 0, f, 6, payload.length);
        int a = 0, b = 0;
        for (int i = 2; i < 6 + payload.length; i++) {
            a = (a + (f[i] & 0xFF)) & 0xFF;
            b = (b + a) & 0xFF;
        }
        f[6 + payload.length] = (byte) a;
        f[7 + payload.length] = (byte) b;
        return new String(f, StandardCharsets.ISO_8859_1);
    }

    static void le32(byte[] p, int off, int v) {
        p[off] = (byte) v;
        p[off + 1] = (byte) (v >> 8);
        p[off + 2] = (byte) (v >> 16);
        p[off + 3] = (byte) (v >> 24);
    }

    static String nav_pvt() {
        final byte[] p = new byte[92];
        p[20] = 3;
        p[23] = 12;
        le32(p, 24, 115166670); // lon 11.516667
        le32(p, 28, 481173000); // lat 48.1173
        return ubx(0x01, 0x07, p);
    }


    static final String[] PERSONAL = {USER, "jane.roe", PASS, MOUNT, "localhost", "amFuZS5yb2", "4807", "01131", "OTHERBASE", "Springfield", "39.80"};

    // L16-J1. Corrections on, the phone has no route to the caster when the session starts (a
    // car tablet up before its hotspot), then the caster is reachable, accepts the stream
    // ("ICY 200 OK") and sends nothing (a network RTK caster waiting for a usable position, a
    // base that is offline). Nothing drops: after 20 s without a byte the app's own read timeout
    // (ntrip_conn_mgr CONNECTED_SOCKET_OPERATION_TIMEOUT_MILLIS) ends the stream, and the service
    // writes "ntrip: the caster dropped the stream within a minute of accepting it". The retry is
    // quiet, so the reader's "Read timed out" is not in the trace either: a developer reading a
    // "no RTK" report cannot tell a caster that sends nothing from one that hangs up (wrong
    // account, second login), and is told the wrong one.
    @Test
    public void l16_j1_a_silent_caster_is_reported_as_the_caster_dropping_the_stream() throws Exception {
        assumeTrue(test_longrun.native_loaded());
        final test_review_log15.receiver rx = new test_review_log15.receiver(test_review_log15::fix_epoch, 200);
        to_close.add(rx);
        final int port;
        try (ServerSocket tmp = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = tmp.getLocalPort();
        }
        final test_review_log7.svc_l7 svc = session(ntrip_args(rx.ss.getLocalPort(), "localhost", port));
        Thread.sleep(3000);
        assertTrue("premise: the first try failed (nothing listens): " + text(), text().contains("m_ntrip_conn_mgr.connect() exception"));
        final caster ca = new caster(port);
        ca.mode = "silent";
        to_close.add(ca);
        final long t0 = System.currentTimeMillis();
        while (ca.accepted.get() < 2 && System.currentTimeMillis() - t0 < 60000)
            Thread.sleep(200); // the first silent stream ran into the read timeout, the next try came
        final int accepted = ca.accepted.get();
        final String all = text();
        final int open_at_caster = ca.clients.size();
        svc.close();
        Thread.sleep(500);
        assertTrue("premise: the caster accepted a stream, and a second one after the first ended (" + accepted + ")", accepted >= 2);
        assertEquals("premise: the caster closed no stream itself", accepted, open_at_caster);
        assertTrue("the caster sent nothing for 20 s and the app's read timeout ended the stream; the trace does not say so (no \"timed out\", no \"no data\"):\n"
                + all, all.toLowerCase().contains("timed out") || all.toLowerCase().contains("no data"));
        assertFalse("the caster kept the stream open, yet the trace says it dropped it:\n" + all, all.contains("the caster dropped the stream"));
    }

    // L16-J2. The caster answers "ICY 200 OK", a blank line, and then sends nothing at all.
    // read_is_get_lines_until() stops at the "200 OK" line and leaves the blank line in the
    // stream, so it comes back as the first "correction": the heartbeat says "ntrip on (up),
    // 1 reads" (and the screen "Connected, 1 packets received") for a caster that never sent a
    // byte of RTCM, and the CR LF is written to the receiver. "Is correction data arriving?" is
    // the first question of every "no RTK" report, and this field answers it wrongly.
    @Test
    public void l16_j2_heartbeat_counts_the_answers_blank_line_as_a_correction_read() throws Exception {
        assumeTrue(test_longrun.native_loaded());
        final test_review_log15.receiver rx = new test_review_log15.receiver(test_review_log15::fix_epoch, 200);
        to_close.add(rx);
        final caster ca = new caster();
        ca.mode = "silent";
        to_close.add(ca);
        final test_review_log7.svc_l7 svc = session(ntrip_args(rx.ss.getLocalPort(), "localhost", ca.ss.getLocalPort()));
        Thread.sleep(4000);
        final boolean up = svc.is_ntrip_connected();
        final String hb = svc.hb_facts();
        final int reads = svc.get_ntrip_cb_count();
        svc.close();
        Thread.sleep(500);
        assertTrue("premise: the stream is up: " + hb + "\n" + text(), up);
        assertEquals("the caster sent no correction data, yet the heartbeat says [" + hb + "]: reads", 0, reads);
    }

    // Checked: a whole corrections session - stream accepted, RTCM flowing, GGA sent back, the
    // caster hangs up and then refuses the account (401) for 23 s, then answers with its
    // sourcetable (the mountpoint is gone) for 12 s, then works again; the person disconnects.
    // Every change is in the trace once, retries are quiet, and nothing personal is in it: no
    // account, password (plain or Base64), mountpoint, caster host, sourcetable row or position.
    @Test
    public void l16_checked_ntrip_session_tells_each_change_once_and_nothing_personal() throws Exception {
        assumeTrue(test_longrun.native_loaded());
        final test_review_log15.receiver rx = new test_review_log15.receiver(test_review_log15::fix_epoch, 200);
        to_close.add(rx);
        final caster ca = new caster();
        to_close.add(ca);
        final test_review_log7.svc_l7 svc = session(ntrip_args(rx.ss.getLocalPort(), "localhost", ca.ss.getLocalPort()));
        svc.start_watch();
        try {
            Thread.sleep(4000);
            assertTrue("premise: the stream is up: " + text(), svc.is_ntrip_connected());
            assertTrue("premise: RTCM arrives: " + svc.hb_facts(), svc.get_ntrip_cb_count() >= 3);
            ca.mode = "401";
            ca.drop_clients();
            Thread.sleep(23000);
            ca.mode = "sourcetable";
            Thread.sleep(12000);
            ca.mode = "ok";
            Thread.sleep(12000);
            assertTrue("premise: the stream is up again: " + svc.hb_facts(), svc.hb_facts().contains("ntrip on (up)"));
            svc.close();
            Thread.sleep(1500);
        } finally {
            svc.stop_watch();
        }
        final String all = text();
        final String got = ca.got();
        // WP7: the fixes went through activation (chosen outcome: not the selected mock app) to setMock's end
        assertFalse("setMock ended in an exception (an android.jar stub?):\n" + all, all.contains("onPositionUpdate exception"));
        assertEquals("the mock outcome, once:\n" + all, 1, test_review_r1.count(all, "not the selected mock location app"));
        assertEquals("what became of the fixes, once:\n" + all, 1, test_review_r1.count(all, "position: valid fix, but no Android location provider took it"));
        assertTrue("premise: the caster got the account and the receiver's GGA: " + got.length(),
                got.contains("GET /" + MOUNT) && got.contains("Authorization: Basic amFuZS5yb2") && got.contains("$GPGGA,"));
        assertTrue("premise: at least 5 tries reached the caster: " + ca.accepted.get(), ca.accepted.get() >= 5);
        for (String bad : PERSONAL)
            assertFalse("[" + bad + "] is in the trace:\n" + all, trace_leak.holds(all, bad));
        assertEquals("the answer of the accepted stream, once", 1, count(all, "caster answered: ICY 200 OK"));
        assertTrue("the hang-up is told: " + all, all.contains("the caster dropped the stream within a minute"));
        assertEquals("the refused account, in full once", 1, count(all, "m_ntrip_conn_mgr.connect() exception: java.lang.Exception: non-successful ntrip server resp_header_first_line: HTTP/1.1 401 Unauthorized"));
        assertEquals("the missing mountpoint, in full once", 1, count(all, "m_ntrip_conn_mgr.connect() exception: java.lang.Exception: mountpoint not available on this caster"));
        assertEquals("GGA to the caster, once", 1, count(all, "ntrip: GGA sent to the caster"));
        assertEquals("the request, once (retries are quiet)", 1, count(all, "request_msg: GET /(mountpoint) HTTP/1.0"));
        assertTrue("a 52 s corrections session with three outages wrote " + lines(all) + " lines:\n" + all, lines(all) <= 70);
    }

    // Checked: a u-blox receiver sending UBX (NAV-PVT with a position, NAV-SAT, RXM-RAWX,
    // RXM-SFRBX, NAV-HPPOSLLH, MON-VER) between its NMEA at 5 Hz, with the raw-data log switched
    // on. The consented rx log holds the raw bytes; the trace holds no position (NMEA or the
    // NAV-PVT's decimal degrees), counts the frames at the link's end and writes nothing per frame.
    @Test
    public void l16_checked_mixed_ubx_nmea_with_rx_log_on_keeps_positions_out_of_the_trace() throws Exception {
        assumeTrue(test_longrun.native_loaded());
        final test_review_log15.receiver rx = new test_review_log15.receiver(n -> nav_pvt() + test_review_log15.fix_epoch(n)
                + ubx(0x01, 0x35, new byte[8 + 12 * 20]) + ubx(0x02, 0x15, new byte[16 + 32 * 10]) + ubx(0x02, 0x13, new byte[48])
                + ubx(0x01, 0x14, new byte[36])
                + ubx(0x0A, 0x04, "ROM CORE 3.01 (107888)\0FWVER=HPG 1.32\0".getBytes(StandardCharsets.ISO_8859_1)), 200);
        to_close.add(rx);
        final test_review_log7.svc_l7 svc = test_review_log7.svc();
        test_review_ux3.set(svc, "m_auto_reconnect", false);
        final File dir = Files.createTempDirectory("l16_logs").toFile();
        test_review_ux3.set(svc, "logfile_folder", dir);
        test_review_ux3.set(svc, "m_log_bt_rx_log_uri", "content://com.android.externalstorage.documents/tree/primary%3ASurveys%2FRoe");
        test_review_ux3.set(svc, "log_name_sdf", new java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.US));
        svc.prepare_log_output_streams(); // what onStartCommand does when the logging switch is on
        svc.start_watch();
        String raw = "";
        try {
            svc.connect(test_review_log7.tcp_args(rx.ss.getLocalPort()));
            Thread.sleep(12000);
            svc.close();
            Thread.sleep(1500);
        } finally {
            svc.stop_watch();
            final File[] files = dir.listFiles();
            if (files != null)
                for (File f : files) {
                    if (f.getName().endsWith("_rx.txt"))
                        raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.ISO_8859_1);
                    f.delete();
                }
            dir.delete();
        }
        final String all = text().replace(dir.getAbsolutePath(), "(app logs dir)"); // on a phone: the app's own files dir
        assertTrue("premise: the rx log the person switched on holds the raw data: " + raw.length(), raw.contains("$GPGGA,") && raw.contains("4807.038"));
        assertTrue("premise: the logging switch is in the trace: " + all, all.contains("log_bt_rx: m_log_bt_rx_fos ready"));
        // WP7: the fixes went through activation (chosen outcome: not the selected mock app) to setMock's end
        assertFalse("setMock ended in an exception (an android.jar stub?):\n" + all, all.contains("onPositionUpdate exception"));
        assertEquals("the mock outcome, once:\n" + all, 1, test_review_r1.count(all, "not the selected mock location app"));
        assertEquals("what became of the fixes, once:\n" + all, 1, test_review_r1.count(all, "position: valid fix, but no Android location provider took it"));
        assertTrue("the UBX frames are counted at the link's end: " + all, all.matches("(?s).*link: ended \\| parser: [^\n]*ubx_ok=\\d+.*"));
        for (String bad : new String[]{"4807", "01131", "48.117", "11.516", "Surveys", "Roe", "FWVER", "107888"})
            assertFalse("[" + bad + "] is in the trace:\n" + all, trace_leak.holds(all, bad));
        assertTrue("60 epochs of 2 sentences and 6 UBX frames wrote " + lines(all) + " lines:\n" + all, lines(all) <= 40);
    }

    static int count(String s, String what) {
        int n = 0;
        for (int i = s.indexOf(what); i >= 0; i = s.indexOf(what, i + what.length()))
            n++;
        return n;
    }
}
