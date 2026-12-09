package com.clearevo.libbluetooth_gnss_service;

import org.junit.After;
import org.junit.Test;

import java.util.HashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

// Quick Settings tile and home-screen widget (WP19): what they show and what a tap does.
public class test_surface_rules {
    @After
    public void english() {
        ui_text.set_lang(ui_text.EN);
    }

    static HashMap<String, Object> args(Object... kv) {
        final HashMap<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2)
            m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    static final surface_rules.last BT = surface_rules.last_of(args("bdaddr", "00:11:22:33:44:55"));

    @Test
    public void state_of_the_session() {
        assertEquals(surface_rules.CONNECTED, surface_rules.state_of(true, false, false));
        assertEquals(surface_rules.CONNECTED, surface_rules.state_of(true, true, true));
        assertEquals(surface_rules.CONNECTING, surface_rules.state_of(false, true, false));
        assertEquals(surface_rules.CONNECTING, surface_rules.state_of(false, false, true)); // between auto-reconnect tries
        assertEquals(surface_rules.IDLE, surface_rules.state_of(false, false, false));
    }

    @Test
    public void connected_shows_the_receiver_and_the_fix_and_a_tap_disconnects() {
        final surface_rules.view v = surface_rules.view_of(new surface_rules.snap(surface_rules.CONNECTED, "GLO2", "RTK fixed"), BT, true);
        assertEquals(surface_rules.TILE_ACTIVE, v.tile_state);
        assertEquals(surface_rules.ACT_DISCONNECT, v.action);
        assertEquals("GLO2 - RTK fixed", surface_rules.shown(v));
        assertEquals("GLO2", surface_rules.shown(surface_rules.view_of(new surface_rules.snap(surface_rules.CONNECTED, "GLO2", null), BT, true)));
        assertEquals("Connected", surface_rules.shown(surface_rules.view_of(new surface_rules.snap(surface_rules.CONNECTED, " ", null), BT, true)));
        assertEquals("No fix", surface_rules.shown(surface_rules.view_of(new surface_rules.snap(surface_rules.CONNECTED, "", "No fix"), BT, true)));
    }

    @Test
    public void connecting_is_active_and_a_tap_stops_it() {
        final surface_rules.view v = surface_rules.view_of(new surface_rules.snap(surface_rules.CONNECTING, "GLO2", "RTK fixed"), BT, true);
        assertEquals(surface_rules.TILE_ACTIVE, v.tile_state);
        assertEquals(surface_rules.ACT_DISCONNECT, v.action);
        assertEquals("Connecting...", surface_rules.shown(v)); // no name or fix from an old link
    }

    @Test
    public void idle_connects_only_to_a_saved_receiver_the_gate_allows() {
        assertEquals(surface_rules.ACT_CONNECT, surface_rules.view_of(surface_rules.NONE, BT, false).action);
        assertEquals(surface_rules.TILE_INACTIVE, surface_rules.view_of(surface_rules.NONE, BT, false).tile_state);
        assertEquals(surface_rules.ACT_OPEN, surface_rules.view_of(surface_rules.NONE, surface_rules.last_of(null), true).action);
        assertEquals(surface_rules.ACT_OPEN, surface_rules.view_of(null, surface_rules.last_of(args()), true).action);
        final surface_rules.last ble = surface_rules.last_of(args("bdaddr", "00:11:22:33:44:55", "bt_le", true));
        assertEquals(experimental.BLE, ble.feature);
        final surface_rules.view off = surface_rules.view_of(surface_rules.NONE, ble, false);
        assertEquals(surface_rules.ACT_OPEN, off.action);
        assertEquals("Needs an experimental feature", surface_rules.shown(off));
        assertEquals(surface_rules.ACT_CONNECT, surface_rules.view_of(surface_rules.NONE, ble, true).action);
    }

