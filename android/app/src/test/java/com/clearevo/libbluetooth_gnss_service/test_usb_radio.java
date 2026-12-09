package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;

import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** WP16 corrections from a USB serial radio (experimental usb_radio): rules, the feed loop, the service. */
public class test_usb_radio {

    @After
    public void tidy() {
        Log.logObserver = null;
    }

    static HashMap<String, Object> args(Object... kv) {
        final HashMap<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2)
            m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    // ---- pure ----

    @Test
    public void the_choice_and_its_settings() {
        assertFalse(usb_radio.chosen(args()));
        assertFalse(usb_radio.chosen(null));
        assertFalse(usb_radio.chosen(args(usb_radio.ARG_SRC, "ntrip")));
        assertNull(usb_radio.from_args(args(usb_radio.ARG_SRC, "ntrip")));
        final usb_radio.cfg c = usb_radio.from_args(args(usb_radio.ARG_SRC, " usb_radio ", usb_radio.ARG_VID, "0x0403", usb_radio.ARG_PID, "24577",
                usb_radio.ARG_BAUD, "57600", usb_radio.ARG_PORT, "1"));
        assertEquals(0x0403, c.vid);
        assertEquals(24577, c.pid);
        assertEquals(57600, c.baud);
        assertEquals(1, c.port);
        assertEquals(9600, usb_radio.from_args(args(usb_radio.ARG_SRC, "usb_radio", usb_radio.ARG_NAME, "/dev/bus/usb/001/004")).baud);
        for (HashMap<String, Object> bad : List.of(
                args(usb_radio.ARG_SRC, "usb_radio"), // nothing named: could be the receiver
                args(usb_radio.ARG_SRC, "usb_radio", usb_radio.ARG_VID, "70000"),
                args(usb_radio.ARG_SRC, "usb_radio", usb_radio.ARG_VID, "1027", usb_radio.ARG_BAUD, "9601"),
                args(usb_radio.ARG_SRC, "usb_radio", usb_radio.ARG_VID, "1027", usb_radio.ARG_PORT, "9"))) {
            try {
                usb_radio.from_args(bad);
                fail(bad.toString());
            } catch (IllegalArgumentException expected) {
                // refused
            }
        }
    }

    @Test
    public void the_radio_is_never_the_receiver() {
        final List<usb_serial_conn.dev_info> devs = List.of(new usb_serial_conn.dev_info("/dev/bus/usb/001/002", 0x1546, 0x01a9),
                new usb_serial_conn.dev_info("/dev/bus/usb/001/003", 0x0403, 0x6001));
        final usb_radio.cfg radio = usb_radio.from_args(args(usb_radio.ARG_SRC, "usb_radio", usb_radio.ARG_VID, "1027", usb_radio.ARG_PID, "24577"));
        assertEquals(1, usb_radio.find(devs, radio, "/dev/bus/usb/001/002"));
        assertEquals(1, usb_radio.find(devs, radio, null));
        final usb_radio.cfg same = usb_radio.from_args(args(usb_radio.ARG_SRC, "usb_radio", usb_radio.ARG_VID, "5446"));
        assertEquals("the radio chosen is the receiver: not used", -1, usb_radio.find(devs, same, "/dev/bus/usb/001/002"));
        assertEquals(-1, usb_radio.find(List.of(), radio, null));
        assertEquals(-1, usb_radio.find(devs, null, null));
        // two radios of one model: the name picks
        final List<usb_serial_conn.dev_info> two = List.of(new usb_serial_conn.dev_info("/a", 0x0403, 0x6001), new usb_serial_conn.dev_info("/b", 0x0403, 0x6001));
        final usb_radio.cfg named = usb_radio.from_args(args(usb_radio.ARG_SRC, "usb_radio", usb_radio.ARG_NAME, "/b", usb_radio.ARG_VID, "1027"));
        assertEquals(1, usb_radio.find(two, named, null));
        assertEquals("its name is the receiver's: the other one of the model", 0, usb_radio.find(two, named, "/b"));
    }

