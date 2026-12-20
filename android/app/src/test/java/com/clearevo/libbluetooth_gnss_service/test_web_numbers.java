package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * batray_merge phase 4/8: the web screen's numbers come as JSON, so a whole number (0.0, 5.0) arrives as an
 * Integer or a Long, where Flutter's codec gave a Double. Every number the service reads from connect /
 * setLiveArgs / set_alarms args takes any Number (and the text Tasker sends), never a cast to Double.
 */
public class test_web_numbers {

    static Map<String, Object> one(String k, Object v) {
        final HashMap<String, Object> m = new HashMap<>();
        m.put(k, v);
        return m;
    }

    @Test
    public void connect_and_live_args_take_any_number() {
        for (String k : new String[] {bluetooth_gnss_service.BT_ARG_MOCK_TIMESTAMP_OFFSET_SECS, bluetooth_gnss_service.BT_ARG_MOCK_LAT_OFFSET_METERS,
                bluetooth_gnss_service.BT_ARG_MOCK_LON_OFFSET_METERS, bluetooth_gnss_service.BT_ARG_MOCK_ALT_OFFSET_METERS,
                bluetooth_gnss_service.BT_ARG_DEVICE_CEP}) {
            assertEquals(k, 3.0, bluetooth_gnss_service.arg_double(one(k, 3), k, -1), 0);
            assertEquals(k, 0.0, bluetooth_gnss_service.arg_double(one(k, 0), k, -1), 0);
            assertEquals(k, 4.0, bluetooth_gnss_service.arg_double(one(k, 4L), k, -1), 0);
            assertEquals(k, 2.5, bluetooth_gnss_service.arg_double(one(k, 2.5), k, -1), 0);
            assertEquals(k, -1.5, bluetooth_gnss_service.arg_double(one(k, " -1.5 "), k, -1), 0);
            assertEquals(k, -1, bluetooth_gnss_service.arg_double(one(k, "x"), k, -1), 0);
            assertEquals(k, -1, bluetooth_gnss_service.arg_double(one(k, "NaN"), k, -1), 0);
            assertEquals(k, -1, bluetooth_gnss_service.arg_double(one(k, true), k, -1), 0);
            assertEquals(k, -1, bluetooth_gnss_service.arg_double(new HashMap<>(), k, -1), 0);
        }
        assertEquals(2.0, mock_opts.from_args(one(mock_opts.ARG_ANTENNA_H, 2)).antenna_h_m, 0);
        assertEquals(2.0, mock_opts.from_args(one(mock_opts.ARG_ANTENNA_H, 2L)).antenna_h_m, 0);
        assertEquals(1.25, mock_opts.from_args(one(mock_opts.ARG_ANTENNA_H, 1.25)).antenna_h_m, 0);
        assertEquals(0.0, mock_opts.from_args(one(mock_opts.ARG_ANTENNA_H, 0)).antenna_h_m, 0);
    }

    @Test
    public void alarm_args_take_any_number() {
        assertEquals(1.0, alarm_rules.from_args(one(alarm_rules.K_ACC_M, 1)).acc_m, 0);
        assertEquals(2.0, alarm_rules.from_args(one(alarm_rules.K_ACC_M, 2L)).acc_m, 0);
        assertEquals(0.05, alarm_rules.from_args(one(alarm_rules.K_ACC_M, 0.05)).acc_m, 0);
        assertEquals("0 = off", 0.0, alarm_rules.from_args(one(alarm_rules.K_ACC_M, 0)).acc_m, 0);
        assertEquals(4.0, alarm_rules.from_args(one(alarm_rules.K_PDOP, 4)).pdop, 0);
        assertEquals(30, alarm_rules.from_args(one(alarm_rules.K_NOFIX_S, 30)).nofix_s);
        assertEquals(30, alarm_rules.from_args(one(alarm_rules.K_NOFIX_S, 30.0)).nofix_s);
    }

    static final Pattern CAST = Pattern.compile("\\((Double|Float|double|float)\\)\\s*[A-Za-z_.]*(get|argument|arguments|opt)\\(");
    static final Pattern PARSE_CAST = Pattern.compile("parse(Double|Float|Int|Long)\\(\\s*\\(String\\)\\s*[A-Za-z_.]*(get|argument)\\(");

    @Test
    public void no_handler_or_service_casts_an_argument_to_a_type_of_number() throws Exception {
        File root = new File("src/main/java");
        if (!root.isDirectory())
            root = new File("app/src/main/java");
        int n = 0;
        for (File f : Files.walk(root.toPath()).map(java.nio.file.Path::toFile).filter(x -> x.getName().endsWith(".java")).toArray(File[]::new)) {
            n++;
            final String[] lines = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n");
            for (int i = 0; i < lines.length; i++) {
                assertFalse(f.getName() + ":" + (i + 1) + " casts an argument: " + lines[i].trim(), CAST.matcher(lines[i]).find());
                assertFalse(f.getName() + ":" + (i + 1) + " reads a number only as text: " + lines[i].trim(), PARSE_CAST.matcher(lines[i]).find());
            }
        }
        assertFalse("premise: sources found", n < 50);
    }
}
