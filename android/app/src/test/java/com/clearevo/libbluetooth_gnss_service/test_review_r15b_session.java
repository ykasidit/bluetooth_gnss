package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

/**
 * Review round R15, reviewer B.
 *
 * R15-B2: a Tasker "config" starts a session with mock values the stored settings do not have
 * (an offset, an antenna height, a hold, a datum, sending off). The screen's banners read the
 * stored settings, so the session moved every app's position with no banner. session_info now
 * names what the session runs with ("mock"), under the settings' names. On c5cfe1c the key is
 * missing.
 */
public class test_review_r15b_session {
    @Test
    public void session_info_names_what_the_session_does_to_the_position() throws Exception {
        final test_review_r3a.svc_clock svc = test_review_r4a.service();
        Object mock = svc.session_info().get("mock");
        assertTrue("session_info must carry the session's mock values: " + mock, mock instanceof Map);
        Map<?, ?> m = (Map<?, ?>) mock;
        assertEquals("nothing set: sending, no shift", true, m.get("mock_send"));
        assertEquals(0.0, (Double) m.get("mock_lat_offset_meters"), 0);
        assertEquals(0.0, (Double) m.get("mock_antenna_height_m"), 0);
        assertEquals(0, m.get("mock_hold_kmh"));
        assertEquals("off", m.get("mock_datum"));

        // as onStartCommand hands the (Tasker-overridden) args on; Tasker's values are Strings
        final HashMap<String, Object> a = new HashMap<>();
        a.put("mock_lat_offset_meters", "250");
        a.put("mock_lon_offset_meters", -3.5);
        a.put("mock_alt_offset_meters", "12");
        a.put("mock_send", "false");
        a.put("mock_antenna_height_m", "1.8");
        a.put("mock_hold_kmh", "3");
        a.put("mock_datum", "etrf2014");
        svc.setLiveArgs(a);
        m = (Map<?, ?>) svc.session_info().get("mock");
        assertEquals(250.0, (Double) m.get("mock_lat_offset_meters"), 0);
        assertEquals(-3.5, (Double) m.get("mock_lon_offset_meters"), 0);
        assertEquals(12.0, (Double) m.get("mock_alt_offset_meters"), 0);
        assertEquals(false, m.get("mock_send"));
        assertEquals(1.8, (Double) m.get("mock_antenna_height_m"), 1e-9);
        assertEquals(3, m.get("mock_hold_kmh"));
        assertEquals("etrf2014", m.get("mock_datum"));

        // garbage is what the service runs with, never a throw: no shift, sending on
        final HashMap<String, Object> bad = new HashMap<>();
        bad.put("mock_lat_offset_meters", "north");
        bad.put("mock_antenna_height_m", "NaN");
        bad.put("mock_hold_kmh", "fast");
        bad.put("mock_datum", 7);
        svc.setLiveArgs(bad);
        m = (Map<?, ?>) svc.session_info().get("mock");
        assertEquals(0.0, (Double) m.get("mock_lat_offset_meters"), 0);
        assertEquals(0.0, (Double) m.get("mock_antenna_height_m"), 0);
        assertEquals(0, m.get("mock_hold_kmh"));
        assertEquals("off", m.get("mock_datum"));
        assertEquals(true, m.get("mock_send"));
    }
}
