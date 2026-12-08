package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/*
 * Review round R10, reviewer C (Java reliability, the code earlier rounds visited least):
 * the NMEA output server's client places, its line cutter across a reconnect, and the end
 * of a caster's stream list.
 */
public class test_review_r10c {

    File trace;
    final List<java.io.Closeable> closeables = new ArrayList<>();
    final List<nmea_out.state> started = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_r10c", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void close_trace() throws Exception {
        nmea_out.stop_shared("test end");
        for (nmea_out.state s : started)
            nmea_out.stop(s, "test end");
        for (java.io.Closeable c : closeables)
            nmea_out.close_quietly(c);
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
    }

    static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    Socket connect(int port) throws Exception {
        final Socket c = new Socket();
        c.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 2000);
        c.setSoTimeout(3000);
        closeables.add(c);
        return c;
    }

    static nmea_out_rules.config server_cfg(int port) {
        final HashMap<String, Object> a = new HashMap<>();
        a.put(nmea_out_rules.ARG_SERVER, true);
        a.put(nmea_out_rules.ARG_PORT, port);
        return nmea_out_rules.from_args(a);
    }

    // R10-C1  nmea_out.java writer_run / admit (CLIENTS_MAX).
    // The server learns that a client left only when a write to it fails. While no sentence
    // goes out (the receiver link is lost and auto-reconnect is trying: the output is kept
    // over that; or the receiver sends none of the sentence kinds switched on) nothing is
    // written, so a client that closed keeps its place. An app that reconnects when it gets
    // no data (the usual way a TCP NMEA reader notices a dead source) uses up all 8 places in
    // 8 tries; from then on every client is refused ("8 are connected (the most)") and the
    // status says 8 clients while none is there.
    @Test
    public void a_client_that_left_while_nothing_is_sent_frees_its_place() throws Exception {
        final int port = test_output.free_port();
        final nmea_out.state s = nmea_out.start(server_cfg(port));
        started.add(s);
        test_output.wait_for("listening", () -> "listening".equals(s.server_state), 3000);
        for (int i = 0; i < nmea_out.CLIENTS_MAX; i++)
            connect(port);
        test_output.wait_for("premise: all places taken", () -> nmea_out.clients(s) == nmea_out.CLIENTS_MAX, 3000);
        for (java.io.Closeable c : closeables)
            c.close(); // every app gave up; no sentence is offered meanwhile
        boolean freed = true;
        try {
            test_output.wait_for("places freed", () -> nmea_out.clients(s) == 0, 5000);
        } catch (AssertionError e) {
            freed = false;
        }
        assertTrue("8 clients connected and closed while no sentence went out; 5 s later the server still counts "
                + nmea_out.clients(s) + " connected", freed);
        final Socket again = connect(port);
        test_output.wait_for("the app's next try is taken", () -> nmea_out.clients(s) == 1, 3000);
        final byte[] read = ascii(test_output.GGA + "\r\n");
        nmea_out.offer(s, read, read.length);
        assertEquals(test_output.GGA + "\r\n", test_output.read_n(again.getInputStream(), read.length));
        assertEquals("nobody was refused", 0L, ((Number) nmea_out.status(s).get("refused")).longValue());
    }

    // a client that is there and only listens is not taken for one that left
    @Test
    public void a_quiet_client_keeps_its_place_and_one_that_talks_too() throws Exception {
        final int port = test_output.free_port();
        final nmea_out.state s = nmea_out.start(server_cfg(port));
        started.add(s);
        test_output.wait_for("listening", () -> "listening".equals(s.server_state), 3000);
        final Socket quiet = connect(port), talks = connect(port);
        test_output.wait_for("2 clients", () -> nmea_out.clients(s) == 2, 3000);
        talks.getOutputStream().write(ascii("$PMTK000*32\r\nhello\r\n")); // what a client sends is not read as "gone"
        talks.getOutputStream().flush();
        Thread.sleep(3500); // several idle ticks
        assertEquals(2, nmea_out.clients(s));
        final byte[] read = ascii(test_output.GGA + "\r\n");
        nmea_out.offer(s, read, read.length);
        assertEquals(test_output.GGA + "\r\n", test_output.read_n(quiet.getInputStream(), read.length));
        assertEquals(test_output.GGA + "\r\n", test_output.read_n(talks.getInputStream(), read.length));
    }

    // R10-C2  nmea_out_rules.cut (the cutter's half line) with bluetooth_gnss_service
    // on_rfcomm_connected / on_bt_rx (the output is kept over a lost link while auto-reconnect
    // retries). The half sentence the old link ended in stays in the cutter; the new link's
    // first bytes (a receiver starts mid-sentence) are appended to it. When the bytes lost in
    // between XOR to 0 - one reconnect in 256 on average - the joined line has a valid checksum
    // and goes out to the apps: a position no receiver sent. The Rust parser is reset at a
    // reconnect; the output's cutter was not.
    @Test
    public void a_reconnect_does_not_join_two_links_half_sentences() throws Exception {
        final int port = test_output.free_port();
        nmea_out.start_shared(server_cfg(port));
        final nmea_out.state s = nmea_out.current();
        test_output.wait_for("listening", () -> "listening".equals(s.server_state), 3000);
        final Socket app = connect(port);
        test_output.wait_for("1 client", () -> nmea_out.clients(s) == 1, 3000);

        final test_review_log1.svcL svc = test_review_log1.svc();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        // before the loss: latitude 13 45.0000; after it the receiver is at 13 54.9999
        final String before = test_output.nmea("GPGGA,120203.40,1345.0000,N,10030.0000,E,1,08,0.9,12.3,M,-27.9,M,,");
        final String after = test_output.nmea("GPGGA,120209.40,1354.9999,N,10030.0000,E,1,08,0.9,12.3,M,-27.9,M,,");
        final String next = test_output.nmea("GPGGA,120210.40,1354.9999,N,10030.0000,E,1,08,0.9,12.3,M,-27.9,M,,");
        final int cut = before.indexOf("1345") + 4;
        final String head = before.substring(0, cut).replace("120203", "120209"); // same bytes as `after` up to the swapped digits
        final String joined = head + after.substring(cut);
        assertTrue("premise: the joined line would pass the checksum", nmea_out_rules.valid(ascii(joined), joined.length()));
        assertFalse("premise: no receiver sent it", joined.equals(after) || joined.equals(before));

        final byte[] a = ascii(head);
        svc.on_bt_rx(a, a.length);      // the link is lost inside this sentence
        svc.on_rfcomm_connected();      // auto-reconnect: a new link, the same output
        final byte[] b = ascii(after.substring(cut) + "\r\n" + next + "\r\n");
        svc.on_bt_rx(b, b.length);      // the new link starts mid-sentence

        final String got = test_output.read_n(app.getInputStream(), next.length() + 2);
        assertEquals("the first line an app gets after the reconnect (a joined line carries latitude 1345.9999)",
                next + "\r\n", got);
        assertEquals("sentences out", 1L, ((Number) nmea_out.status(s).get("sentences")).longValue());
    }

    // R10-C3  ntrip_conn_mgr.read_is_get_lines_until: the end mark is compared with the line
    // as read, CR LF included ("ENDSOURCETABLE\r\n".equals("ENDSOURCETABLE")), so it never
    // matches and the stream list ends only when the caster closes the connection. A caster
    // (or a proxy in front of it) that keeps the connection open after the table - HTTP/1.1
    // keep-alive - leaves the stream chooser waiting for the 20 s read timeout and then
    // reporting a failure, although the whole list arrived.
    @Test
    public void a_stream_list_ends_at_its_end_mark_not_at_the_casters_close() throws Exception {
        final String rows = "STR;MP1;Here;RTCM 3.2;1004(1);2;GPS+GLO;NET;DEU;48.12;11.52;1;0;sNTRIP;none;B;N;5000;\r\n"
                + "STR;MP2;There;RTCM 3.3;1077(1);2;GPS+GAL;NET;AUT;47.00;13.00;1;0;sNTRIP;none;B;N;5000;\r\n";
        final CountDownLatch release = new CountDownLatch(1);
        final ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        closeables.add(ss);
        final Thread caster = new Thread(() -> {
            try (Socket c = ss.accept()) {
                final InputStream is = c.getInputStream();
                final StringBuilder req = new StringBuilder();
                while (!req.toString().endsWith("\r\n\r\n")) {
                    final int x = is.read();
                    if (x < 0)
                        return;
                    req.append((char) x);
                }
                final OutputStream os = c.getOutputStream();
                os.write(ascii("SOURCETABLE 200 OK\r\nServer: test\r\nContent-Type: text/plain\r\n\r\n" + rows + "ENDSOURCETABLE\r\n"));
                os.flush();
                release.await(60, TimeUnit.SECONDS); // the connection stays open
            } catch (Exception ignored) {
            }
        }, "r10c_caster");
        caster.setDaemon(true);
        caster.start();
        try {
            final ntrip_conn_mgr m = new ntrip_conn_mgr("127.0.0.1", ss.getLocalPort(), "", "", "", null);
            final long t0 = System.nanoTime();
            ArrayList<String> got = null;
            String failed = null;
            try {
                got = m.get_mount_point_list();
            } catch (Exception e) {
                failed = e.toString();
            } finally {
                m.close();
            }
            final long ms = (System.nanoTime() - t0) / 1_000_000L;
            assertEquals("the whole list and its end mark arrived, the caster kept the connection open; after " + ms + " ms", null, failed);
            assertTrue("answered at the end mark, not at a timeout: " + ms + " ms", ms < 5000);
            assertEquals(2, got.stream().filter(l -> l.startsWith("STR;")).count());
            assertTrue(got.toString(), got.stream().noneMatch(l -> l.contains("ENDSOURCETABLE")));
        } finally {
            release.countDown();
        }
    }

    // the end mark inside a row's text is not the end; a list without the mark still ends at the close
    @Test
    public void the_end_mark_is_a_line_of_its_own() throws Exception {
        final String rows = "STR;ENDSOURCETABLE;Odd name;RTCM 3.2;1004(1);2;GPS;NET;DEU;48.12;11.52;1;0;sNTRIP;none;B;N;5000;\r\n"
                + "STR;MP2;There;RTCM 3.3;1077(1);2;GPS+GAL;NET;AUT;47.00;13.00;1;0;sNTRIP;none;B;N;5000;\r\n";
        final ArrayList<String> got = ntrip_conn_mgr.read_is_get_lines_until(new java.io.ByteArrayInputStream(ascii(rows)),
                ntrip_conn_mgr.END_SOURCETABLE_STR, ntrip_conn_mgr.MAX_SOURCETABLE_LINES, 1000);
        assertEquals(got.toString(), 2, got.size());
        // the header's end flag (a blank line) is still found, and only as a whole line
        final ArrayList<String> hdr = ntrip_conn_mgr.read_is_get_lines_until(
                new java.io.ByteArrayInputStream(ascii("HTTP/1.1 401 Unauthorized\r\nX: y\r\n\r\nbody\r\n")),
                ntrip_conn_mgr.HTTP_RESPONSE_HEADER_END_FLAG, ntrip_conn_mgr.MAX_HTTP_HEADER_LINES, 1000);
        assertEquals(hdr.toString(), 2, hdr.size());
    }
}
