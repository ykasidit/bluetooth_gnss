package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

// WP7 mock location options: send switch, altitude reference, antenna height, stationary hold,
// compass bearing when stopped. Pure parts directly, the fix path through the real setMock.
public class test_mock_opts {

    // ---- args ----

    @Test
    public void absent_args_keep_the_old_behaviour() {
        final mock_opts.opts o = mock_opts.from_args(new HashMap<>());
        assertTrue(o.send);
        assertEquals(mock_opts.ALT_ELLIPSOIDAL, o.alt_ref);
        assertEquals(0, o.antenna_h_m, 0);
        assertEquals(0, o.hold_kmh);
        assertFalse(o.compass);
        assertTrue(mock_opts.from_args(null).send);
        assertTrue(mock_opts.or_default(null).send);
    }

    @Test
    public void args_from_dart_and_tasker() {
        final Map<String, Object> a = new HashMap<>();
        a.put(mock_opts.ARG_SEND, false);
        a.put(mock_opts.ARG_ALT_REF, "msl");
        a.put(mock_opts.ARG_ANTENNA_H, 1.8);
        a.put(mock_opts.ARG_HOLD_KMH, 2);
        a.put(mock_opts.ARG_COMPASS, true);
        mock_opts.opts o = mock_opts.from_args(a);
        assertFalse(o.send);
        assertEquals(mock_opts.ALT_MSL, o.alt_ref);
        assertEquals(1.8, o.antenna_h_m, 0);
        assertEquals(2, o.hold_kmh);
        assertTrue(o.compass);
        // Tasker's config: strings
        a.put(mock_opts.ARG_SEND, " FALSE ");
        a.put(mock_opts.ARG_ANTENNA_H, "2.0");
        a.put(mock_opts.ARG_HOLD_KMH, "5");
        a.put(mock_opts.ARG_COMPASS, "true");
        o = mock_opts.from_args(a);
        assertFalse(o.send);
        assertEquals(2.0, o.antenna_h_m, 0);
        assertEquals(5, o.hold_kmh);
        assertTrue(o.compass);
    }

    @Test
    public void garbage_args_are_the_defaults_never_a_crash() {
        final Map<String, Object> a = new HashMap<>();
        a.put(mock_opts.ARG_SEND, "maybe");
        a.put(mock_opts.ARG_ALT_REF, "orthometric-ish");
        a.put(mock_opts.ARG_ANTENNA_H, "1,8");
        a.put(mock_opts.ARG_HOLD_KMH, 4); // not offered
        a.put(mock_opts.ARG_COMPASS, 1);
        final mock_opts.opts o = mock_opts.from_args(a);
        assertTrue(o.send);
        assertEquals(mock_opts.ALT_ELLIPSOIDAL, o.alt_ref);
        assertEquals(0, o.antenna_h_m, 0);
        assertEquals(0, o.hold_kmh);
        assertFalse(o.compass);
        for (Object v : new Object[]{-1.0, Double.NaN, Double.POSITIVE_INFINITY, 101.0, "x", null, new Object()})
            assertEquals("" + v, 0, mock_opts.antenna_h(v), 0);
        assertEquals(100, mock_opts.antenna_h(100.0), 0);
        assertEquals(0, mock_opts.hold_kmh(2.5));
        assertEquals(0, mock_opts.hold_kmh(null));
    }

    @Test
    public void the_trace_line_has_no_typed_number() {
        final Map<String, Object> a = new HashMap<>();
        a.put(mock_opts.ARG_ANTENNA_H, 1.83);
        a.put(mock_opts.ARG_HOLD_KMH, 3);
        final String line = mock_opts.for_log(mock_opts.from_args(a));
        assertFalse(line, line.contains("1.83"));
        assertTrue(line, line.contains("antenna height set"));
        assertTrue(line, line.contains("hold below 3 km/h"));
        assertTrue(mock_opts.for_log(mock_opts.DEFAULTS).contains("antenna height none"));
    }