    @Test
    public void reasons() {
        assertEquals(usb_radio.WHY_NO_PERMISSION, usb_radio.why(new SecurityException("no USB permission for this device")));
        assertEquals(usb_radio.WHY_NOT_FOUND, usb_radio.why(new IOException(usb_radio.WHY_NOT_FOUND)));
        assertEquals(usb_radio.WHY_SAME, usb_radio.why(new IOException(usb_radio.WHY_SAME)));
        assertEquals(usb_radio.WHY_ENDED, usb_radio.why(new EOFException("x")));
        assertEquals(usb_radio.WHY_FAILED, usb_radio.why(new IOException("USB read failed 10 times in a row")));
        assertEquals(usb_radio.WHY_FAILED, usb_radio.why(null));
        for (String w : new String[] {usb_radio.WHY_OFF, usb_radio.WHY_NOT_FOUND, usb_radio.WHY_NO_PERMISSION, usb_radio.WHY_SAME, usb_radio.WHY_FAILED, usb_radio.WHY_ENDED, usb_radio.WHY_BAD_ARGS})
            assertFalse("Japanese for " + w, w.equals(ui_text.t_in(ui_text.JA, w)));
    }

    // ---- the loop ----

    static final class source {
        final PipedOutputStream to;
        final stream_conn.pair pair;
        final AtomicInteger closes = new AtomicInteger();

        source() throws IOException {
            final PipedInputStream in = new PipedInputStream(1 << 16);
            to = new PipedOutputStream(in);
            pair = new stream_conn.pair(in, OutputStream.nullOutputStream(), () -> {
                closes.incrementAndGet();
                in.close();
                to.close();
            });
        }
    }

    static final class rec implements corr_feed.sink {
        final ByteArrayOutputStream got = new ByteArrayOutputStream();
        final List<String> states = new CopyOnWriteArrayList<>();

        public synchronized void data(byte[] b) {
            got.write(b, 0, b.length);
        }

        public void state(boolean up, Exception why) {
            states.add(up ? "up" : why == null ? "stopped" : "down " + why.getClass().getSimpleName());
        }

        synchronized byte[] bytes() {
            return got.toByteArray();
        }
    }

    @Test(timeout = 10000)
    public void bytes_flow_a_failure_is_retried_and_stop_ends_it() throws Exception {
        final List<source> opened = new CopyOnWriteArrayList<>();
        final AtomicInteger tries = new AtomicInteger();
        final rec r = new rec();
        final corr_feed f = corr_feed.start("t", () -> {
            if (tries.incrementAndGet() == 1)
                throw new IOException("not plugged in");
            final source s = new source();
            opened.add(s);
            return s.pair;
        }, r, 50);
        assertTrue(test_ntrip_parity.wait_for(() -> opened.size() == 1, 3000));
        final byte[] rtcm = {(byte) 0xd3, 0x00, 0x13, 0x3e, (byte) 0xd0};
        opened.get(0).to.write(rtcm);
        opened.get(0).to.flush();
        assertTrue(test_ntrip_parity.wait_for(() -> r.bytes().length == 5, 3000));
        assertTrue(Arrays.equals(rtcm, r.bytes()));
        opened.get(0).to.close(); // the radio unplugged: the read ends
        assertTrue("opened again", test_ntrip_parity.wait_for(() -> opened.size() == 2, 3000));
        corr_feed.stop(f, 2000);
        assertFalse(f.thread.isAlive());
        assertEquals("closed once on stop", 1, opened.get(1).closes.get());
        assertEquals(List.of("down IOException", "up", "down EOFException", "up", "stopped"), r.states);
        corr_feed.stop(f, 10); // twice is nothing
    }

    @Test(timeout = 10000)
    public void stop_during_the_wait_and_during_the_open() throws Exception {
        final rec r = new rec();
        final corr_feed f = corr_feed.start("t", () -> {
            throw new IOException("refused");
        }, r, 60_000);
        assertTrue(test_ntrip_parity.wait_for(() -> !r.states.isEmpty(), 3000));
        final long t0 = System.nanoTime();
        corr_feed.stop(f, 2000);
        assertFalse("the 60 s wait woke", f.thread.isAlive());
        assertTrue((System.nanoTime() - t0) < 2_000_000_000L);

        final source s = new source();
        final java.util.concurrent.CountDownLatch opening = new java.util.concurrent.CountDownLatch(1), go = new java.util.concurrent.CountDownLatch(1);
        final rec r2 = new rec();
        final corr_feed g = corr_feed.start("t2", () -> {
            opening.countDown();
            while (true) { // an open that does not answer interrupts (a USB stack)
                try {
                    go.await();
                    break;
                } catch (InterruptedException ignored) {
                    // keeps opening
                }
            }
            return s.pair;
        }, r2, 50);
        opening.await();
        final Thread stopper = new Thread(() -> corr_feed.stop(g, 3000));
        stopper.start();
        Thread.sleep(100);
        go.countDown();
        stopper.join(5000);
        assertFalse(g.thread.isAlive());
        assertEquals("a source opened after stop is closed", 1, s.closes.get());
        assertFalse("never told up", r2.states.contains("up"));
    }

