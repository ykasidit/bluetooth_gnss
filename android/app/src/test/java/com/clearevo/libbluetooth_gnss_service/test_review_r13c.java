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
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/*
 * Review round R13, reviewer C: reliability of the parts R12 did not read.
 * R13-C1 the torn end of a recording that rolled in its start second is not repaired (newest by
 * name), R13-C2 a roll that meets the person's Stop opens a new file set and goes on recording,
 * R13-C3 the NTRIP server writes only the first kind of failure of an outage, R13-C5 an imported
 * track with a long non-ASCII name cannot be copied (file name over 255 bytes).
 * (R13-C4 is Rust: rust/src/review_r13c_tests.rs.)
 */
public class test_review_r13c {

    File dir, trace;
    final List<Object> started = new ArrayList<>();
    final List<AutoCloseable> open = new ArrayList<>();

    @Before
    public void mk() throws Exception {
        dir = Files.createTempDirectory("r13c").toFile();
        trace = File.createTempFile("app_trace_r13c", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void rm() throws Exception {
        for (Object o : started)
            ntrip_server.stop((ntrip_server.state) o, "test");
        for (AutoCloseable c : open) {
            try {
                c.close();
            } catch (Exception e) {
                // closing
            }
        }
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
        final File[] fs = dir.listFiles();
        if (fs != null)
            for (File f : fs)
                f.delete();
        dir.delete();
    }

    String text() throws Exception {
        Log.m_log_operations_fos.flush();
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    static void wait_for(String what, java.util.function.BooleanSupplier c, long ms) throws Exception {
        final long end = System.nanoTime() + ms * 1_000_000L;
        while (!c.getAsBoolean()) {
            if (System.nanoTime() > end)
                throw new AssertionError("timed out waiting for " + what);
            Thread.sleep(20);
        }
    }

    // ---- R13-C1 ----

    static track_writers.pt pt(double lat, long t) {
        return new track_writers.pt(lat, 100.5, 12.0, t, 0.9, 1.2, 1.5, 2.5, 9, 3.0, 45.0, 1);
    }

    // a track file of [stamp] with n points, closed; then its end torn inside the last point's write
    File track_file(String stamp, int fmt, int n, boolean torn) throws Exception {
        final File f = new File(dir, stamp + track_writers.SUFFIX[fmt]);
        final track_files.track t = track_files.open(f, fmt, stamp, true, true);
        for (int i = 0; i < n; i++)
            track_files.point(t, pt(13.0 + i * 0.001, 1_765_000_000_000L + i * 1000L));
        track_files.close(t);
        if (torn) {
            // the last point's write (point plus trailer over the old trailer) stopped inside its latitude
            final String all = new String(Files.readAllBytes(f.toPath()), StandardCharsets.US_ASCII);
            final int cut = all.lastIndexOf("13.00" + (n - 1)) + 4;
            try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) {
                raf.setLength(cut);
            }
        }
        return f;
    }

    static int count(String s, String what) {
        int n = 0;
        for (int i = s.indexOf(what); i >= 0; i = s.indexOf(what, i + what.length()))
            n++;
        return n;
    }

    // A recording stopped and started again (or rolled) within its start second is named
    // "<stamp>_2_...". repair_newest took the newest file by NAME, and "_2_track" sorts before
    // "_track": after a power loss the torn "<stamp>_2_track.gpx" was never closed again.
    @Test
    public void the_torn_end_of_a_file_set_of_the_same_second_is_repaired() throws Exception {
        final String s = "2026-12-09_10-00-00";
        final File[] second = new File[track_writers.N];
        final byte[][] first_bytes = new byte[track_writers.N][];
        for (int fmt = 0; fmt < track_writers.N; fmt++) {
            first_bytes[fmt] = Files.readAllBytes(track_file(s, fmt, 3, false).toPath());
            second[fmt] = track_file(s + "_2", fmt, 3, true);
        }
        assertEquals("one torn file per format", track_writers.N, track_files.repair_newest(dir, Collections.emptySet()));
        for (int fmt = 0; fmt < track_writers.N; fmt++) {
            final String got = new String(Files.readAllBytes(second[fmt].toPath()), StandardCharsets.UTF_8);
            final String end = fmt == track_writers.GPX ? "</trkseg>\n</trk>\n</gpx>\n"
                    : fmt == track_writers.GEOJSON ? "],\"type\":\"LineString\"}}\n]}\n" : "</Placemark>\n</Document>\n</kml>\n";
            assertTrue("a whole document again (format " + fmt + "): " + got, got.endsWith(end));
            assertEquals("the two whole points are kept (format " + fmt + "): " + got, 2, count(got, "13.00") - count(got, "13.002"));
            assertEquals("the torn point is gone", 0, count(got, "13.002"));
            assertEquals("the first set's whole file is untouched", new String(first_bytes[fmt], StandardCharsets.UTF_8),
                    new String(Files.readAllBytes(new File(dir, s + track_writers.SUFFIX[fmt]).toPath()), StandardCharsets.UTF_8));
        }
        assertEquals("nothing left to repair", 0, track_files.repair_newest(dir, Collections.emptySet()));
    }

    @Test
    public void the_newest_file_set_is_by_stamp_then_roll_number() {
        final String s = "2026-12-09_10-00-00";
        assertTrue(track_rules.recorded_later(s + "_2_track.gpx", s + "_track.gpx"));
        assertFalse(track_rules.recorded_later(s + "_track.gpx", s + "_2_track.gpx"));
        assertTrue("a number, not text", track_rules.recorded_later(s + "_10_track.gpx", s + "_9_track.gpx"));
        assertTrue("a later second wins over a roll", track_rules.recorded_later("2026-12-09_10-00-01_track.gpx", s + "_9_track.gpx"));
        assertTrue("a renamed older recording stays older", track_rules.recorded_later(s + "_track.gpx", "2026-12-08_10-00-00_zz trip_track.gpx"));
        assertFalse(track_rules.recorded_later(s + "_track.gpx", s + "_track.gpx"));
    }

    // ---- R13-C2 ----

    // the service with a seam between a read being written and its megabyte housekeeping
    public static class svc_seam extends bluetooth_gnss_service {
        volatile Runnable before_hk;

        @Override
        void rec_housekeeping() {
            final Runnable r = before_hk;
            before_hk = null;
            if (r != null)
                r.run();
            super.rec_housekeeping();
        }
    }

    svc_seam svc() throws Exception {
        final svc_seam s = (svc_seam) test_review_round1.alloc(svc_seam.class);
        s.g_rfcomm_mgr = new test_rx_data.link();
        s.logfile_folder = dir;
        s.logfile_trace = trace;
        s.log_name_sdf = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US);
        s.m_log_bt_rx_log_uri = "";
        final Map<String, Object> a = new HashMap<>();
        for (String k : new String[]{"rec_gpx", "rec_geojson", "rec_kml", "rec_nmea"})
            a.put(k, false);
        a.put("rec_raw", true);
        a.put("rec_csv", true);
        a.put(bluetooth_gnss_service.ARG_NTRIP_REC, true);
        a.put(track_rules.ARG_MAX_FILE_MB, 1);
        s.rec_args(a);
        return s;
    }

    static void rx(bluetooth_gnss_service s, String t) {
        final byte[] b = t.getBytes(StandardCharsets.US_ASCII);
        s.on_bt_rx(b, b.length);
    }

    int files(String suffix) {
        int n = 0;
        for (File f : dir.listFiles())
            if (f.getName().endsWith(suffix))
                n++;
        return n;
    }

    long bytes(String suffix) {
        long n = 0;
        for (File f : dir.listFiles())
            if (f.getName().endsWith(suffix))
                n += f.length();
        return n;
    }

    // The receiver's thread wrote the read that reaches the file size; the person's Stop (main
    // thread) closed the recording; then the reader's housekeeping rolled: a new file set was
    // opened and positions and corrections went on being recorded after Stop.
    @Test
    public void a_roll_that_meets_the_persons_stop_does_not_start_recording_again() throws Exception {
        final svc_seam s = svc();
        assertTrue(s.rx_log_set(true));
        rx(s, "$GPGGA,000001,,,,,0,00,,,M,,M,,*66\r\n");
        final boolean[] stopped = {false};
        s.before_hk = () -> stopped[0] = s.rx_log_set(false); // the main thread, between the write and the roll
        final char[] big = new char[1_000_000];
        Arrays.fill(big, 'x');
        rx(s, new String(big));
        assertTrue("premise: the Stop ran where the housekeeping starts", stopped[0]);
        assertNull("no recording is open after Stop", s.m_log_bt_rx_fos);
        assertNull(s.m_log_bt_rx_csv_fos);
        assertEquals("no new file set", 1, files("_rx.txt"));
        assertEquals(1, files("_location.csv"));
        assertTrue("nothing names files after Stop: " + s.rec_file_names(), s.rec_file_names().isEmpty());
        // what follows is not recorded
        final long csv = bytes("_location.csv");
        s.rec_row(1_765_000_000_000L, 13.5, 100.5, 10.0, 1_765_000_000_000L, 0.9, 1.1, 1.5, 2.5, 9, 3.0, 45.0);
        s.rtcm_rec(new byte[500]);
        assertEquals("no position row after Stop", csv, bytes("_location.csv"));
        assertEquals("no corrections file after Stop", 0, files(track_rules.RTCM_SUFFIX));
        final String t = text();
        assertFalse(t, t.contains("continuing in new files"));
        assertFalse(t, t.contains("housekeeping failed"));
    }

    // the roll itself still works (the same seam, nothing run in it)
    @Test
    public void a_roll_without_a_stop_still_continues_in_new_files() throws Exception {
        final svc_seam s = svc();
        assertTrue(s.rx_log_set(true));
        final char[] big = new char[1_000_000];
        Arrays.fill(big, 'x');
        rx(s, new String(big));
        rx(s, "$GPGGA,000002,,,,,0,00,,,M,,M,,*65\r\n");
        assertEquals(2, files("_rx.txt"));
        assertTrue(s.m_log_bt_rx_fos != null);
        assertTrue(text().contains("continuing in new files"));
        assertTrue(s.rx_log_set(false));
        assertNull(s.m_log_bt_rx_fos);
    }

    // ---- R13-C3 ----

    static int free_port() throws Exception {
        int p;
        do {
            try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                p = s.getLocalPort();
            }
        } while (p < nmea_out_rules.PORT_MIN);
        return p;
    }

