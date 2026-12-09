package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

// Review round R20, reviewer B: what the service's own consumers (location extras, alarms, the
// corrections stream) read from a position event, source by source, through the real parser
// over JNI and the real on_read_object / onPositionUpdate.
public class test_review_r20b {

    // the real service; the finished event is read where the service finishes it
    public static class svc_b extends test_review_r19b.svc_event {
        volatile boolean ntrip_up;
        List<byte[]> to_caster; // set by service(): built without its constructor
        volatile int ntrip_starts;

        @Override
        boolean exp_allows(String id) {
            return true;
        }

        @Override
        public void start_ntrip_conn_if_specified_but_not_connected() {
            ntrip_starts++;
        }

        @Override
        public boolean is_ntrip_connected() {
            return ntrip_up;
        }

        @Override
        void caster_send(byte[] b) {
            to_caster.add(b);
        }
    }

    static svc_b service() throws Exception {
        final svc_b svc = (svc_b) test_review_round1.alloc(svc_b.class);
        svc.notes = Collections.synchronizedList(new ArrayList<>());
        svc.to_caster = Collections.synchronizedList(new ArrayList<>());
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_BT);
        test_review_ux3.set(svc, "m_dev_name", "u-blox F9P");
        svc.now_ns = 1_000_000_000_000L;
        return svc;
    }

    static void feed(bluetooth_gnss_service svc, byte[] bytes) throws Exception {
        final JSONArray a = new JSONArray(NativeParser.feed_bytes(bytes, bytes.length, 0));
        for (int i = 0; i < a.length(); i++)
            svc.on_read_object(a.getJSONObject(i));
    }

    static byte[] nmea(String body) {
        int c = 0;
        for (int i = 0; i < body.length(); i++)
            c ^= body.charAt(i);
        return ("$" + body + "*" + String.format("%02X", c & 0xff) + "\r\n").getBytes(StandardCharsets.US_ASCII);
    }

    /** NAV-SAT of the NAV-PVT epoch test_binary_position.nav_pvt writes: n GPS satellites, all used. */
    static byte[] nav_sat(int n) {
        final ByteBuffer p = test_binary_position.le(8 + 12 * n);
        p.putInt(0, 123456000);
        p.put(4, (byte) 1).put(5, (byte) n);
        for (int i = 0; i < n; i++) {
            final int b = 8 + 12 * i;
            p.put(b, (byte) 0).put(b + 1, (byte) (i + 1)).put(b + 2, (byte) 40).put(b + 3, (byte) 45);
            p.putShort(b + 4, (short) (i * 20));
            p.putInt(b + 8, 0x08);
        }
        return test_binary_position.ubx(0x01, 0x35, p.array());
    }

    static Map<String, Object> extras(Map<String, Object> ev) {
        final Object n = ev.get("n_sats");
        return location_extras.of(ev, n instanceof Number ? ((Number) n).intValue() : 0, status_readouts.pick(ev, 4.0));
    }

    // R20-B2 location_extras.java diff_status / fresh / from_receiver.
    // The extras other apps read (Eos names) were written for the NMEA state: the fix status from
    // "<talker>_fix_quality" with its "_ts", the satellites in view from "<sys>_n_sats_in_view"
    // with its "_ts", hrms / vrms only for the GST and PUBX accuracy sources. A binary position's
    // state (pvt_fix.rs) has "ANY_fix_quality", in-view counts without a "_ts" (Rust already
    // checked the NAV-SAT's age) and the frame's own hAcc / vAcc, so an RTK-fixed NAV-PVT went to
    // the other app with no diffStatus, no totalSatInView and no hrms / vrms.
    @Test
    public void r20b2_a_binary_position_carries_its_fix_status_sky_count_and_error_estimate() throws Exception {
        test_binary_position.native_needed();
        final svc_b svc = service();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            feed(svc, nav_sat(9));
            // fixType 3, gnssFixOK, carrSoln 2 (RTK fixed), hAcc 14 mm (vAcc 2.5 m in the builder)
            feed(svc, test_binary_position.nav_pvt(35.6812345, 139.7671234, 3, 0x81, 14));
            final Map<String, Object> ev = svc.last;
            assertNotNull("premise: the frame became an event", ev);
            assertEquals("premise: the parser says RTK fixed: " + ev, 4, ((Number) ev.get("ANY_fix_quality")).intValue());
            assertEquals("premise: the sky count is in the state", 9, ((Number) ev.get("GP_n_sats_in_view")).intValue());
            assertEquals("premise: the accuracy is the frame's own", status_readouts.SRC_PVT, ev.get("accuracy_h_src"));
            final Map<String, Object> x = extras(ev);
            assertEquals("diffStatus: " + x, "4", x.get("diffStatus"));
            assertEquals("totalSatInView: " + x, "9", x.get("totalSatInView"));
            assertEquals("hrms: " + x, "0.014", x.get("hrms"));
            assertEquals("vrms: " + x, "2.5", x.get("vrms"));
            assertEquals(14, x.get("satellites"));
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }

    // negative: the DOP x CEP guess is still never an RMS, also for a binary position (hAcc 0 =
    // the frame gives none), and an autonomous fix without NAV-SAT names no sky count
    @Test
    public void r20b2_a_binary_position_without_its_own_estimate_gives_no_rms() throws Exception {
        test_binary_position.native_needed();
        final svc_b svc = service();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            final byte[] fr = test_binary_position.nav_pvt(35.6812345, 139.7671234, 3, 0x01, 0);
            feed(svc, fr);
            final Map<String, Object> x = extras(svc.last);
            assertEquals("1", x.get("diffStatus"));
            assertFalse(x.toString(), x.containsKey("hrms") || x.containsKey("3drms"));
            assertFalse(x.toString(), x.containsKey("totalSatInView"));
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }

    // the NMEA state's rule is unchanged: a GGA quality older than the fix is not this fix's
    @Test
    public void r20b2_the_nmea_freshness_rule_is_unchanged() {
        final long now = 1_700_000_000_000L;
        final Map<String, Object> p = test_status_readouts.m("lat_ts", now, "lat", 48.1, "lon", 11.5, "ANY_fix_quality", "RTK",
                "GN_fix_quality", "RTK", "GN_fix_quality_ts", now - 60_000, "GP_n_sats_in_view", 9, "GP_n_sats_in_view_ts", now - 60_000);
        final Map<String, Object> x = location_extras.of(p, 9, status_readouts.pick(p, 4.0));
        assertNull(x.toString(), x.get("diffStatus"));
        assertNull(x.toString(), x.get("totalSatInView"));
    }

    // R20-B3 alarm_rules.java vals_from.
    // "Satellites used" is 0 in the fix when no sentence or frame gave a count (fix_from_params
    // sums what is there: an HNR-PVT without NAV-PVT, an NMEA receiver that sends RMC without GGA
    // / GSA). The alarm values took that 0 as a count, so "Fewer than N satellites used (now 0)"
    // alarmed for as long as such a receiver had a good fix. A fix cannot use 0 satellites:
    // 0 beside a fix is "not told".
    @Test
    public void r20b3_a_fix_without_a_satellite_count_does_not_alarm_on_zero_satellites() throws Exception {
        test_binary_position.native_needed();
        final svc_b svc = service();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            feed(svc, test_binary_position.hnr_pvt(35.68124, 139.76713, 123456040));
            assertNotNull("premise: the HNR-PVT is a position", svc.last);
            assertTrue("premise: a fix event: " + svc.last, svc.last.get("lat") instanceof Number);
            assertFalse("premise: HNR-PVT alone names no satellite count", svc.last.containsKey("n_sats_used"));
            assertEquals("unknown, never 0", -1, svc.m_alarm_vals.sats);

            // NMEA: RMC only
            NativeParser.reset();
            svc.last = null;
            feed(svc, nmea("GNRMC,095520.00,A,2733.35607,S,15302.15703,E,0.042,084.4,240719,,,A,V"));
            assertNotNull("premise: the RMC became an event", svc.last);
            assertTrue("premise: a fix event", svc.last.get("lat") instanceof Number);
            assertEquals("unknown, never 0", -1, svc.m_alarm_vals.sats);

            // a count that is told is used
            feed(svc, nmea("GNGGA,095521.00,2733.35607,S,15302.15703,E,1,07,0.60,33.0,M,-13.0,M,,"));
            feed(svc, nmea("GNRMC,095521.00,A,2733.35607,S,15302.15703,E,0.042,084.4,240719,,,A,V"));
            assertEquals(7, svc.m_alarm_vals.sats);
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }

    // R20-B4 bluetooth_gnss_service.java on_pvt.
    // The corrections stream starts at the receiver's first GGA and the receiver's GGA is what
    // the caster gets (the default "position from the receiver"). A receiver in "UBX only"
    // sends no GGA: the stream never started ("Waiting for the receiver's position (GGA)" for
    // the whole session, beside a position on screen) and a VRS caster would get no position.
    // A used binary position now starts the stream and gives the caster a GGA made from it.
    @Test
    public void r20b4_a_binary_position_starts_the_corrections_stream_and_feeds_the_caster() throws Exception {
        test_binary_position.native_needed();
        final StringBuilder lines = new StringBuilder();
        Log.logObserver = (d, level, tag, msg) -> lines.append(msg).append('\n');
        final svc_b svc = service();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            test_review_ux3.set(svc, "m_all_ntrip_params_specified", true);
            test_review_ux3.set(svc, "m_send_gga_to_ntrip", true);
            final byte[] fr = test_binary_position.nav_pvt(35.6812345, 139.7671234, 3, 0x01, 1500);
            feed(svc, fr);
            assertNotNull("premise: a position event", svc.last);
            assertEquals("the stream is asked for at the position", 1, svc.ntrip_starts);
            assertTrue("nothing goes out before the stream is up", svc.to_caster.isEmpty());
            svc.ntrip_up = true;
            feed(svc, fr);
            feed(svc, fr); // inside the interval: not again
            assertEquals("one GGA per interval", 1, svc.to_caster.size());
            final String gga = new String(svc.to_caster.get(0), StandardCharsets.US_ASCII);
            assertTrue(gga, gga.startsWith("$GPGGA,") && gga.endsWith("\r\n"));
            assertTrue("the position, in degrees and minutes: " + gga, gga.contains(",3540.87407,N,13946.02740,E,"));
            // the position never reaches the trace
            final String t = lines.toString();
            for (String v : new String[]{"3540.87407", "13946.02740", "35.6812345", "139.7671234", "35.68", "139.76"})
                assertFalse(v + " in: " + t, trace_leak.holds(t, v));

            // negative: no fix, no start and no GGA; "do not send the receiver's position" sends none
            final svc_b off = service();
            test_review_ux3.set(off, "m_all_ntrip_params_specified", true);
            test_review_ux3.set(off, "m_send_gga_to_ntrip", true);
            off.ntrip_up = true;
            feed(off, test_binary_position.nav_pvt(35.6812345, 139.7671234, 0, 0x00, 1500));
            assertEquals(0, off.ntrip_starts);
            assertTrue(off.to_caster.isEmpty());
            test_review_ux3.set(off, "m_send_gga_to_ntrip", false);
            feed(off, fr);
            assertTrue("the person chose not to send the receiver's position", off.to_caster.isEmpty());
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
            Log.logObserver = null;
        }
    }

    // R20-B5 (the event's half; the screen's half is test/review_r20b_test.dart): what a binary
    // position that lost its fix hands the screen - its source, no "lat", none of the values a
    // fix has. The screen must take that as "unknown now", as it does for a Qstarz packet.
    @Test
    public void r20b5_a_binary_position_without_a_fix_is_an_event_without_lat_height_or_accuracy() throws Exception {
        test_binary_position.native_needed();
        final svc_b svc = service();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            feed(svc, test_binary_position.nav_pvt(35.6812345, 139.7671234, 3, 0x01, 14));
            assertNotNull("premise: a fix first: " + svc.last, svc.last.get("accuracy_h_m"));
            svc.last = null;
            feed(svc, test_binary_position.nav_pvt(35.6812345, 139.7671234, 0, 0x00, 0));
            final Map<String, Object> ev = svc.last;
            assertNotNull("the lost fix reaches the screen as an event", ev);
            assertNotNull(ev.toString(), ev.get("pvt_source"));
            for (String k : new String[]{"lat", "fix_status", "accuracy_h_m", "ANY_alt"})
                assertFalse(k + ": " + ev, ev.containsKey(k));
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }
}
