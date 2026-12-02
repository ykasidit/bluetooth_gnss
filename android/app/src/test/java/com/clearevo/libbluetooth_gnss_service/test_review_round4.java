package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Intent;

import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;

// Review round 4 (2026-12): each test failed before its fix.
public class test_review_round4 {

    @After
    public void reset_log() {
        Log.logObserver = null;
    }

    static Object get(Object o, String field) throws Exception {
        Field f = o.getClass().getDeclaredField(field);
        f.setAccessible(true);
        return f.get(o);
    }

    // #1: the "Not connected" notification needs the activity class and icon on every path
    @Test
    public void failed_start_can_build_its_notification() throws Exception {
        bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        PrintStream old = System.out;
        System.setOut(new PrintStream(new ByteArrayOutputStream(), true));
        try {
            svc.onStartCommand((Intent) test_review_round1.alloc(Intent.class), 0, 1);
        } catch (Throwable t) {
        } finally {
            System.setOut(old);
        }
        assertNotNull("notification would get a null activity class", get(svc, "m_target_activity_class"));
        assertNotEquals("notification would get no icon", 0, (int) (Integer) get(svc, "m_icon_id"));
    }

    // #2: a connect that failed must not say "Connecting..." forever
    @Test
    public void failed_connect_text() {
        String[] t = bluetooth_gnss_service.start_text("Connect failed", "AA:BB:CC:DD:EE:FF");
        assertEquals("Not connected", t[0]);
        assertTrue(t[1].startsWith("Connect failed"));
        assertEquals("Connecting...", bluetooth_gnss_service.start_text(null, "AA")[0]);
    }

    // #2: Android only accepts upper-case colon-separated addresses
    @Test
    public void bdaddr_normalized() {
        assertEquals("AA:BB:CC:DD:EE:0F", bluetooth_gnss_service.normalize_bdaddr(" aa:bb:cc:dd:ee:0f "));
        assertEquals("", bluetooth_gnss_service.normalize_bdaddr(null));
    }

    // #4: with logging on, a reconnect after a link loss must reopen the rx/csv logs
    @Test
    public void logs_reopened_after_link_loss() {
        assertTrue(bluetooth_gnss_service.need_reopen_logs("content://x", null));
        assertFalse(bluetooth_gnss_service.need_reopen_logs("content://x", new Object()));
        assertFalse(bluetooth_gnss_service.need_reopen_logs("", null));
        assertFalse(bluetooth_gnss_service.need_reopen_logs(null, null));
    }
}
