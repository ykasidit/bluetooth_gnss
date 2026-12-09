package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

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
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/*
 * Trace review round L17 (Dec 2026, on 8d23de1). Priority 1: the NTRIP correction data path
 * after L16 (BufferedInputStream + skip_header_end), through the real ntrip_conn_mgr, its
 * reader and watcher threads, and a scripted loopback caster.
 *
 * l17_j1: FAILS - an "HTTP/1.1 200 OK" header block (NTRIP 2 style answer): the header lines
 *         after the status line are handed on as correction data, ahead of the RTCM.
 * l17_checked_*: pass - verified in this round and pinned.
 */
public class test_review_log17 {

    File trace;
    final List<AutoCloseable> to_close = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l17", ".txt");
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

    interface script {
        void run(Socket c, OutputStream os) throws Exception;
    }

    // a loopback caster for ONE client: reads the request, then runs the script on the socket
    static final class caster implements AutoCloseable {
        final ServerSocket ss;
        final Thread t;
        volatile Socket client;
        final CountDownLatch release = new CountDownLatch(1); // scripts that hold the stream open wait on this
        final AtomicReference<Throwable> err = new AtomicReference<>();

        caster(script s) throws Exception {
            ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            t = new Thread(() -> {
                try (Socket c = ss.accept()) {
                    client = c;
                    c.setTcpNoDelay(true);
                    final InputStream is = c.getInputStream();
                    final StringBuilder req = new StringBuilder();
                    while (!req.toString().endsWith("\r\n\r\n")) {
                        final int b = is.read();
                        if (b < 0)
                            return;
                        req.append((char) b);
                    }
                    s.run(c, c.getOutputStream());
                } catch (Throwable e) {
                    err.set(e);
                }
            }, "l17_caster");
            t.setDaemon(true);
            t.start();
        }

        int port() {
            return ss.getLocalPort();
        }

        void hold() throws Exception {
            release.await(120, TimeUnit.SECONDS);
        }

        @Override
        public void close() throws Exception {
            release.countDown();
            ss.close();
            final Socket c = client;
            if (c != null)
                c.close();
            t.join(3000);
        }
    }

    // what the service would get: every read with its arrival time, and the stream's end
    static final class sink implements ntrip_conn_callbacks {
        final ByteArrayOutputStream got = new ByteArrayOutputStream();
        final List<Long> at_ms = new ArrayList<>();
        final List<Integer> sizes = new ArrayList<>();
        final CountDownLatch ended = new CountDownLatch(1);
        final long t0 = System.nanoTime();

        @Override
        public synchronized void on_read(byte[] b) {
            got.write(b, 0, b.length);
            at_ms.add((System.nanoTime() - t0) / 1_000_000);
            sizes.add(b.length);
            notifyAll();
        }

        @Override
        public void on_target_tcp_connected() {
        }

        @Override
        public void on_target_tcp_disconnected() {
            ended.countDown();
        }

        synchronized byte[] bytes() {
            return got.toByteArray();
        }

        synchronized int reads() {
            return sizes.size();
        }

        // waits until n bytes arrived (or the time is up) and returns what is there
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

    // an RTCM 3 shaped frame: 0xD3, 10-bit length, payload, 3 "CRC" bytes; the payload holds CR
    // and LF bytes so that anything stripping them inside the stream shows
    static byte[] frame(int seq, int payload_len) {
        final byte[] f = new byte[3 + payload_len + 3];
        f[0] = (byte) 0xD3;
        f[1] = (byte) (payload_len >> 8 & 0x03);
        f[2] = (byte) payload_len;
        for (int i = 0; i < payload_len + 3; i++)
            f[3 + i] = (byte) (i % 7 == 0 ? '\r' : i % 7 == 1 ? '\n' : (seq * 31 + i));
        return f;
    }

    static byte[] frames(int n, int payload_len) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (int i = 0; i < n; i++) {
            final byte[] f = frame(i, payload_len);
            o.write(f, 0, f.length);
        }
        return o.toByteArray();
    }

