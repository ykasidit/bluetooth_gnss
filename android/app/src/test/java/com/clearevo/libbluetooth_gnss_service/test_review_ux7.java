package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothSocket;
import android.content.Context;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

// UX review round 7 (Dec 2026: the link lifecycle end to end, through the real managers).
// lost_* / own_* are guards that pass on 5011642; the UX7-n tests fail on it.
public class test_review_ux7 {

    // the real service; only what needs a phone is replaced
    public static class svc7 extends bluetooth_gnss_service {
        public List<String> notes;
        public AtomicInteger loss_calls, loss_handled;

        @Override
        void updateNotification(String title, String text, String ticker) {
            // the real one also remembers what is shown; only posting it needs a phone
            m_notif_title = title;
            m_notif_text = text;
            notes.add(title + " | " + text);
        }

        @Override
        public Context getApplicationContext() {
            return null;
        }

        // setMock on the JVM, with its outcome chosen instead of left to the first android.jar
        // stub that throws: a clock that works, and the mock-location AppOp's answer
        // (default: not the selected mock location app; 0 = allowed)
        public static final Integer APPOP_ALLOWED = 0, APPOP_ERRORED = 2;
        public volatile Integer appop; // null (these objects are built without a constructor) = ERRORED

        @Override
        long elapsed_realtime_ns() {
            if (registered_test_providers == null)
                registered_test_providers = new java.util.HashSet<>(); // no constructor ran
            return System.nanoTime();
        }

        @Override
        Integer mock_appop_mode() {
            return appop == null ? APPOP_ERRORED : appop;
        }

        @Override
        public void on_rfcomm_disconnected() {
            loss_calls.incrementAndGet();
            if (!closing)
                loss_handled.incrementAndGet();
            super.on_rfcomm_disconnected();
        }
    }

