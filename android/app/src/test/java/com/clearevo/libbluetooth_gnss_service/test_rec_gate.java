package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// WP18: the recording gate (accuracy / fix type / correction age), labelled recording names, the
// geoid-model altitude choice.
public class test_rec_gate {

    static Map<String, Object> args(Object acc, Object fix, Object age) {
        final Map<String, Object> a = new HashMap<>();
        a.put(track_rules.ARG_GATE_ACC_CM, acc);
        a.put(track_rules.ARG_GATE_FIX, fix);
        a.put(track_rules.ARG_GATE_AGE_S, age);
        return a;
    }

    @Test
    public void gate_from_args() {
        assertFalse(track_rules.gate_from(null).on());
        assertFalse(track_rules.gate_from(new HashMap<>()).on());
        final track_rules.gate g = track_rules.gate_from(args(50, "float", 10));
        assertEquals(50, g.acc_cm);
        assertEquals(2, g.fix);
        assertEquals(10, g.age_s);
        assertEquals("recording gate: accuracy <= 50 cm fix float correction age <= 10 s", track_rules.gate_text(g));
        // values not offered are off, never a nearby threshold
        final track_rules.gate b = track_rules.gate_from(args(51, "rtk", -5));
        assertFalse(b.on());
        assertEquals("recording gate: off", track_rules.gate_text(b));
        assertEquals(10, track_rules.gate_from(args("10", " fixed ", null)).acc_cm);
        assertEquals(3, track_rules.gate_from(args("10", " fixed ", null)).fix);
    }

    @Test
    public void gate_why() {
        final track_rules.gate acc = new track_rules.gate(50, 0, 0);
        assertNull(track_rules.gate_why(acc, 0.5, null, Double.NaN));
        assertEquals(track_rules.WHY_ACCURACY, track_rules.gate_why(acc, 0.51, null, Double.NaN));
        assertEquals("unknown does not pass", track_rules.WHY_ACCURACY, track_rules.gate_why(acc, Double.NaN, 4, 1));
        assertEquals(track_rules.WHY_ACCURACY, track_rules.gate_why(acc, Double.POSITIVE_INFINITY, 4, 1));
        assertEquals(track_rules.WHY_ACCURACY, track_rules.gate_why(acc, -1, 4, 1));

        final track_rules.gate dgnss = new track_rules.gate(0, 1, 0), flt = new track_rules.gate(0, 2, 0), fixed = new track_rules.gate(0, 3, 0);
        for (int q : new int[]{2, 4, 5})
            assertNull(track_rules.gate_why(dgnss, Double.NaN, q, Double.NaN));
        for (Integer q : new Integer[]{null, 0, 1, 3, 6, 7, 8})
            assertEquals(track_rules.WHY_FIX, track_rules.gate_why(dgnss, Double.NaN, q, Double.NaN));
        assertNull(track_rules.gate_why(flt, Double.NaN, 5, Double.NaN));
        assertEquals(track_rules.WHY_FIX, track_rules.gate_why(flt, Double.NaN, 2, Double.NaN));
        assertNull(track_rules.gate_why(fixed, Double.NaN, 4, Double.NaN));
        assertEquals(track_rules.WHY_FIX, track_rules.gate_why(fixed, Double.NaN, 5, Double.NaN));

        final track_rules.gate age = new track_rules.gate(0, 0, 5);
        assertNull(track_rules.gate_why(age, Double.NaN, null, 5));
        assertEquals(track_rules.WHY_AGE, track_rules.gate_why(age, Double.NaN, null, 5.1));
        assertEquals(track_rules.WHY_AGE, track_rules.gate_why(age, Double.NaN, null, Double.NaN));
        assertNull("off passes everything", track_rules.gate_why(track_rules.GATE_OFF, Double.NaN, null, Double.NaN));
        assertNull(track_rules.gate_why(null, Double.NaN, null, Double.NaN));
    }

    @Test
    public void gate_reads_the_parser_fields() {
        final track_rules.gate g = new track_rules.gate(0, 3, 5);
        final Map<String, Object> p = new HashMap<>();
        assertEquals(track_rules.WHY_FIX, track_rules.gate_why_params(g, 0.01, p));
        p.put("ANY_fix_quality", "RTK");
        assertEquals("no age", track_rules.WHY_AGE, track_rules.gate_why_params(g, 0.01, p));
        p.put("diff_age_s", 1.0);
        assertNull(track_rules.gate_why_params(g, 0.01, p));
        p.put("ANY_fix_quality", "FloatRTK");
        assertEquals(track_rules.WHY_FIX, track_rules.gate_why_params(g, 0.01, p));
        p.remove("ANY_fix_quality");
        p.put("fix_quality", 4);
        assertNull("fix_quality when ANY_ is absent", track_rules.gate_why_params(g, 0.01, p));
        p.put("diff_age_s", "1.0"); // not a number
        assertEquals(track_rules.WHY_AGE, track_rules.gate_why_params(g, 0.01, p));
        assertEquals(track_rules.WHY_FIX, track_rules.gate_why_params(g, 0.01, null));
    }

