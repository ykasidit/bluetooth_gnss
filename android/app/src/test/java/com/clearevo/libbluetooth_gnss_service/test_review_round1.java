package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.bluetooth.BluetoothDevice;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

// Review round 1 (2026-12): each test failed before its fix.
public class test_review_round1 {

    public static Object alloc(Class<?> c) throws Exception {
        // an object without running its constructor (which needs a real Context/BluetoothDevice)
        Class<?> u = Class.forName("sun.misc.Unsafe");
        Field f = u.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return u.getMethod("allocateInstance", Class.class).invoke(f.get(null), c);
    }

    final List<String> logged = new ArrayList<>();

    void observe_log() {
        Log.logObserver = (d, level, tag, msg) -> {
            synchronized (logged) {
                logged.add(msg);
            }
        };
    }

    @After
    public void no_observer() {
        Log.logObserver = null;
    }

    // #2: Tasker JSON booleans and "true"/"false" strings must not crash the service
    @Test
    public void arg_bool_accepts_boolean_and_string() {
        HashMap<String, Object> a = new HashMap<>();
        a.put("b", Boolean.TRUE);
        a.put("s", "false");
        a.put("S", "TRUE");
        assertTrue(bluetooth_gnss_service.arg_bool(a, "b", false));
        assertFalse(bluetooth_gnss_service.arg_bool(a, "s", true));
        assertTrue(bluetooth_gnss_service.arg_bool(a, "S", false));
        assertTrue(bluetooth_gnss_service.arg_bool(a, "missing", true));
        a.put("junk", "maybe");
        assertFalse(bluetooth_gnss_service.arg_bool(a, "junk", false));
    }

    // #16: dual-mode (classic + BLE) receivers must keep using RFCOMM as up to 3.0.7
    @Test
    public void dual_mode_device_uses_rfcomm() {
        assertFalse(bluetooth_gnss_service.use_ble_mode(false, BluetoothDevice.DEVICE_TYPE_DUAL));
        assertFalse(bluetooth_gnss_service.use_ble_mode(false, BluetoothDevice.DEVICE_TYPE_CLASSIC));
        assertTrue(bluetooth_gnss_service.use_ble_mode(false, BluetoothDevice.DEVICE_TYPE_LE));
        assertTrue(bluetooth_gnss_service.use_ble_mode(true, BluetoothDevice.DEVICE_TYPE_CLASSIC));
    }

    // #5: an RMC with status V (void) must not be mocked as a fix
    @Test
    public void void_rmc_not_mocked() {
        HashMap<String, Object> p = new HashMap<>();
        p.put("status", "Invalid");
        assertFalse(bluetooth_gnss_service.mock_fix_usable(p));
        p.put("status", "Autonomous");
        assertTrue(bluetooth_gnss_service.mock_fix_usable(p));
        p.put("status", "Differential");
        assertTrue(bluetooth_gnss_service.mock_fix_usable(p));
        p.remove("status");
        assertTrue(bluetooth_gnss_service.mock_fix_usable(p)); // GGA-only stream
    }

    // #6: "GNSS time" mock mode must use the receiver's RMC time, not the parse time
    @Test
    public void gnss_time_from_rmc() {
        HashMap<String, Object> p = new HashMap<>();
        p.put("ANY_rmc_ts", 764426119000L);
        assertEquals(764426119000L, bluetooth_gnss_service.gnss_time_ms(p, 5));
        p.put("ANY_rmc_ts", -1L);
        assertEquals(5, bluetooth_gnss_service.gnss_time_ms(p, 5));
        p.put("ANY_rmc_ts", 764426119); // Integer from JSON
        assertEquals(764426119L, bluetooth_gnss_service.gnss_time_ms(p, 5));
        p.put("ANY_rmc_ts", "junk");
        assertEquals(5, bluetooth_gnss_service.gnss_time_ms(p, 5));
    }

    // #7: Qstarz reports km/h; Location.setSpeed wants m/s
    @Test
    public void qstarz_speed_kmh_to_ms() {
        assertEquals(10.0, bluetooth_gnss_service.kmh_to_m_s(36.0), 1e-9);
    }

    // #1: the BLE watcher must keep the link open while it is connected
    @Test
    public void ble_watcher_keeps_link_open() throws Exception {
        final AtomicInteger closes = new AtomicInteger();
        final AtomicInteger lost = new AtomicInteger();
        final AtomicBoolean link = new AtomicBoolean(true);
        Closeable mgr = closes::incrementAndGet;
        Thread w = rfcomm_conn_mgr.ble_watcher(mgr, () -> false, link::get, lost::incrementAndGet, 10);
        w.start();
        Thread.sleep(150);
        assertEquals("closed while connected", 0, closes.get());
        assertTrue(w.isAlive());
        link.set(false);
        w.join(1000);
        assertFalse(w.isAlive());
        assertEquals(1, lost.get());
        assertEquals(1, closes.get());
    }

