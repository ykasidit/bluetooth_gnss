package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

// Review round 1 (parity), R1-P1: the battery level of a Bluetooth LE receiver (SW Maps shows
// it "for compatible Bluetooth LE receivers"; the matrix had ours as Qstarz only).
public class test_ble_battery {

    @Before
    @After
    public void clean() {
        ble_battery.reset();
    }

    @Test
    public void percent_takes_a_battery_level_and_nothing_else() {
        assertEquals(0, ble_battery.percent(new byte[]{0}));
        assertEquals(87, ble_battery.percent(new byte[]{87}));
        assertEquals(100, ble_battery.percent(new byte[]{100}));
        assertEquals("extra bytes after the level are ignored", 55, ble_battery.percent(new byte[]{55, 1, 2}));
        assertEquals(-1, ble_battery.percent(null));
        assertEquals(-1, ble_battery.percent(new byte[]{}));
        assertEquals("above 100 is not a level", -1, ble_battery.percent(new byte[]{101}));
        assertEquals("0xFF is not -1 percent", -1, ble_battery.percent(new byte[]{(byte) 0xff}));
    }

    @Test
    public void unknown_is_left_out_and_garbage_keeps_the_last_level() {
        final Map<String, Object> out = new HashMap<>();
        ble_battery.put(out);
        assertFalse("unknown is not a number", out.containsKey(ble_battery.KEY));
        ble_battery.note(new byte[]{(byte) 200});
        ble_battery.put(out);
        assertFalse(out.containsKey(ble_battery.KEY));
        ble_battery.note(new byte[]{64});
        ble_battery.note(new byte[]{});
        ble_battery.note(new byte[]{(byte) 250});
        ble_battery.put(out);
        assertEquals(64, out.get(ble_battery.KEY));
    }

    @Test
    public void a_level_that_is_not_notified_is_read_again_every_five_minutes() {
        final long t0 = 1_000L;
        assertFalse("never read: the first read follows the link setup", ble_battery.reread_due(0, t0 + ble_battery.REREAD_NS * 3, false));
        assertFalse(ble_battery.reread_due(t0, t0 + ble_battery.REREAD_NS - 1, false));
        assertTrue(ble_battery.reread_due(t0, t0 + ble_battery.REREAD_NS, false));
        assertFalse("a receiver that notifies is not polled", ble_battery.reread_due(t0, t0 + ble_battery.REREAD_NS * 10, true));
    }

    // through the link's own handlers and the service's per-fix status
    @Test
    public void the_gatt_answer_reaches_the_fix_event_and_ends_with_the_link() throws Exception {
        final rfcomm_conn_mgr m = (rfcomm_conn_mgr) test_review_round1.alloc(rfcomm_conn_mgr.class);
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        final UUID other = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");

        Map<String, Object> out = new HashMap<>();
        svc.put_status(out, "1");
        assertFalse("no battery service: no row value", out.containsKey("rx_battery_pct"));

        assertFalse("receiver data is not a battery level", m.battery_note(other, new byte[]{50}, 0));
        assertFalse("a failed read is not a level", m.battery_note(ble_battery.LEVEL, new byte[]{50}, 133));
        assertFalse(m.battery_note(ble_battery.LEVEL, null, 0));
        svc.put_status(out, "1");
        assertFalse(out.containsKey("rx_battery_pct"));

        assertTrue(m.battery_note(ble_battery.LEVEL, new byte[]{87}, 0));
        svc.put_status(out, "1");
        assertEquals(87, out.get("rx_battery_pct"));

        m.close_gatt(); // the link ends: the next receiver does not show this one's battery
        out = new HashMap<>();
        svc.put_status(out, "1");
        assertFalse(out.containsKey("rx_battery_pct"));
    }
}
