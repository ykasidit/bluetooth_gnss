package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// USB serial and TCP sources (beta): the shared stream link, TCP, args and end reasons.
public class test_stream_sources {

    static final class fake_cb implements rfcomm_conn_callbacks {
        final AtomicInteger connected = new AtomicInteger();
        final AtomicInteger lost = new AtomicInteger();
        final List<JSONObject> objects = Collections.synchronizedList(new ArrayList<>());
        final ByteArrayOutputStream rx = new ByteArrayOutputStream();
        final CountDownLatch lost_latch = new CountDownLatch(1);

        public void on_rfcomm_connected() { connected.incrementAndGet(); }
        public void on_rfcomm_disconnected() { lost.incrementAndGet(); lost_latch.countDown(); }
        public void on_read_object(JSONObject o) { objects.add(o); }
        public void on_target_tcp_connected() {}
        public void on_target_tcp_disconnected() {}
        public synchronized void on_bt_rx(byte[] buf, int n) { rx.write(buf, 0, n); }
    }

    // a stream fed by the test; read() blocks until data, an error, or close()
    static final class fake_in extends InputStream {
        final LinkedBlockingQueue<Object> q = new LinkedBlockingQueue<>();
        volatile boolean closed = false;

        @Override
        public int read() throws IOException {
            throw new IOException("unused");
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            while (true) {
                if (closed)
                    throw new IOException("stream closed");
                Object o;
                try {
                    o = q.poll(20, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    throw new IOException("interrupted");
                }
                if (o == null)
                    continue;
                if (o instanceof IOException)
                    throw (IOException) o;
                byte[] d = (byte[]) o;
                System.arraycopy(d, 0, b, off, d.length);
                return d.length;
            }
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    static stream_conn fake_link(fake_in in, ByteArrayOutputStream out, fake_cb cb, rfcomm_conn_mgr.parse_fn parse) {
        return new stream_conn("fake", on -> new stream_conn.pair(in, out, () -> {}), cb, parse);
    }

    static void join(Thread t) throws Exception {
        t.join(3000);
        assertFalse("thread still alive", t.isAlive());
    }

    @Test
    public void bytes_go_through_the_bluetooth_path() throws Exception {
        fake_in in = new fake_in();
        fake_cb cb = new fake_cb();
        stream_conn c = fake_link(in, new ByteArrayOutputStream(), cb,
                (b, n, h) -> n == 6 ? "[{\"type\":\"nmea\",\"n\":" + n + "}]" : "[]");
        c.connect();
        assertEquals(1, cb.connected.get());
        assertTrue(c.is_connected());
        in.q.add("$GPRMC".getBytes("ascii"));
        long t0 = System.nanoTime();
        while (cb.objects.isEmpty() && System.nanoTime() - t0 < 3_000_000_000L)
            Thread.sleep(5);
        assertEquals(1, cb.objects.size());
        assertEquals(6, cb.objects.get(0).getInt("n"));
        assertEquals("$GPRMC", cb.rx.toString("ascii"));
        c.close();
        join(c.m_reader);
        assertEquals("our own close is not a link loss", 0, cb.lost.get());
        assertFalse(c.is_connected());
    }

    @Test
    public void read_timeout_is_a_lost_link_reported_once() throws Exception {
        fake_in in = new fake_in();
        fake_cb cb = new fake_cb();
        stream_conn c = fake_link(in, new ByteArrayOutputStream(), cb, (b, n, h) -> "[]");
        c.connect();
        in.q.add(new SocketTimeoutException("Read timed out"));
        assertTrue(cb.lost_latch.await(3, TimeUnit.SECONDS));
        join(c.m_reader);
        c.close();
        assertEquals(1, cb.lost.get());
        assertFalse(c.is_conn_state_watcher_alive());
    }

    @Test
    public void end_of_stream_is_a_lost_link() throws Exception {
        fake_cb cb = new fake_cb();
        InputStream eof = new InputStream() {
            @Override
            public int read() {
                return -1;
            }
        };
        stream_conn c = new stream_conn("fake", on -> new stream_conn.pair(eof, new ByteArrayOutputStream(), () -> {}), cb, (b, n, h) -> "[]");
        c.connect();
        assertTrue(cb.lost_latch.await(3, TimeUnit.SECONDS));
        join(c.m_reader);
        assertEquals(1, cb.lost.get());
    }

    @Test
    public void close_wakes_a_blocked_read() throws Exception {
        fake_in in = new fake_in();
        fake_cb cb = new fake_cb();
        stream_conn c = fake_link(in, new ByteArrayOutputStream(), cb, (b, n, h) -> "[]");
        c.connect();
        Thread.sleep(50); // reader is in read()
        long t0 = System.nanoTime();
        c.close();
        assertTrue("close() blocked", System.nanoTime() - t0 < 1_000_000_000L);
        join(c.m_reader);
        assertEquals(0, cb.lost.get());
    }

    @Test
    public void close_ends_an_open_in_progress() throws Exception {
        final CountDownLatch opening = new CountDownLatch(1);
        final CountDownLatch released = new CountDownLatch(1);
        fake_cb cb = new fake_cb();
        stream_conn c = new stream_conn("fake", on -> {
            on.accept(released::countDown);
            opening.countDown();
            if (!released.await(10, TimeUnit.SECONDS))
                throw new IOException("never released");
            throw new IOException("socket closed");
        }, cb, (b, n, h) -> "[]");
        final Exception[] err = new Exception[1];
        Thread t = new Thread(() -> {
            try {
                c.connect();
            } catch (Exception e) {
                err[0] = e;
            }
        });
        t.start();
        assertTrue(opening.await(3, TimeUnit.SECONDS));
        c.close();
        join(t);
        assertTrue(err[0] instanceof IOException);
        assertEquals(0, cb.connected.get());
        assertEquals(0, cb.lost.get());
    }

    @Test
    public void garbage_from_the_parser_does_not_end_the_link() throws Exception {
        fake_in in = new fake_in();
        fake_cb cb = new fake_cb();
        stream_conn c = fake_link(in, new ByteArrayOutputStream(), cb, (b, n, h) -> "not json");
        c.connect();
        for (int i = 0; i < 5; i++)
            in.q.add(new byte[] {(byte) 0xff, 0, 1});
        long t0 = System.nanoTime();
        while (cb.rx.size() < 15 && System.nanoTime() - t0 < 3_000_000_000L)
            Thread.sleep(5);
        assertEquals(15, cb.rx.size());
        assertTrue(c.is_connected());
        assertEquals(0, cb.lost.get());
        c.close();
        join(c.m_reader);
    }

    @Test
    public void corrections_are_written_to_the_source() throws Exception {
        fake_in in = new fake_in();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        stream_conn c = fake_link(in, out, new fake_cb(), (b, n, h) -> "[]");
        c.connect();
        c.add_send_buffer(new byte[] {(byte) 0xd3, 0, 1});
        long t0 = System.nanoTime();
        while (out.size() < 3 && System.nanoTime() - t0 < 3_000_000_000L)
            Thread.sleep(5);
        assertArrayEquals(new byte[] {(byte) 0xd3, 0, 1}, out.toByteArray());
        c.close();
        join(c.m_reader);
    }

    @Test
    public void close_twice_and_before_connect_is_safe() {
        stream_conn c = fake_link(new fake_in(), new ByteArrayOutputStream(), new fake_cb(), (b, n, h) -> "[]");
        c.close();
        c.close();
        assertFalse(c.is_connected());
        assertFalse(c.is_conn_state_watcher_alive());
        c.add_send_buffer(new byte[] {1}); // no NPE
    }

    @Test
    public void open_failure_reports_nothing_and_rethrows() {
        fake_cb cb = new fake_cb();
        stream_conn c = new stream_conn("fake", on -> {
            throw new SecurityException("no USB permission");
        }, cb, (b, n, h) -> "[]");
        try {
            c.connect();
            fail();
        } catch (Exception e) {
            assertTrue(e instanceof SecurityException);
        }
        assertEquals(0, cb.connected.get());
        assertEquals(0, cb.lost.get());
    }

    // ---- TCP over a real localhost socket ----

    @Test
    public void tcp_reads_then_silence_is_lost() throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            fake_cb cb = new fake_cb();
            final int port = ss.getLocalPort();
            stream_conn c = new stream_conn("tcp", on -> tcp_conn.open("127.0.0.1", port, 2000, 300, on), cb, (b, n, h) -> "[]");
            c.connect();
            try (Socket peer = ss.accept()) {
                peer.getOutputStream().write("$GPGGA\r\n".getBytes("ascii"));
                assertTrue("silence not noticed", cb.lost_latch.await(3, TimeUnit.SECONDS));
                join(c.m_reader);
                assertEquals("$GPGGA\r\n", cb.rx.toString("ascii"));
                assertEquals(1, cb.lost.get());
            }
            c.close();
        }
    }

