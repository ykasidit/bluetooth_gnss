package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.HashMap;

// Fable review round D (Dec 2026): failed before its fix.
public class test_review_roundD {

    // true when connect(HashMap) gets past the refusal gate to the receiver link
    // (the first Android stub call there throws "getApplicationContext ... not mocked")
    static boolean reaches_link_open(bluetooth_gnss_service svc) {
        PrintStream old = System.out;
        System.setOut(new PrintStream(new ByteArrayOutputStream()));
        try {
            svc.connect(new HashMap<String, Object>());
        } catch (RuntimeException e) {
            return String.valueOf(e.getMessage()).contains("getApplicationContext");
        } finally {
            System.setOut(old);
        }
        return false;
    }

    static bluetooth_gnss_service svc() throws Exception {
        bluetooth_gnss_service s = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        s.m_bdaddr = "00:11:22:33:44:55";
        return s;
    }

    @Test
    public void control_foreground_session_connects() throws Exception {
        bluetooth_gnss_service s = svc();
        s.m_is_foreground = true;
        assertTrue(reaches_link_open(s));
    }

    // Android 14+ refuses a re-assert from the background (Tasker with the screen off) on a
    // session that is already foreground; the kept session must still connect and reconnect
    @Test
    public void kept_session_can_still_connect() throws Exception {
        bluetooth_gnss_service s = svc();
        s.m_was_foreground_at_start = true; // the stub refuses startForeground below
        PrintStream old = System.out;
        System.setOut(new PrintStream(new ByteArrayOutputStream()));
        try {
            s.start_foreground("Connecting...", "x", "");
        } finally {
            System.setOut(old);
        }
        assertTrue(s.m_is_foreground);
        assertFalse("kept session marked refused", s.m_fgs_refused);
        assertTrue(reaches_link_open(s));
    }
}
