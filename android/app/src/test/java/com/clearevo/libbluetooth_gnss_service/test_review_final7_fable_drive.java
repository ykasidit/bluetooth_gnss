package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Final review round 7 (reviewer Fable), a guard, not a finding: ONE drive from receiver bytes (NMEA sentences on
 * the link) through the real service (its connect thread, auto-reconnect loop, watch loop, fix path, recording),
 * the Rust parser and the Rust view over JNI, to the message MainActivity.pump_once would post to the page
 * ({"k":"view","link":...,"view":...}, sent when web_logic.send_due says the version moved). Real time (the view's
 * clock is the phone's): about 95 s. A road trip with a tunnel, a silent receiver, a lost link and its reconnect,
 * the trip figures started again, "Send positions to Android" off, the person's Disconnect; then a DEMO replay
 * shown here only (a second session: no track of the first), a receiver that sends GGA only, and one fix every 5 s.
 * It passes on 6243e32. On a JVM no Android provider takes a position, so a fix with sending on is "notSent"
 * ("Android did not take the position"): the "sending" state itself is test_review_p45_view_session's.
 * FINAL7_DUMP=/abs/file writes every posted state.
 */
public class test_review_final7_fable_drive {

    // Android's org.json gives a Double for a number with a point or exponent; the JVM's gives a BigDecimal, which
    // view_feed would write as a whole number. The phone's types, so the view gets what it gets on a phone.
    static Object phone(Object v) {
        if (v instanceof java.math.BigDecimal || v instanceof java.math.BigInteger)
            return ((Number) v).doubleValue();
        if (v instanceof Map<?, ?> map) {
            final HashMap<String, Object> m = new HashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet())
                m.put(String.valueOf(e.getKey()), phone(e.getValue()));
            return m;
        }
        if (v instanceof List<?> list) {
            final ArrayList<Object> l = new ArrayList<>();
            for (Object x : list)
                l.add(phone(x));
            return l;
        }
        return v;
    }

    public static class svc_phone extends test_review_r24b.svc_car {
        @Override
        @SuppressWarnings("unchecked")
        public void onPositionUpdate(HashMap<String, Object> p) {
            super.onPositionUpdate((HashMap<String, Object>) phone(p));
        }
    }

    final test_review_r24b h = new test_review_r24b();
    boolean ok0;
    final StringBuilder dump = new StringBuilder();

    @Before
    public void open() throws Exception {
        h.open();
        ok0 = view_feed.native_ok;
        view_feed.native_ok = true;
        NativeParser.view_reset(3);
    }

    @After
    public void close() throws Exception {
        view_feed.native_ok = ok0;
        h.close();
        final String out = System.getenv("FINAL7_DUMP");
        if (out != null)
            java.nio.file.Files.write(java.nio.file.Paths.get(out), dump.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    svc_phone svc(String source) throws Exception {
        return svc(svc_phone.class, source);
    }

    svc_phone svc(Class<? extends svc_phone> c, String source) throws Exception {
        final svc_phone svc = (svc_phone) test_review_ux8.svc(c, source);
        svc.appop = test_review_ux7.svc7.APPOP_ALLOWED;
        svc.links = java.util.Collections.synchronizedList(new ArrayList<>());
        svc.receiver_on = true;
        svc.logfile_folder = h.dir;
        svc.logfile_trace = h.trace;
        svc.log_name_sdf = new java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US);
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        test_review_ux3.set(svc, "m_reconnect_ms_test", 1500L);
        test_review_ux3.set(svc, "m_created_ns", System.nanoTime());
        test_review_ux3.set(svc, "m_device_cep", 5.0);
        test_review_ux3.set(svc, "providers_to_mock", new String[]{bluetooth_gnss_service.FUSED_PROVIDER, bluetooth_gnss_service.GPS_PROVIDER, bluetooth_gnss_service.NETWORK_PROVIDER});
        test_review_ux3.set(svc, "registered_test_providers", new java.util.HashSet<String>());
        return svc;
    }

    // ---- what MainActivity.pump_once posts
    long sent_version = -1, sent_ns;
    String sent_link = "";

    JSONObject post(bluetooth_gnss_service s) throws Exception {
        final long v = NativeParser.view_version();
        final String l = com.clearevo.bluetooth_gnss.web_logic.link_state(true, s.is_bt_connected(), s.is_trying_bt_connect(), s.is_auto_reconnecting());
        if (!l.equals(sent_link))
            sent_version = -1;
        final long now = System.nanoTime();
        if (!com.clearevo.bluetooth_gnss.web_logic.send_due(v, sent_version, now, 0, true, true))
            return null;
        final JSONObject m = new JSONObject("{\"k\":\"view\",\"link\":\"" + l + "\",\"view\":" + NativeParser.view_json() + "}");
        sent_version = v;
        sent_ns = now;
        sent_link = l;
        return m;
    }

    String link = "";

    /** The state the page has after this step: MainActivity must have had something to post. */
    JSONObject note(String step, bluetooth_gnss_service s) throws Exception {
        final JSONObject m = post(s);
        assertNotNull(step + ": the view's version (or the link) moved, so MainActivity posts a state", m);
        link = m.getString("link");
        final JSONObject v = m.getJSONObject("view");
        final JSONObject p = v.getJSONObject("params");
        dump.append(step).append(": link=").append(m.getString("link")).append(" send=").append(v.getJSONObject("send"))
                .append(" line=").append(v.getJSONObject("mock_line")).append(" poslive=").append(v.get("position_live"))
                .append(" pos=").append(v.getJSONObject("pos")).append(" sats=").append(v.getJSONObject("sats").getJSONArray("list").length())
                .append(" stale=").append(v.getJSONObject("sats").get("stale")).append(" no_gsv=").append(v.getJSONObject("sats").get("no_gsv"))
                .append(" used=").append(v.getJSONObject("sats").get("used_prns"))
                .append(" track=").append(v.getJSONObject("track")).append(" trip=").append(v.getJSONObject("trip"))
                .append(" samples=").append(v.getJSONObject("samples")).append(" held=").append(v.get("held_kmh")).append('\n');
        dump.append("    params: ");
        final java.util.TreeSet<String> ks = new java.util.TreeSet<>();
        for (java.util.Iterator<String> it = p.keys(); it.hasNext();)
            ks.add(it.next());
        for (String k : ks)
            if (!"".equals(p.opt(k)))
                dump.append(k).append('=').append(p.get(k)).append(' ');
        dump.append('\n');
        return v;
    }

    static String state(JSONObject v) throws Exception {
        return v.getJSONObject("send").getString("state");
    }

    static int track_n(JSONObject v) throws Exception {
        return v.getJSONObject("track").getInt("n");
    }

    static double trip_m(JSONObject v) throws Exception {
        return v.getJSONObject("trip").getDouble("distance_m");
    }

    /** One epoch from the receiver: the view's version moves with it (a state for the page), whatever the tick does. */
    static void rx(bluetooth_gnss_service svc, String nmea) throws Exception {
        final long v0 = NativeParser.view_version();
        test_review_r24b.feed(svc, nmea);
        assertTrue("an epoch with an RMC moves the view's version", NativeParser.view_version() > v0);
    }

    static String hms(long t_ms, int dec) {
        final ZonedDateTime z = Instant.ofEpochMilli(t_ms).atZone(ZoneOffset.UTC);
        return String.format(Locale.ROOT, "%02d%02d%02d", z.getHour(), z.getMinute(), z.getSecond()) + (dec > 0 ? String.format(Locale.ROOT, ".%02d", (t_ms % 1000) / 10) : "");
    }

    static String date(long t_ms) {
        final ZonedDateTime z = Instant.ofEpochMilli(t_ms).atZone(ZoneOffset.UTC);
        return String.format(Locale.ROOT, "%02d%02d%02d", z.getDayOfMonth(), z.getMonthValue(), z.getYear() % 100);
    }

    static double lat_at(long t_ms, long t0) {
        return 48.0 + (t_ms - t0) / 1000.0 * 20.0 / 111_320.0;
    }

    static String gsv() {
        return longrun_sim.ck("GPGSV,2,1,08,01,40,083,46,02,17,308,41,03,07,344,39,04,22,228,45")
                + longrun_sim.ck("GPGSV,2,2,08,05,60,120,44,06,30,200,40,07,15,050,35,08,70,300,48");
    }

    static String fix(long t, long t0) {
        final String la = longrun_sim.dm(lat_at(t, t0), true), lo = longrun_sim.dm(11.5, false);
        return longrun_sim.ck("GPGGA," + hms(t, 2) + "," + la + "," + lo + ",1,08,0.9,545.4,M,46.9,M,,")
                + longrun_sim.ck("GPGSA,A,3,01,02,03,04,05,06,07,08,,,,,1.5,0.9,1.2") + gsv()
                + longrun_sim.ck("GPRMC," + hms(t, 2) + ",A," + la + "," + lo + ",38.88,0.00," + date(t) + ",,,A");
    }

    static String tunnel(long t) {
        return longrun_sim.ck("GPGGA," + hms(t, 2) + ",,,,,0,00,99.9,,,,,,") + longrun_sim.ck("GPGSA,A,1,,,,,,,,,,,,,99.9,99.9,99.9")
                + longrun_sim.ck("GPRMC," + hms(t, 2) + ",V,,,,,,," + date(t) + ",,,N");
    }

    static String gga(long t, long t0) {
        final String la = longrun_sim.dm(lat_at(t, t0), true), lo = longrun_sim.dm(11.5, false);
        return longrun_sim.ck("GPGGA," + hms(t, 2) + "," + la + "," + lo + ",1,08,0.9,545.4,M,46.9,M,,");
    }

    @Test
    public void final7_guard_one_drive_from_receiver_bytes_to_the_posted_view() throws Exception {
        final long t0 = System.currentTimeMillis() / 1000 * 1000;
        final svc_phone svc = svc(bluetooth_gnss_service.SOURCE_TCP);
        h.start_pump();
        svc.start_watch();
        test_review_ux9.start(svc, test_review_r24b.args(), 1);
        JSONObject v;
        try {
            assertTrue("link up", test_review_ux9.wait_until(svc::is_bt_connected, 5000));
            v = note("s1 connected, no data", svc);
            assertEquals("connected", link);
            assertEquals("waiting", state(v));
            assertEquals(0, track_n(v));
            for (int i = 0; i < 6; i++) {
                rx(svc, fix(System.currentTimeMillis(), t0));
                v = note("s1 fix " + i, svc);
                Thread.sleep(1000);
            }
            // sending on: the position is this moment's (on a phone "sending"; here no provider takes it)
            assertTrue("a fix with sending on: " + state(v), state(v).equals("sending") || state(v).equals("notSent"));
            assertTrue(v.getJSONObject("send").getBoolean("values_live"));
            assertEquals(48.0, v.getJSONObject("pos").getJSONArray("marker").getDouble(0), 0.01);
            assertEquals(11.5, v.getJSONObject("pos").getJSONArray("marker").getDouble(1), 1e-9);
            assertEquals(8, v.getJSONObject("sats").getJSONArray("list").length());
            assertEquals("[[\"GP\",[1,2,3,4,5,6,7,8]]]", v.getJSONObject("sats").getJSONArray("used_prns").toString());
            assertEquals(6, track_n(v));
            assertEquals(1, v.getJSONObject("track").getInt("segments"));
            assertEquals(6, v.getJSONObject("samples").getInt("n"));
            assertEquals(6, v.getJSONObject("params").getInt("ALL_RMC_count"));
            assertTrue("about 100 m in 5 s at 20 m/s: " + trip_m(v), trip_m(v) > 80 && trip_m(v) < 140);
            final double before_tunnel = trip_m(v);
            for (int i = 0; i < 6; i++) {
                rx(svc, tunnel(System.currentTimeMillis()));
                v = note("s1 tunnel " + i, svc);
                assertEquals("noFix", state(v));
                Thread.sleep(1000);
            }
            assertEquals("noFix", v.getJSONObject("mock_line").getString("kind"));
            assertFalse(v.getJSONObject("send").getBoolean("values_live"));
            assertTrue("the badge's No fix is this moment's", v.getJSONObject("send").getBoolean("fix_word_live"));
            assertFalse(v.getBoolean("position_live"));
            assertEquals("no track point in the tunnel", 6, track_n(v));
            assertEquals(before_tunnel, trip_m(v), 1e-9);
            for (int i = 0; i < 3; i++) {
                rx(svc, fix(System.currentTimeMillis(), t0));
                v = note("s1 after tunnel " + i, svc);
                Thread.sleep(1000);
            }
            assertTrue(v.getJSONObject("send").getBoolean("values_live"));
            assertEquals(9, track_n(v));
            assertEquals("the tunnel is a gap in the line", 2, v.getJSONObject("track").getInt("segments"));
            assertTrue("no distance over the tunnel: " + trip_m(v), trip_m(v) < before_tunnel + 60);
            Thread.sleep(4500);
            v = note("s1 silent 5.5 s", svc);
            assertFalse("a silent receiver's values are old", v.getJSONObject("send").getBoolean("values_live"));
            assertFalse(v.getBoolean("position_live"));
            assertTrue(v.getJSONObject("send").getDouble("age_s") > 3);
            // link lost, auto-reconnect
            svc.receiver_on = false;
            final int n0 = svc.links.size();
            svc.links.get(svc.links.size() - 1).lost();
            v = note("s1 link lost", svc);
            assertEquals("reconnecting", link);
            assertEquals("waiting", state(v));
            assertTrue(v.getJSONObject("pos").isNull("marker"));
            assertEquals(0, v.getJSONObject("sats").getJSONArray("list").length());
            assertEquals("the session's track stays", 9, track_n(v));
            assertTrue(test_review_ux9.wait_until(() -> svc.links.size() > n0, 5000));
            Thread.sleep(200);
            v = note("s1 a reconnect try failed", svc);
            assertEquals("reconnecting", link);
            assertEquals(9, track_n(v));
            svc.receiver_on = true;
            assertTrue("link up again", test_review_ux9.wait_until(svc::is_bt_connected, 8000));
            v = note("s1 link back, no data", svc);
            assertEquals("connected", link);
            assertEquals("waiting", state(v));
            for (int i = 0; i < 3; i++) {
                rx(svc, fix(System.currentTimeMillis(), t0));
                v = note("s1 after reconnect " + i, svc);
                Thread.sleep(1000);
            }
            assertEquals(12, track_n(v));
            assertEquals(3, v.getJSONObject("track").getInt("segments"));
            assertEquals(12, v.getJSONObject("samples").getInt("n"));
            final long ver = NativeParser.view_version();
            NativeParser.view_clear(3); // the Trip section's "Start the trip figures again"
            assertTrue(NativeParser.view_version() > ver);
            v = note("s1 trip cleared", svc);
            assertEquals(0.0, trip_m(v), 0);
            assertEquals(0, v.getJSONObject("trip").getInt("session_ms"));
            assertEquals("the track is not the trip's", 12, track_n(v));
            for (int i = 0; i < 2; i++) {
                rx(svc, fix(System.currentTimeMillis(), t0));
                v = note("s1 after trip clear " + i, svc);
                Thread.sleep(1000);
            }
            assertTrue("one step since the trip started again: " + trip_m(v), trip_m(v) > 10 && trip_m(v) < 60);
            final HashMap<String, Object> live = new HashMap<>(test_review_r24b.args());
            live.put(mock_opts.ARG_SEND, false);
            svc.setLiveArgs(live);
            for (int i = 0; i < 2; i++) {
                rx(svc, fix(System.currentTimeMillis(), t0));
                v = note("s1 sending off " + i, svc);
                assertEquals("off", state(v));
                Thread.sleep(1000);
            }
            assertEquals("off", v.getJSONObject("mock_line").getString("kind"));
            assertTrue(v.getJSONObject("send").getBoolean("live"));
            assertTrue(v.getBoolean("position_live"));
            assertEquals(16, track_n(v));
            Thread.sleep(3500);
            v = note("s1 sending off, silent 4.5 s", svc);
            assertEquals("shownStale", state(v));
            assertFalse(v.getBoolean("position_live"));
            bluetooth_gnss_service.user_stop();
            svc.alarm_user_stop();
            svc.stop_auto_reconnect_thread();
            svc.close();
            v = note("s1 disconnected", svc);
            assertEquals("idle", link);
            assertEquals("waiting", state(v));
            assertTrue(v.getJSONObject("pos").isNull("marker"));
            assertEquals("the ended session's track stays until the next session", 16, track_n(v));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
            svc.stop_watch();
        }
        // a second session: a DEMO replay shown here only
        final svc_phone demo = svc(bluetooth_gnss_service.SOURCE_DEMO);
        demo.start_watch();
        final HashMap<String, Object> a2 = test_review_r24b.args();
        a2.put(bluetooth_gnss_service.BT_ARG_SOURCE, bluetooth_gnss_service.SOURCE_DEMO);
        a2.put(bluetooth_gnss_service.BT_ARG_RECONNECT, false);
        test_review_ux9.start(demo, a2, 1);
        try {
            assertTrue("demo link up", test_review_ux9.wait_until(demo::is_bt_connected, 5000));
            v = note("s2 demo connected", demo);
            assertEquals("a new session: no track, trip or samples of the last one", 0, track_n(v));
            assertEquals(0.0, trip_m(v), 0);
            assertEquals(0, v.getJSONObject("samples").getInt("n"));
            for (int i = 0; i < 3; i++) {
                rx(demo, fix(System.currentTimeMillis(), t0));
                v = note("s2 demo fix " + i, demo);
                assertEquals("demoLocal", state(v));
                Thread.sleep(1000);
            }
            assertEquals("demoLocal", v.getJSONObject("mock_line").getString("kind"));
            assertEquals(0, v.getJSONObject("params").getInt("mock_location_set_ts"));
            assertEquals(3, track_n(v));
            Thread.sleep(3000);
            v = note("s2 demo silent 4 s", demo);
            assertEquals("shownStale", state(v));
            bluetooth_gnss_service.user_stop();
            demo.close();
            v = note("s2 demo closed", demo);
            assertEquals("idle", link);
            assertEquals("waiting", state(v));
        } finally {
            demo.stop_auto_reconnect_thread();
            demo.close();
            demo.stop_watch();
        }
        // a third session: a receiver that sends GGA only
        final svc_phone g = svc(bluetooth_gnss_service.SOURCE_TCP);
        g.start_watch();
        final HashMap<String, Object> a3 = test_review_r24b.args();
        a3.put(bluetooth_gnss_service.BT_ARG_RECONNECT, false);
        test_review_ux9.start(g, a3, 1);
        try {
            assertTrue("link up", test_review_ux9.wait_until(g::is_bt_connected, 5000));
            v = null;
            for (int i = 0; i < 25; i++) {
                test_review_r24b.feed(g, gga(System.currentTimeMillis(), t0));
                v = note("s3 gga only " + i, g);
                if (state(v).equals("noRmc"))
                    break;
                assertEquals("until the verdict: waiting", "waiting", state(v));
                Thread.sleep(1000);
            }
            assertNotNull(v);
            assertEquals("a GGA-only receiver is told within 25 s", "noRmc", state(v));
            assertTrue(v.getJSONObject("pos").isNull("marker"));
            assertEquals(0, track_n(v));
            g.close();
        } finally {
            g.stop_auto_reconnect_thread();
            g.close();
            g.stop_watch();
        }
        // a fourth session: one fix every 5 s
        final svc_phone slow = svc(bluetooth_gnss_service.SOURCE_TCP);
        slow.start_watch();
        test_review_ux9.start(slow, a3, 1);
        try {
            assertTrue("link up", test_review_ux9.wait_until(slow::is_bt_connected, 5000));
            for (int i = 0; i < 5; i++) {
                rx(slow, fix(System.currentTimeMillis(), t0));
                v = note("s4 slow fix " + i, slow);
                assertTrue(v.getJSONObject("send").getBoolean("values_live"));
                Thread.sleep(4900);
                v = note("s4 slow fix " + i + " + 4.9 s", slow);
                if (i >= 2) // its interval is known from the third epoch on
                    assertTrue("a 5 s receiver's values are this moment's just before its next epoch (epoch " + i + ")",
                            v.getJSONObject("send").getBoolean("values_live"));
                Thread.sleep(100);
            }
            assertEquals(5, track_n(v));
            assertTrue("one line from the third epoch on: " + v.getJSONObject("track"), v.getJSONObject("track").getInt("segments") <= 2);
        } finally {
            slow.stop_auto_reconnect_thread();
            slow.close();
            slow.stop_watch();
        }
    }
}
