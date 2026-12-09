package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/*
 * Track recording (WP5): the pure rules (track_rules) and the service's recording through its own
 * methods: CSV rows by interval / minimum speed / pause, segments over a lost link and a resume,
 * markers in the raw log, roll-over at the maximum size, the space cap (oldest first, never an
 * open file, never the trace), and the privacy rule: positions and file names never reach the
 * trace, logcat or the Log page.
 */
public class test_track_log {

    // ---- rules ----

    @Test
    public void options_take_only_offered_values() {
        assertEquals(0, track_rules.interval_s(null));
        assertEquals(5, track_rules.interval_s(5));
        assertEquals(5, track_rules.interval_s("5"));
        assertEquals(60, track_rules.interval_s(60.0));
        assertEquals(0, track_rules.interval_s(7)); // not offered
        assertEquals(0, track_rules.interval_s("abc"));
        assertEquals(0, track_rules.interval_s(2.5));
        assertEquals(0, track_rules.interval_s(-1));
        assertEquals(10, track_rules.bounded("10", track_rules.MAX_MIN_SPEED_KMH));
        assertEquals(0, track_rules.bounded(-3, track_rules.MAX_MIN_SPEED_KMH));
        assertEquals(0, track_rules.bounded(1_000_001, track_rules.MAX_SPACE_MB));
        assertEquals(0, track_rules.bounded("", track_rules.MAX_FILE_MB));
    }

    @Test
    public void row_due_by_interval_and_speed() {
        assertTrue(track_rules.row_due(0, 1000, 5000)); // the first row
        assertTrue(track_rules.row_due(1000, 1100, 0)); // every fix
        assertFalse(track_rules.row_due(1000, 5999, 5000));
        assertTrue(track_rules.row_due(1000, 6000, 5000));
        assertTrue("a receiver whose time went back starts again", track_rules.row_due(10_000, 2000, 5000));
        assertTrue(track_rules.speed_ok(Double.NaN, 10)); // unknown speed: kept
        assertTrue(track_rules.speed_ok(0, 0));
        assertFalse(track_rules.speed_ok(2.0, 10)); // 7.2 km/h
        assertTrue(track_rules.speed_ok(10 / 3.6, 10));
        assertFalse(track_rules.roll_due(5_000_000, 0));
        assertFalse(track_rules.roll_due(4_999_999, 5));
        assertTrue(track_rules.roll_due(5_000_000, 5));
    }

    @Test
    public void recorded_names_and_the_space_cap() {
        assertTrue(track_rules.is_recorded_name("2026-12-08_00-52-05_rx.txt"));
        assertTrue(track_rules.is_recorded_name("2026-12-08_00-52-05_2_location.csv"));
        for (String n : new String[]{"app_trace.txt", "last_run.txt", "2026-12-08_00-52-05_rx.txt.gz", "x_rx.txt", null, "",
                "../2026-12-08_00-52-05_rx.txt", "2026-12-08_00-52-05_location.gpx"})
            assertFalse(n, track_rules.is_recorded_name(n));

        final List<track_rules.file_info> l = new ArrayList<>();
        l.add(new track_rules.file_info("app_trace.txt", 90_000_000, 1)); // not counted, never deleted
        l.add(new track_rules.file_info("2026-01-01_00-00-00_rx.txt", 3_000_000, 100));
        l.add(new track_rules.file_info("2026-01-01_00-00-00_location.csv", 1_000_000, 100));
        l.add(new track_rules.file_info("2026-01-02_00-00-00_rx.txt", 3_000_000, 200));
        l.add(new track_rules.file_info("2026-01-03_00-00-00_rx.txt", 3_000_000, 300)); // open
        final HashSet<String> open = new HashSet<>(Collections.singletonList("2026-01-03_00-00-00_rx.txt"));
        assertEquals(Collections.emptyList(), track_rules.over_cap(l, 0, open));
        assertEquals(Collections.emptyList(), track_rules.over_cap(l, 10, open));
        assertEquals(Arrays.asList("2026-01-01_00-00-00_location.csv", "2026-01-01_00-00-00_rx.txt"), track_rules.over_cap(l, 6, open));
        // the open file alone is over the cap: everything else goes, the open one stays
        assertEquals(3, track_rules.over_cap(l, 1, open).size());
        assertFalse(track_rules.over_cap(l, 1, open).contains("2026-01-03_00-00-00_rx.txt"));
    }

