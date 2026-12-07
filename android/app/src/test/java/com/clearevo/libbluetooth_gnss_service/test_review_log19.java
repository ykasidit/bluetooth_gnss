package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/*
 * Trace review round L19 (Dec 2026, on 15d6703). Priority 1: the L18 change in ntrip_conn_mgr
 * (bytes_readline ends a line at LF; skip_http_header refuses an HTTP-form sourcetable answer to
 * a stream request), every caller of bytes_readline / read_is_get_lines_until, for CR LF casters.
 * Through the real ntrip_conn_mgr and the scripted loopback caster of test_review_log17.
 *
 * No finding met the round's bar on the Java side. l19_checked_*: pass - verified and pinned.
 *
 * Read, not a finding (as before L18, no caster known to do it): END_SOURCETABLE_STR is compared
 * with equals() against a line that still carries its CR LF, so it never matches; the listing
 * ends when the caster closes (every caster does after its table; we ask "Connection: close").
 */
public class test_review_log19 {

    File trace;
    final List<AutoCloseable> to_close = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l19", ".txt");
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
        to_close.add(ca);
        return ca;
    }

    static final String ROW1 = "STR;OTHER1;Somewhere;RTCM 3.2;1005(10),1077(1);2;GPS+GLO;NET;XXX;10.00;20.00;0;0;RCV;none;B;N;9600;\r\n";
    static final String ROW2 = "STR;OTHER2;Elsewhere;RTCM 3.2;1005(10),1077(1);2;GPS+GLO;NET;XXX;11.00;21.00;0;0;RCV;none;B;N;9600;\r\n";

    // Checked: the Test button / mountpoint list against a caster that answers in the HTTP form
    // (NTRIP 2: "HTTP/1.1 200 OK", "Content-Type: gnss/sourcetable", CR LF lines). L18's refusal
    // of that answer is for a STREAM request only: the listing still gets every row, whole, with
    // its CR LF (the Dart side filters on "STR;"), and no row reaches the trace.
    @Test
    public void l19_checked_http_form_listing_still_lists() throws Exception {
        final String table = ROW1 + ROW2 + "ENDSOURCETABLE\r\n";
        final test_review_log17.caster ca = caster((c, os) -> {
            os.write(ascii("HTTP/1.1 200 OK\r\nServer: NTRIP Caster 2.0.45/2.0\r\nNtrip-Version: Ntrip/2.0\r\nContent-Type: gnss/sourcetable\r\nContent-Length: "
                    + table.length() + "\r\nConnection: close\r\n\r\n" + table));
            os.flush();
        });
        final ntrip_conn_mgr m = new ntrip_conn_mgr("127.0.0.1", ca.port(), "", "jane.roe", "hunter2", null);
        to_close.add(m::close);
        final long t0 = System.nanoTime();
        final ArrayList<String> rows = m.get_mount_point_list();
        final long ms = (System.nanoTime() - t0) / 1_000_000;
        m.close();
        assertNotNull(rows);
        assertTrue("row 1 whole: " + rows, rows.contains(ROW1));
        assertTrue("row 2 whole: " + rows, rows.contains(ROW2));
        int str = 0;
        for (String r : rows)
            if (r.startsWith("STR;"))
                str++;
        assertEquals("stream rows", 2, str);
        assertTrue("the listing ends with the caster's close, not a timeout: " + ms + " ms", ms < 5000);
        final String tr = text();
        assertFalse(tr, tr.contains("OTHER1") || tr.contains("Somewhere") || tr.contains("10.00"));
        assertFalse(tr, tr.contains("jane") || tr.contains("hunter2") || tr.contains(ntrip_conn_mgr.to_base64("jane.roe:hunter2")));
    }

    // Checked: a CR LF caster's refusal ("HTTP/1.1 401 Unauthorized" + header lines + blank line
    // + an HTML body with bare LFs) for a stream request and for the listing: the try fails at
    // once with the status line as its reason, the body is not read as header lines into the
    // reason, and the trace holds the status line but no account, password or mountpoint.
    @Test
    public void l19_checked_crlf_refusal_names_the_status_line_only() throws Exception {
        final test_review_log17.script s = (c, os) -> {
            os.write(ascii("HTTP/1.1 401 Unauthorized\r\nServer: NTRIP Caster 2.0.45/2.0\r\nWWW-Authenticate: Basic realm=\"/MYBASE01\"\r\nContent-Type: text/html\r\nConnection: close\r\n\r\n"
                    + "<html>\n<body>\nThe server does not recognize your privileges to the requested entity/stream\n</body>\n</html>\n"));
            os.flush();
            Thread.sleep(300);
        };
        for (int mode = 0; mode < 2; mode++) {
            final test_review_log17.caster ca = caster(s);
            final test_review_log17.sink sk = new test_review_log17.sink();
            final ntrip_conn_mgr m = new ntrip_conn_mgr("127.0.0.1", ca.port(), mode == 0 ? "MYBASE01" : "", "jane.roe", "hunter2", sk);
            to_close.add(m::close);
            String why = "";
            final long t0 = System.nanoTime();
            try {
                if (mode == 0)
                    m.connect();
                else
                    m.get_mount_point_list();
            } catch (Exception e) {
                why = String.valueOf(e.getMessage());
            }
            final long ms = (System.nanoTime() - t0) / 1_000_000;
            m.close();
            assertTrue("mode " + mode + " reason: [" + why + "]", why.contains("401 Unauthorized"));
            assertFalse("the body is not part of the reason: [" + why + "]", why.contains("html") || why.contains("privileges"));
            assertTrue("mode " + mode + " failed at once: " + ms + " ms", ms < 5000);
            assertEquals("nothing handed on as corrections", 0, sk.bytes().length);
        }
        final String tr = text();
        assertTrue(tr, tr.contains("caster answered: HTTP/1.1 401 Unauthorized"));
        assertFalse(tr, tr.contains("MYBASE01"));
        assertFalse(tr, tr.contains("jane") || tr.contains("hunter2") || tr.contains(ntrip_conn_mgr.to_base64("jane.roe:hunter2")));
        assertFalse("the answer's other lines are not logged:\n" + tr, tr.contains("WWW-Authenticate") || tr.contains("privileges"));
    }

    // Checked: bytes_readline / read_is_get_lines_until on CR LF input, as before L18: a line is
    // returned with its CR LF, a CR inside a line stays in it, a last line without LF is not a
    // line; a non-200 header is read through its blank line and no further (the body stays in
    // the stream); a 200 status line ends the header read at once (the stream's first bytes -
    // RTCM with LF bytes in it - are never read as lines).
    @Test
    public void l19_checked_crlf_lines_read_as_before() throws Exception {
        final byte[] buf = new byte[inputstream_to_queue_reader_thread.MAX_READ_BUF_SIZE];
        ByteArrayInputStream is = new ByteArrayInputStream(ascii("ICY 200 OK\r\na\rb\r\n\r\ntail"));
        assertArrayEquals(ascii("ICY 200 OK\r\n"), ntrip_conn_mgr.bytes_readline(is, buf));
        assertArrayEquals(ascii("a\rb\r\n"), ntrip_conn_mgr.bytes_readline(is, buf));
        assertArrayEquals(ascii("\r\n"), ntrip_conn_mgr.bytes_readline(is, buf));
        assertNull("no LF: not a line", ntrip_conn_mgr.bytes_readline(is, buf));

        is = new ByteArrayInputStream(ascii("HTTP/1.1 404 Not Found\r\nServer: x\r\n\r\nBODY\r\n"));
        ArrayList<String> lines = ntrip_conn_mgr.read_is_get_lines_until(is, ntrip_conn_mgr.HTTP_RESPONSE_HEADER_END_FLAG, 100, 1000);
        assertEquals(2, lines.size());
        assertEquals("HTTP/1.1 404 Not Found\r\n", lines.get(0));
        assertEquals("the body is left in the stream", "BODY\r\n".length(), is.available());

        final byte[] rtcm = test_review_log17.frames(3, 40); // holds CR and LF bytes
        is = new ByteArrayInputStream(test_review_log17.cat(ascii("ICY 200 OK\r\n"), rtcm));
        lines = ntrip_conn_mgr.read_is_get_lines_until(is, ntrip_conn_mgr.HTTP_RESPONSE_HEADER_END_FLAG, 100, 1000);
        assertEquals(1, lines.size());
        assertEquals("every RTCM byte is left for the reader", rtcm.length, is.available());
    }

    // Checked: an "ICY 200 OK" CR LF stream through the real manager after L18: whole, in order.
    @Test
    public void l19_checked_icy_crlf_stream_is_whole() throws Exception {
        final byte[] rtcm = test_review_log17.frames(50, 120);
        final test_review_log17.caster ca = caster((c, os) -> {
            os.write(test_review_log17.cat(test_review_log17.ICY, rtcm));
            os.flush();
            ((test_review_log17.caster) to_close.get(0)).hold();
        });
        final test_review_log17.sink sk = new test_review_log17.sink();
        final ntrip_conn_mgr m = new ntrip_conn_mgr("127.0.0.1", ca.port(), "MYBASE01", "jane.roe", "hunter2", sk);
        to_close.add(m::close);
        m.connect();
        final byte[] got = sk.await(rtcm.length, 5000);
        m.close();
        assertArrayEquals("the delivered stream is the RTCM the caster sent", rtcm, got);
    }
}