    @Test
    public void the_saved_receiver_and_the_feature_it_needs() {
        assertFalse(surface_rules.last_of(null).saved);
        assertFalse(surface_rules.last_of(args("bdaddr", "")).saved);
        assertFalse(surface_rules.last_of(args("bdaddr", 5)).saved);
        assertFalse(surface_rules.last_of(args("source", "bt")).saved);
        assertFalse(surface_rules.last_of(args("source", "serial9", "bdaddr", "00:11:22:33:44:55")).saved);
        assertNull(BT.feature);
        assertEquals(experimental.BLE, surface_rules.last_of(args("bdaddr", "AA", "bt_le", "true")).feature);
        assertNull(surface_rules.last_of(args("bdaddr", "AA", "bt_le", "yes")).feature);
        assertEquals(experimental.USB, surface_rules.last_of(args("source", "usb")).feature);
        assertEquals(experimental.TCP, surface_rules.last_of(args("source", "TCP")).feature);
        final surface_rules.last demo = surface_rules.last_of(args("source", "demo"));
        assertTrue(demo.saved);
        assertNull(demo.feature);
    }

    @Test
    public void only_a_change_of_what_is_shown_redraws() {
        final surface_rules.snap a = new surface_rules.snap(surface_rules.CONNECTED, "GLO2", "Autonomous");
        assertTrue(surface_rules.changed(null, a));
        assertFalse(surface_rules.changed(a.key(), new surface_rules.snap(surface_rules.CONNECTED, "GLO2", "Autonomous")));
        assertTrue(surface_rules.changed(a.key(), new surface_rules.snap(surface_rules.CONNECTED, "GLO2", "DGNSS")));
        assertTrue(surface_rules.changed(a.key(), surface_rules.NONE));
        // an idle or connecting session keeps no name or fix: a stale one cannot make a change
        assertFalse(surface_rules.changed(surface_rules.NONE.key(), new surface_rules.snap(surface_rules.IDLE, "GLO2", "DGNSS")));
        assertFalse(surface_rules.changed(surface_rules.NONE.key(), null));
    }

    @Test
    public void the_name_is_cleaned_and_capped() {
        assertEquals("a b", new surface_rules.snap(surface_rules.CONNECTED, "a\nb\u0000", null).receiver);
        assertEquals(surface_rules.RECEIVER_MAX, new surface_rules.snap(surface_rules.CONNECTED, "x".repeat(500), null).receiver.length());
        assertEquals("", new surface_rules.snap(surface_rules.CONNECTED, null, null).receiver);
        assertFalse(new surface_rules.snap(surface_rules.CONNECTED, "a|b", null).key().isEmpty());
    }

    @Test
    public void every_text_has_japanese_and_the_name_is_never_translated() {
        for (String s : surface_rules.texts())
            assertNotEquals(s, ui_text.t_in("ja", s));
        for (int q = 0; q <= 8; q++) {
            final String f = status_readouts.fix_label(q);
            if (!f.equals("DGNSS") && !f.equals("PPS")) // the same in Japanese
                assertNotEquals(f, ui_text.t_in("ja", f));
        }
        ui_text.set_lang(ui_text.JA);
        assertEquals("Connected - " + ui_text.t_in("ja", "RTK fixed"),
                surface_rules.shown(surface_rules.view_of(new surface_rules.snap(surface_rules.CONNECTED, "Connected", "RTK fixed"), BT, true)));
        assertEquals(ui_text.t_in("ja", "Not connected"), surface_rules.shown(surface_rules.view_of(surface_rules.NONE, BT, true)));
    }

    @Test
    public void the_service_reports_its_session_and_the_notification_fix_word() throws Exception {
        final bluetooth_gnss_service s = test_ntrip_parity.svc();
        assertEquals(surface_rules.NONE.key(), s.surface_snap().key());
        s.m_notif_fix = "RTK float";
        assertEquals(surface_rules.NONE.key(), s.surface_snap().key()); // not connected: no fix word
        s.m_notif_silent = true;
        s.m_notif_no_fix = true;
        assertEquals(surface_rules.IDLE, s.surface_snap().state);
        s.surface_publish(); // no Android context on a JVM: never throws
    }

    @Test
    public void a_connected_service_tells_no_data_then_no_fix_then_the_fix_type() throws Exception {
        final test_rx_data.link l = new test_rx_data.link();
        final bluetooth_gnss_service s = test_rx_data.svc(l);
        s.m_dev_name = "GLO2";
        s.m_notif_fix = "DGNSS";
        s.m_notif_silent = true;
        s.m_notif_no_fix = true;
        assertEquals(surface_rules.CONNECTED, s.surface_snap().state);
        assertEquals("GLO2", s.surface_snap().receiver);
        assertEquals(surface_rules.NO_DATA, s.surface_snap().fix);
        s.m_notif_silent = false;
        assertEquals("No fix", s.surface_snap().fix);
        s.m_notif_no_fix = false;
        assertEquals("DGNSS", s.surface_snap().fix);
        l.up = false;
        assertEquals(surface_rules.IDLE, s.surface_snap().state);
    }