    @Test
    public void markers_and_files_kept_over_a_lost_link() {
        assertEquals("\r\n# Bluetooth GNSS: link lost 2026-12-08T00:52:05.123Z\r\n", track_rules.marker(track_rules.LINK_LOST, 1796691125123L));
        assertTrue(track_rules.keep_files_on_close(true, true));
        assertFalse(track_rules.keep_files_on_close(true, false)); // no auto-reconnect: the session ended
        assertFalse(track_rules.keep_files_on_close(false, true)); // the person's own stop
        assertEquals("2026-12-08_00-52-05", track_rules.stamp_free("2026-12-08_00-52-05", 1));
        assertEquals("2026-12-08_00-52-05_3", track_rules.stamp_free("2026-12-08_00-52-05", 3));
        assertTrue(track_rules.is_recorded_name(track_rules.stamp_free("2026-12-08_00-52-05", 3) + "_rx.txt"));
        assertEquals("recording: every 5 s, from 3 km/h, files up to 50 MB, space cap 500 MB", track_rules.options_text(5, 3, 50, 500));
        assertEquals("recording: every fix", track_rules.options_text(0, 0, 0, 0));
    }

    // ---- the service ----

    File trace, dir;
    PrintStream out0;
    ByteArrayOutputStream out;
    final List<String> seen = new ArrayList<>();

    @Before
    public void open() throws Exception {
        trace = File.createTempFile("app_trace_track", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = (d, level, tag, msg) -> {
            synchronized (seen) {
                seen.add(msg);
            }
        };
        Log.set_quiet(false);
        Log.repeat_clear();
        out0 = System.out;
        out = new ByteArrayOutputStream();
        System.setOut(new PrintStream(out, true, "UTF-8"));
        dir = Files.createTempDirectory("track").toFile();
    }

    @After
    public void close() throws Exception {
        System.setOut(out0);
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
        final File[] fs = dir.listFiles();
        if (fs != null)
            for (File f : fs)
                f.delete();
        dir.delete();
    }

    String sinks() throws Exception {
        Log.m_log_operations_fos.flush();
        System.out.flush();
        final StringBuilder sb = new StringBuilder(new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8));
        sb.append('\n').append(out.toString("UTF-8"));
        synchronized (seen) {
            for (String m : seen)
                sb.append('\n').append(m);
        }
        return sb.toString();
    }

    static final String RMC = "$GPRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W*6A";

