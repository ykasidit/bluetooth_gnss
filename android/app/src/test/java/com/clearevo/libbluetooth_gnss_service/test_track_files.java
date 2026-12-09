package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Document;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXParseException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

/*
 * WP12: live GPX / GeoJSON / KML / NMEA files beside the location CSV and the raw log, each file
 * of a recording switched on or off. Every track file is parsed back by an independent reader
 * (the JDK's XML parser, org.json) after every point; a write cut at every byte offset is
 * repaired to a whole document holding every whole point; the service's recording keeps one set
 * of files (segments, markers, pause, roll, space cap) whatever is switched on.
 */
public class test_track_files {

    // ---- independent readers ----

    static Document xml(byte[] b) throws Exception {
        final DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        final DocumentBuilder db = f.newDocumentBuilder();
        db.setErrorHandler(new ErrorHandler() {
            public void warning(SAXParseException e) {
            }

            public void error(SAXParseException e) throws SAXParseException {
                throw e;
            }

            public void fatalError(SAXParseException e) throws SAXParseException {
                throw e;
            }
        });
        return db.parse(new ByteArrayInputStream(b));
    }

    static JSONObject json(byte[] b) throws Exception {
        final JSONTokener t = new JSONTokener(new String(b, StandardCharsets.UTF_8));
        final Object v = t.nextValue();
        assertTrue(v instanceof JSONObject);
        assertEquals("nothing after the document", 0, t.nextClean());
        return (JSONObject) v;
    }

    /** The points of a whole document, per segment; throws when it is not one. */
    static List<Integer> segs(int fmt, byte[] b) throws Exception {
        final List<Integer> l = new ArrayList<>();
        if (fmt == track_writers.GEOJSON) {
            final JSONObject o = json(b);
            assertEquals("FeatureCollection", o.getString("type"));
            final JSONArray fs = o.getJSONArray("features");
            for (int i = 0; i < fs.length(); i++) {
                final JSONObject g = fs.getJSONObject(i).getJSONObject("geometry");
                final JSONArray c = g.getJSONArray("coordinates");
                assertEquals(c.length() >= 2 ? "LineString" : "MultiPoint", g.getString("type"));
                for (int k = 0; k < c.length(); k++) {
                    final JSONArray p = c.getJSONArray(k);
                    assertTrue(p.length() == 2 || p.length() == 3);
                    assertTrue(Math.abs(p.getDouble(0)) <= 180 && Math.abs(p.getDouble(1)) <= 90);
                }
                assertEquals(i + 1, fs.getJSONObject(i).getJSONObject("properties").getInt("segment"));
                l.add(c.length());
            }
            return l;
        }
        final Document d = xml(b);
        if (fmt == track_writers.GPX) {
            assertEquals("gpx", d.getDocumentElement().getLocalName());
            final org.w3c.dom.NodeList ss = d.getElementsByTagNameNS("*", "trkseg");
            for (int i = 0; i < ss.getLength(); i++)
                l.add(((org.w3c.dom.Element) ss.item(i)).getElementsByTagNameNS("*", "trkpt").getLength());
            return l;
        }
        assertEquals("kml", d.getDocumentElement().getLocalName());
        final org.w3c.dom.NodeList cs = d.getElementsByTagNameNS("*", "coordinates");
        for (int i = 0; i < cs.getLength(); i++) {
            final String t = cs.item(i).getTextContent().trim();
            l.add(t.isEmpty() ? 0 : t.split("\\s+").length);
        }
        return l;
    }

    static int total(List<Integer> s) {
        int n = 0;
        for (int v : s)
            n += v;
        return n;
    }

    static track_writers.pt p(int i, int seg) {
        // Munich, moving; every 7th point without height, every 5th without speed
        return new track_writers.pt(48.1173 + i * 1e-5, 11.5166667 - i * 1e-5, i % 7 == 0 ? Double.NaN : 545.4 + i, 1765155125000L + i * 1000L,
                0.9, 1.2, 3.0, 5.0, 8, i % 5 == 0 ? Double.NaN : 2.5, 84.4, seg);
    }

