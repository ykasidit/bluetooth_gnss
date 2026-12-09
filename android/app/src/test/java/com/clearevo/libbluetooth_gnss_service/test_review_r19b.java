package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

// Review round R19, reviewer B: the event the service hands to the screen, key by key against
// what the screen (Dart) reads.
public class test_review_r19b {

    // the real service; the event is read where the service finishes it (put_log_files is the
    // last thing written before it goes to the activity)
    public static class svc_event extends test_review_r3a.svc_clock {
        public volatile Map<String, Object> last;

        @Override
        void put_log_files(Map<String, Object> out) {
            super.put_log_files(out);
            last = new HashMap<>(out);
        }
    }

    static svc_event service() throws Exception {
        final svc_event svc = (svc_event) test_review_round1.alloc(svc_event.class);
        svc.notes = java.util.Collections.synchronizedList(new ArrayList<>());
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_BT);
        test_review_ux3.set(svc, "m_dev_name", "QSTARZ BL-1000GT");
        svc.now_ns = 1_000_000_000_000L;
        return svc;
    }

    // R19-B1 bluetooth_gnss_service.java on_read_object, the Qstarz branch.
    // The screen takes the fix time from ANY_rmc_ts (Dart session_plot.dart sessionPlotFeed:
    // without it the event adds nothing to the map's track, the Trip figures or the position
    // scatter; the Position section's time and date) and the height from ANY_alt (the Altitude
    // tile). The NMEA parser writes both; a Qstarz packet's event had its own names only
    // (timestamp_s, float_height_m), so a Qstarz session drew no track, had an empty Trip and
    // scatter page and showed "-" for time and altitude over a good fix.
    @Test
    public void r19b1_a_qstarz_fix_tells_the_screen_its_time_and_height() throws Exception {
        final svc_event svc = service();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            svc.on_read_object(test_review_r4a.qstarz(3));
            final Map<String, Object> ev = svc.last;
            assertNotNull("premise: the packet reached the end of its branch", ev);
            assertTrue("premise: a fix event with its position: " + ev.keySet(), ev.get("lat") instanceof Double && ev.get("lon") instanceof Double);
            assertTrue("the fix time the screen reads, an integer: " + ev.get("ANY_rmc_ts"), ev.get("ANY_rmc_ts") instanceof Long);
            assertTrue("a time of this century in ms: " + ev.get("ANY_rmc_ts"), ((Long) ev.get("ANY_rmc_ts")) > 1_000_000_000_000L);
            assertTrue("the height the screen reads: " + ev.get("ANY_alt"), ev.get("ANY_alt") instanceof Double);
            assertEquals(((Number) ev.get("float_height_m")).doubleValue(), (Double) ev.get("ANY_alt"), 1e-9);
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }

    // negative: a packet without a fix names no fix time or height (its fields are not a position)
    @Test
    public void r19b1_a_qstarz_packet_without_a_fix_adds_neither() throws Exception {
        final svc_event svc = service();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            svc.on_read_object(test_review_r4a.qstarz(1));
            final Map<String, Object> ev = svc.last;
            assertNotNull("premise", ev);
            assertFalse(ev.containsKey("ANY_rmc_ts"));
            assertFalse(ev.containsKey("ANY_alt"));
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }
}