    bluetooth_gnss_service svc() throws Exception {
        final bluetooth_gnss_service s = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        s.g_rfcomm_mgr = new test_rx_data.link();
        s.logfile_folder = dir;
        s.logfile_trace = trace;
        s.log_name_sdf = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US);
        s.m_log_bt_rx_log_uri = "";
        return s;
    }

    static byte[] ascii(String t) {
        return t.getBytes(StandardCharsets.US_ASCII);
    }

    static void rx(bluetooth_gnss_service s, String t) {
        final byte[] b = ascii(t);
        s.on_bt_rx(b, b.length);
    }

    // a fix at GNSS time t (ms) and speed (m/s); the position is a real one (Munich)
    static void fix(bluetooth_gnss_service s, long t, double speed) {
        s.rec_row(t, 48.1173, 11.5166667, 545.4, t, 0.9, 1.2, 3.0, 5.0, 8, speed, 84.4);
    }

    static List<String> rows(File csv) throws Exception {
        final List<String> l = new ArrayList<>(Arrays.asList(new String(Files.readAllBytes(csv.toPath()), StandardCharsets.US_ASCII).split("\n")));
        assertEquals(bluetooth_gnss_service.CSV_HEADER.trim(), l.remove(0));
        return l;
    }

    static String seg(String row) {
        final String[] c = row.split(",");
        assertEquals(row, 13, c.length);
        return c[12];
    }

    @Test
    public void interval_speed_and_pause_decide_the_rows() throws Exception {
        final bluetooth_gnss_service s = svc();
        final Map<String, Object> a = new HashMap<>();
        a.put(track_rules.ARG_INTERVAL_S, "2");
        a.put(track_rules.ARG_MIN_SPEED_KMH, 5);
        s.rec_args(a);
        assertTrue(s.rx_log_set(true));
        final long t0 = 1765155125000L;
        for (int i = 0; i < 50; i++) // 10 Hz for 5 s, moving at 2 m/s (7.2 km/h)
            fix(s, t0 + i * 100L, 2.0);
        fix(s, t0 + 6000, 1.0); // 3.6 km/h: below the minimum
        fix(s, t0 + 6100, Double.NaN); // speed unknown: kept
        List<String> r = rows(s.logfile_location);
        assertEquals(r.toString(), 4, r.size()); // 0 s, 2 s, 4 s, 6.1 s
        for (String row : r)
            assertEquals("1", seg(row));
        assertTrue(r.get(3).contains(",NaN,84.4,1")); // unknown speed stays unknown in the CSV

        assertTrue(s.rec_pause(true));
        assertTrue(s.rec_pause(true)); // already paused: nothing more
        rx(s, RMC + "\r\n");
        fix(s, t0 + 9000, 3.0);
        assertEquals(4, rows(s.logfile_location).size());
        assertTrue(s.rec_pause(false));
        rx(s, RMC + "\r\n");
        fix(s, t0 + 12000, 3.0);
        r = rows(s.logfile_location);
        assertEquals(5, r.size());
        assertEquals("2", seg(r.get(4)));
        s.m_log_bt_rx_fos.flush();
        final String raw = new String(Files.readAllBytes(s.logfile_rx.toPath()), StandardCharsets.US_ASCII);
        assertEquals("the RMC while paused is not saved", 1, raw.split("\\$GPRMC", -1).length - 1);
        assertTrue(raw, raw.matches("(?s)\r\n# Bluetooth GNSS: recording paused \\S+Z\r\n\r\n# Bluetooth GNSS: recording resumed \\S+Z\r\n\\$GPRMC.*"));
        final String all = sinks();
        assertTrue(all.contains("recording: every 2 s, from 5 km/h"));
        assertTrue(all.contains("recording: paused by the person"));
        assertTrue(all.contains("recording: resumed by the person"));

        s.rx_log_set(false);
        assertFalse("nothing to pause", s.rec_pause(true));
    }

    @Test
    public void a_lost_link_with_auto_reconnect_keeps_one_file_and_starts_a_segment() throws Exception {
        final bluetooth_gnss_service s = svc();
        assertTrue(s.rx_log_set(true));
        final File csv = s.logfile_location, raw = s.logfile_rx;
        rx(s, RMC + "\r\n");
        fix(s, 1765155125000L, 3.0);
        s.rec_link_lost(); // what close() does for a lost link while auto-reconnect is on
        assertTrue(s.m_rec_kept);
        final Map<String, Object> ev = new HashMap<>();
        s.put_log_files(ev);
        assertEquals("the screen still shows the recording while the link is down", csv.getName(), ev.get("logfile_location"));
        s.rec_link_back(); // on_rfcomm_connected
        rx(s, RMC + "\r\n");
        fix(s, 1765155185000L, 3.0);
        s.rec_link_back(); // a second link-up without a loss: nothing
        assertEquals(csv, s.logfile_location);
        final List<String> r = rows(csv);
        assertEquals("1", seg(r.get(0)));
        assertEquals("2", seg(r.get(1)));
        s.m_log_bt_rx_fos.flush();
        final String t = new String(Files.readAllBytes(raw.toPath()), StandardCharsets.US_ASCII);
        assertTrue(t, t.matches("(?s)\\$GPRMC[^\n]*\r\n\r\n# Bluetooth GNSS: link lost \\S+Z\r\n\r\n# Bluetooth GNSS: link back \\S+Z\r\n\\$GPRMC.*"));
        assertEquals(1, dir.listFiles((d, n) -> n.endsWith("_location.csv")).length);

        s.close_log_files(); // the session ends (gave up, Disconnect, onDestroy)
        assertNull(s.m_log_bt_rx_fos);
        assertFalse(s.m_rec_kept);
        final Map<String, Object> ev2 = new HashMap<>();
        s.put_log_files(ev2);
        assertFalse(ev2.containsKey("logfile_location"));
        assertTrue(ev2.containsKey("logfile_trace"));
    }

    @Test
    public void a_new_start_after_kept_files_opens_new_ones_and_closes_the_old() throws Exception {
        final bluetooth_gnss_service s = svc();
        assertTrue(s.rx_log_set(true));
        final java.io.OutputStream old = s.m_log_bt_rx_fos;
        s.rec_link_lost();
        s.rec_new_session();
        s.prepare_log_output_streams(); // what onStartCommand does for the person's new start
        assertNotEquals(old, s.m_log_bt_rx_fos);
        assertFalse(s.m_rec_kept);
        try {
            old.write(1);
            throw new AssertionError("the old stream is still open");
        } catch (java.io.IOException expected) {
        }
        assertEquals("two sessions in one second: both kept", 2, dir.listFiles((d, n) -> n.endsWith("_rx.txt")).length);
    }

    @Test
    public void files_roll_over_at_the_maximum_size_and_the_cap_deletes_the_oldest() throws Exception {
        final bluetooth_gnss_service s = svc();
        // older recordings, the trace and a shared file from another page
        final File old1 = new File(dir, "2025-01-01_00-00-00_rx.txt"), old2 = new File(dir, "2025-01-02_00-00-00_location.csv");
        final File keepme = new File(dir, "app_trace.txt");
        for (File f : new File[]{old1, old2, keepme}) {
            Files.write(f.toPath(), new byte[1_500_000]);
        }
        assertTrue(old1.setLastModified(1_000_000L));
        assertTrue(old2.setLastModified(2_000_000L));
        final Map<String, Object> a = new HashMap<>();
        a.put(track_rules.ARG_MAX_FILE_MB, 1);
        a.put(track_rules.ARG_SPACE_MB, 3);
        s.rec_args(a);
        assertTrue(s.rx_log_set(true));
        final File first = s.logfile_rx;
        final byte[] chunk = new byte[100_000];
        Arrays.fill(chunk, (byte) 'x');
        for (int i = 0; i < 25; i++)
            s.on_bt_rx(chunk, chunk.length);
        assertNotEquals("rolled over", first, s.logfile_rx);
        assertTrue(first.isFile());
        assertTrue(first.length() >= 1_000_000 && first.length() <= 1_100_000);
        assertTrue(track_rules.is_recorded_name(s.logfile_rx.getName()));
        assertTrue(keepme.isFile());
        assertFalse("the oldest went first", old1.exists());
        long total = 0;
        for (File f : dir.listFiles())
            if (track_rules.is_recorded_name(f.getName()))
                total += f.length();
        assertTrue("recordings " + total, total <= 3_000_000 + 100_000);
        assertTrue(s.logfile_rx.isFile());
        final String all = sinks();
        assertTrue(all, all.contains("recording: a file reached 1 MB - continuing in new files"));
        assertTrue(all, all.contains("oldest recorded files"));
    }

    // The privacy rule through the real path: rows with positions, the file names and the folder
    // the recording uses never reach the trace, logcat or the Log page.
    @Test
    public void positions_and_file_names_never_reach_the_trace_logcat_or_the_log_page() throws Exception {
        final bluetooth_gnss_service s = svc();
        final Map<String, Object> a = new HashMap<>();
        a.put(track_rules.ARG_SPACE_MB, 1);
        a.put(track_rules.ARG_MAX_FILE_MB, 1);
        s.rec_args(a);
        Files.write(new File(dir, "2025-01-01_00-00-00_rx.txt").toPath(), new byte[1_200_000]);
        assertTrue(s.rx_log_set(true));
        for (int i = 0; i < 20; i++) {
            rx(s, RMC + "\r\n");
            fix(s, 1765155125000L + i * 1000L, 3.0);
        }
        s.rec_pause(true);
        s.rec_pause(false);
        s.rec_link_lost();
        s.rec_link_back();
        final String name = s.logfile_location.getName();
        assertTrue("premise: the CSV holds the position", rows(s.logfile_location).get(0).contains("48.1173"));
        s.rx_log_set(false);
        final String all = sinks();
        final String stamp = name.substring(0, 19);
        for (String v : new String[]{"48.1173", "11.5166", "4807", "01131", stamp, "_location.csv", "_rx.txt", "2025-01-01"})
            assertFalse(v + " in a log: " + all, trace_leak.holds(all, v));
    }
}
