package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Review round R19, reviewer C (Java shells).
 *
 * R19-C2: the UDP NMEA output called an outage over when its socket opened. A UDP socket opens
 * with no network at all; it is the send that fails (Wi-Fi left behind: ENETUNREACH). So for as
 * long as the network was away the loop wrote, every RETRY_MS, "udp sending to port N after
 * failing", reset the failure's count and then wrote the failure in full again: two trace lines
 * per 5 s, about 34000 a day, for one outage.
 */
public class test_review_r19c {
    final List<String> trace = Collections.synchronizedList(new ArrayList<>());

    @After
    public void tidy() {
        Log.logObserver = null;
    }

    int lines(String part) {
        int n = 0;
        synchronized (trace) {
            for (String l : trace)
                if (l.contains(part))
                    n++;
        }
        return n;
    }

    String text() {
        synchronized (trace) {
            return String.join("\n", trace);
        }
    }

    @Test
    public void r19_c2_a_udp_outage_is_told_once_not_at_every_retry() throws Exception {
        out_extra.stop_shared("test");
        nmea_out.stop_shared("test");
        Log.repeat_clear();
        Log.logObserver = (d, level, tag, msg) -> trace.add(msg);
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

                // the network is away for three retries: each new socket opens, each send fails
                // (the socket is closed under the sender, as in test_review_r18c)
                final int outage = 3;
                for (int i = 0; i < outage; i++) {
                    final DatagramSocket open = s.ds;
                    test_wp17_outputs.wait_for("a socket", () -> "sending".equals(s.udp_state) && s.ds != null && !s.ds.isClosed(),
                            out_udp_bt.RETRY_MS + 5000);
                    final long failed = s.udp_failed.get();
                    s.ds.close();
                    l = test_wp17_outputs.ascii(test_wp17_outputs.nmea("GPGGA,lost" + i));
                    out_udp_bt.offer(s, l, l.length);
                    test_wp17_outputs.wait_for("the send failed", () -> s.udp_failed.get() > failed, 5000);
                    test_wp17_outputs.wait_for("retrying", () -> "retrying".equals(s.udp_state), 5000);
                    assertTrue(open != null);
                }
                assertEquals("premise: three sends failed in a row, none succeeded between\n" + text(), outage, s.udp_failed.get());
                assertEquals("the failure is written in full once, then counted:\n" + text(), 1, lines("udp could not send"));
                assertEquals("no send succeeded: nothing says the output is sending again:\n" + text(), 0, lines("after failing"));

                // the network is back: the first send that goes out ends the outage, said once
                test_wp17_outputs.wait_for("a socket", () -> "sending".equals(s.udp_state), out_udp_bt.RETRY_MS + 5000);
                l = test_wp17_outputs.ascii(test_wp17_outputs.nmea("GPGGA,now"));
                out_udp_bt.offer(s, l, l.length);
                p.setLength(2048);
                rx.receive(p);
                assertEquals(test_wp17_outputs.nmea("GPGGA,now"), new String(p.getData(), 0, p.getLength(), java.nio.charset.StandardCharsets.US_ASCII));
                test_wp17_outputs.wait_for("told", () -> lines("after failing") == 1, 3000);
                assertTrue("with how often it failed:\n" + text(), text().contains("after failing (" + outage + " tries)"));
            } finally {
                out_udp_bt.stop(s, "test");
                assertTrue(out_udp_bt.await_end(s, 3000));
            }
        }
    }
}