    static svc7 svc(String source) throws Exception {
        final svc7 svc = (svc7) test_review_round1.alloc(svc7.class);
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

    static rfcomm_conn_mgr mgr(BluetoothDevice dev, boolean ble, rfcomm_conn_callbacks cb) throws Exception {
        final rfcomm_conn_mgr m = (rfcomm_conn_mgr) test_review_round1.alloc(rfcomm_conn_mgr.class);
        test_review_ux6.rset(m, "m_cleanup_closables", new ArrayList<java.io.Closeable>());
        test_review_ux6.rset(m, "m_close_started", new AtomicBoolean(false));
        test_review_ux6.rset(m, "m_ble_loss_reported", new AtomicBoolean(false));
        m.m_secure = true;
        m.m_ble_mode = ble;
        m.m_target_bt_server_dev = dev;
        m.m_rfcomm_to_tcp_callbacks = cb;
        return m;
    }

    static rfcomm_conn_mgr classic(rfcomm_conn_callbacks cb) throws Exception {
        test_review_ux6.fakes();
        test_review_ux6.link_dead = new CountDownLatch(1);
        test_review_ux6.sock_closed.set(false);
        test_review_ux6.the_sock = (BluetoothSocket) test_review_round1.alloc(test_review_ux6.sock_class);
        return mgr((BluetoothDevice) test_review_round1.alloc(test_review_ux6.dev_class), false, cb);
    }

    // the end-of-session runnable the connect thread posts (it carries by_user, e, connected)
    static Runnable end_runnable() throws Exception {
        final long t0 = System.nanoTime();
        while (System.nanoTime() - t0 < 3_000_000_000L) {
            synchronized (test_review_ux5.posted) {
                for (Runnable r : test_review_ux5.posted) {
                    if (test_review_ux3.captured(r, "by_user") != null)
                        return r;
                }
            }
            Thread.sleep(10);
        }
        return null;
    }

    static String reason_of(Runnable end, String source) throws Exception {
        final boolean by_user = (Boolean) test_review_ux3.captured(end, "by_user");
        final Exception e = (Exception) test_review_ux3.captured(end, "e");
        final AtomicBoolean connected = (AtomicBoolean) test_review_ux3.captured(end, "connected");
        return bluetooth_gnss_service.end_reason_for(source, by_user, connected.get(), true, "Garmin GLO 2", e);
    }

    static void wait_up(rfcomm_conn_mgr m) throws Exception {
        final long t0 = System.nanoTime();
        while (!(m.is_connected() && m.is_conn_state_watcher_alive()) && System.nanoTime() - t0 < 5_000_000_000L)
            Thread.sleep(10);
        assertTrue("link up", m.is_connected() && m.is_conn_state_watcher_alive());
        Thread.sleep(200); // the watcher sits in the socket read
    }

    // Guard: the real service, its real connect thread, the real rfcomm_conn_mgr and its real
    // watcher; the receiver is switched off.
    @Test
    public void lost_classic_link_end_to_end() throws Exception {
        final svc7 svc = svc(bluetooth_gnss_service.SOURCE_BT);
        final rfcomm_conn_mgr m = classic(svc);
        svc.g_rfcomm_mgr = m;
        svc.closing = false;
        svc.m_link_lost = false;
        svc.start_connecting_thread(m);
        final Thread ct = svc.m_connect_thread;
        wait_up(m);
        final Thread watcher = m.m_conn_state_watcher;

        test_review_ux6.link_dead.countDown(); // receiver off: the blocked read throws
        watcher.join(5000);
        ct.join(5000);
        assertTrue("watcher and connect thread ended", !watcher.isAlive() && !ct.isAlive());
        assertEquals("on_rfcomm_disconnected acted on the loss", 1, svc.loss_handled.get());
        assertEquals("and was called once", 1, svc.loss_calls.get());
        assertTrue("service closed for the loss", svc.closing && svc.m_link_lost && m.isClosed());
        assertFalse(svc.is_bt_connected());
        final Runnable end = end_runnable();
        assertNotNull(end);
        final String reason = reason_of(end, bluetooth_gnss_service.SOURCE_BT);
        assertTrue("" + reason, reason != null && reason.startsWith("Lost the connection to Garmin GLO 2"));
    }

    // Guard: the same link, the person taps Disconnect.
    @Test
    public void own_disconnect_classic_end_to_end() throws Exception {
        final svc7 svc = svc(bluetooth_gnss_service.SOURCE_BT);
        final rfcomm_conn_mgr m = classic(svc);
        svc.g_rfcomm_mgr = m;
        svc.closing = false;
        svc.m_link_lost = false;
        svc.start_connecting_thread(m);
        final Thread ct = svc.m_connect_thread;
        wait_up(m);
        final Thread watcher = m.m_conn_state_watcher;

        svc.close();
        watcher.join(5000);
        ct.join(5000);
        assertTrue("watcher and connect thread ended", !watcher.isAlive() && !ct.isAlive());
        assertEquals("the watcher's callback during our own close() is not a loss", 0, svc.loss_handled.get());
        assertFalse(svc.m_link_lost);
        final Runnable end = end_runnable();
        assertNotNull(end);
        assertNull(reason_of(end, bluetooth_gnss_service.SOURCE_BT));
    }

    // ---- bytecode fakes (as test_review_ux6.define, calling statics of this class); defined once ----

    public static BluetoothGatt gatt_never() {
        return null; // connectGatt() returned; no callback ever comes (receiver off)
    }

    static volatile int gatt_state_now = 2; // BluetoothProfile.STATE_CONNECTED

    public static int gatt_state() {
        return gatt_state_now;
    }

    static volatile Object bt_manager_obj;

    public static Object bt_manager() {
        return bt_manager_obj;
    }

    static final String PKG = "com/clearevo/libbluetooth_gnss_service/";

    static Class<?> define(String name, String superName, String[][] methods) throws Exception {
        final ByteArrayOutputStream pool = new ByteArrayOutputStream();
        final DataOutputStream p = new DataOutputStream(pool);
        final int[] n = {1};
        final int this_c = test_review_ux6.cls(p, n, PKG + name), super_c = test_review_ux6.cls(p, n, superName), code_u = test_review_ux6.utf(p, n, "Code");
        final int test_c = test_review_ux6.cls(p, n, PKG + "test_review_ux7");
        final ByteArrayOutputStream mb = new ByteArrayOutputStream();
        final DataOutputStream m = new DataOutputStream(mb);
        for (String[] d : methods) { // name, descriptor, static target, target descriptor, return opcode
            final int name_u = test_review_ux6.utf(p, n, d[0]), desc_u = test_review_ux6.utf(p, n, d[1]);
            final int tn = test_review_ux6.utf(p, n, d[2]), td = test_review_ux6.utf(p, n, d[3]);
            p.writeByte(12);
            p.writeShort(tn);
            p.writeShort(td);
            final int nat = n[0]++;
            p.writeByte(10);
            p.writeShort(test_c);
            p.writeShort(nat);
            final int ref = n[0]++;
            final byte[] code = {(byte) 0xB8, (byte) (ref >> 8), (byte) ref, (byte) Integer.parseInt(d[4], 16)};
            m.writeShort(0x0001);
            m.writeShort(name_u);
            m.writeShort(desc_u);
            m.writeShort(1);
            m.writeShort(code_u);
            m.writeInt(12 + code.length);
            m.writeShort(2);
            m.writeShort(5);
            m.writeInt(code.length);
            m.write(code);
            m.writeShort(0);
            m.writeShort(0);
        }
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
        o.writeShort(methods.length);
        o.write(mb.toByteArray());
        o.writeShort(0);
        return (Class<?>) MethodHandles.Lookup.class.getMethod("defineClass", byte[].class).invoke(MethodHandles.lookup(), (Object) bo.toByteArray());
    }

    static Class<?> ble_dev_class, ctx_class, btm_class;

    static synchronized void fakes() throws Exception {
        if (ble_dev_class != null)
            return;
        ble_dev_class = define("ux7_ble_device", "android/bluetooth/BluetoothDevice", new String[][] {
                {"connectGatt", "(Landroid/content/Context;ZLandroid/bluetooth/BluetoothGattCallback;)Landroid/bluetooth/BluetoothGatt;",
                        "gatt_never", "()Landroid/bluetooth/BluetoothGatt;", "B0"},
        });
        ctx_class = define("ux7_context", "android/content/Context", new String[][] {
                {"getSystemService", "(Ljava/lang/String;)Ljava/lang/Object;", "bt_manager", "()Ljava/lang/Object;", "B0"},
        });
        btm_class = define("ux7_bt_manager", "android/bluetooth/BluetoothManager", new String[][] {
                {"getConnectionState", "(Landroid/bluetooth/BluetoothDevice;I)I", "gatt_state", "()I", "AC"},
        });
    }

    // UX7-1 bluetooth_gnss_service.java:985-986 (mgr.connect(); connected.set(true)) with
    // rfcomm_conn_mgr.java:618-629 (connect_ble: a timed-out or refused GATT connect only logs
    // and returns) and :228-229 / :393 (connect() then says "success").
    // For a BLE receiver connect() never throws when the link did not come up: the service's
    // connect thread marks the session as connected, finds no watcher one line later, and ends
    // it as a session that WAS connected. A BLE receiver that is switched off when the person
    // taps Connect therefore ends, after the 15 s, with the notification "Disconnected" and
    // the idle banner "Lost the connection to X. Is it still switched on and in range?" (the
    // text for a drop) instead of "Could not connect" / "Could not reach X. Is it switched on
    // and near this device?". With auto-reconnect on, every 15 s try stores "Lost the
    // connection" again. on_rfcomm_connected() never ran: nothing was connected.
    // The real service connect thread and the real rfcomm_conn_mgr.connect() in BLE mode run
    // here; the BluetoothDevice's connectGatt() returns and no GATT callback follows (takes 15 s:
    // CONNECT_BLE_TIMEOUT_SECS).
    @Test
    public void ble_receiver_switched_off_at_connect_is_not_a_lost_connection() throws Exception {
        fakes();
        final svc7 svc = svc(bluetooth_gnss_service.SOURCE_BT);
        final rfcomm_conn_mgr m = mgr((BluetoothDevice) test_review_round1.alloc(ble_dev_class), true, svc);
        svc.g_rfcomm_mgr = m;
        svc.closing = false;
        svc.m_link_lost = false;
        svc.start_connecting_thread(m);
        final Thread ct = svc.m_connect_thread;
        ct.join(25_000);
        assertTrue("connect thread ended after the GATT connect timeout", !ct.isAlive());
        final Runnable end = end_runnable();
        assertNotNull("the connect thread posted its end-of-session runnable", end);
        final AtomicBoolean connected = (AtomicBoolean) test_review_ux3.captured(end, "connected");
        final String reason = reason_of(end, bluetooth_gnss_service.SOURCE_BT);
        assertTrue("the BLE receiver never answered (no GATT callback, no on_rfcomm_connected), yet the session ended as connected="
                + connected.get() + ": notification title \"" + (connected.get() ? "Disconnected" : "Could not connect")
                + "\", idle banner: " + reason, reason != null && reason.startsWith("Could not reach"));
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

    // UX7-2 bluetooth_gnss_service.java:289 (start_foreground("Connecting...")) and :294-297
    // (start_ret != 0 -> start_problem = "Connect failed"; updateNotification("Not connected",
    // "Could not connect to X")) with :466-468 (connect() returns 2: "already connected") and
    // :463-465 (returns 1: "connection already starting").
    // A start that arrives while the link is up is treated as a failed connect. Tasker's
    // bluetooth.CONNECT (MainActivity.handleExternalIntent -> Util.connect, no check) fired while
    // already connected, with auto-reconnect off: the session goes on untouched (link up,
    // location still sent to the apps), but the notification first says "Connecting..." and then
    // stays on "Not connected - Could not connect to X" for the rest of the session (nothing
    // updates it again: "Sending location to your apps" is posted once, at mock activation).
    // The same start has already re-read the args in onStartCommand (:219-239): with the rx log
    // on, prepare_log_output_streams() opened a second pair of log files over the open ones.
    @Test
    public void second_start_while_connected_does_not_say_not_connected() throws Exception {
        final svc7 svc = svc(bluetooth_gnss_service.SOURCE_BT);
        test_review_ux3.set(svc, "m_bdaddr", "AA:BB:CC:DD:EE:FF");
        test_review_ux3.set(svc, "m_is_foreground", true); // the running session is foreground
        final up_link link = new up_link();
        svc.g_rfcomm_mgr = link;
        svc.updateNotification("Sending location to your apps", "From Garmin GLO 2", ""); // the running session's notification

        svc.connect(new HashMap<String, Object>()); // what onStartCommand calls for the second start

        assertTrue("the link was left alone", link.is_connected() && svc.is_bt_connected());
        final String last = svc.notes.get(svc.notes.size() - 1);
        assertFalse("the link is up and untouched, and the notification now reads \"" + last + "\" (all since the start: " + svc.notes + ")",
                last.startsWith("Not connected") || last.startsWith("Connecting"));
    }

    // UX7-3 rfcomm_conn_mgr.java:413-427 (is_bt_connected, BLE branch) with
    // bluetooth_gnss_service.java:356-359 (is_bt_connected), :466 ("already connected") and :418
    // (auto-reconnect: "if (!is_bt_connected() ...").
    // A BLE manager answers is_connected() from the SYSTEM's state of the device
    // (BluetoothManager.getConnectionState(dev, GATT)), also after close(): the classic branch
    // and stream_conn are false once closed (socket nulled / "!closed &&"), BLE is not. The
    // service keeps the closed manager in g_rfcomm_mgr, so while Android still reports the
    // device as GATT-connected after our close_gatt() - the disconnect is asynchronous, and the
    // state is per device, not per app: another app holding a GATT link to the same receiver
    // keeps it CONNECTED - the person's Disconnect leaves the app on "Connected to X" (Dart
    // reads is_bt_connected first), a new connect is refused as "already connected" (UX7-2's
    // notification), and the auto-reconnect loop does not retry.
    // The real service close() and the real rfcomm_conn_mgr in BLE mode; Context and
    // BluetoothManager are fakes that report the device as connected.
    @Test
    public void closed_ble_link_is_not_connected() throws Exception {
        fakes();
        final svc7 svc = svc(bluetooth_gnss_service.SOURCE_BT);
        final rfcomm_conn_mgr m = mgr((BluetoothDevice) test_review_round1.alloc(ble_dev_class), true, svc);
        bt_manager_obj = test_review_round1.alloc(btm_class);
        m.m_context = (Context) test_review_round1.alloc(ctx_class);
        gatt_state_now = 2;
        svc.g_rfcomm_mgr = m;
        svc.closing = false;
        assertTrue("BLE link up (the system reports GATT connected)", svc.is_bt_connected());

        svc.close(); // the person taps Disconnect

        assertTrue("the manager is closed", m.isClosed());
        assertFalse("the person tapped Disconnect, the BLE manager is closed (closed=" + m.isClosed()
                + "), and the service still reports is_bt_connected()=true because Android still lists the device as GATT-connected:"
                + " the screen stays on Connected and the next connect() is refused as 'already connected'", svc.is_bt_connected());
    }
}