    // the Tasker / broadcast config can set them (BT_MOCK_ARGS)
    @Test
    public void tasker_config_reaches_the_options() throws Exception {
        final HashMap<String, Object> args = new HashMap<>();
        final org.json.JSONObject o = new org.json.JSONObject();
        o.put(mock_opts.ARG_SEND, false);
        o.put(mock_opts.ARG_HOLD_KMH, 1);
        com.clearevo.bluetooth_gnss.Util.apply_connect_overrides(args, o);
        final mock_opts.opts m = mock_opts.from_args(args);
        assertFalse(m.send);
        assertEquals(1, m.hold_kmh);
    }

    // ---- altitude ----

    static Map<String, Object> rmc() {
        final Map<String, Object> p = new HashMap<>();
        p.put("lat_ts", 1_765_000_000_000L);
        p.put("lat", 51.4);
        p.put("lon", -0.001);
        p.put("status", "Valid");
        p.put("hdop", 0.9);
        return p;
    }

    @Test
    public void altitude_reference() {
        final Map<String, Object> p = rmc();
        p.put("alt", 45.0);
        p.put("ellipsoidal_height", 92.0);
        bluetooth_gnss_service.fix f = bluetooth_gnss_service.fix_from_params(p, 5, new String[]{}, mock_opts.ALT_ELLIPSOIDAL);
        assertEquals(92.0, f.alt, 0);
        assertTrue(f.alt_is_ellipsoidal);
        f = bluetooth_gnss_service.fix_from_params(p, 5, new String[]{}, mock_opts.ALT_MSL);
        assertEquals(45.0, f.alt, 0);
        assertFalse(f.alt_is_ellipsoidal);
        // the 3-argument form is the old rule
        assertEquals(92.0, bluetooth_gnss_service.fix_from_params(p, 5, new String[]{}).alt, 0);
    }

    @Test
    public void ellipsoidal_wanted_but_no_separation_sends_msl_and_says_so() {
        final Map<String, Object> p = rmc();
        p.put("alt", 45.0);
        final bluetooth_gnss_service.fix f = bluetooth_gnss_service.fix_from_params(p, 5, new String[]{}, mock_opts.ALT_ELLIPSOIDAL);
        assertEquals(45.0, f.alt, 0);
        assertFalse("the screen must not call it ellipsoidal", f.alt_is_ellipsoidal);
        p.put("ellipsoidal_height", "92"); // not a number: not a separation
        assertFalse(mock_opts.alt_is_ellipsoidal(p, mock_opts.ALT_ELLIPSOIDAL));
    }

    @Test
    public void no_altitude_stays_unknown() {
        final Map<String, Object> p = rmc(); // an RMC-only receiver
        for (String ref : new String[]{mock_opts.ALT_ELLIPSOIDAL, mock_opts.ALT_MSL})
            assertTrue(Double.isNaN(bluetooth_gnss_service.fix_from_params(p, 5, new String[]{}, ref).alt));
        assertTrue(Double.isNaN(mock_opts.alt_sent(Double.NaN, 1.8, 0)));
        assertTrue(Double.isNaN(mock_opts.alt_sent(Double.POSITIVE_INFINITY, 0, 0)));
        assertEquals(43.2 - 0.5, mock_opts.alt_sent(45.0, 1.8, -0.5), 1e-9);
        assertEquals(45.0, mock_opts.alt_sent(45.0, 0, 0), 0);
    }

    // ---- stationary hold ----

    static final long S = 1_000_000_000L;

    @Test
    public void hold_off_never_holds() {
        final mock_opts.hold h = new mock_opts.hold();
        assertFalse(mock_opts.hold_step(h, 51.4, 0, 0.0, 0, S));
        assertFalse(mock_opts.hold_step(h, 51.4, 0, 0.0, -2, 2 * S));
    }