    // ---- the service ----

    public static class svc_radio extends bluetooth_gnss_service {
        volatile boolean allow;
        volatile source src;
        AtomicInteger opens;

        @Override
        boolean exp_allows(String id) {
            return allow || !experimental.USB_RADIO.equals(id);
        }

        @Override
        public Context getApplicationContext() {
            return null;
        }

        @Override
        stream_conn.pair radio_open(Context ctx, usb_radio.cfg c, String rx_dev) throws Exception {
            opens.incrementAndGet();
            final source s = new source();
            src = s;
            return s.pair;
        }
    }

    static svc_radio svc(boolean allow) throws Exception {
        final svc_radio s = (svc_radio) test_review_round1.alloc(svc_radio.class);
        test_review_ux3.set(s, "m_wake_guard", new Object());
        test_review_ux3.set(s, "m_mock_lock", new Object());
        s.allow = allow;
        s.opens = new AtomicInteger();
        return s;
    }

    static final Map<String, Object> RADIO = args(usb_radio.ARG_SRC, "usb_radio", usb_radio.ARG_VID, "1027", bluetooth_gnss_service.NTRIP_ARG_HOST, "caster.invalid",
            bluetooth_gnss_service.NTRIP_ARG_PORT, "2101", bluetooth_gnss_service.NTRIP_ARG_MOUNTPOINT, "M");

    @Test(timeout = 10000)
    public void the_radio_feeds_the_receiver_counted_like_ntrip_and_ntrip_is_not_started() throws Exception {
        final svc_radio s = svc(true);
        final test_ntrip_parity.send_link link = new test_ntrip_parity.send_link();
        s.g_rfcomm_mgr = link;
        s.ntrip_session(RADIO);
        assertTrue("premise: the caster is set up", s.m_all_ntrip_params_specified);
        s.radio_start();
        assertTrue(test_ntrip_parity.wait_for(() -> s.m_radio_up, 3000));
        // an RTCM 1005 frame (CRC24Q checked by ntrip_stats through rx_frames)
        final byte[] rtcm = test_ntrip_parity_rtcm();
        s.src.to.write(rtcm);
        s.src.to.flush();
        assertTrue(test_ntrip_parity.wait_for(() -> !link.sent.isEmpty(), 3000));
        assertTrue(Arrays.equals(rtcm, link.sent.get(0)));
        final HashMap<String, Object> st = s.ntrip_status();
        assertEquals(true, st.get("connected"));
        assertEquals("usb_radio", st.get("corr_source"));
        assertEquals(1, ((Map<?, ?>) st.get("types")).size());
        // the radio is the only source: none of the caster's rows reach the screen (merge with WP14)
        for (String k : new String[] {"session_on", "host", "port", "mount", "tls", "gga_reason", "retry_s", "kept_away_s", "reason"})
            assertFalse(k, st.containsKey(k));
        assertTrue("the shared stats feed the stream summary and RTK check", st.containsKey("up_s"));
        assertTrue(s.corrections_up());
        s.start_ntrip_conn_if_specified_but_not_connected();
        assertNull("one corrections source: NTRIP is not started", s.m_ntrip_conn_mgr);
        s.radio_start();
        assertEquals("a second link-up does not open it twice", 1, s.opens.get());
        s.radio_stop();
        assertFalse(s.corrections_up());
        assertEquals(1, s.src.closes.get());
    }