    ntrip_server.state start_server(int port) {
        final Map<String, Object> a = new HashMap<>();
        a.put(ntrip_server_rules.ARG_ON, true);
        a.put(ntrip_server_rules.ARG_HOST, "127.0.0.1");
        a.put(ntrip_server_rules.ARG_PORT, String.valueOf(port));
        a.put(ntrip_server_rules.ARG_MOUNT, "MYBASE1");
        a.put(ntrip_server_rules.ARG_USER, "base-user");
        a.put(ntrip_server_rules.ARG_PASS, "s3cret");
        a.put(ntrip_server_rules.ARG_VERSION, "1");
        final ntrip_server.state s = ntrip_server.start(ntrip_server_rules.from_args(a), ntrip_server_rules.caster_from_args(new HashMap<>()));
        started.add(s);
        return s;
    }

    // An outage whose reason changes: the caster refuses the password, then is not reachable.
    // Every failure went under one repeat key, so only the first kind was ever written: a shared
    // log said "bad_password" for an outage that had become "no network" (or the reverse).
    @Test
    public void a_change_of_the_ntrip_servers_failure_kind_is_written() throws Exception {
        final int port = free_port();
        final ServerSocket ss = new ServerSocket(port, 4, InetAddress.getLoopbackAddress());
        open.add(ss);
        final Thread caster = new Thread(() -> {
            try (Socket c = ss.accept()) {
                final InputStream is = c.getInputStream();
                final OutputStream os = c.getOutputStream();
                final byte[] b = new byte[512];
                is.read(b);
                os.write("ERROR - Bad Password\r\n".getBytes(StandardCharsets.US_ASCII));
                os.flush();
            } catch (Exception e) {
                // the test's asserts tell
            } finally {
                try {
                    ss.close(); // from now on: connection refused
                } catch (Exception e) {
                    // closing
                }
            }
        }, "r13c caster");
        caster.setDaemon(true);
        caster.start();
        final ntrip_server.state s = start_server(port);
        wait_for("the second failure", () -> s.fails >= 2, 20_000);
        final String t = text();
        assertTrue(t, t.contains("ntrip server: " + ntrip_server_rules.BAD_PASSWORD + ", trying again in 5 s"));
        assertTrue("the new kind of failure is written too: " + t, t.contains("ntrip server: ConnectException, trying again in "));
        assertFalse("never the host", t.contains("127.0.0.1"));
        ntrip_server.stop(s, "test");
        assertTrue(ntrip_server.await_end(s, 3000));
    }