    @Test
    public void tcp_peer_close_is_lost_and_rtcm_reaches_peer() throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            fake_cb cb = new fake_cb();
            final int port = ss.getLocalPort();
            stream_conn c = new stream_conn("tcp", on -> tcp_conn.open("127.0.0.1", port, 2000, 10_000, on), cb, (b, n, h) -> "[]");
            c.connect();
            Socket peer = ss.accept();
            c.add_send_buffer(new byte[] {(byte) 0xd3, 0x00, 0x00});
            byte[] got = new byte[3];
            peer.setSoTimeout(3000);
            int n = 0;
            while (n < 3)
                n += peer.getInputStream().read(got, n, 3 - n);
            assertArrayEquals(new byte[] {(byte) 0xd3, 0, 0}, got);
            peer.close();
            assertTrue(cb.lost_latch.await(3, TimeUnit.SECONDS));
            join(c.m_reader);
            assertEquals(1, cb.lost.get());
        }
    }

    @Test
    public void tcp_close_wakes_the_reader_without_a_loss() throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            fake_cb cb = new fake_cb();
            final int port = ss.getLocalPort();
            stream_conn c = new stream_conn("tcp", on -> tcp_conn.open("127.0.0.1", port, 2000, 15_000, on), cb, (b, n, h) -> "[]");
            c.connect();
            try (Socket peer = ss.accept()) {
                Thread.sleep(50);
                c.close();
                join(c.m_reader);
                assertEquals(0, cb.lost.get());
            }
        }
    }

    @Test
    public void tcp_refused_fails_fast() throws Exception {
        int port;
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = ss.getLocalPort();
        }
        fake_cb cb = new fake_cb();
        final int p = port;
        stream_conn c = new stream_conn("tcp", on -> tcp_conn.open("127.0.0.1", p, 2000, 1000, on), cb, (b, n, h) -> "[]");
        try {
            c.connect();
            fail();
        } catch (IOException e) {
            // connection refused
        }
        assertEquals(0, cb.connected.get());
    }

    // ---- args ----

    @Test
    public void tcp_host_and_port_args() {
        assertEquals("192.168.4.1", tcp_conn.parse_host(" 192.168.4.1 "));
        assertEquals("gnss-bridge.local", tcp_conn.parse_host("gnss-bridge.local"));
        assertEquals("fe80::1", tcp_conn.parse_host("fe80::1"));
        assertEquals(10110, tcp_conn.parse_port(10110.0));
        assertEquals(2947, tcp_conn.parse_port("2947"));
        assertEquals(1, tcp_conn.parse_port(1));
        assertEquals(65535, tcp_conn.parse_port("65535"));
        assertEquals(9600, tcp_conn.parse_port("9600.0"));
        for (Object bad : new Object[] {null, "", "  ", "http://x", "a b", "host:10110", "-x", ".x", "x/y", 5}) {
            try {
                tcp_conn.parse_host(bad);
                fail("host " + bad);
            } catch (IllegalArgumentException e) {
                // expected
            }
        }
        for (Object bad : new Object[] {null, "", "abc", 0, -1, 65536, "70000", 1.5, Double.NaN, "1e99"}) {
            try {
                tcp_conn.parse_port(bad);
                fail("port " + bad);
            } catch (IllegalArgumentException e) {
                // expected
            }
        }
    }

    @Test
    public void source_arg() {
        assertEquals("bt", bluetooth_gnss_service.parse_source(null));
        assertEquals("bt", bluetooth_gnss_service.parse_source(""));
        assertEquals("bt", bluetooth_gnss_service.parse_source("BT"));
        assertEquals("usb", bluetooth_gnss_service.parse_source(" USB "));
        assertEquals("serial", bluetooth_gnss_service.parse_source("serial")); // WP16
        assertEquals("tcp", bluetooth_gnss_service.parse_source("tcp"));
        try {
            bluetooth_gnss_service.parse_source("i2c");
            fail();
        } catch (IllegalArgumentException e) {
            // expected
        }
    }

    @Test
    public void stream_label_checks_args() {
        HashMap<String, Object> a = new HashMap<>();
        a.put("tcp_host", "192.168.4.1");
        a.put("tcp_port", "10110");
        assertEquals("192.168.4.1:10110", bluetooth_gnss_service.stream_label("tcp", a));
        a.put("tcp_port", "x");
        try {
            bluetooth_gnss_service.stream_label("tcp", a);
            fail();
        } catch (IllegalArgumentException e) {
            // expected
        }
        HashMap<String, Object> u = new HashMap<>();
        assertEquals("USB receiver", bluetooth_gnss_service.stream_label("usb", u));
        u.put("usb_baud", "1234");
        try {
            bluetooth_gnss_service.stream_label("usb", u);
            fail();
        } catch (IllegalArgumentException e) {
            // expected
        }
    }

    @Test
    public void new_args_pass_tasker_overrides() {
        List<String> keys = java.util.Arrays.asList(bluetooth_gnss_service.BT_CONNECT_ARGS);
        for (String k : new String[] {"source", "usb_device_name", "usb_vendor_id", "usb_product_id", "usb_baud", "tcp_host", "tcp_port"})
            assertTrue(k, keys.contains(k));
    }

    @Test
    public void end_reasons_per_source() {
        // Bluetooth unchanged
        assertEquals(bluetooth_gnss_service.end_reason(false, true, true, "X", new IOException()),
                bluetooth_gnss_service.end_reason_for("bt", false, true, true, "X", new IOException()));
        assertEquals("Bluetooth was turned off", bluetooth_gnss_service.end_reason_for("bt", false, true, false, "X", new IOException()));
        // Bluetooth off says nothing about USB / TCP
        assertEquals("Lost the connection to X. Is it still plugged in?",
                bluetooth_gnss_service.end_reason_for("usb", false, true, false, "X", new IOException("USB device detached")));
        assertEquals("No USB permission for X. Allow USB access for it in Bluetooth GNSS.",
                bluetooth_gnss_service.end_reason_for("usb", false, false, true, "X", new SecurityException()));
        assertEquals("Could not reach X. Is it plugged in?", bluetooth_gnss_service.end_reason_for("usb", false, false, true, "X", new IOException()));
        assertEquals("Lost the connection to h:1. Is it still on and on the same network?",
                bluetooth_gnss_service.end_reason_for("tcp", false, true, true, "h:1", new SocketTimeoutException()));
        assertTrue(bluetooth_gnss_service.end_reason_for("tcp", false, false, true, "h:1", new IOException()).startsWith("Could not reach h:1."));
        assertNull(bluetooth_gnss_service.end_reason_for("tcp", true, true, true, "h:1", new IOException()));
        assertNull(bluetooth_gnss_service.end_reason_for("usb", false, true, true, "X", new InterruptedException()));
    }
}
