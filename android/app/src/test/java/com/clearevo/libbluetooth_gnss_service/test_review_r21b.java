package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

// Review round R21, reviewer B: the plain NMEA receiver's satellites used, from the sentences
// through the real parser over JNI and the real on_read_object / onPositionUpdate to what the
// alarms, the screen and the recording read.
public class test_review_r21b {

    static final String RMC = "GNRMC,0955%02d.00,A,2733.35607,S,15302.15703,E,12.042,084.4,240719,,,%s";
    static final String GGA = "GNGGA,0955%02d.00,2733.35607,S,15302.15703,E,%d,%02d,0.60,33.0,M,-13.0,M,,";
    // NMEA 4.0: one $GNGSA per system, no system ID
    static final String GSA_GPS = "GNGSA,A,3,02,05,06,09,12,17,,,,,,,1.10,0.49,0.99";
    static final String GSA_GLO = "GNGSA,A,3,66,67,78,79,,,,,,,,,1.10,0.49,0.99";
    static final String GSA_NONE = "GNGSA,A,1,,,,,,,,,,,,,1.10,0.49,0.99";

    static void feed(bluetooth_gnss_service svc, String body) throws Exception {
        test_review_r20b.feed(svc, test_review_r20b.nmea(body));
    }

    // R21-B2 alarm_rules.java vals_from (a regression of R20-B3 on the NMEA path).
    // R20-B3 made every 0 "not told", because the fix path gives 0 when no sentence named a
    // count. But a GGA that says 00 is a count: a dead-reckoning receiver in a tunnel keeps a
    // valid fix (RMC status A with mode E, GGA quality 6: the dead-reckoning flags of NMEA 0183,
    // cited from memory, not re-read for this round) while its GGA says 00 satellites, and
    // "Fewer than N satellites used" is the alarm for exactly that. It read "unknown" and never fired.
    @Test
    public void r21b2_zero_satellites_the_receiver_names_is_a_count() throws Exception {
        test_binary_position.native_needed();
        final test_review_r20b.svc_b svc = test_review_r20b.service();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            NativeParser.reset();
            feed(svc, String.format(GGA, 20, 6, 0));
            feed(svc, String.format(RMC, 20, "E"));
            assertNotNull("premise: the RMC became an event", svc.last);
            assertTrue("premise: a fix event: " + svc.last, svc.last.get("lat") instanceof Number);
            assertEquals("premise: the GGA's count is in the state", 0, ((Number) svc.last.get("n_sats_used")).intValue());
            assertEquals("premise: the fix carries it", 0, ((Number) svc.last.get("n_sats")).intValue());
            assertEquals("00 from the receiver is a count, not 'not told'", 0, svc.m_alarm_vals.sats);

            // and the rule fires on it
            final Map<String, Object> a = new HashMap<>();
            a.put(alarm_rules.K_SATS_MIN, 4);
            final alarm_rules.cfg c = alarm_rules.from_args(a);
            final alarm_rules.state st = new alarm_rules.state();
            final alarm_rules.vals v = svc.m_alarm_vals;
            final long t0 = 1_000_000_000_000L;
            boolean on = false;
            for (int i = 0; i <= 5 && !on; i++) {
                final long now = t0 + i * 1_000_000_000L;
                final alarm_rules.vals fresh = new alarm_rules.vals(now, v.quality, v.acc_h, v.pdop, v.diff_age, v.sats);
                final alarm_rules.outcome o = alarm_rules.step(st, c, new alarm_rules.inputs(now, 1, 0, 0, true, t0 - 60_000_000_000L, true,
                        false, now, false, false, Double.NaN, fresh));
                for (alarm_rules.item it : o.view)
                    on |= alarm_rules.SATS.equals(it.id);
            }
            assertTrue("'Fewer than 4 satellites used' holds at 0", on);

            // what R20-B3 fixed stays: a fix with no count anywhere is unknown
            NativeParser.reset();
            feed(svc, String.format(RMC, 30, "A"));
            assertTrue("premise: a fix event", svc.last.get("lat") instanceof Number);
            assertEquals("no sentence named a count", -1, svc.m_alarm_vals.sats);
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
            NativeParser.reset();
        }
    }

    // R21-B1 (rust/src/nmea_parser.rs, the GSA branch) seen from the service: an NMEA 4.0
    // receiver whose GLONASS satellites leave the fix kept the old GLONASS count in the sum
    // the fix, the screen, the CSV row and the alarm read.
    @Test
    public void r21b1_the_fix_counts_only_the_satellites_used_now() throws Exception {
        test_binary_position.native_needed();
        final test_review_r20b.svc_b svc = test_review_r20b.service();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            NativeParser.reset();
            for (String s : new String[]{String.format(GGA, 20, 1, 10), GSA_GPS, GSA_GLO, String.format(RMC, 20, "A")})
                feed(svc, s);
            assertEquals("premise: 6 GPS + 4 GLONASS", 10, ((Number) svc.last.get("n_sats")).intValue());
            assertEquals(10, svc.m_alarm_vals.sats);
            for (String s : new String[]{String.format(GGA, 21, 1, 6), GSA_GPS, GSA_NONE, String.format(RMC, 21, "A")})
                feed(svc, s);
            assertEquals("GLONASS left the fix: 6 GPS", 6, ((Number) svc.last.get("n_sats")).intValue());
            assertEquals(6, svc.m_alarm_vals.sats);
            // dead reckoning: no satellite in any system
            for (String s : new String[]{String.format(GGA, 22, 6, 0), GSA_NONE, GSA_NONE, String.format(RMC, 22, "E")})
                feed(svc, s);
            assertTrue("premise: still a fix event", svc.last.get("lat") instanceof Number);
            assertEquals(0, ((Number) svc.last.get("n_sats")).intValue());
            assertEquals(0, svc.m_alarm_vals.sats);
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
            NativeParser.reset();
        }
    }

    // R21-B3 bluetooth_gnss_service.java SATS_USED_KEYS / rust nmea_parser.rs system ID 6.
    // The fix's satellites used is the sum of the per-system GSA counts. NavIC's count (talker
    // GI, or system ID 6 in a $GNGSA of NMEA 0183 v4.11) was not in the sum: a receiver that uses
    // NavIC satellites showed, recorded and sent too few.
    @Test
    public void r21b3_navic_satellites_are_counted() throws Exception {
        final Map<String, Object> p = new HashMap<>();
        p.put("lat_ts", 1_700_000_000_000L);
        p.put("lat", 13.7);
        p.put("lon", 100.5);
        p.put("status", "Autonomous");
        p.put("n_sats_used", 12); // a GGA that stops at 12
        p.put("GP_n_sats_used", 9);
        p.put("GL_n_sats_used", 5);
        bluetooth_gnss_service.fix f = bluetooth_gnss_service.fix_from_params(p, 4.0, bluetooth_gnss_service.SATS_USED_KEYS);
        assertEquals("premise: the sum of the per-system counts", 14, f.n_sats);
        p.put("GI_n_sats_used", 3);
        f = bluetooth_gnss_service.fix_from_params(p, 4.0, bluetooth_gnss_service.SATS_USED_KEYS);
        assertEquals("NavIC's satellites are used too", 17, f.n_sats);

        // through the parser: a $GNGSA with system ID 6
        test_binary_position.native_needed();
        final test_review_r20b.svc_b svc = test_review_r20b.service();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            NativeParser.reset();
            for (String s : new String[]{String.format(GGA, 20, 1, 8), GSA_GPS + ",1", "GNGSA,A,3,02,05,,,,,,,,,,,1.10,0.49,0.99,6",
                    String.format(RMC, 20, "A")})
                feed(svc, s);
            assertEquals("6 GPS + 2 NavIC", 8, ((Number) svc.last.get("n_sats")).intValue());
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
            NativeParser.reset();
        }
    }
}