    // one kind repeating is still one line and a count
    @Test
    public void one_kind_of_ntrip_server_failure_is_written_once() throws Exception {
        final ntrip_server.state s = (ntrip_server.state) start_server_stopped();
        for (int i = 0; i < 9; i++)
            Log.repeat("t", ntrip_server.fail_key(s, "ConnectException"), "ntrip server: ConnectException, trying again in 5 s");
        assertEquals(1, count(text(), "ntrip server: ConnectException, trying again"));
        // bounded: kinds past the cap share the old key
        for (int i = 0; i < 40; i++)
            ntrip_server.fail_key(s, "kind" + i);
        assertTrue(s.fail_keys.size() <= ntrip_server.FAIL_KEYS_MAX);
        assertEquals(ntrip_server.FAIL_KEY, ntrip_server.fail_key(s, "one more"));
        // the stream coming up forgets them all: the next failure of a known kind is written in full
        ntrip_server.fail_keys_reset(s);
        assertTrue(s.fail_keys.isEmpty());
        Log.repeat("t", ntrip_server.fail_key(s, "ConnectException"), "ntrip server: ConnectException, trying again in 5 s");
        assertEquals(2, count(text(), "ntrip server: ConnectException, trying again"));
    }

    Object start_server_stopped() {
        final Map<String, Object> a = new HashMap<>(); // nothing switched on: no thread
        return ntrip_server.start(ntrip_server_rules.from_args(a), ntrip_server_rules.caster_from_args(a));
    }

