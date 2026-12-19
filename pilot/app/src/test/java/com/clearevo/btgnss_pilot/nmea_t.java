// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
package com.clearevo.btgnss_pilot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Test helpers: NMEA text read by the tests' own code, never by the code under test. */
final class nmea_t {
    private nmea_t() {
    }

    /** The CR LF ended lines of one epoch; fails on bytes outside a line. */
    static List<String> lines(byte[] b) {
        String s = new String(b, StandardCharsets.US_ASCII);
        assertTrue("ends with CR LF", s.endsWith("\r\n"));
        List<String> out = new ArrayList<>();
        for (String l : s.split("\r\n", -1)) {
            if (!l.isEmpty())
                out.add(l);
        }
        assertEquals("no empty lines, no bare CR or LF", s.length(), out.stream().mapToInt(l -> l.length() + 2).sum());
        return Collections.unmodifiableList(out);
    }

    /** Fields of a sentence whose "$....*hh" checksum holds: [0] is the id such as "GNRMC". */
    static String[] fields(String line) {
        assertTrue(line, line.startsWith("$"));
        int star = line.lastIndexOf('*');
        assertEquals("two checksum digits at the end: " + line, line.length() - 3, star);
        int x = 0;
        for (int i = 1; i < star; i++)
            x ^= line.charAt(i);
        assertEquals("checksum of " + line, String.format("%02X", x), line.substring(star + 1));
        return line.substring(1, star).split(",", -1);
    }

    static List<String[]> of(byte[] epoch, String suffix) {
        List<String[]> out = new ArrayList<>();
        for (String l : lines(epoch)) {
            String[] f = fields(l);
            if (f[0].endsWith(suffix))
                out.add(f);
        }
        return out;
    }

    /** ddmm.mmmm / dddmm.mmmm with its hemisphere, in degrees. */
    static double deg(String v, String hemi) {
        int dot = v.indexOf('.');
        assertTrue("minutes with decimals: " + v, dot >= 3);
        double d = Double.parseDouble(v.substring(0, dot - 2));
        double m = Double.parseDouble(v.substring(dot - 2));
        assertTrue(v, m < 60.0);
        double out = d + m / 60.0;
        if (hemi.equals("S") || hemi.equals("W"))
            return -out;
        assertTrue(hemi, hemi.equals("N") || hemi.equals("E"));
        return out;
    }

    /** Metres between two points a few hundred metres apart. */
    static double metres(double lat1, double lon1, double lat2, double lon2) {
        double k = 111320.0;
        double dy = (lat2 - lat1) * k;
        double dx = (lon2 - lon1) * k * Math.cos(Math.toRadians((lat1 + lat2) / 2));
        return Math.hypot(dx, dy);
    }

    /** The repo's pilot/ directory, wherever Gradle or an IDE starts the tests. */
    static File pilot_dir() {
        File d = new File(System.getProperty("user.dir")).getAbsoluteFile();
        for (int i = 0; i < 6 && d != null; i++, d = d.getParentFile()) {
            if (new File(d, "pilot/web/test").isDirectory())
                return new File(d, "pilot");
            if (d.getName().equals("pilot") && new File(d, "web/test").isDirectory())
                return d;
        }
        fail("pilot/web/test not found above " + System.getProperty("user.dir"));
        return null;
    }

    /** JSONObject.keySet() is hidden in android.jar's stubs, which come first on the unit-test compile path. */
    static java.util.Set<String> keys(org.json.JSONObject o) {
        final java.util.Set<String> k = new java.util.HashSet<>();
        for (java.util.Iterator<String> it = o.keys(); it.hasNext();)
            k.add(it.next());
        return k;
    }
}
