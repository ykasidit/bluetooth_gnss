package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// Review round R22, reviewer B: a receiver with a fast position and slow status sentences
// (RMC at 10 Hz, GST and GGA at 1 Hz), from the sentences through the real parser over JNI and
// the real on_read_object to what is shown, mocked, alarmed on, recorded and sent as extras.
public class test_review_r22b {

    static final String RMC = "GNRMC,0955%02d.%d0,A,2733.35607,S,15302.15703,E,12.042,084.4,240719,,,D";
    // DGNSS, correction age 1.2 s, station 0120
    static final String GGA = "GNGGA,0955%02d.%d0,2733.35607,S,15302.15703,E,2,10,0.60,33.0,M,-13.0,M,1.2,0120";
    static final String GST = "GNGST,0955%02d.%d0,1.8,,,,0.30,0.40,0.90";
    static final String GSA = "GNGSA,A,3,02,05,06,09,12,17,,,,,,,1.10,0.49,0.99";

    static void feed(bluetooth_gnss_service svc, String body) throws Exception {
        test_review_r20b.feed(svc, test_review_r20b.nmea(body));
    }

    static void rmc(test_review_r20b.svc_b svc, int tenth) throws Exception {
        svc.last = null;
        svc.now_ns += 100_000_000L;
        feed(svc, String.format(RMC, 10 + tenth / 10, tenth % 10));
        assertNotNull("premise: the RMC became an event (tenth " + tenth + ")", svc.last);
        assertTrue("premise: a fix event", svc.last.get("lat") instanceof Number);
    }

    // R22-B1 rust/src/status_fields.rs fresh_epoch (counted RMC epochs). On e85368f gst_* and
    // diff_age_s are in 2 of each 10 RMC states, so within every second the accuracy shown and
    // mocked jumps between GST DRMS (0.5 m) and HDOP x CEP, the Eos hrms extra comes and goes,
    // the correction age the alarm reads is unknown 8 times of 10 and a recording gate on the
    // age drops 8 rows of 10.
    @Test
    public void r22b1_slow_gst_and_gga_hold_between_fast_rmcs() throws Exception {
        test_binary_position.native_needed();
        final test_review_r20b.svc_b svc = test_review_r20b.service();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        final track_rules.gate age_gate = new track_rules.gate(0, 0, 5);
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            NativeParser.reset();
            feed(svc, GSA);
            final List<String> bad = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                if (i % 10 == 0) {
                    feed(svc, String.format(GGA, 10 + i / 10, 0));
                    feed(svc, String.format(GST, 10 + i / 10, 0));
                }
                rmc(svc, i);
                final Map<String, Object> ev = svc.last;
                if (i == 0) {
                    assertEquals("premise: GST is the accuracy source", status_readouts.SRC_GST, ev.get("accuracy_h_src"));
                    assertEquals("premise: DRMS of 0.30 / 0.40", 0.5, ((Number) ev.get("accuracy_h_m")).doubleValue(), 1e-9);
                    assertEquals("premise: the alarm reads the receiver's correction age", 1.2, svc.m_alarm_vals.diff_age, 1e-9);
                }
                if (!status_readouts.SRC_GST.equals(ev.get("accuracy_h_src")))
                    bad.add(i + ": accuracy from " + ev.get("accuracy_h_src"));
                if (!status_readouts.SRC_GST.equals(ev.get("accuracy_v_src")))
                    bad.add(i + ": vertical accuracy from " + ev.get("accuracy_v_src"));
                if (!(svc.m_alarm_vals.acc_h == 0.5))
                    bad.add(i + ": alarm accuracy " + svc.m_alarm_vals.acc_h);
                if (!(svc.m_alarm_vals.diff_age == 1.2))
                    bad.add(i + ": alarm correction age " + svc.m_alarm_vals.diff_age);
                final String why = track_rules.gate_why_params(age_gate, 0.5, ev);
                if (why != null)
                    bad.add(i + ": recording gate refuses the row (" + why + ")");
                final Map<String, Object> x = location_extras.of(ev, 10, status_readouts.pick(ev, 4.0));
                if (!x.containsKey("hrms") || !x.containsKey("diffAge") || !x.containsKey("diffID"))
                    bad.add(i + ": extras " + x.keySet());
            }
            assertTrue("values that came and went between two 1 Hz sentences (tenth: what): " + bad, bad.isEmpty());

            // the rule that stays: GST and the age stop -> the receiver's estimate goes, within
            // 5 s of its own time (as PUBX_FRESH_MS), and the accuracy is no longer GST (the test service has no CEP, so no DOP guess either)
            for (int i = 40; i <= 100; i++) {
                rmc(svc, i);
                if (i > 80) {
                    assertTrue("tenth " + i + ": " + svc.last.get("accuracy_h_src"), !status_readouts.SRC_GST.equals(svc.last.get("accuracy_h_src")));
                    assertNull("tenth " + i, svc.last.get("diff_age_s"));
                    assertTrue("tenth " + i, Double.isNaN(svc.m_alarm_vals.diff_age));
                    assertNotNull("an age gate never passes an unknown age", track_rules.gate_why_params(age_gate, 0.5, svc.last));
                }
            }
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
            NativeParser.reset();
        }
    }
}
