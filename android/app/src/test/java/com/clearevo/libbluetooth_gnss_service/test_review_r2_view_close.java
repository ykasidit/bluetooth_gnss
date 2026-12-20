package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Review round 2 (Fable) of the phase 4 fixes in 0d1685c.
 *
 * R2-J1  P4-2's fix resets the view at the top of close() ("closed: the view says waiting, never
 * sending"), and onPositionUpdate tests `closing` only at its top. A fix that is on its way on the
 * receiver's read thread when the person's Disconnect runs close() on the main thread (at 10 Hz a
 * fix is on its way a few percent of the time: fix_from_params, setMock under m_mock_lock, the
 * provider calls) passes that test before close() and feeds the view after the reset: the view
 * holds the position marker and "sending" again. Nothing ages it then: the watch loop that ticks
 * the view ends with the session, so the web screen shows "Sending location" beside "Not
 * connected" until the next Connect - what P4-2 was. The main thread's half of the race is run at
 * the fix path's own question for the receiver's CEP (the R2-C method).
 */
public class test_review_r2_view_close {

    final test_review_r2c base = new test_review_r2c();
    boolean ok0;

    @Before
    public void open() throws Exception {
        base.open_trace();
        ok0 = view_feed.native_ok;
        view_feed.native_ok = true;
        boolean lib = true;
        try {
            NativeParser.view_reset(3);
        } catch (Throwable t) {
            lib = false;
        }
        assumeTrue("cargo build --release in rust/ first (the view state is native)", lib);
    }

    @After
    public void close() throws Exception {
        view_feed.native_ok = ok0;
        base.close_trace();
    }

    static JSONObject view() throws Exception {
        return new JSONObject(NativeParser.view_json());
    }

    // premise of the test below: without a Disconnect the same fix does reach the view
    @Test
    public void r2_j1_premise_a_fix_reaches_the_view() throws Exception {
        final test_review_r2c.svc_race svc = test_review_r2c.race_svc();
        svc.mock_opts_set(test_review_r2c.opts(true, false));
        svc.onPositionUpdate(test_review_r1.rmc_params());
        final JSONObject v = view();
        assertTrue("the fix's position is in the view: " + v.getJSONObject("pos"), !v.getJSONObject("pos").isNull("marker"));
    }

    @Test
    public void r2_j1_a_fix_on_its_way_at_disconnect_does_not_come_back_into_the_view() throws Exception {
        final test_review_r2c.svc_race svc = test_review_r2c.race_svc();
        svc.mock_opts_set(test_review_r2c.opts(true, false));
        final boolean[] closed = {false};
        svc.at_clock = () -> { // the person's Disconnect lands while the fix is in setMock
            bluetooth_gnss_service.user_stop();
            svc.close();
            closed[0] = true;
        };
        svc.onPositionUpdate(test_review_r1.rmc_params());
        assertTrue("premise: the Disconnect ran during the fix:\n" + base.text(), closed[0]);
        final JSONObject v = view();
        assertTrue("a position marker is in the view after Disconnect: " + v.getJSONObject("pos"), v.getJSONObject("pos").isNull("marker"));
        assertEquals("the send state shown beside \"Not connected\"", "waiting", v.getJSONObject("send").getString("state"));
        assertEquals("waiting", v.getJSONObject("mock_line").getString("kind"));
    }

    // the fix (view_feed.feed_lock): events and closes from several threads end, and a close is never undone
    @Test
    public void r2_j1_fix_liveness_events_and_closes_from_threads_end() throws Exception {
        final java.util.HashMap<String, Object> ev = new java.util.HashMap<>();
        ev.put("lat", 13.75);
        ev.put("lon", 100.5);
        final boolean[] open = {true};
        final Thread[] t = new Thread[6];
        for (int k = 0; k < t.length; k++) {
            final int kk = k;
            t[k] = new Thread(() -> {
                for (int i = 0; i < 2000; i++) {
                    if (kk % 3 == 0)
                        view_feed.closed(() -> open[0] = false);
                    else
                        view_feed.event(ev, () -> open[0]);
                }
            });
            t[k].start();
        }
        for (Thread x : t) {
            x.join(20000);
            assertTrue("a feeding thread is stuck", !x.isAlive());
        }
        view_feed.closed(() -> open[0] = false);
        view_feed.event(ev, () -> open[0]);
        assertTrue("nothing is fed after the last close", view().getJSONObject("pos").isNull("marker"));
    }
}
