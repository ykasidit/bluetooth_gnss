// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
package com.clearevo.btgnss_pilot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.Assume;
import org.junit.Test;

/**
 * demo_10hz.epoch (docs/pilot_spec.md "Data path" 1, amendments A7, A18). Pure: no parser, no JNI here;
 * the sentences are read by nmea_t. That the real parser takes them is test_view_logic's.
 */
public class test_demo_10hz {
    static final double LAT0 = 13.7563, LON0 = 100.5018;
    static final Set<String> SYSTEMS = Set.of("GP", "GL", "GA", "GB");

    @Test
    public void every_sentence_of_10_s_has_a_valid_checksum_and_fits_a_line() {
        for (long t = 0; t < 10_000; t += 100) {
            byte[] b = demo_10hz.epoch(t);
            for (byte c : b)
                assertTrue("ASCII only at t=" + t, c == '\r' || c == '\n' || (c >= 0x20 && c < 0x7f));
            for (String l : nmea_t.lines(b)) {
                assertTrue("at most 82 bytes with CR LF: " + l, l.length() + 2 <= 82);
                nmea_t.fields(l);
            }
        }
    }

    @Test
    public void each_epoch_has_one_rmc_one_gga_and_gsa_per_system_and_gsv_only_on_the_second() {
        for (long t = 0; t < 10_000; t += 100) {
            byte[] b = demo_10hz.epoch(t);
            Map<String, Integer> n = new TreeMap<>();
            for (String l : nmea_t.lines(b))
                n.merge(nmea_t.fields(l)[0], 1, Integer::sum);
            assertEquals("t=" + t + " " + n, Integer.valueOf(1), n.get("GNRMC"));
            assertEquals("t=" + t + " " + n, Integer.valueOf(1), n.get("GNGGA"));
            Set<String> gsv = new TreeSet<>();
            for (String id : n.keySet()) {
                String talker = id.substring(0, 2), kind = id.substring(2);
                if (kind.equals("GSA") || kind.equals("GSV"))
                    assertTrue("talker of " + id, SYSTEMS.contains(talker));
                else
                    assertTrue("unexpected sentence " + id, id.equals("GNRMC") || id.equals("GNGGA"));
                if (kind.equals("GSV"))
                    gsv.add(talker);
            }
            for (String s : SYSTEMS)
                assertTrue("t=" + t + " GSA of " + s + " in " + n, n.containsKey(s + "GSA"));
            if (t % 1000 == 0)
                assertEquals("t=" + t + " GSV of every system", new TreeSet<>(SYSTEMS), gsv);
            else
                assertTrue("t=" + t + " no GSV between the seconds: " + gsv, gsv.isEmpty());
        }
    }

