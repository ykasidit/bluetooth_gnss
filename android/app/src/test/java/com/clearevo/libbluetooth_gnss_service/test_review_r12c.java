package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.TrustManagerFactory;

/*
 * Review round R12, reviewer C: reliability of WP12-WP20 for a service that runs for months.
 * R12-C1 the space cap's order on equal file times, R12-C2 the recording's file set swapped by
 * the corrections thread, R12-C3 the local caster's request deadline, R12-C4 / R12-C5 the NTRIP
 * server's TLS connect (no timeout, no host name check).
 */
public class test_review_r12c {

    File dir, trace;
    final List<Object> started = new ArrayList<>();
    final List<AutoCloseable> open = new ArrayList<>();

    @Before
    public void mk() throws Exception {
        dir = Files.createTempDirectory("r12c").toFile();
        trace = File.createTempFile("app_trace_r12c", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void rm() throws Exception {
        for (Object o : started)
            ntrip_server.stop((ntrip_server.state) o, "test");
        for (AutoCloseable c : open) {
            try {
                c.close();
            } catch (Exception e) {
            }
        }
        ntrip_server.tls_factory = null;
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
        final File[] fs = dir.listFiles();
        if (fs != null)
            for (File f : fs)
                f.delete();
        dir.delete();
    }

    // ---- R12-C1 ----

    static track_rules.file_info fi(String name, long bytes, long mtime) {
        return new track_rules.file_info(name, bytes, mtime);
    }

    // The flaky test_track_files.a_roll_and_the_space_cap_take_every_file_of_the_recording: a
    // roll's new (empty) GPX is written in the same millisecond as the last bytes of the file
    // set before it, and the name order then put the new set's GPX ("S_2_track.gpx") before the
    // old set's NMEA ("S_receiver.nmea").
    @Test
    public void files_of_one_time_go_in_recording_order() {
        final String s = "2026-12-09_10-00-00";
        final List<track_rules.file_info> l = Arrays.asList(
                fi(s + "_3_receiver.nmea", 400_000, 3000),
                fi(s + "_3_track.gpx", 500, 3000),
                fi(s + "_2_receiver.nmea", 1_100_000, 3000),
                fi(s + "_2_track.gpx", 500, 2000),
                fi(s + "_receiver.nmea", 1_100_000, 2000),
                fi(s + "_track.gpx", 500, 1000),
                fi(s + "_10_track.gpx", 500, 9000),
                fi(s + "_9_track.gpx", 500, 9000));
        final HashSet<String> open = new HashSet<>(Arrays.asList(s + "_3_receiver.nmea", s + "_3_track.gpx"));
        // 2.6 MB of recordings, 2 MB allowed: the first file set frees enough
        assertEquals("the oldest file set, and only it", Arrays.asList(s + "_track.gpx", s + "_receiver.nmea"), track_rules.over_cap(l, 2, open));
        // 1 MB allowed: set 1, then set 2, never a file of a later set before an earlier one's
        assertEquals(Arrays.asList(s + "_track.gpx", s + "_receiver.nmea", s + "_2_track.gpx", s + "_2_receiver.nmea"),
                track_rules.over_cap(l, 1, open));
        // nothing fits: roll 9 before roll 10 (a number, not text), a later second after an earlier one
        final List<track_rules.file_info> t = Arrays.asList(
                fi("2026-12-09_10-00-01_track.gpx", 2_000_000, 5000),
                fi(s + "_10_track.gpx", 2_000_000, 5000),
                fi(s + "_9_track.gpx", 2_000_000, 5000),
                fi(s + "_mine_track.gpx", 2_000_000, 5000));
        assertEquals(Arrays.asList(s + "_mine_track.gpx", s + "_9_track.gpx", s + "_10_track.gpx", "2026-12-09_10-00-01_track.gpx"),
                track_rules.over_cap(t, 1, Collections.emptySet()));
        // different times still decide first
        assertEquals(Arrays.asList(s + "_2_track.gpx"),
                track_rules.over_cap(Arrays.asList(fi(s + "_track.gpx", 900_000, 2000), fi(s + "_2_track.gpx", 900_000, 1000)), 1, Collections.emptySet()));
    }

    // ---- R12-C2 ----

    // the service with a seam where a recording's file is opened: there the other thread's half runs
    public static class svc_seam extends bluetooth_gnss_service {
        volatile Thread on_thread; // the seam runs once, on this thread, for a file that is not the corrections file
        volatile Runnable other;
        volatile boolean ran;

        @Override
        public OutputStream get_df_os(File df) throws Exception {
            final Runnable r = other;
            if (r != null && !ran && Thread.currentThread() == on_thread && !df.getName().endsWith(track_rules.RTCM_SUFFIX)) {
                ran = true;
                final Thread t = new Thread(r, "r12c other half");
                t.start();
                t.join(1000); // a fixed service may make it wait for the swap: then it runs right after
            }
            return super.get_df_os(df);
        }
    }

    svc_seam svc() throws Exception {
        final svc_seam s = (svc_seam) test_review_round1.alloc(svc_seam.class);
        s.g_rfcomm_mgr = new test_rx_data.link();
        s.logfile_folder = dir;
        s.logfile_trace = trace;
        s.log_name_sdf = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US);
        s.m_log_bt_rx_log_uri = "";
        final Map<String, Object> a = new HashMap<>();
        for (String k : new String[]{"rec_csv", "rec_gpx", "rec_geojson", "rec_kml", "rec_nmea"})
            a.put(k, false);
        a.put("rec_raw", true);
        a.put(bluetooth_gnss_service.ARG_NTRIP_REC, true);
        a.put(track_rules.ARG_MAX_FILE_MB, 1);
        s.rec_args(a);
        return s;
    }

    static void rx(bluetooth_gnss_service s, String t) {
        final byte[] b = t.getBytes(StandardCharsets.US_ASCII);
        s.on_bt_rx(b, b.length);
    }

    byte[] all(String suffix) throws Exception {
        final File[] fs = dir.listFiles();
        // in recording order: the stamp, then a roll's number ("S_rx.txt" before "S_2_rx.txt" before "S_10_rx.txt")
        Arrays.sort(fs, (x, y) -> {
            final String a = x.getName(), b = y.getName();
            final int c = a.substring(0, Math.min(19, a.length())).compareTo(b.substring(0, Math.min(19, b.length())));
            return c != 0 ? c : a.length() != b.length() ? Integer.compare(a.length(), b.length()) : a.compareTo(b);
        });
        final java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        for (File f : fs)
            if (f.getName().endsWith(suffix))
                b.write(Files.readAllBytes(f.toPath()));
        return b.toByteArray();
    }

    int count(String suffix) {
        int n = 0;
        for (File f : dir.listFiles())
            if (f.getName().endsWith(suffix))
                n++;
        return n;
    }

    String text() throws Exception {
        Log.m_log_operations_fos.flush();
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    static final String L1 = "$GPGGA,000001,,,,,0,00,,,M,,M,,*66\r\n", L2 = "$GPGGA,000002,,,,,0,00,,,M,,M,,*65\r\n", L3 = "$GPGGA,000003,,,,,0,00,,,M,,M,,*64\r\n";

    // The corrections thread reached a megabyte and rolled the recording's files itself: what
    // the receiver sent meanwhile (its own thread) met "no file" and was not saved.
    @Test
    public void corrections_reaching_the_roll_size_lose_no_receiver_data() throws Exception {
        final svc_seam s = svc();
        assertTrue(s.rx_log_set(true));
        rx(s, L1);
        s.other = () -> rx(s, L2); // the receiver's thread, while the corrections thread is in its megabyte step
        final Thread corr = new Thread(() -> s.rtcm_rec(new byte[1_000_000]), "r12c corrections");
        s.on_thread = corr;
        corr.start();
        corr.join(10_000);
        assertFalse(corr.isAlive());
        if (!s.ran)
            rx(s, L2); // the corrections thread opened no file: the same read, after it
        rx(s, L3);
        rx(s, L3);
        assertEquals("every read of the receiver is in the raw log", L1 + L2 + L3 + L3, new String(all("_rx.txt"), StandardCharsets.US_ASCII));
        assertEquals("the files still roll at the size", 2, count("_rx.txt"));
        assertEquals(1_000_000, all(track_rules.RTCM_SUFFIX).length);
        assertFalse(text(), text().contains("log_bt_rx exception"));
    }

    // The other way round: the receiver's thread rolls, corrections arrive in that moment.
    @Test
    public void a_roll_loses_no_corrections_data() throws Exception {
        final svc_seam s = svc();
        assertTrue(s.rx_log_set(true));
        final byte[] c1 = new byte[300], c2 = new byte[200];
        Arrays.fill(c1, (byte) 1);
        Arrays.fill(c2, (byte) 2);
        s.rtcm_rec(c1);
        s.other = () -> s.rtcm_rec(c2);
        s.on_thread = Thread.currentThread();
        final char[] big = new char[1_000_000];
        Arrays.fill(big, 'x');
        rx(s, new String(big)); // the megabyte step on the receiver's thread: the roll
        assertTrue("premise: the roll ran with corrections arriving in it", s.ran);
        final long end = System.nanoTime() + 5_000_000_000L;
        while (all(track_rules.RTCM_SUFFIX).length < 500 && System.nanoTime() < end)
            Thread.sleep(10);
        final byte[] got = all(track_rules.RTCM_SUFFIX);
        assertEquals("every corrections byte is saved", 500, got.length);
        assertEquals(2, count("_rx.txt"));
        assertFalse(text(), text().contains("corrections data write failed"));
    }

    // liveness: the two threads at full speed, files rolling all the time, end in time and lose nothing
    @Test
    public void receiver_and_corrections_threads_hammering_the_recording_end_in_time() throws Exception {
        final svc_seam s = svc();
        assertTrue(s.rx_log_set(true));
        final int n = 400;
        final byte[] c = new byte[20_000];
        final char[] big = new char[20_000];
        Arrays.fill(big, 'y');
        final String r = new String(big);
        final Thread a = new Thread(() -> {
            for (int i = 0; i < n; i++)
                s.rtcm_rec(c);
        }, "r12c corrections");
        final Thread b = new Thread(() -> {
            for (int i = 0; i < n; i++)
                rx(s, r);
        }, "r12c receiver");
        a.start();
        b.start();
        a.join(60_000);
        b.join(60_000);
        assertFalse("no deadlock", a.isAlive() || b.isAlive());
        assertEquals("receiver bytes", (long) n * big.length, all("_rx.txt").length);
        assertEquals("corrections bytes", (long) n * c.length, all(track_rules.RTCM_SUFFIX).length);
        assertTrue("rolled", count("_rx.txt") >= 4);
        final String t = text();
        assertFalse(t, t.contains("log_bt_rx exception") || t.contains("write failed") || t.contains("housekeeping failed"));
    }

    // ---- R12-C3 ----

    static int free_port() throws Exception {
        int p;
        do {
            try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                p = s.getLocalPort();
            }
        } while (p < nmea_out_rules.PORT_MIN);
        return p;
    }

    static void wait_state(String what, java.util.function.BooleanSupplier c, long ms) throws Exception {
        final long end = System.nanoTime() + ms * 1_000_000L;
        while (!c.getAsBoolean()) {
            if (System.nanoTime() > end)
                throw new AssertionError("timed out waiting for " + what);
            Thread.sleep(20);
        }
    }

    // A client that sends its request a byte at a time, each inside the read timeout, held one
    // of the 16 request places for as long as it liked.
    @Test
    public void a_request_that_trickles_in_is_cut_at_the_request_time() throws Exception {
        final int port = free_port();
        final Map<String, Object> a = new HashMap<>();
        a.put(ntrip_server_rules.ARG_CASTER_ON, true);
        a.put(ntrip_server_rules.ARG_CASTER_PORT, String.valueOf(port));
        final ntrip_server.state s = ntrip_server.start(ntrip_server_rules.from_args(new HashMap<>()), ntrip_server_rules.caster_from_args(a));
        started.add(s);
        wait_state("listening", () -> "listening".equals(s.caster_state), 5000);
        try (Socket c = new Socket(InetAddress.getLoopbackAddress(), port)) {
            final long t0 = System.nanoTime();
            final Thread w = new Thread(() -> {
                try {
                    final OutputStream os = c.getOutputStream();
                    os.write("GET /BTGNSS HTTP/1.1\r\nX-Slow: ".getBytes(StandardCharsets.US_ASCII));
                    for (int i = 0; i < 40; i++) { // 12 s, a byte every 300 ms
                        os.write('a');
                        os.flush();
                        Thread.sleep(300);
                    }
                } catch (Exception e) {
                }
            }, "r12c slow client");
            w.start();
            c.setSoTimeout(ntrip_server.REQUEST_TIMEOUT_MS + 3000);
            int got;
            try {
                final InputStream is = c.getInputStream();
                do
                    got = is.read();
                while (got >= 0);
            } catch (SocketTimeoutException e) {
                got = 0; // still open
            } catch (java.io.IOException e) {
                got = -1; // reset: closed
            }
            final long ms = (System.nanoTime() - t0) / 1_000_000L;
            assertEquals("closed by the caster after " + ms + " ms", -1, got);
            assertTrue("not before the request time: " + ms, ms >= ntrip_server.REQUEST_TIMEOUT_MS - 500);
            w.interrupt();
        }
        wait_state("the request place is free again", () -> s.handshakes.get() == 0, 3000);
    }

    // ---- R12-C4 ----

    // A caster port that accepts and then says nothing (TLS switched on for a port that is not
    // TLS, a filter in between): the TLS handshake waited for ever, and so did the retry loop.
    @Test
    public void a_tls_caster_that_never_answers_the_handshake_is_tried_again() throws Exception {
        final ServerSocket ss = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        open.add(ss);
        final List<Socket> held = Collections.synchronizedList(new ArrayList<>());
        final Thread acc = new Thread(() -> {
            try {
                while (true)
                    held.add(ss.accept()); // never reads, never writes
            } catch (Exception e) {
            }
        }, "r12c silent caster");
        acc.setDaemon(true);
        acc.start();
        final ntrip_server.state s = start_server("127.0.0.1", ss.getLocalPort(), true);
        wait_state("the first try", () -> !held.isEmpty(), 5000);
        wait_state("retrying after the handshake timed out (state " + s.srv_state + ")", () -> "retrying".equals(s.srv_state),
                ntrip_server.CONNECT_TIMEOUT_MS + 4000);
        assertEquals(1, s.fails);
        ntrip_server.stop(s, "test");
        assertTrue(ntrip_server.await_end(s, 3000));
        for (Socket c : held)
            c.close();
    }

    ntrip_server.state start_server(String host, int port, boolean tls) {
        final Map<String, Object> a = new HashMap<>();
        a.put(ntrip_server_rules.ARG_ON, true);
        a.put(ntrip_server_rules.ARG_HOST, host);
        a.put(ntrip_server_rules.ARG_PORT, String.valueOf(port));
        a.put(ntrip_server_rules.ARG_MOUNT, "MYBASE1");
        a.put(ntrip_server_rules.ARG_USER, "base-user");
        a.put(ntrip_server_rules.ARG_PASS, "s3cret");
        a.put(ntrip_server_rules.ARG_VERSION, "1");
        a.put(ntrip_server_rules.ARG_TLS, tls);
        final ntrip_server_rules.config c = ntrip_server_rules.from_args(a);
        assertTrue(c.on && c.tls == tls);
        final ntrip_server.state s = ntrip_server.start(c, ntrip_server_rules.caster_from_args(new HashMap<>()));
        started.add(s);
        return s;
    }

    // ---- R12-C5 ----

    // The certificate was checked against the trusted issuers but not against the caster's name:
    // any server with a trusted certificate for some other name got the mountpoint password.
    @Test
    public void the_password_is_not_sent_to_a_tls_server_with_another_name() throws Exception {
        final KeyStore k = test_ntrip_parity.test_keystore(dir); // a certificate for 127.0.0.1 only
        final KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(k, test_ntrip_parity.PW);
        final SSLContext server = SSLContext.getInstance("TLS");
        server.init(kmf.getKeyManagers(), null, null);
        final TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(k);
        final SSLContext client = SSLContext.getInstance("TLS");
        client.init(null, tmf.getTrustManagers(), null);
        ntrip_server.tls_factory = client.getSocketFactory();

        final SSLServerSocket ss = (SSLServerSocket) server.getServerSocketFactory().createServerSocket(0, 5, InetAddress.getLoopbackAddress());
        open.add(ss);
        final AtomicInteger accepted = new AtomicInteger();
        final AtomicReference<String> request = new AtomicReference<>();
        final Thread acc = new Thread(() -> {
            try {
                while (true) {
                    final Socket c = ss.accept();
                    accepted.incrementAndGet();
                    try {
                        c.setSoTimeout(3000);
                        final InputStream is = c.getInputStream();
                        final StringBuilder b = new StringBuilder();
                        int x;
                        while ((x = is.read()) >= 0 && x != '\n')
                            b.append((char) x);
                        if (b.length() > 0)
                            request.set(b.toString());
                        c.getOutputStream().write("ERROR - Bad Password\r\n".getBytes(StandardCharsets.US_ASCII));
                        c.getOutputStream().flush();
                    } catch (Exception e) {
                    } finally {
                        c.close();
                    }
                }
            } catch (Exception e) {
            }
        }, "r12c tls caster");
        acc.setDaemon(true);
        acc.start();

        // the right name: the request goes out (the check does not refuse a good caster)
        final ntrip_server.state good = start_server("127.0.0.1", ss.getLocalPort(), true);
        wait_state("an answer from the caster of the right name", () -> "retrying".equals(good.srv_state), 8000);
        assertEquals(ntrip_server_rules.BAD_PASSWORD, good.srv_answer);
        assertTrue(String.valueOf(request.get()), request.get() != null && request.get().startsWith("SOURCE s3cret /MYBASE1"));
        ntrip_server.stop(good, "test");
        assertTrue(ntrip_server.await_end(good, 3000));

        // another name for the same server: its certificate does not carry it
        request.set(null);
        Log.repeat_clear(); // the server's failures share one key: the next one is written in full again
        final int before = accepted.get();
        final ntrip_server.state s = start_server("localhost", ss.getLocalPort(), true);
        wait_state("the try", () -> "retrying".equals(s.srv_state), 8000);
        assertTrue("premise: the connection reached the server", accepted.get() > before);
        Thread.sleep(300);
        assertNull("nothing was sent to a server whose certificate names another host", request.get());
        assertEquals("", s.srv_answer);
        assertEquals(1, s.fails);
        final String t = text();
        assertTrue(t, t.contains("ntrip server: SSLHandshakeException, trying again"));
        assertFalse(t.contains("localhost") || t.contains("s3cret") || t.contains("MYBASE1"));
    }
}
