package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/*
 * WP17: the NTRIP server / local caster (rtcm_cut, ntrip_server_rules pure; ntrip_server over
 * real loopback sockets against an in-process fake caster and real clients) and the UDP /
 * Bluetooth NMEA output (out_udp_bt_rules pure; out_udp_bt with a loopback DatagramSocket and a
 * fake Bluetooth listener), and the experimental gate (out_extra, rx_send).
 */
public class test_wp17_outputs {

    final List<String> trace = Collections.synchronizedList(new ArrayList<>());
    final List<Object> started = new ArrayList<>();

    // the list is written by every logging thread of the JVM: iterate it under its own lock
    String trace_text() {
        synchronized (trace) {
            return String.join("\n", trace);
        }
    }

    void watch_trace() {
        // outputs another test class left running in this JVM count their failures under the same
        // repeat keys: a line of this test would then be "again (N times)" or not written at all
        out_extra.stop_shared("test");
        nmea_out.stop_shared("test");
        Log.repeat_clear(); // counted lines of earlier tests in this JVM
        Log.logObserver = (d, level, tag, msg) -> trace.add(msg);
    }

    @After
    public void tidy() throws Exception {
        for (Object o : started) {
            if (o instanceof ntrip_server.state)
                ntrip_server.stop((ntrip_server.state) o, "test");
            if (o instanceof out_udp_bt.state)
                out_udp_bt.stop((out_udp_bt.state) o, "test");
        }
        out_extra.stop_shared("test");
        out_udp_bt.factory = bt_spp_server::open;
        Log.logObserver = null;
    }

