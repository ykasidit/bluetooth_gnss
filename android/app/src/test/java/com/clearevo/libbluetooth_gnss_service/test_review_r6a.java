package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// Review round R6-A: the notification never says two contradicting things (R3-R5 rules together).
public class test_review_r6a {

    static final long S = 1_000_000_000L;

    // R6-A3 bluetooth_gnss_service.java notif_fix.
    // The title waits 5 s before it says "No fix" (a bridge is not a tunnel), but the fix type
    // beside it was written at the first void epoch: "Sending location to your apps" over
    // "No fix - from Garmin GLO 2", for 5 s at every fix loss and at every one-epoch gap.
    @Test
    public void r6a3_notification_never_says_sending_over_no_fix() throws Exception {
        final test_review_r3a.svc_clock svc = test_review_r5a.sending_svc();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            svc.updateNotification("Sending location to your apps", "From Garmin GLO 2", "");
            svc.onPositionUpdate(test_review_r3a.epoch(true));
            assertEquals("premise", "Sending location to your apps | Autonomous - from Garmin GLO 2", test_review_r3a.shown(svc));
            final int n = svc.notes.size();

            // one void epoch under a bridge
            svc.now_ns += S;
            svc.onPositionUpdate(test_review_r3a.epoch(false));
            String s = test_review_r3a.shown(svc);
            assertFalse("the title says sending, the text says no fix: " + s,
                    svc.m_notif_title.startsWith("Sending") && svc.m_notif_text.contains("No fix"));
            svc.now_ns += S;
            svc.onPositionUpdate(test_review_r3a.epoch(true));
            s = test_review_r3a.shown(svc);
            assertEquals("Sending location to your apps | Autonomous - from Garmin GLO 2", s);
            assertEquals("a one-epoch gap the title does not tell is not written at all", n, svc.notes.size());

            // a tunnel: every second of it, never the two together
            for (int i = 0; i < 10; i++) {
                svc.now_ns += S;
                svc.onPositionUpdate(test_review_r3a.epoch(false));
                s = test_review_r3a.shown(svc);
                assertFalse("second " + i + ": " + s, svc.m_notif_title.startsWith("Sending") && svc.m_notif_text.contains("No fix"));
            }
            assertEquals("No fix - no location sent to your apps | From Garmin GLO 2", s);
            assertEquals("one change for the lost fix", n + 1, svc.notes.size());

            // out of it: the fix type is back with the title
            svc.now_ns += S;
            svc.onPositionUpdate(test_review_r3a.epoch(true));
            assertEquals("Sending location to your apps | Autonomous - from Garmin GLO 2", test_review_r3a.shown(svc));
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }

    // the fix type still follows the receiver while a fix is sent, and an unknown one is "From NAME"
    @Test
    public void r6a3_fix_type_changes_are_still_written() throws Exception {
        final test_review_r3a.svc_clock svc = test_review_r5a.sending_svc();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            svc.updateNotification("Sending location to your apps", "From Garmin GLO 2", "");
            svc.onPositionUpdate(test_review_r3a.epoch(true));
            assertEquals("Sending location to your apps | Autonomous - from Garmin GLO 2", test_review_r3a.shown(svc));
            final java.util.HashMap<String, Object> rtk = test_review_r3a.epoch(true);
            rtk.put("ANY_fix_quality", "RTK");
            svc.now_ns += S;
            svc.onPositionUpdate(rtk);
            assertEquals("Sending location to your apps | RTK fixed - from Garmin GLO 2", test_review_r3a.shown(svc));
            // a usable fix whose GGA says quality 0 (RMC valid): no type is claimed, and no "No fix"
            final java.util.HashMap<String, Object> odd = test_review_r3a.epoch(true);
            odd.put("ANY_fix_quality", "Invalid");
            svc.now_ns += S;
            svc.onPositionUpdate(odd);
            assertEquals("Sending location to your apps | From Garmin GLO 2", test_review_r3a.shown(svc));
            // garbage quality: unknown, as before
            final java.util.HashMap<String, Object> bad = test_review_r3a.epoch(true);
            bad.put("ANY_fix_quality", "\u0000??");
            svc.now_ns += S;
            svc.onPositionUpdate(bad);
            assertEquals("Sending location to your apps | From Garmin GLO 2", test_review_r3a.shown(svc));
            assertTrue(svc.m_notif_title.startsWith("Sending"));
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }
}
