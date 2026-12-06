package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.os.Handler;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

// UX review round 5 (Dec 2026): each test fails on the code it was written against.
public class test_review_ux5 {

    // UX5-2 bluetooth_gnss_service.java:624-628 (gga_only_due) with :920-929 (on_read_object)
    // and lib/channels.dart:212-214. "No RMC this session" is true for every receiver until its
    // first RMC, so the first GGA of every session whose receiver sends GGA before RMC in the
    // epoch produces the counts-only event at once; Dart turns it into "The receiver sends no
    // RMC ... Turn on RMC output in the receiver's settings" until the RMC of the same epoch
    // arrives. The constant's own comment says the verdict needs 3 s without RMC
    // (GGA_ONLY_AFTER_NS); a session that just began has not waited them.
    @Test
    public void first_gga_of_a_session_is_not_yet_a_no_rmc_verdict() throws Exception {
        test_review_ux4.recording_service svc = (test_review_ux4.recording_service) test_review_round1.alloc(test_review_ux4.recording_service.class);
        svc.events = new ArrayList<>();
        svc.gga_only_reset(); // as connect() does
        JSONObject o = new JSONObject("{\"type\":\"nmea\",\"name\":\"GGA\",\"talker\":\"GP\","
                + "\"nmea\":\"$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47\"}");
        svc.on_read_object(o);
        assertEquals("the first GGA of the session, before the RMC of its own epoch could arrive, was reported as"
                + " 'GGA but no RMC' (" + svc.events + ")", 0, svc.events.size());
    }

    // as recording_handler(), under its own class name: a class is defined once per JVM
    static final List<Runnable> posted = Collections.synchronizedList(new ArrayList<>());

    public static void on_post(Runnable r) {
        posted.add(r);
    }

    static Class<?> handler_class; // a class is defined once per JVM: later calls reuse it

    static synchronized Handler recording_handler() throws Exception {
        if (handler_class != null)
            return (Handler) test_review_round1.alloc(handler_class);
        final String pkg = "com/clearevo/libbluetooth_gnss_service/";
        final ByteArrayOutputStream bo = new ByteArrayOutputStream();
        final DataOutputStream o = new DataOutputStream(bo);
        o.writeInt(0xCAFEBABE);
        o.writeShort(0);
        o.writeShort(52);
        o.writeShort(14); // constant pool: 13 entries
        o.writeByte(1); o.writeUTF(pkg + "ux5_handler");                 // 1
        o.writeByte(7); o.writeShort(1);                                 // 2 this
        o.writeByte(1); o.writeUTF("android/os/Handler");                // 3
        o.writeByte(7); o.writeShort(3);                                 // 4 super
        o.writeByte(1); o.writeUTF("post");                              // 5
        o.writeByte(1); o.writeUTF("(Ljava/lang/Runnable;)Z");           // 6
        o.writeByte(1); o.writeUTF("Code");                              // 7
        o.writeByte(1); o.writeUTF(pkg + "test_review_ux5");             // 8
        o.writeByte(7); o.writeShort(8);                                 // 9
        o.writeByte(1); o.writeUTF("on_post");                           // 10
        o.writeByte(1); o.writeUTF("(Ljava/lang/Runnable;)V");           // 11
        o.writeByte(12); o.writeShort(10); o.writeShort(11);             // 12
        o.writeByte(10); o.writeShort(9); o.writeShort(12);              // 13 test_review_ux5.on_post
        o.writeShort(0x0021); // public super
        o.writeShort(2);
        o.writeShort(4);
        o.writeShort(0); // interfaces
        o.writeShort(0); // fields
        o.writeShort(1); // methods
        o.writeShort(0x0001); o.writeShort(5); o.writeShort(6); o.writeShort(1);
        o.writeShort(7); o.writeInt(18);
        o.writeShort(1); o.writeShort(2); o.writeInt(6);
        o.write(new byte[] {0x2B, (byte) 0xB8, 0, 13, 0x04, (byte) 0xAC}); // on_post(r); return true
        o.writeShort(0); o.writeShort(0);
        o.writeShort(0); // class attributes
        // by reflection: android.jar's Lookup (compile time) has no defineClass
        handler_class = (Class<?>) MethodHandles.Lookup.class.getMethod("defineClass", byte[].class).invoke(MethodHandles.lookup(), (Object) bo.toByteArray());
        return (Handler) test_review_round1.alloc(handler_class);
    }