    /** talker + signal id -> prn -> {el, az, cn0}; checks each GSV set's page numbers and counts. */
    static Map<String, Map<Integer, int[]>> gsv_sets(byte[] epoch) {
        Map<String, Map<Integer, int[]>> sets = new TreeMap<>();
        Map<String, Integer> next_page = new HashMap<>();
        Map<String, Integer> in_view = new HashMap<>();
        for (String[] f : nmea_t.of(epoch, "GSV")) {
            String line = String.join(",", f);
            int n_sats = (f.length - 5) / 4;
            assertEquals("4 + 4n + signal id fields: " + line, 5 + 4 * n_sats, f.length);
            assertTrue("1 to 4 satellites a sentence: " + line, n_sats >= 1 && n_sats <= 4);
            String sig = f[f.length - 1];
            assertTrue("signal id is one hex digit, not 0: " + line, sig.matches("[1-9A-F]"));
            String key = f[0].substring(0, 2) + "/" + Integer.parseInt(sig, 16);
            int total = Integer.parseInt(f[1]), page = Integer.parseInt(f[2]), view = Integer.parseInt(f[3]);
            assertEquals("pages in order: " + line, next_page.getOrDefault(key, 1).intValue(), page);
            assertTrue(line, page <= total);
            next_page.put(key, page == total ? Integer.MIN_VALUE : page + 1);
            assertEquals("one in-view count per set: " + line, in_view.getOrDefault(key, view).intValue(), view);
            in_view.put(key, view);
            Map<Integer, int[]> set = sets.computeIfAbsent(key, k -> new TreeMap<>());
            for (int i = 0; i < n_sats; i++) {
                int prn = Integer.parseInt(f[4 + 4 * i]);
                int[] v = { Integer.parseInt(f[5 + 4 * i]), Integer.parseInt(f[6 + 4 * i]), Integer.parseInt(f[7 + 4 * i]) };
                assertTrue("prn " + line, prn >= 1 && prn <= 255);
                assertTrue("elevation 0..90: " + line, v[0] >= 0 && v[0] <= 90);
                assertTrue("azimuth 0..359: " + line, v[1] >= 0 && v[1] <= 359);
                assertTrue("C/N0 25..50 dB-Hz: " + line, v[2] >= 25 && v[2] <= 50);
                assertEquals("a satellite once per set: " + line, null, set.put(prn, v));
            }
        }
        for (Map.Entry<String, Integer> e : next_page.entrySet())
            assertEquals("set " + e.getKey() + " is complete", Integer.MIN_VALUE, e.getValue().intValue());
        for (Map.Entry<String, Map<Integer, int[]>> e : sets.entrySet())
            assertEquals("in-view count of " + e.getKey(), in_view.get(e.getKey()).intValue(), e.getValue().size());
        return sets;
    }

    static Set<String> sky(Map<String, Map<Integer, int[]>> sets) {
        Set<String> sats = new TreeSet<>();
        for (Map.Entry<String, Map<Integer, int[]>> e : sets.entrySet()) {
            for (Integer prn : e.getValue().keySet())
                sats.add(e.getKey().substring(0, 2) + prn);
        }
        return sats;
    }

    @Test
    public void gsv_once_a_second_names_24_satellites_of_4_systems_with_signal_ids() {
        for (long t = 0; t < 10_000; t += 1000) {
            Map<String, Map<Integer, int[]>> sets = gsv_sets(demo_10hz.epoch(t));
            assertEquals("GPS L1 C/A 1 and L5 8, GLONASS L1 1, Galileo E1 7, BeiDou B1I 1",
                    new TreeSet<>(Set.of("GP/1", "GP/8", "GL/1", "GA/7", "GB/1")), sets.keySet());
            assertEquals("t=" + t, 24, sky(sets).size());
            assertTrue("every L5 satellite is also on L1", sets.get("GP/1").keySet().containsAll(sets.get("GP/8").keySet()));
            for (Integer prn : sets.get("GP/8").keySet()) {
                assertEquals("one sky position per satellite", sets.get("GP/1").get(prn)[0], sets.get("GP/8").get(prn)[0]);
                assertEquals(sets.get("GP/1").get(prn)[1], sets.get("GP/8").get(prn)[1]);
            }
        }
    }

    @Test
    public void the_sky_moves_slowly_and_keeps_its_satellites() {
        Map<String, Map<Integer, int[]>> a = gsv_sets(demo_10hz.epoch(0));
        Map<String, Map<Integer, int[]>> prev = a;
        for (long t = 1000; t <= 60_000; t += 1000) {
            Map<String, Map<Integer, int[]>> b = gsv_sets(demo_10hz.epoch(t));
            assertEquals("the same satellites at t=" + t, sky(a), sky(b));
            for (String key : b.keySet()) {
                for (Map.Entry<Integer, int[]> e : b.get(key).entrySet()) {
                    int[] p = prev.get(key).get(e.getKey()), q = e.getValue();
                    int daz = Math.abs(q[1] - p[1]);
                    assertTrue("elevation step at t=" + t, Math.abs(q[0] - p[0]) <= 1);
                    assertTrue("azimuth step at t=" + t, Math.min(daz, 360 - daz) <= 2);
                    assertTrue("C/N0 step at t=" + t, Math.abs(q[2] - p[2]) <= 3);
                }
            }
            prev = b;
        }
        Map<String, Map<Integer, int[]>> hour = gsv_sets(demo_10hz.epoch(3_600_000));
        boolean moved = false;
        for (String key : a.keySet()) {
            for (Integer prn : a.get(key).keySet()) {
                int[] p = a.get(key).get(prn), q = hour.get(key).get(prn);
                moved |= p[0] != q[0] || p[1] != q[1];
            }
        }
        assertTrue("an hour later the sky is not the same picture", moved);
    }