    // WP16 x WP17: the local caster / NTRIP server carry the receiver's OWN RTCM (on_bt_rx), never
    // corrections coming in (radio or caster): a rover's input re-served as a base would mislabel the base
    @Test(timeout = 20000)
    public void radio_rtcm_goes_to_the_receiver_not_to_the_local_caster() throws Exception {
        final int port = test_wp17_outputs.free_caster_port();
        final Map<String, Object> a = new HashMap<>();
        a.put(ntrip_server_rules.ARG_CASTER_ON, true);
        a.put(ntrip_server_rules.ARG_CASTER_PORT, String.valueOf(port));
        out_extra.start_shared(a, id -> true, false);
        final ntrip_server.state ns = out_extra.NS.get();
        try {
            test_wp17_outputs.wait_for("caster", () -> ns != null && "listening".equals(ns.caster_state), 5000);
            final svc_radio s = svc(true);
            final test_ntrip_parity.send_link link = new test_ntrip_parity.send_link();
            s.g_rfcomm_mgr = link;
            s.ntrip_session(RADIO);
            try (java.net.Socket c = test_wp17_outputs.client(port, "GET /BTGNSS HTTP/1.0\r\n\r\n")) {
                assertEquals("ICY 200 OK", test_wp17_outputs.line(c.getInputStream()));
                while (!test_wp17_outputs.line(c.getInputStream()).isEmpty())
                    ;
                test_wp17_outputs.wait_for("joined", () -> ns.cg.sinks.size() == 1, 3000);
                out_extra.link_up();
                s.radio_start();
                assertTrue(test_ntrip_parity.wait_for(() -> s.m_radio_up, 3000));
                final byte[] rtcm = test_ntrip_parity_rtcm();
                s.src.to.write(rtcm);
                s.src.to.flush();
                assertTrue(test_ntrip_parity.wait_for(() -> !link.sent.isEmpty(), 3000));
                // the receiver's own frame, offered as on_bt_rx does, is the first thing the client reads
                final byte[] own = rtcm_cut.frame(1074, new byte[60]);
                out_extra.offer(own, own.length);
                assertTrue(Arrays.equals(own, test_wp17_outputs.read_n(c.getInputStream(), own.length)));
                s.radio_stop();
            }
        } finally {
            out_extra.stop_shared("test");
        }
    }

    @Test
    public void feature_off_opens_nothing_and_says_why() throws Exception {
        final StringBuilder lines = new StringBuilder();
        Log.logObserver = (d, level, tag, msg) -> lines.append(msg).append('\n');
        final svc_radio s = svc(false);
        s.ntrip_session(RADIO);
        s.radio_start();
        s.radio_start();
        assertEquals(0, s.opens.get());
        assertEquals(usb_radio.WHY_OFF, s.ntrip_status().get("reason"));
        assertEquals(lines.toString(), 1, lines.toString().split("USB radio: The experimental", -1).length - 1);
    }

    @Test
    public void bad_settings_open_nothing_and_ntrip_alone_is_unchanged() throws Exception {
        final svc_radio s = svc(true);
        s.ntrip_session(args(usb_radio.ARG_SRC, "usb_radio"));
        s.radio_start();
        assertEquals(0, s.opens.get());
        assertEquals(usb_radio.WHY_BAD_ARGS, s.ntrip_status().get("reason"));
        final svc_radio n = svc(true);
        n.ntrip_session(args());
        n.radio_start();
        assertEquals(0, n.opens.get());
        assertNull(n.ntrip_status().get("corr_source"));
    }

    // RTCM3 1005 with a correct CRC24Q
    static byte[] test_ntrip_parity_rtcm() {
        final byte[] body = new byte[19];
        body[0] = (byte) (1005 >> 4);
        body[1] = (byte) ((1005 & 0xf) << 4);
        final byte[] f = new byte[3 + body.length + 3];
        f[0] = (byte) 0xd3;
        f[1] = 0;
        f[2] = (byte) body.length;
        System.arraycopy(body, 0, f, 3, body.length);
        final int crc = crc24q(f, 3 + body.length);
        f[f.length - 3] = (byte) (crc >> 16);
        f[f.length - 2] = (byte) (crc >> 8);
        f[f.length - 1] = (byte) crc;
        return f;
    }

    static int crc24q(byte[] b, int n) {
        int crc = 0;
        for (int i = 0; i < n; i++) {
            crc ^= (b[i] & 0xff) << 16;
            for (int j = 0; j < 8; j++) {
                crc <<= 1;
                if ((crc & 0x1000000) != 0)
                    crc ^= 0x1864cfb;
            }
        }
        return crc & 0xffffff;
    }
}