    // ---- R13-C5 ----

    // dest() puts "<13-digit time>_" (and "_<n>") before the name, and a file name is at most 255
    // bytes: 100 characters of Japanese are 300 bytes, so the copy failed as "unreadable" - and a
    // name cut at 100 characters lost the extension that tells the format.
    @Test
    public void a_long_non_ascii_track_name_can_be_copied_and_keeps_its_extension() throws Exception {
        final StringBuilder b = new StringBuilder();
        for (int i = 0; i < 120; i++)
            b.append('ル'); // katakana RU, 3 bytes
        final String n = track_import.safe_name(b + ".gpx");
        assertTrue(n, n.endsWith(".gpx"));
        assertTrue(n.length() <= track_import.NAME_CHARS_MAX);
        assertTrue(n.getBytes(StandardCharsets.UTF_8).length <= track_import.NAME_BYTES_MAX);
        final File dst = track_import.dest(dir, n, System.currentTimeMillis());
        assertTrue("the copy's name fits a file name", dst.getName().getBytes(StandardCharsets.UTF_8).length <= 255);
        assertTrue(track_import.copy_bounded(new java.io.ByteArrayInputStream(new byte[10]), dst, 100));
        assertEquals(10, dst.length());
        // a long ASCII name keeps its extension too
        final char[] x = new char[500];
        Arrays.fill(x, 'x');
        final String a = track_import.safe_name(new String(x) + ".geojson");
        assertEquals(100, a.length());
        assertTrue(a.endsWith(".geojson"));
        // a pair is never cut in half
        final StringBuilder e = new StringBuilder();
        for (int i = 0; i < 80; i++)
            e.append("😀");
        final String p = track_import.safe_name(e + ".kml");
        assertTrue(p.endsWith(".kml"));
        assertFalse(Character.isHighSurrogate(p.charAt(p.length() - 5)));
        assertEquals(p, new String(p.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
        // unchanged: short names, no extension, reserved characters, a dot-only name
        assertEquals("walk.gpx", track_import.safe_name("walk.gpx"));
        assertEquals(100, track_import.safe_name(new String(x)).length());
        assertEquals("a_b_.kml", track_import.safe_name("a\nb*.kml"));
        assertEquals("_", track_import.safe_name(".."));
        assertEquals(".hidden", track_import.safe_name(".hidden"));
        assertEquals("", track_import.safe_name("dir/"));
    }
}
