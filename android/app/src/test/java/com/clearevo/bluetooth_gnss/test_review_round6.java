package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Review round 6 (2026-12): each test failed before its fix.
public class test_review_round6 {
    static final String NOTIF = "android.permission.POST_NOTIFICATIONS";
    static final String FINE = "android.permission.ACCESS_FINE_LOCATION";
    static final String COARSE = "android.permission.ACCESS_COARSE_LOCATION";
    static final String BT = "android.permission.BLUETOOTH_CONNECT";

    // #1: "Don't allow" notifications must not block connecting (the FGS does not need it)
    @Test
    public void denied_notifications_do_not_block() {
        assertTrue(Util.required_missing(Arrays.asList(NOTIF), true).isEmpty());
    }

    // #2: "Approximate" location is enough for the service; only no location at all blocks
    @Test
    public void approximate_location_does_not_block() {
        assertTrue(Util.required_missing(Arrays.asList(FINE), true).isEmpty());
        List<String> none = Util.required_missing(Arrays.asList(FINE, COARSE), false);
        assertTrue(none.contains(COARSE) || none.contains(FINE));
        assertEquals(Arrays.asList(BT), Util.required_missing(Arrays.asList(BT, NOTIF), true));
    }

    // #3: another app may change the caster, but must not take the saved credentials with it
    @Test
    public void new_caster_does_not_inherit_saved_password() throws Exception {
        HashMap<String, Object> args = new HashMap<>();
        args.put("ntrip_host", "caster.example");
        args.put("ntrip_user", "u");
        args.put("ntrip_pass", "p");
        Util.apply_connect_overrides(args, new JSONObject("{ntrip_host:\"evil.example\", ntrip_port:\"80\"}"));
        assertEquals("evil.example", args.get("ntrip_host"));
        assertFalse("saved password follows the new host", "p".equals(args.get("ntrip_pass")));
        assertFalse("u".equals(args.get("ntrip_user")));
        // same host, or own credentials supplied: unchanged behaviour
        HashMap<String, Object> b = new HashMap<>();
        b.put("ntrip_host", "caster.example");
        b.put("ntrip_pass", "p");
        Util.apply_connect_overrides(b, new JSONObject("{ntrip_host:\"caster.example\", ntrip_mountpoint:\"M\"}"));
        assertEquals("p", b.get("ntrip_pass"));
        HashMap<String, Object> c = new HashMap<>();
        c.put("ntrip_host", "a");
        c.put("ntrip_pass", "p");
        Util.apply_connect_overrides(c, new JSONObject("{ntrip_host:\"b\", ntrip_user:\"u2\", ntrip_pass:\"p2\"}"));
        assertEquals("p2", c.get("ntrip_pass"));
    }

    // #4: only this app starts the service
    @Test
    public void service_not_exported() throws Exception {
        String xml = new String(Files.readAllBytes(new File("src/main/AndroidManifest.xml").toPath()), "UTF-8");
        Matcher m = Pattern.compile("<service[^>]*bluetooth_gnss_service[^>]*>", Pattern.DOTALL).matcher(xml);
        assertTrue(m.find());
        assertTrue("service exported: " + m.group(), m.group().contains("android:exported=\"false\""));
    }

    // #5: rx logging must stop before it fills the device
    @Test
    public void rx_log_stops_on_low_space() {
        assertFalse(com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service_test_access.rx_log_space_ok(50L * 1000 * 1000));
        assertTrue(com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service_test_access.rx_log_space_ok(5L * 1000 * 1000 * 1000));
    }
}
