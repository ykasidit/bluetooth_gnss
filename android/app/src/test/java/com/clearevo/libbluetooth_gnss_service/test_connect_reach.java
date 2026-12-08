package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

// Connection reach (WP8): reconnect interval and give-up, open an app after connecting, DEMO
// replay never sent to other apps by default, boot refusal "Tap to connect", scanned BLE names,
// USB port. Pure rules first, then the real service (bytecode Handler fake, as test_review_ux7/8).
public class test_connect_reach {

    // ---- pure ----

    @Test
    public void reconnect_interval_only_the_offered_values() {
        assertEquals(15, connect_reach.reconnect_secs(null));
        assertEquals(5, connect_reach.reconnect_secs(5));
        assertEquals(30, connect_reach.reconnect_secs("30"));
        assertEquals(60, connect_reach.reconnect_secs(60.0));
        for (Object bad : new Object[] {0, 1, -15, 7, 61.5, "abc", "", 3600})
            assertEquals("bad " + bad, 15, connect_reach.reconnect_secs(bad));
    }

    @Test
    public void give_up_count() {
        assertEquals(0, connect_reach.reconnect_max(null));
        assertEquals(10, connect_reach.reconnect_max("10"));
        assertEquals(0, connect_reach.reconnect_max(-1));
        assertEquals(0, connect_reach.reconnect_max(connect_reach.MAX_RECONNECT_TRIES + 1));
        assertEquals(0, connect_reach.reconnect_max(2.5));
        assertFalse("0 = never", connect_reach.give_up(1_000_000, 0));
        assertFalse(connect_reach.give_up(3, 3));
        assertTrue(connect_reach.give_up(4, 3));
        assertEquals("Link lost. Trying again every 30 seconds.", connect_reach.reconnect_text(30));
        assertEquals("Gave up after 1 try to reach X. Tap Connect to try again.", connect_reach.gave_up_text(1, "X"));
        assertEquals("Gave up after 5 tries to reach X. Tap Connect to try again.", connect_reach.gave_up_text(5, "X"));
    }

    @Test
    public void open_app_rules() {
        assertEquals(connect_reach.OPEN_NONE, connect_reach.open_app_action(null, false, true));
        assertEquals(connect_reach.OPEN_NONE, connect_reach.open_app_action("  ", false, true));
        assertEquals(connect_reach.OPEN_NONE, connect_reach.open_app_action("net.osmand", true, true));
        assertEquals(connect_reach.OPEN_NOW, connect_reach.open_app_action("net.osmand", false, true));
        assertEquals(connect_reach.OPEN_NOTIFY, connect_reach.open_app_action("net.osmand", false, false));
        final HashMap<String, Object> a = new HashMap<>();
        a.put(connect_reach.ARG_OPEN_APP, "net.osmand");
        a.put(connect_reach.ARG_STARTED_BY, "boot");
        a.put(connect_reach.ARG_RECONNECT_SECS, 30);
        final HashMap<String, Object> saved = connect_reach.args_to_save(a);
        assertFalse("Tasker / boot starts never open an app", saved.containsKey(connect_reach.ARG_OPEN_APP));
        assertFalse(saved.containsKey(connect_reach.ARG_STARTED_BY));
        assertEquals(30, saved.get(connect_reach.ARG_RECONNECT_SECS));
        assertEquals(0, connect_reach.args_to_save(null).size());
    }

