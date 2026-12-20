package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;

/**
 * Review of batray_merge phase 4 (the web screen), reviewer Fable: does the view state the service
 * feeds follow a session as the Flutter screen's state does? The real service, its auto-reconnect
 * loop and connect path (the R24-B harness); the view is the process's own (NativeParser.view_json).
 * Positions go in as the events the service feeds for a sent fix (view_feed.event), typed as on a
 * phone (the JVM's org.json reads the parser's "48.0" back as another type).
 *
 * P4-1  bluetooth_gnss_service.connect_session: view_feed.reset(3) ("a new session, as the app's
 * connect()") runs for every connect() that is not busy - and the auto-reconnect loop calls
 * connect(connectArgs) for each try. So a lost link clears the track, the trip and the plot samples
 * at the first retry (15 s later), although on_rfcomm_disconnected says "the track stays: the session
 * goes on" and the Flutter screen keeps them (sessionPlotReset only in the app's connect() and when
 * it first sees a service-started session; lib/connect.dart).
 *
 * P4-2  The person's Disconnect (web_activity.disconnect / MainActivity "disconnect": close() with
 * `closing`, so on_rfcomm_disconnected returns before its view_feed.reset(1)) leaves the view as the
 * last fix made it: send.state "sending", "OK - location sent 0.x s ago". The watch loop that ticks
 * the view ends with the service, so the web screen shows "Not connected" over "Sending location to
 * your apps" for as long as it is open. Dart: mockStatusReset() whenever the state is not Connected.
 */
public class test_review_p45_view_session {

    final test_review_r24b h = new test_review_r24b();
    boolean ok0;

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
    }

    static JSONObject view() throws Exception {
        return new JSONObject(NativeParser.view_json());
    }

    // one sent fix a second, a car going north at 20 m/s, as the service's event for it
    static void fixes(int n, long t0, int from) throws Exception {
        for (int i = from; i < from + n; i++) {
            final long now = System.currentTimeMillis();
            final HashMap<String, Object> ev = new HashMap<>();
            ev.put("lat", 48.0 + i * 20.0 / 111_320.0);
            ev.put("lon", 11.5);
            ev.put("ANY_rmc_ts", t0 + i * 1000L);
            ev.put("ANY_fix_quality", 1);
            ev.put("ANY_alt", 500.0);
            ev.put("speed_kmh", 72.0);
            ev.put("n_sats", 8);
            ev.put("status", "A");
            ev.put("mock_location_set_lat", 48.0 + i * 20.0 / 111_320.0);
            ev.put("mock_location_set_lon", 11.5);
            ev.put("mock_location_set_ts", now);
            ev.put("mock_location_system_ts", now);
            ev.put("mock_location_set_accuracy", 2.5);
            view_feed.event(ev);
        }
    }

    @Test
    public void p4_1_an_auto_reconnect_try_keeps_the_sessions_track_and_trip() throws Exception {
        final test_review_r24b.svc_car svc = h.svc();
        h.start_pump();
        test_review_ux9.start(svc, test_review_r24b.args(), 1);
        try {
            assertTrue("premise: the link is up", test_review_ux9.wait_until(svc::is_bt_connected, 5000));
            final long t0 = System.currentTimeMillis() / 1000 * 1000 - 600_000;
            fixes(60, t0, 0);
            final JSONObject before = view();
            final int n0 = before.getJSONObject("track").getInt("n");
            final double d0 = before.getJSONObject("trip").getDouble("distance_m");
            final int s0 = before.getJSONObject("samples").getInt("n");
            assertTrue("premise: the session has a track: " + n0, n0 >= 30);
            assertTrue("premise: and a trip distance: " + d0, d0 > 500);
            assertTrue("premise: and plot samples: " + s0, s0 >= 30);

            // the receiver is switched off: the link is lost, auto-reconnect tries again
            svc.receiver_on = false;
            final int tries0 = svc.links.size();
            svc.links.get(svc.links.size() - 1).lost();
            final JSONObject lost = view();
            assertEquals("premise: the lost link keeps the track (\"the session goes on\")", n0, lost.getJSONObject("track").getInt("n"));
            assertEquals("premise: and no position is called sent", "waiting", lost.getJSONObject("send").getString("state"));
            assertTrue("premise: a reconnect try ran", test_review_ux9.wait_until(() -> svc.links.size() > tries0, 5000));
            Thread.sleep(50);

            final JSONObject after = view();
            assertEquals("the track after the first reconnect try", n0, after.getJSONObject("track").getInt("n"));
            assertEquals("the trip distance after the first reconnect try", d0, after.getJSONObject("trip").getDouble("distance_m"), 0.001);
            assertEquals("the plot samples after the first reconnect try", s0, after.getJSONObject("samples").getInt("n"));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    @Test
    public void p4_2_after_the_persons_disconnect_the_view_does_not_say_sending() throws Exception {
        final test_review_r24b.svc_car svc = h.svc();
        h.start_pump();
        test_review_ux9.start(svc, test_review_r24b.args(), 1);
        try {
            assertTrue("premise: the link is up", test_review_ux9.wait_until(svc::is_bt_connected, 5000));
            fixes(5, System.currentTimeMillis() / 1000 * 1000 - 5000, 0);
            final JSONObject on = view();
            assertEquals("premise: fixes are going out", "sending", on.getJSONObject("send").getString("state"));
            assertEquals("sent", on.getJSONObject("mock_line").getString("kind"));

            // web_activity.disconnect() / MainActivity "disconnect"
            bluetooth_gnss_service.user_stop();
            svc.alarm_user_stop();
            svc.stop_auto_reconnect_thread();
            svc.close();
            assertTrue("premise: no link", !svc.is_bt_connected() && !svc.is_trying_bt_connect() && !svc.is_auto_reconnecting());

            final JSONObject off = view();
            assertEquals("the send state shown beside \"Not connected\"", "waiting", off.getJSONObject("send").getString("state"));
            assertEquals("the \"Location sent\" line shown beside \"Not connected\"", "waiting", off.getJSONObject("mock_line").getString("kind"));
            // no marker is drawn: the reset clears it (position_live stays true at "waiting, age 0" in Dart's
            // positionIsLive too: a session start has no marker; the view must say what Dart says)
            assertTrue("no position marker after Disconnect", off.getJSONObject("pos").isNull("marker"));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }
}