    // The classic-Bluetooth link as the service sees it, reduced to what matters here.
    // rfcomm_conn_mgr.java:305-386: the watcher thread sits in the socket read; close()
    // (:530-577) interrupts it (a blocked BluetoothSocket read does not see that) and closes the
    // socket, the read throws an IOException, or the loop throws Exception("closed") at :356,
    // and the watcher's catch calls on_rfcomm_disconnected() for every exception that is not an
    // InterruptedException (:373-384) - also when it was our own close().
    static class rfcomm_like implements gnss_link {
        final rfcomm_conn_callbacks cb;
        final CountDownLatch sock_closed = new CountDownLatch(1);
        final AtomicBoolean close_started = new AtomicBoolean(false);
        volatile boolean connected = false;
        Thread watcher;

        rfcomm_like(rfcomm_conn_callbacks cb) {
            this.cb = cb;
        }

        @Override
        public void connect() {
            cb.on_rfcomm_connected();
            watcher = new Thread(() -> {
                try {
                    // the blocked socket read: not interruptible, ends when the socket is closed
                    while (true) {
                        try {
                            if (sock_closed.await(1, java.util.concurrent.TimeUnit.SECONDS))
                                throw new IOException("bt socket closed, read return: -1");
                        } catch (InterruptedException ignored) {
                        }
                    }
                } catch (Exception e) {
                    cb.on_rfcomm_disconnected(); // rfcomm_conn_mgr.java:380-381
                }
            }, "rfcomm_like_watcher");
            watcher.start();
            connected = true;
        }

        @Override
        public boolean is_connected() {
            return connected && !close_started.get();
        }

        @Override
        public boolean is_conn_state_watcher_alive() {
            return watcher != null && watcher.isAlive();
        }

        @Override
        public void add_send_buffer(byte[] buffer) {
        }

        @Override
        public void close() {
            if (close_started.getAndSet(true))
                return;
            sock_closed.countDown();
            // the order under test: the watcher's callback lands while the service's close() is
            // still busy (NTRIP socket, log files) and has not interrupted the connect thread yet
            if (Thread.currentThread() != watcher) {
                try {
                    watcher.join(3000);
                } catch (InterruptedException ignored) {
                }
            }
        }
    }

    // UX5-5 bluetooth_gnss_service.java:749-764 (on_rfcomm_disconnected sets m_link_lost) with
    // :983-985 (by_user = closing && !lost). Round 3 made a lost link keep its end reason; it
    // also made the person's own Disconnect over classic Bluetooth a "lost link" whenever the
    // rfcomm watcher's callback is quicker than the rest of close(): the idle screen then shows
    // "Lost the connection to X. Is it still switched on and in range?" (LastEndBanner) and the
    // notification says the same, after the person tapped Disconnect (UX review 1: the person's
    // own stop stores no end reason). stream_conn and the BLE watcher stay silent on our own
    // close (!closed); the classic watcher does not.
    @Test
    public void own_disconnect_over_bluetooth_is_not_recorded_as_link_lost() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        posted.clear();
        test_review_ux3.set(svc, "m_handler", recording_handler());
        test_review_ux3.set(svc, "m_wake_guard", new Object());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_BT);
        test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2");

        final rfcomm_like link = new rfcomm_like(svc);
        svc.g_rfcomm_mgr = link;
        svc.closing = false;
        svc.m_link_lost = false;
        svc.start_connecting_thread(link);
        final Thread ct = svc.m_connect_thread;
        long t0 = System.nanoTime();
        while (!link.is_connected() && System.nanoTime() - t0 < 5_000_000_000L)
            Thread.sleep(10);
        assertTrue("link up", link.is_connected());

        svc.close(); // the person taps Disconnect (MainActivity "disconnect" -> close())
        ct.join(5000);
        assertTrue("connect thread ended", !ct.isAlive());

        Runnable end = null;
        t0 = System.nanoTime();
        while (end == null && System.nanoTime() - t0 < 2_000_000_000L) {
            synchronized (posted) {
                for (Runnable r : posted) {
                    if (test_review_ux3.captured(r, "by_user") != null)
                        end = r;
                }
            }
            Thread.sleep(10);
        }
        assertNotNull("the connect thread posted its end-of-session runnable", end);
        final boolean by_user = (Boolean) test_review_ux3.captured(end, "by_user");
        final Exception e = (Exception) test_review_ux3.captured(end, "e");
        final String reason = bluetooth_gnss_service.end_reason_for(bluetooth_gnss_service.SOURCE_BT, by_user, true, true, "Garmin GLO 2", e);
        assertNull("the person tapped Disconnect, yet by_user=" + by_user + " (m_link_lost=" + svc.m_link_lost
                + ") and the idle screen is told: " + reason, reason);
    }
}