    @Test
    public void demo_labels_and_mock_switch() {
        assertTrue(connect_reach.demo_may_mock(bluetooth_gnss_service.SOURCE_BT, false));
        assertFalse(connect_reach.demo_may_mock(bluetooth_gnss_service.SOURCE_DEMO, false));
        assertTrue(connect_reach.demo_may_mock(bluetooth_gnss_service.SOURCE_DEMO, true));
        assertEquals("", connect_reach.demo_session(bluetooth_gnss_service.SOURCE_BT, true));
        assertEquals("local", connect_reach.demo_session(bluetooth_gnss_service.SOURCE_DEMO, false));
        assertEquals("sent", connect_reach.demo_session(bluetooth_gnss_service.SOURCE_DEMO, true));
        assertEquals("Connected", connect_reach.connected_title(bluetooth_gnss_service.SOURCE_USB, true));
        assertTrue(connect_reach.connected_title(bluetooth_gnss_service.SOURCE_DEMO, false).startsWith("DEMO"));
        assertTrue(connect_reach.connected_title(bluetooth_gnss_service.SOURCE_DEMO, true).startsWith("DEMO"));
        assertEquals("demo", bluetooth_gnss_service.parse_source("DEMO"));
        assertEquals(connect_reach.DEMO_LABEL, bluetooth_gnss_service.stream_label(bluetooth_gnss_service.SOURCE_DEMO, new HashMap<>()));
        assertEquals("The DEMO replay stopped.", bluetooth_gnss_service.end_reason_for(bluetooth_gnss_service.SOURCE_DEMO, false, true, true, "DEMO replay", new java.io.IOException("x")));
        assertTrue(bluetooth_gnss_service.end_reason_for(bluetooth_gnss_service.SOURCE_DEMO, false, false, true, "DEMO replay", new java.io.IOException("x")).startsWith("Could not open the DEMO file"));
        assertNull("the person's own stop", bluetooth_gnss_service.end_reason_for(bluetooth_gnss_service.SOURCE_DEMO, true, true, true, "DEMO replay", null));
    }

    @Test
    public void boot_notice_and_scanned_names() {
        assertTrue(connect_reach.started_by_boot("boot"));
        assertFalse(connect_reach.started_by_boot(null));
        assertFalse(connect_reach.started_by_boot("intent"));
        assertEquals("Tap to connect your receiver", connect_reach.refusal_notice(true)[0]);
        assertEquals("Bluetooth GNSS not connected", connect_reach.refusal_notice(false)[0]);
        assertEquals("Paired", connect_reach.bt_name("Paired", true, "Scan"));
        assertEquals("Scan", connect_reach.bt_name(null, true, " Scan "));
        assertEquals("", connect_reach.bt_name(null, false, "Scan"));
        assertEquals("", connect_reach.bt_name("", true, null));
    }

    @Test
    public void usb_port_arg_is_validated_before_connecting() {
        final HashMap<String, Object> a = new HashMap<>();
        a.put(connect_reach.ARG_USB_PORT, 9);
        try {
            bluetooth_gnss_service.stream_label(bluetooth_gnss_service.SOURCE_USB, a);
            fail("a port past the limit must be refused");
        } catch (IllegalArgumentException expected) {
        }
    }

    // ---- through the real service ----

    public static class svc_reach extends test_review_ux7.svc7 {
        public List<String> opened;
        public volatile boolean front;

        @Override
        boolean app_in_front() {
            return front;
        }

        @Override
        void open_app(String pkg, boolean now) {
            opened.add(pkg + (now ? " now" : " notify"));
        }
    }

    static svc_reach svc(String source) throws Exception {
        final svc_reach s = (svc_reach) test_review_ux8.svc(svc_reach.class, source);
        s.opened = new ArrayList<>();
        return s;
    }

    static void run_posted() {
        final List<Runnable> rs;
        synchronized (test_review_ux5.posted) {
            rs = new ArrayList<>(test_review_ux5.posted);
            test_review_ux5.posted.clear();
        }
        for (Runnable r : rs) {
            try {
                r.run();
            } catch (RuntimeException e) {
                // the session-end runnable asks BluetoothAdapter (a stub here) whether Bluetooth is on
                if (!String.valueOf(e.getMessage()).contains("not mocked"))
                    throw e;
            }
        }
    }

