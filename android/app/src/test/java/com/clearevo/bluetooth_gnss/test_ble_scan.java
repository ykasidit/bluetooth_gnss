package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

// BLE scan in the receiver picker (WP8): the per-version requirement, the bound, the result list.
public class test_ble_scan {

    @Test
    public void requirements_per_android_version() {
        assertEquals("Bluetooth is off.", ble_scan.problem(34, false, true, true, true, true));
        // Android 12+: Nearby devices only (neverForLocation): no location needed
        assertNull(ble_scan.problem(31, true, true, false, false, false));
        assertTrue(ble_scan.problem(33, true, false, true, true, true).contains("Nearby devices"));
        // Android 10-11: precise location and location on
        assertTrue(ble_scan.problem(29, true, true, false, true, true).contains("precise location"));
        assertTrue(ble_scan.problem(30, true, true, true, true, false).contains("location turned on"));
        assertNull(ble_scan.problem(30, true, true, true, false, true));
        // Android 8-9: coarse is enough
        assertNull(ble_scan.problem(28, true, true, false, true, true));
        assertTrue(ble_scan.problem(26, true, true, false, false, true).contains("location permission"));
    }

    @Test
    public void scan_time_is_bounded() {
        assertEquals(ble_scan.DEFAULT_MS, ble_scan.scan_ms(null));
        assertEquals(ble_scan.DEFAULT_MS, ble_scan.scan_ms("x"));
        assertEquals(ble_scan.MAX_MS, ble_scan.scan_ms(3_600_000));
        assertEquals(ble_scan.MIN_MS, ble_scan.scan_ms(-5));
        assertEquals(5000, ble_scan.scan_ms(5000));
    }

    @Test
    public void found_devices_named_unique_capped() {
        final Map<String, HashMap<String, Object>> f = new LinkedHashMap<>();
        ble_scan.note(f, "AA:BB:CC:DD:EE:01", "GNSS Mini", false, -60);
        ble_scan.note(f, "AA:BB:CC:DD:EE:01", "GNSS Mini", true, -55); // the NUS uuid came in a later packet
        ble_scan.note(f, "AA:BB:CC:DD:EE:01", "GNSS Mini ", false, -70); // and is not forgotten
        ble_scan.note(f, "AA:BB:CC:DD:EE:02", null, true, -50); // unnamed: never listed
        ble_scan.note(f, "AA:BB:CC:DD:EE:03", "   ", true, -50);
        ble_scan.note(f, null, "x", true, -50);
        assertEquals(1, f.size());
        final HashMap<String, Object> e = f.get("AA:BB:CC:DD:EE:01");
        assertEquals("GNSS Mini", e.get("name"));
        assertEquals(Boolean.TRUE, e.get("nus"));
        assertEquals(-70, e.get("rssi"));
        for (int i = 0; i < 200; i++)
            ble_scan.note(f, "dev" + i, "n" + i, false, -90);
        assertEquals(ble_scan.MAX_DEVICES, f.size());
        ble_scan.note(f, "AA:BB:CC:DD:EE:01", "renamed", false, -40); // a known one still updates
        assertEquals("renamed", f.get("AA:BB:CC:DD:EE:01").get("name"));
    }

    @Test
    public void scan_failure_texts() {
        assertTrue(ble_scan.scan_failed_text(6).contains("Wait 30 seconds"));
        assertTrue(ble_scan.scan_failed_text(4).contains("cannot"));
        assertTrue(ble_scan.scan_failed_text(2).contains("code 2"));
    }
}
