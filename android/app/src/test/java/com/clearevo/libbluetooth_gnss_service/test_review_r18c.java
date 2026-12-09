package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Review round R18, reviewer C (Java service and shells).
 *
 * R18-C1: a start that opens no session (refused: its experimental feature is off; or its
 * connect thread failed before the session's corrections were read) left the phone's own
 * location requested (GPS and network, every 5 s) until the person's next Disconnect.
 * R18-C2: the UDP output kept what the receiver sent while it could not send and sent those
 * old sentences first when it could again.
 */
public class test_review_r18c {

    // ---- R18-C1 ----

    static volatile boolean s_phone_on; // the phone's location is requested
    static final AtomicInteger s_phone_starts = new AtomicInteger();
    static volatile boolean s_allow, s_thread_first;

    // the real service; the phone-location shell (LocationManager) is recorded
    public static class svc_phone extends test_review_ux9.svc9 {
        @Override
        boolean exp_allows(String id) {
            return s_allow;
        }

        @Override
        void phone_loc_start() {
            s_phone_starts.incrementAndGet();
            s_phone_on = true;
        }

        @Override
        void phone_loc_stop() {
            s_phone_on = false;
        }

        // the interleaving of R18-C1b made certain: the connect thread ends (and closes the
        // session) before the starting thread reads the session's corrections
        @Override
        void ntrip_session(Map<String, Object> args) {
            if (s_thread_first) {
                try {
                    test_review_ux9.wait_until(() -> !is_trying_bt_connect(), 10_000);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
            super.ntrip_session(args);
        }
    }

    @After
    public void tidy() {
        s_phone_on = false;
        s_phone_starts.set(0);
        s_allow = false;
        s_thread_first = false;
        bluetooth_gnss_service.g_last_end_reason = "";
        bluetooth_gnss_service.g_last_end_ts = 0;
        Log.logObserver = null;
    }

    static svc_phone svc() throws Exception {
        final svc_phone svc = (svc_phone) test_review_ux8.svc(svc_phone.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.fg = Collections.synchronizedList(new java.util.ArrayList<>());
        svc.wake = Collections.synchronizedList(new java.util.ArrayList<>());
        test_review_ux3.set(svc, "m_bdaddr", "");
        return svc;
    }

    // a Network receiver, corrections set up with "the phone's position" as the caster's GGA
    static HashMap<String, Object> args(int port) {
        final HashMap<String, Object> a = test_review_ux9.tcp_args(port, false);
        a.putAll(test_ntrip_parity.args("caster.example", 2101, "MP", ntrip_cfg.K_GGA_SRC, "phone"));
        return a;
    }

    // bluetooth_gnss_service.connect_session: connect() returned RET_EXP_OFF (no link, no
    // retry), then ntrip_session() started the phone's location for a session that does not exist
    @Test
    public void r18_c1_a_refused_start_leaves_the_phones_location_alone() throws Exception {
        try (test_review_ux9.receiver rx = new test_review_ux9.receiver()) {
            final svc_phone svc = svc();
            test_review_ux9.start(svc, args(rx.ss.getLocalPort()), 1);
            Thread.sleep(300);
            assertEquals("premise: refused, no link", experimental.refusal_text("tcp"), bluetooth_gnss_service.g_last_end_reason);
            assertEquals("premise: no link", 0, rx.peers.size());
            assertFalse("premise: no session", svc.session_live());
            assertFalse("no session: the phone's location is not left requested", s_phone_on);
            svc.close();
        }
    }

    // the connect thread failed and closed the session before ntrip_session() ran on the starter
    @Test
    public void r18_c1b_a_start_whose_link_already_failed_leaves_the_phones_location_alone() throws Exception {
        final int port;
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = ss.getLocalPort();
        } // closed: a connect to it is refused at once
        final svc_phone svc = svc();
        s_allow = true;
        s_thread_first = true;
        test_review_ux9.start(svc, args(port), 1);
        assertFalse("premise: the try ended", svc.is_trying_bt_connect());
        assertFalse("premise: no session", svc.session_live());
        assertFalse("no session: the phone's location is not left requested", s_phone_on);
        svc.close();
    }

    // guard: a start that opens its link still asks for the phone's location, and close() ends it
    @Test
    public void r18_c1_guard_a_live_session_has_the_phones_location() throws Exception {
        try (test_review_ux9.receiver rx = new test_review_ux9.receiver()) {
            final svc_phone svc = svc();
            s_allow = true;
            test_review_ux9.start(svc, args(rx.ss.getLocalPort()), 1);
            assertTrue("premise: the link opened", rx.wait_links(1, 5000));
            assertTrue("the session's caster GGA is the phone's position", s_phone_on);
            assertEquals(1, s_phone_starts.get());
            svc.close();
            assertFalse(s_phone_on);
        }
    }

    // ---- R18-C2 ----

    static String text(DatagramPacket p) {
        return new String(p.getData(), 0, p.getLength(), StandardCharsets.US_ASCII);
    }

    // out_udp_bt.offer queues whatever the sender's state; a full queue drops the NEWEST. After
    // an outage (send failed, retried every RETRY_MS) the sender began with the up to QUEUE_MAX
    // datagrams from the outage's start: positions as old as the outage, sent as if live.
    @Test
    public void r18_c2_udp_sends_nothing_from_before_an_outage_when_it_can_send_again() throws Exception {
        Log.repeat_clear();
        try (DatagramSocket rx = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            rx.setSoTimeout(3000);
            final Map<String, Object> a = new HashMap<>();
            a.put(out_udp_bt_rules.ARG_UDP_ON, true);
            a.put(out_udp_bt_rules.ARG_UDP_PORT, String.valueOf(rx.getLocalPort()));
            a.put(nmea_out_rules.ARG_SENTENCES, "GGA,RMC");
            final out_udp_bt.state s = out_udp_bt.start(out_udp_bt_rules.from_args(a));
            try {
                test_wp17_outputs.wait_for("sending", () -> "sending".equals(s.udp_state), 5000);
                final DatagramPacket p = new DatagramPacket(new byte[2048], 2048);
                byte[] l = test_wp17_outputs.ascii(test_wp17_outputs.nmea("GPGGA,before"));
                out_udp_bt.offer(s, l, l.length);
                rx.receive(p);
                assertEquals("premise: sending", test_wp17_outputs.nmea("GPGGA,before"), text(p));

                // the outage: the socket fails (as a network that went away does), the send is retried
                s.ds.close();
                l = test_wp17_outputs.ascii(test_wp17_outputs.nmea("GPGGA,lost"));
                out_udp_bt.offer(s, l, l.length);
                test_wp17_outputs.wait_for("retrying", () -> "retrying".equals(s.udp_state), 5000);
                for (int i = 0; i < out_udp_bt.QUEUE_MAX + 50; i++) {
                    l = test_wp17_outputs.ascii(test_wp17_outputs.nmea("GPGGA,old" + i));
                    out_udp_bt.offer(s, l, l.length);
                }
                test_wp17_outputs.wait_for("sending again", () -> "sending".equals(s.udp_state), out_udp_bt.RETRY_MS + 5000);
                l = test_wp17_outputs.ascii(test_wp17_outputs.nmea("GPGGA,now"));
                out_udp_bt.offer(s, l, l.length);

                int old = 0;
                boolean now = false;
                try {
                    for (int i = 0; i < out_udp_bt.QUEUE_MAX + 60 && !now; i++) {
                        p.setLength(2048);
                        rx.receive(p);
                        final String t = text(p);
                        if (t.contains("GPGGA,old"))
                            old++;
                        now |= t.contains("GPGGA,now");
                    }
                } catch (SocketTimeoutException e) {
                    // nothing more came
                }
                assertEquals("sentences from the outage sent as if live", 0, old);
                assertTrue("the first sentence after the outage goes out", now);
            } finally {
                out_udp_bt.stop(s, "test");
                assertTrue(out_udp_bt.await_end(s, 3000));
            }
        }
    }

    // ---- R18-C3 ----

    // nmea_out.sweep / out_sinks.sweep: full_since_ns is set by a dropped read and cleared only
    // by the next read that fits. A client that fell behind once and then took everything was
    // closed as "took nothing for 30 s" when the receiver sent nothing in that time (a lost
    // link while auto-reconnect keeps the output up).
    @Test
    public void r18_c3_a_client_that_caught_up_is_not_closed_when_the_receiver_goes_silent() throws Exception {
        final long t0 = 5_000_000_000L, later = t0 + nmea_out_rules.STUCK_NS + 1;
        final byte[] b = new byte[100];

        final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
        final out_sinks.group g = new out_sinks.group("btgnss_test", "test output");
        final out_sinks.sink k = new out_sinks.sink(new java.io.ByteArrayOutputStream(), () -> closed.set(true), false, null);
        g.sinks.add(k);
        for (int i = 0; i < out_sinks.QUEUE_CHUNKS_MAX + 1; i++)
            out_sinks.offer(g, b, t0);
        assertEquals("premise: one read was dropped", b.length, k.dropped.get());
        for (byte[] x; (x = k.q.poll()) != null;) // its writer sends all that waited
            k.queued.addAndGet(-x.length);
        out_sinks.sweep(g, later); // and the receiver sent nothing more
        assertFalse("a client that took everything is not closed as stuck", closed.get());

        final Map<String, Object> a = new HashMap<>();
        a.put(nmea_out_rules.ARG_SERVER, true);
        final nmea_out.state s = new nmea_out.state(nmea_out_rules.from_args(a));
        final nmea_out.sink n = new nmea_out.sink(new java.net.Socket(), false);
        s.sinks.add(n);
        for (int i = 0; i < nmea_out.QUEUE_CHUNKS_MAX + 1; i++)
            nmea_out.push(s, n, b, t0);
        assertEquals("premise: one read was dropped", b.length, n.dropped.get());
        for (byte[] x; (x = n.q.poll()) != null;)
            n.queued.addAndGet(-x.length);
        nmea_out.sweep(s, false, later);
        assertFalse("a client that took everything is not closed as stuck", n.sock.isClosed());
    }

    // guard: a client whose queue stayed full is still closed
    @Test
    public void r18_c3_guard_a_client_that_takes_nothing_is_closed() throws Exception {
        final long t0 = 5_000_000_000L, later = t0 + nmea_out_rules.STUCK_NS + 1;
        final byte[] b = new byte[100];
        final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
        final out_sinks.group g = new out_sinks.group("btgnss_test", "test output");
        final out_sinks.sink k = new out_sinks.sink(new java.io.ByteArrayOutputStream(), () -> closed.set(true), false, null);
        g.sinks.add(k);
        for (int i = 0; i < out_sinks.QUEUE_CHUNKS_MAX + 1; i++)
            out_sinks.offer(g, b, t0);
        out_sinks.sweep(g, later);
        assertTrue(closed.get());

        final Map<String, Object> a = new HashMap<>();
        a.put(nmea_out_rules.ARG_SERVER, true);
        final nmea_out.state s = new nmea_out.state(nmea_out_rules.from_args(a));
        final nmea_out.sink n = new nmea_out.sink(new java.net.Socket(), false);
        s.sinks.add(n);
        for (int i = 0; i < nmea_out.QUEUE_CHUNKS_MAX + 1; i++)
            nmea_out.push(s, n, b, t0);
        nmea_out.sweep(s, false, later);
        assertTrue(n.sock.isClosed());
    }
}