    @Test
    public void labelled_recordings_are_recordings() {
        for (String n : new String[]{"2026-12-08_00-52-05_Field 3_location.csv", "2026-12-08_00-52-05_1_Ost-ufer.v2_rx.txt",
                "2026-12-08_00-52-05_北の畑_track.gpx", "2026-12-08_00-52-05_a_receiver.nmea"})
            assertTrue(n, track_rules.is_recorded_name(n));
        final StringBuilder l65 = new StringBuilder();
        for (int i = 0; i < 65; i++)
            l65.append('a');
        for (String n : new String[]{"2026-12-08_00-52-05_a/b_location.csv", "2026-12-08_00-52-05_" + l65 + "_location.csv",
                "2026-12-08_00-52-05__location.csv.tmp", "2026-12-08_00-52-05_a*b_location.csv", "2026-12-08_00-52-05_a\nb_location.csv"})
            assertFalse(n, track_rules.is_recorded_name(n));
    }

    @Test
    public void geoid_model_is_an_altitude_choice() {
        final Map<String, Object> a = new HashMap<>();
        a.put(mock_opts.ARG_ALT_REF, "geoid_model");
        assertEquals(mock_opts.ALT_MODEL, mock_opts.from_args(a).alt_ref);
        a.put(mock_opts.ARG_ALT_REF, "geoid");
        assertEquals("an unknown choice is the old behaviour", mock_opts.ALT_ELLIPSOIDAL, mock_opts.from_args(a).alt_ref);
    }

    // ---- through the service: rec_row holds back what the gate refuses, CSV only ----

    File dir, trace;

    @Before
    public void mk() throws Exception {
        dir = Files.createTempDirectory("recgate").toFile();
        trace = File.createTempFile("app_trace_wp18", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void rm() throws Exception {
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        trace.delete();
        for (File f : dir.listFiles())
            f.delete();
        dir.delete();
    }

    @Test
    public void the_service_records_only_what_passes() throws Exception {
        final bluetooth_gnss_service s = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        s.g_rfcomm_mgr = new test_rx_data.link();
        s.logfile_folder = dir;
        s.logfile_trace = trace;
        s.log_name_sdf = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US);
        s.m_log_bt_rx_log_uri = "";
        final Map<String, Object> a = args(100, "fixed", 0);
        a.put("rec_csv", true);
        a.put("rec_raw", true);
        s.rec_args(a);
        assertTrue(s.rx_log_set(true));
        final Map<String, Object> rtk = new HashMap<>();
        rtk.put("ANY_fix_quality", "RTK");
        final Map<String, Object> flt = new HashMap<>();
        flt.put("ANY_fix_quality", "FloatRTK");
        final long t0 = 1765155125000L;
        s.rec_row(t0, 48.1173, 11.5166667, 545.4, t0, 0.9, 1.2, 0.02, 0.03, 20, 0, 0, rtk);
        s.rec_row(t0 + 1000, 48.1173, 11.5166667, 545.4, t0 + 1000, 0.9, 1.2, 0.2, 0.3, 20, 0, 0, flt); // float: held
        s.rec_row(t0 + 2000, 48.1173, 11.5166667, 545.4, t0 + 2000, 0.9, 1.2, 1.5, 2.0, 20, 0, 0, rtk); // 1.5 m: held
        s.rec_row(t0 + 3000, 48.1173, 11.5166667, 545.4, t0 + 3000, 0.9, 1.2, 0.02, 0.03, 20, 0, 0, null); // unknown: held
        s.rec_row(t0 + 4000, 48.1173, 11.5166667, 545.4, t0 + 4000, 0.9, 1.2, 0.02, 0.03, 20, 0, 0, rtk);
        assertEquals(3, s.m_rec_gated);
        s.rx_log_set(false);
        File csv = null;
        for (File f : dir.listFiles())
            if (f.getName().endsWith("_location.csv"))
                csv = f;
        final List<String> rows = new ArrayList<>();
        for (String l : Files.readAllLines(csv.toPath(), StandardCharsets.US_ASCII))
            if (!l.startsWith("#") && !l.startsWith("timestamp") && !l.isEmpty())
                rows.add(l);
        assertEquals(rows.toString(), 2, rows.size() - countHeader(rows));
        Log.m_log_operations_fos.flush();
        final String tr = new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
        assertTrue(tr, tr.contains("recording gate: accuracy <= 100 cm fix fixed"));
        assertTrue(tr.contains("recording gate: holding positions back (fix)"));
        assertTrue(tr.contains("recording gate: holding positions back (accuracy)"));
        assertTrue(tr.contains("recording gate: positions recorded again"));
        assertFalse("never a position", trace_leak.holds(tr, "48.117") || trace_leak.holds(tr, "11.516"));
    }

    // the CSV's column header line (whatever its first word) is not a position row
    static int countHeader(List<String> rows) {
        int n = 0;
        for (String r : rows)
            if (!Character.isDigit(r.charAt(0)) && !r.startsWith("-"))
                n++;
        return n;
    }
}