    @Test
    public void hold_freezes_the_first_slow_position_and_releases_above_the_speed() {
        final mock_opts.hold h = new mock_opts.hold();
        assertTrue(mock_opts.hold_step(h, 51.40000, 0.00000, 0.2, 2, S));
        assertEquals(51.4, h.lat, 0);
        // receiver noise of a few metres: the anchor stays
        assertTrue(mock_opts.hold_step(h, 51.40003, 0.00004, 0.3, 2, 2 * S));
        assertEquals(51.4, h.lat, 0);
        assertEquals(0.0, h.lon, 0);
        // 2 km/h = 0.556 m/s: at it, released
        assertFalse(mock_opts.hold_step(h, 51.40010, 0, 2 / 3.6, 2, 3 * S));
        // slow again: a new anchor where it stopped
        assertTrue(mock_opts.hold_step(h, 51.40020, 0, 0.1, 2, 4 * S));
        assertEquals(51.4002, h.lat, 0);
    }

    @Test
    public void unknown_speed_or_position_releases() {
        final mock_opts.hold h = new mock_opts.hold();
        assertTrue(mock_opts.hold_step(h, 51.4, 0, 0.1, 1, S));
        assertFalse(mock_opts.hold_step(h, 51.4, 0, Double.NaN, 1, 2 * S));
        assertTrue(mock_opts.hold_step(h, 51.4, 0, 0.1, 1, 3 * S));
        assertFalse(mock_opts.hold_step(h, 51.4, 0, -1, 1, 4 * S));
        assertFalse(mock_opts.hold_step(h, Double.NaN, 0, 0.1, 1, 5 * S));
        assertFalse(mock_opts.hold_step(h, 51.4, 0, Double.POSITIVE_INFINITY, 1, 6 * S));
    }

    @Test
    public void a_slow_drift_moves_the_anchor() {
        final mock_opts.hold h = new mock_opts.hold();
        mock_opts.hold_step(h, 51.4, 0, 0.2, 5, S);
        // 9 m north: still held at the anchor
        assertTrue(mock_opts.hold_step(h, 51.4 + 9 / 111_320.0, 0, 0.2, 5, 2 * S));
        assertEquals(51.4, h.lat, 0);
        // 11 m: the anchor moves to the live position
        final double lat = 51.4 + 11 / 111_320.0;
        assertTrue(mock_opts.hold_step(h, lat, 0, 0.2, 5, 3 * S));
        assertEquals(lat, h.lat, 0);
    }

    @Test
    public void a_gap_in_fixes_starts_a_new_anchor() {
        final mock_opts.hold h = new mock_opts.hold();
        mock_opts.hold_step(h, 51.4, 0, 0.2, 5, S);
        // the link was down 6 s and the receiver came back 5 m away, still slow
        final double lat = 51.4 + 5 / 111_320.0;
        assertTrue(mock_opts.hold_step(h, lat, 0, 0.2, 5, 7 * S + 1));
        assertEquals(lat, h.lat, 0);
    }

    // ---- compass ----

    static float[] quat_z(double deg) { // rotation about the up axis (yaw), phone flat
        final double t = Math.toRadians(deg) / 2;
        return new float[]{0, 0, (float) Math.sin(t), (float) Math.cos(t)};
    }

    // q = q_yaw * q_pitch(+90 about X): stood up, then turned
    static float[] upright(double yaw_deg) {
        final double a = Math.toRadians(yaw_deg) / 2, b = Math.toRadians(90) / 2;
        final double zw = Math.cos(a), zz = Math.sin(a), xw = Math.cos(b), xx = Math.sin(b);
        // (zw + zz k)(xw + xx i) = zw xw + zw xx i + zz xw k + zz xx (k i = j)
        return new float[]{(float) (zw * xx), (float) (zz * xx), (float) (zz * xw), (float) (zw * xw)};
    }

    @Test
    public void flat_phone_points_its_top() {
        assertEquals(0, mock_opts.azimuth_from_rotation_vector(new float[]{0, 0, 0, 1}), 1e-6);
        // turning left (counter-clockwise seen from above) by 90 deg: top points west
        assertEquals(270, mock_opts.azimuth_from_rotation_vector(quat_z(90)), 1e-4);
        assertEquals(90, mock_opts.azimuth_from_rotation_vector(quat_z(-90)), 1e-4);
        // 3 values only (no w): computed from the unit length
        assertEquals(270, mock_opts.azimuth_from_rotation_vector(new float[]{0, 0, (float) Math.sin(Math.PI / 4)}), 1e-3);
    }

