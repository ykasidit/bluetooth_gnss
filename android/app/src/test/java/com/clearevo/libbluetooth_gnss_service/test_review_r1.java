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
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/*
 * Review round 1 (Dec 2026), Java service reliability over days to months.
 *
 * R1-J1  ntrip_conn_mgr.send_buff_to_server wrote the GGA to the caster's socket on the caller's
 *        thread: the receiver's read thread (on_read_object) or the 1 s watch loop (ntrip_tick).
 *        A socket write has no timeout: a source that keeps sending corrections but takes no data
 *        fills the TCP buffers after hours, and from then on the caller is blocked for good - no
 *        more positions, or no more alarms / heartbeat / stall watch - while corrections still
 *        arrive, so the 20 s read timeout never ends the stream.
 * R1-J2  a start that fails before its connect thread (no permission, a bad address) with
 *        auto-reconnect off left the NMEA output server / client running with no session.
 * R1-J3  retry deadlines on the wall clock: a clock set back (network / manual time on a tablet
 *        that was wrong) held NTRIP, mock activation and Play services retries for that long.
 */
public class test_review_r1 {

    File trace;
    final List<AutoCloseable> to_close = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_r1", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void close_all() throws Exception {
        for (AutoCloseable c : to_close) {
            try {
                c.close();
            } catch (Throwable ignored) {
            }
        }
        nmea_out.stop_shared("test end");
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
    }

    String text() throws Exception {
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    static final String GGA = "$GPGGA,123519.00,4807.03800,N,01131.00000,E,1,08,0.9,545.4,M,46.9,M,,*4E\r\n";

    static final class sink implements ntrip_conn_callbacks {
        final AtomicInteger bytes = new AtomicInteger();

        @Override
        public void on_read(byte[] b) {
            bytes.addAndGet(b.length);
        }

        @Override
        public void on_target_tcp_connected() {
        }

        @Override
        public void on_target_tcp_disconnected() {
        }
    }

    // a raw TCP corrections source: sends a little every 100 ms; `reads` = whether it takes data
    static final class source implements AutoCloseable {
        final ServerSocket ss;
        final ByteArrayOutputStream got = new ByteArrayOutputStream();
        final AtomicBoolean stop = new AtomicBoolean();
        final AtomicReference<Socket> client = new AtomicReference<>();
        final Thread t;

        source(boolean reads) throws Exception {
            ss = new ServerSocket();
            ss.setReceiveBufferSize(4096); // inherited by the accepted socket
            ss.bind(new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            t = new Thread(() -> {
                try (Socket c = ss.accept()) {
                    client.set(c);
                    final OutputStream os = c.getOutputStream();
                    final InputStream is = c.getInputStream();
                    c.setSoTimeout(20);
                    final byte[] buf = new byte[4096];
                    while (!stop.get()) {
                        os.write(new byte[]{(byte) 0xD3, 0, 0});
                        os.flush();
                        if (reads) {
                            final long end = System.nanoTime() + 100_000_000L;
                            while (System.nanoTime() < end) {
                                try {
                                    final int n = is.read(buf);
                                    if (n < 0)
                                        return;
                                    synchronized (got) {
                                        got.write(buf, 0, n);
                                    }
                                } catch (java.net.SocketTimeoutException e) {
                                    // nothing yet
                                }
                            }
                        } else {
                            Thread.sleep(100);
                        }
                    }
                } catch (Exception ignored) {
                }
            }, "r1-source");
            t.setDaemon(true);
            t.start();
        }

        int port() {
            return ss.getLocalPort();
        }

        String text() {
            synchronized (got) {
                return new String(got.toByteArray(), StandardCharsets.US_ASCII);
            }
        }

        @Override
        public void close() throws Exception {
            stop.set(true);
            ss.close();
            final Socket c = client.get();
            if (c != null)
                c.close();
        }
    }

    ntrip_conn_mgr raw_mgr(int port, sink sk) throws Exception {
        final HashMap<String, Object> a = new HashMap<>();
        a.put(bluetooth_gnss_service.NTRIP_ARG_HOST, "127.0.0.1");
        a.put(bluetooth_gnss_service.NTRIP_ARG_PORT, String.valueOf(port));
        a.put(bluetooth_gnss_service.NTRIP_ARG_MOUNTPOINT, "");
        a.put(ntrip_cfg.K_TYPE, "tcp");
        final ntrip_cfg c = ntrip_cfg.from_args(a);
        final ntrip_conn_mgr m = new ntrip_conn_mgr(c, c.mount, sk);
        to_close.add(m::close);
        return m;
    }

    static void wait_for(String what, java.util.concurrent.Callable<Boolean> ok, long ms) throws Exception {
        final long end = System.nanoTime() + ms * 1_000_000L;
        while (!ok.call()) {
            if (System.nanoTime() > end)
                fail("timed out waiting for " + what);
            Thread.sleep(20);
        }
    }

    static int live_writers() {
        int n = 0;
        for (Thread t : Thread.getAllStackTraces().keySet())
            if (t instanceof queue_to_outputstream_writer_thread && t.isAlive())
                n++;
        return n;
    }

    @Test
    public void r1_j1_gga_for_a_source_that_takes_no_data_never_blocks_the_caller() throws Exception {
        final int writers_before = live_writers();
        final source src = new source(false);
        to_close.add(src);
        final sink sk = new sink();
        final ntrip_conn_mgr m = raw_mgr(src.port(), sk);
        m.connect();
        wait_for("corrections flow", () -> sk.bytes.get() > 0, 5000);

        // 16 MB of GGA: more than any loopback socket pair buffers (a phone's link: some 100 KB,
        // hours at one GGA per 29 s, under an hour at one per second)
        final int calls = 200_000;
        final AtomicInteger done = new AtomicInteger();
        final AtomicReference<Throwable> threw = new AtomicReference<>();
        final byte[] gga = GGA.getBytes(StandardCharsets.US_ASCII);
        final Thread caller = new Thread(() -> {
            try {
                for (int i = 0; i < calls; i++) {
                    m.send_buff_to_server(gga);
                    done.incrementAndGet();
                }
            } catch (Throwable t) {
                threw.set(t);
            }
        }, "r1-receiver-read-thread");
        caller.setDaemon(true);
        caller.start();
        caller.join(20000);
        final boolean stuck = caller.isAlive();
        final int sent = done.get(), rx = sk.bytes.get();
        Thread.sleep(500);
        assertTrue("premise: the source still sends corrections, so no read timeout ends the stream", sk.bytes.get() > rx);
        assertFalse("the thread that hands the GGA over (the receiver's read thread / the watch loop) is blocked in the"
                + " caster socket's write after " + sent + " of " + calls + " lines; it stays there until Disconnect", stuck);
        assertNull("no failure for the caller while the stream is up: " + threw.get(), threw.get());

        final String t = text();
        assertTrue("the drop is told once:\n" + t, t.contains("the caster takes no data"));
        assertTrue("... and counted, not written per line: " + test_review_log6.lines(t) + " lines", test_review_log6.lines(t) < 40);
        assertFalse("never the GGA itself:\n" + t, t.contains("GPGGA") || t.contains("4807.038"));

        m.close();
        wait_for("the writer thread ends with the stream", () -> live_writers() <= writers_before, 5000);
    }

    @Test
    public void r1_j1_gga_reaches_a_source_that_reads_whole_and_in_order() throws Exception {
        final int writers_before = live_writers();
        final source src = new source(true);
        to_close.add(src);
        final sink sk = new sink();
        final ntrip_conn_mgr m = raw_mgr(src.port(), sk);
        m.connect();
        final StringBuilder want = new StringBuilder();
        for (int i = 0; i < 30; i++) {
            final String line = "$GPGGA,line" + i + "*00\r\n";
            want.append(line);
            m.send_buff_to_server(line.getBytes(StandardCharsets.US_ASCII));
            Thread.sleep(5); // a GGA comes at most once a second on a phone
        }
        wait_for("all lines at the source", () -> src.text().length() >= want.length(), 5000);
        assertEquals(want.toString(), src.text());
        assertFalse("nothing dropped, nothing told:\n" + text(), text().contains("takes no data"));

        m.close();
        try {
            m.send_buff_to_server(GGA.getBytes(StandardCharsets.US_ASCII));
            fail("a send on a closed stream must fail, so the service reports it");
        } catch (Exception expected) {
            // as before
        }
        wait_for("the writer thread ends with the stream", () -> live_writers() <= writers_before, 5000);
    }

    @Test
    public void r1_j1_a_send_before_the_stream_is_up_fails_and_queues_nothing() throws Exception {
        final source src = new source(true);
        to_close.add(src);
        final ntrip_conn_mgr m = raw_mgr(src.port(), new sink());
        try {
            m.send_buff_to_server(GGA.getBytes(StandardCharsets.US_ASCII));
            fail("no stream yet");
        } catch (Exception expected) {
            // as before (it was a NullPointerException)
        }
        m.connect();
        Thread.sleep(400);
        assertEquals("a line from before the stream is not sent late", "", src.text());
    }

    static int free_port() throws Exception {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    test_review_log13.svc_l13 failing_svc(boolean auto_reconnect) throws Exception {
        final test_review_log13.svc_l13 svc = (test_review_log13.svc_l13) test_review_round1.alloc(test_review_log13.svc_l13.class);
        svc.notes = java.util.Collections.synchronizedList(new ArrayList<>());
        svc.loss_calls = new AtomicInteger();
        svc.loss_handled = new AtomicInteger();
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_wake_guard", new Object());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_TCP);
        test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2");
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        test_review_ux3.set(svc, "m_auto_reconnect", auto_reconnect);
        return svc;
    }

    static HashMap<String, Object> out_args(int port) {
        final HashMap<String, Object> args = test_review_log7.tcp_args(4000);
        args.put(nmea_out_rules.ARG_SERVER, true);
        args.put(nmea_out_rules.ARG_PORT, port);
        return args;
    }

    @Test
    public void r1_j2_output_does_not_stay_up_after_a_start_that_failed_before_its_thread() throws Exception {
        final test_review_log13.svc_l13 svc = failing_svc(false);
        final int port = free_port();
        final HashMap<String, Object> args = out_args(port);

        svc.nmea_out_args(args); // onStartCommand, before the connect
        final nmea_out.state s = nmea_out.current();
        assertTrue("premise: the session's output started", s != null);
        wait_for("listening", () -> "listening".equals(s.server_state), 3000);

        svc.connect(args);
        assertTrue("premise: the start failed in connect()'s own catch:\n" + text(), text().contains("connect() exception:"));
        assertFalse("premise: no connect thread", svc.is_trying_bt_connect());
        assertFalse("premise: no reconnect loop", svc.is_auto_reconnecting());

        final Map<String, Object> st = nmea_out.status(nmea_out.current());
        assertNull("no session, but the output server still listens on port " + port + " (status " + st + ")", nmea_out.current());
        assertTrue("its loops end", nmea_out.await_end(s, 3000));
        try (Socket c = new Socket()) {
            c.connect(new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1000);
            fail("the port still accepts clients");
        } catch (java.io.IOException expected) {
            // closed
        }
    }

    static String service_source() throws Exception {
        return new String(Files.readAllBytes(
                new File("src/main/java/com/clearevo/libbluetooth_gnss_service/bluetooth_gnss_service.java").toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void r1_j3_retry_deadlines_do_not_use_the_wall_clock() throws Exception {
        final StringBuilder bad = new StringBuilder();
        final String[] lines = service_source().split("\n");
        for (int i = 0; i < lines.length; i++) {
            final String l = lines[i];
            if (!l.contains("System.currentTimeMillis()"))
                continue;
            if (l.contains("last_ntrip_connect_retry") || l.contains("m_next_mock_activation_ms") || l.contains("m_fused_failed_at"))
                bad.append(i + 1).append(": ").append(l.trim()).append('\n');
            // fused_mock's `now` is compared with m_fused_failed_at
            if (l.trim().equals("long now = System.currentTimeMillis();") && i + 1 < lines.length && lines[i + 1].contains("m_fused_failed_at"))
                bad.append(i + 1).append(": ").append(l.trim()).append('\n');
        }
        assertEquals("a clock set back holds these retries for as long as the step:\n" + bad, "", bad.toString());
    }

    @Test
    public void r1_j3_the_retry_rule_on_a_clock_that_only_goes_forward() {
        assertFalse(bluetooth_gnss_service.fused_retry_due(0, 1_000_000));
        assertFalse(bluetooth_gnss_service.fused_retry_due(1000, 1000 + bluetooth_gnss_service.FUSED_RETRY_MS - 1));
        assertTrue(bluetooth_gnss_service.fused_retry_due(1000, 1000 + bluetooth_gnss_service.FUSED_RETRY_MS));
    }

    // ---- mock activation with a chosen outcome (review TODO, WP7) ----

    // Android answers the AppOp "allowed" (or the AppOp cannot be read: the service fails open)
    // but refuses every test provider call
    public static class svc_refused extends test_trace_volume.svc_vol {
        @Override
        public Object getSystemService(String name) {
            try {
                return test_review_round1.alloc(android.location.LocationManager.class); // every call throws
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }

    svc_refused refused_svc() throws Exception {
        final svc_refused svc = (svc_refused) test_review_round1.alloc(svc_refused.class);
        svc.notes = java.util.Collections.synchronizedList(new ArrayList<>());
        svc.loss_calls = new AtomicInteger();
        svc.loss_handled = new AtomicInteger();
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_wake_guard", new Object());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_TCP);
        test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2");
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "registered_test_providers", new java.util.HashSet<String>());
        test_review_ux3.set(svc, "providers_to_mock", new String[]{"fused", "gps", "network"}); // no constructor ran
        svc.appop = 0; // AppOpsManager.MODE_ALLOWED
        bluetooth_gnss_service.g_mock_location_active = false;
        return svc;
    }

    static int count(String hay, String needle) {
        int n = 0;
        for (int i = hay.indexOf(needle); i >= 0; i = hay.indexOf(needle, i + needle.length()))
            n++;
        return n;
    }

    // R1-J4: every 5 s try of a refused activation wrote its lines again (two per try plus one
    // per provider and the verdict): about 100,000 trace lines a day for a state that does not
    // change. A repeating failure is one line per change plus a count.
    @Test
    public void r1_j4_a_refused_mock_activation_is_told_once_and_counted() throws Exception {
        final svc_refused svc = refused_svc();
        final java.lang.reflect.Method act = bluetooth_gnss_service.class.getDeclaredMethod("activate_mock_location_locked");
        act.setAccessible(true);
        final int tries = 8 * 3600 / 5; // 8 h at one try per 5 s
        for (int i = 0; i < tries; i++) {
            test_review_ux3.set(svc, "m_next_mock_activation_ms", 0L); // 5 s later
            act.invoke(svc);
        }
        final String t = text();
        assertTrue("premise: Android took no test provider:\n" + t.substring(0, Math.min(t.length(), 1500)), t.contains("no test provider accepted"));
        assertFalse("premise: still not active", bluetooth_gnss_service.g_mock_location_active);
        final int lines = test_review_log6.lines(t);
        assertTrue(tries + " refused tries wrote " + lines + " trace lines (" + lines / tries + " per try, about "
                + (long) lines / tries * 17280 + " a day); \"no test provider accepted\" " + count(t, "no test provider accepted")
                + " times in full", lines <= 40 && count(t, "is Bluetooth GNSS the selected mock location app") <= 2);
    }

    static HashMap<String, Object> rmc_params() {
        final HashMap<String, Object> p = new HashMap<>();
        p.put("status", "Valid");
        p.put("lat_ts", System.currentTimeMillis());
        p.put("lat", 48.1173);
        p.put("lon", 11.5167);
        p.put("hdop", 0.9);
        p.put("GN_RMC_count", 1);
        return p;
    }

    // WP7: on the JVM setMock no longer ends at the first android.jar stub (the clock): the
    // test service has a clock and a chosen AppOp answer, so the fix goes through activation
    // and to setMock's end, as on a phone that is not the selected mock location app.
    @Test
    public void r1_wp7_setmock_runs_to_its_end_when_not_the_selected_mock_app() throws Exception {
        final test_review_log7.svc_l7 svc = test_review_log7.svc();
        bluetooth_gnss_service.g_mock_location_active = false;
        HashMap<String, Object> last = null;
        for (int i = 0; i < 30; i++) {
            test_review_ux3.set(svc, "m_next_mock_activation_ms", 0L); // each fix 5 s after the last
            svc.onPositionUpdate(last = rmc_params());
        }
        final String t = text();
        assertFalse("setMock threw:\n" + t, t.contains("onPositionUpdate exception"));
        assertEquals("the activation outcome is the chosen one, told once:\n" + t, 1, count(t, "not the selected mock location app"));
        assertEquals("no provider took the fix", 0L, ((Number) last.get("mock_location_set_ts")).longValue());
        assertTrue("setMock reached its end (the values the screen reads): " + last.keySet(), last.containsKey("alt_type") && last.containsKey("speed_kmh"));
        assertEquals("the trace says what happened, once:\n" + t, 1, count(t, "position: valid fix, but no Android location provider took it"));
        assertFalse(t, t.contains("sent to Android"));
        assertFalse("no position in the trace:\n" + t, trace_leak.holds(t, "48.1173") || trace_leak.holds(t, "11.5167"));
    }

    @Test
    public void r1_wp7_setmock_runs_to_its_end_when_android_refuses_the_providers() throws Exception {
        final svc_refused svc = refused_svc();
        HashMap<String, Object> last = null;
        for (int i = 0; i < 30; i++) {
            test_review_ux3.set(svc, "m_next_mock_activation_ms", 0L);
            svc.onPositionUpdate(last = rmc_params());
        }
        final String t = text();
        assertFalse("setMock threw:\n" + t, t.contains("onPositionUpdate exception"));
        assertEquals("told once:\n" + t, 1, count(t, "is Bluetooth GNSS the selected mock location app"));
        assertEquals("no provider took the fix", 0L, ((Number) last.get("mock_location_set_ts")).longValue());
        assertTrue("setMock reached its end: " + last.keySet(), last.containsKey("alt_type"));
    }

    // R1-J5 (found by the lint triage, SdCardPath): the reader thread of the receiver's Bluetooth
    // stream and of the corrections stream had a developer switch - a file named
    // /sdcard/debug_inputstream_to_queue_reader_thread, visible to the app on Android 8-10 with
    // the storage permission, which any app there can create. With it, every read was written
    // to the trace and logcat: a line per read (10 Hz; Log.scrub masks the sentence bodies).
    @Test
    public void r1_j5_no_file_on_shared_storage_makes_the_reader_log_every_read() throws Exception {
        final String src = new String(Files.readAllBytes(
                new File("src/main/java/com/clearevo/libbluetooth_gnss_service/inputstream_to_queue_reader_thread.java").toPath()), StandardCharsets.UTF_8);
        final java.util.concurrent.LinkedBlockingQueue<byte[]> q = new java.util.concurrent.LinkedBlockingQueue<>();
        final java.io.PipedOutputStream out = new java.io.PipedOutputStream();
        final inputstream_to_queue_reader_thread r = new inputstream_to_queue_reader_thread(new java.io.PipedInputStream(out, 1 << 16), q);
        to_close.add(r);
        try {
            // the switch as the flag file would set it
            final java.lang.reflect.Field f = inputstream_to_queue_reader_thread.class.getDeclaredField("m_debug_mode");
            f.setAccessible(true);
            f.setBoolean(r, true);
        } catch (NoSuchFieldException gone) {
            // no switch
        }
        r.start();
        final int reads = 50;
        for (int i = 0; i < reads; i++) {
            out.write(GGA.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            final int want = i + 1;
            wait_for("read " + want, () -> q.size() >= want, 3000);
        }
        final String t = text();
        final int lines = test_review_log6.lines(t);
        assertTrue(reads + " reads of the receiver's data wrote " + lines + " trace lines:\n" + t.substring(0, Math.min(t.length(), 600)), lines <= 5);
        assertFalse("the receiver's sentences in the trace", t.contains("GGA,") || trace_leak.holds(t, "4807"));
        assertFalse("a path on shared storage switches logging on", src.contains("/sdcard"));
    }
}
