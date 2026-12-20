package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGattCallback;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

// Log-spam round (L23, Dec 2026): what test_trace_volume measured as the biggest writers of
// app_trace.txt, each driven through the real code. Every test FAILED on 492fca6.
//   J1  a receiver link that keeps dropping (up 20-90 s, lost, back 15 s later): ~19 lines and
//       a full stack per drop, because a link that held a minute ended the failure
//   J2  the NTRIP watcher's "done" line, written after on_target_tcp_disconnected() lifted the
//       quiet switch: one per quiet retry
//   J3  a fix at the edge (indoors): the flap count restarted at every settle, 3-4 lines a minute
//   J4  per-event / per-poll failures written with their full stack every time
//   J5  BLE GATT callbacks on a binder thread ignored the link's quiet switch (known since L7)
public class test_log_spam {

    static final long S = 1_000_000_000L;
    File trace;
    final List<AutoCloseable> to_close = new ArrayList<>();
    final List<bluetooth_gnss_service> to_stop = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_spam", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void close_trace() throws Exception {
        for (bluetooth_gnss_service s : to_stop) {
            try {
                final Thread ct = s.m_connect_thread;
                final Thread nt = s.m_ntrip_connecting_thread;
                s.close();
                if (ct != null)
                    ct.join(5000);
                if (nt != null)
                    nt.join(5000);
            } catch (Throwable ignored) {
            }
        }
        for (AutoCloseable c : to_close) {
            try {
                c.close();
            } catch (Throwable ignored) {
            }
        }
        Thread.sleep(100);
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        bluetooth_gnss_service.g_last_end_reason = "";
        bluetooth_gnss_service.g_last_end_ts = 0;
        trace.delete();
    }

    String text() throws Exception {
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    // trace records (a record starts with its date; stack lines belong to it)
    static int records(String s) {
        int n = 0;
        for (String l : s.split("\n"))
            if (l.matches("^\\d{4}-\\d\\d-\\d\\d .*"))
                n++;
        return n;
    }

    test_review_log7.svc_l7 svc() throws Exception {
        final test_review_log7.svc_l7 s = test_review_log7.svc();
        test_review_ux3.set(s, "m_created_ns", System.nanoTime());
        to_stop.add(s);
        return s;
    }

    interface cond {
        boolean ok() throws Exception;
    }

    static boolean wait_until(cond c, long ms) throws Exception {
        final long t0 = System.currentTimeMillis();
        while (!c.ok()) {
            if (System.currentTimeMillis() - t0 > ms)
                return false;
            Thread.sleep(2);
        }
        return true;
    }

    // one link: the auto-reconnect pass connects, the link holds `held_s` (the service's clocks
    // moved back, the watch loop's link_steady() called as its 1 s tick would), the receiver drops it
    void cycle(test_review_log7.svc_l7 svc, test_trace_volume.holder rx, HashMap<String, Object> args, long held_s) throws Exception {
        test_trace_volume.loop_pass_lines(svc);
        svc.connect(args);
        assertTrue("premise: the link came up", wait_until(() -> svc.is_bt_connected() && svc.m_link_up_ns != 0, 5000));
        Thread.sleep(50);
        svc.m_link_up_ns -= held_s * S;
        svc.m_link_came_ns -= held_s * S;
        svc.link_steady(System.nanoTime());
        final Thread ct = svc.m_connect_thread;
        rx.drop_clients();
        assertTrue("premise: the link went down", wait_until(() -> !svc.is_bt_connected() && (ct == null || !ct.isAlive()), 5000));
        Thread.sleep(60); // the threads' last lines
    }

    // L23-J1  bluetooth_gnss_service.java link_steady() (a link that held a minute cleared
    // m_link_last_fail, lifted the switch and reset LINK_DROP_KEY) with the connect thread's catch
    // (a link that held over a minute was "the first drop" again: full stack, loud reconnect).
    // A receiver at the edge of range that holds 20-90 s and drops: half the links held over a
    // minute, so the trace got the whole story, ~19 lines and 1.6 KB, for most drops (2 MB/day).
    @Test
    public void l23_j1_a_link_that_keeps_dropping_after_a_minute_is_counted_not_retold() throws Exception {
        final test_review_log7.svc_l7 svc = svc();
        final test_trace_volume.holder rx = new test_trace_volume.holder();
        to_close.add(rx);
        final HashMap<String, Object> args = test_review_log7.tcp_args(rx.port());
        svc.m_link_last_fail = null; // the person's start
        cycle(svc, rx, args, 75);
        final String first = text();
        assertTrue("the first drop of the session is told in full: [" + first + "]",
                first.contains("close()0") && first.contains("start_connecting_thread exception") && first.contains("onStartCommand got bdaddr"));
        cycle(svc, rx, args, 40);
        final int mark = text().length();
        final int cycles = 6;
        for (int i = 0; i < cycles; i++)
            cycle(svc, rx, args, i % 2 == 0 ? 75 : 30);
        final String later = text().substring(mark);
        final int n = records(later);
        assertTrue(cycles + " more drops of one flapping episode (links held 30-75 s, back after a pass) wrote " + n
                + " records (" + n / cycles + " per drop); a count is the most it should be: [" + later.trim().replace("\n", " | ") + "]",
                n <= 2);
        assertTrue("the episode is the failure the retries carry", bluetooth_gnss_service.LINK_DROP_KEY.equals(svc.m_link_last_fail));
    }

    // The same episode ends once a link holds LINK_EPISODE_NS: one line with the counts, then
    // the next drop is told in full again (and its reconnect).
    @Test
    public void l23_j1b_a_link_that_holds_ten_minutes_ends_the_episode_with_its_counts() throws Exception {
        final test_review_log7.svc_l7 svc = svc();
        final test_trace_volume.holder rx = new test_trace_volume.holder();
        to_close.add(rx);
        final HashMap<String, Object> args = test_review_log7.tcp_args(rx.port());
        svc.m_link_last_fail = null;
        for (int i = 0; i < 4; i++)
            cycle(svc, rx, args, 70);
        test_trace_volume.loop_pass_lines(svc);
        svc.connect(args);
        assertTrue(wait_until(() -> svc.is_bt_connected() && svc.m_link_up_ns != 0, 5000));
        svc.m_link_up_ns -= 9 * 60 * S;
        svc.m_link_came_ns -= 9 * 60 * S;
        final int m0 = text().length();
        svc.link_steady(System.nanoTime());
        assertFalse("9 min is still the episode: " + text().substring(m0), text().substring(m0).contains("link: up for"));
        svc.m_link_up_ns -= 2 * 60 * S;
        svc.m_link_came_ns -= 2 * 60 * S;
        svc.link_steady(System.nanoTime());
        final String end = text().substring(m0);
        assertTrue("the episode's end, with its counts: [" + end + "]", end.contains("link: up for 10 min after failing with: "
                + bluetooth_gnss_service.LINK_DROP_KEY + " (4 drops"));
        final Thread ct = svc.m_connect_thread;
        final int m1 = text().length();
        rx.drop_clients();
        assertTrue(wait_until(() -> !svc.is_bt_connected() && (ct == null || !ct.isAlive()), 5000));
        Thread.sleep(60);
        test_trace_volume.loop_pass_lines(svc);
        svc.connect(args);
        assertTrue(wait_until(svc::is_bt_connected, 5000));
        Thread.sleep(60);
        final String next = text().substring(m1);
        assertTrue("a drop after the episode ended is told in full, and so is its reconnect: [" + next + "]",
                next.contains("start_connecting_thread exception") && next.contains("onStartCommand got bdaddr"));
    }

    // L23-J1c  app_trace.watch_step's "link: ended | parser: ..." is the one line a dropped link
    // still writes in an episode: it says how long the link held.
    @Test
    public void l23_j1c_the_end_line_says_how_long_the_link_held() {
        final long t0 = 1_000_000L * S;
        final app_trace.watch w = new app_trace.watch(t0);
        app_trace.watch_step(w, t0 + S, t0, t0 + S, null, null);
        app_trace.watch_step(w, t0 + 73 * S, t0, t0 + 73 * S, null, null);
        final List<String> out = app_trace.watch_step(w, t0 + 74 * S, 0, t0 + 73 * S, null, null);
        String ended = null;
        for (String l : out)
            if (l.startsWith("link: ended | parser: "))
                ended = l;
        assertNotNull("the end line: " + out, ended);
        assertTrue("it names the time the link held: " + ended, ended.endsWith("| up 74 s"));
    }

    // L23-J2  ntrip_conn_mgr's watcher: "ntrip m_conn_state_watcher N done" came after
    // m_cb.on_target_tcp_disconnected(), which lifts the quiet switch of a retry on that thread.
    // A caster that accepts and drops at once (wrong account logged in twice, a caster limit):
    // one such line per retry, every 10 s, for as long as it lasts.
    @Test
    public void l23_j2_a_quiet_ntrip_retry_writes_no_watcher_line() throws Exception {
        assumeTrue(test_longrun.native_loaded());
        final test_review_log15.receiver rx = new test_review_log15.receiver(test_review_log15::fix_epoch, 200);
        to_close.add(rx);
        final test_review_log16.caster ca = new test_review_log16.caster();
        ca.mode = "ok";
        to_close.add(ca);
        final test_review_log7.svc_l7 svc = svc();
        test_review_ux3.set(svc, "m_auto_reconnect", false);
        test_review_ux3.set(svc, "m_disable_ntrip", false);
        test_review_ux3.set(svc, "m_send_gga_to_ntrip", true);
        svc.connect(test_review_log16.ntrip_args(rx.ss.getLocalPort(), "localhost", ca.ss.getLocalPort()));
        test_review_ux3.set(svc, "m_all_ntrip_params_specified", true);
        int mark = 0;
        final int tries = 5, from = 2;
        for (int i = 0; i < tries; i++) {
            final int before = ca.accepted.get();
            assertTrue("premise: try " + (i + 1) + " reached the caster", wait_until(() -> ca.accepted.get() > before && svc.is_ntrip_connected(), 15000));
            Thread.sleep(300);
            ca.drop_clients();
            assertTrue("premise: the stream ended", wait_until(() -> !svc.is_ntrip_connected() && !svc.is_trying_ntrip_connect(), 10000));
            Thread.sleep(200);
            if (i + 1 == from)
                mark = text().length();
            svc.last_ntrip_connect_retry = 0; // the 10 s between tries
        }
        final String later = text().substring(mark);
        assertTrue("premise: the retries are the counted ones: " + text(), text().contains("within a minute of accepting it"));
        assertEquals((tries - from) + " quiet retries of a caster that drops each stream at once: [" + later.trim().replace("\n", " | ") + "]",
                0, test_review_log4.count(later, "m_conn_state_watcher"));
    }

    // moves the fix-state clocks back: `secs` pass
    static void advance(bluetooth_gnss_service svc, long secs) throws Exception {
        for (String f : new String[] {"m_fix_state_ns", "m_fix_flap_ns"}) {
            final Field fl;
            try {
                fl = bluetooth_gnss_service.class.getDeclaredField(f);
            } catch (NoSuchFieldException e) {
                continue;
            }
            fl.setAccessible(true);
            final long v = fl.getLong(svc);
            if (v != 0)
                fl.setLong(svc, v - secs * S);
        }
    }

    // L23-J3  note_fix_state: the flap count restarted at every settle (a state held 30 s), so a
    // receiver indoors wrote "position: X", the ~190 B "comes and goes ... counted from here;
    // now: ..." line and the settle line for every minute or two: 111 KB in 8 h, "again (10)" 50 times.
    // The service's own method in the order on_read_object calls it; the clocks are moved.
    @Test
    public void l23_j3_a_fix_at_the_edge_for_half_an_hour_is_one_count() throws Exception {
        final test_review_log7.svc_l7 svc = svc();
        svc.m_link_last_fail = null;
        svc.gga_only_reset();
        svc.note_fix_state(true, false); // the session's first state
        advance(svc, 5);
        final int mark = text().length();
        final int cycles = 20;
        boolean usable = true;
        for (int c = 0; c < cycles; c++) {
            for (int i = 0; i < 6; i++) { // flips 5 s apart
                usable = !usable;
                svc.note_fix_state(usable, false);
                advance(svc, 5);
            }
            advance(svc, 35); // holds 40 s: settles
            svc.note_fix_state(usable, false);
            advance(svc, 1);
        }
        final String s = text().substring(mark);
        final int n = records(s);
        assertTrue(cycles + " minutes-long rounds of a fix that comes and goes (6 flips, then 40 s held) wrote " + n
                + " records; one settle line a round and the counts are the most: [" + s.trim().replace("\n", " | ") + "]",
                n <= cycles + 4);
        assertEquals("the episode's first counted change is written once: " + s, 1, test_review_log4.count(s, bluetooth_gnss_service.FIX_FLAP_KEY + ","));
        for (String l : s.split("\n"))
            assertTrue("each line is short: " + l, l.length() <= 140);
    }

    // After 10 min without a flip the next change is news again, written in full.
    @Test
    public void l23_j3b_a_change_ten_minutes_after_the_last_flip_is_written_in_full() throws Exception {
        final test_review_log7.svc_l7 svc = svc();
        svc.m_link_last_fail = null;
        svc.gga_only_reset();
        svc.note_fix_state(true, false);
        advance(svc, 5);
        svc.note_fix_state(false, false);
        advance(svc, 5);
        svc.note_fix_state(true, false); // counted
        advance(svc, 11 * 60);
        final int mark = text().length();
        svc.note_fix_state(false, false);
        assertTrue("written in full: " + text().substring(mark), text().substring(mark).contains(bluetooth_gnss_service.fix_state_line(1)));
    }

    // L23-J4  bluetooth_gnss_service.on_read_object's catch ("on_readline parse exception",
    // full stack per sentence) and its siblings on per-event paths: a sentence the shell cannot
    // handle at 10 Hz was 10 stacks a second.
    @Test
    public void l23_j4_a_failure_per_sentence_is_written_once_then_counted() throws Exception {
        final test_review_log7.svc_l7 svc = svc();
        svc.closing = false;
        for (int i = 0; i < 30; i++) {
            final JSONObject o = new JSONObject();
            o.put("nmea", "$GNRMC,..");
            o.put("name", "RMC"); // no "state": the shell throws
            svc.on_read_object(o);
        }
        final String s = text();
        assertTrue("premise: the failure is in the trace: " + s, s.contains("on_readline parse"));
        assertTrue("30 failing sentences: " + records(s) + " records: [" + s + "]", records(s) <= 2);
    }

    // The same on MainActivity's per-event paths (onPositionUpdate / onDeviceMessage / the
    // handler's MESSAGE_PARAMS_MAP). MainActivity's static initializer does not run on a JVM
    // (Flutter embedding: ExceptionInInitializerError), so its source is read, as L10-J3 does.
    @Test
    public void l23_j4b_the_activitys_per_event_failures_are_counted() throws Exception {
        final String src = new String(Files.readAllBytes(
                new File("src/main/java/com/clearevo/bluetooth_gnss/app_calls.java").toPath()), StandardCharsets.UTF_8); // the per-event paths (phase 4/8)
        for (String what : new String[] {"handlemessage MESSAGE_PARAMS_MAP", "on_updated_nmea_params sink update", "device message sink update"})
            assertTrue("MainActivity counts \"" + what + "\" through event_fail", src.contains("event_fail(TAG, \"" + what + "\""));
        assertFalse("no per-event catch writes a full stack each time",
                src.matches("(?s).*(MESSAGE_PARAMS_MAP|sink update) exception: \" \\+ Log\\.getStackTraceString.*"));
    }

    // L23-J5  rfcomm_conn_mgr's GATT callbacks run on a binder thread, which has its own quiet
    // switch: a quiet retry of a BLE receiver wrote 2-5 lines per try (known since L7). The
    // connect runs on a quiet thread (a retry); the callback comes from the test thread.
    @Test
    public void l23_j5_gatt_callbacks_write_under_the_links_switch() throws Exception {
        test_review_ux7.fakes();
        final test_review_log7.svc_l7 svc = svc();
        final rfcomm_conn_mgr m = test_review_ux7.mgr((BluetoothDevice) test_review_round1.alloc(test_review_ux7.ble_dev_class), true, svc);
        final Throwable[] ended = {null};
        final Thread t = new Thread(() -> {
            Log.set_quiet(true); // the connect thread of a quiet retry
            try {
                m.connect();
            } catch (Throwable e) {
                ended[0] = e;
            }
        }, "spam_ble_connect");
        t.start();
        assertTrue("premise: the GATT connect is waiting", wait_until(() -> m.ble_connecting_latch != null, 5000));
        Thread.sleep(50);
        BluetoothGattCallback cb = null;
        for (int i = 1; i < 20 && cb == null; i++) {
            try {
                final Class<?> c = Class.forName(rfcomm_conn_mgr.class.getName() + "$" + i);
                if (BluetoothGattCallback.class.isAssignableFrom(c)) {
                    cb = (BluetoothGattCallback) test_review_round1.alloc(c);
                    final Field outer = c.getDeclaredField("this$0");
                    outer.setAccessible(true);
                    outer.set(cb, m);
                }
            } catch (ClassNotFoundException ignored) {
            }
        }
        assertNotNull("the GATT callback class", cb);
        final int mark = text().length();
        try {
            cb.onConnectionStateChange(null, 133, 0); // STATE_DISCONNECTED: the receiver refused
        } catch (Throwable e) {
            // 492fca6: the android.jar stub of super.onConnectionStateChange throws
        }
        t.join(3000);
        assertFalse("the callback released the connect (it did not wait for its 15 s timeout)", t.isAlive());
        final String s = text().substring(mark);
        assertEquals("a quiet BLE retry's GATT callback writes nothing: [" + s + "]", 0, records(s));
    }
}
