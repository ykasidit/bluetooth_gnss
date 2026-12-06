package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.bluetooth.BluetoothDevice;
import android.content.Intent;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.Serializable;
import java.lang.invoke.MethodHandles;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

// UX review round 8 (Dec 2026): what round 7's fixes left out. Each UX8-n test fails on f5c4c1b;
// the *_guard tests pass on it.
public class test_review_ux8 {

    // the real service; start_foreground records what the start asks Android to show
    public static class svc8 extends test_review_ux7.svc7 {
        public List<String> fg;

        @Override
        void start_foreground(String title, String text, String ticker) {
            fg.add(title + " | " + text);
            m_is_foreground = true;
        }
    }

    static test_review_ux7.svc7 svc(Class<?> c, String source) throws Exception {
        final test_review_ux7.svc7 svc = (test_review_ux7.svc7) test_review_round1.alloc(c);
        svc.notes = Collections.synchronizedList(new ArrayList<>());
        svc.loss_calls = new AtomicInteger();
        svc.loss_handled = new AtomicInteger();
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_wake_guard", new Object());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", source);
        test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2");
        return svc;
    }

    // ---- UX8-1 ----
    // rfcomm_conn_mgr.java:617-633 (connect_ble: only the 15 s timeout throws) with :641-645
    // (onConnectionStateChange DISCONNECTED: latch.countDown(); ble_link_lost()) and :672-676
    // (onServicesDiscovered without a usable service: close_gatt(); latch.countDown(), comment
    // "connect() sees no watcher and fails" - connect() checks nothing), then
    // bluetooth_gnss_service.java:993-994 (mgr.connect(); connected.set(true)).
    // Round 7 made the GATT connect that never answers a failed connect. The two ways a BLE
    // connect fails with an answer still return from connect() as a success: the service's
    // connect thread sets connected=true, finds no watcher, and ends the session as one that
    // WAS connected: notification "Disconnected", idle banner "Lost the connection to X. Is it
    // still switched on and in range?" - for a receiver that refused the connect (Android's
    // GATT status 133, or the stack's own ~30 s direct-connect timeout on phones where it comes
    // before ours) or for a BLE device that has no Nordic UART service (the person chose a
    // BLE-only device that is not a receiver). on_rfcomm_connected() never ran. With
    // auto-reconnect every 15 s try stores "Lost the connection" again.
    // The real service connect thread and the real rfcomm_conn_mgr.connect() in BLE mode. The
    // GATT callback itself cannot run on the JVM (its super call is an android.jar stub), so the
    // test makes the two calls the handler makes on the manager.
    static String ble_connect_end(boolean no_service) throws Exception {
        test_review_ux7.fakes();
        final test_review_ux7.svc7 svc = svc(test_review_ux7.svc7.class, bluetooth_gnss_service.SOURCE_BT);
        final rfcomm_conn_mgr m = test_review_ux7.mgr((BluetoothDevice) test_review_round1.alloc(test_review_ux7.ble_dev_class), true, svc);
        svc.g_rfcomm_mgr = m;
        svc.closing = false;
        svc.m_link_lost = false;
        svc.start_connecting_thread(m);
        final Thread ct = svc.m_connect_thread;
        final long t0 = System.nanoTime();
        while (m.ble_connecting_latch == null && System.nanoTime() - t0 < 5_000_000_000L)
            Thread.sleep(10);
        assertNotNull("connect_ble is waiting for the GATT callback", m.ble_connecting_latch);
        Thread.sleep(100);
        if (no_service) {
            // onServicesDiscovered: no Nordic UART service on this device
            m.close_gatt();
            m.ble_connecting_latch.countDown();
        } else {
            // onConnectionStateChange(status 133, STATE_DISCONNECTED) before any service discovery
            m.ble_connecting_latch.countDown();
            m.ble_link_lost();
        }
        ct.join(10_000);
        assertTrue("connect thread ended", !ct.isAlive());
        final Runnable end = test_review_ux7.end_runnable();
        assertNotNull("the connect thread posted its end-of-session runnable", end);
        final AtomicBoolean connected = (AtomicBoolean) test_review_ux3.captured(end, "connected");
        final String reason = test_review_ux7.reason_of(end, bluetooth_gnss_service.SOURCE_BT);
        return "connected=" + connected.get() + ", on_rfcomm_connected calls: " + svc.notes.stream().filter(s -> s.startsWith("Connected")).count()
                + ", notification title \"" + (connected.get() ? "Disconnected" : "Could not connect") + "\", idle banner: " + reason;
    }

    @Test
    public void ble_connect_refused_by_the_receiver_is_not_a_lost_connection() throws Exception {
        final String end = ble_connect_end(false);
        assertTrue("the GATT connect ended in DISCONNECTED before the link was ever usable, yet the session ended as " + end,
                end.contains("idle banner: Could not reach"));
    }

    @Test
    public void ble_device_without_uart_service_is_not_a_lost_connection() throws Exception {
        final String end = ble_connect_end(true);
        assertTrue("the BLE device has no Nordic UART service (no link, no watcher), yet the session ended as " + end,
                end.contains("idle banner: Could not reach"));
    }

    // ---- UX8-2 ----
    // bluetooth_gnss_service.java:241-242 (m_auto_reconnect -> start_auto_reconnect_thread only;
    // connect() and its link_busy() branch at :288-295 are not reached) with :261-264
    // (start_text(null, ...) -> "Connecting...").
    // Round 7's "a start while a session is connecting or connected keeps the notification as
    // last shown" holds only with auto-reconnect off. With it on (the car-tablet setup), a second
    // start while the link is up - Tasker's bluetooth.CONNECT fired again, e.g. on every "car
    // Bluetooth connected" - goes foreground with "Connecting... | <receiver>" over a live
    // session that is sending location. Nothing updates the notification again ("Sending
    // location to your apps" is posted once, at mock activation), so it says "Connecting..."
    // for the rest of the drive.
    // The real onStartCommand with an Intent that carries the args; startForeground is recorded.
    static volatile HashMap<String, Object> intent_args;

    public static Serializable args_extra() {
        return intent_args;
    }

    static Class<?> intent_class; // a class is defined once per JVM

    // as test_review_ux7.define, with the static targets in this class
    static synchronized Class<?> intent_class() throws Exception {
        if (intent_class != null)
            return intent_class;
        final String pkg = "com/clearevo/libbluetooth_gnss_service/";
        final ByteArrayOutputStream pool = new ByteArrayOutputStream();
        final DataOutputStream p = new DataOutputStream(pool);
        final int[] n = {1};
        final int this_c = test_review_ux6.cls(p, n, pkg + "ux8_intent"), super_c = test_review_ux6.cls(p, n, "android/content/Intent"), code_u = test_review_ux6.utf(p, n, "Code");
        final int test_c = test_review_ux6.cls(p, n, pkg + "test_review_ux8");
        final int name_u = test_review_ux6.utf(p, n, "getSerializableExtra"), desc_u = test_review_ux6.utf(p, n, "(Ljava/lang/String;)Ljava/io/Serializable;");
        final int tn = test_review_ux6.utf(p, n, "args_extra"), td = test_review_ux6.utf(p, n, "()Ljava/io/Serializable;");
        p.writeByte(12);
        p.writeShort(tn);
        p.writeShort(td);
        final int nat = n[0]++;
        p.writeByte(10);
        p.writeShort(test_c);
        p.writeShort(nat);
        final int ref = n[0]++;
        final byte[] code = {(byte) 0xB8, (byte) (ref >> 8), (byte) ref, (byte) 0xB0};
        final ByteArrayOutputStream bo = new ByteArrayOutputStream();
        final DataOutputStream o = new DataOutputStream(bo);
        o.writeInt(0xCAFEBABE);
        o.writeShort(0);
        o.writeShort(52);
        o.writeShort(n[0]);
        o.write(pool.toByteArray());
        o.writeShort(0x0021);
        o.writeShort(this_c);
        o.writeShort(super_c);
        o.writeShort(0);
        o.writeShort(0);
        o.writeShort(1);
        o.writeShort(0x0001);
        o.writeShort(name_u);
        o.writeShort(desc_u);
        o.writeShort(1);
        o.writeShort(code_u);
        o.writeInt(12 + code.length);
        o.writeShort(2);
        o.writeShort(5);
        o.writeInt(code.length);
        o.write(code);
        o.writeShort(0);
        o.writeShort(0);
        o.writeShort(0);
        intent_class = (Class<?>) MethodHandles.Lookup.class.getMethod("defineClass", byte[].class).invoke(MethodHandles.lookup(), (Object) bo.toByteArray());
        return intent_class;
    }

    static class up_link implements gnss_link {
        volatile boolean up = true;

        @Override
        public void connect() {
        }

        @Override
        public boolean is_connected() {
            return up;
        }

        @Override
        public boolean is_conn_state_watcher_alive() {
            return up;
        }

        @Override
        public void add_send_buffer(byte[] buffer) {
        }

        @Override
        public void close() {
            up = false;
        }
    }

    static String second_start_shows(boolean auto_reconnect) throws Exception {
        final svc8 svc = (svc8) svc(svc8.class, bluetooth_gnss_service.SOURCE_BT);
        svc.fg = Collections.synchronizedList(new ArrayList<>());
        test_review_ux3.set(svc, "m_bdaddr", "AA:BB:CC:DD:EE:FF");
        test_review_ux3.set(svc, "m_is_foreground", true); // the running session is foreground
        final up_link link = new up_link();
        svc.g_rfcomm_mgr = link;
        svc.updateNotification("Sending location to your apps", "From Garmin GLO 2", ""); // the running session's notification
        final HashMap<String, Object> args = new HashMap<>();
        args.put(bluetooth_gnss_service.BT_ARG_BDADDR, "AA:BB:CC:DD:EE:FF");
        args.put(bluetooth_gnss_service.BT_ARG_RECONNECT, auto_reconnect);
        intent_args = args;
        try {
            svc.onStartCommand((Intent) test_review_round1.alloc(intent_class()), 0, 2); // the second start
        } finally {
            final Thread t = svc.m_auto_reconnect_thread;
            if (t != null)
                t.interrupt();
            Log.logObserver = null;
        }
        assertTrue("the link was left alone", link.is_connected() && svc.is_bt_connected());
        assertFalse("the start went foreground (startForegroundService requires it)", svc.fg.isEmpty());
        return svc.fg.get(svc.fg.size() - 1);
    }

    @Test
    public void second_start_while_connected_keeps_the_notification_guard() throws Exception {
        final String shown = second_start_shows(false);
        assertTrue("auto-reconnect off (round 7): " + shown, shown.startsWith("Sending location to your apps"));
    }

    @Test
    public void second_start_while_connected_with_auto_reconnect_does_not_say_connecting() throws Exception {
        final String shown = second_start_shows(true);
        assertFalse("auto-reconnect on, the link is up and sending location, and the second start put the foreground notification on \""
                + shown + "\" (it was \"Sending location to your apps | From Garmin GLO 2\")", shown.startsWith("Connecting"));
    }

    // ---- UX8-3 ----
    // bluetooth_gnss_service.java:436-444 (the auto-reconnect thread posts connect() to the main
    // thread) with :396-417 (stop_auto_reconnect_thread only interrupts the thread), :655-704
    // (close()) and :276-278 (connect(): closing = false, no check that the session was stopped).
    // CLAUDE.md lists this as open, "not reproduced deterministically"; this is the deterministic
    // order. Between two auto-reconnect tries ("Link lost. Trying again every 15 seconds.") the
    // thread posts its connect; the main thread is at that moment handling the person's
    // Disconnect (MainActivity "disconnect": stop_auto_reconnect_thread(), close(),
    // stopService()). The posted connect then runs AFTER the Disconnect: it clears `closing`,
    // updates the notification to "Connecting...", opens the receiver link on a service Android
    // has already destroyed, and, once the receiver answers, takes the wake lock and mocks the
    // location again - after the person said stop, with the app on its idle screen until the
    // next 2 s poll finds is_bt_connected true again.
    // The real service, its real auto-reconnect thread, real connect thread and a real TCP
    // stream link to a local socket; the main-thread Handler records what is posted and the
    // test runs it in the order described.
    @Test
    public void reconnect_posted_before_disconnect_does_not_connect_after_it() throws Exception {
        final test_review_ux7.svc7 svc = svc(test_review_ux7.svc7.class, bluetooth_gnss_service.SOURCE_TCP);
        final CountDownLatch accepted = new CountDownLatch(1);
        try (ServerSocket receiver = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final Socket[] peer = {null};
            final Thread acc = new Thread(() -> {
                try {
                    peer[0] = receiver.accept();
                    accepted.countDown();
                } catch (Exception e) {
                    // closed at the end of the test
                }
            });
            acc.start();
            test_review_ux3.set(svc, "m_bdaddr", "");
            test_review_ux3.set(svc, "m_is_foreground", true);
            test_review_ux3.set(svc, "m_auto_reconnect", true);
            svc.closing = true; // the link was lost: close() ran for it
            final HashMap<String, Object> args = new HashMap<>();
            args.put(bluetooth_gnss_service.BT_ARG_SOURCE, bluetooth_gnss_service.SOURCE_TCP);
            args.put(bluetooth_gnss_service.BT_ARG_TCP_HOST, "127.0.0.1");
            args.put(bluetooth_gnss_service.BT_ARG_TCP_PORT, receiver.getLocalPort());

            svc.start_auto_reconnect_thread(args); // between two tries: it posts connect() to the main thread
            Runnable posted_connect = null;
            final long t0 = System.nanoTime();
            while (posted_connect == null && System.nanoTime() - t0 < 5_000_000_000L) {
                synchronized (test_review_ux5.posted) {
                    if (!test_review_ux5.posted.isEmpty())
                        posted_connect = test_review_ux5.posted.get(0);
                }
                Thread.sleep(10);
            }
            assertNotNull("the auto-reconnect thread posted its connect", posted_connect);

            // the main thread was busy with the person's Disconnect when that post arrived
            svc.stop_auto_reconnect_thread();
            svc.close();
            assertTrue("stopped", svc.closing && !svc.is_trying_bt_connect() && !svc.is_bt_connected());

            posted_connect.run(); // the main thread reaches the queued runnable

            final boolean link_opened = accepted.await(3, java.util.concurrent.TimeUnit.SECONDS);
            final boolean closing_now = svc.closing, trying = svc.is_trying_bt_connect(), up = svc.is_bt_connected();
            final List<String> notes = new ArrayList<>(svc.notes);
            svc.close();
            if (peer[0] != null)
                peer[0].close();
            assertFalse("after the person's Disconnect the queued auto-reconnect still connected: receiver link opened=" + link_opened
                    + ", closing=" + closing_now + ", connect thread alive=" + trying + ", is_bt_connected=" + up
                    + ", notifications since: " + notes, link_opened || trying || up || !closing_now);
        }
    }
}
