package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// Review round R23, reviewer B: the core path (sentences -> the real parser over JNI -> the
// real on_read_object) for a receiver that sends each system's GSA twice, and what the
// notification and the alarms read over a 10 Hz drive.
public class test_review_r23b {

    static final String RMC = "GNRMC,0955%02d.%d0,%s,2733.35607,S,15302.15703,E,12.042,084.4,240719,,,%s";
    static final String GGA = "GNGGA,0955%02d.%d0,2733.35607,S,15302.15703,E,1,13,0.60,33.0,M,-13.0,M,,";
    static final String GGA_NONE = "GNGGA,0955%02d.%d0,,,,,0,00,99.99,,,,,,";
    static final String GST = "GNGST,0955%02d.%d0,1.8,,,,0.30,0.40,0.90";
    // one epoch of gpsd test/daemon/st-teseo-liv4f.log: every system twice, the second a part
    // of the first; that epoch's GGA says 13 = 3 GPS + 3 Galileo + 7 BeiDou
    static final String[] TESEO = {
        "GNGSA,A,3,27,08,07,,,,,,,,,,2.5,1.7,1.8,1",
        "GNGSA,A,3,24,16,25,,,,,,,,,,2.5,1.7,1.8,3",
        "GNGSA,A,3,44,34,25,11,19,23,38,,,,,,2.5,1.7,1.8,4",
        "GNGSA,A,3,27,08,,,,,,,,,,,2.5,1.7,1.8,1",
        "GNGSA,A,3,24,16,25,,,,,,,,,,2.5,1.7,1.8,3",
        "GNGSA,A,3,34,25,38,,,,,,,,,,2.5,1.7,1.8,4",
    };

    static void feed(bluetooth_gnss_service svc, String body) throws Exception {
        test_review_r20b.feed(svc, test_review_r20b.nmea(body));
    }

    static void rmc(test_review_r20b.svc_b svc, int tenth, boolean valid) throws Exception {
        svc.last = null;
        svc.now_ns += 100_000_000L;
        feed(svc, String.format(RMC, tenth / 10, tenth % 10, valid ? "A" : "V", valid ? "A" : "N"));
        assertNotNull("premise: the RMC became an event (tenth " + tenth + ")", svc.last);
    }

    static void run_posted() {
        for (Runnable r : new ArrayList<>(test_review_ux5.posted))
            r.run();
        test_review_ux5.posted.clear();
    }

    // R23-B1 rust/src/nmea_parser.rs GSA: each system was counted by its last GSA only, so the
    // satellites used that are mocked (the `satellites` extra), shown and alarmed on were
    // 2 + 3 + 3 = 8 beside the receiver's own 13.
    @Test
    public void r23b1_a_system_sent_in_two_gsa_is_counted_whole() throws Exception {
        test_binary_position.native_needed();
        final test_review_r20b.svc_b svc = test_review_r20b.service();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            NativeParser.reset();
            for (int i = 0; i < 3; i++) {
                rmc(svc, i * 10, true);
                feed(svc, String.format(GGA, i, 0));
                for (String g : TESEO)
                    feed(svc, g);
            }
            rmc(svc, 30, true);
            final Map<String, Object> ev = svc.last;
            assertTrue("premise: a fix event", ev.get("lat") instanceof Number);
            assertEquals("premise: the receiver's own count", 13, ((Number) ev.get("n_sats_used")).intValue());
            assertEquals("GPS 27, 08, 07", 3, ((Number) ev.get("GP_n_sats_used")).intValue());
            assertEquals("BeiDou 44, 34, 25, 11, 19, 23, 38", 7, ((Number) ev.get("GB_n_sats_used")).intValue());
            assertEquals("the satellites the alarm reads", 13, svc.m_alarm_vals.sats);
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
            NativeParser.reset();
        }
    }

    // Kept: a 10 Hz drive with GGA / GSA / GST at 1 Hz. The notification changes once per
    // change of state (tunnel in, tunnel out), never per epoch; a fix that comes and goes
    // faster than 5 s changes nothing; what the alarms read is the same in every epoch of a
    // steady stretch.
    @Test
    public void r23b_notification_and_alarm_values_over_a_10hz_drive() throws Exception {
        test_binary_position.native_needed();
        final test_review_r20b.svc_b svc = test_review_r20b.service();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            NativeParser.reset();
            svc.updateNotification("Sending location to your apps", "From u-blox F9P", "");
            final List<String> bad = new ArrayList<>();
            int t = 0;
            // 20 s of fix
            for (; t < 200; t++) {
                if (t % 10 == 0) {
                    feed(svc, String.format(GGA, t / 10, 0));
                    feed(svc, "GNGSA,A,3,02,05,06,09,12,17,,,,,,,1.10,0.49,0.99");
                    feed(svc, String.format(GST, t / 10, 0));
                }
                rmc(svc, t, true);
                run_posted();
                if (t >= 10) {
                    final alarm_rules.vals v = svc.m_alarm_vals;
                    if (v.sats != 6 || v.acc_h != 0.5 || !"Autonomous".equals(v.quality) || !(Math.abs(v.pdop - 1.1) < 1e-6))
                        bad.add(t + ": sats " + v.sats + " acc " + v.acc_h + " " + v.quality + " pdop " + v.pdop);
                }
            }
            assertTrue("alarm values that moved in a steady stretch: " + bad, bad.isEmpty());
            final int steady = svc.notes.size();
            assertTrue("one text for the fix type at most after the start: " + svc.notes, steady <= 2);
            assertTrue(svc.notes.toString(), svc.m_notif_title.startsWith("Sending location"));
            // 3 s where every other epoch is void (weak signal): nothing changes
            for (; t < 230; t++) {
                rmc(svc, t, t % 2 == 0);
                run_posted();
            }
            assertEquals("a fix that comes and goes writes nothing: " + svc.notes, steady, svc.notes.size());
            // a tunnel of 10 s: one change in, one out
            for (; t < 330; t++) {
                if (t % 10 == 0)
                    feed(svc, String.format(GGA_NONE, t / 10, 0));
                rmc(svc, t, false);
                run_posted();
            }
            assertEquals("one change into the tunnel: " + svc.notes, steady + 1, svc.notes.size());
            assertTrue(svc.notes.toString(), svc.m_notif_title.startsWith("No fix"));
            assertEquals("no satellites known in the tunnel", -1, svc.m_alarm_vals.sats);
            for (; t < 400; t++) {
                if (t % 10 == 0) {
                    feed(svc, String.format(GGA, t / 10, 0));
                    feed(svc, "GNGSA,A,3,02,05,06,09,12,17,,,,,,,1.10,0.49,0.99");
                    feed(svc, String.format(GST, t / 10, 0));
                }
                rmc(svc, t, true);
                run_posted();
            }
            assertTrue("out of the tunnel: the title once, the fix type once at most: " + svc.notes, svc.notes.size() <= steady + 3);
            assertTrue(svc.notes.toString(), svc.m_notif_title.startsWith("Sending location"));
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
            NativeParser.reset();
        }
    }
}
