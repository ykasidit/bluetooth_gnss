package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Review round R3, reviewer C: the Java service over days to months. Each test failed on the
 * base (4abd9b0) for the reason its comment gives.
 */
public class test_review_r3c {

    File trace, dir;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_r3c", ".txt");
        dir = Files.createTempDirectory("rec_r3c").toFile();
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        bluetooth_gnss_service.g_mock_location_active = false;
    }

    @After
    public void close_trace() throws Exception {
        bluetooth_gnss_service.g_mock_location_active = false;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
        final File[] fs = dir.listFiles();
        if (fs != null)
            for (File f : fs)
                f.delete();
        dir.delete();
    }

    String text() throws Exception {
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    // the race seams of R2 plus a record of every broadcast that would leave the app
    public static class svc_sent extends test_review_r2c.svc_race {
        public List<String> sent;

        @Override
        void send_json_broadcast(String action, String json) {
            sent.add(action);
        }
    }

    static svc_sent sent_svc() throws Exception {
        final svc_sent svc = (svc_sent) test_review_round1.alloc(svc_sent.class);
        svc.sent = Collections.synchronizedList(new ArrayList<>());
        svc.notes = Collections.synchronizedList(new ArrayList<>());
        svc.loss_calls = new java.util.concurrent.atomic.AtomicInteger();
        svc.loss_handled = new java.util.concurrent.atomic.AtomicInteger();
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_wake_guard", new Object());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_TCP);
        test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2");
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "registered_test_providers", new java.util.HashSet<String>());
        test_review_ux3.set(svc, "providers_to_mock", new String[]{"fused", "gps", "network"});
        svc.appop = 0;
        svc.mock_opts_set(test_review_r2c.opts(true, false));
        bluetooth_gnss_service.g_mock_location_active = true; // active since an earlier fix
        svc.registered_test_providers.add("gps");
        test_review_ux3.set(svc, "m_gms_ok", true);
        return svc;
    }

    // R3-C1  bluetooth_gnss_service.setMock: R2-C1 made the provider block re-read "Send
    // positions to Android" under m_mock_lock, but the POSITION_UPDATE broadcast below it and
    // the event's mock_location_set_ts still used the copy from the top of setMock. A fix on
    // its way when the switch went off set no provider (break send) and then left the app as
    // a broadcast (R2-B: off = nothing leaves as a position), and the event said "sent"
    // (fix state 2, counted in "fixes sent"). Failed on the base: POSITION_UPDATE was sent.
    @Test
    public void r3_c1_a_fix_on_its_way_is_not_broadcast_after_send_was_turned_off() throws Exception {
        final svc_sent svc = sent_svc();
        svc.at_cep = () -> svc.mock_opts_set(test_review_r2c.opts(false, false));
        final HashMap<String, Object> p = test_review_r1.rmc_params();
        svc.onPositionUpdate(p);
        final String t = text();
        assertFalse("the fix path threw:\n" + t, t.contains("onPositionUpdate exception"));
        assertTrue("premise: the switch went off during the fix:\n" + t, t.contains("mock options: send off"));
        assertTrue("premise: the fix went through setMock: " + p.keySet(), p.containsKey("intent_pos_broadcast_ts"));
        // (the PARSED_NMEA broadcast of this fix left before setMock, while the switch was still on)
        assertFalse("a position left the app after \"Send positions to Android\" went off: " + svc.sent,
                svc.sent.contains(bluetooth_gnss_service.POSITION_UPDATE_INTENT_ACTION));
        assertFalse("the event says the fix was sent: " + p.get("mock_location_set_ts"), bluetooth_gnss_service.mock_taken(p));
        assertEquals(Boolean.TRUE, p.get("mock_send_off"));
        assertEquals("fix state: valid, sending turned off", 4, svc.m_fix_state);
    }

    // negative: with the switch left on the same fix is broadcast and reported as sent
    @Test
    public void r3_c1_with_send_on_the_fix_is_broadcast_and_reported_sent() throws Exception {
        final svc_sent svc = sent_svc();
        final HashMap<String, Object> p = test_review_r1.rmc_params();
        svc.onPositionUpdate(p);
        assertTrue(svc.sent.toString(), svc.sent.contains(bluetooth_gnss_service.POSITION_UPDATE_INTENT_ACTION));
        assertTrue(svc.sent.toString(), svc.sent.contains(bluetooth_gnss_service.PARSED_NMEA_UPDATE_INTENT_ACTION));
        assertFalse(p.containsKey("mock_send_off"));
    }

    bluetooth_gnss_service rec_svc() throws Exception {
        final bluetooth_gnss_service s = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        s.g_rfcomm_mgr = new test_rx_data.link();
        s.logfile_folder = dir;
        s.logfile_trace = trace;
        s.log_name_sdf = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US);
        s.m_log_bt_rx_log_uri = "";
        return s;
    }

    // R3-C2  bluetooth_gnss_service.rec_mark: the marker waits in m_rec_marker for the reader's
    // next bytes. A receiver that connects and drops without sending a byte (an RFCOMM link to
    // a receiver whose GNSS side is off) adds one "link back" line per reconnect and nothing
    // takes them: at a 5 s retry 17,000 lines / 1 MB a day in one String, each append copying
    // it all. Failed on the base: 5000 link-ups held 5000 lines.
    @Test
    public void r3_c2_markers_nobody_takes_are_bounded_and_the_newest_are_kept() throws Exception {
        final bluetooth_gnss_service s = rec_svc();
        assertTrue(s.rx_log_set(true));
        for (int i = 0; i < 5000; i++) {
            s.rec_link_lost();
            s.rec_link_back();
        }
        final String m = s.m_rec_marker;
        final int lines = m.split("# Bluetooth GNSS: ", -1).length - 1;
        assertEquals("marker lines waiting for the reader", track_rules.MARKERS_MAX, lines);
        assertTrue(m.length() <= track_rules.MARKERS_MAX * 80);
        // the pure rule: oldest dropped, whole lines kept, order kept
        String q = null;
        for (int i = 0; i < track_rules.MARKERS_MAX + 3; i++)
            q = track_rules.markers_add(q, "\r\n# Bluetooth GNSS: n" + i + " t\r\n");
        assertTrue(q, q.startsWith("\r\n# Bluetooth GNSS: n3 t\r\n"));
        assertTrue(q, q.endsWith("\r\n# Bluetooth GNSS: n" + (track_rules.MARKERS_MAX + 2) + " t\r\n"));
    }

    // negative: a few markers (pause, resume, link back) all reach the raw log in order
    @Test
    public void r3_c2_a_few_markers_are_all_written() throws Exception {
        final bluetooth_gnss_service s = rec_svc();
        assertTrue(s.rx_log_set(true));
        final File raw = s.logfile_rx;
        assertTrue(s.rec_pause(true));
        assertTrue(s.rec_pause(false));
        s.rec_link_lost();
        s.rec_link_back();
        final byte[] b = "$GPTXT,x*00\r\n".getBytes(StandardCharsets.US_ASCII);
        s.on_bt_rx(b, b.length);
        s.close_log_files();
        final String t = new String(Files.readAllBytes(raw.toPath()), StandardCharsets.US_ASCII);
        final int a = t.indexOf(track_rules.PAUSED), r = t.indexOf(track_rules.RESUMED), k = t.indexOf(track_rules.LINK_BACK);
        assertTrue(t, a >= 0 && r > a && k > r && t.indexOf("$GPTXT") > k);
        assertEquals("x", track_rules.markers_add("x", ""));
        assertEquals("y", track_rules.markers_add(null, "y"));
    }

    // R3-C3  rfcomm_conn_mgr.battery_step: m_batt_notifying was set before the CCCD write was
    // even sent and never taken back. A receiver that refuses the subscription (or a write
    // Android does not start) left "notifying" true: no notification ever comes and the 5 min
    // re-read is skipped for it, so Receiver details shows the level from link-up for the
    // whole session - "87 %" on a receiver about to switch off. Failed on the base: still true.
    @Test
    public void r3_c3_a_refused_battery_subscription_keeps_the_five_minute_reread() throws Exception {
        final rfcomm_conn_mgr m = (rfcomm_conn_mgr) test_review_round1.alloc(rfcomm_conn_mgr.class);
        final long now = System.nanoTime();
        m.m_batt_notifying = true; // the CCCD write for the battery level was sent
        m.m_batt_read_ns = now - ble_battery.REREAD_NS - 1;
        m.battery_step(null, ble_battery.LEVEL, null, 133); // onDescriptorWrite: refused
        assertFalse("the subscription failed, but the manager still counts on notifications", m.m_batt_notifying);
        assertTrue(ble_battery.reread_due(m.m_batt_read_ns, now, m.m_batt_notifying));
    }

    // negative: an accepted subscription stays on (no polling beside notifications)
    @Test
    public void r3_c3_an_accepted_battery_subscription_stays() throws Exception {
        final rfcomm_conn_mgr m = (rfcomm_conn_mgr) test_review_round1.alloc(rfcomm_conn_mgr.class);
        final long now = System.nanoTime();
        m.m_batt_notifying = true;
        m.m_batt_read_ns = now - ble_battery.REREAD_NS - 1;
        m.battery_step(null, ble_battery.LEVEL, null, 0);
        assertTrue(m.m_batt_notifying);
        assertFalse(ble_battery.reread_due(m.m_batt_read_ns, now, m.m_batt_notifying));
    }

    long recorded_bytes() {
        long total = 0;
        for (File f : dir.listFiles())
            if (track_rules.is_recorded_name(f.getName()))
                total += f.length();
        return total;
    }

    // R3-C4  bluetooth_gnss_service.rec_housekeeping: the space cap deletes closed recordings
    // only, and with "Maximum file size: no limit" (the default) a session's files are never
    // closed. One long session (a car tablet recording for days at 10 Hz) grew past "Space
    // for recordings: N, oldest deleted first" until 200 MB were left on the tablet, then
    // recording stopped for good. Failed on the base: one 12.5 MB file under a 4 MB cap.
    @Test
    public void r3_c4_the_space_cap_holds_in_one_long_session_without_a_file_size_limit() throws Exception {
        final bluetooth_gnss_service s = rec_svc();
        final Map<String, Object> a = new HashMap<>();
        a.put(track_rules.ARG_SPACE_MB, 4);
        s.rec_args(a);
        assertTrue(s.rx_log_set(true));
        final File first = s.logfile_rx;
        final byte[] chunk = new byte[100_000];
        Arrays.fill(chunk, (byte) 'x');
        for (int i = 0; i < 125; i++) // 12.5 MB
            s.on_bt_rx(chunk, chunk.length);
        final long total = recorded_bytes();
        assertTrue("recordings hold " + total + " bytes under a 4 MB cap", total <= 4 * track_rules.MB + 2 * chunk.length);
        // (which closed file goes first is over_cap's rule, by age: test_track_log; here they are all of one millisecond)
        assertFalse("the session went on in new files", first.equals(s.logfile_rx));
        assertTrue("the newest data is kept", s.logfile_rx.isFile() && s.logfile_rx.length() > 0);
        // the pure rule
        assertEquals(0, track_rules.roll_mb(0, 0)); // no cap: no limit stays no limit
        assertEquals(50, track_rules.roll_mb(50, 0));
        assertEquals(50, track_rules.roll_mb(0, 200));
        assertEquals(50, track_rules.roll_mb(500, 200)); // a file size the cap cannot hold
        assertEquals(100, track_rules.roll_mb(100, 200)); // the person's size fits twice: kept
        assertEquals(10, track_rules.roll_mb(10, 200));
        assertEquals(1, track_rules.roll_mb(0, 1));
    }

    // negative: without a cap and without a file size limit nothing rolls (as before)
    @Test
    public void r3_c4_no_cap_and_no_limit_keeps_one_file() throws Exception {
        final bluetooth_gnss_service s = rec_svc();
        s.rec_args(new HashMap<>());
        assertTrue(s.rx_log_set(true));
        final File first = s.logfile_rx;
        final byte[] chunk = new byte[100_000];
        Arrays.fill(chunk, (byte) 'x');
        for (int i = 0; i < 30; i++)
            s.on_bt_rx(chunk, chunk.length);
        assertEquals(first, s.logfile_rx);
        assertTrue(first.length() >= 3_000_000);
    }
}
