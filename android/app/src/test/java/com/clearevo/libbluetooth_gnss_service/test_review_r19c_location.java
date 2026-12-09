package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Review round R19, reviewer C.
 *
 * R19-C3: bluetooth_gnss_service.is_location_enabled() answered false whatever the phone's
 * setting: it began with gps_enabled = false and computed "gps_enabled && lm.isProviderEnabled()".
 * Its one live caller is the Bluetooth LE scan (ble_scan.run), whose rule for Android 8-11 is
 * "a scan needs location turned on": on those versions the scan never ran and always said
 * "On this Android version a Bluetooth scan needs location turned on."
 *
 * LocationManager cannot be built on a JVM (no constructor in the stub jar, its methods throw):
 * the decision is the pure location_on(), and the shell is read from the source.
 */
public class test_review_r19c_location {
    static String body() throws Exception {
        File f = new File("src/main/java/com/clearevo/libbluetooth_gnss_service/bluetooth_gnss_service.java");
        if (!f.isFile())
            f = new File("app/" + f.getPath());
        final String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        final int i = s.indexOf("public static boolean is_location_enabled(Context context)");
        assertTrue(i > 0);
        return s.substring(i, s.indexOf("\n    }\n", i)).replaceAll("\\s+", " ");
    }

    @Test
    public void r19_c3_the_answer_is_not_false_whatever_the_phone_says() throws Exception {
        final String b = body();
        assertFalse("false && anything is false: the phone's setting was never the answer:\n" + b,
                b.contains("gps_enabled = false; try { gps_enabled = gps_enabled &&"));
    }

    @Test
    public void the_rule_follows_the_phone() {
        assertTrue(bluetooth_gnss_service.location_on(Boolean.TRUE, false, false));
        assertFalse(bluetooth_gnss_service.location_on(Boolean.FALSE, true, true));
        assertTrue(bluetooth_gnss_service.location_on(null, true, false));
        assertTrue(bluetooth_gnss_service.location_on(null, false, true));
        assertFalse(bluetooth_gnss_service.location_on(null, false, false));
    }
}