    @Test
    public void upright_phone_points_its_back() {
        // a car mount: screen to the driver, back to the road ahead
        assertEquals(0, mock_opts.azimuth_from_rotation_vector(upright(0)), 1e-4);
        assertEquals(270, mock_opts.azimuth_from_rotation_vector(upright(90)), 1e-4);
        assertEquals(180, mock_opts.azimuth_from_rotation_vector(upright(180)), 1e-4);
    }

    @Test
    public void bad_vectors_give_no_azimuth() {
        assertTrue(Double.isNaN(mock_opts.azimuth_from_rotation_vector(null)));
        assertTrue(Double.isNaN(mock_opts.azimuth_from_rotation_vector(new float[]{0, 0})));
        assertTrue(Double.isNaN(mock_opts.azimuth_from_rotation_vector(new float[]{Float.NaN, 0, 0, 1})));
        assertTrue(Double.isNaN(mock_opts.azimuth_from_rotation_vector(new float[]{0, 0, 0, 0})));
        assertTrue(Double.isNaN(mock_opts.azimuth_from_rotation_vector(new float[]{3, 3, 3, 3})));
    }

    @Test
    public void compass_reading_must_be_fresh_and_reliable() {
        final long now = 100 * S;
        assertTrue(mock_opts.compass_fresh(10, now - S / 2, 3, now));
        assertFalse(mock_opts.compass_fresh(10, now - 2 * S, 3, now));
        assertFalse("unreliable", mock_opts.compass_fresh(10, now, 0, now));
        assertFalse("never read", mock_opts.compass_fresh(10, 0, 3, now));
        assertFalse(mock_opts.compass_fresh(Double.NaN, now, 3, now));
        assertFalse("from the future", mock_opts.compass_fresh(10, now + S, 3, now));
    }

    @Test
    public void bearing_course_while_moving_compass_only_when_stopped() {
        double[] b = mock_opts.bearing_pick(123, true, true, 10, 2);
        assertEquals(123, b[0], 0);
        assertEquals(mock_opts.BEARING_COURSE, mock_opts.bearing_src(b[1]));
        b = mock_opts.bearing_pick(Double.NaN, true, true, 359, 3);
        assertEquals(2, b[0], 1e-9); // true north: magnetic + declination, wrapped
        assertEquals(mock_opts.BEARING_COMPASS, mock_opts.bearing_src(b[1]));
        assertEquals(355, mock_opts.bearing_pick(Double.NaN, true, true, 2, -7)[0], 1e-9);
        // off, stale, unknown declination: no bearing (never 0)
        assertTrue(Double.isNaN(mock_opts.bearing_pick(Double.NaN, false, true, 10, 2)[0]));
        assertTrue(Double.isNaN(mock_opts.bearing_pick(Double.NaN, true, false, 10, 2)[0]));
        assertTrue(Double.isNaN(mock_opts.bearing_pick(Double.NaN, true, true, 10, Double.NaN)[0]));
        assertNull(mock_opts.bearing_src(0));
    }

    // ---- the fix path: the real setMock ----

    static Method set_mock() throws Exception {
        final Method m = bluetooth_gnss_service.class.getDeclaredMethod("setMock", double.class, double.class, float.class, float.class,
                double.class, double.class, float.class, boolean.class, int.class, double.class, String.class, long.class, HashMap.class);
        m.setAccessible(true);
        return m;
    }

    static test_connect_reach.svc_reach svc(Map<String, Object> opts) throws Exception {
        final test_connect_reach.svc_reach s = test_connect_reach.svc(bluetooth_gnss_service.SOURCE_BT);
        s.reach_args(new HashMap<>());
        s.m_mock_opts = mock_opts.from_args(opts);
        return s;
    }

