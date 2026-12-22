package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

/*
 * Final review round 14, reviewer Opus: what the app says is sent, against what is.
 * F1 bluetooth_gnss_service.java activate_mock_location_locked / setMock: the mock-location AppOp is read only until
 *    the first successful activation. When the person picks another mock location app, or None, while connected (the
 *    app's own idle card tells them to: "To restore normal GPS, open Developer options > Select mock location app >
 *    None"), Android 10 and later drop every setTestProviderLocation without an exception (AOSP LocationManagerService
 *    setTestProviderLocation: "if (!noteOp(OP_MOCK_LOCATION, identity)) return;", android10-release to main), so
 *    lost_provider never comes: the screen, the notification and the trace go on saying the position is sent.
 * F3 bluetooth_gnss_service.java notif_post: the tile and the widget are published by updateNotification only, and
 *    notif_post returns while nothing is mocked. With "Send positions to Android" off (or a DEMO shown here only) the
 *    widget keeps the last fix word it had for as long as the session lasts.
 * F4 connect_reach.connected_title: the title of a DEMO asks "Send DEMO positions to other apps" only, not "Send
 *    positions to Android": with the second one off nothing is sent (setMock, broadcasts), and the notification says
 *    "DEMO - replayed file sent to other apps" for the whole session (the page: review_final14_opus_demo_browser.mjs).
 */
public class test_review_final14_opus {
    static final long S = 1_000_000_000L;
    private boolean was_active;

    public static boolean mock_active() {
        return bluetooth_gnss_service.g_mock_location_active;
    }

    public static boolean set_mock_active(boolean v) {
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        bluetooth_gnss_service.g_mock_location_active = v;
        return was;
    }

    @Before
    public void keep() {
        was_active = bluetooth_gnss_service.g_mock_location_active;
    }

    @After
    public void restore() {
        bluetooth_gnss_service.g_mock_location_active = was_active;
    }

    @Test
    public void f1_another_mock_app_chosen_mid_session_is_not_said_to_be_sent() throws Exception {
        final test_review_r3c.svc_sent svc = test_review_r3c.sent_svc();
        svc.updateNotification("Sending location to your apps", "From Garmin GLO 2", "");
        HashMap<String, Object> p = test_review_r1.rmc_params();
        svc.onPositionUpdate(p);
        assertTrue("premise: the selected mock app's fix is reported as sent", bluetooth_gnss_service.mock_taken(p));
        svc.appop = test_review_ux7.svc7.APPOP_ERRORED; // Developer options > Select mock location app > None
        assertFalse("premise: Android refuses us now", bluetooth_gnss_service.mock_app_selected(svc.mock_appop_mode()));
        final long end = System.nanoTime() + 12 * S; // any check once in up to 10 s passes
        do {
            Thread.sleep(250);
            p = test_review_r1.rmc_params();
            svc.onPositionUpdate(p);
        } while (bluetooth_gnss_service.mock_taken(p) && System.nanoTime() < end);
        for (Runnable r : new ArrayList<>(test_review_ux5.posted))
            r.run();
        assertFalse("12 s after Android stopped taking our positions the event still says \"sent\" (mock_location_set_ts "
                + p.get("mock_location_set_ts") + ", fix state " + svc.m_fix_state + " = sent, notification \"" + svc.m_notif_title + "\")",
                bluetooth_gnss_service.mock_taken(p));
    }

    /** Connected, on a clock of its own, and every snapshot the tile and the widget are given. */
    public static class svc_surface extends test_review_r3a.svc_clock {
        public List<String> drawn;

        @Override
        void surface_publish() {
            drawn.add(word(this));
        }
    }

    // surface_snap's fix word (the link itself is not up on a JVM)
    static String word(bluetooth_gnss_service s) {
        return s.m_notif_silent ? surface_rules.NO_DATA : s.m_notif_no_fix ? "No fix" : String.valueOf(s.m_notif_fix);
    }

    @Test
    public void f3_the_widget_follows_the_fix_while_sending_is_off() throws Exception {
        final svc_surface svc = (svc_surface) test_review_round1.alloc(svc_surface.class);
        svc.drawn = Collections.synchronizedList(new ArrayList<>());
        svc.notes = Collections.synchronizedList(new ArrayList<>());
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_BT);
        test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2");
        svc.now_ns = 1000 * S;
        svc.mock_opts_set(test_review_r2c.opts(true, false));
        bluetooth_gnss_service.g_mock_location_active = true;
        // the fake updateNotification keeps the words only: publish as the real one does at its end
        for (int i = 0; i < 3; i++)
            epoch(svc, true);
        svc.surface_publish();
        assertEquals("premise: the widget shows the fix", "Autonomous", svc.drawn.get(svc.drawn.size() - 1));
        // Settings > Sent to Android > off: deactivated, the notification written once more
        svc.mock_opts_set(test_review_r2c.opts(false, false));
        bluetooth_gnss_service.g_mock_location_active = false;
        svc.surface_publish();
        for (int i = 0; i < 20; i++)
            epoch(svc, false); // a tunnel, or indoors: the page's badge says NO FIX
        assertEquals("premise: the service knows", "No fix", word(svc));
        assertNotEquals("20 s without a fix, sending off: the widget still reads \"Garmin GLO 2 - "
                + svc.drawn.get(svc.drawn.size() - 1) + "\"", "Autonomous", svc.drawn.get(svc.drawn.size() - 1));
    }

    @Test
    public void f4_a_demo_with_sending_off_is_not_said_to_be_sent_in_the_notification() throws Exception {
        final test_connect_reach.svc_reach svc = test_connect_reach.svc(bluetooth_gnss_service.SOURCE_DEMO);
        test_review_ux3.set(svc, "m_dev_name", connect_reach.DEMO_LABEL);
        svc.reach_args(new HashMap<>());
        test_review_ux3.set(svc, "m_demo_mock", true);
        svc.mock_opts_set(test_review_r2c.opts(false, false)); // Send positions to Android: off
        svc.on_rfcomm_connected();
        test_connect_reach.run_posted();
        final String note = svc.notes.get(svc.notes.size() - 1);
        svc.close();
        assertTrue("premise: the DEMO's own title: " + note, note.startsWith("DEMO"));
        assertFalse("nothing is sent, the notification says: " + note, note.contains("sent to other apps") && !note.contains("nothing sent"));
    }

    static void epoch(svc_surface svc, boolean valid) {
        final long t = svc.now_ns + S;
        svc.now_ns = t;
        final int notes = svc.notes.size();
        svc.onPositionUpdate(test_review_r3a.epoch(valid));
        test_review_r3a.shown(svc);
        if (svc.notes.size() != notes)
            svc.surface_publish(); // updateNotification's last line
    }

    /** A DEMO replay that is sent to other apps, one epoch through the real service (its view state is the shared one). */
    public static bluetooth_gnss_service demo_sent_svc() throws Exception {
        final test_review_r3c.svc_sent svc = test_review_r3c.sent_svc();
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_DEMO);
        test_review_ux3.set(svc, "m_demo_mock", true);
        assertEquals("sent", svc.demo_session());
        final HashMap<String, Object> p = test_review_r1.rmc_params();
        svc.onPositionUpdate(p);
        assertTrue("premise: sent", bluetooth_gnss_service.mock_taken(p));
        return svc;
    }
}