    static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    static byte[] cat(byte[]... parts) {
        final ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] p : parts)
            b.write(p, 0, p.length);
        return b.toByteArray();
    }

    static String nmea(String body) {
        int x = 0;
        for (int i = 0; i < body.length(); i++)
            x ^= body.charAt(i);
        return String.format("$%s*%02X\r\n", body, x);
    }

    static void wait_for(String what, BooleanSupplier c, long ms) throws Exception {
        final long end = System.nanoTime() + ms * 1_000_000L;
        while (!c.getAsBoolean()) {
            if (System.nanoTime() > end)
                throw new AssertionError("timed out waiting for " + what);
            Thread.sleep(10);
        }
    }

    static int free_port() throws IOException {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    static String line(InputStream is) throws IOException {
        final ByteArrayOutputStream b = new ByteArrayOutputStream();
        while (true) {
            final int c = is.read();
            if (c < 0)
                return b.size() == 0 ? null : b.toString("ISO-8859-1");
            if (c == '\n')
                return b.toString("ISO-8859-1");
            if (c != '\r')
                b.write(c);
        }
    }

    static byte[] read_n(InputStream is, int n) throws IOException {
        final byte[] b = new byte[n];
        int got = 0;
        while (got < n) {
            final int r = is.read(b, got, n - got);
            if (r < 0)
                throw new IOException("ended after " + got);
            got += r;
        }
        return b;
    }

    static final byte[] F1005 = rtcm_cut.frame(1005, new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17});
    static final byte[] F1074 = rtcm_cut.frame(1074, new byte[60]);

    // ==== rtcm_cut ====

    @Test
    public void cut_takes_whole_frames_between_nmea_and_ubx() {
        final rtcm_cut.state s = new rtcm_cut.state();
        final List<byte[]> out = new ArrayList<>();
        final byte[] ubx = {(byte) 0xb5, 0x62, 0x01, 0x07, 0x00, 0x00, 0x08, 0x19};
        final byte[] in = cat(ascii(nmea("GPGGA,1")), F1005, ubx, F1074, ascii(nmea("GPRMC,2")));
        rtcm_cut.feed(s, in, in.length, out);
        assertEquals(2, out.size());
        assertArrayEquals(F1005, out.get(0));
        assertArrayEquals(F1074, out.get(1));
        assertEquals("1005,1074", rtcm_cut.types_text(s));
        assertEquals(1005, rtcm_cut.type_of(F1005));
        assertEquals(2, s.frames);
    }

    @Test
    public void cut_joins_a_frame_split_across_reads_byte_by_byte() {
        final rtcm_cut.state s = new rtcm_cut.state();
        final List<byte[]> out = new ArrayList<>();
        final byte[] in = cat(F1074, F1005);
        for (byte b : in)
            rtcm_cut.feed(s, new byte[]{b}, 1, out);
        assertEquals(2, out.size());
        assertArrayEquals(F1074, out.get(0));
    }

    @Test
    public void cut_refuses_a_bad_crc_and_finds_the_next_frame() {
        final rtcm_cut.state s = new rtcm_cut.state();
        final List<byte[]> out = new ArrayList<>();
        final byte[] bad = F1005.clone();
        bad[8] ^= 0x40;
        final byte[] in = cat(bad, F1074);
        rtcm_cut.feed(s, in, in.length, out);
        assertEquals(1, out.size());
        assertArrayEquals(F1074, out.get(0));
        assertTrue(s.bad >= 1);
    }

    @Test
    public void cut_skips_a_d3_with_reserved_bits_set_and_garbage() {
        final rtcm_cut.state s = new rtcm_cut.state();
        final List<byte[]> out = new ArrayList<>();
        final byte[] junk = new byte[3000];
        new java.util.Random(7).nextBytes(junk);
        for (int i = 0; i < junk.length; i++)
            if ((junk[i] & 0xff) == 0xd3)
                junk[i] = 0; // no accidental frame starts
        final byte[] in = cat(new byte[]{(byte) 0xd3, (byte) 0xfc, 0x10}, junk, F1005);
        rtcm_cut.feed(s, in, in.length, out);
        assertEquals(1, out.size());
        assertArrayEquals(F1005, out.get(0));
        assertEquals("none", rtcm_cut.types_text(new rtcm_cut.state()));
        assertEquals(-1, rtcm_cut.type_of(new byte[3]));
    }

    @Test
    public void cut_reset_drops_the_old_link_half_frame() {
        final rtcm_cut.state s = new rtcm_cut.state();
        final List<byte[]> out = new ArrayList<>();
        rtcm_cut.feed(s, F1074, 20, out);
        rtcm_cut.reset(s);
        rtcm_cut.feed(s, F1005, F1005.length, out);
        assertEquals(1, out.size());
        assertArrayEquals(F1005, out.get(0));
    }

    @Test
    public void cut_handles_the_largest_frame_and_counts_types_to_the_cap() {
        final rtcm_cut.state s = new rtcm_cut.state();
        final List<byte[]> out = new ArrayList<>();
        final byte[] big = rtcm_cut.frame(1230, new byte[rtcm_cut.PAYLOAD_MAX - 2]);
        assertEquals(rtcm_cut.FRAME_MAX, big.length);
        rtcm_cut.feed(s, big, big.length, out);
        assertEquals(1, out.size());
        for (int t = 1; t <= rtcm_cut.TYPES_MAX + 5; t++) {
            final byte[] f = rtcm_cut.frame(t, null);
            rtcm_cut.feed(s, f, f.length, out);
        }
        assertEquals(rtcm_cut.TYPES_MAX, s.types);
        assertTrue(s.other_types > 0);
    }

    // ==== ntrip_server_rules ====

    static Map<String, Object> srv_args(int version) {
        final Map<String, Object> a = new HashMap<>();
        a.put(ntrip_server_rules.ARG_ON, true);
        a.put(ntrip_server_rules.ARG_HOST, "caster.example");
        a.put(ntrip_server_rules.ARG_PORT, "2101");
        a.put(ntrip_server_rules.ARG_MOUNT, "MYBASE1");
        a.put(ntrip_server_rules.ARG_USER, "base-user");
        a.put(ntrip_server_rules.ARG_PASS, "s3cret");
        a.put(ntrip_server_rules.ARG_VERSION, String.valueOf(version));
        return a;
    }

    @Test
    public void request_v1_is_the_source_line_byte_exact() {
        final ntrip_server_rules.config c = ntrip_server_rules.from_args(srv_args(1));
        assertTrue(c.on);
        assertEquals("SOURCE s3cret /MYBASE1\r\nSource-Agent: NTRIP BluetoothGNSS/1.0\r\n\r\n",
                new String(ntrip_server_rules.request(c), StandardCharsets.ISO_8859_1));
    }

    @Test
    public void request_v2_is_a_chunked_post_byte_exact() {
        final ntrip_server_rules.config c = ntrip_server_rules.from_args(srv_args(2));
        assertTrue(c.on);
        // base64("base-user:s3cret")
        assertEquals("POST /MYBASE1 HTTP/1.1\r\nHost: caster.example:2101\r\nNtrip-Version: Ntrip/2.0\r\nUser-Agent: NTRIP BluetoothGNSS/1.0\r\n"
                        + "Authorization: Basic YmFzZS11c2VyOnMzY3JldA==\r\nConnection: close\r\nTransfer-Encoding: chunked\r\n\r\n",
                new String(ntrip_server_rules.request(c), StandardCharsets.ISO_8859_1));
        assertArrayEquals(ascii("3\r\nabc\r\n"), ntrip_server_rules.chunk(ascii("xabcx"), 1, 3));
        assertEquals("1a\r\n", new String(ntrip_server_rules.chunk(new byte[26], 0, 26), 0, 4, StandardCharsets.ISO_8859_1));
    }

    @Test
    public void from_args_refuses_unusable_fields() {
        final String[][] bad = {
                {ntrip_server_rules.ARG_HOST, ""}, {ntrip_server_rules.ARG_HOST, "http://x/y"},
                {ntrip_server_rules.ARG_PORT, "0x835"}, {ntrip_server_rules.ARG_PORT, "0"}, {ntrip_server_rules.ARG_PORT, "70000"},
                {ntrip_server_rules.ARG_MOUNT, ""}, {ntrip_server_rules.ARG_MOUNT, "a/b"}, {ntrip_server_rules.ARG_MOUNT, "a b"},
                {ntrip_server_rules.ARG_PASS, ""}, {ntrip_server_rules.ARG_PASS, "with blank"}, {ntrip_server_rules.ARG_PASS, "tab\t"},
                {ntrip_server_rules.ARG_ON, "false"}};
        for (String[] kv : bad) {
            final Map<String, Object> a = srv_args(1);
            a.put(kv[0], kv[1]);
            assertFalse(kv[0] + "=" + kv[1], ntrip_server_rules.from_args(a).on);
        }
        final Map<String, Object> v2 = srv_args(2);
        v2.put(ntrip_server_rules.ARG_PASS, "with blank");
        assertTrue("2.0 sends the password in Basic auth: a blank is fine", ntrip_server_rules.from_args(v2).on);
        v2.put(ntrip_server_rules.ARG_USER, "a:b");
        assertFalse("a colon in the user breaks Basic auth", ntrip_server_rules.from_args(v2).on);
        assertEquals("anything else than 1 is 2.0", 2, ntrip_server_rules.from_args(new HashMap<>()).version);
        assertFalse(ntrip_server_rules.from_args(new HashMap<>()).on);
    }

    @Test
    public void for_log_never_names_host_mount_user_or_password() {
        final ntrip_server_rules.config c = ntrip_server_rules.from_args(srv_args(2));
        final Map<String, Object> ca = new HashMap<>();
        ca.put(ntrip_server_rules.ARG_CASTER_ON, true);
        ca.put(ntrip_server_rules.ARG_CASTER_MOUNT, "SECRETMNT");
        final String log = ntrip_server_rules.for_log(c) + ntrip_server_rules.caster_for_log(ntrip_server_rules.caster_from_args(ca));
        for (String s : new String[]{"caster.example", "MYBASE1", "base-user", "s3cret", "SECRETMNT"})
            assertFalse(s + " in " + log, log.contains(s));
        assertTrue(log.contains("NTRIP 2.0"));
    }

    @Test
    public void answers_are_read_as_codes() {
        final Object[][] t = {
                {"OK", ntrip_server_rules.OK}, {"ICY 200 OK", ntrip_server_rules.OK}, {"HTTP/1.1 200 OK", ntrip_server_rules.OK},
                {"ERROR - Bad Password", ntrip_server_rules.BAD_PASSWORD}, {"HTTP/1.1 401 Unauthorized", ntrip_server_rules.BAD_PASSWORD},
                {"HTTP/1.1 403 Forbidden", ntrip_server_rules.BAD_PASSWORD}, {"ERROR - Mount Point Taken or Invalid", ntrip_server_rules.MOUNT_TAKEN},
                {"HTTP/1.1 409 Conflict", ntrip_server_rules.MOUNT_TAKEN}, {"HTTP/1.1 404 Not Found", ntrip_server_rules.NOT_FOUND},
                {"HTTP/1.1 500 x", ntrip_server_rules.REFUSED}, {"ERROR - other", ntrip_server_rules.REFUSED},
                {null, ntrip_server_rules.NO_ANSWER}, {"  ", ntrip_server_rules.NO_ANSWER}, {"SSH-2.0-OpenSSH", ntrip_server_rules.NOT_NTRIP},
                {"HTTP/1.1 2000 x", ntrip_server_rules.NOT_NTRIP}};
        for (Object[] r : t)
            assertEquals(String.valueOf(r[0]), r[1], ntrip_server_rules.answer((String) r[0]));
        assertEquals("the caster refused the password", ntrip_server_rules.reason_text(ntrip_server_rules.BAD_PASSWORD));
    }

    @Test
    public void retry_backs_off_to_a_minute() {
        assertEquals(5_000, ntrip_server_rules.retry_ms(0));
        assertEquals(5_000, ntrip_server_rules.retry_ms(1));
        assertEquals(10_000, ntrip_server_rules.retry_ms(2));
        assertEquals(40_000, ntrip_server_rules.retry_ms(4));
        assertEquals(60_000, ntrip_server_rules.retry_ms(5));
        assertEquals(60_000, ntrip_server_rules.retry_ms(1000));
    }

    @Test
    public void caster_requests_are_parsed() {
        ntrip_server_rules.request r = ntrip_server_rules.parse_request(Arrays.asList("GET /BTGNSS HTTP/1.0", "User-Agent: NTRIP x"));
        assertTrue(r.ok);
        assertFalse(r.v2);
        assertEquals("BTGNSS", r.mount);
        r = ntrip_server_rules.parse_request(Arrays.asList("GET /BTGNSS?x=1 HTTP/1.1", "ntrip-version: Ntrip/2.0"));
        assertTrue(r.v2);
        assertEquals("BTGNSS", r.mount);
        r = ntrip_server_rules.parse_request(Collections.singletonList("GET / HTTP/1.0"));
        assertTrue(r.ok && r.table);
        for (String bad : new String[]{"POST /X HTTP/1.1", "GET X HTTP/1.0", "GET /a/b HTTP/1.0", "GET /X SIP/2.0", "", "GET"})
            assertFalse(bad, ntrip_server_rules.parse_request(Collections.singletonList(bad)).ok);
        assertFalse(ntrip_server_rules.parse_request(Collections.emptyList()).ok);
        assertFalse(ntrip_server_rules.parse_request(null).ok);
    }

    @Test
    public void caster_answers_carry_no_position() {
        final String t = new String(ntrip_server_rules.answer_table(false, "BTGNSS", "1005,1074"), StandardCharsets.ISO_8859_1);
        assertTrue(t.startsWith("SOURCETABLE 200 OK\r\n"));
        assertTrue(t.contains("STR;BTGNSS;BTGNSS;RTCM 3;1005,1074;0;GNSS;none;;0.00;0.00;"));
        assertTrue(t.endsWith("ENDSOURCETABLE\r\n"));
        final int body = t.indexOf("\r\n\r\n") + 4;
        assertTrue(t.contains("Content-Length: " + (t.length() - body) + "\r\n"));
        final String t2 = new String(ntrip_server_rules.answer_table(true, "M", "none"), StandardCharsets.ISO_8859_1);
        assertTrue(t2.contains("Content-Type: gnss/sourcetable"));
        assertTrue(t2.contains("STR;M;M;RTCM 3;;"));
        assertTrue(new String(ntrip_server_rules.answer_stream(true), StandardCharsets.ISO_8859_1).contains("Transfer-Encoding: chunked"));
        assertTrue(new String(ntrip_server_rules.answer_stream(false), StandardCharsets.ISO_8859_1).startsWith("ICY 200 OK\r\n"));
    }

    // ==== ntrip_server against a fake caster ====

    interface caster_script {
        void run(Socket c, InputStream is, OutputStream os) throws Exception;
    }

    static final class fake_caster implements AutoCloseable {
        final ServerSocket ss;
        final List<String> request = Collections.synchronizedList(new ArrayList<>());
        final List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
        final Thread t;
        volatile int accepted;

        fake_caster(caster_script script) throws IOException {
            ss = new ServerSocket(0, 4, InetAddress.getLoopbackAddress());
            t = new Thread(() -> {
                while (!ss.isClosed()) {
                    try (Socket c = ss.accept()) {
                        accepted++;
                        c.setSoTimeout(10_000);
                        final InputStream is = c.getInputStream();
                        request.clear();
                        while (true) {
                            final String l = line(is);
                            if (l == null || l.isEmpty())
                                break;
                            request.add(l);
                        }
                        script.run(c, is, c.getOutputStream());
                    } catch (Throwable tr) {
                        if (!ss.isClosed())
                            errors.add(tr);
                    }
                }
            });
            t.setDaemon(true);
            t.start();
        }

        int port() {
            return ss.getLocalPort();
        }

        @Override
        public void close() throws IOException {
            ss.close();
        }
    }

    ntrip_server.state start_server(int version, int port, String pass) {
        final Map<String, Object> a = srv_args(version);
        a.put(ntrip_server_rules.ARG_HOST, "127.0.0.1");
        a.put(ntrip_server_rules.ARG_PORT, String.valueOf(port));
        a.put(ntrip_server_rules.ARG_PASS, pass);
        final ntrip_server.state s = ntrip_server.start(ntrip_server_rules.from_args(a), ntrip_server_rules.caster_from_args(new HashMap<>()));
        started.add(s);
        return s;
    }

    @Test
    public void v1_server_streams_the_receiver_frames_only() throws Exception {
        final ByteArrayOutputStream got = new ByteArrayOutputStream();
        final int want = F1005.length + F1074.length;
        try (fake_caster fc = new fake_caster((c, is, os) -> {
            os.write(ascii("ICY 200 OK\r\n"));
            os.flush();
            got.write(read_n(is, want));
        })) {
            final ntrip_server.state s = start_server(1, fc.port(), "s3cret");
            wait_for("sending", () -> "sending".equals(s.srv_state), 5000);
            assertEquals(Arrays.asList("SOURCE s3cret /MYBASE1", "Source-Agent: NTRIP BluetoothGNSS/1.0"), fc.request);
            final byte[] in = cat(ascii(nmea("GPGGA,1")), F1005, ascii(nmea("GPRMC,1")), F1074);
            ntrip_server.offer(s, in, in.length);
            wait_for("frames at the caster", () -> got.size() == want, 5000);
            assertArrayEquals(cat(F1005, F1074), got.toByteArray());
            wait_for("counts", () -> s.srv_frames.get() == 2, 2000);
            final Map<String, Object> st = ntrip_server.status(s);
            assertEquals("sending", st.get("server"));
            assertEquals(ntrip_server_rules.OK, st.get("server_answer"));
            assertEquals("1005,1074", st.get("rtcm_types"));
            assertTrue(fc.errors.isEmpty());
        }
    }

    @Test
    public void v2_server_sends_chunks_after_the_http_answer() throws Exception {
        final ByteArrayOutputStream got = new ByteArrayOutputStream();
        try (fake_caster fc = new fake_caster((c, is, os) -> {
            os.write(ascii("HTTP/1.1 200 OK\r\nNtrip-Version: Ntrip/2.0\r\nConnection: close\r\n\r\n"));
            os.flush();
            for (int i = 0; i < 2; i++) {
                final int n = Integer.parseInt(line(is), 16);
                got.write(read_n(is, n));
                assertEquals("", line(is));
            }
        })) {
            final ntrip_server.state s = start_server(2, fc.port(), "s3cret");
            wait_for("sending", () -> "sending".equals(s.srv_state), 5000);
            assertTrue(fc.request.get(0).startsWith("POST /MYBASE1 HTTP/1.1"));
            assertTrue(fc.request.contains("Authorization: Basic YmFzZS11c2VyOnMzY3JldA=="));
            assertTrue(fc.request.contains("Transfer-Encoding: chunked"));
            ntrip_server.offer(s, F1074, F1074.length);
            ntrip_server.offer(s, F1005, F1005.length);
            wait_for("chunks", () -> got.size() == F1074.length + F1005.length, 5000);
            assertArrayEquals(cat(F1074, F1005), got.toByteArray());
            assertTrue(fc.errors.toString(), fc.errors.isEmpty());
        }
    }

    @Test
    public void wrong_password_is_told_once_and_retried_without_secrets() throws Exception {
        watch_trace();
        try (fake_caster fc = new fake_caster((c, is, os) -> {
            os.write(ascii("ERROR - Bad Password\r\n"));
            os.flush();
        })) {
            final ntrip_server.state s = start_server(1, fc.port(), "wrongpass");
            wait_for("retrying", () -> "retrying".equals(s.srv_state), 5000);
            final Map<String, Object> st = ntrip_server.status(s);
            assertEquals(ntrip_server_rules.BAD_PASSWORD, st.get("server_answer"));
            assertEquals(1, st.get("server_fails"));
            assertEquals(5L, st.get("server_retry_s"));
            ntrip_server.offer(s, F1005, F1005.length);
            assertEquals("no frames queued while not sending", 0, s.q.size());
            ntrip_server.stop(s, "test");
            assertTrue("stop ends the retry wait", ntrip_server.await_end(s, 3000));
            final String all = trace_text();
            assertTrue(all, all.contains("ntrip server: bad_password, trying again in 5 s"));
            for (String secret : new String[]{"wrongpass", "MYBASE1", "127.0.0.1", "base-user"})
                assertFalse(secret + " in trace", all.contains(secret));
        }
    }

    @Test
    public void a_caster_that_refuses_the_connection_is_retried() throws Exception {
        watch_trace();
        final ntrip_server.state s = start_server(1, free_port(), "s3cret");
        wait_for("retrying", () -> "retrying".equals(s.srv_state), 12_000);
        assertEquals(1, s.fails);
        assertTrue(trace_text().contains("ntrip server: ConnectException, trying again in 5 s"));
        ntrip_server.stop(s, "test");
        assertTrue(ntrip_server.await_end(s, 3000));
    }

    @Test
    public void a_caster_that_closes_the_stream_is_noticed_while_idle() throws Exception {
        try (fake_caster fc = new fake_caster((c, is, os) -> {
            os.write(ascii("ICY 200 OK\r\n"));
            os.flush();
        })) {
            final ntrip_server.state s = start_server(1, fc.port(), "s3cret");
            wait_for("retrying after the close", () -> "retrying".equals(s.srv_state), 8000);
            assertEquals(1, s.fails);
        }
    }

    @Test
    public void a_stuck_caster_is_closed_by_the_reader_thread() throws Exception {
        final java.util.concurrent.CountDownLatch hold = new java.util.concurrent.CountDownLatch(1);
        try (fake_caster fc = new fake_caster((c, is, os) -> {
            os.write(ascii("ICY 200 OK\r\n"));
            os.flush();
            hold.await(); // takes nothing
        })) {
            final ntrip_server.state s = start_server(1, fc.port(), "s3cret");
            wait_for("sending", () -> "sending".equals(s.srv_state), 5000);
            final Socket so = s.sock;
            s.write_since_ns = System.nanoTime() - ntrip_server.STUCK_NS - 1;
            ntrip_server.offer(s, F1005, F1005.length);
            assertTrue("the stream's socket is closed", so.isClosed());
            assertEquals(0, s.write_since_ns);
            hold.countDown();
            wait_for("retrying", () -> s.fails >= 1, 5000);
        }
    }

    @Test
    public void the_server_queue_keeps_the_newest_frames() {
        final ntrip_server.state s = new ntrip_server.state(ntrip_server_rules.from_args(srv_args(1)),
                ntrip_server_rules.caster_from_args(new HashMap<>()));
        for (int i = 0; i < ntrip_server.QUEUE_FRAMES_MAX + 44; i++)
            ntrip_server.push_newest(s, rtcm_cut.frame(i + 1, null));
        assertEquals(ntrip_server.QUEUE_FRAMES_MAX, s.q.size());
        assertEquals(45, rtcm_cut.type_of(s.q.peek()));
        assertEquals(44L * 8, s.srv_dropped.get());
    }

    @Test
    public void stopped_server_takes_nothing_and_says_off() {
        final ntrip_server.state s = start_server(1, 1, "s3cret");
        ntrip_server.stop(s, "test");
        ntrip_server.stop(s, "twice is fine");
        ntrip_server.offer(s, F1005, F1005.length);
        assertEquals(0, s.cut.frames);
        assertEquals("off", ntrip_server.status(s).get("server"));
        assertEquals("off", ntrip_server.status(null).get("caster"));
        ntrip_server.offer(null, F1005, F1005.length);
    }

    // ==== the local caster ====

    ntrip_server.state start_caster(int port) throws Exception {
        final Map<String, Object> a = new HashMap<>();
        a.put(ntrip_server_rules.ARG_CASTER_ON, true);
        a.put(ntrip_server_rules.ARG_CASTER_PORT, String.valueOf(port));
        final ntrip_server.state s = ntrip_server.start(ntrip_server_rules.from_args(new HashMap<>()), ntrip_server_rules.caster_from_args(a));
        started.add(s);
        wait_for("listening", () -> "listening".equals(s.caster_state), 5000);
        return s;
    }

    static Socket client(int port, String request) throws IOException {
        final Socket c = new Socket(InetAddress.getLoopbackAddress(), port);
        c.setSoTimeout(5000);
        c.getOutputStream().write(ascii(request));
        c.getOutputStream().flush();
        return c;
    }

    static int free_caster_port() throws IOException {
        int p;
        do
            p = free_port();
        while (p < nmea_out_rules.PORT_MIN);
        return p;
    }

    @Test
    public void caster_serves_a_v1_client_and_reads_its_gga() throws Exception {
        final int port = free_caster_port();
        final ntrip_server.state s = start_caster(port);
        assertEquals("loopback only by default", InetAddress.getLoopbackAddress(), s.css.getInetAddress());
        try (Socket c = client(port, "GET /BTGNSS HTTP/1.0\r\nUser-Agent: NTRIP test\r\n\r\n")) {
            final InputStream is = c.getInputStream();
            assertEquals("ICY 200 OK", line(is));
            while (!line(is).isEmpty())
                ;
            wait_for("joined", () -> s.cg.sinks.size() == 1, 3000);
            c.getOutputStream().write(ascii(nmea("GPGGA,123519,4807.038,N")));
            final byte[] in = cat(ascii(nmea("GPRMC,1")), F1005, F1074);
            ntrip_server.offer(s, in, in.length);
            assertArrayEquals(cat(F1005, F1074), read_n(is, F1005.length + F1074.length));
            final Map<String, Object> st = ntrip_server.status(s);
            assertEquals(1, st.get("caster_clients"));
            assertEquals(1L, st.get("caster_served"));
        }
        wait_for("left", () -> s.cg.sinks.isEmpty(), 5000);
    }

    @Test
    public void caster_serves_a_v2_client_in_chunks() throws Exception {
        final int port = free_caster_port();
        final ntrip_server.state s = start_caster(port);
        try (Socket c = client(port, "GET /BTGNSS HTTP/1.1\r\nNtrip-Version: Ntrip/2.0\r\n\r\n")) {
            final InputStream is = c.getInputStream();
            assertEquals("HTTP/1.1 200 OK", line(is));
            boolean chunked = false;
            for (String h = line(is); !h.isEmpty(); h = line(is))
                chunked |= h.equals("Transfer-Encoding: chunked");
            assertTrue(chunked);
            wait_for("joined", () -> s.cg.sinks.size() == 1, 3000);
            ntrip_server.offer(s, F1005, F1005.length);
            assertEquals(Integer.toHexString(F1005.length), line(is));
            assertArrayEquals(F1005, read_n(is, F1005.length));
            assertEquals("", line(is));
        }
    }

    @Test
    public void caster_answers_the_sourcetable_bad_requests_and_other_mounts() throws Exception {
        final int port = free_caster_port();
        final ntrip_server.state s = start_caster(port);
        final byte[] f = F1074;
        ntrip_server.offer(s, f, f.length);
        try (Socket c = client(port, "GET / HTTP/1.0\r\n\r\n")) {
            final InputStream is = c.getInputStream();
            assertEquals("SOURCETABLE 200 OK", line(is));
            String l;
            boolean str = false;
            while ((l = line(is)) != null) {
                str |= l.startsWith("STR;BTGNSS;BTGNSS;RTCM 3;1074;");
                if (l.equals("ENDSOURCETABLE"))
                    break;
            }
            assertTrue(str);
        }
        try (Socket c = client(port, "GET /OTHER HTTP/1.0\r\n\r\n")) {
            assertEquals("SOURCETABLE 200 OK", line(c.getInputStream()));
        }
        try (Socket c = client(port, "HELLO\r\n\r\n")) {
            assertEquals("HTTP/1.1 400 Bad Request", line(c.getInputStream()));
        }
        assertTrue(s.cg.sinks.isEmpty());
    }

    @Test
    public void caster_refuses_the_ninth_client() throws Exception {
        final int port = free_caster_port();
        final ntrip_server.state s = start_caster(port);
        final List<Socket> cs = new ArrayList<>();
        try {
            for (int i = 0; i < out_sinks.CLIENTS_MAX; i++) {
                final Socket c = client(port, "GET /BTGNSS HTTP/1.0\r\n\r\n");
                cs.add(c);
                assertEquals("ICY 200 OK", line(c.getInputStream()));
            }
            wait_for("eight", () -> s.cg.sinks.size() == out_sinks.CLIENTS_MAX, 3000);
            try (Socket c = client(port, "GET /BTGNSS HTTP/1.0\r\n\r\n")) {
                assertEquals("HTTP/1.1 503 Service Unavailable", line(c.getInputStream()));
            }
            // counted on the handshake thread after its answer was written
            wait_for("the refusal counted", () -> s.cg.refused.get() == 1L, 3000);
        } finally {
            for (Socket c : cs)
                c.close();
        }
    }

    @Test
    public void a_slow_caster_client_is_dropped_others_keep_their_data() throws Exception {
        final int port = free_caster_port();
        final ntrip_server.state s = start_caster(port);
        try (Socket slow = client(port, "GET /BTGNSS HTTP/1.0\r\n\r\n"); Socket fast = client(port, "GET /BTGNSS HTTP/1.0\r\n\r\n")) {
            assertEquals("ICY 200 OK", line(slow.getInputStream()));
            final InputStream fis = fast.getInputStream();
            assertEquals("ICY 200 OK", line(fis));
            while (!line(fis).isEmpty())
                ;
            wait_for("two", () -> s.cg.sinks.size() == 2, 3000);
            final byte[] big = rtcm_cut.frame(1230, new byte[1000]);
            // the fast one drains in the background; the slow one reads nothing
            final Thread drain = new Thread(() -> {
                final byte[] b = new byte[65536];
                try {
                    while (fis.read(b) >= 0)
                        ;
                } catch (IOException e) {
                    // closed at the end
                }
            });
            drain.setDaemon(true);
            drain.start();
            // which sink is the slow one is known only once one stays full while the other drains:
            // stopping at "any sink full" stopped on the fast one when its reader fell behind for a moment
            // (owner's PC), the slow one never got a full mark and the sweep closed nothing
            out_sinks.sink slow_k = null;
            for (int round = 0; round < 4000 && slow_k == null; round++) {
                for (int i = 0; i < 50; i++)
                    ntrip_server.offer(s, big, big.length);
                Thread.sleep(2);
                out_sinks.sink full = null, drained = null;
                for (out_sinks.sink k : s.cg.sinks) {
                    if (k.full_since_ns != 0 && k.queued.get() + big.length > out_sinks.QUEUE_BYTES_MAX)
                        full = k;
                    else if (k.queued.get() < out_sinks.QUEUE_BYTES_MAX / 2)
                        drained = k;
                }
                if (full != null && drained != null)
                    slow_k = full;
            }
            assertNotNull("the slow client's queue filled", slow_k);
            assertTrue(s.cg.dropped.get() > 0);
            final out_sinks.sink slow_sink = slow_k;
            out_sinks.sink fast_k = null;
            for (out_sinks.sink k : s.cg.sinks)
                if (k != slow_sink)
                    fast_k = k;
            final out_sinks.sink fast_sink = fast_k;
            // the fast one catches up (however long that takes here); one more frame clears its "full" mark
            wait_for("the fast one drains", () -> fast_sink.queued.get() == 0, 10000);
            ntrip_server.offer(s, big, big.length); // too big for the slow one: it stays full
            assertEquals("the fast one took the frame", 0L, fast_sink.full_since_ns);
            assertTrue("the slow one is still full", slow_sink.full_since_ns != 0);
            out_sinks.sweep(s.cg, System.nanoTime() + ntrip_server.STUCK_NS + 1);
            wait_for("the slow one leaves", () -> s.cg.sinks.size() == 1, 5000);
            assertTrue("the one left is the fast one", s.cg.sinks.contains(fast_sink));
        }
    }

    @Test
    public void caster_port_in_use_is_retried_and_stop_ends_it() throws Exception {
        try (ServerSocket taken = new ServerSocket()) {
            taken.bind(new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            final int port = taken.getLocalPort();
            if (port < nmea_out_rules.PORT_MIN)
                return;
            final Map<String, Object> a = new HashMap<>();
            a.put(ntrip_server_rules.ARG_CASTER_ON, "true");
            a.put(ntrip_server_rules.ARG_CASTER_PORT, String.valueOf(port));
            final ntrip_server.state s = ntrip_server.start(ntrip_server_rules.from_args(new HashMap<>()), ntrip_server_rules.caster_from_args(a));
            started.add(s);
            wait_for("port in use", () -> "port in use".equals(s.caster_state), 5000);
            ntrip_server.stop(s, "test");
            assertTrue(ntrip_server.await_end(s, 3000));
        }
    }

    // ==== UDP / Bluetooth rules ====

    @Test
    public void udp_datagrams_cut_between_lines_only() {
        final String a = nmea("GPGGA,1"), b = nmea("GPRMC,2"), c = nmea("GPGSV,3");
        final byte[] in = ascii(a + b + c);
        List<byte[]> d = out_udp_bt_rules.datagrams(in, in.length, 1472);
        assertEquals(1, d.size());
        d = out_udp_bt_rules.datagrams(in, in.length, a.length() + b.length());
        assertEquals(2, d.size());
        assertEquals(a + b, new String(d.get(0), StandardCharsets.US_ASCII));
        assertEquals(c, new String(d.get(1), StandardCharsets.US_ASCII));
        d = out_udp_bt_rules.datagrams(in, in.length, 3);
        assertEquals("a line longer than the cap goes alone", 3, d.size());
        assertEquals(0, out_udp_bt_rules.datagrams(ascii("no line end"), 11, 100).size());
    }

    @Test
    public void udp_options_and_trace_text() {
        final Map<String, Object> a = new HashMap<>();
        assertFalse(out_udp_bt_rules.from_args(a).any());
        a.put(out_udp_bt_rules.ARG_UDP_ON, true);
        out_udp_bt_rules.config c = out_udp_bt_rules.from_args(a);
        assertTrue(c.udp);
        assertEquals("127.0.0.1", c.host);
        assertEquals(10110, c.port);
        a.put(out_udp_bt_rules.ARG_UDP_HOST, "192.168.7.255");
        a.put(out_udp_bt_rules.ARG_UDP_PORT, "0x2000");
        assertFalse(out_udp_bt_rules.from_args(a).udp);
        a.put(out_udp_bt_rules.ARG_UDP_PORT, "50000");
        c = out_udp_bt_rules.from_args(a);
        assertTrue(out_udp_bt_rules.for_log(c).contains("network broadcast"));
        assertFalse(out_udp_bt_rules.for_log(c).contains("192.168"));
        a.put(out_udp_bt_rules.ARG_UDP_HOST, "http://x/");
        assertFalse(out_udp_bt_rules.from_args(a).udp);
        a.put(out_udp_bt_rules.ARG_UDP_HOST, "mybox.lan");
        assertTrue(out_udp_bt_rules.for_log(out_udp_bt_rules.from_args(a)).contains("a host on the network"));
        assertFalse(out_udp_bt_rules.for_log(out_udp_bt_rules.from_args(a)).contains("mybox"));
        assertTrue(out_udp_bt_rules.loopback("localhost") && out_udp_bt_rules.loopback("127.0.0.2") && out_udp_bt_rules.loopback("::1"));
        assertFalse(out_udp_bt_rules.loopback("10.0.0.1"));
        assertTrue(out_udp_bt_rules.broadcast("255.255.255.255"));
        assertFalse(out_udp_bt_rules.broadcast("10.0.0.25"));
        a.put(nmea_out_rules.ARG_SENTENCES, "");
        assertFalse("no sentence chosen = off", out_udp_bt_rules.from_args(a).any());
    }

    // ==== UDP / Bluetooth shell ====

    out_udp_bt.state start_ub(Map<String, Object> a) {
        final out_udp_bt.state s = out_udp_bt.start(out_udp_bt_rules.from_args(a));
        started.add(s);
        return s;
    }

    @Test
    public void udp_sends_the_receiver_lines_of_the_chosen_kinds() throws Exception {
        try (DatagramSocket rx = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            rx.setSoTimeout(5000);
            final Map<String, Object> a = new HashMap<>();
            a.put(out_udp_bt_rules.ARG_UDP_ON, true);
            a.put(out_udp_bt_rules.ARG_UDP_PORT, String.valueOf(rx.getLocalPort()));
            a.put(nmea_out_rules.ARG_SENTENCES, "GGA,RMC");
            final out_udp_bt.state s = start_ub(a);
            wait_for("sending", () -> "sending".equals(s.udp_state), 5000);
            final String bad = "$GPGGA,9*00\r\n";
            final byte[] in = cat(ascii(nmea("GPGGA,1") + nmea("GPGSV,1") + bad), F1005, ascii(nmea("GPRMC,1")));
            out_udp_bt.offer(s, in, in.length);
            final DatagramPacket p = new DatagramPacket(new byte[2048], 2048);
            rx.receive(p);
            assertEquals(nmea("GPGGA,1") + nmea("GPRMC,1"), new String(p.getData(), 0, p.getLength(), StandardCharsets.US_ASCII));
            wait_for("counted", () -> s.udp_sent.get() == 1, 2000);
            final Map<String, Object> st = out_udp_bt.status(s);
            assertEquals("device", st.get("udp_where"));
            assertEquals("off", st.get("bt"));
        }
    }

    @Test
    public void udp_queue_is_bounded() {
        final Map<String, Object> a = new HashMap<>();
        a.put(out_udp_bt_rules.ARG_UDP_ON, true);
        final out_udp_bt.state s = new out_udp_bt.state(out_udp_bt_rules.from_args(a)); // no sender thread
        final byte[] l = ascii(nmea("GPGGA,1"));
        for (int i = 0; i < out_udp_bt.QUEUE_MAX + 10; i++)
            out_udp_bt.offer(s, l, l.length);
        assertEquals(out_udp_bt.QUEUE_MAX, s.q.size());
        assertEquals(10L * l.length, s.udp_dropped.get());
    }

    @Test
    public void udp_host_that_does_not_resolve_is_retried_without_its_name() throws Exception {
        watch_trace();
        final Map<String, Object> a = new HashMap<>();
        a.put(out_udp_bt_rules.ARG_UDP_ON, true);
        a.put(out_udp_bt_rules.ARG_UDP_HOST, "no-such-host.invalid");
        final out_udp_bt.state s = start_ub(a);
        wait_for("retrying", () -> "retrying".equals(s.udp_state), 15_000);
        final String all = trace_text();
        assertTrue(all, all.contains("output: udp could not send: UnknownHostException"));
        assertFalse(all.contains("no-such-host"));
        out_udp_bt.stop(s, "test");
        assertTrue(out_udp_bt.await_end(s, 3000));
    }

    // a Bluetooth listener over a loopback server socket: same blocking behaviour as RFCOMM
    static final class fake_bt implements out_udp_bt.bt_listener {
        final ServerSocket ss;

        fake_bt() throws IOException {
            ss = new ServerSocket(0, 16, InetAddress.getLoopbackAddress());
        }

        @Override
        public out_udp_bt.bt_client accept(int ms) throws IOException {
            ss.setSoTimeout(ms);
            try {
                final Socket c = ss.accept();
                return new out_udp_bt.bt_client(c.getInputStream(), c.getOutputStream(), c);
            } catch (SocketTimeoutException e) {
                return null;
            }
        }

        @Override
        public void close() throws IOException {
            ss.close();
        }
    }

    @Test
    public void bluetooth_clients_get_lines_and_the_ninth_is_refused() throws Exception {
        final fake_bt bt = new fake_bt();
        final List<String> names = new ArrayList<>();
        out_udp_bt.factory = name -> {
            names.add(name);
            return bt;
        };
        final Map<String, Object> a = new HashMap<>();
        a.put(out_udp_bt_rules.ARG_BT_ON, true);
        final out_udp_bt.state s = start_ub(a);
        wait_for("listening", () -> "listening".equals(s.bt_state), 5000);
        assertEquals(Collections.singletonList(out_udp_bt.SPP_NAME), names);
        final List<Socket> cs = new ArrayList<>();
        try {
            for (int i = 0; i < out_sinks.CLIENTS_MAX; i++) {
                final Socket c = new Socket(InetAddress.getLoopbackAddress(), bt.ss.getLocalPort());
                c.setSoTimeout(5000);
                cs.add(c);
            }
            wait_for("eight", () -> s.bg.sinks.size() == out_sinks.CLIENTS_MAX, 5000);
            cs.get(0).getOutputStream().write(ascii("$PSOMETHING from the device\r\n"));
            try (Socket ninth = new Socket(InetAddress.getLoopbackAddress(), bt.ss.getLocalPort())) {
                ninth.setSoTimeout(5000);
                assertEquals(-1, ninth.getInputStream().read());
            }
            assertEquals(1L, s.bg.refused.get());
            final byte[] in = ascii(nmea("GPGGA,1"));
            out_udp_bt.offer(s, in, in.length);
            for (Socket c : cs)
                assertArrayEquals(in, read_n(c.getInputStream(), in.length));
            final Map<String, Object> st = out_udp_bt.status(s);
            assertEquals(8, st.get("bt_clients"));
            assertEquals("off", st.get("udp"));
        } finally {
            for (Socket c : cs)
                c.close();
        }
        wait_for("all left", () -> s.bg.sinks.isEmpty(), 5000);
    }

    @Test
    public void bluetooth_listen_failure_is_retried_and_stop_ends_it() throws Exception {
        watch_trace();
        out_udp_bt.factory = name -> {
            throw new IOException("adapter off");
        };
        final Map<String, Object> a = new HashMap<>();
        a.put(out_udp_bt_rules.ARG_BT_ON, true);
        final out_udp_bt.state s = start_ub(a);
        // conditions, not times: generous bounds for a loaded machine
        wait_for("the line", () -> trace_text().contains("output: bluetooth server: IOException, trying again every 5 s"), 60_000);
        wait_for("retrying", () -> "retrying".equals(s.bt_state), 60_000);
        out_udp_bt.stop(s, "test");
        assertTrue("stop ends the retry wait", out_udp_bt.await_end(s, 30_000));
        assertEquals("off", s.bt_state);
    }

    // ==== the experimental gate ====

    static Map<String, Object> all_outputs(int caster_port) {
        final Map<String, Object> a = srv_args(1);
        a.put(ntrip_server_rules.ARG_HOST, "127.0.0.1");
        a.put(ntrip_server_rules.ARG_PORT, "1");
        a.put(ntrip_server_rules.ARG_CASTER_ON, true);
        a.put(ntrip_server_rules.ARG_CASTER_PORT, String.valueOf(caster_port));
        a.put(out_udp_bt_rules.ARG_UDP_ON, true);
        a.put(out_udp_bt_rules.ARG_BT_ON, true);
        return a;
    }

    @Test
    public void outputs_are_not_started_while_their_feature_is_off() throws Exception {
        watch_trace();
        out_udp_bt.factory = name -> new fake_bt();
        final int port = free_caster_port();
        out_extra.start_shared(all_outputs(port), id -> false, false);
        assertNull(out_extra.NS.get());
        assertNull(out_extra.UB.get());
        final Map<String, Object> st = out_extra.status();
        assertEquals("exp_off", st.get("server"));
        assertEquals("exp_off", st.get("caster"));
        assertEquals("exp_off", st.get("udp"));
        assertEquals("exp_off", st.get("bt"));
        new ServerSocket(port, 1, InetAddress.getLoopbackAddress()).close(); // the port was never taken
        final String all = trace_text();
        assertTrue(all.contains("experimental: ntrip_server is turned off - output not started"));
        assertTrue(all.contains("experimental: out_udp_bt is turned off - output not started"));
        out_extra.offer(F1005, F1005.length); // nothing to feed: no throw

        // one feature on, the other off
        out_extra.start_shared(all_outputs(port), id -> id.equals(out_extra.EXP_OUT_UDP_BT), false);
        assertNull(out_extra.NS.get());
        assertNotNull(out_extra.UB.get());
        assertEquals("exp_off", out_extra.status().get("caster"));
        assertFalse("exp_off".equals(out_extra.status().get("udp")));
    }

    @Test
    public void outputs_start_when_on_and_never_for_an_unmocked_demo() throws Exception {
        out_udp_bt.factory = name -> new fake_bt();
        final int port = free_caster_port();
        out_extra.start_shared(all_outputs(port), id -> true, true);
        assertNull(out_extra.NS.get());
        assertNull(out_extra.UB.get());
        out_extra.start_shared(all_outputs(port), id -> true, false);
        final ntrip_server.state ns = out_extra.NS.get();
        assertNotNull(ns);
        wait_for("caster", () -> "listening".equals(ns.caster_state), 5000);
        try (Socket c = client(port, "GET /BTGNSS HTTP/1.0\r\n\r\n")) {
            assertEquals("ICY 200 OK", line(c.getInputStream()));
            while (!line(c.getInputStream()).isEmpty())
                ;
            wait_for("joined", () -> ns.cg.sinks.size() == 1, 3000);
            out_extra.link_up();
            out_extra.offer(F1074, F1074.length);
            assertArrayEquals(F1074, read_n(c.getInputStream(), F1074.length));
        }
        out_extra.stop_shared("test");
        assertTrue(ntrip_server.await_end(ns, 3000));
        assertEquals("off", out_extra.status().get("caster"));
    }

    @Test
    public void rx_send_refuses_base_and_septentrio_commands_while_off() throws Exception {
        assertEquals(experimental.UBLOX_BASE, rx_tap.send_feature("ublox_base"));
        assertEquals(experimental.SEPTENTRIO, rx_tap.send_feature("septentrio"));
        assertNull(rx_tap.send_feature("preset"));
        assertNull(rx_tap.send_feature("file"));
        assertEquals("ublox_base", rx_tap.send_kind("ublox_base"));
        assertEquals("septentrio", rx_tap.send_kind("septentrio"));
        final test_experimental.svc_exp svc = test_experimental.svc();
        test_experimental.s_allowed = Collections.emptySet();
        assertEquals(rx_tap.EXP_OFF, svc.rx_send(ascii("sso, Stream1, USB1, PVTGeodetic, sec1\r\n"), "septentrio"));
        assertEquals(rx_tap.EXP_OFF, svc.rx_send(new byte[]{(byte) 0xb5, 0x62}, "ublox_base"));
        test_experimental.s_allowed = new java.util.HashSet<>(Arrays.asList("septentrio", "ublox_base"));
        assertFalse(rx_tap.EXP_OFF.equals(svc.rx_send(ascii("x"), "septentrio")));
        test_experimental.s_allowed = Collections.emptySet();
    }

    // the connect args line never carries the server's host, mountpoint, user or password, the
    // caster's mountpoint or the UDP target (a host on the person's network)
    @Test
    public void args_for_log_masks_the_server_and_udp_values() {
        final Map<String, Object> a = srv_args(2);
        a.put(ntrip_server_rules.ARG_CASTER_MOUNT, "HOMEMNT");
        a.put(out_udp_bt_rules.ARG_UDP_HOST, "192.168.7.42");
        a.put(out_udp_bt_rules.ARG_UDP_ON, true);
        final String line = bluetooth_gnss_service.args_for_log(a);
        for (String s : new String[]{"caster.example", "MYBASE1", "base-user", "s3cret", "HOMEMNT", "192.168.7.42"})
            assertFalse(s + " in " + line, line.contains(s));
        assertTrue(line, line.contains("2101"));
        assertTrue(line, line.contains(out_udp_bt_rules.ARG_UDP_ON + "=true"));
        a.put(ntrip_server_rules.ARG_HOST, "");
        assertTrue(bluetooth_gnss_service.args_for_log(a).contains(ntrip_server_rules.ARG_HOST + "=(empty)"));
    }

    static Map<String, Object> kv(Object... p) {
        final Map<String, Object> a = new HashMap<>();
        for (int i = 0; i < p.length; i += 2)
            a.put((String) p[i], p[i + 1]);
        return a;
    }

    // the same table as test/wp17_test.dart "idle line: outputs a session would start"
    @Test
    public void wanted_counts_each_output_only_with_its_switch_on() {
        final out_extra.exp_check all = id -> true, none = id -> false;
        final Object[][] cases = {
            // args, udp/bt NMEA, server/caster RTCM (both switches on)
            {kv(), false, false},
            {kv("udp_out_on", true), true, false},
            {kv("udp_out_on", true, "udp_out_port", "80"), false, false},
            {kv("udp_out_on", true, "udp_out_host", "http://x/"), false, false},
            {kv("bt_out_on", true), true, false},
            {kv("bt_out_on", true, "nmea_out_sentences", ""), false, false},
            {kv("caster_on", true), false, true},
            {kv("caster_on", true, "caster_port", "0x835"), false, false},
            {kv("ntrip_srv_on", true), false, false},
            {kv("ntrip_srv_on", true, "ntrip_srv_host", "caster.example", "ntrip_srv_mount", "M1", "ntrip_srv_pass", "p", "ntrip_srv_user", "u"), false, true},
            {kv("ntrip_srv_on", true, "ntrip_srv_host", "caster.example", "ntrip_srv_mount", "M1", "ntrip_srv_pass", "p", "ntrip_srv_user", "a:b"), false, false},
            {kv("ntrip_srv_on", true, "ntrip_srv_host", "caster.example", "ntrip_srv_mount", "M1", "ntrip_srv_pass", "p q", "ntrip_srv_version", "1"), false, false},
        };
        for (Object[] c : cases) {
            @SuppressWarnings("unchecked") final Map<String, Object> a = (Map<String, Object>) c[0];
            final boolean[] w = out_extra.wanted(a, all, false);
            assertEquals(a.toString(), c[1], w[0]);
            assertEquals(a.toString(), c[2], w[1]);
            final boolean[] off = out_extra.wanted(a, none, false);
            assertFalse(a.toString(), off[0] || off[1]);
            final boolean[] demo = out_extra.wanted(a, all, true);
            assertFalse(a.toString(), demo[0] || demo[1]);
        }
        // one switch on: only its outputs count
        final Map<String, Object> both = kv("udp_out_on", true, "caster_on", true);
        assertArrayEquals(new boolean[] {true, false}, out_extra.wanted(both, id -> id.equals(out_extra.EXP_OUT_UDP_BT), false));
        assertArrayEquals(new boolean[] {false, true}, out_extra.wanted(both, id -> id.equals(out_extra.EXP_NTRIP_SERVER), false));
    }
}