    static byte[] cat(byte[]... parts) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts)
            o.write(p, 0, p.length);
        return o.toByteArray();
    }

    static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    static final byte[] ICY = ascii("ICY 200 OK\r\n\r\n");

    ntrip_conn_mgr mgr(caster ca, sink sk) throws Exception {
        final ntrip_conn_mgr m = new ntrip_conn_mgr("127.0.0.1", ca.port(), "MYBASE01", "user", "pw", sk);
        to_close.add(m::close);
        return m;
    }


    // ---- finding ----

    // L17-J1. A caster that answers a stream request with an HTTP header block ("HTTP/1.1 200
    // OK", Ntrip-Version, Server, Content-Type, blank line - the NTRIP 2 form) and then RTCM.
    // read_is_get_lines_until() stops at the status line (it ends with "200 OK") and
    // skip_header_end() skips only CR / LF, so the rest of the header block is delivered to
    // on_read() as correction data: it is written to the receiver ahead of the RTCM and counted
    // as reads (a caster that sent no RTCM at all shows "1 reads" - the L16-J2 symptom).
    @Test
    public void l17_j1_http_header_block_is_delivered_as_correction_data() throws Exception {
        final byte[] rtcm = frames(5, 60);
        final caster ca = new caster((c, os) -> {
            os.write(cat(ascii("HTTP/1.1 200 OK\r\nNtrip-Version: Ntrip/2.0\r\nServer: NTRIP Caster 2.0.45/2.0\r\nContent-Type: gnss/data\r\nConnection: close\r\n\r\n"), rtcm));
            os.flush();
            ((caster) to_close.get(0)).hold();
        });
        to_close.add(0, ca);
        final sink sk = new sink();
        final ntrip_conn_mgr m = mgr(ca, sk);
        m.connect();
        final byte[] got = sk.await(rtcm.length + 200, 1500);
        m.close();
        final String head = new String(got, 0, Math.min(got.length, 40), StandardCharsets.ISO_8859_1).replace("\r", "\\r").replace("\n", "\\n");
        assertTrue("premise: the RTCM itself arrived whole: " + got.length, got.length >= rtcm.length
                && java.util.Arrays.equals(rtcm, java.util.Arrays.copyOfRange(got, got.length - rtcm.length, got.length)));
        assertEquals("bytes handed on as correction data that are not RTCM (the stream starts with [" + head + "...])",
                0, got.length - rtcm.length);
    }

    // ---- checked: the data path ----

    void expect_exact(byte[] want, script s, long ms) throws Exception {
        final caster ca = new caster(s);
        to_close.add(0, ca);
        final sink sk = new sink();
        final ntrip_conn_mgr m = mgr(ca, sk);
        m.connect();
        final byte[] got = sk.await(want.length, ms);
        Thread.sleep(300); // nothing more may follow
        final byte[] all = sk.bytes();
        m.close();
        assertEquals("bytes delivered", want.length, all.length);
        assertArrayEquals("the delivered stream is the RTCM the caster sent, in order", want, all);
        assertEquals(want.length, got.length);
    }

    // Checked: "ICY 200 OK", the blank line and RTCM (first byte 0xD3, CR / LF bytes inside the
    // frames) in ONE write: every byte arrives, in order, nothing before it, nothing stripped.
    @Test
    public void l17_checked_header_and_rtcm_in_one_write() throws Exception {
        final byte[] rtcm = frames(8, 90);
        expect_exact(rtcm, (c, os) -> {
            os.write(cat(ICY, rtcm));
            os.flush();
            ((caster) to_close.get(0)).hold();
        }, 3000);
    }

    // Checked: a caster that sends no blank line at all (status line, then 0xD3 at once).
    @Test
    public void l17_checked_rtcm_right_after_the_status_line() throws Exception {
        final byte[] rtcm = frames(3, 40);
        expect_exact(rtcm, (c, os) -> {
            os.write(cat(ascii("ICY 200 OK\r\n"), rtcm));
            os.flush();
            ((caster) to_close.get(0)).hold();
        }, 3000);
    }

    // Checked: 300 KB in one burst (well past the 8192-byte buffer and the 2048-byte reads, over
    // the buffer's mark left by skip_header_end): complete, in order, unaltered.
    @Test
    public void l17_checked_large_burst_is_complete_and_in_order() throws Exception {
        final byte[] rtcm = frames(300, 1017);
        expect_exact(rtcm, (c, os) -> {
            os.write(cat(ICY, rtcm));
            os.flush();
            ((caster) to_close.get(0)).hold();
        }, 10000);
    }

    // Checked: everything in tiny writes (the answer byte by byte, then RTCM in 1-3 byte pieces,
    // each its own TCP segment). The blank line may then arrive after skip_header_end() looked,
    // so up to "\r\n" can precede the stream (as before L16); the RTCM after it is whole and in
    // order, and a later frame's own CR / LF bytes at the start of a read are not stripped.
    @Test
    public void l17_checked_many_tiny_writes() throws Exception {
        final byte[] rtcm = frames(4, 50);
        final caster ca = new caster((c, os) -> {
            for (byte b : ICY) {
                os.write(b);
                os.flush();
                Thread.sleep(2);
            }
            for (int i = 0; i < rtcm.length;) {
                final int n = Math.min(1 + i % 3, rtcm.length - i);
                os.write(rtcm, i, n);
                os.flush();
                i += n;
                Thread.sleep(1);
            }
            ((caster) to_close.get(0)).hold();
        });
        to_close.add(0, ca);
        final sink sk = new sink();
        final ntrip_conn_mgr m = mgr(ca, sk);
        m.connect();
        sk.await(rtcm.length + 2, 5000);
        Thread.sleep(300);
        final byte[] all = sk.bytes();
        m.close();
        int lead = 0;
        while (lead < all.length && lead < 2 && (all[lead] == '\r' || all[lead] == '\n'))
            lead++;
        assertArrayEquals("the RTCM, whole and in order after at most the answer's own CR LF (" + lead + " bytes)",
                rtcm, java.util.Arrays.copyOfRange(all, lead, all.length));
    }

    // Checked: the answer's blank line comes 400 ms after the status line (two sends by the
    // caster), with the RTCM. Nothing is lost or held back: the CR LF is delivered (not
    // skipped: it was not there yet) and the RTCM follows whole, within the same moment.
    @Test
    public void l17_checked_late_blank_line_loses_nothing() throws Exception {
        final byte[] rtcm = frames(3, 70);
        final caster ca = new caster((c, os) -> {
            os.write(ascii("ICY 200 OK\r\n"));
            os.flush();
            Thread.sleep(400);
            os.write(cat(ascii("\r\n"), rtcm));
            os.flush();
            ((caster) to_close.get(0)).hold();
        });
        to_close.add(0, ca);
        final sink sk = new sink();
        final ntrip_conn_mgr m = mgr(ca, sk);
        final long t0 = System.nanoTime();
        m.connect();
        final long connect_ms = (System.nanoTime() - t0) / 1_000_000;
        final byte[] all = sk.await(rtcm.length + 2, 3000);
        final long got_ms = (System.nanoTime() - t0) / 1_000_000;
        m.close();
        assertTrue("connect() does not wait for the blank line: " + connect_ms + " ms", connect_ms < 350);
        assertArrayEquals(cat(ascii("\r\n"), rtcm), all);
        assertTrue("delivered when it arrived (400 ms after the status line): " + got_ms + " ms", got_ms < 900);
    }

    // Checked: no delay. The caster sends the answer and ONE small frame, then nothing for 3 s,
    // then a second frame. The first frame reaches on_read() at once (it is not held until more
    // data comes - the PushbackInputStream fault L16 avoided), the second when it is sent.
    @Test
    public void l17_checked_first_chunk_is_not_held_back() throws Exception {
        final byte[] f1 = frame(1, 30), f2 = frame(2, 30);
        final caster ca = new caster((c, os) -> {
            os.write(cat(ICY, f1));
            os.flush();
            Thread.sleep(3000);
            os.write(f2);
            os.flush();
            ((caster) to_close.get(0)).hold();
        });
        to_close.add(0, ca);
        final sink sk = new sink();
        final ntrip_conn_mgr m = mgr(ca, sk);
        m.connect();
        final byte[] first = sk.await(f1.length, 1000);
        final long first_ms = sk.at_ms.isEmpty() ? -1 : sk.at_ms.get(0);
        assertArrayEquals("the first frame, alone, within a second (at " + first_ms + " ms)", f1, first);
        assertTrue("first frame at " + first_ms + " ms", first_ms >= 0 && first_ms < 1000);
        final byte[] both = sk.await(f1.length + f2.length, 4000);
        final long second_ms = sk.at_ms.get(sk.at_ms.size() - 1);
        assertTrue(m.is_connected());
        m.close();
        assertArrayEquals(cat(f1, f2), both);
        assertTrue("second frame when it was sent (3 s later): " + second_ms + " ms", second_ms >= 2500 && second_ms < 4000);
        assertEquals("one read per frame", 2, sk.reads());
    }

    // Checked: a read that begins with CR LF long after the header (a frame's payload split
    // there by the network) is data and is delivered.
    @Test
    public void l17_checked_cr_lf_at_the_start_of_a_later_read_is_kept() throws Exception {
        final byte[] f1 = frame(1, 30), tail = cat(ascii("\r\n\r\n"), frame(2, 20));
        expect_exact(cat(f1, tail), (c, os) -> {
            os.write(cat(ICY, f1));
            os.flush();
            Thread.sleep(300);
            os.write(tail);
            os.flush();
            ((caster) to_close.get(0)).hold();
        }, 3000);
    }

    // Checked: the caster closes after its data: what it sent first is delivered, then the end
    // is reported once, and not as a read timeout.
    @Test
    public void l17_checked_caster_close_is_an_end_not_a_timeout() throws Exception {
        final byte[] rtcm = frames(2, 40);
        final caster ca = new caster((c, os) -> {
            os.write(cat(ICY, rtcm));
            os.flush();
            Thread.sleep(700);
        });
        to_close.add(0, ca);
        final sink sk = new sink();
        final ntrip_conn_mgr m = mgr(ca, sk);
        m.connect();
        assertTrue("the end is reported", sk.ended.await(5, TimeUnit.SECONDS));
        assertArrayEquals(rtcm, sk.bytes());
        assertFalse("a caster's close is not our read timeout", m.m_read_timed_out);
        m.close();
    }

    // Checked: the sourcetable path through the buffered stream: an "SOURCETABLE 200 OK" answer
    // with 600 rows (60 KB, several buffer fills) gives every row, and a stream request answered
    // with the sourcetable is refused without naming the mountpoint.
    @Test
    public void l17_checked_sourcetable_path() throws Exception {
        final StringBuilder table = new StringBuilder();
        for (int i = 0; i < 600; i++)
            table.append(String.format("STR;BASE%04d;Town %d;RTCM 3.2;1005(10),1077(1);2;GPS+GLO;SNIP;USA;39.80;-89.64;1;0;sNTRIP;none;B;N;0;\r\n", i, i));
        final byte[] answer = ascii("SOURCETABLE 200 OK\r\nServer: NTRIP Caster 2.0.45/2.0\r\nContent-Type: text/plain\r\nContent-Length: " + (table.length() + 16) + "\r\n\r\n"
                + table + "ENDSOURCETABLE\r\n");
        final script s = (c, os) -> {
            for (int i = 0; i < answer.length; i += 1000) { // in pieces, as a network delivers it
                os.write(answer, i, Math.min(1000, answer.length - i));
                os.flush();
            }
        };
        final caster ca = new caster(s);
        to_close.add(ca);
        final ntrip_conn_mgr m = new ntrip_conn_mgr("127.0.0.1", ca.port(), "", "user", "pw", null);
        to_close.add(m::close);
        final ArrayList<String> rows = m.get_mount_point_list();
        m.close();
        assertNotNull(rows);
        int str = 0;
        for (String r : rows)
            if (r.startsWith("STR;") && r.endsWith(";B;N;0;\r\n"))
                str++;
        assertEquals("every stream row, whole", 600, str);
        assertTrue(rows.contains("STR;BASE0599;Town 599;RTCM 3.2;1005(10),1077(1);2;GPS+GLO;SNIP;USA;39.80;-89.64;1;0;sNTRIP;none;B;N;0;\r\n"));
        assertFalse("no sourcetable row is in the trace:\n" + text(), text().contains("BASE0") || trace_leak.holds(text(), "39.80"));

        final caster cb = new caster(s);
        to_close.add(cb);
        final sink sk = new sink();
        final ntrip_conn_mgr m2 = mgr(cb, sk);
        String why = "";
        try {
            m2.connect();
        } catch (Exception e) {
            why = String.valueOf(e.getMessage());
        }
        assertTrue("a stream request answered with the sourcetable fails: [" + why + "]", why.contains("mountpoint not available"));
        assertEquals("and no sourcetable byte is handed on as corrections", 0, sk.bytes().length);
        assertFalse(text().contains("MYBASE01"));
    }

    // Checked: the read timeout (20 s) still ends a silent stream. The caster answers, sends one
    // frame and then nothing, keeping the socket open: the frame is delivered at once, about
    // 20 s later the end is reported with m_read_timed_out set, and the threads are gone.
    @Test
    public void l17_checked_read_timeout_ends_a_silent_stream_and_is_named() throws Exception {
        final byte[] f1 = frame(1, 30);
        final caster ca = new caster((c, os) -> {
            os.write(cat(ICY, f1));
            os.flush();
            ((caster) to_close.get(0)).hold();
        });
        to_close.add(0, ca);
        final sink sk = new sink();
        final ntrip_conn_mgr m = mgr(ca, sk);
        final long t0 = System.nanoTime();
        m.connect();
        final Thread watcher = m.m_conn_state_watcher;
        assertArrayEquals(f1, sk.await(f1.length, 1000));
        assertTrue("the silent stream is ended", sk.ended.await(ntrip_conn_mgr.CONNECTED_SOCKET_OPERATION_TIMEOUT_MILLIS + 5000, TimeUnit.MILLISECONDS));
        final long ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue("by the 20 s read timeout: " + ms + " ms", ms >= 19000 && ms < 24000);
        assertTrue("and named as a read timeout", m.m_read_timed_out);
        assertFalse("the caster did not close: " + ca.err.get(), ca.client.isClosed());
        assertArrayEquals("nothing but the frame was delivered", f1, sk.bytes());
        watcher.join(3000);
        assertFalse(watcher.isAlive());
        assertFalse(m.is_connected());
        assertTrue("the reader's reason is in the trace:\n" + text(), text().contains("SocketTimeoutException"));
        m.close();
    }

    // Checked: close() ends every step without a hang and reports no loss of the stream:
    // (a) during the header read (the caster accepted and never answers), (b) after the status
    // line with nothing behind it, (c) while the stream is silent, (d) while data pours in.
    @Test
    public void l17_checked_close_ends_every_step() throws Exception {
        // (a) blocked in the header read
        final caster a = new caster((c, os) -> ((caster) to_close.get(0)).hold());
        to_close.add(0, a);
        final sink ska = new sink();
        final ntrip_conn_mgr ma = mgr(a, ska);
        final AtomicReference<Throwable> thrown = new AtomicReference<>();
        final Thread ta = new Thread(() -> {
            try {
                ma.connect();
            } catch (Throwable e) {
                thrown.set(e);
            }
        }, "l17_connect");
        ta.start();
        Thread.sleep(500);
        assertTrue("premise: connect() is waiting for the answer", ta.isAlive());
        long t0 = System.nanoTime();
        ma.close();
        ta.join(3000);
        assertFalse("connect() returned after close()", ta.isAlive());
        assertTrue("within a second: " + (System.nanoTime() - t0) / 1_000_000, System.nanoTime() - t0 < 1_500_000_000L);
        assertNotNull("as a failed try", thrown.get());
        assertEquals(0, ska.reads());
        assertEquals("no stream loss is reported for our own close", 1, ska.ended.getCount());
        assertTrue("the trace says it was stopped, not why it 'failed':\n" + text(), text().contains("connect() stopped: closed during the try"));
        a.close();

        // (b) status line only, (c) silent stream
        final caster b = new caster((c, os) -> {
            os.write(ascii("ICY 200 OK\r\n"));
            os.flush();
            ((caster) to_close.get(0)).hold();
        });
        to_close.add(0, b);
        final sink skb = new sink();
        final ntrip_conn_mgr mb = mgr(b, skb);
        mb.connect();
        Thread wb = mb.m_conn_state_watcher;
        Thread.sleep(700);
        assertTrue(mb.is_connected());
        mb.close();
        wb.join(3000);
        assertFalse("the watcher ended", wb.isAlive());
        assertEquals(1, skb.ended.getCount());
        assertEquals(0, skb.reads());
        b.close();

        // (d) data pouring in
        final caster d = new caster((c, os) -> {
            os.write(ICY);
            final byte[] f = frames(20, 500);
            while (true)
                os.write(f);
        });
        to_close.add(0, d);
        final sink skd = new sink();
        final ntrip_conn_mgr md = mgr(d, skd);
        md.connect();
        final Thread wd = md.m_conn_state_watcher;
        skd.await(200_000, 3000);
        t0 = System.nanoTime();
        md.close();
        wd.join(3000);
        assertFalse("the watcher ended", wd.isAlive());
        assertTrue("close() under load returns at once: " + (System.nanoTime() - t0) / 1_000_000 + " ms", System.nanoTime() - t0 < 1_500_000_000L);
        Thread.sleep(300);
        final int reads = skd.reads();
        Thread.sleep(300);
        assertEquals("nothing is delivered after close()", reads, skd.reads());
        assertEquals(1, skd.ended.getCount());
        final byte[] got = skd.bytes();
        final byte[] f = frames(20, 500);
        for (int i = 0; i < got.length; i += 997)
            assertEquals("byte " + i + " of the poured stream", f[i % f.length], got[i]);
        d.close();
        // no reader thread of this test is left reading
        Thread.sleep(300);
        for (Thread th : Thread.getAllStackTraces().keySet())
            if (th instanceof inputstream_to_queue_reader_thread && th.isAlive()) {
                final inputstream_to_queue_reader_thread r = (inputstream_to_queue_reader_thread) th;
                assertTrue("a reader thread is still alive after close()", r.m_is == null || r.m_end != null || !owned(r, ma, mb, md));
            }
    }

    static boolean owned(inputstream_to_queue_reader_thread r, ntrip_conn_mgr... ms) {
        for (ntrip_conn_mgr m : ms)
            if (r.m_queue == m.m_incoming_buffers)
                return true;
        return false;
    }
}
