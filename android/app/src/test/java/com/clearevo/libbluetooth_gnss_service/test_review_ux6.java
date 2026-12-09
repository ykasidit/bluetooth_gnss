package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

// UX review round 6 (Dec 2026: what round 5 changed): each test fails on the code it was written against.
public class test_review_ux6 {

    // ---- a BluetoothDevice / BluetoothSocket the JVM can run: every method goes to a static here ----
    static volatile CountDownLatch link_dead;
    static final AtomicBoolean sock_closed = new AtomicBoolean(false);
    static volatile BluetoothSocket the_sock;

    // a step of the manager's connect(): "create", "in", "out" (R27-B: something lands at that step)
    public static volatile java.util.function.Consumer<String> step_hook;

    static void step(String at) {
        final java.util.function.Consumer<String> h = step_hook;
        if (h != null)
            h.accept(at);
    }

    public static InputStream fake_in() {
        step("in");
        final CountDownLatch dead = link_dead; // this socket's: a later link has its own (R28-B)
        return new InputStream() {
            @Override
            public int available() {
                return 0;
            }

            @Override
            public int read() throws IOException {
                throw new IOException("unused");
            }

            // the blocked BluetoothSocket read: ends when the receiver goes away or the socket is closed
            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                try {
                    dead.await();
                } catch (InterruptedException e) {
                    throw new IOException("interrupted");
                }
                throw new IOException("bt socket closed, read return: -1");
            }
        };
    }

    // the socket's output stream: a test may hand out one that fails (R25-B1)
    public static volatile java.util.function.Supplier<OutputStream> out_hook;

    public static OutputStream fake_out() {
        step("out");
        java.util.function.Supplier<OutputStream> h = out_hook;
        return h != null ? h.get() : new ByteArrayOutputStream();
    }

    // BluetoothSocket.connect(): returns at once unless a test sets how it behaves (R4-C1)
    public interface connect_hook {
        void run() throws IOException;
    }

    static volatile connect_hook on_connect;

    public static void sock_connect() throws IOException {
        final connect_hook h = on_connect;
        if (h != null)
            h.run();
    }

    // BluetoothSocket.close(): a test may make it take a while (R26-B1)
    public static volatile Runnable close_hook;

    public static void sock_close() {
        final Runnable h = close_hook;
        if (h != null)
            h.run();
        sock_closed.set(true);
        link_dead.countDown();
    }

    public static boolean sock_connected() {
        return !sock_closed.get() && link_dead.getCount() > 0;
    }

    public static BluetoothSocket mk_sock() {
        step("create");
        return the_sock;
    }

    public static String dev_name() {
        return "Garmin GLO 2";
    }

    static final String PKG = "com/clearevo/libbluetooth_gnss_service/";

    static int utf(DataOutputStream p, int[] n, String s) throws IOException {
        p.writeByte(1);
        p.writeUTF(s);
        return n[0]++;
    }

    static int cls(DataOutputStream p, int[] n, String s) throws IOException {
        final int u = utf(p, n, s);
        p.writeByte(7);
        p.writeShort(u);
        return n[0]++;
    }

    // a class without constructor (made with alloc()): each method = invokestatic test_review_ux6.<target>, return
    static Class<?> define(String name, String superName, String[][] methods) throws Exception {
        final ByteArrayOutputStream pool = new ByteArrayOutputStream();
        final DataOutputStream p = new DataOutputStream(pool);
        final int[] n = {1};
        final int this_c = cls(p, n, PKG + name), super_c = cls(p, n, superName), code_u = utf(p, n, "Code");
        final int test_c = cls(p, n, PKG + "test_review_ux6");
        final ByteArrayOutputStream mb = new ByteArrayOutputStream();
        final DataOutputStream m = new DataOutputStream(mb);
        for (String[] d : methods) { // name, descriptor, static target (or null), target descriptor, return opcode
            final int name_u = utf(p, n, d[0]), desc_u = utf(p, n, d[1]);
            final ByteArrayOutputStream cb = new ByteArrayOutputStream();
            if (d[2] != null) {
                final int tn = utf(p, n, d[2]), td = utf(p, n, d[3]);
                p.writeByte(12);
                p.writeShort(tn);
                p.writeShort(td);
                final int nat = n[0]++;
                p.writeByte(10);
                p.writeShort(test_c);
                p.writeShort(nat);
                final int ref = n[0]++;
                cb.write(0xB8);
                cb.write(ref >> 8);
                cb.write(ref & 0xFF);
            }
            cb.write(Integer.parseInt(d[4], 16));
            final byte[] code = cb.toByteArray();
            m.writeShort(0x0001);
            m.writeShort(name_u);
            m.writeShort(desc_u);
            m.writeShort(1);
            m.writeShort(code_u);
            m.writeInt(12 + code.length);
            m.writeShort(2);
            m.writeShort(4);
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
        // by reflection: android.jar's Lookup (compile time) has no defineClass
        return (Class<?>) MethodHandles.Lookup.class.getMethod("defineClass", byte[].class).invoke(MethodHandles.lookup(), (Object) bo.toByteArray());
    }

    static Class<?> sock_class, dev_class;

    static synchronized void fakes() throws Exception {
        if (sock_class != null)
            return;
        sock_class = define("ux6_bt_socket", "android/bluetooth/BluetoothSocket", new String[][] {
                {"connect", "()V", "sock_connect", "()V", "B1"},
                {"getInputStream", "()Ljava/io/InputStream;", "fake_in", "()Ljava/io/InputStream;", "B0"},
                {"getOutputStream", "()Ljava/io/OutputStream;", "fake_out", "()Ljava/io/OutputStream;", "B0"},
                {"close", "()V", "sock_close", "()V", "B1"},
                {"isConnected", "()Z", "sock_connected", "()Z", "AC"},
        });
        dev_class = define("ux6_bt_device", "android/bluetooth/BluetoothDevice", new String[][] {
                {"createRfcommSocketToServiceRecord", "(Ljava/util/UUID;)Landroid/bluetooth/BluetoothSocket;", "mk_sock", "()Landroid/bluetooth/BluetoothSocket;", "B0"},
                {"getName", "()Ljava/lang/String;", "dev_name", "()Ljava/lang/String;", "B0"},
                {"getAddress", "()Ljava/lang/String;", "dev_name", "()Ljava/lang/String;", "B0"},
        });
    }

    static void rset(Object o, String field, Object v) throws Exception {
        Field f = rfcomm_conn_mgr.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(o, v);
    }

    static class counting_cb implements rfcomm_conn_callbacks {
        final AtomicInteger connected = new AtomicInteger(), lost = new AtomicInteger();

        @Override
        public void on_rfcomm_connected() {
            connected.incrementAndGet();
        }

        @Override
        public void on_rfcomm_disconnected() {
            lost.incrementAndGet();
        }

        @Override
        public void on_read_object(JSONObject object) {
        }

        @Override
        public void on_target_tcp_connected() {
        }

        @Override
        public void on_target_tcp_disconnected() {
        }
    }

    // UX6-1 rfcomm_conn_mgr.java:307 (try (rfcomm_conn_mgr.this)) with :378-382 (round 5:
    // "if (m_rfcomm_to_tcp_callbacks != null && !closed) on_rfcomm_disconnected()").
    // The classic-Bluetooth watcher is a try-with-resources on the manager itself: Java closes the
    // resource BEFORE the catch block runs, so `closed` is already true in the catch for EVERY
    // exception, also when the receiver was switched off or went out of range. Since round 5 the
    // service is therefore never told that a classic Bluetooth link was lost:
    // bluetooth_gnss_service.on_rfcomm_disconnected() (:756-776) no longer runs, so close() does
    // not run either - deactivate_mock_location() is not called (Android's gps/network/fused stay
    // our test providers with the last fix), the NTRIP caster link stays up, the rx/csv logs stay
    // open, and m_link_lost is never set. (The connect thread still notices the dead watcher within
    // 1 s and stores an end reason, which is why the screen looks right.) The real
    // rfcomm_conn_mgr.connect() and its real watcher run here; only the BluetoothDevice /
    // BluetoothSocket are fakes.
    @Test
    public void lost_classic_bluetooth_link_is_reported_to_the_service() throws Exception {
        fakes();
        link_dead = new CountDownLatch(1);
        sock_closed.set(false);
        the_sock = (BluetoothSocket) test_review_round1.alloc(sock_class);
        final counting_cb cb = new counting_cb();
        final rfcomm_conn_mgr m = (rfcomm_conn_mgr) test_review_round1.alloc(rfcomm_conn_mgr.class);
        rset(m, "m_cleanup_closables", new ArrayList<java.io.Closeable>());
        rset(m, "m_close_started", new AtomicBoolean(false));
        rset(m, "m_ble_loss_reported", new AtomicBoolean(false));
        m.m_secure = true;
        m.m_target_bt_server_dev = (BluetoothDevice) test_review_round1.alloc(dev_class);
        m.m_rfcomm_to_tcp_callbacks = cb;

        m.connect();
        assertEquals("link up", 1, cb.connected.get());
        final Thread watcher = m.m_conn_state_watcher;
        Thread.sleep(300);
        assertTrue("the watcher sits in the socket read", watcher != null && watcher.isAlive() && m.is_connected());
        assertEquals("nothing lost yet", 0, cb.lost.get());

        link_dead.countDown(); // the receiver is switched off: the blocked read throws
        watcher.join(5000);
        assertTrue("watcher ended", !watcher.isAlive());
        assertEquals("the receiver went away (nobody called close()), and the service was told of a lost link "
                + cb.lost.get() + " times (closed=" + m.closed + " when the catch ran: the try-with-resources closed the manager first)",
                1, cb.lost.get());
    }

    // UX6-2 bluetooth_gnss_service.java:616-622 (gga_only_reset sets m_session_ns) called from
    // :195, :278 and :456, i.e. when the connect ATTEMPT starts, never when the link comes up
    // (on_rfcomm_connected :727). Round 5 (UX5-2) made the "GGA but no RMC" verdict wait 3 s "from
    // the session start" so the first GGA of a session is not reported before the RMC of its own
    // epoch. A connect that itself takes longer than 3 s (SDP + RFCOMM connect, a receiver waking
    // up, a slow TCP host) has used the wait up before the first byte: the first GGA is again
    // reported at once and the screen flashes "The receiver sends no RMC sentence - nothing is
    // sent ... Turn on RMC output" until the RMC of the same epoch arrives.
    @Test
    public void slow_connect_does_not_use_up_the_no_rmc_wait() throws Exception {
        test_review_ux4.recording_service svc = (test_review_ux4.recording_service) test_review_round1.alloc(test_review_ux4.recording_service.class);
        svc.events = new ArrayList<>();
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_wake_guard", new Object());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        svc.gga_only_reset(); // connect() starts the attempt ...
        svc.m_session_ns -= 5_000_000_000L; // ... which took 5 s ...
        svc.on_rfcomm_connected(); // ... and now the link is up
        JSONObject o = new JSONObject("{\"type\":\"nmea\",\"name\":\"GGA\",\"talker\":\"GP\","
                + "\"nmea\":\"$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47\"}");
        svc.on_read_object(o);
        assertEquals("the connect took 5 s; the first GGA after the link came up, before the RMC of its own epoch"
                + " could arrive, was reported as 'GGA but no RMC' (" + svc.events + ")", 0, svc.events.size());
    }
}
