package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.os.Handler;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

// UX review round 3 (Dec 2026): each test fails on the code it was written against.
public class test_review_ux3 {

    // Main-thread posts are recorded, not run (no Looper on the JVM). Handler.post is final in
    // android.jar (compile time) but not in the mockable jar the tests run on, where it throws
    // "not mocked": the override is therefore a class built here, post(Runnable) -> on_post.
    static final List<Runnable> posted = Collections.synchronizedList(new ArrayList<>());

    public static void on_post(Runnable r) {
        posted.add(r);
    }

    static Handler recording_handler() throws Exception {
        final String pkg = "com/clearevo/libbluetooth_gnss_service/";
        final ByteArrayOutputStream bo = new ByteArrayOutputStream();
        final DataOutputStream o = new DataOutputStream(bo);
        o.writeInt(0xCAFEBABE);
        o.writeShort(0);
        o.writeShort(52);
        o.writeShort(14); // constant pool: 13 entries
        o.writeByte(1); o.writeUTF(pkg + "ux3_handler");                 // 1
        o.writeByte(7); o.writeShort(1);                                 // 2 this
        o.writeByte(1); o.writeUTF("android/os/Handler");                // 3
        o.writeByte(7); o.writeShort(3);                                 // 4 super
        o.writeByte(1); o.writeUTF("post");                              // 5
        o.writeByte(1); o.writeUTF("(Ljava/lang/Runnable;)Z");           // 6
        o.writeByte(1); o.writeUTF("Code");                              // 7
        o.writeByte(1); o.writeUTF(pkg + "test_review_ux3");             // 8
        o.writeByte(7); o.writeShort(8);                                 // 9
        o.writeByte(1); o.writeUTF("on_post");                           // 10
        o.writeByte(1); o.writeUTF("(Ljava/lang/Runnable;)V");           // 11
        o.writeByte(12); o.writeShort(10); o.writeShort(11);             // 12
        o.writeByte(10); o.writeShort(9); o.writeShort(12);              // 13 test_review_ux3.on_post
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
        final Class<?> c = (Class<?>) MethodHandles.Lookup.class.getMethod("defineClass", byte[].class).invoke(MethodHandles.lookup(), (Object) bo.toByteArray());
        return (Handler) test_review_round1.alloc(c);
    }

    static void set(Object o, String field, Object v) throws Exception {
        Field f = bluetooth_gnss_service.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(o, v);
    }

    static Object captured(Runnable r, String name) throws Exception {
        for (Field f : r.getClass().getDeclaredFields()) {
            if (f.getName().equals("val$" + name)) {
                f.setAccessible(true);
                return f.get(r);
            }
        }
        return null;
    }

    // UX3-1: a link the receiver side dropped (TCP read timeout, USB unplugged) must leave an
    // end reason. The real service, the real connect thread and the real stream link; only the
    // streams and the main-thread Handler are fakes.
    @Test
    public void lost_stream_link_is_not_recorded_as_user_stopped() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        posted.clear();
        set(svc, "m_handler", recording_handler());
        set(svc, "m_wake_guard", new Object());
        set(svc, "m_mock_lock", new Object());
        set(svc, "m_source", bluetooth_gnss_service.SOURCE_TCP);
        set(svc, "m_dev_name", "192.168.4.1:10110");

        final test_stream_sources.fake_in in = new test_stream_sources.fake_in();
        final stream_conn link = new stream_conn("tcp", on -> new stream_conn.pair(in, new ByteArrayOutputStream(), () -> {}), svc, (b, n, hint) -> "[]");
        svc.g_rfcomm_mgr = link;
        svc.closing = false;
        svc.start_connecting_thread(link);
        final Thread ct = svc.m_connect_thread;
        long t0 = System.nanoTime();
        while (!link.is_connected() && System.nanoTime() - t0 < 5_000_000_000L)
            Thread.sleep(10);
        assertTrue("link up", link.is_connected());

        // the receiver goes silent: tcp_conn's 15 s read timeout
        in.q.add(new SocketTimeoutException("Read timed out"));
        ct.join(5000);
        assertTrue("connect thread ended", !ct.isAlive());

        Runnable end = null;
        t0 = System.nanoTime();
        while (end == null && System.nanoTime() - t0 < 2_000_000_000L) {
            synchronized (posted) {
                for (Runnable r : posted) {
                    if (captured(r, "by_user") != null)
                        end = r;
                }
            }
            Thread.sleep(10);
        }
        assertNotNull("the connect thread posted its end-of-session runnable", end);
        final boolean by_user = (Boolean) captured(end, "by_user");
        final Exception e = (Exception) captured(end, "e");
        final String reason = bluetooth_gnss_service.end_reason_for(bluetooth_gnss_service.SOURCE_TCP, by_user, true, true, "192.168.4.1:10110", e);
        assertEquals("nobody tapped Disconnect, yet by_user=" + by_user + " and the thread ended with " + e
                        + ": on_rfcomm_disconnected() -> close() set closing and interrupted the connect thread first",
                "Lost the connection to 192.168.4.1:10110. Is it still on and on the same network?", reason);
    }
}