    static final int[] FMTS = {track_writers.GPX, track_writers.GEOJSON, track_writers.KML};

    File dir;

    @Before
    public void mk() throws Exception {
        dir = Files.createTempDirectory("trackfiles").toFile();
    }

    @After
    public void rm() {
        final File[] fs = dir.listFiles();
        if (fs != null)
            for (File f : fs)
                f.delete();
        dir.delete();
    }

    static byte[] read(File f) throws Exception {
        return Files.readAllBytes(f.toPath());
    }

    // ---- the writers ----

    @Test
    public void every_format_is_a_whole_document_after_every_point() throws Exception {
        for (int fmt : FMTS) {
            final File f = new File(dir, "2026-12-08_00-52-05" + track_writers.SUFFIX[fmt]);
            final track_files.track t = track_files.open(f, fmt, "2026-12-08_00-52-05", true, true);
            assertEquals("empty: still a document", 0, total(segs(fmt, read(f))));
            int n = 0;
            for (int i = 0; i < 40; i++) {
                final int seg = i < 10 ? 1 : (i < 11 ? 2 : 3); // segment 2 has one point
                n += track_files.point(t, p(i, seg)) > 0 ? 1 : 0;
                final List<Integer> s = segs(fmt, read(f));
                assertEquals(track_writers.LABEL[fmt] + " after point " + i, n, total(s));
                assertEquals(f.length(), t.bytes);
            }
            assertEquals(Arrays.asList(10, 1, 29), segs(fmt, read(f)));
            track_files.close(t);
            assertEquals("a closed file is not touched", 0, track_files.point(t, p(99, 3)));
            assertEquals(40, total(segs(fmt, read(f))));
        }
    }

    @Test
    public void unusable_positions_are_not_written_and_unknown_values_left_out() throws Exception {
        final track_writers.state s = track_writers.start(track_writers.GPX, true, true);
        for (track_writers.pt bad : new track_writers.pt[]{
                new track_writers.pt(Double.NaN, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1),
                new track_writers.pt(1, Double.POSITIVE_INFINITY, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1),
                new track_writers.pt(90.5, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1),
                new track_writers.pt(1, -180.01, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1), null})
            assertEquals("", track_writers.point(s, bad));
        assertEquals(0, s.points);
        final String t = track_writers.point(s, new track_writers.pt(-0.0000000001, 1e-7, Double.NaN, 0, Double.NaN, 0, Double.NaN, -1, 0,
                Double.NaN, 400, 1));
        assertEquals("<trkseg>\n<trkpt lat=\"0.000000000\" lon=\"0.000000100\"></trkpt>\n", t);
        assertFalse("no exponent", t.contains("E"));
        final track_writers.state k = track_writers.start(track_writers.KML, true, true);
        assertTrue(track_writers.point(k, p(0, 1)).endsWith("\n11.516666700,48.117300000\n")); // no height: two numbers
        // a name with markup characters stays text
        final track_writers.state g = track_writers.start(track_writers.GPX, true, true);
        assertNotNull(xml((track_writers.header(g, "a<b>&\"'\u0001") + track_writers.trailer(g)).getBytes(StandardCharsets.UTF_8)));
        final track_writers.state j = track_writers.start(track_writers.GEOJSON, true, true);
        assertEquals("a\"b\\c\u0001", json((track_writers.header(j, "a\"b\\c\u0001") + track_writers.trailer(j)).getBytes(StandardCharsets.UTF_8))
                .getString("name"));
    }

    @Test
    public void gpx_options_leave_out_speed_or_accuracy() throws Exception {
        final track_writers.state none = track_writers.start(track_writers.GPX, false, false);
        final String a = track_writers.point(none, p(1, 1));
        assertFalse(a, a.contains("speed") || a.contains("hdop") || a.contains("sat") || a.contains("hacc") || a.contains("extensions"));
        assertTrue(a, a.matches("(?s)<trkseg>\n<trkpt lat=\"48.117310000\" lon=\"11.516656700\"><ele>546.400</ele><time>\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.000Z</time></trkpt>\n"));
        final track_writers.state all = track_writers.start(track_writers.GPX, true, true);
        final String b = track_writers.point(all, p(1, 1));
        assertTrue(b, b.contains("<sat>8</sat><hdop>0.9</hdop><vdop>1.2</vdop><extensions><gpxtpx:TrackPointExtension><gpxtpx:speed>2.5</gpxtpx:speed>"
                + "<gpxtpx:course>84.4</gpxtpx:course></gpxtpx:TrackPointExtension><bgnss:hacc>3</bgnss:hacc><bgnss:vacc>5</bgnss:vacc></extensions>"));
    }

