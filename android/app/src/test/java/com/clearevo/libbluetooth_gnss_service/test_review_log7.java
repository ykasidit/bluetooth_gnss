package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

// Review round "log 7" of the trace-log work (commit bb85557), Java side. What round L6
// changed was read and run: the quiet switch around connect() (m_link_last_fail /
// m_link_quiet), the connect thread's counted failure, the lift in on_rfcomm_connected, the
// auto-reconnect loop's lines, the NTRIP start through ntrip_fail, and the watch loop's learnt
// rhythm (rhythm_step / stall_after). l7_j1 and l7_j2 FAIL on bb85557 at their last
// assertion; the l7_checked_* tests PASS and record what was found right. Production code is
// not changed here.
public class test_review_log7 {

    File trace;
    final List<AutoCloseable> to_close = new ArrayList<>();
    final List<Thread> to_join = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l7", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void close_trace() throws Exception {
        for (AutoCloseable c : to_close) {
            try {
                c.close();
            } catch (Throwable ignored) {
            }
        }
        for (Thread t : to_join) {
            t.interrupt();
            t.join(5000);
        }
        Thread.sleep(50);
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

    static int lines(String s) {
        return test_review_log6.lines(s);
    }

    static final long S = 1_000_000_000L;
    static final long TRIES_A_DAY = 24 * 3600 * 1000L / bluetooth_gnss_service.AUTO_RECONNECT_MILLIS;

    // the real service; the manager a phone would build for the chosen device is handed in
    public static class svc_l7 extends test_review_ux7.svc7 {
        public volatile gnss_link next_link;

        @Override
        gnss_link stream_link(String source, Map<String, Object> args, Context ctx) {
            return next_link != null ? next_link : super.stream_link(source, args, ctx);
        }
    }

