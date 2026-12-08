package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/*
 * Trace review round L18 (Dec 2026, on 136b0f1). Priority 1: ntrip_conn_mgr.skip_http_header
 * (L17), through the real ntrip_conn_mgr, its reader and watcher threads and the scripted
 * loopback caster of test_review_log17.
 *
 * l18_j1: FAILS - an HTTP-form answer that carries the caster's SOURCETABLE ("HTTP/1.1 200 OK",
 *         "Content-Type: gnss/sourcetable": how an NTRIP 2 caster answers an unknown or offline
 *         mountpoint) is taken for a correction stream: the table's text is handed on as RTCM.
 * l18_j2: FAILS - an HTTP-form answer whose lines end in LF only never becomes a stream.
 * l18_checked_*: pass - verified in this round and pinned.
 */
public class test_review_log18 {

    File trace;
    final List<AutoCloseable> to_close = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l18", ".txt");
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
        trace.delete();
    }

    String text() throws Exception {
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    static byte[] ascii(String s) {
        return test_review_log17.ascii(s);
    }

    test_review_log17.caster caster(test_review_log17.script s) throws Exception {
        final test_review_log17.caster ca = new test_review_log17.caster(s);
        to_close.add(0, ca);
        return ca;
    }

    void hold() throws Exception {
        ((test_review_log17.caster) to_close.get(to_close.size() - 1 - mgrs)).hold();
    }

    int mgrs = 0;

    ntrip_conn_mgr mgr(test_review_log17.caster ca, test_review_log17.sink sk) throws Exception {
        final ntrip_conn_mgr m = new ntrip_conn_mgr("127.0.0.1", ca.port(), "MYBASE01", "user", "pw", sk);
        to_close.add(m::close);
        mgrs++;
        return m;
    }

    static final String HTTP_HEAD = "HTTP/1.1 200 OK\r\nNtrip-Version: Ntrip/2.0\r\nServer: NTRIP Caster 2.0.45/2.0\r\nContent-Type: gnss/data\r\nConnection: close\r\n\r\n";

    // connect() on its own thread: returns the exception (or null), or fails if it is still inside after ms
    static Throwable connect_within(ntrip_conn_mgr m, long ms) throws Exception {
        final AtomicReference<Throwable> err = new AtomicReference<>();
        final Thread t = new Thread(() -> {
            try {
                m.connect();
            } catch (Throwable e) {
                err.set(e);
            }
        }, "l18_connect");
        t.setDaemon(true);
        t.start();
        t.join(ms);
        assertFalse("connect() still running after " + ms + " ms", t.isAlive());
        return err.get();
    }

    // ---- findings ----

    // L18-J1. The person's mountpoint is not on the caster (a typo, the base is offline). A
    // caster that answers in the HTTP form (the one L17 added) sends its sourcetable with
    // "HTTP/1.1 200 OK" + "Content-Type: gnss/sourcetable" (RTCM 10410.1 NTRIP 2: the answer
    // to an unknown mountpoint). The ICY form of this is caught ("SOURCETABLE 200 OK" ->
    // "mountpoint not available on this caster"); the HTTP form is not: skip_http_header() reads
    // past Content-Type without looking at it, the reader starts, and the table's text (STR;...
    // rows) is delivered to on_read() - the service writes it to the receiver as RTCM, counts it
    // as reads, and the trace then says the caster dropped the stream, never that the
    // mountpoint is not there.
    @Test
    public void l18_j1_http_sourcetable_answer_is_streamed_as_corrections() throws Exception {
        final String table = "STR;OTHER1;Somewhere;RTCM 3.2;1005(10),1077(1);2;GPS+GLO;NET;XXX;10.00;20.00;0;0;RCV;none;B;N;9600;\r\n"
                + "STR;OTHER2;Elsewhere;RTCM 3.2;1005(10),1077(1);2;GPS+GLO;NET;XXX;11.00;21.00;0;0;RCV;none;B;N;9600;\r\n"
                + "ENDSOURCETABLE\r\n";
        final test_review_log17.caster ca = caster((c, os) -> {
            os.write(ascii("HTTP/1.1 200 OK\r\nServer: NTRIP Caster 2.0.45/2.0\r\nNtrip-Version: Ntrip/2.0\r\nContent-Type: gnss/sourcetable\r\nContent-Length: "
                    + table.length() + "\r\nConnection: close\r\n\r\n" + table));
            os.flush();
            Thread.sleep(400); // then closes, as a caster does after its table
        });
        final test_review_log17.sink sk = new test_review_log17.sink();
        final ntrip_conn_mgr m = mgr(ca, sk);
        final Throwable e = connect_within(m, 5000);
        final byte[] got = sk.await(table.length(), 1000);
        m.close();
        final String head = new String(got, 0, Math.min(got.length, 30), StandardCharsets.ISO_8859_1);
        assertEquals("sourcetable bytes handed on as correction data (the 'stream' starts with [" + head + "...])", 0, got.length);
        assertNotNull("connect() must refuse a sourcetable answer, as it does for 'SOURCETABLE 200 OK'", e);
        assertTrue("the refusal names the reason: " + e, String.valueOf(e.getMessage()).contains("mountpoint not available"));
    }

    // L18-J2. An HTTP-form answer whose lines end in LF only (RFC 7230 3.5 lets a recipient take
    // a bare LF as the line end; no real caster doing it was found in this round - stated).
    // bytes_readline() knows only CRLF: the status "line" runs on into the RTCM until a CR LF
    // pair happens to occur in the binary or 2048 bytes passed, so the try fails ("failed to
    // read http response header") or eats the stream's start. The same holds for "ICY 200 OK\n"
    // (older than L17).
    @Test
    public void l18_j2_lf_only_http_answer_never_becomes_a_stream() throws Exception {
        final byte[] rtcm = no_crlf(test_review_log17.frames(60, 90));
        final test_review_log17.caster ca = caster((c, os) -> {
            os.write(test_review_log17.cat(ascii("HTTP/1.1 200 OK\nServer: x\nContent-Type: gnss/data\n\n"), rtcm));
            os.flush();
            hold();
        });
        final test_review_log17.sink sk = new test_review_log17.sink();
        final ntrip_conn_mgr m = mgr(ca, sk);
        final Throwable e = connect_within(m, 25000);
        final byte[] got = sk.await(rtcm.length, 1000);
        m.close();
        assertEquals("connect() failed: " + e, null, e);
        assertArrayEquals("the RTCM after an LF-only header", rtcm, got);
    }

    // the L17 frames carry CR LF pairs on purpose; here none, so the outcome does not hang on one
    static byte[] no_crlf(byte[] b) {
        final byte[] o = b.clone();
        for (int i = 1; i < o.length; i++)
            if (o[i - 1] == '\r' && o[i] == '\n' && o[i - 1] != (byte) 0xD3)
                o[i] = 'x';
        return o;
    }

    // ---- checked: skip_http_header ----

    void expect_exact(byte[] want, test_review_log17.script s, long ms) throws Exception {
        final test_review_log17.caster ca = caster(s);
        final test_review_log17.sink sk = new test_review_log17.sink();
        final ntrip_conn_mgr m = mgr(ca, sk);
        final Throwable e = connect_within(m, ms);
        assertEquals("connect() failed", null, e);
        sk.await(want.length, ms);
        Thread.sleep(300); // nothing more may follow
        final byte[] all = sk.bytes();
        m.close();
        assertEquals("bytes delivered", want.length, all.length);
        assertArrayEquals("the delivered stream is the RTCM the caster sent, in order", want, all);
    }

    // Checked: the HTTP header split across reads at every byte (each its own TCP segment, 2 ms
    // apart), the RTCM in the same segment as the header's last LF: nothing of the header is
    // delivered, nothing of the RTCM is lost.
    @Test
    public void l18_checked_http_header_split_at_every_byte() throws Exception {
        final byte[] rtcm = test_review_log17.frames(6, 70);
        final byte[] head = ascii(HTTP_HEAD);
        expect_exact(rtcm, (c, os) -> {
            for (int i = 0; i < head.length - 1; i++) {
                os.write(head[i]);
                os.flush();
                Thread.sleep(2);
            }
            os.write(test_review_log17.cat(new byte[] { head[head.length - 1] }, rtcm));
            os.flush();
            hold();
        }, 8000);
    }

    // Checked: the header and 200 KB of RTCM in ONE write (the buffered stream holds RTCM bytes
    // while the header is read byte by byte): complete, in order.
    @Test
    public void l18_checked_http_header_and_burst_in_one_write() throws Exception {
        final byte[] rtcm = test_review_log17.frames(200, 1017);
        expect_exact(rtcm, (c, os) -> {
            os.write(test_review_log17.cat(ascii(HTTP_HEAD), rtcm));
            os.flush();
            hold();
        }, 10000);
    }

    // Checked: "ICY 200 OK" is unchanged by L17 - also when the bytes behind it look like header
    // lines (an ICY caster's data is never searched for a blank line).
    @Test
    public void l18_checked_icy_path_is_unchanged() throws Exception {
        final byte[] rtcm = test_review_log17.cat(test_review_log17.frames(3, 40), ascii("Transfer-Encoding: chunked\r\n\r\n"), test_review_log17.frames(2, 30));
        expect_exact(rtcm, (c, os) -> {
            os.write(test_review_log17.cat(ascii("ICY 200 OK\r\n\r\n"), rtcm));
            os.flush();
            hold();
        }, 5000);
    }

    // Checked: a caster that never sends the blank line (status line, two header lines, then
    // silence): the person's Disconnect ends the try at once - no wait for the 20 s read timeout,
    // no stream, no exception text in the trace (L5-J3), the connect thread is gone.
    @Test
    public void l18_checked_close_ends_a_header_that_never_ends() throws Exception {
        final test_review_log17.caster ca = caster((c, os) -> {
            os.write(ascii("HTTP/1.1 200 OK\r\nServer: x\r\nContent-Type: gnss/da"));
            os.flush();
            hold();
        });
        final test_review_log17.sink sk = new test_review_log17.sink();
        final ntrip_conn_mgr m = mgr(ca, sk);
        final AtomicReference<Throwable> err = new AtomicReference<>();
        final Thread t = new Thread(() -> {
            try {
                m.connect();
            } catch (Throwable e) {
                err.set(e);
            }
        }, "l18_connect");
        t.setDaemon(true);
        t.start();
        Thread.sleep(600);
        assertTrue("premise: connect() waits inside the header", t.isAlive());
        final long t0 = System.nanoTime();
        m.close();
        t.join(3000);
        assertFalse("connect() returned after close()", t.isAlive());
        assertTrue("within a second: " + (System.nanoTime() - t0) / 1_000_000, System.nanoTime() - t0 < 1_000_000_000L);
        assertNotNull(err.get());
        assertEquals(0, sk.reads());
        assertFalse(m.is_connected());
        final String tr = text();
        assertTrue(tr, tr.contains("connect() stopped: closed during the try"));
        assertFalse(tr, tr.contains("connect() exception"));
    }

    // Checked: the caster closes inside the header or sends more header
    // lines than MAX_HTTP_HEADER_LINES: each ends the try with its own reason, nothing is
    // delivered, and neither the header lines nor the caster / mountpoint are in the trace.
    // WP1 (Dec 2026): chunked data is decoded now (NTRIP 2.0), no longer refused: the chunk
    // framing and the header never reach the receiver, only the RTCM inside the chunks.
    @Test
    public void l18_checked_chunked_answer_delivers_only_the_rtcm() throws Exception {
        final byte[] rtcm = test_review_log17.frames(3, 40);
        final byte[] wire = test_review_log17.cat(ascii("HTTP/1.1 200 OK\r\nServer: secretbox.lan\r\ntransfer-encoding:  Chunked\r\n\r\n"),
                ascii(Integer.toHexString(rtcm.length) + "\r\n"), rtcm, ascii("\r\n"));
        expect_exact(rtcm, (c, os) -> {
            os.write(wire);
            os.flush();
            hold();
        }, 5000);
        final String tr = text();
        assertFalse(tr, tr.contains("secretbox"));
    }

    @Test
    public void l18_checked_bad_http_headers_are_refused_and_not_logged() throws Exception {
        final StringBuilder many = new StringBuilder("HTTP/1.1 200 OK\r\n");
        for (int i = 0; i < ntrip_conn_mgr.MAX_HTTP_HEADER_LINES + 5; i++)
            many.append("X-Private-").append(i).append(": secretbox.lan\r\n");
        final String[][] cases = {
                { "HTTP/1.1 200 OK\r\nServer: secretbox.lan\r\nContent-Ty", "ended inside its header" },
                { many.toString(), "more than " + ntrip_conn_mgr.MAX_HTTP_HEADER_LINES + " lines" },
        };
        for (String[] k : cases) {
            final test_review_log17.caster ca = new test_review_log17.caster((c, os) -> {
                os.write(ascii(k[0]));
                os.flush();
                Thread.sleep(300);
            });
            final test_review_log17.sink sk = new test_review_log17.sink();
            final ntrip_conn_mgr m = new ntrip_conn_mgr("127.0.0.1", ca.port(), "MYBASE01", "user", "pw", sk);
            try {
                final Throwable e = connect_within(m, 5000);
                assertNotNull(k[1], e);
                assertTrue(k[1] + ": " + e, String.valueOf(e.getMessage()).contains(k[1]));
                assertEquals(0, sk.reads());
                assertFalse(m.is_connected());
            } finally {
                m.close();
                ca.close();
            }
        }
        final String tr = text();
        assertFalse(tr, tr.contains("secretbox"));
        assertFalse(tr, tr.contains("X-Private"));
        assertFalse(tr, tr.contains("MYBASE01"));
        assertFalse(tr, tr.contains("dXNlcjpwdw")); // base64 of user:pw
    }
}
