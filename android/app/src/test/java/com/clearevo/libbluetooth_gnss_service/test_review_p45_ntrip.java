package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Review of batray_merge phase 5 (ntrip_conn_mgr: one reader loop instead of reader thread + queue +
 * watcher), reviewer Fable.
 *
 * P5-1  ntrip_conn_mgr.java reader loop (m_conn_state_watcher.run): when the stream ends on its own
 * (the caster's end of stream, or our 20 s read timeout) the loop reports on_target_tcp_disconnected
 * and returns; nothing closes the socket. Before phase 5 the reader thread ran in
 * `try (this)` (inputstream_to_queue_reader_thread.run): its close() closed the stream, and with it
 * the socket, the moment the read ended. The service's on_target_tcp_disconnected does not close the
 * manager either: it is closed only by the next connect_ntrip() (10 s to 5 min later by
 * ntrip_link_rules.retry_delay_ms; not at all while the receiver is away with the caster kept, up to
 * 10 min) or at the session's end. So after "ntrip: no data from the caster for 20 s, read timed
 * out, stream closed" the connection to the caster is still open, with the manager's writer thread
 * alive: the caster keeps the login until the retry closes it in the same millisecond it asks again.
 */
public class test_review_p45_ntrip {

    static final class sink implements ntrip_conn_callbacks {
        final ByteArrayOutputStream got = new ByteArrayOutputStream();
        final CountDownLatch ended = new CountDownLatch(1);

        @Override
        public void on_read(byte[] b) {
            synchronized (got) {
                got.write(b, 0, b.length);
            }
        }

        @Override
        public void on_target_tcp_connected() {
        }

        @Override
        public void on_target_tcp_disconnected() {
            ended.countDown();
        }
    }

    @Test
    public void p5_1_a_stream_that_ended_on_its_own_closes_its_socket() throws Exception {
        final byte[] data = new byte[300];
        for (int i = 0; i < data.length; i++)
            data[i] = (byte) (0xD3 ^ i);
        final AtomicReference<String> caster_saw = new AtomicReference<>("nothing yet");
        final CountDownLatch caster_done = new CountDownLatch(1);
        try (ServerSocket ss = new ServerSocket(0)) {
            final Thread caster = new Thread(() -> {
                try (Socket c = ss.accept()) {
                    c.setSoTimeout(4000);
                    final InputStream is = c.getInputStream();
                    // the request, through its blank line
                    int nl = 0;
                    while (nl < 2) {
                        final int ch = is.read();
                        if (ch < 0)
                            return;
                        if (ch == '\n')
                            nl++;
                        else if (ch != '\r')
                            nl = 0;
                    }
                    c.getOutputStream().write("ICY 200 OK\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    c.getOutputStream().write(data);
                    c.getOutputStream().flush();
                    c.shutdownOutput(); // the caster ends the stream; it now waits for the rover to hang up
                    try {
                        final int r = is.read();
                        caster_saw.set(r < 0 ? "closed" : "data");
                    } catch (SocketTimeoutException e) {
                        caster_saw.set("still open 4 s after the stream ended");
                    }
                } catch (Exception e) {
                    caster_saw.set("caster error: " + e);
                } finally {
                    caster_done.countDown();
                }
            }, "p45 caster");
            caster.setDaemon(true);
            caster.start();

            final sink sk = new sink();
            final ntrip_conn_mgr m = new ntrip_conn_mgr("127.0.0.1", ss.getLocalPort(), "MYBASE01", "user", "pw", sk);
            try {
                m.connect();
                assertTrue("premise: the end of the stream is reported", sk.ended.await(5, TimeUnit.SECONDS));
                synchronized (sk.got) {
                    assertEquals("premise: every byte before the end was handed on", data.length, sk.got.size());
                }
                for (int i = 0; i < 200 && m.is_connected(); i++)
                    Thread.sleep(10); // the loop's thread ends right after its report
                assertFalse("premise: the manager is not connected any more", m.is_connected());
                assertTrue(caster_done.await(8, TimeUnit.SECONDS));
                assertEquals("the caster sees the rover's side of an ended stream", "closed", caster_saw.get());
            } finally {
                m.close();
            }
        }
    }
}
