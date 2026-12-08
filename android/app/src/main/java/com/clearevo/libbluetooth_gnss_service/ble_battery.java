package com.clearevo.libbluetooth_gnss_service;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Battery level of a Bluetooth LE receiver, from the standard Battery Service (0x180F, Battery
 * Level 0x2A19: one byte, 0..100 percent; Bluetooth SIG Battery Service 1.0). Pure rules plus
 * the one value the GATT callbacks write and the fix path reads. -1 = unknown: a receiver
 * without the service, another kind of link, or no answer yet.
 */
public class ble_battery {

    public static final UUID SERVICE = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb");
    public static final UUID LEVEL = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb");
    public static final String KEY = "rx_battery_pct";
    /** A receiver that does not notify changes is asked again this often. */
    public static final long REREAD_NS = 5L * 60 * 1_000_000_000L;

    /** Written by the BLE link's GATT callbacks, read once per fix. */
    public static final AtomicInteger level = new AtomicInteger(-1);

    /** The percent in a Battery Level value, -1 when it is not one (empty, or above 100). */
    public static int percent(byte[] v) {
        if (v == null || v.length < 1)
            return -1;
        final int p = v[0] & 0xff;
        return p <= 100 ? p : -1;
    }

    /** A value arrived (read answer or notification); garbage leaves the last known level. */
    public static void note(byte[] v) {
        final int p = percent(v);
        if (p >= 0)
            level.set(p);
    }

    public static void reset() {
        level.set(-1);
    }

    /** True when a level that is not notified should be read again. 0 = never read. */
    public static boolean reread_due(long last_read_ns, long now_ns, boolean notifying) {
        return !notifying && last_read_ns != 0 && now_ns - last_read_ns >= REREAD_NS;
    }

    /** The level for the screen, only when known. */
    public static void put(Map<String, Object> out) {
        final int p = level.get();
        if (p >= 0)
            out.put(KEY, p);
    }
}
