package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// WP2 accuracy policy and status readouts (status_readouts.java).
public class test_status_readouts {

    static HashMap<String, Object> m(Object... kv) {
        HashMap<String, Object> p = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2)
            p.put((String) kv[i], kv[i + 1]);
        return p;
    }

    @Test
    public void gst_first_then_pubx_then_dop() {
        status_readouts.accuracy a = status_readouts.pick(m("gst_lat_sd", 0.3, "gst_lon_sd", 0.4, "gst_alt_sd", 0.9,
                "UBX_POSITION_hAcc", "2.0", "UBX_POSITION_vAcc", "3.0", "hdop", 1.0, "vdop", 2.0), 5.0);
        assertEquals(0.5, a.h, 1e-9);
        assertEquals("GST", a.h_src);
        assertEquals(0.9, a.v, 1e-9);
        assertEquals("GST", a.v_src);

        a = status_readouts.pick(m("UBX_POSITION_hAcc", "2.0", "UBX_POSITION_vAcc", "3.0", "hdop", 1.0, "vdop", 2.0), 5.0);
        assertEquals(2.0, a.h, 1e-9);
        assertEquals("u-blox PUBX", a.h_src);
        assertEquals(3.0, a.v, 1e-9);

        a = status_readouts.pick(m("hdop", 1.2, "vdop", 2.0), 5.0);
        assertEquals(6.0, a.h, 1e-9);
        assertEquals("HDOP x CEP", a.h_src);
        assertEquals(10.0, a.v, 1e-9);
        assertEquals("VDOP x CEP", a.v_src);
    }

    @Test
    public void half_or_damaged_values_fall_back_never_zero() {
        // GST with only the latitude sigma: not a horizontal figure
        status_readouts.accuracy a = status_readouts.pick(m("gst_lat_sd", 0.3, "hdop", 1.0), 5.0);
        assertEquals("HDOP x CEP", a.h_src);
        // zero, negative, NaN, text: unknown, not perfect
        a = status_readouts.pick(m("gst_lat_sd", 0.0, "gst_lon_sd", 0.0, "UBX_POSITION_hAcc", "0.00", "hdop", Double.NaN), 5.0);
        assertNull(a.h_src);
        assertTrue(Double.isNaN(a.h));
        a = status_readouts.pick(m("UBX_POSITION_hAcc", "x", "UBX_POSITION_vAcc", -1.0, "hdop", "abc"), 5.0);
        assertNull(a.h_src);
        assertNull(a.v_src);
        // gst_alt_sd alone gives the vertical only
        a = status_readouts.pick(m("gst_alt_sd", 1.5), 5.0);
        assertEquals("GST", a.v_src);
        assertNull(a.h_src);
        HashMap<String, Object> out = new HashMap<>();
        status_readouts.put_accuracy(a, out);
        assertFalse("no 3D without a horizontal", out.containsKey("accuracy_3d_m"));
        assertFalse(out.containsKey("accuracy_h_m"));
        assertEquals(1.5, (Double) out.get("accuracy_v_m"), 1e-9);
    }

    @Test
    public void fix_from_params_mocks_the_gst_accuracy() {
        HashMap<String, Object> p = m("lat_ts", 1700000000000L, "lat", 48.1, "lon", 11.5, "status", "Active",
                "hdop", 1.0, "vdop", 1.0, "gst_lat_sd", 0.6, "gst_lon_sd", 0.8);
        bluetooth_gnss_service.fix f = bluetooth_gnss_service.fix_from_params(p, 5.0, new String[]{});
        assertNotNull("premise: a fix", f);
        assertEquals(1.0, f.accuracy, 1e-9);
        assertEquals("GST", f.acc.h_src);
        assertEquals(5.0, f.vaccuracy, 1e-9);
        assertEquals("VDOP x CEP", f.acc.v_src);
        HashMap<String, Object> out = new HashMap<>();
        status_readouts.put_accuracy(f.acc, out);
        assertEquals(Math.sqrt(1 + 25), (Double) out.get("accuracy_3d_m"), 1e-9);
    }

    @Test
    public void fix_labels() {
        assertEquals("RTK fixed", status_readouts.fix_label("Rtk"));
        assertEquals("RTK float", status_readouts.fix_label("FloatRtk"));
        assertEquals("DGNSS", status_readouts.fix_label(2));
        assertEquals("Autonomous", status_readouts.fix_label("1"));
        assertNull(status_readouts.fix_label(null));
        assertNull(status_readouts.fix_label(42));
        assertNull(status_readouts.fix_label("garbage"));
        assertNull(status_readouts.fix_label(-1));
        assertEquals("RTK fixed - from GLO", status_readouts.notif_text("RTK fixed", "GLO"));
        assertEquals("From GLO", status_readouts.notif_text(null, "GLO"));
    }

    static final long S = 1_000_000_000L;

    @Test
    public void rates_measured_over_the_window() {
        status_readouts.rates r = new status_readouts.rates();
        assertTrue(Double.isNaN(status_readouts.rate_hz(r)));
        status_readouts.rate_add(r, 10 * S, 0);
        assertTrue("one fix: no rate", Double.isNaN(status_readouts.rate_hz(r)));
        HashMap<String, Object> out = new HashMap<>();
        status_readouts.put_rates(r, out);
        assertTrue("unknown = absent", out.isEmpty());
        // 10 Hz, 100 bytes a fix, for 20 s: more samples than the ring holds
        long t = 10 * S, b = 0;
        for (int i = 0; i < 200; i++) {
            t += S / 10;
            b += 100;
            status_readouts.rate_add(r, t, b);
        }
        assertEquals(10.0, status_readouts.rate_hz(r), 1e-6);
        assertEquals(1000.0, status_readouts.rate_bps(r), 1e-6);
        // 1 Hz after: the window forgets the 10 Hz part
        for (int i = 0; i < 10; i++) {
            t += S;
            b += 500;
            status_readouts.rate_add(r, t, b);
        }
        assertEquals(1.0, status_readouts.rate_hz(r), 1e-6);
        assertEquals(500.0, status_readouts.rate_bps(r), 1e-6);
        // a gap longer than the window: one fix in it, no rate
        t += 60 * S;
        status_readouts.rate_add(r, t, b);
        assertTrue(Double.isNaN(status_readouts.rate_hz(r)));
        // the byte counter going back (new link): no data rate, the update rate still
        t += S;
        status_readouts.rate_add(r, t, 0);
        assertEquals(1.0, status_readouts.rate_hz(r), 1e-6);
        assertTrue(Double.isNaN(status_readouts.rate_bps(r)));
        // two fixes at the same instant: no division by zero
        status_readouts.rates z = new status_readouts.rates();
        status_readouts.rate_add(z, S, 0);
        status_readouts.rate_add(z, S, 10);
        assertTrue(Double.isNaN(status_readouts.rate_hz(z)));
    }

    public static class recording_service extends bluetooth_gnss_service {
        public List<Map<String, Object>> seen;

        @Override
        void put_status(Map<String, Object> out, Object fix_quality) {
            super.put_status(out, fix_quality);
            seen.add(new HashMap<>(out));
        }
    }

    // through the real handler: the Qstarz object carries its device time and the accuracy source
    @Test
    public void qstarz_device_time_and_accuracy_reach_the_ui_map() throws Exception {
        recording_service svc = (recording_service) test_review_round1.alloc(recording_service.class);
        svc.seen = new ArrayList<>();
        svc.m_device_cep = 2.0;
        final JSONObject q = new JSONObject("{\"fix_status\":3,\"fix_status_matched\":\"3D\",\"rcr\":84,\"millisecond\":700,"
                // strings: the JVM's org.json does not coerce numbers in getString as Android's does
                + "\"latitude\":\"6.41639016\",\"longitude\":\"101.37057211\",\"timestamp_s\":1726303552,\"float_speed_kmh\":0.2,"
                + "\"float_height_m\":27.6,\"heading_degrees\":100.0,\"hdop\":1.5,\"vdop\":1.0,\"satellite_count_view\":20,"
                + "\"satellite_count_used\":4,\"fix_quality\":1,\"battery_percent\":100}");
        for (int i = 0; i < 3; i++)
            svc.on_read_object(new JSONObject(q.toString()));
        assertEquals(3, svc.seen.size());
        Map<String, Object> last = svc.seen.get(2);
        assertTrue("Device time row: " + last, last.get("time") instanceof String && ((String) last.get("time")).length() > 8);
        assertEquals("HDOP x CEP", last.get("accuracy_h_src"));
        assertEquals(3.0, (Double) last.get("accuracy_h_m"), 1e-9);
        assertTrue("an update rate after three packets: " + last, last.containsKey("rx_rate_hz"));
        assertEquals("Autonomous", svc.m_notif_fix);
    }

    // through the real onPositionUpdate: the parser's state at an RMC gets the accuracy and its source
    @Test
    public void nmea_state_gets_the_accuracy_source() throws Exception {
        recording_service svc = (recording_service) test_review_round1.alloc(recording_service.class);
        svc.seen = new ArrayList<>();
        svc.m_device_cep = 5.0;
        HashMap<String, Object> p = m("lat_ts", System.currentTimeMillis(), "lat", 48.1, "lon", 11.5, "status", "Active",
                "hdop", 1.0, "vdop", 1.0, "gst_lat_sd", 0.03, "gst_lon_sd", 0.04, "gst_alt_sd", 0.05, "ANY_fix_quality", "Rtk");
        svc.onPositionUpdate(p);
        assertEquals("GST", p.get("accuracy_h_src"));
        assertEquals(0.05, (Double) p.get("accuracy_h_m"), 1e-9);
        assertEquals("GST", p.get("accuracy_v_src"));
        assertEquals("RTK fixed", svc.m_notif_fix);
        // a void RMC: no accuracy claimed
        HashMap<String, Object> v = m("lat_ts", System.currentTimeMillis(), "lat", 48.1, "lon", 11.5, "status", "Invalid", "hdop", 1.0);
        svc.onPositionUpdate(v);
        assertFalse(v.containsKey("accuracy_h_src"));
    }
}
