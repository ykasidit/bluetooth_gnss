package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.content.Context;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Review round R24, reviewer B: the road trip through the real service (its auto-reconnect loop,
 * connect thread, recording, watch step and alarm tick; the Rust parser over JNI), experimental
 * features off in spirit: a plain NMEA receiver, no corrections. The link is a fake that the car's
 * receiver switch drives.
 */
public class test_review_r24b {

    static final long S = 1_000_000_000L;

    // a receiver link: connects while the receiver is switched on, refused while it is off
    static final class car_link implements gnss_link {
        final rfcomm_conn_callbacks cb;
        final boolean on;
        volatile boolean up, closed;

        car_link(rfcomm_conn_callbacks cb, boolean on) {
            this.cb = cb;
            this.on = on;
        }

        @Override
        public void connect() throws Exception {
            if (!on)
                throw new IOException("read failed, socket might closed or timeout, read ret: -1");
            up = true;
            cb.on_rfcomm_connected();
        }

        // as a manager's watcher: its read failed, it closed itself, then told the service
        void lost() {
            closed = true;
            cb.on_rfcomm_disconnected();
        }

        @Override
        public boolean is_connected() {
            return up && !closed;
        }

        @Override
        public boolean is_conn_state_watcher_alive() {
            return is_connected();
        }