    // The last write cut at every byte: (a) the file ends there (it grew by that much), (b) the
    // new bytes lie over the old trailer and the rest of the old trailer stays behind it. Repair
    // gives a whole document with every point before the cut write, and the new one only when
    // its line was written whole.
    @Test
    public void a_write_cut_at_every_byte_is_repaired_to_a_whole_document() throws Exception {
        for (int fmt : FMTS) {
            for (int last_seg : new int[]{3, 4}) { // the cut write continues a segment / starts one
                final File f = new File(dir, "2026-12-08_00-52-05" + track_writers.SUFFIX[fmt]);
                final track_files.track t = track_files.open(f, fmt, "2026-12-08_00-52-05", true, true);
                for (int i = 0; i < 12; i++)
                    track_files.point(t, p(i, i < 5 ? 1 : (i < 6 ? 2 : 3)));
                final byte[] before = read(f);
                final long body = t.body;
                track_files.point(t, p(12, last_seg));
                final byte[] after = read(f);
                track_files.close(t);
                final int wrote = after.length - (int) body;
                for (int k = 0; k <= wrote; k++) {
                    for (int model = 0; model < 2; model++) {
                        final ByteArrayOutputStream o = new ByteArrayOutputStream();
                        o.write(after, 0, (int) body + k);
                        if (model == 1 && body + k < before.length)
                            o.write(before, (int) body + k, before.length - (int) body - k);
                        final byte[] cut = o.toByteArray();
                        Files.write(f.toPath(), cut);
                        final boolean changed = track_files.repair_file(f, fmt);
                        final byte[] fixed = read(f);
                        final String what = track_writers.LABEL[fmt] + " seg " + last_seg + " cut at " + k + "/" + wrote + " model " + model;
                        final int n = total(segs(fmt, fixed));
                        assertTrue(what + ": " + n, n == 12 || n == 13);
                        if (k == wrote)
                            assertFalse(what + ": a whole file is left alone", changed);
                        if (n == 13)
                            assertTrue(what, new String(fixed, StandardCharsets.UTF_8).contains(track_writers.fixed(p(12, 1).lat, 9)));
                        assertFalse("repair twice changes nothing: " + what, track_files.repair_file(f, fmt));
                    }
                }
            }
        }
    }

    @Test
    public void repair_of_an_empty_document_and_of_garbage() throws Exception {
        for (int fmt : FMTS) {
            final File f = new File(dir, "2026-12-08_00-52-05" + track_writers.SUFFIX[fmt]);
            track_files.close(track_files.open(f, fmt, "2026-12-08_00-52-05", true, true));
            final byte[] whole = read(f);
            for (int k = 0; k < whole.length; k++) {
                Files.write(f.toPath(), Arrays.copyOf(whole, k));
                track_files.repair_file(f, fmt);
                assertEquals(track_writers.LABEL[fmt] + " " + k, 0, total(segs(fmt, read(f))));
            }
            // a power loss can leave a page of zeros at the end
            final track_files.track t = track_files.open(f, fmt, "2026-12-08_00-52-05", true, true);
            for (int i = 0; i < 3; i++)
                track_files.point(t, p(i, 1));
            track_files.close(t);
            final byte[] b = read(f);
            final byte[] z = Arrays.copyOf(b, b.length + 4096);
            Files.write(f.toPath(), z);
            assertTrue(track_files.repair_file(f, fmt));
            assertEquals(3, total(segs(fmt, read(f))));
            // a big file with no whole point in the last window: left alone, never a crash
            final byte[] big = new byte[track_writers.REPAIR_WINDOW + 10];
            Arrays.fill(big, (byte) 'x');
            Files.write(f.toPath(), big);
            assertFalse(track_files.repair_file(f, fmt));
            assertArrayEquals(big, read(f));
        }
        assertFalse(track_files.repair_file(new File(dir, "missing_track.gpx"), track_writers.GPX));
    }

