package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * WP15, Java side: the compass for the screen (compass_view, pure), the accuracy alarm in feet
 * and inches / US survey feet (alarm_rules, ui_text JA), and the Receiver data page keeping a
 * whole UBX frame of the kinds the app decodes (rx_frames).
 */
public class test_wp15 {
    // quaternion (x, y, z, w) of a turn about the device's z axis (phone flat, screen up) by deg
    static float[] flat(double deg) {
        final double h = Math.toRadians(deg) / 2;
        return new float[]{0, 0, (float) Math.sin(h), (float) Math.cos(h)};
    }

    // phone held upright (screen facing the person), then turned about world up by deg
    static float[] upright(double yaw_deg) {
        // pitch +90 about the device x axis, then yaw about world z: q = qz * qx
        final double a = Math.toRadians(90) / 2, b = Math.toRadians(yaw_deg) / 2;
        final double qx = Math.sin(a), qw1 = Math.cos(a);
        final double zz = Math.sin(b), zw = Math.cos(b);
        // (0,0,zz,zw) * (qx,0,0,qw1)
        final double x = zw * qx;
        final double y = zz * qx;
        final double z = zz * qw1;
        final double w = zw * qw1;
        return new float[]{(float) x, (float) y, (float) z, (float) w};
    }

    static double az_cw(double rotation_vector_ccw_deg) {
        // a rotation of +d about z (counter-clockwise seen from above) turns the top edge west
        return (360 - rotation_vector_ccw_deg) % 360;
    }

    // azimuths compared across north (359.999 equals 0)
    static void near(String why, double want, double got) {
        assertEquals(why, 0, compass_view.turn(want, got), 1e-3);
    }

    @Test
    public void flat_phone_screen_top_azimuth_for_every_display_rotation() {
        assertEquals(0, compass_view.screen_azimuth(flat(0), 0), 1e-4);
        for (double d : new double[]{10, 45, 90, 179, 270, 300}) {
            final double top = az_cw(d);
            near("d=" + d, top, compass_view.screen_azimuth(flat(d), 0));
            // landscape: the screen's top is the device's left (90) or right (270) edge
            near("r90 d=" + d, (top + 270) % 360, compass_view.screen_azimuth(flat(d), 90));
            near("r180 d=" + d, (top + 180) % 360, compass_view.screen_azimuth(flat(d), 180));
            near("r270 d=" + d, (top + 90) % 360, compass_view.screen_azimuth(flat(d), 270));
        }
        // three values: the fourth (w) is computed, as older Android sends it
        final float[] f = flat(90);
        assertEquals(270, compass_view.screen_azimuth(new float[]{f[0], f[1], f[2]}, 0), 1e-3);
    }

    @Test
    public void upright_phone_uses_the_direction_the_back_faces() {
        // upright facing north: the back camera looks north
        assertEquals(0, compass_view.screen_azimuth(upright(0), 0), 1e-3);
        final double a = compass_view.screen_azimuth(upright(90), 0);
        assertEquals(270, a, 1e-3);
    }

    @Test
    public void unusable_readings_are_nan_never_a_heading() {
        assertTrue(Double.isNaN(compass_view.screen_azimuth(null, 0)));
        assertTrue(Double.isNaN(compass_view.screen_azimuth(new float[]{0, 0}, 0)));
        assertTrue(Double.isNaN(compass_view.screen_azimuth(new float[]{Float.NaN, 0, 0, 1}, 0)));
        assertTrue(Double.isNaN(compass_view.screen_azimuth(new float[]{0, 0, 0, 0}, 0)));
        assertTrue(Double.isNaN(compass_view.screen_azimuth(new float[]{3, 3, 3, 3}, 0)));
        // a bad display rotation is taken as 0, never a throw
        assertEquals(compass_view.screen_azimuth(flat(30), 0), compass_view.screen_azimuth(flat(30), 45), 1e-9);
        assertEquals(compass_view.screen_azimuth(flat(30), 90), compass_view.screen_azimuth(flat(30), -270), 1e-9);
    }

    @Test
    public void readings_are_throttled_but_alive() {
        final long ms = 1_000_000L;
        assertTrue(compass_view.emit_due(Double.NaN, 0, 10, 0));
        assertFalse(compass_view.emit_due(10, 0, Double.NaN, 500 * ms));
        assertFalse("under 100 ms", compass_view.emit_due(10, 0, 50, 50 * ms));
        assertTrue(compass_view.emit_due(10, 0, 11, 150 * ms));
        assertFalse("under half a degree", compass_view.emit_due(10, 0, 10.3, 150 * ms));
        assertTrue("alive every 2 s", compass_view.emit_due(10, 0, 10.0, 2_100 * ms));
        assertTrue("across north", compass_view.emit_due(359.9, 0, 0.6, 150 * ms));
        assertTrue("a clock going back", compass_view.emit_due(10, 1_000 * ms, 10, 0));
        assertEquals(20, compass_view.turn(350, 10), 1e-9);
        assertEquals(-20, compass_view.turn(10, 350), 1e-9);
    }