    @Test
    public void send_off_reaches_no_provider_and_says_so() throws Exception {
        final Map<String, Object> o = new HashMap<>();
        o.put(mock_opts.ARG_SEND, false);
        final test_connect_reach.svc_reach s = svc(o);
        final HashMap<String, Object> out = new HashMap<>();
        // past the gate it would call Android's LocationManager, which throws in the JVM
        set_mock().invoke(s, 51.4, -0.001, 5f, 5f, 45.0, 90.0, 2f, false, 8, 0.9, "", 1L, out);
        assertEquals(Boolean.TRUE, out.get("mock_send_off"));
        assertEquals(0L, out.get("mock_location_set_ts"));
        assertFalse(bluetooth_gnss_service.mock_taken(out));
        assertEquals(51.4, (double) out.get("lat"), 0); // the screen still gets the position
        assertEquals(90.0, (double) out.get("mock_location_set_bearing"), 0); // moving: the course
        assertEquals("course", out.get("mock_location_bearing_src"));
        assertEquals("position: valid fix, not sent: sending to Android is off in Settings", bluetooth_gnss_service.fix_state_line(4));
    }

    @Test
    public void hold_and_antenna_height_in_the_sent_values() throws Exception {
        final Map<String, Object> o = new HashMap<>();
        o.put(mock_opts.ARG_SEND, false); // the JVM has no LocationManager; the values are computed the same
        o.put(mock_opts.ARG_HOLD_KMH, 2);
        o.put(mock_opts.ARG_ANTENNA_H, 1.8);
        final test_connect_reach.svc_reach s = svc(o);
        HashMap<String, Object> out = new HashMap<>();
        set_mock().invoke(s, 51.4, -0.001, 5f, 5f, 45.0, Double.NaN, 0.1f, false, 8, 0.9, "", 1L, out);
        assertEquals(Boolean.TRUE, out.get("mock_held"));
        assertEquals(43.2, (double) out.get("mock_location_set_alt"), 1e-9);
        assertEquals(45.0, (double) out.get("mock_location_base_alt"), 0); // the receiver's, for the screen
        assertEquals(1.8, (double) out.get("mock_antenna_height_m"), 0);
        assertEquals(2, out.get("mock_hold_kmh"));
        out = new HashMap<>();
        set_mock().invoke(s, 51.40002, -0.001, 5f, 5f, 45.5, Double.NaN, 0.1f, false, 8, 0.9, "", 2L, out);
        assertEquals("held at the first slow position", 51.4, (double) out.get("mock_location_set_lat"), 0);
        assertEquals(51.40002, (double) out.get("mock_location_base_lat"), 0);
        assertEquals("stopped, no compass: no bearing", "none", out.get("mock_location_bearing_src"));
        assertNull(out.get("mock_location_set_bearing"));
        out = new HashMap<>();
        set_mock().invoke(s, 51.40100, -0.001, 5f, 5f, Double.NaN, 45.0, 10f, false, 8, 0.9, "", 3L, out);
        assertEquals("moving: not held, and the key says so", false, out.get("mock_held"));
        assertEquals(51.401, (double) out.get("mock_location_set_lat"), 0);
        assertTrue("no altitude: still unknown", Double.isNaN((double) out.get("mock_location_set_alt")));
    }

    @Test
    public void a_changed_setting_drops_the_anchor_and_turning_send_off_stops_at_once() throws Exception {
        final test_connect_reach.svc_reach s = svc(new HashMap<>());
        final HashMap<String, Object> live = new HashMap<>();
        live.put(mock_opts.ARG_SEND, false);
        live.put(mock_opts.ARG_HOLD_KMH, 1);
        s.setLiveArgs(live); // was on: deactivate (nothing registered here) and no exception
        assertFalse(s.m_mock_opts.send);
        set_mock().invoke(s, 51.4, 0.0, 5f, 5f, 45.0, Double.NaN, 0.1f, false, 8, 0.9, "", 1L, new HashMap<String, Object>());
        assertTrue(s.m_hold.on);
        s.setLiveArgs(live);
        assertNull(s.m_hold);
    }
}
