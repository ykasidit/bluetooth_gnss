package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;

// Fable review round B (Dec 2026): each test failed before its fix.
public class test_review_roundB {

    // B1: the activity keeps the service bound, so a refused instance survives stopSelf();
    // the next start must try startForeground again (else Android's FGS timeout crashes the app)
    @Test
    public void refused_instance_tries_again_on_next_start() throws Exception {
        bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        PrintStream old = System.out;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        System.setOut(new PrintStream(out));
        try {
            svc.start_foreground("Connecting...", "x", ""); // the stub refuses
            try {
                svc.onStartCommand(null, 0, 2);
            } catch (Throwable t) {
                // stubs may throw after the attempt; the attempt is what counts
            }
        } finally {
            System.setOut(old);
        }
        assertEquals(2, out.toString().split("start_forgroud 0", -1).length - 1);
    }

    // B1: a refusal also stops auto-reconnect (it would keep posting connects that do nothing)
    @Test
    public void refusal_stops_auto_reconnect() throws Exception {
        String s = new String(Files.readAllBytes(new File("src/main/java/com/clearevo/libbluetooth_gnss_service/bluetooth_gnss_service.java").toPath()), "UTF-8");
        int a = s.indexOf("m_fgs_refused = true;");
        int b = s.indexOf("stopSelf();", a);
        assertTrue(a > 0 && b > a);
        assertTrue("refusal leaves auto-reconnect running", s.substring(a, b).contains("stop_auto_reconnect_thread()"));
    }

    // B2: the 3-in-a-row counter must start from 0 in each session
    @Test
    public void fused_failure_count_does_not_carry_into_next_session() throws Exception {
        bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        Field lock = bluetooth_gnss_service.class.getDeclaredField("m_mock_lock");
        lock.setAccessible(true);
        lock.set(svc, new Object());
        svc.m_fused_loc_failures = 2;
        Method m = bluetooth_gnss_service.class.getDeclaredMethod("deactivate_mock_location_locked");
        m.setAccessible(true);
        PrintStream old = System.out;
        System.setOut(new PrintStream(new ByteArrayOutputStream()));
        try {
            m.invoke(svc);
        } catch (Exception e) {
            // stubs may throw later in deactivate; the reset is at the top
        } finally {
            System.setOut(old);
        }
        assertEquals(0, svc.m_fused_loc_failures);
    }
}
