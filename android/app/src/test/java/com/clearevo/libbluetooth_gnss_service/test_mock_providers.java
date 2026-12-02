package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// Mock-location consensus (Dec 2026, FakeTraveler, Mock-my-GPS, anyloc, gnss-link, locationjoystick):
// gps + network + the LocationManager fused test provider on API 31+, plus Play services' setMockMode.
public class test_mock_providers {

    @Test
    public void fused_test_provider_on_android_12_and_up() {
        assertTrue(bluetooth_gnss_service.lm_test_provider("fused", 31));
        assertTrue(bluetooth_gnss_service.lm_test_provider("fused", 36));
        assertFalse("LocationManager has no fused provider before API 31", bluetooth_gnss_service.lm_test_provider("fused", 30));
        assertTrue(bluetooth_gnss_service.lm_test_provider("gps", 26));
        assertTrue(bluetooth_gnss_service.lm_test_provider("network", 26));
    }

    @Test
    public void fused_status_logged_on_change_only() {
        String l = bluetooth_gnss_service.fused_status_line(null, "ok");
        assertTrue(l != null && l.contains("ok"));
        assertNull(bluetooth_gnss_service.fused_status_line("ok", "ok"));
        l = bluetooth_gnss_service.fused_status_line("ok", "failed: ApiException 17");
        assertTrue(l != null && l.contains("ApiException 17"));
        assertNull(bluetooth_gnss_service.fused_status_line("failed: ApiException 17", "failed: ApiException 17"));
        l = bluetooth_gnss_service.fused_status_line("failed: x", "ok");
        assertTrue(l != null && l.contains("ok"));
    }
}
