package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.TrustManagerFactory;

/*
 * WP1 "NTRIP parity" (Dec 2026): profiles' connect args (ntrip_cfg), NTRIP 2.0 requests with
 * chunked data, Auto (2.0 then 1.0), TLS on any port, a raw TCP corrections source, GGA from a
 * typed position at a chosen interval, the corrections status (bytes, rate, RTCM types) and the
 * reason shown when corrections do not flow. Casters are in-process loopback servers.
 */
public class test_ntrip_parity {

    File trace;
    final List<AutoCloseable> to_close = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_wp1", ".txt");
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
        ntrip_conn_mgr.tls_factory = null;
        Thread.sleep(50);
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
    }

    String text() throws Exception {
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    // ---- RTCM 3 frames with a real CRC24Q

    static byte[] rtcm(int type, int payload_len) {
        final byte[] f = new byte[6 + payload_len];
        f[0] = (byte) 0xD3;
        f[1] = (byte) (payload_len >> 8 & 0x03);
        f[2] = (byte) payload_len;
        f[3] = (byte) (type >> 4);
        f[4] = (byte) ((type & 0xf) << 4);
        for (int i = 2; i < payload_len; i++)
            f[3 + i] = (byte) (i * 7 + type);
        final int crc = rx_frames.crc24q(f, 0, 3 + payload_len);
        f[3 + payload_len] = (byte) (crc >> 16);
        f[4 + payload_len] = (byte) (crc >> 8);
        f[5 + payload_len] = (byte) crc;
        return f;
    }

    static byte[] cat(byte[]... parts) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts)
            o.write(p, 0, p.length);
        return o.toByteArray();
    }

    static byte[] chunk(byte[] data) {
        return cat(ascii(Integer.toHexString(data.length) + "\r\n"), data, ascii("\r\n"));
    }

    // ---- a loopback caster that serves several connections and keeps every request

    interface script {
        void run(int n, String request, Socket c, OutputStream os) throws Exception;
    }

    static final class caster implements AutoCloseable {
        final ServerSocket ss;
        final Thread t;
        final List<String> requests = new CopyOnWriteArrayList<>();
        final List<Socket> clients = new CopyOnWriteArrayList<>();
        final java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        final boolean raw;

        caster(ServerSocket ss, boolean raw, script s) {
            this.ss = ss;
            this.raw = raw;
            t = new Thread(() -> {
                for (int n = 0; ; n++) {
                    final Socket c;
                    try {
                        c = ss.accept();
                    } catch (IOException e) {
                        return;
                    }
                    clients.add(c);
                    final int k = n;
                    final Thread h = new Thread(() -> {
                        try {
                            c.setTcpNoDelay(true);
                            String req = "";
                            if (!raw) {
                                final InputStream is = c.getInputStream();
                                final StringBuilder b = new StringBuilder();
                                while (!b.toString().endsWith("\r\n\r\n")) {
                                    final int x = is.read();
                                    if (x < 0)
                                        return;
                                    b.append((char) x);
                                }
                                req = b.toString();
                                requests.add(req);
                            }
                            s.run(k, req, c, c.getOutputStream());
                        } catch (Throwable ignored) {
                        } finally {
                            try {
                                c.close();
                            } catch (IOException ignored) {
                            }
                        }
                    }, "wp1_caster_" + n);
                    h.setDaemon(true);
                    h.start();
                }
            }, "wp1_caster");
            t.setDaemon(true);
            t.start();
        }

        static caster plain(boolean raw, script s) throws Exception {
            return new caster(new ServerSocket(0, 5, InetAddress.getLoopbackAddress()), raw, s);
        }

        int port() {
            return ss.getLocalPort();
        }

        void hold() throws Exception {
            release.await(60, TimeUnit.SECONDS);
        }

        @Override
        public void close() throws Exception {
            release.countDown();
            ss.close();
            for (Socket c : clients)
                c.close();
            t.join(3000);
        }
    }

    static final class sink implements ntrip_conn_callbacks {
        final ByteArrayOutputStream got = new ByteArrayOutputStream();
        int reads;

        @Override
        public synchronized void on_read(byte[] b) {
            got.write(b, 0, b.length);
            reads++;
            notifyAll();
        }

        @Override
        public void on_target_tcp_connected() {
        }

        @Override
        public void on_target_tcp_disconnected() {
        }

        synchronized byte[] await(int n, long ms) throws InterruptedException {
            final long end = System.currentTimeMillis() + ms;
            while (got.size() < n) {
                final long left = end - System.currentTimeMillis();
                if (left <= 0)
                    break;
                wait(left);
            }
            return got.toByteArray();
        }
    }

    static Map<String, Object> args(String host, int port, String mount, String... kv) {
        final HashMap<String, Object> a = new HashMap<>();
        a.put(bluetooth_gnss_service.NTRIP_ARG_HOST, host);
        a.put(bluetooth_gnss_service.NTRIP_ARG_PORT, String.valueOf(port));
        a.put(bluetooth_gnss_service.NTRIP_ARG_MOUNTPOINT, mount);
        a.put(bluetooth_gnss_service.NTRIP_ARG_USER, "jane.roe");
        a.put(bluetooth_gnss_service.NTRIP_ARG_PASS, "hunter2");
        for (int i = 0; i + 1 < kv.length; i += 2)
            a.put(kv[i], kv[i + 1]);
        return a;
    }

    ntrip_conn_mgr mgr(Map<String, Object> a, ntrip_conn_callbacks cb) throws Exception {
        final ntrip_cfg c = ntrip_cfg.from_args(a);
        final ntrip_conn_mgr m = new ntrip_conn_mgr(c, c.mount, cb);
        to_close.add(m::close);
        return m;
    }

    caster keep(caster c) {
        to_close.add(c);
        return c;
    }

    // ---- ntrip_cfg

    @Test
    public void cfg_without_the_new_keys_is_the_behaviour_before_profiles() {
        final ntrip_cfg c = ntrip_cfg.from_args(args("caster.example", 2101, "MP"));
        assertEquals(ntrip_cfg.TYPE_NTRIP, c.type);
        assertEquals(ntrip_cfg.V1, c.version);
        assertFalse(c.tls);
        assertTrue(c.gga_on);
        assertEquals(ntrip_cfg.GGA_RX, c.gga_src);
        assertEquals(29_000, c.gga_every_ms);
        assertTrue(ntrip_cfg.ready(c));
        assertTrue(ntrip_cfg.starts_on_receiver_gga(c));
        assertTrue("port 443 still means TLS", ntrip_cfg.from_args(args("caster.example", 443, "MP")).tls);
        assertFalse("TLS switched off on 443", ntrip_cfg.from_args(args("caster.example", 443, "MP", ntrip_cfg.K_TLS, "false")).tls);
    }

    @Test
    public void cfg_reads_every_profile_field() {
        final ntrip_cfg c = ntrip_cfg.from_args(args(" caster.example ", 2102, "MP", ntrip_cfg.K_TLS, "true", ntrip_cfg.K_VERSION, "auto",
                ntrip_cfg.K_GGA, "true", ntrip_cfg.K_GGA_SRC, "fixed", ntrip_cfg.K_GGA_POS, "-33.8688, 151.2093", ntrip_cfg.K_GGA_EVERY, "5"));
        assertEquals("caster.example", c.host);
        assertEquals(2102, c.port);
        assertTrue(c.tls);
        assertEquals(ntrip_cfg.V_AUTO, c.version);
        assertEquals(ntrip_cfg.GGA_FIXED, c.gga_src);
        assertEquals(-33.8688, c.gga_lat, 1e-9);
        assertEquals(151.2093, c.gga_lon, 1e-9);
        assertEquals(5000, c.gga_every_ms);
        assertTrue(ntrip_cfg.sends_fixed_gga(c));
        assertFalse(ntrip_cfg.starts_on_receiver_gga(c));
        assertFalse(ntrip_cfg.forwards_receiver_gga(c));
        assertEquals(ntrip_cfg.V2, ntrip_cfg.from_args(args("h", 1, "m", ntrip_cfg.K_VERSION, "2")).version);
    }

    @Test
    public void cfg_refuses_what_cannot_work_and_never_logs_secrets() {
        assertFalse(ntrip_cfg.ready(ntrip_cfg.from_args(args("", 2101, "MP"))));
        assertFalse(ntrip_cfg.ready(ntrip_cfg.from_args(args("h", 2101, ""))));
        assertFalse(ntrip_cfg.ready(ntrip_cfg.from_args(args("h", 0, "MP"))));
        assertFalse(ntrip_cfg.ready(ntrip_cfg.from_args(args("h", 70000, "MP"))));
        final Map<String, Object> bad = args("h", 2101, "MP");
        bad.put(bluetooth_gnss_service.NTRIP_ARG_PORT, "21x1");
        assertFalse(ntrip_cfg.ready(ntrip_cfg.from_args(bad)));
        assertFalse(ntrip_cfg.ready(ntrip_cfg.from_args(null)));
        // a raw TCP source needs no stream; a caster needs no login
        assertTrue(ntrip_cfg.ready(ntrip_cfg.from_args(args("h", 2101, "", ntrip_cfg.K_TYPE, "tcp"))));
        final Map<String, Object> anon = args("h", 2101, "MP");
        anon.put(bluetooth_gnss_service.NTRIP_ARG_USER, "");
        anon.put(bluetooth_gnss_service.NTRIP_ARG_PASS, null);
        assertTrue(ntrip_cfg.ready(ntrip_cfg.from_args(anon)));
        // garbage in the new keys falls back, never throws
        final ntrip_cfg g = ntrip_cfg.from_args(args("h", 2101, "MP", ntrip_cfg.K_TLS, "maybe", ntrip_cfg.K_VERSION, "9",
                ntrip_cfg.K_GGA_SRC, "fixed", ntrip_cfg.K_GGA_POS, "95,10", ntrip_cfg.K_GGA_EVERY, "NaN"));
        assertFalse(g.tls);
        assertEquals(ntrip_cfg.V1, g.version);
        assertFalse("latitude 95 is no position", ntrip_cfg.sends_fixed_gga(g));
        assertEquals(29_000, g.gga_every_ms);
        assertEquals(1000, ntrip_cfg.from_args(args("h", 1, "m", ntrip_cfg.K_GGA_EVERY, "0")).gga_every_ms);
        assertEquals(600_000, ntrip_cfg.from_args(args("h", 1, "m", ntrip_cfg.K_GGA_EVERY, "1e9")).gga_every_ms);
        assertNull(ntrip_cfg.pos_of("1,2,3"));
        assertNull(ntrip_cfg.pos_of(""));
        final String l = ntrip_cfg.for_log(ntrip_cfg.from_args(args("secretbox.lan", 2101, "MYBASE01", ntrip_cfg.K_GGA_SRC, "fixed", ntrip_cfg.K_GGA_POS, "48.1173,11.5167")));
        for (String s : new String[]{"secretbox", "MYBASE01", "jane", "hunter2", "48.1173", "11.5167"})
            assertFalse(l, trace_leak.holds(l, s));
    }

    @Test
    public void args_for_log_masks_the_typed_position() {
        final String l = bluetooth_gnss_service.args_for_log(args("secretbox.lan", 2101, "MYBASE01", ntrip_cfg.K_GGA_POS, "48.1173,11.5167"));
        assertFalse(l, trace_leak.holds(l, "48.1173"));
        assertFalse(l, trace_leak.holds(l, "11.5167"));
        assertTrue(l, l.contains(ntrip_cfg.K_GGA_POS + "=(set)"));
    }

    // ---- the GGA from a typed position

    static boolean nmea_ok(String s) {
        final String body = s.substring(1, s.indexOf('*'));
        return String.format("%02X", ntrip_gga.checksum(body)).equals(s.substring(s.indexOf('*') + 1, s.indexOf('*') + 3));
    }

    @Test
    public void fixed_gga_is_a_valid_sentence() {
        final long t = 12 * 3_600_000L + 34 * 60_000L + 56_000L + 789;
        final String g = ntrip_gga.fixed(48.1173, 11.516666667, t);
        assertTrue(g, g.startsWith("$GPGGA,123456.00,4807.03800,N,01131.00000,E,1,"));
        assertTrue(g.endsWith("\r\n"));
        assertTrue(g, nmea_ok(g));
        final String s = ntrip_gga.fixed(-33.8688, -151.2093, 0);
        assertTrue(s, s.contains(",3352.12800,S,15112.55800,W,"));
        assertTrue(nmea_ok(s));
        // 59.999999' rounds up to the next degree, never "60.00000"
        final String r = ntrip_gga.fixed(10.9999999999, 0, 0);
        assertTrue(r, r.contains(",1100.00000,N,"));
        assertTrue(ntrip_gga.fixed(-0.0, 180, -1).contains(",18000.00000,E,"));
        assertTrue("before the epoch: a time of day", ntrip_gga.fixed(1, 1, -1).startsWith("$GPGGA,235959.00,"));
        assertNull(ntrip_gga.fixed(Double.NaN, 1, 0));
        assertNull(ntrip_gga.fixed(91, 1, 0));
        assertNull(ntrip_gga.fixed(1, -181, 0));
        assertTrue(ntrip_gga.due(0, 5, 1000));
        assertFalse(ntrip_gga.due(1_000_000_000L, 1_900_000_000L, 1000));
        assertTrue(ntrip_gga.due(1_000_000_000L, 2_000_000_000L, 1000));
    }

    // ---- chunked decoding

    static byte[] drain(InputStream in) throws IOException {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        final byte[] b = new byte[7];
        int n;
        while ((n = in.read(b, 0, b.length)) > 0)
            o.write(b, 0, n);
        return o.toByteArray();
    }

    @Test
    public void chunked_input_decodes_chunks_extensions_and_trailers() throws Exception {
        final byte[] a = rtcm(1005, 19), b = rtcm(1077, 300);
        final byte[] wire = cat(chunk(a), ascii(Integer.toHexString(b.length).toUpperCase() + ";name=x\r\n"), b, ascii("\r\n"), ascii("0\r\nX-T: 1\r\n\r\n"));
        assertArrayEquals(cat(a, b), drain(new chunked_input(new ByteArrayInputStream(wire))));
        // bare LF line ends too
        assertArrayEquals(ascii("abc"), drain(new chunked_input(new ByteArrayInputStream(ascii("3\nabc\n0\n\n")))));
        assertEquals(-1, new chunked_input(new ByteArrayInputStream(ascii("0\r\n\r\n"))).read());
    }

    @Test
    public void chunked_input_refuses_damage_instead_of_passing_it_on() {
        final String[] bad = {
                "zz\r\nabc\r\n0\r\n\r\n", // not hex
                "\r\nabc", // empty size line
                "3\r\nabcdef\r\n0\r\n\r\n", // data longer than its size
                "5\r\nab", // ends inside a chunk
                "3\r\nabc\r\n", // ends before the next size line
                "123456789\r\n", // more than 8 hex digits
                "1000001\r\n", // over CHUNK_MAX
        };
        for (String s : bad) {
            try {
                drain(new chunked_input(new ByteArrayInputStream(ascii(s))));
                fail("accepted: " + s.replace("\r\n", "|"));
            } catch (IOException expected) {
            }
        }
        final StringBuilder longline = new StringBuilder();
        for (int i = 0; i < chunked_input.SIZE_LINE_MAX + 5; i++)
            longline.append('1');
        try {
            drain(new chunked_input(new ByteArrayInputStream(ascii(longline + "\r\n"))));
            fail("an endless size line was read");
        } catch (IOException expected) {
        }
    }

    // a chunk's bytes are handed on as they arrive, not held until the chunk or the next one is complete
    @Test
    public void chunked_data_is_not_held_back() throws Exception {
        final byte[] f = rtcm(1005, 19);
        try (caster ca = keep(caster.plain(false, (n, req, c, os) -> {
            os.write(ascii("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"));
            os.write(ascii(Integer.toHexString(2 * f.length) + "\r\n"));
            os.write(f);
            os.flush();
            Thread.sleep(3000); // the second half of the chunk comes much later
            os.write(f);
            os.flush();
            Thread.sleep(3000);
        }))) {
            final sink sk = new sink();
            final ntrip_conn_mgr m = mgr(args("127.0.0.1", ca.port(), "MP", ntrip_cfg.K_VERSION, "2"), sk);
            m.connect();
            final long t0 = System.nanoTime();
            assertArrayEquals(f, sk.await(f.length, 2000));
            assertTrue("held back", System.nanoTime() - t0 < 2_000_000_000L);
        }
    }

    // ---- NTRIP 2.0 requests

    @Test
    public void v2_request_has_http11_host_and_ntrip_version() throws Exception {
        final String r = ntrip_conn_mgr.gen_http_request_msg("MP1", "u", "p", "caster.example", 2101, ntrip_cfg.V2);
        assertTrue(r, r.startsWith("GET /MP1 HTTP/1.1\r\nHost: caster.example:2101\r\nNtrip-Version: Ntrip/2.0\r\n"));
        assertTrue(r.contains("Authorization: Basic dTpw\r\n"));
        assertTrue(r.endsWith("\r\n\r\n"));
        final String v1 = ntrip_conn_mgr.gen_http_request_msg("MP1", "u", "p", "caster.example", 2101);
        assertTrue(v1.startsWith("GET /MP1 HTTP/1.0\r\n"));
        assertFalse(v1.contains("Ntrip-Version"));
        final String anon = ntrip_conn_mgr.gen_http_request_msg("MP1", "", "", "caster.example", 2101, ntrip_cfg.V2);
        assertFalse("no login: no Authorization line", anon.contains("Authorization"));
        assertTrue(ntrip_conn_mgr.gen_http_request_msg("", "u", "p", "::1", 2101, ntrip_cfg.V2).contains("Host: [::1]:2101\r\n"));
    }

    @Test
    public void v2_chunked_stream_delivers_the_rtcm_exactly() throws Exception {
        final byte[] a = rtcm(1005, 19), b = rtcm(1074, 200), c2 = rtcm(1084, 150);
        try (caster ca = keep(caster.plain(false, (n, req, c, os) -> {
            os.write(ascii("HTTP/1.1 200 OK\r\nNtrip-Version: Ntrip/2.0\r\nContent-Type: gnss/data\r\nTransfer-Encoding: chunked\r\n\r\n"));
            os.write(chunk(a));
            os.write(chunk(cat(b, c2)));
            os.flush();
            Thread.sleep(2000);
        }))) {
            final sink sk = new sink();
            final ntrip_conn_mgr m = mgr(args("127.0.0.1", ca.port(), "MYBASE01", ntrip_cfg.K_VERSION, "2"), sk);
            m.connect();
            final byte[] want = cat(a, b, c2);
            assertArrayEquals(want, sk.await(want.length, 3000));
            assertTrue(ca.requests.get(0), ca.requests.get(0).contains("Ntrip-Version: Ntrip/2.0"));
        }
        final String tr = text();
        assertFalse(tr, tr.contains("MYBASE01"));
        assertFalse(tr, tr.contains("amFuZS5yb2U6aHVudGVyMg")); // base64 of jane.roe:hunter2
    }

    @Test
    public void v2_sourcetable_in_chunks_is_read_whole() throws Exception {
        final String rows = "STR;MP1;Here;RTCM 3.2;1004(1);2;GPS+GLO;NET;DEU;48.12;11.52;1;0;sNTRIP;none;B;N;5000;\r\n"
                + "STR;MP2;There;RTCM 3.3;1077(1);2;GPS+GAL;NET;AUT;47.00;13.00;1;0;sNTRIP;none;B;N;5000;\r\nENDSOURCETABLE\r\n";
        final byte[] t = ascii(rows);
        try (caster ca = keep(caster.plain(false, (n, req, c, os) -> {
            os.write(ascii("HTTP/1.1 200 OK\r\nContent-Type: gnss/sourcetable\r\nTransfer-Encoding: chunked\r\n\r\n"));
            os.write(chunk(java.util.Arrays.copyOfRange(t, 0, 30)));
            os.write(chunk(java.util.Arrays.copyOfRange(t, 30, t.length)));
            os.write(ascii("0\r\n\r\n"));
            os.flush();
        }))) {
            final ntrip_conn_mgr m = mgr(args("127.0.0.1", ca.port(), "", ntrip_cfg.K_VERSION, "2"), null);
            final ArrayList<String> got = m.get_mount_point_list();
            assertTrue(got.toString(), got.contains("STR;MP1;Here;RTCM 3.2;1004(1);2;GPS+GLO;NET;DEU;48.12;11.52;1;0;sNTRIP;none;B;N;5000;\r\n"));
            assertTrue(got.toString(), got.stream().anyMatch(s -> s.startsWith("STR;MP2;")));
            for (String s : got)
                assertFalse("chunk size line in the table: " + s, s.matches("[0-9a-fA-F]+\\r\\n"));
        }
    }

    // ---- Auto: 2.0 first, then 1.0

    @Test
    public void auto_falls_back_to_v1_when_the_caster_refuses_the_v2_request() throws Exception {
        final byte[] f = rtcm(1005, 19);
        try (caster ca = keep(caster.plain(false, (n, req, c, os) -> {
            if (req.contains("Ntrip-Version")) {
                os.write(ascii("HTTP/1.1 400 Bad Request\r\n\r\n"));
                os.flush();
                return;
            }
            os.write(ascii("ICY 200 OK\r\n\r\n"));
            os.write(f);
            os.flush();
            Thread.sleep(2000);
        }))) {
            final sink sk = new sink();
            final ntrip_conn_mgr m = mgr(args("127.0.0.1", ca.port(), "MP", ntrip_cfg.K_VERSION, "auto"), sk);
            m.connect();
            assertArrayEquals(f, sk.await(f.length, 3000));
            assertEquals(2, ca.requests.size());
            assertTrue(ca.requests.get(0).contains("HTTP/1.1"));
            assertTrue(ca.requests.get(1).startsWith("GET /MP HTTP/1.0"));
        }
        assertTrue(text().contains("did not take the NTRIP 2.0 request (status 400), sending 1.0"));
    }

    @Test
    public void auto_takes_a_v2_answer_and_does_not_retry_a_refused_login() throws Exception {
        final byte[] f = rtcm(1033, 40);
        try (caster ca = keep(caster.plain(false, (n, req, c, os) -> {
            os.write(ascii("HTTP/1.1 200 OK\r\nContent-Type: gnss/data\r\n\r\n"));
            os.write(f);
            os.flush();
            Thread.sleep(2000);
        }))) {
            final sink sk = new sink();
            mgr(args("127.0.0.1", ca.port(), "MP", ntrip_cfg.K_VERSION, "auto"), sk).connect();
            assertArrayEquals(f, sk.await(f.length, 3000));
            assertEquals(1, ca.requests.size());
        }
        try (caster ca = keep(caster.plain(false, (n, req, c, os) -> {
            os.write(ascii("HTTP/1.1 401 Unauthorized\r\nWWW-Authenticate: Basic realm=\"x\"\r\n\r\n"));
            os.flush();
        }))) {
            try {
                mgr(args("127.0.0.1", ca.port(), "MP", ntrip_cfg.K_VERSION, "auto"), new sink()).connect();
                fail("a refused login connected");
            } catch (Exception e) {
                assertEquals("The caster refused the user name or password", ntrip_reason.of(e));
            }
            assertEquals("no 1.0 retry with the same wrong password", 1, ca.requests.size());
        }
    }

    // ---- a raw TCP corrections source

    @Test
    public void raw_tcp_source_sends_nothing_and_delivers_every_byte() throws Exception {
        final byte[] f = cat(ascii("\r\n"), rtcm(1005, 19), rtcm(1230, 8));
        final AtomicReference<Integer> sent_first = new AtomicReference<>(-2);
        try (caster ca = keep(caster.plain(true, (n, req, c, os) -> {
            c.setSoTimeout(300);
            try {
                sent_first.set(c.getInputStream().read());
            } catch (java.net.SocketTimeoutException e) {
                sent_first.set(-1); // nothing sent: as expected
            }
            os.write(f);
            os.flush();
            Thread.sleep(2000);
        }))) {
            final sink sk = new sink();
            final ntrip_conn_mgr m = mgr(args("127.0.0.1", ca.port(), "", ntrip_cfg.K_TYPE, "tcp"), sk);
            m.connect();
            assertArrayEquals("the CR LF is data here: no header to end", f, sk.await(f.length, 3000));
            assertEquals("the client sent a request to a raw source", -1, (int) sent_first.get());
            try {
                mgr(args("127.0.0.1", ca.port(), "", ntrip_cfg.K_TYPE, "tcp"), null).get_mount_point_list();
                fail("a raw source has no table");
            } catch (Exception expected) {
            }
        }
    }

    // ---- TLS on any port

    static final char[] PW = "changeit".toCharArray();

    // a key pair for 127.0.0.1 made with the JDK's keytool (no test dependency)
    static KeyStore test_keystore(File dir) throws Exception {
        final File ks = new File(dir, "caster.p12");
        final String keytool = System.getProperty("java.home") + File.separator + "bin" + File.separator + "keytool";
        assumeTrue("keytool not found", new File(keytool).exists() || new File(keytool + ".exe").exists());
        final Process p = new ProcessBuilder(keytool, "-genkeypair", "-alias", "caster", "-keyalg", "EC", "-groupname", "secp256r1",
                "-dname", "CN=127.0.0.1", "-ext", "san=ip:127.0.0.1", "-validity", "2", "-storetype", "PKCS12",
                "-keystore", ks.getPath(), "-storepass", new String(PW), "-keypass", new String(PW)).redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        assertTrue(p.waitFor(60, TimeUnit.SECONDS));
        assertEquals(0, p.exitValue());
        final KeyStore k = KeyStore.getInstance("PKCS12");
        try (FileInputStream in = new FileInputStream(ks)) {
            k.load(in, PW);
        }
        return k;
    }

    @Test
    public void tls_on_a_port_other_than_443() throws Exception {
        final File dir = Files.createTempDirectory("wp1tls").toFile();
        try {
            final KeyStore k = test_keystore(dir);
            final KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(k, PW);
            final SSLContext server = SSLContext.getInstance("TLS");
            server.init(kmf.getKeyManagers(), null, null);
            final TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(k);
            final SSLContext client = SSLContext.getInstance("TLS");
            client.init(null, tmf.getTrustManagers(), null);
            ntrip_conn_mgr.tls_factory = client.getSocketFactory();

            final byte[] f = rtcm(1005, 19);
            final SSLServerSocket ss = (SSLServerSocket) server.getServerSocketFactory().createServerSocket(0, 5, InetAddress.getLoopbackAddress());
            try (caster ca = keep(new caster(ss, false, (n, req, c, os) -> {
                os.write(ascii("ICY 200 OK\r\n\r\n"));
                os.write(f);
                os.flush();
                Thread.sleep(2000);
            }))) {
                final sink sk = new sink();
                mgr(args("127.0.0.1", ca.port(), "MP", ntrip_cfg.K_TLS, "true"), sk).connect();
                assertArrayEquals(f, sk.await(f.length, 5000));
                assertTrue(ca.requests.get(0).startsWith("GET /MP HTTP/1.0"));

                // the same caster without the TLS switch: no stream, and a plain reason
                try {
                    mgr(args("127.0.0.1", ca.port(), "MP"), new sink()).connect();
                    fail("a plain request to a TLS caster connected");
                } catch (Exception expected) {
                }
            }

            // TLS switched on against a plain caster: the TLS reason
            try (caster plain = keep(caster.plain(false, (n, req, c, os) -> Thread.sleep(500)))) {
                final ServerSocket raw = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
                to_close.add(raw);
                final Thread t = new Thread(() -> {
                    try (Socket c = raw.accept()) {
                        c.getOutputStream().write(ascii("ICY 200 OK\r\n\r\nnot tls at all\r\n"));
                        Thread.sleep(500);
                    } catch (Exception ignored) {
                    }
                });
                t.setDaemon(true);
                t.start();
                try {
                    mgr(args("127.0.0.1", raw.getLocalPort(), "MP", ntrip_cfg.K_TLS, "true"), new sink()).connect();
                    fail("TLS to a plain server connected");
                } catch (Exception e) {
                    assertEquals("Secure connection (TLS) failed: check the TLS switch and the port", ntrip_reason.of(e));
                }
            }
        } finally {
            for (File f : dir.listFiles())
                f.delete();
            dir.delete();
        }
    }

    // ---- reasons

    @Test
    public void reasons_name_the_cause_in_plain_words_and_no_host() {
        assertEquals("Cannot find the caster: no internet, or a wrong host name", ntrip_reason.of(new java.net.UnknownHostException("secretbox.lan")));
        assertEquals("The caster refused the connection: check the host and port", ntrip_reason.of(new java.net.ConnectException("Connection refused")));
        assertEquals("The caster did not answer in time", ntrip_reason.of(new java.net.SocketTimeoutException("connect timed out")));
        assertEquals("The caster refused the user name or password", ntrip_reason.of(new Exception("non-successful ntrip server resp_header_first_line: ICY 401 Unauthorized\r\n")));
        assertEquals("The caster refused the user name or password", ntrip_reason.of(new Exception("non-successful ntrip server resp_header_first_line: HTTP/1.1 403 Forbidden")));
        assertEquals("The caster does not offer this stream now", ntrip_reason.of(new Exception("mountpoint not available on this caster (it replied with its sourcetable)")));
        assertEquals("The caster does not know this stream", ntrip_reason.of(new Exception("non-successful ntrip server resp_header_first_line: HTTP/1.1 404 Not Found")));
        assertEquals("The caster answered with an error (503)", ntrip_reason.of(new Exception("non-successful ntrip server resp_header_first_line: HTTP/1.1 503 Service Unavailable")));
        assertEquals("The caster closed the connection without an answer", ntrip_reason.of(new Exception("failed to read http response header...")));
        assertEquals("Secure connection (TLS) failed: check the TLS switch and the port", ntrip_reason.of(new javax.net.ssl.SSLHandshakeException("PKIX path")));
        assertEquals("Could not connect to the caster", ntrip_reason.of(null));
        assertEquals("Could not connect to the caster", ntrip_reason.of(new Exception((String) null)));
        assertEquals("a number in a host is not a status", "Could not connect to the caster", ntrip_reason.of(new Exception("host 401.example failed")));
        assertEquals(-1, ntrip_reason.status_code(null));
        assertEquals(200, ntrip_reason.status_code("ICY 200 OK"));
        assertTrue(ntrip_conn_mgr.try_older_version(null));
        assertTrue(ntrip_conn_mgr.try_older_version("HTTP/1.1 400 Bad Request\r\n"));
        assertFalse(ntrip_conn_mgr.try_older_version("HTTP/1.1 401 Unauthorized\r\n"));
        assertFalse(ntrip_conn_mgr.try_older_version("ICY 200 OK\r\n"));
    }

    // ---- corrections statistics

    @Test
    public void stats_count_bytes_rate_and_rtcm_types_across_split_reads() {
        final ntrip_stats s = new ntrip_stats();
        final byte[] all = cat(rtcm(1005, 19), rtcm(1077, 300), rtcm(1077, 280), ascii("junk\r\n"), rtcm(1230, 8), rtcm(4072, 30));
        final long t0 = 1_000_000_000_000L;
        ntrip_stats.up(s, t0);
        for (int i = 0, k = 0; i < all.length; k++) {
            final int n = Math.min(1 + k * 13 % 97, all.length - i);
            ntrip_stats.add(s, java.util.Arrays.copyOfRange(all, i, i + n), t0 + i * 1_000_000L);
            i += n;
        }
        final Map<String, Object> m = ntrip_stats.snapshot(s, t0 + 3_000_000_000L);
        assertEquals((long) all.length, m.get("bytes"));
        @SuppressWarnings("unchecked") final Map<String, Object> t = (Map<String, Object>) m.get("types");
        assertEquals(1L, t.get("1005"));
        assertEquals(2L, t.get("1077"));
        assertEquals(1L, t.get("1230"));
        assertEquals(1L, t.get("4072"));
        assertEquals(5L, m.get("frames"));
        assertEquals(6L, m.get("other_bytes"));
        assertEquals(3L, m.get("up_s"));
        assertEquals(Math.round(all.length / 5.0), m.get("rate_bps"));
        // 6 s later: nothing in the rate window
        assertEquals(0L, ntrip_stats.snapshot(s, t0 + 9_000_000_000L).get("rate_bps"));
        // a damaged frame (bad CRC) is not counted as its type
        final ntrip_stats d = new ntrip_stats();
        final byte[] bad = rtcm(1005, 19);
        bad[10] ^= 1;
        ntrip_stats.add(d, bad, t0);
        @SuppressWarnings("unchecked") final Map<String, Object> dt = (Map<String, Object>) ntrip_stats.snapshot(d, t0).get("types");
        assertTrue(dt.isEmpty());
        ntrip_stats.reset(s);
        assertEquals(0L, ntrip_stats.snapshot(s, t0).get("bytes"));
        assertNull(ntrip_stats.snapshot(s, t0).get("up_s"));
    }

    @Test
    public void stats_keep_a_bounded_number_of_types() {
        final ntrip_stats s = new ntrip_stats();
        for (int t = 1; t <= ntrip_stats.TYPES_MAX + 10; t++)
            ntrip_stats.add(s, rtcm(t, 4), 1);
        final Map<String, Object> m = ntrip_stats.snapshot(s, 1);
        assertEquals(ntrip_stats.TYPES_MAX, ((Map<?, ?>) m.get("types")).size());
        assertEquals(10L, m.get("types_dropped"));
        ntrip_stats.add(s, null, 1);
        ntrip_stats.add(s, new byte[0], 1);
    }

    // ---- through the service

    static final class send_link implements gnss_link {
        final List<byte[]> sent = new CopyOnWriteArrayList<>();

        public void connect() {
        }

        public boolean is_connected() {
            return true;
        }

        public boolean is_conn_state_watcher_alive() {
            return true;
        }

        public void add_send_buffer(byte[] b) {
            sent.add(b);
        }

        public void close() {
        }
    }

    static bluetooth_gnss_service svc() throws Exception {
        final bluetooth_gnss_service s = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        test_review_ux3.set(s, "m_wake_guard", new Object());
        test_review_ux3.set(s, "m_mock_lock", new Object());
        return s;
    }

    static boolean wait_for(java.util.function.BooleanSupplier c, long ms) throws InterruptedException {
        final long end = System.currentTimeMillis() + ms;
        while (!c.getAsBoolean()) {
            if (System.currentTimeMillis() > end)
                return false;
            Thread.sleep(20);
        }
        return true;
    }

    @Test
    public void status_of_a_service_built_without_its_constructor_is_empty_not_a_crash() throws Exception {
        final bluetooth_gnss_service s = svc();
        final Map<String, Object> m = s.ntrip_status();
        assertEquals(false, m.get("connected"));
        assertNull(m.get("reason"));
        s.ntrip_tick(System.nanoTime()); // no cfg: nothing
    }

    @Test
    public void typed_position_source_starts_without_receiver_gga_and_sends_its_gga() throws Exception {
        final byte[] f = cat(rtcm(1005, 19), rtcm(1077, 100));
        final ByteArrayOutputStream from_client = new ByteArrayOutputStream();
        try (caster ca = keep(caster.plain(false, (n, req, c, os) -> {
            os.write(ascii("ICY 200 OK\r\n\r\n"));
            os.write(f);
            os.flush();
            final InputStream is = c.getInputStream();
            c.setSoTimeout(5000);
            final byte[] b = new byte[200];
            int k = is.read(b);
            synchronized (from_client) {
                from_client.write(b, 0, Math.max(0, k));
                from_client.notifyAll();
            }
            Thread.sleep(3000);
        }))) {
            final bluetooth_gnss_service s = svc();
            final send_link link = new send_link();
            s.g_rfcomm_mgr = link;
            s.ntrip_session(args("127.0.0.1", ca.port(), "MYBASE01", ntrip_cfg.K_GGA_SRC, "fixed", ntrip_cfg.K_GGA_POS, "48.1173,11.5167", ntrip_cfg.K_GGA_EVERY, "1"));
            assertTrue(s.m_all_ntrip_params_specified);
            assertFalse("the receiver's GGA is not forwarded", s.m_send_gga_to_ntrip);
            s.ntrip_tick(System.nanoTime()); // the watch loop: starts the try
            assertTrue("connected", wait_for(s::is_ntrip_connected, 5000));
            s.ntrip_tick(System.nanoTime()); // sends the typed position
            synchronized (from_client) {
                if (from_client.size() == 0)
                    from_client.wait(5000);
            }
            final String gga = new String(from_client.toByteArray(), StandardCharsets.US_ASCII);
            assertTrue(gga, gga.startsWith("$GPGGA,") && gga.contains(",4807.03800,N,01131.00200,E,"));
            assertTrue(wait_for(() -> link.sent.stream().mapToInt(b -> b.length).sum() >= f.length, 5000));
            final Map<String, Object> m = s.ntrip_status();
            assertEquals(true, m.get("connected"));
            assertEquals((long) f.length, m.get("bytes"));
            assertEquals(1L, ((Map<?, ?>) m.get("types")).get("1077"));
            assertNotNull(m.get("up_s"));
            assertNull(m.get("reason"));
            s.close();
        }
        final String tr = text();
        for (String secret : new String[]{"4807.0", "48.1173", "01131", "MYBASE01", "hunter2"})
            assertFalse(secret + " in the trace:\n" + tr, trace_leak.holds(tr, secret));
        assertTrue(tr, tr.contains("GGA from the typed position sent to the caster"));
    }

    @Test
    public void a_refused_login_is_the_reason_the_screen_shows() throws Exception {
        try (caster ca = keep(caster.plain(false, (n, req, c, os) -> {
            os.write(ascii("ICY 401 Unauthorized\r\n\r\n"));
            os.flush();
        }))) {
            final bluetooth_gnss_service s = svc();
            s.g_rfcomm_mgr = new send_link();
            s.ntrip_session(args("127.0.0.1", ca.port(), "MP", ntrip_cfg.K_GGA, "false"));
            s.ntrip_tick(System.nanoTime());
            assertTrue(wait_for(() -> s.m_ntrip_reason != null, 5000));
            assertEquals("The caster refused the user name or password", s.ntrip_status().get("reason"));
            s.close();
            assertNull("a new session forgets it", s.ntrip_status().get("reason"));
        }
    }

    @Test
    public void receiver_gga_source_waits_for_gga_and_says_so() throws Exception {
        final bluetooth_gnss_service s = svc();
        s.g_rfcomm_mgr = new send_link();
        s.ntrip_session(args("127.0.0.1", 9, "MP"));
        s.ntrip_tick(System.nanoTime());
        assertNull("no try before the receiver's GGA", s.m_ntrip_conn_mgr);
        assertEquals(ntrip_reason.WAITING_GGA, s.ntrip_status().get("reason"));
    }
}
