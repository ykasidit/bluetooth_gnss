package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

// Review round "log 8" of the trace-log work (commit 0e92c67), Java side. What round L7
// changed was read and run: link_steady() and its call from the watch loop, m_link_came_ns,
// LINK_DROP_KEY / LINK_UP_KEY, the connect thread's catch, on_rfcomm_connected (the failure
// is no longer cleared there), and app_trace's rhythm_step / stall episodes.
// l8_j1 .. l8_j4 FAIL on 0e92c67 at their last assertion; the l8_checked_* tests PASS and
// record what was found right. Production code is not changed here.
public class test_review_log8 {

    File trace;
    final List<AutoCloseable> to_close = new ArrayList<>();
    final List<bluetooth_gnss_service> to_stop = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l8", ".txt");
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

    static int lines(String s) {
        return test_review_log6.lines(s);
    }

    static final long S = 1_000_000_000L;
    static final long TRIES_A_DAY = 24 * 3600 * 1000L / bluetooth_gnss_service.AUTO_RECONNECT_MILLIS;

    test_review_log7.svc_l7 svc() throws Exception {
        final test_review_log7.svc_l7 s = test_review_log7.svc();
        to_stop.add(s);
        return s;
    }

    static String ck(String body) {
        int c = 0;
        for (byte b : body.getBytes(StandardCharsets.US_ASCII))
            c ^= b;
        return "$" + body + String.format(Locale.ROOT, "*%02X\r\n", c);
    }

    // one epoch of a receiver with a fix: GGA then RMC (a made-up place, as in the other tests)
    static byte[] epoch(int n) {
        final String t = String.format(Locale.ROOT, "10%02d%02d.%d0", n / 600 % 60, n / 10 % 60, n % 10);
        return (ck("GNGGA," + t + ",4807.03800,N,01131.00000,E,1,12,0.80,545.4,M,46.9,M,,")
                + ck("GNRMC," + t + ",A,4807.03800,N,01131.00000,E,0.020,,230394,,,A,V")).getBytes(StandardCharsets.US_ASCII);
    }

    // a network receiver that sends NMEA at 10 Hz to each client; up_ms > 0: drops the client after that long
    static final class nmea_receiver implements AutoCloseable {
        final ServerSocket ss;
        final long up_ms;
        final List<Socket> clients = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger accepted = new AtomicInteger();
        final AtomicBoolean closed = new AtomicBoolean(false);
        final Thread t;