    @Test
    public void gsa_is_nmea_4_11_with_the_system_id_and_names_satellites_in_view() {
        Map<String, String> sys_id = Map.of("GP", "1", "GL", "2", "GA", "3", "GB", "4");
        Set<String> in_view = sky(gsv_sets(demo_10hz.epoch(2000)));
        for (long t = 2000; t < 3000; t += 100) {
            byte[] b = demo_10hz.epoch(t);
            int used = 0;
            Set<String> seen = new HashSet<>();
            for (String[] f : nmea_t.of(b, "GSA")) {
                String line = String.join(",", f), talker = f[0].substring(0, 2);
                assertEquals("mode, fix, 12 ids, 3 DOPs, system id: " + line, 19, f.length);
                assertTrue(line, f[1].equals("A") || f[1].equals("M"));
                assertEquals("3D fix: " + line, "3", f[2]);
                assertEquals("system id of " + talker + ": " + line, sys_id.get(talker), f[18]);
                for (int i = 3; i < 15; i++) {
                    if (f[i].isEmpty())
                        continue;
                    String sat = talker + Integer.parseInt(f[i]);
                    assertTrue(sat + " used but not in view: " + line, in_view.contains(sat));
                    assertTrue(sat + " named twice", seen.add(sat));
                    used++;
                }
                for (int i = 15; i < 18; i++) {
                    double dop = Double.parseDouble(f[i]);
                    assertTrue("DOP " + line, dop > 0.0 && dop < 20.0);
                }
            }
            assertTrue("a fix uses at least 4 satellites, and not all 24 (some bars must be hollow): " + used,
                    used >= 4 && used < 24);
            String[] gga = nmea_t.of(b, "GGA").get(0);
            assertEquals("GGA satellites used = the GSA lists", used, Integer.parseInt(gga[7]));
        }
    }

    @Test
    public void rmc_and_gga_agree_and_the_clock_runs_from_2026_01_01() {
        for (long t = 0; t < 3000; t += 100) {
            byte[] b = demo_10hz.epoch(t);
            String[] rmc = nmea_t.of(b, "RMC").get(0), gga = nmea_t.of(b, "GGA").get(0);
            assertEquals(String.format("0000%02d.%d0", t / 1000, (t % 1000) / 100), rmc[1]);
            assertEquals("A", rmc[2]);
            assertEquals("010126", rmc[9]);
            assertEquals("one time in the epoch", rmc[1], gga[1]);
            assertArrayEquals("one position in the epoch", new String[] { rmc[3], rmc[4], rmc[5], rmc[6] },
                    new String[] { gga[2], gga[3], gga[4], gga[5] });
            assertTrue("GGA fix quality 1..5: " + gga[6], gga[6].matches("[1-5]"));
            assertFalse("HDOP", gga[8].isEmpty());
            assertFalse("altitude", gga[9].isEmpty());
            assertEquals("M", gga[10]);
            assertFalse("geoid separation", gga[11].isEmpty());
            assertEquals("10 m/s in knots", 19.44, Double.parseDouble(rmc[7]), 0.5);
            double course = Double.parseDouble(rmc[8]);
            assertTrue("course 0..360: " + course, course >= 0.0 && course < 360.0);
        }
    }

