package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Review round 5 (2026-12): each test failed before its fix.
public class test_review_round5 {

    final List<String> logged = new ArrayList<>();

    @After
    public void reset_log() {
        Log.logObserver = null;
    }

    // #1: Android 12+ refuses a FINE request without COARSE (no dialog at all), so a fresh
    // install could never connect. COARSE must be declared for every API level.
    @Test
    public void coarse_location_declared_for_all_api_levels() throws Exception {
        File m = new File("src/main/AndroidManifest.xml");
        String xml = new String(Files.readAllBytes(m.toPath()), "UTF-8");
        assertTrue(xml.contains("android.permission.ACCESS_FINE_LOCATION"));
        Matcher c = Pattern.compile("<uses-permission[^>]*ACCESS_COARSE_LOCATION[^>]*>").matcher(xml);
        assertTrue("COARSE not declared", c.find());
        assertFalse("COARSE limited by maxSdkVersion: " + c.group(), c.group().contains("maxSdkVersion"));
    }

    // #2: connecting to a caster must not put the credentials in the shareable trace
    @Test
    public void ntrip_connect_does_not_log_credentials() throws Exception {
        String user = "u1", pass = "p1"; // what ~/test_ntrip_conn_mgr.properties and the fake caster use
        String b64 = ntrip_conn_mgr.to_base64(user + ":" + pass);
        Log.logObserver = (d, level, tag, msg) -> {
            synchronized (logged) {
                logged.add(msg);
            }
        };
        ntrip_conn_mgr m = new ntrip_conn_mgr("127.0.0.1", 2101, "MP1", user, pass, null);
        try {
            m.connect();
            Thread.sleep(300);
        } catch (Exception e) {
            // no caster running is fine: the request is logged before any reply
        } finally {
            m.close();
        }
        synchronized (logged) {
            for (String l : logged)
                assertFalse("credentials logged: " + l, l.contains(b64));
        }
    }

    @Test
    public void connect_args_logged_without_password() {
        HashMap<String, Object> a = new HashMap<>();
        a.put("ntrip_pass", "SECRET");
        a.put("ntrip_user", "me");
        a.put("bdaddr", "AA:BB:CC:DD:EE:FF");
        String s = bluetooth_gnss_service.args_for_log(a);
        assertFalse(s, s.contains("SECRET"));
        assertTrue(s, s.contains("AA:BB:CC:DD:EE:FF"));
    }
}
