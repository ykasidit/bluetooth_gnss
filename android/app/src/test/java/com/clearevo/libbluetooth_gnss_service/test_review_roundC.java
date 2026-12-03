package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;

// Fable review round C (Dec 2026): each test failed before its fix.
public class test_review_roundC {

    // F1: Android 9-13 silently ignores startForeground for a battery-"Restricted" app, so the
    // flag can be stale; every new start (startForegroundService) must call it again
    @Test
    public void each_start_asserts_foreground_again() throws Exception {
        bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        svc.m_is_foreground = true;
        PrintStream old = System.out;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        System.setOut(new PrintStream(out));
        try {
            try {
                svc.onStartCommand(null, 0, 2);
            } catch (Throwable t) {
            }
        } finally {
            System.setOut(old);
        }
        assertEquals(1, out.toString().split("start_forgroud 0", -1).length - 1);
    }

    // F1 + F2: a refusal stops only its own start, and never a session that was already foreground
    @Test
    public void refusal_stops_only_its_own_new_session() {
        assertTrue(bluetooth_gnss_service.refusal_should_stop(3, 3, false));
        assertFalse("a newer start must not be stopped by an older refusal", bluetooth_gnss_service.refusal_should_stop(3, 4, false));
        assertFalse("a running foreground session must not be closed", bluetooth_gnss_service.refusal_should_stop(3, 3, true));
    }

    @Test
    public void logs_dir_falls_back_when_shared_storage_missing() {
        File internal = new File("/data/x/files");
        assertEquals(internal, Log.logs_dir_or_fallback(null, internal));
        File ext = new File("/sdcard/x");
        assertEquals(ext, Log.logs_dir_or_fallback(ext, internal));
    }
}