        nmea_receiver(int port, long up_ms) throws Exception {
            ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), port), 8);
            this.up_ms = up_ms;
            t = new Thread(() -> {
                try {
                    while (true) {
                        final Socket c = ss.accept();
                        accepted.incrementAndGet();
                        clients.add(c);
                        final Thread f = new Thread(() -> feed(c), "l8_receiver_feed");
                        f.setDaemon(true);
                        f.start();
                    }
                } catch (Throwable ended) {
                    // closed by the test
                }
            }, "l8_receiver");
            t.setDaemon(true);
            t.start();
        }

        void feed(Socket c) {
            final long t0 = System.nanoTime();
            try (Socket s = c) {
                final OutputStream os = s.getOutputStream();
                for (int n = 0; !closed.get() && (up_ms <= 0 || (System.nanoTime() - t0) / 1_000_000 < up_ms); n++) {
                    os.write(epoch(n));
                    os.flush();
                    Thread.sleep(100);
                }
            } catch (Throwable ended) {
                // the client went away
            }
        }

        int port() {
            return ss.getLocalPort();
        }

        @Override
        public void close() throws Exception {
            closed.set(true);
            ss.close();
            synchronized (clients) {
                for (Socket c : clients)
                    c.close();
            }
            t.join(3000);
        }
    }

    // one pass of the auto-reconnect loop: what it posts to the main thread, then the try's end
    void pass_until_down(bluetooth_gnss_service svc, HashMap<String, Object> args) throws Exception {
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

    void failed_try(test_review_log7.svc_l7 svc, HashMap<String, Object> args, Exception e) throws Exception {
        svc.next_link = new test_review_log7.failing_link(e);
        pass_until_down(svc, args);
        svc.next_link = null;
    }

    // L8-J1  bluetooth_gnss_service.java:973-975 (on_rfcomm_connected: since L7 the link
    // coming up on a retry no longer lifts the quiet switch), :301-314 (link_steady lifts it
    // a minute later) with :813-841 (note_fix_state: the session's fix state is written with
    // log(), once, when it changes) and :1196-1199 (the GGA-only verdict: m_gga_only_told is
    // set and the line goes through log()).
    // The link's reader thread is started by the quiet connect thread and shares its switch,
    // so everything it says in the link's first minute is dropped - and that minute is when
    // the lines that are written "once per change" are due: "position: valid fix, sent to
    // Android" / "valid fix, but no Android location provider took it" / "no valid fix",
    // "the receiver sends GGA but no RMC". They are not counted and not written later: the
    // state does not change again in a steady session, so the trace of that session never
    // has them. Before L7 the switch was lifted at link-up, before the first byte.
    // Scenario: the largest user group. A car tablet with auto-reconnect; the receiver was
    // off overnight (quiet, counted tries); in the morning it is switched on, the link comes
    // up on a quiet retry and holds for the whole drive. The person reports "Google Maps did
    // not get my position" and shares the log: it says "link: connected after failing with"
    // and "link: up for a minute", and nothing at all about the fix - not whether one came,
    // not whether Android took it (the mock-location app not selected is the usual cause).
    // The heartbeat's "fixes sent N" comes 15 minutes later and cannot tell "no fix" from
    // "not taken". Rule: "Log every state change" / important things never written.
    // The real service through connect(args), the real connect thread, stream_conn, its
    // reader, the Rust parser and on_read_object; a receiver on the loopback sends GGA + RMC
    // at 10 Hz. Without Android the fix cannot be mocked, so the line due here is "valid
    // fix, but no Android location provider took it"; on a phone it is the "sent" one.
    @Test
    public void l8_j1_a_link_that_came_up_on_a_quiet_retry_still_says_what_became_of_its_fixes() throws Exception {
        final test_review_log7.svc_l7 svc = svc();
        final int port = test_review_log6.closed_port();
        final HashMap<String, Object> args = test_review_log7.tcp_args(port);
        // the receiver is off: the first try is written, the next ones are quiet and counted
        for (int i = 0; i < 3; i++)
            pass_until_down(svc, args);
        assertNotNull("premise: retrying after a failure (quiet)", svc.m_link_last_fail);

        // the receiver is switched on: the next pass connects
        final nmea_receiver rx = new nmea_receiver(port, 0);
        to_close.add(rx);
        final int from = text().length();
        svc.connect(args);
        for (int i = 0; i < 500 && svc.m_fix_state == 0; i++)
            Thread.sleep(10);
        assertTrue("premise: the link is up", svc.is_bt_connected());
        assertTrue("premise: RMC sentences reached the service and it judged the fix (state " + svc.m_fix_state + ")", svc.m_fix_state != 0);
        assertTrue("premise: the link-up was written: [" + text().substring(from) + "]", text().substring(from).contains("link: connected after failing with"));
        Thread.sleep(300);

        // the link holds: a minute later the watch loop's call ends the failure
        svc.m_link_up_ns -= bluetooth_gnss_service.LINK_STEADY_NS + S;
        svc.m_link_came_ns -= bluetooth_gnss_service.LINK_STEADY_NS + S;
        svc.link_steady(System.nanoTime());
        assertTrue("premise: the steady line is written: [" + text().substring(from) + "]", text().substring(from).contains("link: up for a minute after failing with"));
        Thread.sleep(1000); // ten more epochs on the now loud link
        assertTrue("premise: the link is still up and fixes still arrive", svc.is_bt_connected() && svc.m_fix_state != 0);

        final String s = text().substring(from);
        assertTrue("the receiver came back after quiet retries, the link holds and sends a valid fix ten times a second (the service's"
                + " fix state is " + svc.m_fix_state + ": 1 = no fix, 2 = sent, 3 = not taken by Android), but the trace of this link has no"
                + " \"position:\" line and will not get one while the state stays as it is: the line was due in the link's first minute,"
                + " when its reader thread was still quiet. All the trace has for this link: [" + s.trim().replace("\n", " | ") + "]",
                s.contains("position: "));
    }

    // a classic Bluetooth link as rfcomm_conn_mgr.connect() runs it (:262-296): the socket
    // connects, the service is told (on_rfcomm_connected), then the first write fails
    // ("outgoing_thread died - not opening client socket...") and connect() throws
    static final class up_then_throw implements gnss_link {
        final bluetooth_gnss_service svc;

        up_then_throw(bluetooth_gnss_service svc) {
            this.svc = svc;
        }

        @Override
        public void connect() throws Exception {
            svc.on_rfcomm_connected();
            throw new Exception("outgoing_thread died - not opening client socket...");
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

    // L8-J2  bluetooth_gnss_service.java:301-314 (link_steady: "the link is up" is read
    // from m_link_up_ns alone) with rfcomm_conn_mgr.java:262-296 (connect(): after
    // on_rfcomm_connected() the method can still throw - the writer thread died in its first
    // 100 ms because the UBX queries queued at link-up (m_ubx_mode, on by default) could not
    // be written) and bluetooth_gnss_service.java:1273 ("also when connect() failed after
    // reporting connected": the wake lock is released there, m_link_up_ns is not put back;
    // only close() does that, and nothing calls close() for a try that failed in connect()).
    // Scenario: a classic Bluetooth receiver at the edge of range or with a dying battery,
    // auto-reconnect on. One try gets the socket, the service is told "connected", and the
    // link is gone before the first write: connect() throws, the try is a failed try. From
    // then on the receiver is out of reach and every try fails before connecting. But
    // m_link_up_ns still holds that moment, so a minute later link_steady() takes the dead
    // link for one that held: it writes "link: up for a minute after failing with: ..."
    // while nothing is connected, forgets the failure and resets its count - and does so
    // again one second after every later failed try, for as long as the receiver stays away.
    // Every try is "the first" again: the loop's two lines, the whole connect story and the
    // failure in full, every 15 s all night - the flood round L6 removed - plus a false
    // "up for a minute" line per try. (The watch loop's "no data from the receiver ... (link
    // still up)" and the heartbeat's "link up" for that dead link are older than L7.)
    // The real service through connect(args) and the real connect thread; the link stands in
    // for rfcomm_conn_mgr (its connect() needs a phone) and does what :265 and :296 do.
    // link_steady(now + 61 s) is the watch loop's call a minute later (:1520).
    @Test
    public void l8_j2_a_try_that_failed_after_reporting_connected_is_not_a_link_that_held_a_minute() throws Exception {
        final test_review_log7.svc_l7 svc = svc();
        final HashMap<String, Object> args = test_review_log7.tcp_args(test_review_log6.closed_port());
        final Exception off = new java.io.IOException("read failed, socket might closed or timeout, read ret: -1");

        svc.next_link = new up_then_throw(svc);
        pass_until_down(svc, args);
        svc.next_link = null;
        assertTrue("premise: the try reported connected and then failed in connect(): " + text(),
                text().contains("on_rfcomm_connected()") && text().contains("outgoing_thread died"));
        assertFalse("premise: nothing is connected", svc.is_bt_connected() || svc.is_trying_bt_connect());
        assertNotNull("premise: it counts as a failed try", svc.m_link_last_fail);

        // the receiver is out of reach: a night of tries, the watch loop ticking between them
        final long minute_later = bluetooth_gnss_service.LINK_STEADY_NS + S;
        final int tries = 20;
        final List<Integer> per_try = new ArrayList<>();
        String last_try = "";
        for (int i = 0; i < tries; i++) {
            final int before = text().length();
            failed_try(svc, args, off);
            assertFalse("premise: still nothing connected", svc.is_bt_connected() || svc.is_trying_bt_connect());
            svc.link_steady(System.nanoTime() + minute_later); // the watch loop's tick, a minute after that try
            last_try = text().substring(before);
            per_try.add(lines(last_try));
        }
        int later = 0;
        for (int i = 10; i < tries; i++)
            later += per_try.get(i);
        final int false_lines = test_review_log4.count(text(), "link: up for a minute after failing with");
        assertTrue("no receiver link was up at any time after the first try, yet the trace says \"link: up for a minute after failing"
                + " with\" " + false_lines + " times, and tries 11-20 (the receiver simply stays away) wrote " + later + " lines (per try: "
                + per_try + "), about " + later / 10 * TRIES_A_DAY + " lines a day at one try every 15 s. Try " + tries + " in full: ["
                + last_try.trim().replace("\n", " | ") + "]", false_lines == 0 && later <= 30);
    }

    // L8-J3  app_trace.java:233-246 (watch_step: from the third stop of an episode on, a
    // stop writes nothing when it begins - unless it is the 10th, 100th... - and nothing
    // when it ends; the episode has no end line).
    // Round L7 counted "data that keeps stopping". What the count hides is the one stop that
    // is not like the others: the one that does not end. A 10 Hz receiver on a poor link
    // (Bluetooth at the edge of range, a network source over weak Wi-Fi - a TCP link stays
    // "up" for a long time without a byte) stops for 8 s twice, both written, then stops for
    // good while the link stays up. That third stop is inside the episode, so its beginning
    // is not written, and it never ends, so nothing follows: the trace's last word on the
    // link is "data from the receiver again after 8 s", for the rest of the session. The
    // person who reports "the position froze and never came back" shares a log that says the
    // data came back. Only the 15-minute heartbeat's "last rx Nm ago" hints at it.
    // Rule: "Log every state change"; round L5's rule for the same shape: after counted
    // flips, the state it settles in is written once it holds.
    // Pure: the watch loop's own step on a simulated clock, one tick a second for an hour.
    @Test
    public void l8_j3_a_stop_that_does_not_end_is_told_also_inside_an_episode_of_short_stops() {
        // data until 100 s, silent 101-108, data 109-120, silent 121-128, data 129-140, then silent for good
        final List<String> link = test_review_log7.watch_hour(t -> t <= 100 || (t >= 109 && t <= 120) || (t >= 129 && t <= 140), 3600);
        assertTrue("premise: the two short stops are written in full: " + link, link.size() >= 4
                && link.get(0).contains("no data from the receiver") && link.get(1).contains("data from the receiver again")
                && link.get(2).contains("no data from the receiver") && link.get(3).contains("data from the receiver again"));
        final List<String> later = new ArrayList<>();
        for (String l : link)
            if (Long.parseLong(l.substring(0, l.indexOf(' '))) > 140)
                later.add(l);
        assertFalse("after two short stops the receiver's data stopped for good at 140 s with the link still up; for the remaining "
                + (3600 - 140) + " s the watch loop wrote nothing about the link, so the trace ends on \"data again\": " + link, later.isEmpty());
    }

    // L8-J4  app_trace.java:233-246, the other way an episode ends: the data flow again
    // and stay. Twelve stops of 6 s, ten seconds apart (the same poor link), then the
    // receiver runs without a gap for the rest of the hour. The trace has the first two
    // stops, then "the receiver's data keeps stopping: 10 stops in a row" - and that is its
    // last word: it never says the stops ended, nor that there were twelve. Read later, the
    // log says the data were still stopping when the person's problem (whatever it was)
    // happened 40 minutes on. Round L5 fixed this shape for the fix state ("the state a fix
    // settles in is written once it holds 30 s") and round L7 for the link ("up for a minute
    // after failing with"); the stall episode has no such line.
    // Pure: the watch loop's own step on a simulated clock.
    @Test
    public void l8_j4_an_episode_of_stops_that_is_over_is_told_with_its_count() {
        // from 100 s: 12 x (6 s silent, 10 s of data), then data for good
        final long last_stop_end = 100 + 12 * 16;
        final List<String> link = test_review_log7.watch_hour(t -> t <= 100 || t > last_stop_end || (t - 101) % 16 >= 6, 3600);
        boolean counted = false;
        for (String l : link)
            counted |= l.contains("keeps stopping: 10 stops in a row");
        assertTrue("premise: the episode is counted: " + link, counted);
        // guard for the fix: an end line, not a line per stop
        assertTrue("the stops must not come back as a line each: " + link, link.size() <= 8);
        final List<String> later = new ArrayList<>();
        for (String l : link)
            if (Long.parseLong(l.substring(0, l.indexOf(' '))) > last_stop_end)
                later.add(l);
        assertFalse("12 stops, then the data ran without a gap for " + (3600 - last_stop_end) + " s; the trace's last word on the link is"
                + " still that the data keep stopping (and it counted 10, not 12): " + link, later.isEmpty());
    }

    // L8-J5  bluetooth_gnss_service.java:693-700 (connect_ntrip: closing the previous
    // link's NTRIP manager is wrapped in Log.set_quiet(again) ... Log.set_quiet(false) - on
    // the CALLING thread, which is the receiver link's reader thread (on_read_object ->
    // start_ntrip_conn_if_specified_but_not_connected, at the first GGA). set_quiet() gives
    // the thread a new switch: from that line on the reader thread of a quiet retry's link
    // is loud, whatever link_steady() decides a minute later) with :845-849 (gga_only_reset:
    // every try forgets the NTRIP failure memory, so each link's NTRIP start is "the first").
    // Round L7's scenario with corrections switched on (the RTK group: a u-blox receiver
    // with NTRIP): the receiver takes the connection, sends a few epochs and drops the link,
    // on every pass of the auto-reconnect loop. L7 made such passes quiet and counted - but
    // from the second link on, the first GGA un-quiets the reader thread, and the pass
    // writes its NTRIP start, the loss and the whole close() again, every pass.
    // Rule: "a repeating failure is one line per change plus a count".
    // The real service through connect(args), the real connect thread, stream_conn, its
    // reader, the Rust parser, on_read_object and the real NTRIP manager against a caster on
    // the loopback that accepts the stream; the receiver sends NMEA for 400 ms, then drops.
    @Test
    public void l8_j5_a_link_that_drops_every_pass_stays_counted_with_ntrip_switched_on() throws Exception {
        final test_review_log7.svc_l7 svc = svc();
        final nmea_receiver rx = new nmea_receiver(0, 400);
        to_close.add(rx);
        final test_review_log4.caster caster = new test_review_log4.caster(n -> test_review_log4.OK);
        to_close.add(caster);
        final HashMap<String, Object> args = test_review_log7.tcp_args(rx.port());
        args.put(bluetooth_gnss_service.NTRIP_ARG_HOST, "127.0.0.1");
        args.put(bluetooth_gnss_service.NTRIP_ARG_PORT, String.valueOf(caster.port()));
        args.put(bluetooth_gnss_service.NTRIP_ARG_MOUNTPOINT, "MP");
        args.put(bluetooth_gnss_service.NTRIP_ARG_USER, "user");
        args.put(bluetooth_gnss_service.NTRIP_ARG_PASS, "pw");
        args.put(bluetooth_gnss_service.NTRIP_ARG_DISABLE, false);
        final int tries = 20;
        final List<Integer> per_try = new ArrayList<>();
        String last_try = "";
        for (int i = 0; i < tries; i++) {
            final int before = text().length();
            final int ups = rx.accepted.get();
            final int streams = caster.conns.get();
            svc.last_ntrip_connect_retry = 0; // a pass comes every 15 s: the 10 s NTRIP retry wait is over
            pass_until_down(svc, args);
            final Thread nt = svc.m_ntrip_connecting_thread;
            if (nt != null)
                nt.join(5000);
            Thread.sleep(60);
            assertEquals("premise: pass " + (i + 1) + " reached the receiver, which dropped it", ups + 1, rx.accepted.get());
            assertEquals("premise: pass " + (i + 1) + " started its NTRIP stream at the first GGA", streams + 1, caster.conns.get());
            last_try = text().substring(before);
            per_try.add(lines(last_try));
        }
        int later = 0;
        for (int i = 10; i < tries; i++)
            later += per_try.get(i);
        // as round L7's own bar: "came up" and "dropped again" would be 2 lines; allow 3 a pass
        assertTrue("with NTRIP on, the receiver took the connection and dropped it on every pass; passes 11-20 went exactly like the ten"
                + " before them, yet they wrote " + later + " lines (per pass: " + per_try + "), about " + later / 10 * TRIES_A_DAY
                + " lines a day at one pass every 15 s. Pass " + tries + " in full: [" + last_try.trim().replace("\n", " | ") + "]",
                later <= 30);
    }

    // Checked and found right on 0e92c67 (PASSES), the round's questions about the link:
    // (a) the person's Disconnect within the first minute of a link that came up after
    //     failures is not a "dropped within a minute" failure: no such line, no LINK_DROP_KEY
    //     stored; the earlier failure stays until the next start, and onStartCommand clears
    //     it for a start that is not busy (:198; here the field as it sets it), so the
    //     person's next session is written in full;
    // (b) link_steady() does nothing without a link, without a failure, or before the
    //     minute is over;
    // (c) a link that came up on a quiet retry and held for hours says why it ended, in
    //     full, from both of its threads, and leaves no failure behind (so the next try is a
    //     first try and gga_only_reset clears every count of the old outage).
    @Test
    public void l8_checked_disconnect_in_the_first_minute_and_a_drop_after_hours() throws Exception {
        final test_review_log7.svc_l7 svc = svc();
        final int port = test_review_log6.closed_port();
        final HashMap<String, Object> args = test_review_log7.tcp_args(port);
        pass_until_down(svc, args);
        pass_until_down(svc, args);
        final String refused = svc.m_link_last_fail;
        assertNotNull("premise: retrying quietly", refused);
        svc.link_steady(System.nanoTime() + 3600 * S);
        assertEquals("(b) no link: the failure stays", refused, svc.m_link_last_fail);

        final nmea_receiver rx = new nmea_receiver(port, 0);
        to_close.add(rx);
        int from = text().length();
        svc.connect(args);
        Thread ct = svc.m_connect_thread;
        for (int i = 0; i < 500 && svc.m_fix_state == 0; i++)
            Thread.sleep(10);
        assertTrue("premise: the link is up", svc.is_bt_connected());
        svc.link_steady(System.nanoTime() + 59 * S);
        assertEquals("(b) not before the minute is over", refused, svc.m_link_last_fail);
        svc.close(); // the person's Disconnect, a second after link-up
        ct.join(5000);
        Thread.sleep(60);
        String s = text().substring(from);
        assertFalse("(a) not a drop: [" + s + "]", s.contains("dropped the link within a minute"));
        assertEquals("(a) no new failure stored", refused, svc.m_link_last_fail);
        assertTrue("(a) the Disconnect is written: [" + s + "]", s.contains("close()0"));

        svc.m_link_last_fail = null; // as onStartCommand does for the person's next start
        from = text().length();
        svc.connect(args);
        ct = svc.m_connect_thread;
        for (int i = 0; i < 500 && svc.m_fix_state == 0; i++)
            Thread.sleep(10);
        assertTrue("premise: the link is up", svc.is_bt_connected());
        Thread.sleep(100);
        s = text().substring(from);
        assertTrue("(a) the person's next session is written in full: [" + s + "]",
                s.contains("connecting to the tcp source") && s.contains("tcp: link open") && s.contains("position: "));
        svc.link_steady(System.nanoTime() + 3600 * S);
        assertFalse("(b) no failure: nothing to say", text().substring(from).contains("up for a minute"));
        svc.close();
        ct.join(5000);

        // (c) fails again, comes up quiet, holds two hours, then the receiver goes away
        rx.close();
        pass_until_down(svc, args);
        assertNotNull("premise: a failed try", svc.m_link_last_fail);
        final nmea_receiver rx2 = new nmea_receiver(port, 0);
        to_close.add(rx2);
        svc.connect(args);
        ct = svc.m_connect_thread;
        final stream_conn link = (stream_conn) svc.g_rfcomm_mgr;
        for (int i = 0; i < 500 && svc.m_fix_state == 0; i++)
            Thread.sleep(10);
        assertTrue("premise: the link is up", svc.is_bt_connected());
        svc.m_link_up_ns -= 7200 * S;
        svc.m_link_came_ns -= 7200 * S;
        svc.link_steady(System.nanoTime());
        assertEquals("(c) the failure is over", null, svc.m_link_last_fail);
        from = text().length();
        final Thread reader = link.m_reader;
        rx2.close();
        reader.join(5000);
        ct.join(5000);
        Thread.sleep(60);
        s = text().substring(from);
        assertTrue("(c) the reader says the link was lost: [" + s + "]", s.contains("reader ended (") && s.contains("- link lost"));
        assertTrue("(c) the connect thread says why, in full: [" + s + "]", s.contains("start_connecting_thread exception: java.lang.Exception: link lost") && s.contains("\tat "));
        assertFalse("(c) not counted as a quick drop: [" + s + "]", s.contains("dropped the link within a minute"));
        assertEquals("(c) no failure left behind", null, svc.m_link_last_fail);
        assertFalse("this thread's quiet switch is untouched", Log.quiet());
    }

    // Checked and found right on 0e92c67 (PASSES), the stall episode's count:
    // (a) stops more than a minute apart are not an episode: each is written in full;
    // (b) an episode's count starts again after a minute without a stop;
    // (c) a link that ends takes the episode with it: the next link's first stop is written;
    // (d) a different thing inside an episode - the 10th stop - is one line, with the count.
    @Test
    public void l8_checked_the_stall_count_starts_again_after_a_clean_minute_and_on_a_new_link() {
        // (a) 6 s stops every 100 s
        List<String> l = test_review_log7.watch_hour(t -> t % 100 >= 6, 1000);
        assertTrue("(a) every stop begins and ends in the trace: " + l, l.size() >= 18 && l.size() % 2 == 0);
        for (String x : l)
            assertFalse("(a) none is counted: " + l, x.contains("keeps stopping"));

        // (b) four stops 16 s apart, 200 s of data, then one stop
        l = test_review_log7.watch_hour(t -> t <= 100 || (t <= 164 ? (t - 101) % 16 >= 6 : t <= 364 || t > 370), 600);
        // since L8-J4 the end of the counted episode is written with its count
        assertEquals("(b) the first two of the episode, its end, and the later one: " + l, 7, l.size());
        assertTrue("(b) " + l, l.get(4).contains("steady again") && l.get(4).contains("after 4 stops"));
        assertTrue("(b) " + l, l.get(5).contains("no data from the receiver for 5 s") && l.get(6).contains("data from the receiver again"));

        // (c) through watch_step itself: three stops, the link ends, a new link stops once
        final app_trace.watch w = new app_trace.watch(0);
        final List<String> out = new ArrayList<>();
        long last_rx = 0, up = S;
        for (long t = 1; t <= 300; t++) {
            if (t == 150)
                up = 0; // lost
            if (t == 160) {
                up = t * S;
                last_rx = 0; // as on_rfcomm_connected
            }
            final boolean data = up != 0 && (t < 150 ? (t <= 100 || (t - 101) % 16 >= 6) : (t < 200 || t > 208));
            if (data)
                last_rx = t * S + S / 4;
            for (String x : app_trace.watch_step(w, t * S + S / 2, up, last_rx, () -> null, () -> "up"))
                if (x.startsWith("link: no data") || x.startsWith("link: data"))
                    out.add(t + " s: " + x);
        }
        assertEquals("(c) two of the old link's three stops, and the new link's stop: " + out, 6, out.size());
        assertTrue("(c) " + out, out.get(4).contains("link: no data from the receiver for 5 s") && out.get(5).contains("data from the receiver again"));

        // (d)
        l = test_review_log7.watch_hour(t -> t <= 100 || (t - 101) % 16 >= 6, 100 + 16 * 30);
        assertEquals("(d) two stops in full and the count at the 10th: " + l, 5, l.size());
        assertTrue("(d) " + l, l.get(4).contains("keeps stopping: 10 stops in a row"));
    }
}