        @Override
        public void add_send_buffer(byte[] buffer) {
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    public static class svc_car extends test_review_ux7.svc7 {
        public List<car_link> links;
        public volatile boolean receiver_on;

        @Override
        gnss_link stream_link(String source, Map<String, Object> args, Context ctx) {
            final car_link l = new car_link(this, receiver_on);
            links.add(l);
            return l;
        }
    }

    File dir, trace;
    PrintStream out0;
    volatile Thread pump;
    final List<String> lines = Collections.synchronizedList(new ArrayList<>());

    @Before
    public void open() throws Exception {
        assumeTrue("host librust_lib_bluetooth_gnss.so (cargo build --release in rust/)", test_longrun.native_loaded());
        dir = Files.createTempDirectory("r24b").toFile();
        trace = new File(dir, "app_trace.txt");
        out0 = System.out;
        System.setOut(new PrintStream(new ByteArrayOutputStream(), true, "UTF-8"));
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        app_trace.told_reset();
        NativeParser.reset();
    }

    @After
    public void close() throws Exception {
        final Thread t = pump;
        pump = null;
        if (t != null)
            t.join(3000);
        System.setOut(out0);
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        final File[] fs = dir.listFiles();
        if (fs != null)
            for (File f : fs)
                f.delete();
        dir.delete();
    }

    svc_car svc() throws Exception {
        final svc_car svc = (svc_car) test_review_ux8.svc(svc_car.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.appop = test_review_ux7.svc7.APPOP_ALLOWED;
        svc.links = Collections.synchronizedList(new ArrayList<>());
        svc.receiver_on = true;
        svc.logfile_folder = dir;
        svc.logfile_trace = trace;
        svc.log_name_sdf = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US);
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        test_review_ux3.set(svc, "m_reconnect_ms_test", 50L);
        test_review_ux3.set(svc, "m_created_ns", System.nanoTime());
        test_review_ux3.set(svc, "m_device_cep", 5.0);
        test_review_ux3.set(svc, "providers_to_mock", new String[]{bluetooth_gnss_service.FUSED_PROVIDER, bluetooth_gnss_service.GPS_PROVIDER, bluetooth_gnss_service.NETWORK_PROVIDER});
        test_review_ux3.set(svc, "registered_test_providers", new java.util.HashSet<String>());
        return svc;
    }

    static HashMap<String, Object> args() {
        final HashMap<String, Object> a = test_review_ux9.tcp_args(1, true);
        a.put(bluetooth_gnss_service.BT_ARG_LOG_BT_RX_URI, "x");
        a.put(track_writers.ARG[0], true);
        a.put(track_files.ARG_NMEA, true);
        a.put("alarm_link", true);
        return a;
    }

    // the main thread: runs what the service posts, in order
    void start_pump() {
        final Thread t = new Thread(() -> {
            while (pump == Thread.currentThread()) {
                Runnable r = null;
                synchronized (test_review_ux5.posted) {
                    if (!test_review_ux5.posted.isEmpty())
                        r = test_review_ux5.posted.remove(0);
                }
                try {
                    if (r != null)
                        r.run();
                    else
                        Thread.sleep(2);
                } catch (Throwable tr) {
                    // a posted runnable that needs a phone
                }
            }
        }, "r24b_main");
        pump = t;
        t.start();
    }

    void listen() {
        Log.logObserver = (d, level, tag, msg) -> lines.add(msg.trim());
    }

    // ---- the clocks: the service's stored times and the watch / alarm state move back together ----

    static void warp_longs(Object o, long ns, String... skip) throws Exception {
        for (Field f : o.getClass().getDeclaredFields()) {
            if (f.getType() != long.class || java.lang.reflect.Modifier.isStatic(f.getModifiers()))
                continue;
            if (java.util.Arrays.asList(skip).contains(f.getName()))
                continue;
            f.setAccessible(true);
            final long v = f.getLong(o);
            if (v != 0)
                f.setLong(o, v - ns);
        }
    }

    final class clock {
        final svc_car svc;
        final app_trace.watch w = new app_trace.watch(System.nanoTime());
        final alarm_shell.loop alarms = new alarm_shell.loop();

        clock(svc_car svc) {
            this.svc = svc;
        }

        // `secs` pass: every stored time is that much older, then the watch loop's steps run once a second
        void pass(int secs) throws Exception {
            for (int i = 0; i < secs; i++) {
                test_trace_volume.warp(svc, S);
                test_review_ux3.set(svc, "m_alarm_pos_ns", svc.m_alarm_pos_ns == 0 ? 0 : svc.m_alarm_pos_ns - S);
                warp_longs(w, S, "junk_bytes", "ubx_frames", "refused", "events_dropped", "stalls");
                final Field st = alarm_shell.loop.class.getDeclaredField("st");
                st.setAccessible(true);
                final alarm_rules.state as = (alarm_rules.state) st.get(alarms);
                warp_longs(as, S);
                final Field a = alarm_rules.state.class.getDeclaredField("a");
                a.setAccessible(true);
                for (Object one : (Object[]) a.get(as))
                    warp_longs(one, S, "flaps", "ep_count");
                tick();
            }
        }

        void tick() {
            final long now = System.nanoTime();
            svc.link_steady(now);
            svc.watch_trace(w, now);
            alarm_shell.tick(svc, alarms, now);
        }
    }

    // ---- NMEA: a car driving north at 20 m/s from Munich ----

    static String epoch(long t_ms, long t0_ms) {
        final ZonedDateTime z = Instant.ofEpochMilli(t_ms).atZone(ZoneOffset.UTC);
        final String hms = String.format(Locale.ROOT, "%02d%02d%02d.00", z.getHour(), z.getMinute(), z.getSecond());
        final String date = String.format(Locale.ROOT, "%02d%02d%02d", z.getDayOfMonth(), z.getMonthValue(), z.getYear() % 100);
        final double lat = 48.0 + (t_ms - t0_ms) / 1000.0 * 20.0 / 111_320.0;
        final String la = longrun_sim.dm(lat, true), lo = longrun_sim.dm(11.5, false);
        return longrun_sim.ck("GPGGA," + hms + "," + la + "," + lo + ",1,08,0.9,545.4,M,46.9,M,,")
                + longrun_sim.ck("GPGSA,A,3,01,02,03,04,05,06,07,08,,,,,1.5,0.9,1.2")
                + longrun_sim.ck("GPRMC," + hms + ",A," + la + "," + lo + ",38.88,0.00," + date + ",,,A");
    }

    static void feed(bluetooth_gnss_service svc, String s) throws Exception {
        final byte[] b = s.getBytes(StandardCharsets.US_ASCII);
        rfcomm_conn_mgr.deliver_rx(b, b.length, 0, svc, NativeParser::feed_bytes);
    }

    static String read(File f) throws Exception {
        return f == null ? "" : new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    File file(String suffix) {
        final File[] fs = dir.listFiles((d, n) -> n.endsWith(suffix));
        assertEquals("files ending " + suffix, 1, fs == null ? 0 : fs.length);
        return fs[0];
    }

    // rows of a location CSV per segment number
    static HashMap<String, Integer> segments(File csv) throws Exception {
        final HashMap<String, Integer> m = new HashMap<>();
        final String[] rows = read(csv).split("\n");
        for (int i = 1; i < rows.length; i++) {
            if (rows[i].isEmpty())
                continue;
            final String seg = rows[i].substring(rows[i].lastIndexOf(',') + 1).trim();
            m.merge(seg, 1, Integer::sum);
        }
        return m;
    }

    static int count(String s, String what) {
        int n = 0;
        for (int i = s.indexOf(what); i >= 0; i = s.indexOf(what, i + 1))
            n++;
        return n;
    }

    boolean traced(String what) {
        synchronized (lines) {
            for (String l : lines)
                if (l.contains(what))
                    return true;
        }
        return false;
    }

    // every sentence line of the NMEA file is whole: "$...*hh" with its checksum
    static void assert_nmea_whole(File f) throws Exception {
        for (String l : read(f).split("\n")) {
            l = l.trim();
            if (l.isEmpty() || l.startsWith("#"))
                continue;
            final int star = l.lastIndexOf('*');
            assertTrue("a whole sentence: " + l, l.startsWith("$") && star == l.length() - 3);
            int x = 0;
            for (int i = 1; i < star; i++)
                x ^= l.charAt(i);
            assertEquals("checksum of " + l, String.format("%02X", x), l.substring(star + 1));
        }
    }

    void dump(String name, svc_car svc) throws Exception {
        final String out = System.getenv("R24B_DUMP");
        if (out == null)
            return;
        final StringBuilder sb = new StringBuilder();
        sb.append("==== trace\n");
        synchronized (lines) {
            for (String l : lines)
                sb.append(l).append('\n');
        }
        sb.append("==== notes\n");
        synchronized (svc.notes) {
            for (String l : svc.notes)
                sb.append(l).append('\n');
        }
        final File[] fs = dir.listFiles();
        if (fs != null)
            for (File f : fs)
                sb.append("==== ").append(f.getName()).append('\n').append(read(f)).append('\n');
        Files.write(new File(out, name + ".txt").toPath(), sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    // Scenario 1: the receiver is switched off in the car and on again 10 minutes later.
    @Test
    public void receiver_off_for_ten_minutes_and_on_again() throws Exception {
        final svc_car svc = svc();
        final clock ck = new clock(svc);
        listen();
        start_pump();
        test_review_ux9.start(svc, args(), 1);
        listen(); // start() clears the observer
        try {
            assertTrue("the first link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            final long t0 = System.currentTimeMillis() / 1000 * 1000;
            long t = t0;
            for (int i = 0; i < 120; i++, t += 1000) {
                feed(svc, epoch(t, t0));
                ck.pass(1);
            }
            // switched off: nothing for 20 s (the link's supervision timeout), then the link is lost
            svc.receiver_on = false;
            ck.pass(20);
            t += 20_000;
            final int tries0 = svc.links.size();
            svc.links.get(svc.links.size() - 1).lost();
            // 10 minutes of failed tries, one each 15 s
            for (int i = 0; i < 40; i++) {
                final int n = svc.links.size();
                assertTrue("retry " + i, test_review_ux9.wait_until(() -> svc.links.size() > n, 5000));
                ck.pass(15);
                t += 15_000;
            }
            assertTrue(svc.links.size() - tries0 >= 40);
            svc.receiver_on = true;
            assertTrue("the link is back", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            for (int i = 0; i < 90; i++, t += 1000) {
                feed(svc, epoch(t, t0));
                ck.pass(1);
            }
            Thread.sleep(100);
            dump("s1", svc);
            // one recording: the rows before the loss are segment 1, after it segment 2
            final HashMap<String, Integer> seg = segments(file("_location.csv"));
            assertEquals("segments " + seg, 2, seg.size());
            assertEquals(120, (int) seg.get("1"));
            assertEquals(90, (int) seg.get("2"));
            assertEquals(2, count(read(file("_track.gpx")), "<trkseg>"));
            final String nmea = read(file("_receiver.nmea"));
            assertEquals(1, count(nmea, "# Bluetooth GNSS: link lost"));
            assertEquals(1, count(nmea, "# Bluetooth GNSS: link back"));
            assert_nmea_whole(file("_receiver.nmea"));
            assertTrue(traced("alarm: Receiver link lost - started"));
            assertTrue(traced("alarm: Receiver link back after 6"));
            // 40 failed tries are a few lines, not a block each
            int n_lines;
            synchronized (lines) {
                n_lines = lines.size();
            }
            assertTrue("trace lines of the whole drive: " + n_lines, n_lines < 200);
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    static boolean link_alarm_shown(svc_car svc) {
        for (Object o : (List<?>) alarm_shell.status(svc).get("active"))
            if ("link".equals(((Map<?, ?>) o).get("id")))
                return true;
        return false;
    }

    // ---- R24-B1 ----
    // alarm_shell.java inputs(): ended_by_loss = m_link_lost && !live && up == 0, with
    // bluetooth_gnss_service.java connect_session / connect (m_link_lost = false at every
    // auto-reconnect try) and reconnect_gave_up (the loop ends: the session is no longer live).
    // The receiver stays off and "Stop trying after" is set: when the app gives up, the session
    // is not live and m_link_lost was reset by the first retry, so the link alarm's condition
    // ends and the alarm is ended as "Receiver link back after N s" (trace line, "Alarm cleared"
    // notification, the alarm row gone from the idle screen) at the moment the app stopped
    // trying. Without auto-reconnect the same loss keeps the alarm until the person acts.
    @Test
    public void the_link_alarm_is_not_cleared_as_link_back_when_auto_reconnect_gives_up() throws Exception {
        final svc_car svc = svc();
        final clock ck = new clock(svc);
        start_pump();
        final HashMap<String, Object> a = args();
        a.put(connect_reach.ARG_RECONNECT_MAX, 3);
        test_review_ux9.start(svc, a, 1);
        listen();
        try {
            assertTrue("the first link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            final long t0 = System.currentTimeMillis() / 1000 * 1000;
            long t = t0;
            for (int i = 0; i < 70; i++, t += 1000) {
                feed(svc, epoch(t, t0));
                ck.pass(1);
            }
            svc.receiver_on = false;
            svc.links.get(svc.links.size() - 1).lost();
            ck.pass(2);
            assertTrue("premise: the alarm is shown while the app retries", link_alarm_shown(svc));
            assertTrue("premise: the app gave up after its tries: " + svc.notes,
                    test_review_ux9.wait_until(() -> svc.notes.toString().contains("Not connected"), 10_000));
            assertFalse("premise: no session any more", svc.session_live());
            ck.pass(5);
            final String all;
            synchronized (lines) {
                all = String.join("\n", lines);
            }
            assertFalse("the receiver never came back and the trace says: " + all.substring(all.indexOf("alarm:")),
                    all.contains("Receiver link back"));
            assertTrue("the link alarm is still shown after the app gave up", link_alarm_shown(svc));
            // negative: the person's own Disconnect after it ends the alarm quietly, as before
            svc.alarm_user_stop();
            svc.stop_auto_reconnect_thread();
            svc.close();
            ck.pass(1);
            assertFalse(link_alarm_shown(svc));
            synchronized (lines) {
                assertFalse(String.join("\n", lines).contains("Receiver link back"));
            }
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    // Scenario 3: half a sentence when the link drops; after the reconnect a junk burst, the rest
    // of some sentence, then valid NMEA.
    @Test
    public void half_a_sentence_across_the_link_boundary_then_junk() throws Exception {
        final svc_car svc = svc();
        final clock ck = new clock(svc);
        start_pump();
        test_review_ux9.start(svc, args(), 1);
        listen();
        try {
            assertTrue("the first link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            final long t0 = System.currentTimeMillis() / 1000 * 1000;
            long t = t0;
            for (int i = 0; i < 70; i++, t += 1000) {
                feed(svc, epoch(t, t0));
                ck.pass(1);
            }
            final String cut = epoch(t, t0);
            feed(svc, cut.substring(0, 40)); // "$GPGGA,hhmmss.00,4800.xxxxxx,N,01130.000"
            svc.receiver_on = false;
            svc.links.get(svc.links.size() - 1).lost();
            final int n = svc.links.size();
            assertTrue(test_review_ux9.wait_until(() -> svc.links.size() > n + 1, 5000));
            ck.pass(30);
            t += 31_000;
            svc.receiver_on = true;
            assertTrue("the link is back", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            final StringBuilder junk = new StringBuilder();
            for (int i = 0; i < 300; i++)
                junk.append((char) (0x80 + i % 100)).append((char) (i % 31)).append('$').append('*');
            final byte[] jb = junk.toString().getBytes(StandardCharsets.ISO_8859_1);
            rfcomm_conn_mgr.deliver_rx(jb, jb.length, 0, svc, NativeParser::feed_bytes);
            final String first = epoch(t, t0);
            feed(svc, first.substring(40)); // the tail of a GGA, then GSA and RMC whole
            t += 1000;
            for (int i = 0; i < 70; i++, t += 1000) {
                feed(svc, epoch(t, t0));
                ck.pass(1);
            }
            Thread.sleep(100);
            dump("s3", svc);
            // the cut sentence is joined to nothing; the first whole RMC after the link is a row
            assert_nmea_whole(file("_receiver.nmea"));
            final HashMap<String, Integer> seg = segments(file("_location.csv"));
            assertEquals("segments " + seg, 2, seg.size());
            assertEquals(70, (int) seg.get("1"));
            assertEquals(71, (int) seg.get("2"));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    // Scenario 4: the person's Disconnect while auto-reconnect waits, then Connect at once.
    @Test
    public void disconnect_while_auto_reconnect_waits_then_connect_at_once() throws Exception {
        final svc_car svc = svc();
        final clock ck = new clock(svc);
        start_pump();
        test_review_ux9.start(svc, args(), 1);
        listen();
        try {
            assertTrue("the first link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            final long t0 = System.currentTimeMillis() / 1000 * 1000;
            long t = t0;
            for (int i = 0; i < 70; i++, t += 1000) {
                feed(svc, epoch(t, t0));
                ck.pass(1);
            }
            svc.receiver_on = false;
            svc.links.get(svc.links.size() - 1).lost();
            for (int i = 0; i < 4; i++) {
                final int n = svc.links.size();
                assertTrue(test_review_ux9.wait_until(() -> svc.links.size() > n, 5000));
                ck.pass(15);
                t += 15_000;
            }
            lines.add("---- DISCONNECT");
            svc.notes.add("---- DISCONNECT");
            // MainActivity "disconnect"
            bluetooth_gnss_service.user_stop();
            svc.alarm_user_stop();
            svc.stop_auto_reconnect_thread();
            svc.close();
            ck.tick();
            lines.add("---- CONNECT");
            svc.notes.add("---- CONNECT");
            svc.receiver_on = true;
            final HashMap<String, Object> a = args();
            bluetooth_gnss_service.start_mark(a);
            Thread.sleep(1100); // a new second: the new recording's own stamp
            test_review_ux9.start(svc, a, 2);
            listen();
            assertTrue("the new session's link is up", test_review_ux9.wait_until(() -> svc.is_bt_connected(), 5000));
            ck.tick();
            t += 3000;
            for (int i = 0; i < 70; i++, t += 1000) {
                feed(svc, epoch(t, t0));
                ck.pass(1);
            }
            Thread.sleep(100);
            dump("s4", svc);
            assertTrue(traced("alarm: all cleared, stopped by the person"));
            assertFalse("no link came back", traced("Receiver link back"));
            // the Disconnect closed the kept recording; the new session has its own
            final File[] csv = dir.listFiles((d, f) -> f.endsWith("_location.csv"));
            assertEquals(2, csv == null ? 0 : csv.length);
            for (File f : csv) {
                final HashMap<String, Integer> seg = segments(f);
                assertEquals(f.getName() + " " + seg, 1, seg.size());
                assertEquals(70, (int) seg.get("1"));
            }
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }
}
