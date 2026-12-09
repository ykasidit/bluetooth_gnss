package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

// UX review round 4 (Dec 2026): each test fails on the code it was written against.
public class test_review_ux4 {

    // onPositionUpdate() is the service's one way to the activity for NMEA (mainActivity.onPositionUpdate
    // at its end); MainActivity itself cannot be made on the JVM (FlutterActivity's static init)
    public static class recording_service extends bluetooth_gnss_service {
        public List<HashMap<String, Object>> events;

        @Override
        public void onPositionUpdate(HashMap<String, Object> params_map) {
            events.add(params_map);
        }
    }

    // UX4-9 bluetooth_gnss_service.java:895-920 (on_read_object) with lib/channels.dart:190-212.
    // The screen's "The receiver sends no RMC sentence - nothing is sent" state (UX review 1,
    // UX1-9) is decided in Dart from an engine event that carries a GGA count and no RMC count.
    // The service sends an engine event only from the RMC branch, so a receiver that sends GGA
    // but no RMC never produces one: the state cannot be reached on a phone, and the screen
    // stays on "Waiting for data ... the receiver may not be sending NMEA data" while NMEA
    // arrives. The Dart test of UX1-9 sends an event the service never sends.
    @Test
    public void gga_only_receiver_reaches_the_screen() throws Exception {
        recording_service svc = (recording_service) test_review_round1.alloc(recording_service.class);
        svc.events = new ArrayList<>();
        svc.gga_only_reset();
        svc.m_session_ns -= 12_000_000_000L; // the session began 12 s ago: past the first-RMC wait
        for (int i = 1; i <= 30; i++) {
            // the parser's object for a GGA, as nmea_parser.rs builds it ("state" only rides on an RMC)
            JSONObject o = new JSONObject("{\"type\":\"nmea\",\"name\":\"GGA\",\"talker\":\"GP\","
                    + "\"nmea\":\"$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47\"}");
            svc.on_read_object(o);
        }
        assertTrue("30 GGA sentences and no RMC: " + svc.events.size() + " engine events were sent towards the activity"
                + " - Dart's SendState.noRmc (GGA counted, no RMC) can never be set", svc.events.size() > 0);
    }

    @Test
    public void gga_only_due_rules() {
        final long S = 1_000_000_000L, t = 100 * S;
        assertFalse("session 1 s old, no RMC yet: the epoch's RMC may still come", bluetooth_gnss_service.gga_only_due(0, t - S, 0, t, 0));
        assertTrue("session 11 s old (R30-B1: an RMC every 10 s may still come), no RMC, nothing sent", bluetooth_gnss_service.gga_only_due(0, t - 11 * S, 0, t, 0));
        assertFalse("sent 0.5 s ago", bluetooth_gnss_service.gga_only_due(0, t - 20 * S, t - S / 2, t, 0));
        assertTrue("sent 1 s ago", bluetooth_gnss_service.gga_only_due(0, t - 20 * S, t - S, t, 0));
        assertFalse("RMC 1 s ago: the normal path reports", bluetooth_gnss_service.gga_only_due(t - S, t - 10 * S, 0, t, S));
        assertTrue("RMC at 1 Hz stopped 3 s ago", bluetooth_gnss_service.gga_only_due(t - 3 * S, t - 10 * S, 0, t, S));
    }
}