    @Test
    public void only_the_newest_closed_file_of_each_format_is_repaired() throws Exception {
        final File old = new File(dir, "2026-12-07_00-00-00_track.gpx"), last = new File(dir, "2026-12-08_00-00-00_track.gpx");
        final File open = new File(dir, "2026-12-09_00-00-00_track.gpx");
        for (File f : new File[]{old, last, open})
            Files.write(f.toPath(), "<?xml version=\"1.0\"?>\n<gpx".getBytes(StandardCharsets.US_ASCII));
        assertEquals(1, track_files.repair_newest(dir, new java.util.HashSet<>(Arrays.asList(open.getName()))));
        assertEquals(0, total(segs(track_writers.GPX, read(last))));
        assertEquals("<?xml version=\"1.0\"?>\n<gpx", new String(read(old), StandardCharsets.US_ASCII));
        assertEquals("<?xml version=\"1.0\"?>\n<gpx", new String(read(open), StandardCharsets.US_ASCII));
        assertEquals(0, track_files.repair_newest(new File(dir, "nope"), new java.util.HashSet<>()));
    }

    @Test
    public void formats_from_the_connect_args() {
        final track_files.formats d = track_files.from_args(new HashMap<>());
        assertTrue(d.csv && d.raw && d.speed && d.accuracy);
        assertFalse(d.nmea || d.track[0] || d.track[1] || d.track[2]);
        assertEquals(2, track_files.count(d));
        final Map<String, Object> a = new HashMap<>();
        a.put("rec_csv", "false");
        a.put("rec_raw", false);
        a.put("rec_gpx", "TRUE");
        a.put("rec_geojson", 1); // not a switch value: the default
        a.put("rec_kml", "yes");
        a.put("rec_nmea", true);
        final track_files.formats f = track_files.from_args(a);
        assertFalse(f.csv || f.raw || f.track[1] || f.track[2]);
        assertTrue(f.track[0] && f.nmea);
        assertEquals("recording files: gpx nmea", track_files.for_log(f));
        a.put("rec_gpx", false);
        a.put("rec_nmea", false);
        assertEquals("recording files: none (nothing is recorded)", track_files.for_log(track_files.from_args(a)));
    }

    @Test
    public void names_and_roll_size_for_every_file() {
        for (String suf : track_rules.SUFFIXES)
            assertTrue(suf, track_rules.is_recorded_name("2026-12-08_00-52-05_2" + suf));
        for (String n : new String[]{"2026-12-08_00-52-05.gpx", "2026-12-08_00-52-05_track.gpx.tmp", "x_track.kml", "2026-12-08_00-52-05_receiver.txt"})
            assertFalse(n, track_rules.is_recorded_name(n));
        assertEquals("unchanged for two files", track_rules.roll_mb(50, 500), track_rules.roll_mb(50, 500, 2));
        assertEquals(50, track_rules.roll_mb(50, 500, 6)); // 6 x 50 fits
        assertEquals(41, track_rules.roll_mb(100, 500, 6)); // 6 x 41 = half the cap
        assertEquals(1, track_rules.roll_mb(0, 5, 6));
        assertEquals(100, track_rules.roll_mb(100, 0, 6));
    }

    // ---- the service: one recording, every combination of files ----