    @Test
    public void accuracy_alarm_words_in_every_length_unit() {
        assertEquals("Accuracy worse than 1' 3.7\"",
                alarm_rules.text(test_alarms.cfg(alarm_rules.K_ACC_M, 0.4, "alarm_len_unit", "ft_in"), alarm_rules.ACC));
        assertEquals("Accuracy worse than 3.3 ftUS",
                alarm_rules.text(test_alarms.cfg(alarm_rules.K_ACC_M, 1.0, "alarm_len_unit", "us_ft"), alarm_rules.ACC));
        assertEquals("Accuracy worse than 0.16 ftUS",
                alarm_rules.text(test_alarms.cfg(alarm_rules.K_ACC_M, 0.05, "alarm_len_unit", "us_ft"), alarm_rules.ACC));
        assertEquals("1' 0.0\"", alarm_rules.feet_inches(0.30479));
        assertEquals("0' 5.9\"", alarm_rules.feet_inches(0.15));
        // the new key wins; without it the old switch; anything else is metric
        assertEquals("Accuracy worse than 3.3 ft",
                alarm_rules.text(test_alarms.cfg(alarm_rules.K_ACC_M, 1.0, "alarm_feet", true), alarm_rules.ACC));
        assertEquals("Accuracy worse than 1 m",
                alarm_rules.text(test_alarms.cfg(alarm_rules.K_ACC_M, 1.0, "alarm_feet", true, "alarm_len_unit", "metric"), alarm_rules.ACC));
        assertEquals("Accuracy worse than 3.3 ft",
                alarm_rules.text(test_alarms.cfg(alarm_rules.K_ACC_M, 1.0, "alarm_feet", true, "alarm_len_unit", "cubits"), alarm_rules.ACC));
        assertEquals("Accuracy worse than 1 m",
                alarm_rules.text(test_alarms.cfg(alarm_rules.K_ACC_M, 1.0, "alarm_len_unit", "cubits"), alarm_rules.ACC));
        assertEquals("ft_in", test_alarms.cfg(alarm_rules.K_ACC_M, 1.0, "alarm_len_unit", " ft_in ").len);
        assertTrue(test_alarms.cfg(alarm_rules.K_ACC_M, 1.0, "alarm_len_unit", "us_ft").feet);
    }

    @Test
    public void accuracy_alarm_words_in_japanese() {
        assertEquals("精度が 1' 3.7\" より悪い", ui_text.t_in("ja", "Accuracy worse than 1' 3.7\""));
        assertEquals("精度が 3.3 ftUS より悪い", ui_text.t_in("ja", "Accuracy worse than 3.3 ftUS"));
        assertEquals("精度が 3.3 ft より悪い", ui_text.t_in("ja", "Accuracy worse than 3.3 ft"));
        final String cleared = ui_text.t_in("ja", "Accuracy worse than 1' 3.7\": cleared after 3 s");
        assertTrue(cleared, cleared.startsWith("精度が 1' 3.7\" より悪い"));
    }

    static List<rx_frames.item> frame(byte[] all) {
        final rx_frames.state s = new rx_frames.state();
        final List<rx_frames.item> out = new ArrayList<>();
        rx_frames.feed(s, all, all.length, 0, 1000, out);
        return out;
    }

    @Test
    public void decoded_ubx_kinds_keep_their_whole_frame_for_the_page() {
        final byte[] pvt = test_rx_data.ubx(0x01, 0x07, new byte[92]);
        final rx_frames.item a = frame(pvt).get(0);
        assertEquals("ubx", a.kind);
        assertFalse(a.text, a.text.contains("bytes)"));
        assertEquals(100 * 3 - 1, a.text.length());
        final byte[] sat = test_rx_data.ubx(0x01, 0x35, new byte[8 + 12 * 40]);
        assertFalse(frame(sat).get(0).text.contains("bytes)"));
        // a kind the app does not decode is cut as before
        final rx_frames.item o = frame(test_rx_data.ubx(0x02, 0x15, new byte[200])).get(0);
        assertTrue(o.text, o.text.endsWith("... (+144 bytes)"));
        // and the cap holds for a decoded kind too
        final rx_frames.item big = frame(test_rx_data.ubx(0x01, 0x35, new byte[2000])).get(0);
        assertTrue(big.text, big.text.endsWith("... (+" + (2008 - rx_frames.HEX_DECODE_MAX) + " bytes)"));
    }
}