    @Test
    public void reach_args_defaults_keep_todays_behaviour() throws Exception {
        final svc_reach s = svc(bluetooth_gnss_service.SOURCE_BT);
        s.reach_args(new HashMap<>());
        assertEquals(15, s.reconnect_secs());
        assertEquals(15_000, s.reconnect_ms());
        assertEquals(0, s.m_reconnect_max);
        assertFalse(s.m_started_by_boot);
        final HashMap<String, Object> a = new HashMap<>();
        a.put(connect_reach.ARG_RECONNECT_SECS, "5");
        a.put(connect_reach.ARG_RECONNECT_MAX, 3);
        a.put(connect_reach.ARG_STARTED_BY, "boot");
        s.reach_args(a);
        assertEquals(5_000, s.reconnect_ms());
        assertEquals(3, s.m_reconnect_max);
        assertTrue(s.m_started_by_boot);
    }

    @Test
    public void open_app_once_at_the_first_link_of_a_started_session() throws Exception {
        final svc_reach s = svc(bluetooth_gnss_service.SOURCE_BT);
        final HashMap<String, Object> a = new HashMap<>();
        a.put(connect_reach.ARG_OPEN_APP, "net.osmand");
        s.reach_args(a);
        s.front = true;
        s.on_rfcomm_connected();
        run_posted();
        assertEquals(List.of("net.osmand now"), s.opened);
        assertEquals("Connected | Garmin GLO 2", s.notes.get(s.notes.size() - 1));
        // the link drops and auto-reconnect brings it back: not opened again
        s.on_rfcomm_connected();
        run_posted();
        assertEquals(1, s.opened.size());
        // a new start by the person, app in the background: a notification offers it
        s.reach_args(a);
        s.front = false;
        s.on_rfcomm_connected();
        run_posted();
        assertEquals(List.of("net.osmand now", "net.osmand notify"), s.opened);
        // no app chosen: nothing
        s.reach_args(new HashMap<>());
        s.on_rfcomm_connected();
        run_posted();
        assertEquals(2, s.opened.size());
        s.close();
    }

    @Test
    public void demo_link_says_demo_in_the_notification() throws Exception {
        final svc_reach s = svc(bluetooth_gnss_service.SOURCE_DEMO);
        test_review_ux3.set(s, "m_dev_name", connect_reach.DEMO_LABEL);
        s.reach_args(new HashMap<>());
        s.on_rfcomm_connected();
        run_posted();
        assertEquals("DEMO - replaying a file, nothing sent to other apps | DEMO replay", s.notes.get(s.notes.size() - 1));
        s.close();
    }

    @Test
    public void demo_position_is_not_mocked_by_default() throws Exception {
        final svc_reach s = svc(bluetooth_gnss_service.SOURCE_DEMO);
        s.reach_args(new HashMap<>());
        final Method m = bluetooth_gnss_service.class.getDeclaredMethod("setMock", double.class, double.class, float.class, float.class,
                double.class, double.class, float.class, boolean.class, int.class, double.class, String.class, long.class, HashMap.class);
        m.setAccessible(true);
        final HashMap<String, Object> out = new HashMap<>();
        // past the gate it would call Android's LocationManager, which throws in the JVM
        m.invoke(s, 51.4, -0.001, 5f, 5f, 45.0, 90.0, 2f, false, 8, 0.9, "", 0L, out);
        assertEquals(Boolean.TRUE, out.get("mock_demo_not_sent"));
        assertEquals(0L, out.get("mock_location_set_ts"));
        assertFalse(s.mock_taken(out));
    }

