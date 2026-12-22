package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import android.app.Service;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

// Play Console, 2.1.5 (Dec 2026): 95.6% of crashes were SecurityException in start_foreground
// (Android 14+ refuses a location foreground service started from the background), plus
// ForegroundServiceStartNotAllowedException there and SecurityException in updateNotification.
// In the JVM the android.jar stubs throw from startForeground/notify, standing in for the
// refusal. Each test failed before the fix.
public class test_fgs_crashes {

    static Object quiet(java.util.concurrent.Callable<Object> c) throws Exception {
        PrintStream old = System.out;
        System.setOut(new PrintStream(new ByteArrayOutputStream()));
        try {
            return c.call();
        } finally {
            System.setOut(old);
        }
    }

    @Test
    public void refused_start_foreground_does_not_crash() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        quiet(() -> {
            svc.start_foreground("Connecting...", "x", "");
            return null;
        });
        assertFalse(svc.m_is_foreground);
    }

    @Test
    public void refused_notification_update_does_not_crash() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        quiet(() -> {
            svc.updateNotification("t", "x", "");
            return null;
        });
    }

    @Test
    public void a_killed_session_is_started_again_so_the_refusal_can_tell_the_person() { // final 14 F1
        assertEquals(Service.START_REDELIVER_INTENT, bluetooth_gnss_service.restart_policy(34));
        assertEquals(Service.START_REDELIVER_INTENT, bluetooth_gnss_service.restart_policy(36));
        assertEquals(Service.START_REDELIVER_INTENT, bluetooth_gnss_service.restart_policy(33));
    }
}
