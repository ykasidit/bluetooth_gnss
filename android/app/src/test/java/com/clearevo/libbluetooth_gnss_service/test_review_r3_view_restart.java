package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Review round 3 (Fable) of the R2-J1 fix (view_feed.event(ev, live) / closed(mark) under feed_lock).
 *
 * R3-J6  The fix judges a fix on its way by `() -> !closing`, read under feed_lock. `closing` is the
 * service's, not the link's: a start that is not busy sets it back to false (onStartCommand, connect_session)
 * and resets the view (view_feed.reset(3)) outside feed_lock. A fix of the old link that is on its way when
 * the person's Disconnect and the next start run (Tasker DISCONNECT then CONNECT, Disconnect then Connect:
 * both on the main thread, the fix on the receiver's read thread, held at m_mock_lock while close()
 * deactivates the providers) then finds closing false again and is fed into the NEW session's view: the
 * old link's marker, "sending" and a track point before the new link is up. CLAUDE.md R28: "a guard on the
 * connect thread's path checks the generation, never `closing` alone". The main thread's half is run at the
 * fix path's own clock question (the R2-C method).
 */
public class test_review_r3_view_restart {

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

    @Test
    public void r3_j6_a_fix_of_the_old_link_does_not_land_in_the_next_sessions_view() throws Exception {
        final test_review_r2c.svc_race svc = test_review_r2c.race_svc();
        svc.mock_opts_set(test_review_r2c.opts(true, false));
        final boolean[] ran = {false};
        final boolean[] closing_after = {true};
        svc.at_clock = () -> { // Disconnect, then the next start, while the old link's fix is in setMock
            bluetooth_gnss_service.user_stop();
            svc.close();
            try {
                svc.onStartCommand(null, 0, 2);
            } catch (Throwable t) {
                throw new AssertionError("the start threw", t);
            }
            closing_after[0] = svc.closing;
            ran[0] = true;
        };
        svc.onPositionUpdate(test_review_r1.rmc_params());
        assertTrue("premise: Disconnect and the next start ran during the fix:\n" + base.text(), ran[0]);
        assertTrue("premise: the start took the session (closing is false again)", !closing_after[0]);
        final JSONObject v = new JSONObject(NativeParser.view_json());
        assertTrue("the new session's view (no link yet) holds the old link's position: " + v.getJSONObject("pos") + ", send " + v.getJSONObject("send"),
                v.getJSONObject("pos").isNull("marker"));
    }
}
