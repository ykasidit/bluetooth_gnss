package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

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
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Final review round 9 (reviewer Fable): the NTRIP client's Auto version.
 *
 * F3  Auto ("2.0, else 1.0 unless the caster answered 200 or 401/403"; a new setup's default) never reaches its 1.0
 * request when the caster drops the 2.0 request instead of answering it. ntrip_conn_mgr names the case itself
 * (try_older_version(null): "closed without an answer: an old caster refusing the 2.0 request line"), but takes
 * only one form of it: a clean end of stream while reading the answer. A caster that reads the request line, sees
 * "HTTP/1.1" and closes has not read the header lines the client sent with it (the whole request is one write), and
 * a socket closed with unread data is reset, not ended: the client's read throws "Connection reset" out of
 * connect_or_get_mount_point_list before the fallback is looked at. So does a caster that says nothing: the 20 s
 * read timeout is thrown past the fallback the same way. Every try of the session then sends the 2.0 request again
 * (the service's retry loop makes a new manager each time): corrections never start and the screen says "Could not
 * connect to the caster", while the same profile set to "1.0" connects at once. Whether the caster's close reaches
 * the phone as an end or as a reset is the caster's read timing, nothing the person can see or change.
 */
public class test_review_final9_fable_ntrip {
    File trace;
    ServerSocket ss;
    final List<String> first_lines = new CopyOnWriteArrayList<>();
    final List<Socket> clients = new CopyOnWriteArrayList<>();
    ntrip_conn_mgr m;

    @Before
    public void open() throws Exception {
        trace = File.createTempFile("app_trace_f9", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void close() throws Exception {
        if (m != null)
            m.close();
        if (ss != null)
            ss.close();
        for (Socket c : clients)
            c.close();
        Thread.sleep(50);
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.repeat_clear();
        trace.delete();
    }

    static String line(InputStream in) throws Exception {
        final StringBuilder b = new StringBuilder();
        for (int c; (c = in.read()) >= 0 && c != '\n'; )
            if (c != '\r')
                b.append((char) c);
        return b.toString();
    }

    /** An NTRIP 1.0 caster that knows "GET /<stream> HTTP/1.0" only: any other request line is dropped unanswered. */
    void old_caster(byte[] data) throws Exception {
        ss = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        final Thread t = new Thread(() -> {
            for (;;) {
                try {
                    final Socket c = ss.accept();
                    clients.add(c);
                    final InputStream in = c.getInputStream();
                    final String first = line(in);
                    first_lines.add(first);
                    if (!first.endsWith(" HTTP/1.0")) {
                        Thread.sleep(100); // the rest of the request has arrived and stays unread
                        // close() of a socket with unread data: the kernel answers with a reset alone (seen here with
                        // a Python peer: "Connection reset by peer"). Java's own Socket.close() sends an end first,
                        // so the reset a C or Python caster's close gives is asked for by name
                        c.setSoLinger(true, 0);
                        c.close();
                        continue;
                    }
                    while (!line(in).isEmpty()) {
                        // the 1.0 request's header lines
                    }
                    final OutputStream os = c.getOutputStream();
                    os.write("ICY 200 OK\r\n\r\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    os.write(data);
                    os.flush();
                } catch (Exception e) {
                    return;
                }
            }
        }, "f9_old_caster");
        t.setDaemon(true);
        t.start();
    }

    @Test
    public void f3_auto_sends_the_1_0_request_when_the_caster_drops_the_2_0_request_unanswered() throws Exception {
        final byte[] f = test_ntrip_parity.rtcm(1005, 19);
        old_caster(f);
        final test_ntrip_parity.sink sk = new test_ntrip_parity.sink();
        final ntrip_cfg c = ntrip_cfg.from_args(test_ntrip_parity.args("127.0.0.1", ss.getLocalPort(), "MP", ntrip_cfg.K_VERSION, "auto"));
        assertEquals("premise: Auto", ntrip_cfg.V_AUTO, c.version);
        m = new ntrip_conn_mgr(c, c.mount, sk);
        try {
            m.connect();
        } catch (Exception e) {
            fail("Auto gave up at the dropped 2.0 request (" + e.getClass().getSimpleName() + ": " + e.getMessage()
                    + ") without sending the 1.0 request; request lines the caster saw: " + first_lines);
        }
        assertArrayEquals("the stream of the 1.0 request reaches the receiver", f, sk.await(f.length, 3000));
        assertEquals(2, first_lines.size());
        assertTrue(first_lines.get(0), first_lines.get(0).endsWith(" HTTP/1.1"));
        assertEquals("GET /MP HTTP/1.0", first_lines.get(1));
    }
}
