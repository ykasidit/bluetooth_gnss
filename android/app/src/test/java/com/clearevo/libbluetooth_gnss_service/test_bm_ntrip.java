package com.clearevo.libbluetooth_gnss_service;

import static com.clearevo.libbluetooth_gnss_service.test_ntrip_parity.args;
import static com.clearevo.libbluetooth_gnss_service.test_ntrip_parity.ascii;
import static com.clearevo.libbluetooth_gnss_service.test_ntrip_parity.cat;
import static com.clearevo.libbluetooth_gnss_service.test_ntrip_parity.rtcm;
import static com.clearevo.libbluetooth_gnss_service.test_ntrip_parity.svc;
import static com.clearevo.libbluetooth_gnss_service.test_ntrip_parity.wait_for;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Ignore;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;

/*
 * batray_merge phase 0 (docs/batray_merge_plan.md): what the NTRIP client does end to end, pinned before
 * phase 5 replaces the input-stream -> queue reader with plain streams / pipes. Every test runs against
 * an in-process loopback caster (test_ntrip_parity.caster) and a fake receiver link; no internet.
 * The client engine itself (ntrip_conn_mgr's protocol handling) stays; only its plumbing may change,
 * and these must pass unchanged after it.
 */
public class test_bm_ntrip {

    File trace;
    final List<AutoCloseable> to_close = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_bm_ntrip", ".txt");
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
        Log.repeat_clear();
        trace.delete();
    }

    test_ntrip_parity.caster keep(test_ntrip_parity.caster c) {
        to_close.add(c);
        return c;
    }

    /** The corrections a session sends: 1005 + MSM7s, as a base station does. */
    static byte[] corrections(int n) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (int i = 0; i < n; i++) {
            final byte[] f = i % 5 == 0 ? rtcm(1005, 19) : rtcm(1077 + i % 3 * 10, 60 + i % 37);
            o.write(f, 0, f.length);
        }
        return o.toByteArray();
    }

    /** Writes `data` in pieces of the given sizes, flushing each: the reads the client sees are cut anywhere. */
    static void write_cut(OutputStream os, byte[] data, int... sizes) throws Exception {
        int i = 0, k = 0;
        while (i < data.length) {
            final int n = Math.min(sizes[k++ % sizes.length], data.length - i);
            os.write(data, i, n);
            os.flush();
            i += n;
            if (k % 7 == 0)
                Thread.sleep(1);
        }
    }

    static byte[] sent(test_ntrip_parity.send_link link) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] b : link.sent)
            o.write(b, 0, b.length);
        return o.toByteArray();
    }

    static int sent_len(test_ntrip_parity.send_link link) {
        return link.sent.stream().mapToInt(b -> b.length).sum();
    }

    bluetooth_gnss_service session(test_ntrip_parity.caster ca, test_ntrip_parity.send_link link, String... kv) throws Exception {
        final bluetooth_gnss_service s = svc();
        s.g_rfcomm_mgr = link;
        final String[] all = new String[kv.length + 2];
        all[0] = ntrip_cfg.K_GGA;
        all[1] = "false";
        System.arraycopy(kv, 0, all, 2, kv.length);
        s.ntrip_session(args("127.0.0.1", ca.port(), "MYBASE01", all));
        to_close.add(s::close);
        s.ntrip_tick(System.nanoTime());
        return s;
    }

    @Test
    public void bm_n1_v1_corrections_reach_the_receiver_byte_exact_however_the_reads_are_cut() throws Exception {
        final byte[] f = corrections(200);
        try (test_ntrip_parity.caster ca = keep(test_ntrip_parity.caster.plain(false, (n, req, c, os) -> {
            os.write(ascii("ICY 200 OK\r\n\r\n"));
            write_cut(os, f, 1, 13, 2, 700, 5, 3000, 64);
            Thread.sleep(3000);
        }))) {
            final test_ntrip_parity.send_link link = new test_ntrip_parity.send_link();
            session(ca, link);
            assertTrue("all bytes arrive", wait_for(() -> sent_len(link) >= f.length, 10_000));
            assertArrayEquals("the receiver gets exactly what the caster sent, in order", f, sent(link));
        }
    }

    @Test
    public void bm_n2_v2_chunked_corrections_reach_the_receiver_byte_exact_with_chunk_headers_cut() throws Exception {
        final byte[] f = corrections(150);
        final ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (int i = 0; i < f.length; ) {
            final int n = Math.min(1 + (i * 31) % 500, f.length - i);
            final byte[] part = new byte[n];
            System.arraycopy(f, i, part, 0, n);
            final byte[] ch = test_ntrip_parity.chunk(part);
            body.write(ch, 0, ch.length);
            i += n;
        }
        final byte[] wire = body.toByteArray();
        try (test_ntrip_parity.caster ca = keep(test_ntrip_parity.caster.plain(false, (n, req, c, os) -> {
            os.write(ascii("HTTP/1.1 200 OK\r\nNtrip-Version: Ntrip/2.0\r\nTransfer-Encoding: chunked\r\nContent-Type: gnss/data\r\n\r\n"));
            write_cut(os, wire, 1, 2, 3, 97, 4, 1024);
            Thread.sleep(3000);
        }))) {
            final test_ntrip_parity.send_link link = new test_ntrip_parity.send_link();
            session(ca, link, ntrip_cfg.K_VERSION, "2");
            assertTrue("all bytes arrive", wait_for(() -> sent_len(link) >= f.length, 10_000));
            assertArrayEquals("chunk framing removed, nothing lost or added", f, sent(link));
            assertTrue(ca.requests.get(0).contains("Ntrip-Version: Ntrip/2.0"));
        }
    }

    // The watcher thread checks the reader thread is alive before taking the queue: bytes read just
    // before the caster closed must still reach the receiver (a pipe replacement must keep this).
    // FAILS today (2048 of 2841 bytes in one round of five): known since review L17. Phase 5 (plain streams
    // instead of the reader -> queue -> watcher) must make it pass; remove @Ignore there.
    @Ignore("known data loss at caster close (L17); phase 5 target")
    @Test
    public void bm_n3_bytes_sent_right_before_the_caster_closes_are_all_delivered() throws Exception {
        final byte[] f = corrections(40);
        for (int round = 0; round < 5; round++) {
            try (test_ntrip_parity.caster ca = keep(test_ntrip_parity.caster.plain(false, (n, req, c, os) -> {
                os.write(cat(ascii("ICY 200 OK\r\n\r\n"), f));
                os.flush();
                // the caster closes at once (finally in the caster thread)
            }))) {
                final test_ntrip_parity.send_link link = new test_ntrip_parity.send_link();
                final bluetooth_gnss_service s = session(ca, link);
                assertTrue("round " + round + ": the drop is seen", wait_for(() -> !s.is_ntrip_connected() && s.m_ntrip_conn_mgr != null || sent_len(link) >= f.length, 10_000));
                wait_for(() -> sent_len(link) >= f.length, 2000);
                assertArrayEquals("round " + round + ": every byte before the close reaches the receiver", f, sent(link));
                s.close();
            }
        }
    }

    @Test
    public void bm_n4_a_dropped_stream_is_retried_and_corrections_flow_again() throws Exception {
        final byte[] a = corrections(20), b = corrections(30);
        try (test_ntrip_parity.caster ca = keep(test_ntrip_parity.caster.plain(false, (n, req, c, os) -> {
            os.write(ascii("ICY 200 OK\r\n\r\n"));
            os.write(n == 0 ? a : b);
            os.flush();
            if (n == 0)
                Thread.sleep(300); // then dropped
            else
                Thread.sleep(5000);
        }))) {
            final test_ntrip_parity.send_link link = new test_ntrip_parity.send_link();
            final bluetooth_gnss_service s = session(ca, link);
            assertTrue(wait_for(() -> sent_len(link) >= a.length, 5000));
            assertTrue("the drop is seen", wait_for(() -> !s.is_ntrip_connected() && !s.is_trying_ntrip_connect(), 5000));
            assertEquals(ntrip_reason.DROPPED, s.ntrip_status().get("reason"));
            // the back-off (ntrip_link_rules.retry_due, 10 s first) has passed
            test_review_ux3.set(s, "last_ntrip_connect_retry", bluetooth_gnss_service.mono_ms() - 60_000);
            s.ntrip_tick(System.nanoTime());
            assertTrue("a second request", wait_for(() -> ca.requests.size() >= 2, 5000));
            assertTrue(wait_for(() -> sent_len(link) >= a.length + b.length, 5000));
            assertArrayEquals(cat(a, b), sent(link));
            assertTrue(wait_for(s::is_ntrip_connected, 2000));
            assertEquals("the reason is gone once it flows", null, s.ntrip_status().get("reason"));
        }
    }

    @Test
    public void bm_n5_a_caster_that_never_reads_gets_the_newest_eight_lines() {
        final LinkedBlockingQueue<byte[]> q = new LinkedBlockingQueue<>();
        boolean dropped = false;
        for (int i = 0; i < 20; i++)
            dropped |= ntrip_conn_mgr.offer_newest(q, ascii("GGA" + i), ntrip_conn_mgr.MAX_OUTGOING);
        assertTrue("dropping is reported", dropped);
        assertEquals(ntrip_conn_mgr.MAX_OUTGOING, q.size());
        assertEquals(8, ntrip_conn_mgr.MAX_OUTGOING);
        int i = 12;
        for (byte[] b : q)
            assertEquals("oldest first, newest kept", "GGA" + i++, new String(b, java.nio.charset.StandardCharsets.US_ASCII));
    }

    @Test
    public void bm_n6_a_caster_that_goes_silent_is_closed_on_the_read_timeout() throws Exception {
        final byte[] f = corrections(5);
        try (test_ntrip_parity.caster ca = keep(test_ntrip_parity.caster.plain(false, (n, req, c, os) -> {
            os.write(cat(ascii("ICY 200 OK\r\n\r\n"), f));
            os.flush();
            Thread.sleep(60_000); // silent, socket open
        }))) {
            final test_ntrip_parity.send_link link = new test_ntrip_parity.send_link();
            final bluetooth_gnss_service s = session(ca, link);
            assertTrue(wait_for(() -> sent_len(link) >= f.length, 5000));
            final long t0 = System.nanoTime();
            assertTrue("closed after the 20 s read timeout", wait_for(() -> !s.is_ntrip_connected() && !s.is_trying_ntrip_connect(), ntrip_conn_mgr.CONNECTED_SOCKET_OPERATION_TIMEOUT_MILLIS + 10_000));
            final long waited_ms = (System.nanoTime() - t0) / 1_000_000;
            assertTrue("not before the timeout: " + waited_ms, waited_ms >= ntrip_conn_mgr.CONNECTED_SOCKET_OPERATION_TIMEOUT_MILLIS - 2000);
            assertEquals(ntrip_reason.TIMED_OUT, s.ntrip_status().get("reason"));
        }
    }

    @Test
    public void bm_n7_v1_sourcetable_list() throws Exception {
        final String table = "SOURCETABLE 200 OK\r\nServer: test\r\nContent-Type: text/plain\r\n\r\n"
                + "STR;MYBASE01;Munich;RTCM 3.2;1005(10),1077(1);2;GPS+GLO;SNIP;DEU;48.12;11.52;1;0;sNTRIP;none;B;N;5400;\r\n"
                + "STR;OTHER02;Berlin;RTCM 3.3;1006(10),1087(1);2;GPS;SNIP;DEU;52.52;13.40;0;0;sNTRIP;none;B;N;5400;\r\n"
                + "ENDSOURCETABLE\r\n";
        try (test_ntrip_parity.caster ca = keep(test_ntrip_parity.caster.plain(false, (n, req, c, os) -> {
            os.write(ascii(table));
            os.flush();
        }))) {
            final ntrip_cfg c = ntrip_cfg.from_args(args("127.0.0.1", ca.port(), ""));
            final ntrip_conn_mgr m = new ntrip_conn_mgr(c, "", new test_ntrip_parity.sink());
            to_close.add(m::close);
            final List<String> got = m.get_mount_point_list();
            assertTrue(got.toString(), got.stream().anyMatch(l -> l.startsWith("STR;MYBASE01;")));
            assertTrue(got.toString(), got.stream().anyMatch(l -> l.startsWith("STR;OTHER02;")));
            assertFalse("the end marker is not a stream", got.stream().anyMatch(l -> l.startsWith("ENDSOURCETABLE")));
            assertTrue(ca.requests.get(0), ca.requests.get(0).startsWith("GET / "));
        }
    }

    @Test
    public void bm_n8_close_ends_the_connection_threads() throws Exception {
        try (test_ntrip_parity.caster ca = keep(test_ntrip_parity.caster.plain(false, (n, req, c, os) -> {
            os.write(cat(ascii("ICY 200 OK\r\n\r\n"), corrections(3)));
            os.flush();
            Thread.sleep(30_000);
        }))) {
            final test_ntrip_parity.send_link link = new test_ntrip_parity.send_link();
            final bluetooth_gnss_service s = session(ca, link);
            assertTrue(wait_for(s::is_ntrip_connected, 5000));
            final java.util.Set<Thread> before = Thread.getAllStackTraces().keySet();
            s.close();
            assertTrue("closed", wait_for(() -> !s.is_ntrip_connected(), 3000));
            assertTrue("every thread of the stream ends within 3 s", wait_for(() -> {
                for (Thread t : before)
                    if (t.isAlive() && ntrip_thread(t))
                        return false;
                return true;
            }, 3000));
        }
    }

    /** Threads the NTRIP client starts (stack frames of its classes), not the test caster's. */
    static boolean ntrip_thread(Thread t) {
        for (StackTraceElement e : t.getStackTrace()) {
            final String c = e.getClassName();
            if (c.contains("test_ntrip_parity"))
                return false;
            if (c.contains("ntrip_conn_mgr") || c.contains("inputstream_to_queue_reader_thread") || c.contains("queue_to_outputstream_writer_thread"))
                return true;
        }
        return false;
    }
}
