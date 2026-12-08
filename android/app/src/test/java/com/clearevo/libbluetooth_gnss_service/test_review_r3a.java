package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;

// Review round 3, reviewer A (Dec 2026: the road trip, what a person sees).
public class test_review_r3a {

    // the real service on a clock the test moves
    public static class svc_clock extends test_review_ux7.svc7 {
        public volatile long now_ns;

        @Override
        long elapsed_realtime_ns() {
            super.elapsed_realtime_ns();
            return now_ns;
        }
    }

    static HashMap<String, Object> epoch(boolean valid) {
        return test_status_readouts.m("lat_ts", System.currentTimeMillis(), "lat", 48.1, "lon", 11.5,
                "status", valid ? "Active" : "Invalid", "hdop", 1.0, "vdop", 1.0, "ANY_fix_quality", valid ? "Gps" : "Invalid");
    }

    static String shown(svc_clock svc) {
        for (Runnable r : new ArrayList<>(test_review_ux5.posted))
            r.run();
        test_review_ux5.posted.clear();
        return svc.m_notif_title + " | " + svc.m_notif_text;
    }

    // R3-A4 bluetooth_gnss_service.java notif_fix / onPositionUpdate.
    // In a tunnel the receiver stays connected and reports no fix; nothing is sent to the apps,
    // but the notification (all a driver sees with Google Maps in front) kept the title
    // "Sending location to your apps" for as long as the tunnel lasted.
    @Test
    public void r3a4_notification_does_not_say_sending_while_the_receiver_has_no_fix() throws Exception {
        final svc_clock svc = (svc_clock) test_review_round1.alloc(svc_clock.class);
        svc.notes = java.util.Collections.synchronizedList(new ArrayList<>());
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_BT);
        test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2");
        svc.now_ns = 1_000_000_000_000L;
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true; // the session is sending
            svc.updateNotification("Sending location to your apps", "From Garmin GLO 2", "");
            svc.onPositionUpdate(epoch(true));
            assertTrue("premise, a valid fix: " + shown(svc), svc.m_notif_title.startsWith("Sending location"));

            // one void epoch (a bridge) changes nothing
            svc.now_ns += 1_000_000_000L;
            svc.onPositionUpdate(epoch(false));
            assertTrue("a single void epoch is not a tunnel: " + shown(svc), svc.m_notif_title.startsWith("Sending location"));

            // ten seconds of void epochs
            for (int i = 0; i < 10; i++) {
                svc.now_ns += 1_000_000_000L;
                svc.onPositionUpdate(epoch(false));
            }
            final String tunnel = shown(svc);
            assertFalse("10 s without a fix and the notification still reads \"" + tunnel + "\"", svc.m_notif_title.startsWith("Sending location"));
            assertEquals("No fix - no location sent to your apps", svc.m_notif_title);
            assertEquals("the stale fix type is not repeated beside it", "From Garmin GLO 2", svc.m_notif_text);
            final int n = svc.notes.size();
            svc.now_ns += 1_000_000_000L;
            svc.onPositionUpdate(epoch(false));
            shown(svc);
            assertEquals("once per change, not per epoch", n, svc.notes.size());

            // out of the tunnel: back at the first valid fix
            svc.now_ns += 1_000_000_000L;
            svc.onPositionUpdate(epoch(true));
            final String back = shown(svc);
            assertTrue("a valid fix again: " + back, svc.m_notif_title.startsWith("Sending location"));
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }

    // not sending (mock not active: the switch off, or no provider took it): the title is left alone
    @Test
    public void r3a4_no_notification_change_while_nothing_is_being_sent() throws Exception {
        final svc_clock svc = (svc_clock) test_review_round1.alloc(svc_clock.class);
        svc.notes = java.util.Collections.synchronizedList(new ArrayList<>());
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_BT);
        test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2");
        svc.now_ns = 1_000_000_000_000L;
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = false;
            svc.updateNotification("Connected", "Garmin GLO 2", "");
            for (int i = 0; i < 12; i++) {
                svc.now_ns += 1_000_000_000L;
                svc.onPositionUpdate(epoch(false));
            }
            assertEquals("Connected | Garmin GLO 2", shown(svc));
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }

    @Test
    public void r3a4_title_has_japanese() {
        boolean found = false;
        for (String[] row : ui_text_ja.PAIRS)
            found |= row[0].equals("No fix - no location sent to your apps");
        assertTrue(found);
    }
}