    // WP16 / WP17 registry: the tile's Connect needs exactly what the service's connect() refuses without
    @Test
    public void every_built_feature_a_link_can_need_is_honoured() {
        assertEquals(java.util.List.of(experimental.SERIAL_PORT), surface_rules.last_of(args("source", "serial", "serial_path", "/dev/ttyS1")).features);
        assertEquals(java.util.List.of(experimental.USB), surface_rules.last_of(args("source", "usb")).features);
        assertEquals(java.util.List.of(experimental.TCP), surface_rules.last_of(args("source", "tcp")).features);
        // RaceBox: LE-only and named so; a paired name or the scan name
        assertEquals(java.util.List.of(experimental.BLE, experimental.RACEBOX),
                surface_rules.last_of(args("bdaddr", "AA:BB:CC:DD:EE:FF"), "RaceBox Mini 1234", true).features);
        assertEquals(java.util.List.of(experimental.BLE, experimental.RACEBOX),
                surface_rules.last_of(args("bdaddr", "AA:BB:CC:DD:EE:FF", "bt_le", true, "bt_name", "RaceBox Micro 9")).features);
        // the paired name wins over a scan name, as in the service
        assertEquals(java.util.List.of(experimental.BLE),
                surface_rules.last_of(args("bdaddr", "AA:BB:CC:DD:EE:FF", "bt_le", true, "bt_name", "RaceBox Micro 9"), "GNSS 5", false).features);
        assertEquals(java.util.List.of(experimental.BLE), surface_rules.last_of(args("bdaddr", "AA"), "QSTARZ 818XT", false).features);
        assertEquals(java.util.List.of(experimental.BLE), surface_rules.last_of(args("bdaddr", "AA"), "LE thing", true).features);
        assertTrue(surface_rules.last_of(args("bdaddr", "AA"), "GLO2", false).features.isEmpty());
        assertTrue(surface_rules.last_of(args("bdaddr", "AA", "bt_name", 7)).features.isEmpty());
        assertTrue(surface_rules.last_of(args("source", "demo"), "RaceBox", true).features.isEmpty());

        // all of them must be on; one off opens the app
        final surface_rules.last rb = surface_rules.last_of(args("bdaddr", "AA"), "RaceBox Mini", true);
        assertTrue(surface_rules.all_allowed(rb, id -> true));
        assertFalse(surface_rules.all_allowed(rb, id -> !id.equals(experimental.RACEBOX)));
        assertFalse(surface_rules.all_allowed(rb, id -> !id.equals(experimental.BLE)));
        assertTrue(surface_rules.all_allowed(null, id -> false));
        assertTrue(surface_rules.all_allowed(BT, id -> false));
        assertEquals(surface_rules.ACT_OPEN, surface_rules.view_of(surface_rules.NONE, rb,
                surface_rules.all_allowed(rb, id -> id.equals(experimental.BLE))).action);

        // every built id is either one a link can need, or one that never stops a link
        final java.util.Set<String> link = java.util.Set.of(experimental.BLE, experimental.USB, experimental.TCP,
                experimental.SERIAL_PORT, experimental.RACEBOX);
        final java.util.Set<String> session_only = java.util.Set.of("ublox", experimental.UBX_ONLY, experimental.USB_RADIO,
                "out_udp_bt", "ntrip_server", experimental.UBLOX_BASE, experimental.SEPTENTRIO);
        int built = 0;
        for (experimental.feature f : experimental.FEATURES) {
            if (!f.built)
                continue;
            built++;
            assertTrue(f.id, link.contains(f.id) ^ session_only.contains(f.id));
        }
        assertEquals(link.size() + session_only.size(), built);
        // no saved receiver ever needs a session-only feature to connect
        for (String src : new String[]{"bt", "usb", "tcp", "serial", "demo"})
            for (String name : new String[]{null, "RaceBox Mini", "QSTARZ", "u-blox F9P", "Septentrio mosaic"})
                for (boolean le : new boolean[]{false, true})
                    for (String f : surface_rules.last_of(args("source", src, "bdaddr", "AA", "bt_le", le), name, le).features)
                        assertTrue(f, link.contains(f));
    }
}