    @Test
    public void boot_refusal_offers_tap_to_connect() throws Exception {
        final svc_reach s = svc(bluetooth_gnss_service.SOURCE_BT);
        final HashMap<String, Object> a = new HashMap<>();
        a.put(connect_reach.ARG_STARTED_BY, "boot");
        s.reach_args(a);
        test_review_ux3.set(s, "m_is_foreground", false);
        s.start_foreground("Connecting", "x", ""); // the JVM's startForeground stub throws: a refusal
        assertTrue(s.m_fgs_refused);
        assertTrue(s.notes.get(s.notes.size() - 1).startsWith("Tap to connect your receiver | "));
        assertEquals("bluetooth.CONNECT", s.m_notif_tap_action);

        final svc_reach t = svc(bluetooth_gnss_service.SOURCE_BT);
        t.reach_args(new HashMap<>());
        test_review_ux3.set(t, "m_is_foreground", false);
        t.start_foreground("Connecting", "x", "");
        assertTrue(t.notes.get(t.notes.size() - 1).startsWith("Bluetooth GNSS not connected | "));
        assertNull("not a boot start: the tap only opens the app", t.m_notif_tap_action);
    }

    // auto-reconnect against a receiver that never answers (a closed local port)
    static svc_reach failing_session(int max) throws Exception {
        final svc_reach s = svc(bluetooth_gnss_service.SOURCE_TCP);
        test_review_ux3.set(s, "m_bdaddr", "");
        test_review_ux3.set(s, "m_is_foreground", true);
        test_review_ux3.set(s, "m_auto_reconnect", true);
        final HashMap<String, Object> a = new HashMap<>();
        a.put(connect_reach.ARG_RECONNECT_MAX, max);
        s.reach_args(a);
        s.m_reconnect_ms_test = 30;
        s.closing = true; // the first link was lost
        return s;
    }

    static HashMap<String, Object> closed_port_args() throws Exception {
        final int port;
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = ss.getLocalPort();
        }
        final HashMap<String, Object> args = new HashMap<>();
        args.put(bluetooth_gnss_service.BT_ARG_SOURCE, bluetooth_gnss_service.SOURCE_TCP);
        args.put(bluetooth_gnss_service.BT_ARG_TCP_HOST, "127.0.0.1");
        args.put(bluetooth_gnss_service.BT_ARG_TCP_PORT, port);
        return args;
    }

    static boolean any_note(svc_reach s, String prefix) {
        synchronized (s.notes) {
            for (String n : s.notes)
                if (n.startsWith(prefix))
                    return true;
        }
        return false;
    }

    @Test
    public void auto_reconnect_gives_up_after_the_chosen_count() throws Exception {
        final svc_reach s = failing_session(2);
        s.start_auto_reconnect_thread(closed_port_args());
        final long t0 = System.nanoTime();
        while (!any_note(s, "Not connected | Gave up") && System.nanoTime() - t0 < 10_000_000_000L) {
            run_posted(); // the main thread runs each posted connect; each one fails at once
            Thread.sleep(5);
        }
        final boolean gave_up = any_note(s, "Not connected | Gave up after 2 tries to reach");
        final Thread loop = s.m_auto_reconnect_thread;
        s.stop_auto_reconnect_thread();
        s.close();
        assertTrue("gave up after 2 tries: " + s.notes, gave_up);
        assertNull("the loop ended", loop);
        assertTrue(bluetooth_gnss_service.g_last_end_reason.startsWith("Gave up after 2 tries"));
        assertFalse("no longer 'trying again'", s.is_auto_reconnecting());
    }

    @Test
    public void auto_reconnect_never_gives_up_by_default() throws Exception {
        final svc_reach s = failing_session(0);
        s.start_auto_reconnect_thread(closed_port_args());
        final long t0 = System.nanoTime();
        while (s.m_reconnect_tries < 6 && System.nanoTime() - t0 < 10_000_000_000L) {
            run_posted();
            Thread.sleep(5);
        }
        final int tries = s.m_reconnect_tries;
        final boolean alive = s.m_auto_reconnect_thread != null;
        s.stop_auto_reconnect_thread();
        s.close();
        assertTrue("kept trying: " + tries, tries >= 6);
        assertTrue(alive);
        assertFalse(any_note(s, "Not connected | Gave up"));
    }
}