    File trace;
    PrintStream out0;
    ByteArrayOutputStream out;
    final List<String> seen = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_wp12", ".txt");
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
    }

    @After
    public void close_trace() throws Exception {
        System.setOut(out0);
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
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

    bluetooth_gnss_service svc(String... on) throws Exception {
        final bluetooth_gnss_service s = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        s.g_rfcomm_mgr = new test_rx_data.link();
        s.logfile_folder = dir;
        s.logfile_trace = trace;
        s.log_name_sdf = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US);
        s.m_log_bt_rx_log_uri = "";
        final Map<String, Object> a = new HashMap<>();
        for (String k : new String[]{"rec_csv", "rec_raw", "rec_gpx", "rec_geojson", "rec_kml", "rec_nmea"})
            a.put(k, Arrays.asList(on).contains(k));
        s.rec_args(a);
        return s;
    }

    static final String RMC = "$GPRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W*6A";
    static final String GGA = "$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47";

    static void rx(bluetooth_gnss_service s, String t) {
        final byte[] b = t.getBytes(StandardCharsets.US_ASCII);
        s.on_bt_rx(b, b.length);
    }

    static void fix(bluetooth_gnss_service s, long t) {
        s.rec_row(t, 48.1173, 11.5166667, 545.4, t, 0.9, 1.2, 3.0, 5.0, 8, 3.0, 84.4);
    }

    List<String> names(String suffix) {
        final List<String> l = new ArrayList<>();
        for (File f : dir.listFiles())
            if (f.getName().endsWith(suffix))
                l.add(f.getName());
        return l;
    }

    // segments over a lost link and a pause, in every file that is on
    void session(bluetooth_gnss_service s) throws Exception {
        assertTrue(s.rx_log_set(true));
        rx(s, RMC + "\r\n");
        fix(s, 1765155125000L);
        fix(s, 1765155126000L);
        s.rec_link_lost();
        s.rec_link_back();
        rx(s, "$GPRMC,12"); // half a sentence, then the new link's first bytes
        rx(s, GGA + "\r\n");
        fix(s, 1765155185000L);
        s.rec_pause(true);
        rx(s, RMC + "\r\n");
        fix(s, 1765155186000L);
        s.rec_pause(false);
        rx(s, RMC + "\r\n$GPXXX,bad*00\r\n");
        fix(s, 1765155187000L);
    }

    // WP14: the corrections data file is one of the set: named by its stamp (raw log off here),
    // counted for the roll size, listed and sized for the screen and the cap, closed with the rest
    @Test
    public void corrections_file_joins_the_set_with_the_raw_log_off() throws Exception {
        final bluetooth_gnss_service s = svc("rec_gpx");
        final Map<String, Object> a = new HashMap<>();
        a.put("rec_gpx", true);
        a.put("ntrip_rec", true);
        a.put("rec_csv", false); // default on when absent
        a.put("rec_raw", false);
        s.rec_args(a);
        assertEquals(2, s.rec_file_count());
        assertTrue(s.rx_log_set(true));
        final byte[] b = {(byte) 0xd3, 0, 1, 2, 3, 4};
        s.rtcm_rec(b);
        assertNull(s.logfile_rx);
        final String gpx = names("_track.gpx").get(0);
        final String rtcm = gpx.replace("_track.gpx", "_rtcm.bin");
        assertEquals(Arrays.asList(rtcm), names("_rtcm.bin"));
        assertTrue(s.rec_file_names().toString(), s.rec_file_names().contains(rtcm));
        assertEquals(s.rec_file_names().size(), s.rec_file_sizes().size());
        assertTrue(s.rec_file_sizes().contains((long) b.length));
        s.close_log_streams();
        assertNull(s.m_rtcm_fos);
        s.rtcm_rec(b); // no recording open: nothing more
        assertEquals(b.length, new File(dir, rtcm).length());
        s.close_log_files();
        assertFalse(s.rec_file_names().contains(rtcm));
        assertFalse(sinks(), sinks().contains("_rtcm.bin"));
        // switched off: one file type, no corrections file counted
        a.put("ntrip_rec", false);
        s.rec_args(a);
        assertEquals(1, s.rec_file_count());
    }

    @Test
    public void csv_off_and_gpx_on_records_gpx_only() throws Exception {
        final bluetooth_gnss_service s = svc("rec_gpx");
        session(s);
        assertNull(s.logfile_location);
        assertNull(s.logfile_rx);
        assertEquals(Arrays.asList(), names("_location.csv"));
        assertEquals(Arrays.asList(), names("_rx.txt"));
        assertEquals(1, names("_track.gpx").size());
        final File gpx = new File(dir, names("_track.gpx").get(0));
        assertEquals("segments: link back, resume", Arrays.asList(2, 1, 1), segs(track_writers.GPX, read(gpx)));
        final Map<String, Object> ev = new HashMap<>();
        s.put_log_files(ev);
        assertFalse(ev.containsKey("logfile_location"));
        assertFalse(ev.containsKey("logfile_rx"));
        assertEquals(Arrays.asList(gpx.getName()), ev.get("logfile_files"));
        assertEquals(Arrays.asList(gpx.length()), ev.get("logfile_files_n_bytes"));
        assertEquals(Arrays.asList(gpx.getName()), s.session_info().get("rec_files"));
        s.rx_log_set(false);
        assertEquals(4, total(segs(track_writers.GPX, read(gpx))));
    }

    @Test
    public void raw_off_and_csv_on_records_the_csv_only() throws Exception {
        final bluetooth_gnss_service s = svc("rec_csv");
        session(s);
        assertNull(s.logfile_rx);
        assertEquals(Arrays.asList(), names("_rx.txt"));
        final List<String> r = test_track_log.rows(s.logfile_location);
        assertEquals(4, r.size());
        assertEquals(Arrays.asList("1", "1", "2", "3"), Arrays.asList(test_track_log.seg(r.get(0)), test_track_log.seg(r.get(1)),
                test_track_log.seg(r.get(2)), test_track_log.seg(r.get(3))));
        assertEquals(1, dir.listFiles().length);
    }

    @Test
    public void every_file_off_records_nothing() throws Exception {
        final bluetooth_gnss_service s = svc();
        assertFalse("nothing to record", s.rx_log_set(true));
        rx(s, RMC + "\r\n");
        fix(s, 1765155125000L);
        assertEquals(0, dir.listFiles().length);
        assertFalse(s.rec_pause(true));
        assertEquals(Arrays.asList(), s.session_info().get("rec_files"));
        assertEquals(false, s.session_info().get("recording"));
        final Map<String, Object> ev = new HashMap<>();
        s.put_log_files(ev);
        assertFalse(ev.containsKey("logfile_files"));
        assertTrue(sinks().contains("recording: every file type is off - nothing is recorded"));
    }

    @Test
    public void record_takes_the_file_types_chosen_now_only_when_no_recording_is_open() throws Exception {
        final bluetooth_gnss_service s = svc("rec_csv");
        final Map<String, Object> none = new HashMap<>();
        for (String k : new String[]{"rec_csv", "rec_raw", "rec_gpx", "rec_geojson", "rec_kml", "rec_nmea"})
            none.put(k, false);
        assertFalse("every type off now", s.rx_log_set(true, none));
        assertEquals(0, dir.listFiles().length);
        final Map<String, Object> gpx = new HashMap<>(none);
        gpx.put("rec_gpx", true);
        assertTrue(s.rx_log_set(true, gpx));
        assertEquals(1, s.rec_file_names().size());
        assertTrue(s.rec_file_names().get(0).endsWith("_track.gpx"));
        // a second Record while one is open changes nothing
        final Map<String, Object> csv = new HashMap<>(none);
        csv.put("rec_csv", true);
        assertTrue(s.rx_log_set(true, csv));
        assertEquals(1, s.rec_file_names().size());
        assertNull(s.logfile_location);
        // a missing map keeps the session's choice
        s.rx_log_set(false);
        assertTrue(s.rx_log_set(true, null));
        assertTrue(s.rec_file_names().get(0).endsWith("_track.gpx"));
        s.rx_log_set(false);
    }

    @Test
    public void every_file_on_keeps_one_set_with_the_same_segments() throws Exception {
        final bluetooth_gnss_service s = svc("rec_csv", "rec_raw", "rec_gpx", "rec_geojson", "rec_kml", "rec_nmea");
        session(s);
        assertEquals(6, s.rec_file_names().size());
        final String stamp = s.logfile_location.getName().replace("_location.csv", "");
        for (String suf : track_rules.SUFFIXES)
            if (!suf.equals(track_rules.RTCM_SUFFIX)) // opened at the first corrections bytes only (WP14)
                assertTrue(suf, new File(dir, stamp + suf).isFile());
        for (int fmt : FMTS)
            assertEquals(track_writers.LABEL[fmt], Arrays.asList(2, 1, 1), segs(fmt, read(new File(dir, stamp + track_writers.SUFFIX[fmt]))));
        final String nmea = new String(read(new File(dir, stamp + track_files.NMEA_SUFFIX)), StandardCharsets.US_ASCII);
        // whole valid sentences only, the markers between them; the half sentence and the bad one are not there
        assertTrue(nmea, nmea.matches("\\$GPRMC[^\r]*\r\n\r\n# Bluetooth GNSS: link lost \\S+Z\r\n\r\n# Bluetooth GNSS: link back \\S+Z\r\n"
                + "\\$GPGGA[^\r]*\r\n\r\n# Bluetooth GNSS: recording paused \\S+Z\r\n\r\n# Bluetooth GNSS: recording resumed \\S+Z\r\n\\$GPRMC[^\r]*\r\n"));
        // the screen lists each file, the trace none of them
        final Map<String, Object> ev = new HashMap<>();
        s.put_log_files(ev);
        assertEquals(6, ((List<?>) ev.get("logfile_files")).size());
        s.rx_log_set(false);
        final String all = sinks();
        assertTrue(all, all.contains("recording files: csv raw gpx geojson kml nmea"));
        for (String v : new String[]{stamp, "48.1173", "11.5166", "4807", "_track", ".nmea", ".geojson"})
            assertFalse(v + " in a log", trace_leak.holds(all, v));
    }

    @Test
    public void a_roll_and_the_space_cap_take_every_file_of_the_recording() throws Exception {
        final bluetooth_gnss_service s = svc("rec_gpx", "rec_nmea");
        final File old = new File(dir, "2025-01-01_00-00-00_track.kml");
        Files.write(old.toPath(), new byte[1_500_000]);
        assertTrue(old.setLastModified(1_000_000L));
        final Map<String, Object> a = new HashMap<>();
        a.put("rec_gpx", true);
        a.put("rec_nmea", true);
        a.put("rec_csv", false);
        a.put("rec_raw", false);
        a.put(track_rules.ARG_MAX_FILE_MB, 1);
        a.put(track_rules.ARG_SPACE_MB, 3);
        s.rec_args(a);
        assertTrue(s.rx_log_set(true));
        final String first = s.rec_file_names().get(0);
        final StringBuilder b = new StringBuilder();
        for (int i = 0; i < 2000; i++)
            b.append(GGA).append("\r\n");
        for (int i = 0; i < 25; i++)
            rx(s, b.toString()); // ~3.4 MB of NMEA
        assertTrue("rolled over", names("_receiver.nmea").size() >= 2);
        assertEquals("the GPX rolls with it", names("_receiver.nmea").size(), names("_track.gpx").size());
        assertFalse(first.equals(s.rec_file_names().get(0)));
        assertFalse("the oldest recording went first", old.exists());
        for (String n : names("_track.gpx"))
            assertEquals(0, total(segs(track_writers.GPX, read(new File(dir, n))))); // whole, empty documents
        long total = 0;
        for (File f : dir.listFiles())
            total += f.length();
        assertTrue("recordings " + total, total <= 3_000_000 + 200_000);
    }

    @Test
    public void a_new_recording_closes_the_torn_end_of_the_last_one() throws Exception {
        final bluetooth_gnss_service s = svc("rec_geojson");
        assertTrue(s.rx_log_set(true));
        fix(s, 1765155125000L);
        fix(s, 1765155126000L);
        final File f = new File(dir, s.rec_file_names().get(0));
        s.rx_log_set(false);
        final byte[] b = read(f);
        Files.write(f.toPath(), Arrays.copyOf(b, b.length - 7)); // the tablet died mid-write
        assertTrue(s.rx_log_set(true));
        assertEquals(Arrays.asList(2), segs(track_writers.GEOJSON, read(f)));
        assertTrue(sinks().contains("recording: closed the torn end of 1 earlier track files"));
    }
}
