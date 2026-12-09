package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import java.lang.reflect.Method;
import java.util.HashMap;

import org.junit.Test;

// Review round R18, reviewer B: what the app's pure Dart logic is given by the service.
public class test_review_r18b {

    static final long ERA = gnss_time.ERA_MS, NEAR = gnss_time.NEAR_MS;

    // {receiver's date as an offset from the phone's clock (ms), eras}: the same rows as
    // test/review_r18b_test.dart rolloverRows, which checks what Dart shows for each.
    static final long[][] ROLLOVER_ROWS = {
            {0, 0},
            {-NEAR, 0},
            {-ERA + NEAR + 1, 0},
            {-ERA + NEAR, 1},
            {-ERA, 1},
            {-ERA - NEAR, 1},
            {-ERA - NEAR - 1, 0},
            {-2 * ERA + NEAR + 1, 0},
            {-2 * ERA + NEAR, 2},
            {-2 * ERA, 2},
            {-2 * ERA - NEAR, 2},
            {-2 * ERA - NEAR - 1, 0},
            {-3 * ERA, 0},
            {ERA, 0},
    };

    @Test
    public void rollover_table() {
        assertEquals("Dart era", 619315200000L, ERA);
        assertEquals("Dart near", 604800000L, NEAR);
        assertEquals("Dart rolloverEras takes 1..2", 2, gnss_time.ERAS_MAX);
        final long ref = 1796774400000L;
        for (long[] r : ROLLOVER_ROWS)
            assertEquals("offset " + r[0], (int) r[1], gnss_time.eras_behind(ref + r[0], ref));
        assertEquals(0, gnss_time.eras_behind(0, ref));
        assertEquals(0, gnss_time.eras_behind(-1, ref));
        assertEquals(0, gnss_time.eras_behind(ref - ERA, 0));
        assertEquals(0, gnss_time.eras_behind(Long.MIN_VALUE, ref));
    }

    // R18-B1 bluetooth_gnss_service.java setMock.
    // A DEMO replay shown here only (the default DEMO, what a new user tries first) returned
    // from setMock before the keys the screen reads were put: At a glance showed "-" for
    // Speed, Satellites used and Accuracy over a moving replay, the course and the map's
    // heading cone never showed, and the Trip section got no speed (maximum speed 0).
    @Test
    public void r18b1_a_demo_shown_here_only_still_tells_the_screen_its_speed_satellites_and_accuracy() throws Exception {
        final test_connect_reach.svc_reach s = test_connect_reach.svc(bluetooth_gnss_service.SOURCE_DEMO);
        s.reach_args(new HashMap<>());
        final Method m = bluetooth_gnss_service.class.getDeclaredMethod("setMock", double.class, double.class, float.class, float.class,
                double.class, double.class, float.class, boolean.class, int.class, double.class, String.class, long.class, HashMap.class);
        m.setAccessible(true);
        final HashMap<String, Object> out = new HashMap<>();
        m.invoke(s, 51.4, -0.001, 5f, 6f, 45.0, 90.0, 2f, false, 8, 0.9, "", 1796774400000L, out);
        assertEquals("premise: not sent", Boolean.TRUE, out.get("mock_demo_not_sent"));
        assertEquals(2.0, (Double) out.get("speed_m_s"), 1e-9);
        assertEquals(7.2, (Double) out.get("speed_kmh"), 1e-6);
        assertEquals(8, out.get("n_sats"));
        assertEquals(5f, ((Number) out.get("mock_location_set_accuracy")).floatValue(), 1e-6);
        assertEquals(90.0, (Double) out.get("mock_location_gnss_bearing"), 1e-9);
        assertEquals(51.4, (Double) out.get("mock_location_base_lat"), 1e-12);
        assertEquals(-0.001, (Double) out.get("mock_location_base_lon"), 1e-12);
        assertEquals(45.0, (Double) out.get("mock_location_base_alt"), 1e-9);
        // negative: still nothing that says a provider took it
        assertEquals(0L, out.get("mock_location_set_ts"));
        assertNull(out.get("mock_location_set_lat"));
        assertNull(out.get("mock_location_set_lon"));
        assertFalse(s.mock_taken(out));
    }
}