    // #14: corrections must not pile up without limit when nothing drains the queue
    @Test
    public void outgoing_queue_bounded() {
        LinkedBlockingQueue<byte[]> q = new LinkedBlockingQueue<>();
        for (int i = 0; i < 10_000; i++)
            rfcomm_conn_mgr.offer_bounded(q, new byte[] {(byte) i}, 256);
        assertEquals(256, q.size());
        byte[] newest = null;
        for (byte[] b : q)
            newest = b;
        assertEquals("keeps the newest corrections", (byte) (10_000 - 1), newest[0]);
    }

    // #8: the RX log must receive exactly the bytes read, UBX included
    @Test
    public void rx_log_gets_raw_bytes() throws Exception {
        final ByteArrayOutputStream raw = new ByteArrayOutputStream();
        rfcomm_conn_callbacks cb = new rfcomm_conn_callbacks() {
            public void on_rfcomm_connected() {}
            public void on_rfcomm_disconnected() {}
            public void on_read_object(JSONObject o) {}
            public void on_target_tcp_connected() {}
            public void on_target_tcp_disconnected() {}
            public void on_bt_rx(byte[] buf, int n) { raw.write(buf, 0, n); }
        };
        byte[] in = "$GPGGA,1*00\r\nµb\u0001\u0007".getBytes("ISO-8859-1");
        byte[] buf = new byte[64];
        System.arraycopy(in, 0, buf, 0, in.length);
        rfcomm_conn_mgr.deliver_rx(buf, in.length, 0, cb, (b, n, h) -> "[]");
        assertEquals(new String(in, "ISO-8859-1"), new String(raw.toByteArray(), "ISO-8859-1"));
    }

    // #3: close() from the main thread must not wait for a connect() in progress
    @Test
    public void close_does_not_wait_for_connect() throws Exception {
        final rfcomm_conn_mgr m = (rfcomm_conn_mgr) alloc(rfcomm_conn_mgr.class);
        Field f = rfcomm_conn_mgr.class.getDeclaredField("m_cleanup_closables");
        f.setAccessible(true);
        f.set(m, new ArrayList<Closeable>());
        final CountDownLatch holding = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        Thread connecting = new Thread(() -> {
            synchronized (m) { // what synchronized connect() holds during socket.connect()
                holding.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                }
            }
        });
        connecting.start();
        assertTrue(holding.await(1, TimeUnit.SECONDS));
        Thread closer = new Thread(m::close);
        closer.start();
        closer.join(500);
        boolean returned = !closer.isAlive();
        release.countDown();
        connecting.join(1000);
        closer.join(1000);
        assertTrue("close() blocked behind connect()", returned);
        assertTrue(m.isClosed());
    }

    // #13: long NTRIP credentials must stay on one Authorization line
    @Test
    public void ntrip_auth_header_one_line() throws Exception {
        String user = "u234567890123456789012345678901234567890";
        String pass = "p234567890123456789012345678901234567890";
        String req = ntrip_conn_mgr.gen_http_request_msg("MP1", user, pass, "caster.example", 2101);
        assertTrue("request must end the header block", req.endsWith("\r\n\r\n"));
        observe_log();
        ntrip_conn_mgr.gen_http_request_msg("MP1", user, pass, "caster.example", 2101);
        for (String l : logged)
            assertFalse("credentials logged: " + l, l.contains(ntrip_conn_mgr.to_base64(user + ":" + pass)));
        for (String line : req.split("\r\n")) {
            if (line.startsWith("Authorization: Basic ")) {
                String b64 = line.substring("Authorization: Basic ".length());
                assertEquals(user + ":" + pass, new String(java.util.Base64.getDecoder().decode(b64), "ascii"));
                return;
            }
        }
        throw new AssertionError("no single-line Authorization header in: " + req);
    }

    // #10: is_connected() is polled per GGA; it must not write log lines each time
    @Test
    public void ntrip_is_connected_quiet() throws Exception {
        ntrip_conn_mgr m = new ntrip_conn_mgr("127.0.0.1", 1, "", "", "", null);
        observe_log();
        for (int i = 0; i < 10; i++)
            m.is_connected();
        assertEquals(0, logged.size());
    }

    // #9: a UBX object, or no activity attached (boot autostart), must not log an exception per frame
    @Test
    public void on_read_object_quiet_for_ubx_and_no_activity() throws Exception {
        bluetooth_gnss_service svc = (bluetooth_gnss_service) alloc(bluetooth_gnss_service.class);
        observe_log();
        svc.on_read_object(new JSONObject("{\"type\":\"ubx\",\"class\":1,\"id\":7}"));
        svc.on_read_object(new JSONObject("{\"type\":\"nmea\",\"name\":\"GSV\",\"nmea\":\"$GPGSV,1,1,00*79\"}"));
        for (String l : logged)
            assertFalse("logged: " + l, l.toLowerCase().contains("exception"));
    }
}
