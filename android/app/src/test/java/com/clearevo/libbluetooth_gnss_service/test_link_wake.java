package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;

// Partial wake lock while the receiver link is up (owner, Dec 2026): failed before the change.
public class test_link_wake {

    @Test
    public void held_only_while_link_up() {
        assertTrue(bluetooth_gnss_service.link_wake_wanted(true, false));
        assertFalse(bluetooth_gnss_service.link_wake_wanted(false, false));
        assertFalse("never held while closing", bluetooth_gnss_service.link_wake_wanted(true, true));
    }

    @Test
    public void wake_lock_permission_declared() throws Exception {
        String xml = new String(Files.readAllBytes(new File("src/main/AndroidManifest.xml").toPath()), "UTF-8");
        assertTrue(xml.contains("\"android.permission.WAKE_LOCK\""));
    }

    @Test
    public void safety_timeout_bounded() {
        assertTrue(bluetooth_gnss_service.LINK_WAKE_TIMEOUT_MS > 0);
        assertTrue(bluetooth_gnss_service.LINK_WAKE_TIMEOUT_MS <= 24L * 3600 * 1000);
    }
}