    static svc_l7 svc() throws Exception {
        final svc_l7 svc = (svc_l7) test_review_round1.alloc(svc_l7.class);
        svc.notes = Collections.synchronizedList(new ArrayList<>());
        svc.loss_calls = new AtomicInteger();
        svc.loss_handled = new AtomicInteger();
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_wake_guard", new Object());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_TCP);
        test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2");
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true); // foreground since the session's first start
        test_review_ux3.set(svc, "m_auto_reconnect", true);
        return svc;
    }

    static HashMap<String, Object> tcp_args(int port) {
        final HashMap<String, Object> args = new HashMap<>();
        args.put(bluetooth_gnss_service.BT_ARG_SOURCE, bluetooth_gnss_service.SOURCE_TCP);
        args.put(bluetooth_gnss_service.BT_ARG_TCP_HOST, "127.0.0.1");
        args.put(bluetooth_gnss_service.BT_ARG_TCP_PORT, port);
        return args;
    }

    // a network receiver; `hold` = keep the accepted client open (else: accept, then drop it)
    static final class receiver implements AutoCloseable {
        final ServerSocket ss;
        final AtomicBoolean hold;
        final List<Socket> clients = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger accepted = new AtomicInteger();
        final Thread t;

        receiver(int port, boolean hold_clients) throws Exception {
            ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), port), 8);
            hold = new AtomicBoolean(hold_clients);
            t = new Thread(() -> {
                try {
                    while (true) {
                        final Socket c = ss.accept();
                        accepted.incrementAndGet();
                        if (hold.get()) {
                            clients.add(c);
                        } else {
                            Thread.sleep(150); // the link is up for a moment, then the receiver drops it
                            c.close();
                        }
                    }
                } catch (Throwable ended) {
                    // closed by the test
                }
            }, "l7_receiver");
            t.setDaemon(true);
            t.start();
        }

        int port() {
            return ss.getLocalPort();
        }

        void drop_clients() throws Exception {
            synchronized (clients) {
                for (Socket c : clients)
                    c.close();
                clients.clear();
            }
        }

        @Override
        public void close() throws Exception {
            ss.close();
            drop_clients();
            t.join(3000);
        }
    }

    // one pass of the auto-reconnect loop: what it posts to the main thread, then the try's end
    void pass_until_down(svc_l7 svc, HashMap<String, Object> args) throws Exception {
        svc.connect(args);
        final Thread ct = svc.m_connect_thread;
        final gnss_link link = svc.g_rfcomm_mgr;
        final long t0 = System.nanoTime();
        while (System.nanoTime() - t0 < 15 * S) {
            final Thread r = link instanceof stream_conn ? ((stream_conn) link).m_reader : null;
            final boolean ct_done = ct == null || !ct.isAlive();
            final boolean r_done = r == null || !r.isAlive();
            if (ct_done && r_done && !svc.is_bt_connected() && !svc.is_trying_bt_connect())
                break;
            Thread.sleep(5);
        }
        assertFalse("premise: the try ended", svc.is_bt_connected() || svc.is_trying_bt_connect());
        Thread.sleep(40); // the threads' last lines
    }

    // L7-J1  bluetooth_gnss_service.java:951-959 (on_rfcomm_connected: the link coming up
    // sets m_link_last_fail = null at once, lifts the quiet switch and resets the count) with
    // :297-301 (connect(): quiet only while m_link_last_fail != null), :830-831
    // (gga_only_reset: Log.repeat_clear() when it is null), :482-483 / :492-493 (the loop's
    // two lines when it is null) and :1272-1273 (a link that was up and ended is written with
    // getStackTraceString - the full stack - never counted).
    // Round L6 made "the receiver is off" one line and a count. The other half of a bad
    // night is not covered: a receiver that takes the connection and drops it a moment later,
    // every pass (a Bluetooth receiver at the edge of range or with a dying battery; a network
    // NMEA source - the Network (beta) tab - that accepts and then closes because another
    // client holds it). Each pass the link "came up", so the failure memory is wiped; the
    // next pass is "the first" again and writes the whole connect story, the loss with two
    // full stack traces, the close, the parser's end line - the same lines, pass after pass,
    // every 15 s. The NTRIP side has this rule since round L3 ("a caster that accepts then
    // drops within a minute is a failure (quiet, counted)"); the receiver link has not.
    // Rule: "a repeating failure is one line per change plus a count".
    // The real service through connect(args) (what the loop posts), the real connect thread,
    // stream_conn and its reader, against a receiver on the loopback that accepts and drops.
    // The loop's own two lines per pass and the watch loop's "link: ended | parser:" line
    // come on top and are not counted here.
    @Test
    public void l7_j1_a_link_that_comes_up_and_drops_every_pass_is_counted_not_written_in_full_each_time() throws Exception {
        final svc_l7 svc = svc();
        final receiver rx = new receiver(0, false);
        to_close.add(rx);
        final HashMap<String, Object> args = tcp_args(rx.port());
        final int tries = 20;
        final List<Integer> per_try = new ArrayList<>();
        String last_try = "";
        for (int i = 0; i < tries; i++) {
            final int before = text().length();
            final int ups = rx.accepted.get();
            pass_until_down(svc, args);
            assertEquals("premise: pass " + (i + 1) + " reached the receiver, which dropped it", ups + 1, rx.accepted.get());
            last_try = text().substring(before);
            per_try.add(lines(last_try));
        }
        assertTrue("premise: the link came up on a pass: " + text().substring(0, Math.min(2000, text().length())),
                text().contains("on_rfcomm_connected()"));
        int later = 0;
        for (int i = 10; i < tries; i++)
            later += per_try.get(i);
        // "came up" and "dropped again" per pass would be 2 lines; allow 3 a pass and no more
        assertTrue("the receiver took the connection and dropped it on every pass; passes 11-20 went exactly like the ten before"
                + " them, yet they wrote " + later + " lines (per pass: " + per_try + "), about " + later / 10 * TRIES_A_DAY
                + " lines a day at one pass every 15 s. Pass " + tries + " in full: [" + last_try.trim().replace("\n", " | ") + "]",
                later <= 30);
    }

    // one hour of the watch loop on a simulated clock; `rx_at` says whether bytes came in second t
    static List<String> watch_hour(java.util.function.LongPredicate rx_at, int secs) {
        final app_trace.watch w = new app_trace.watch(0);
        final List<String> out = new ArrayList<>();
        long last_rx = 0;
        for (long t = 1; t <= secs; t++) {
            if (rx_at.test(t))
                last_rx = t * S + S / 4; // 10 Hz: the newest read is always fresh at the tick
            for (String l : app_trace.watch_step(w, t * S + S / 2, S, last_rx,
                    () -> "{\"v\":1,\"counts\":{\"nmea_ok\":3},\"events\":[],\"events_dropped\":0}", () -> "up")) {
                if (l.startsWith("link: "))
                    out.add(t + " s: " + l);
            }
        }
        return out;
    }

    // L7-J2  app_trace.java:271-280 (rhythm_step: "rises at once" - ONE gap of up to 30 s
    // becomes the rhythm, whatever the receiver did before and does after; "falls slowly" -
    // by an eighth of the difference per tick with data) and :283-285 (stall_after: twice the
    // rhythm plus a second).
    // Round L6 wanted "a 10 s fix interval is not a stall per fix". The rule it wrote cannot
    // tell that receiver from a fast one whose data keep stopping: a 10 Hz receiver (bytes at
    // every tick while it runs) on a link that freezes for 20 s out of every 25 (the person
    // sees the position stand still and jump: Bluetooth at the edge of range, a receiver
    // that keeps restarting, a USB hub that drops out). The first freeze is written ("no data
    // for 5 s", "data again after 20 s"); that one gap is now "the rhythm": five seconds of
    // 10 Hz data pull it down from 20 s only to 10.7 s, so the stall bar stands at 22 s when
    // the next 20 s freeze begins, and so on for good. For the rest of the session the trace
    // says nothing while the receiver is silent 80% of the time; the heartbeat's "last rx Ns
    // ago" is a 15-minute sample. The person who shares this log to report "the position
    // keeps freezing" shares a log that shows a healthy link. A slow receiver never sends on
    // consecutive ticks, so the two can be told apart (and the freezes must be counted, not
    // written per freeze - before bb85557 they were two lines each).
    // Rule: "Log every state change" / important things never written.
    // Pure: the watch loop's own step on a simulated clock, one tick a second for an hour.
    @Test
    public void l7_j2_a_10_hz_receiver_that_freezes_20_s_out_of_25_is_not_taken_for_a_slow_one() {
        final int secs = 3600;
        // data in seconds 1-5, 26-30, 51-55, ...: silent 20 s of every 25
        final List<String> link = watch_hour(t -> (t - 1) % 25 < 5, secs);
        assertTrue("premise: the first freeze is noticed: " + link, link.size() >= 2 && link.get(0).contains("no data from the receiver"));
        final List<String> later = new ArrayList<>();
        for (String l : link)
            if (Long.parseLong(l.substring(0, l.indexOf(' '))) > 60)
                later.add(l);
        // guard for the fix: counted, never two lines per freeze (143 freezes after the first minute)
        assertTrue("the freezes must not come back as a line each: " + later.size(), later.size() <= 12);
        assertFalse("a 10 Hz receiver was silent for 20 s of every 25 s for an hour (" + (secs / 25) + " freezes, " + secs * 20 / 25
                + " s without a byte), and after the first minute the watch loop wrote nothing about it; all its \"link:\" lines: "
                + link, later.isEmpty());
    }

    // Checked and found right on bb85557 (PASSES): what the learnt rhythm costs a real,
    // lasting stall. (a) A 10 Hz receiver that stops for good is told at 5 s, as before.
    // (b) The worst case: one recovered 30 s silence, one second of data, then silence for
    // good - told 61 s into it (2 x 30 + 1), with the true duration in the line; never later.
    // (c) After a recovered 20 s silence, 20 s of 10 Hz data bring the bar back under 6 s.
    // (d) A receiver that slows from 10 Hz to one fix every 10 s is written once (stall +
    // data again) and learnt. (e) An interval over RHYTHM_MAX_NS (one fix a minute) is not
    // learnt: two lines per fix, 2,880 a day - noted in the round's report, not a finding
    // (no receiver for navigation is set that slow).
    @Test
    public void l7_checked_a_lasting_stall_is_told_within_61_s_and_the_rhythm_recovers() {
        List<String> l = watch_hour(t -> t <= 100, 400);
        assertEquals("(a) " + l, 1, l.size());
        assertTrue("(a) told 5 s after the last byte: " + l, l.get(0).startsWith("105 s: link: no data from the receiver for 5 s"));

        l = watch_hour(t -> t <= 100 || t == 130, 400);
        assertEquals("(b) the 30 s silence, its end, the lasting stall: " + l, 3, l.size());
        assertTrue("(b) " + l, l.get(1).contains("data from the receiver again after 30 s"));
        assertTrue("(b) told 61 s in, with the true duration: " + l, l.get(2).startsWith("191 s: link: no data from the receiver for 61 s"));

        l = watch_hour(t -> t <= 100 || (t >= 120 && t <= 140), 400);
        assertEquals("(c) " + l, 3, l.size());
        final long told = Long.parseLong(l.get(2).substring(0, l.get(2).indexOf(' ')));
        assertTrue("(c) 20 s of data after a 20 s silence: the next stall is told within 6 s: " + l, told - 140 <= 6);

        l = watch_hour(t -> t <= 100 || t % 10 == 0, 3600);
        assertEquals("(d) a receiver that slows to one fix every 10 s: once, then learnt: " + l, 2, l.size());

        // since L7-J2 stops under a minute apart are counted: one fix a minute is a few lines an hour
        l = watch_hour(t -> t % 60 == 0, 3600);
        assertTrue("(e) one fix a minute: the first stops, then a count: " + l, l.size() >= 2 && l.size() <= 8);
    }

    // a link whose connect fails as told (the receiver's side of a try), through the real
    // connect() -> connect thread -> catch
    static final class failing_link implements gnss_link {
        final Exception e;

        failing_link(Exception e) {
            this.e = e;
        }

        @Override
        public void connect() throws Exception {
            bluetooth_gnss_service.log("btgnss_l7", "l7 link: connecting (a line of the try itself)");
            throw e;
        }

        @Override
        public boolean is_connected() {
            return false;
        }

        @Override
        public boolean is_conn_state_watcher_alive() {
            return false;
        }

        @Override
        public void add_send_buffer(byte[] buffer) {
        }

        @Override
        public void close() {
        }
    }

    void failed_try(svc_l7 svc, HashMap<String, Object> args, Exception e) throws Exception {
        svc.next_link = new failing_link(e);
        pass_until_down(svc, args);
        svc.next_link = null;
    }

    // Checked and found right on bb85557 (PASSES): the quiet switch around connect().
    // One night as the service lives it: three tries fail alike (quiet from the second on),
    // a try fails differently, the first failure returns, then the receiver is back, sends
    // nothing and drops the link, and at the end the person connects and disconnects.
    // (a) a failure that differs from the last one is written in full, once, on a quiet try;
    //     the first failure coming back is counted, not written again;
    // (b) the thread that calls connect() (the main thread in the app) is not left quiet,
    //     also when the try's start throws inside connect_session;
    // (c) the try that connects writes "link: connected after failing with", and from then
    //     on the link's own threads are heard: the reader's "link lost" line and the connect
    //     thread's reason for the end are in the trace, although both threads started quiet;
    // (d) the retry after that loss is a first try again (its story is written);
    // (e) the person's start after failed tries is written in full (onStartCommand clears
    //     the failure; here: the field as onStartCommand sets it), and the person's
    //     Disconnect while connected is written as a close, not as a failure, and stores no
    //     failure for the next start to be quiet about.
    @Test
    public void l7_checked_quiet_retries_still_tell_a_new_failure_the_link_up_and_why_it_ended() throws Exception {
        final svc_l7 svc = svc();
        final int port = test_review_log6.closed_port();
        final HashMap<String, Object> args = tcp_args(port);
        final Exception off = new java.io.IOException("read failed, socket might closed or timeout, read ret: -1");
        final Exception bt_off = new java.io.IOException("Bluetooth is off");

        failed_try(svc, args, off);
        assertTrue("try 1 is written with its own lines: " + text(), text().contains("l7 link: connecting") && text().contains("start_connecting_thread exception"));
        assertNotNull("the failure is remembered", svc.m_link_last_fail);
        int from = text().length();
        failed_try(svc, args, off);
        failed_try(svc, args, off);
        assertEquals("tries 2 and 3 fail like try 1: nothing written: [" + text().substring(from) + "]", 0, lines(text().substring(from)));
        assertFalse("(b) the caller of connect() is not left quiet", Log.quiet());

        from = text().length();
        failed_try(svc, args, bt_off);
        String s = text().substring(from);
        assertTrue("(a) a different failure on a quiet try is written in full: [" + s + "]",
                s.contains("start_connecting_thread exception: java.io.IOException: Bluetooth is off") && s.contains("\tat "));
        assertFalse("(a) and only it: the try's own lines stay quiet: [" + s + "]", s.contains("l7 link: connecting"));
        from = text().length();
        failed_try(svc, args, off);
        failed_try(svc, args, bt_off);
        assertEquals("(a) both failures are known now: counted: [" + text().substring(from) + "]", 0, lines(text().substring(from)));

        // (b) a start that throws on the calling thread during a quiet try
        final HashMap<String, Object> bad = new HashMap<>(args);
        bad.put(bluetooth_gnss_service.BT_ARG_TCP_PORT, "not a port");
        svc.connect(bad);
        assertFalse("(b) the caller is not left quiet after a start that threw", Log.quiet());
        bluetooth_gnss_service.log("btgnss_l7", "l7 main thread line");
        assertTrue("(b) and is heard: " + text(), text().contains("l7 main thread line"));

        // (c) the receiver is back: the link comes up on a quiet try
        final receiver rx = new receiver(port, true);
        to_close.add(rx);
        from = text().length();
        svc.connect(args);
        final Thread ct = svc.m_connect_thread;
        final stream_conn link = (stream_conn) svc.g_rfcomm_mgr;
        for (int i = 0; i < 500 && !(svc.is_bt_connected() && rx.clients.size() == 1); i++)
            Thread.sleep(10);
        assertTrue("premise: the link is up", svc.is_bt_connected());
        Thread.sleep(100);
        s = text().substring(from);
        assertTrue("(c) the link coming up is written, with what had failed: [" + s + "]", s.contains("link: connected after failing with: link: IllegalArgumentException: tcp_port"));
        // (b)'s start that threw before its thread is the last failure since L13-J1
        // since L7-J1 the failure ends when the link holds a minute (link_steady), not at link-up
        assertNotNull("(c) a link just up after failures may drop again: still counted", svc.m_link_last_fail);
        svc.m_link_up_ns -= bluetooth_gnss_service.LINK_STEADY_NS + S;
        svc.m_link_came_ns -= bluetooth_gnss_service.LINK_STEADY_NS + S;
        svc.link_steady(System.nanoTime());
        assertTrue("(c) and when it held a minute the trace says so: [" + text().substring(from) + "]",
                text().substring(from).contains("link: up for a minute after failing with: link: IllegalArgumentException: tcp_port"));
        assertEquals("(c) the failure is over", null, svc.m_link_last_fail);
        from = text().length();
        final Thread reader = link.m_reader;
        rx.drop_clients(); // the receiver goes away
        reader.join(5000);
        ct.join(5000);
        assertFalse("premise: the link's threads ended", reader.isAlive() || ct.isAlive());
        Thread.sleep(50);
        s = text().substring(from);
        assertTrue("(c) the reader thread (started by a quiet try) says the link was lost: [" + s + "]", s.contains("reader ended (") && s.contains("- link lost"));
        assertTrue("(c) the connect thread (started quiet) says why the session ended: [" + s + "]", s.contains("start_connecting_thread exception: java.lang.Exception: link lost"));
        assertEquals("(c) the loss reached the service once", 1, svc.loss_handled.get());
        assertEquals("(c) a link that was up and ended leaves no failure to be quiet about", null, svc.m_link_last_fail);

        // (d) the retry after the loss is a first try
        rx.close();
        from = text().length();
        pass_until_down(svc, args);
        s = text().substring(from);
        assertTrue("(d) the first try after a loss is written: [" + s + "]", s.contains("start_connecting_thread exception") && s.contains("connecting to the tcp source"));
        assertNotNull(svc.m_link_last_fail);

        // (e) the person's start, then the person's Disconnect while connected
        final receiver rx2 = new receiver(port, true);
        to_close.add(rx2);
        svc.m_link_last_fail = null; // as onStartCommand does for a start that is not busy (:198)
        from = text().length();
        svc.connect(args);
        final Thread ct2 = svc.m_connect_thread;
        for (int i = 0; i < 500 && !svc.is_bt_connected(); i++)
            Thread.sleep(10);
        assertTrue("premise: the link is up", svc.is_bt_connected());
        Thread.sleep(100);
        svc.close();
        ct2.join(5000);
        Thread.sleep(50);
        s = text().substring(from);
        assertTrue("(e) the person's start is written in full: [" + s + "]", s.contains("connecting to the tcp source") && s.contains("tcp: link open") && s.contains("on_rfcomm_connected()"));
        assertFalse("(e) it is not a retry: [" + s + "]", s.contains("connected after failing with"));
        assertTrue("(e) the Disconnect is a close: [" + s + "]", s.contains("close()0") && s.contains("tcp: closed"));
        assertEquals("(e) the person's own stop is no loss", 1, svc.loss_handled.get());
        assertEquals("(e) and no failure", null, svc.m_link_last_fail);
        assertFalse("this thread's quiet switch is untouched", Log.quiet());
    }

    // Checked and found right on bb85557 (PASSES): the quiet switch does not reach threads
    // that live across tries or belong to something else.
    // (a) A thread started by the caller of connect() right after a quiet try was started
    //     (the app's main thread starts the watch loop, the auto-reconnect loop, handler
    //     work) is heard: connect() puts the caller's own switch back before it returns.
    // (b) A link that came up on a quiet try starts its NTRIP try: connect_ntrip() and its
    //     connect thread write their story (the NTRIP failure memory is separate:
    //     m_ntrip_last_fail is null on a new link, and the try's thread takes its own switch).
    // (c) Locks: connect() and on_rfcomm_connected() take none; Log.repeat is called outside
    //     every monitor. Liveness: tries, link-ups and counted failures from four threads at
    //     once all end.
    @Test
    public void l7_checked_the_quiet_switch_stays_on_the_try_it_belongs_to() throws Exception {
        final svc_l7 svc = svc();
        final HashMap<String, Object> args = tcp_args(test_review_log6.closed_port());
        failed_try(svc, args, new java.io.IOException("receiver off"));
        failed_try(svc, args, new java.io.IOException("receiver off"));
        assertNotNull("premise: retrying quietly", svc.m_link_last_fail);

        // (a)
        final Thread other = new Thread(() -> bluetooth_gnss_service.log("btgnss_l7", "l7 a thread the main thread started after a quiet try"));
        other.start();
        other.join(3000);
        assertTrue("(a) " + text(), text().contains("l7 a thread the main thread started after a quiet try"));

        // (b) the link comes up on a quiet try; its reader thread starts NTRIP
        final receiver rx = new receiver(0, true);
        to_close.add(rx);
        final HashMap<String, Object> up_args = tcp_args(rx.port());
        up_args.put(bluetooth_gnss_service.NTRIP_ARG_HOST, "127.0.0.1");
        up_args.put(bluetooth_gnss_service.NTRIP_ARG_PORT, String.valueOf(test_review_log6.closed_port()));
        up_args.put(bluetooth_gnss_service.NTRIP_ARG_MOUNTPOINT, "MP");
        up_args.put(bluetooth_gnss_service.NTRIP_ARG_USER, "user");
        up_args.put(bluetooth_gnss_service.NTRIP_ARG_PASS, "pw");
        up_args.put(bluetooth_gnss_service.NTRIP_ARG_DISABLE, false);
        int from = text().length();
        svc.connect(up_args);
        for (int i = 0; i < 500 && !svc.is_bt_connected(); i++)
            Thread.sleep(10);
        assertTrue("premise: the link is up after quiet tries", svc.is_bt_connected() && text().substring(from).contains("connected after failing with"));
        assertTrue("premise: the NTRIP settings are complete", svc.m_all_ntrip_params_specified);
        // the reader thread's call at the first GGA, made from this thread (that the reader
        // thread of such a link is heard is shown by the test above, (c)): what is checked
        // here is that the link's quiet retries left no NTRIP failure memory behind
        from = text().length();
        svc.last_ntrip_connect_retry = 0;
        svc.start_ntrip_conn_if_specified_but_not_connected();
        final Thread nt = svc.m_ntrip_connecting_thread;
        assertNotNull("premise: an NTRIP try started", nt);
        nt.join(15000);
        Thread.sleep(50);
        final String s = text().substring(from);
        assertTrue("(b) the first NTRIP try of the new link is written: [" + s + "]",
                s.contains("connect_ntrip set m_ntrip_conn_mgr start") && s.contains("m_ntrip_conn_mgr.connect() exception"));
        svc.close();
        final Thread ct = svc.m_connect_thread;
        if (ct != null)
            ct.join(5000);

        // (c)
        final svc_l7 svc2 = svc();
        final HashMap<String, Object> args2 = tcp_args(test_review_log6.closed_port());
        final List<Thread> ts = new ArrayList<>();
        final java.util.concurrent.atomic.AtomicReference<Throwable> err = new java.util.concurrent.atomic.AtomicReference<>();
        for (int k = 0; k < 4; k++) {
            final int id = k;
            ts.add(new Thread(() -> {
                try {
                    for (int i = 0; i < 300; i++) {
                        if (id == 0) {
                            svc2.next_link = new failing_link(new java.io.IOException("off " + (i % 3)));
                            svc2.connect(args2);
                        } else if (id == 1) {
                            svc2.m_link_last_fail = "link: l7";
                            svc2.on_rfcomm_connected();
                        } else if (id == 2) {
                            Log.repeat("btgnss_l7", "link: l7 " + (i % 5), "l7 counted failure");
                        } else {
                            svc2.gga_only_reset();
                        }
                    }
                } catch (Throwable t) {
                    err.set(t);
                }
            }, "l7_live_" + k));
        }
        for (Thread t : ts)
            t.start();
        for (Thread t : ts) {
            t.join(30000);
            assertFalse("thread " + t.getName() + " still runs after 30 s: a deadlock", t.isAlive());
        }
        final Thread last = svc2.m_connect_thread;
        if (last != null)
            last.join(5000);
        assertEquals("no thread threw", null, err.get());
        assertFalse("this thread's quiet switch is untouched", Log.quiet());
    }
}
