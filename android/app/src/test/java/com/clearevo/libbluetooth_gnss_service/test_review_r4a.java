package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;

// Review round 4, reviewer A (Dec 2026: the road trip, what a person sees).
public class test_review_r4a {

    // lat/lon as strings: the JVM's org.json getString() refuses a number, Android's converts it
    static JSONObject qstarz(int fix_status) throws Exception {
        return new JSONObject("{\"fix_status\":" + fix_status + ",\"fix_status_matched\":\"x\",\"rcr\":84,\"millisecond\":700,"
                + "\"latitude\":\"48.1\",\"longitude\":\"11.5\",\"timestamp_s\":1726303552,\"float_speed_kmh\":30.0,\"float_height_m\":500.0,"
                + "\"heading_degrees\":90.0,\"hdop\":1.0,\"vdop\":1.0,\"satellite_count_view\":12,\"satellite_count_used\":" + (fix_status >= 3 ? 9 : 0) + ","
                + "\"fix_quality\":" + (fix_status >= 3 ? 1 : 0) + ",\"battery_percent\":100}");
    }

    static test_review_r3a.svc_clock service() throws Exception {
        final test_review_r3a.svc_clock svc = (test_review_r3a.svc_clock) test_review_round1.alloc(test_review_r3a.svc_clock.class);
        svc.notes = java.util.Collections.synchronizedList(new ArrayList<>());
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_BT);
        test_review_ux3.set(svc, "m_dev_name", "QSTARZ BL-1000GT");
        svc.now_ns = 1_000_000_000_000L;
        return svc;
    }

    // R4-A4 bluetooth_gnss_service.java on_read_object, the Qstarz branch.
    // A Qstarz binary receiver in a tunnel: packets go on with fix_status below 3, nothing is
    // mocked, and the notification kept "Sending location to your apps" (R3-A4 covered only the
    // NMEA path). Driven through the real handler.
    @Test
    public void r4a4_qstarz_without_a_fix_does_not_say_sending_in_the_notification() throws Exception {
        final test_review_r3a.svc_clock svc = service();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true; // the session is sending
            svc.updateNotification("Sending location to your apps", "From QSTARZ BL-1000GT", "");
            svc.on_read_object(qstarz(3));
            // set after setMock and put_status, only when the handler did not throw on the way
            assertTrue("premise: the 3D packet was handled to its end", svc.m_alarm_vals != null);
            assertTrue("premise, a 3D fix: " + test_review_r3a.shown(svc), svc.m_notif_title.startsWith("Sending location"));
            svc.now_ns += 1_000_000_000L;
            svc.on_read_object(qstarz(1));
            assertTrue("one packet without a fix is not a tunnel: " + test_review_r3a.shown(svc), svc.m_notif_title.startsWith("Sending location"));
            for (int i = 0; i < 10; i++) {
                svc.now_ns += 1_000_000_000L;
                svc.on_read_object(qstarz(1));
            }
            final String tunnel = test_review_r3a.shown(svc);
            assertEquals("10 s of Qstarz packets without a fix and the notification reads \"" + tunnel + "\"",
                    "No fix - no location sent to your apps", svc.m_notif_title);
            final int n = svc.notes.size();
            svc.now_ns += 1_000_000_000L;
            svc.on_read_object(qstarz(2));
            test_review_r3a.shown(svc);
            assertEquals("once per change, not per packet", n, svc.notes.size());
            svc.now_ns += 1_000_000_000L;
            svc.on_read_object(qstarz(3));
            assertTrue("a fix again: " + test_review_r3a.shown(svc), svc.m_notif_title.startsWith("Sending location"));
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }

    // R4-A2 / R4-A3: what the Connecting screen needs from the running session, not from the
    // settings: its reconnect interval, and that its recording is still open over the lost link.
    @Test
    public void r4a23_session_info_is_the_running_sessions() throws Exception {
        final test_review_r3a.svc_clock svc = service();
        HashMap<String, Object> m = svc.session_info();
        assertEquals("the default when the session named none", connect_reach.DEFAULT_RECONNECT_SECS, m.get("reconnect_secs"));
        assertEquals(false, m.get("recording"));
        assertEquals(false, m.get("rec_paused"));

        final HashMap<String, Object> args = new HashMap<>();
        args.put(connect_reach.ARG_RECONNECT_SECS, 60);
        svc.reach_args(args);
        test_review_ux3.set(svc, "m_log_bt_rx_fos", new ByteArrayOutputStream());
        svc.rec_link_lost(); // the link dropped with auto-reconnect on: the files stay open
        m = svc.session_info();
        assertEquals(60, m.get("reconnect_secs"));
        assertEquals("the recording is kept over the lost link", true, m.get("recording"));
        assertTrue(svc.rec_pause(true));
        assertEquals(true, svc.session_info().get("rec_paused"));

        svc.close_log_files(); // give-up or Disconnect
        m = svc.session_info();
        assertEquals(false, m.get("recording"));
        assertEquals(false, m.get("rec_paused"));
        // garbage for the interval: the default, never 0 or a throw
        args.put(connect_reach.ARG_RECONNECT_SECS, "soon");
        svc.reach_args(args);
        assertEquals(connect_reach.DEFAULT_RECONNECT_SECS, svc.session_info().get("reconnect_secs"));
        assertFalse(svc.session_info().containsKey("logfile_location")); // never a file name
    }

    // R4-A5: the screen's Corrections section named the settings' caster and stream beside the
    // running session's "Connected, N packets". The service says which source the session uses.
    @Test
    public void r4a5_ntrip_status_names_the_sessions_source() throws Exception {
        final test_review_r3a.svc_clock svc = service();
        assertFalse("no session: nothing claimed", svc.ntrip_status().containsKey("session_on"));
        final HashMap<String, Object> a = new HashMap<>();
        a.put(bluetooth_gnss_service.NTRIP_ARG_HOST, " caster.example.org ");
        a.put(bluetooth_gnss_service.NTRIP_ARG_PORT, "2101");
        a.put(bluetooth_gnss_service.NTRIP_ARG_MOUNTPOINT, "BKK1");
        a.put(bluetooth_gnss_service.NTRIP_ARG_USER, "me");
        a.put(bluetooth_gnss_service.NTRIP_ARG_PASS, "hunter2");
        svc.ntrip_session(a);
        HashMap<String, Object> m = svc.ntrip_status();
        assertEquals(true, m.get("session_on"));
        assertEquals("caster.example.org", m.get("host"));
        assertEquals(2101, m.get("port"));
        assertEquals("BKK1", m.get("mount"));
        assertEquals(false, m.get("tls"));
        assertFalse("never the login", m.containsValue("me") || m.containsValue("hunter2"));
        // corrections off in this session, or a source that cannot be tried: off, no host
        test_review_ux3.set(svc, "m_disable_ntrip", true);
        m = svc.ntrip_status();
        assertEquals(false, m.get("session_on"));
        assertFalse(m.containsKey("host"));
        test_review_ux3.set(svc, "m_disable_ntrip", false);
        a.put(bluetooth_gnss_service.NTRIP_ARG_PORT, "not a port");
        svc.ntrip_session(a);
        m = svc.ntrip_status();
        assertEquals(false, m.get("session_on"));
        assertFalse(m.containsKey("host"));
    }
}
