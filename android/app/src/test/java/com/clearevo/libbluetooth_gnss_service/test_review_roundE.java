package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;

// Fable review round E (Dec 2026): failed before its fix.
public class test_review_roundE {

    // A refusal must stop only its own start: stopSelf(startId) is a no-op when a newer
    // startForegroundService has arrived (AOSP getLastStartId() != startId). stopSelf()
    // would stop it before it goes foreground -> "did not then call startForeground" crash.
    @Test
    public void refusal_stops_with_its_start_id() throws Exception {
        String s = new String(Files.readAllBytes(new File("src/main/java/com/clearevo/libbluetooth_gnss_service/bluetooth_gnss_service.java").toPath()), "UTF-8");
        int a = s.indexOf("final int refused_gen = m_start_gen;");
        int b = s.indexOf("});", a);
        assertTrue(a > 0 && b > a);
        String handler = s.substring(a, b);
        assertFalse("refusal uses stopSelf() without a startId", handler.contains("stopSelf();"));
        assertTrue(handler.contains("stopSelf(refused_start_id)"));
    }
}
