package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.Closeable;
import java.lang.reflect.Field;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

// Review round 2 (2026-12): each test failed before its fix.
public class test_review_round2 {

    static void set(Object o, String field, Object v) throws Exception {
        Class<?> c = o.getClass();
        while (true) {
            try {
                Field f = c.getDeclaredField(field);
                f.setAccessible(true);
                f.set(o, v);
                return;
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            }
        }
    }

    static Object get(Object o, String field) throws Exception {
        Field f = o.getClass().getDeclaredField(field);
        f.setAccessible(true);
        return f.get(o);
    }

    final List<String> logged = new ArrayList<>();

    @After
    public void no_observer() {
        Log.logObserver = null;
    }

    static class fake_cb implements rfcomm_conn_callbacks {
        final AtomicInteger connected = new AtomicInteger();
        final AtomicInteger disconnected = new AtomicInteger();
        public void on_rfcomm_connected() { connected.incrementAndGet(); }
        public void on_rfcomm_disconnected() { disconnected.incrementAndGet(); }
        public void on_read_object(JSONObject o) {}
        public void on_target_tcp_connected() {}
        public void on_target_tcp_disconnected() {}
    }

    rfcomm_conn_mgr ble_mgr(fake_cb cb) throws Exception {
        rfcomm_conn_mgr m = (rfcomm_conn_mgr) test_review_round1.alloc(rfcomm_conn_mgr.class);
        set(m, "m_cleanup_closables", new ArrayList<Closeable>());
        set(m, "m_close_started", new AtomicBoolean(false));
        set(m, "m_ble_loss_reported", new AtomicBoolean(false));
        set(m, "ble_connecting_latch", new CountDownLatch(1));
        set(m, "m_rfcomm_to_tcp_callbacks", cb);
        return m;
    }

    // #2: connect() must not wake before the watcher it then checks is running
    @Test
    public void ble_connect_wakes_after_watcher_starts() throws Exception {
        final rfcomm_conn_mgr m = ble_mgr(new fake_cb());
        final CountDownLatch latch = (CountDownLatch) get(m, "ble_connecting_latch");
        final AtomicBoolean alive_at_wake = new AtomicBoolean(false);
        Thread connect_thread = new Thread(() -> {
            try {
                if (latch.await(2, TimeUnit.SECONDS))
                    alive_at_wake.set(m.is_conn_state_watcher_alive());
            } catch (InterruptedException e) {
            }
        });
        connect_thread.start();
        Thread gatt_thread = new Thread(() -> {
            // onServicesDiscovered; enabling notifications is two GATT IPCs
            m.ble_link_ready(() -> {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                }
            });
        });
        gatt_thread.start();
        connect_thread.join(3000);
        gatt_thread.join(3000);
        m.close();
        assertTrue("connect() woke while the watcher was not running", alive_at_wake.get());
    }

    // #3: a GATT disconnect must reach the service (it clears the mock), exactly once
    @Test
    public void ble_link_loss_reported_once() throws Exception {
        fake_cb cb = new fake_cb();
        rfcomm_conn_mgr m = ble_mgr(cb);
        m.ble_link_ready(() -> {});
        m.ble_link_lost(); // GATT callback
        m.ble_link_lost(); // watcher seeing the same loss
        assertEquals(1, cb.disconnected.get());
        assertTrue(m.isClosed());
    }

    // ...but not when we closed it ourselves, and not before the link was ever up
    @Test
    public void ble_link_loss_quiet_after_close_or_before_ready() throws Exception {
        fake_cb cb = new fake_cb();
        rfcomm_conn_mgr m = ble_mgr(cb);
        m.ble_link_ready(() -> {});
        m.close();
        m.ble_link_lost();
        assertEquals(0, cb.disconnected.get());
        fake_cb cb2 = new fake_cb();
        rfcomm_conn_mgr m2 = ble_mgr(cb2);
        m2.ble_link_lost(); // connect attempt failed: connect() reports that itself
        assertEquals(0, cb2.disconnected.get());
    }

    // #4: Tasker mock offsets (numbers or strings) must not stop the connect
    @Test
    public void live_args_accept_numbers_and_strings() throws Exception {
        bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        HashMap<String, Object> a = new HashMap<>();
        a.put(bluetooth_gnss_service.BT_ARG_MOCK_USE_SYSTEM_TIMESTAMP, "true");
        a.put(bluetooth_gnss_service.BT_ARG_MOCK_TIMESTAMP_OFFSET_SECS, 0);
        a.put(bluetooth_gnss_service.BT_ARG_MOCK_LAT_OFFSET_METERS, "1.5");
        a.put(bluetooth_gnss_service.BT_ARG_MOCK_LON_OFFSET_METERS, 2.5d);
        a.put(bluetooth_gnss_service.BT_ARG_MOCK_ALT_OFFSET_METERS, "junk");
        svc.setLiveArgs(a);
        assertTrue((boolean) get(svc, "mock_location_timestamp_use_system_time"));
        assertEquals(1.5, (double) get(svc, "mock_lat_offset_meters"), 0);
        assertEquals(2.5, (double) get(svc, "mock_lon_offset_meters"), 0);
        assertEquals(0.0, (double) get(svc, "mock_alt_offset_meters"), 0);
    }

    // #5: with NTRIP connected, each GGA must not write a trace line (10 Hz = MBs per hour)
    @Test
    public void gga_with_ntrip_connected_is_quiet() throws Exception {
        try (ServerSocket server = new ServerSocket(0); Socket client = new Socket("127.0.0.1", server.getLocalPort())) {
            ntrip_conn_mgr nm = (ntrip_conn_mgr) test_review_round1.alloc(ntrip_conn_mgr.class);
            set(nm, "m_tcp_server_sock", client);
            Thread watcher = new Thread(() -> {
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                }
            });
            watcher.start();
            set(nm, "m_conn_state_watcher", watcher);
            bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
            set(svc, "m_ntrip_conn_mgr", nm);
            set(svc, "m_send_gga_to_ntrip", true);
            set(svc, "m_last_ntrip_gga_send_ts", System.currentTimeMillis()); // not due to send yet
            Log.logObserver = (d, level, tag, msg) -> logged.add(msg);
            for (int i = 0; i < 100; i++)
                svc.on_read_object(new JSONObject("{\"type\":\"nmea\",\"name\":\"GGA\",\"nmea\":\"$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47\"}"));
            watcher.interrupt();
            assertTrue("trace lines for 100 GGA: " + logged.size(), logged.size() <= 2);
        }
    }
}