    static double[] pos(long t) {
        String[] rmc = nmea_t.of(demo_10hz.epoch(t), "RMC").get(0);
        return new double[] { nmea_t.deg(rmc[3], rmc[4]), nmea_t.deg(rmc[5], rmc[6]) };
    }

    @Test
    public void the_position_runs_a_200_m_circle_at_10_m_per_s() {
        double[] prev = pos(0);
        double run = 0;
        for (long t = 100; t <= 130_000; t += 100) {
            double[] p = pos(t);
            assertEquals("200 m from the centre at t=" + t, 200.0, nmea_t.metres(LAT0, LON0, p[0], p[1]), 1.5);
            double step = nmea_t.metres(prev[0], prev[1], p[0], p[1]);
            assertEquals("1 m per 100 ms at t=" + t, 1.0, step, 0.2);
            run += step;
            prev = p;
        }
        assertEquals("130 s = 1300 m, a little over one lap (1257 m)", 1300.0, run, 30.0);
        double[] lap = pos(125_700);
        assertTrue("back near the start after one lap", nmea_t.metres(pos(0)[0], pos(0)[1], lap[0], lap[1]) < 5.0);
    }

    @Test
    public void the_same_time_gives_the_same_bytes_whatever_was_asked_before() {
        byte[] a = demo_10hz.epoch(5000), b0 = demo_10hz.epoch(5100);
        demo_10hz.epoch(0);
        demo_10hz.epoch(86_400_000);
        assertArrayEquals(a, demo_10hz.epoch(5000));
        assertArrayEquals(b0, demo_10hz.epoch(5100));
        assertFalse("two epochs differ", java.util.Arrays.equals(a, b0));
        byte[] c = demo_10hz.epoch(5000);
        c[1] = 'X';
        assertEquals("a caller cannot change what the next caller gets", 'G', demo_10hz.epoch(5000)[1]);
    }

    @Test
    public void the_date_rolls_at_midnight_and_time_never_goes_back() {
        String[] last = nmea_t.of(demo_10hz.epoch(86_399_900), "RMC").get(0);
        String[] next = nmea_t.of(demo_10hz.epoch(86_400_000), "RMC").get(0);
        assertEquals("235959.90", last[1]);
        assertEquals("010126", last[9]);
        assertEquals("000000.00", next[1]);
        assertEquals("020126", next[9]);
        String[] week = nmea_t.of(demo_10hz.epoch(7L * 86_400_000 + 3_723_400), "RMC").get(0);
        assertEquals("010203.40", week[1]);
        assertEquals("080126", week[9]);
        String[] feb = nmea_t.of(demo_10hz.epoch(31L * 86_400_000), "RMC").get(0);
        assertEquals("a month of soak is still a real date", "010226", feb[9]);
    }

    @Test
    public void a_time_that_is_no_epoch_is_refused() {
        for (long t : new long[] { -100, -1, 1, 50, 99, 150, 1001, Long.MIN_VALUE }) {
            try {
                demo_10hz.epoch(t);
                fail("epoch(" + t + ") returned");
            } catch (IllegalArgumentException expected) {
                // the reader loop only asks for multiples of 100
            }
        }
    }

    /** A7: the stream for the Flutter build's DEMO source, so both apps are measured on the same data. */
    @Test
    public void writes_600_s_for_the_flutter_comparison_when_asked() throws Exception {
        Assume.assumeTrue("PILOT_DEMO_WRITE=1 writes pilot/build/demo_10hz_600s.nmea", System.getenv("PILOT_DEMO_WRITE") != null);
        File out = new File(nmea_t.pilot_dir(), "build/demo_10hz_600s.nmea");
        assertTrue(out.getParentFile().isDirectory() || out.getParentFile().mkdirs());
        try (FileOutputStream o = new FileOutputStream(out)) {
            for (long t = 0; t < 600_000; t += 100)
                o.write(demo_10hz.epoch(t));
        }
        assertTrue(out.length() > 600_000);
    }
}
