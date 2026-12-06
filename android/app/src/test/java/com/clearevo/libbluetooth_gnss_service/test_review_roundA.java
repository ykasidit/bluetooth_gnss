package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.file.Files;

// Fable review round A (Dec 2026, after the Play crash fixes): each test failed before its fix.
public class test_review_roundA {

    static String src(String path) throws Exception {
        return new String(Files.readAllBytes(new File(path).toPath()), "UTF-8");
    }

    // A: go foreground (or learn it is refused) before opening the receiver link, so a refusal
    // never leaves a half-open connection whose failure text replaces the instruction
    @Test
    public void foreground_is_settled_before_the_link_is_opened() throws Exception {
        String s = src("src/main/java/com/clearevo/libbluetooth_gnss_service/bluetooth_gnss_service.java");
        int a = s.indexOf("    void connect(HashMap<String, Object> connectArgs) {");
        int fg = s.indexOf("start_foreground(", a);
        int link = s.indexOf("connect(connectArgs, m_bdaddr", a);
        assertTrue(a > 0 && fg > 0 && link > 0);
        assertTrue("link opened before going foreground", fg < link);
    }

    // A: a refusal is handled once; the end-of-onStartCommand guard must not try again
    @Test
    public void refusal_handled_once() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        PrintStream old = System.out;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        System.setOut(new PrintStream(out));
        try {
            svc.start_foreground("Connecting...", "x", "");
            svc.start_foreground("Connecting...", "x", "");
        } finally {
            System.setOut(old);
        }
        assertTrue(svc.m_fgs_refused);
        String log = out.toString();
        assertEquals("startForeground attempted again after a refusal", 1, log.split("start_forgroud 0", -1).length - 1);
    }

    // B: Android 11+ package visibility: without <queries> the Play services check can read
    // "missing" where Play services is a user app (sideloaded on Fire OS 8)
    @Test
    public void play_services_package_is_queried() throws Exception {
        String m = src("src/main/AndroidManifest.xml");
        assertTrue(m.contains("<queries>") && m.contains("android:name=\"com.google.android.gms\""));
    }

    // C: after the 12 h safety timeout the lock must be taken again in a longer session
    @Test
    public void wake_lock_retaken_after_timeout() {
        assertTrue(bluetooth_gnss_service.link_wake_acquire_due(true, false, false));
        assertTrue("timed-out lock not re-taken", bluetooth_gnss_service.link_wake_acquire_due(true, true, false));
        assertFalse(bluetooth_gnss_service.link_wake_acquire_due(true, true, true));
        assertFalse(bluetooth_gnss_service.link_wake_acquire_due(false, true, false));
    }

    // C: a connect that fails after reporting connected must not keep the wake lock
    @Test
    public void connect_thread_failure_releases_wake_lock() throws Exception {
        String s = src("src/main/java/com/clearevo/libbluetooth_gnss_service/bluetooth_gnss_service.java");
        int a = s.indexOf("public void start_connecting_thread");
        int c = s.indexOf("} catch (final Exception caught) {", a);
        int end = s.indexOf("m_connect_thread.start();", a);
        assertTrue(a > 0 && c > a && end > c);
        assertTrue("connect thread failure keeps the wake lock", s.substring(c, end).contains("link_wake(false)"));
    }

    // D: a single failed setMockLocation must not freeze Google Maps for 30 s
    @Test
    public void one_fused_failure_does_not_pause() {
        assertFalse(bluetooth_gnss_service.fused_pause_after(1));
        assertFalse(bluetooth_gnss_service.fused_pause_after(2));
        assertTrue(bluetooth_gnss_service.fused_pause_after(3));
    }

    // A: the notification title is short text, never a Java stack trace
    @Test
    public void no_stack_trace_in_notification_title() throws Exception {
        String s = src("src/main/java/com/clearevo/libbluetooth_gnss_service/bluetooth_gnss_service.java");
        assertFalse(s.contains("updateNotification(\"Connect failed: \" + getStackTraceString(e)"));
    }
}
