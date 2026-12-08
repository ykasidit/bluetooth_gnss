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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

// Review round "log 9" of the trace-log work (commit f5dbaca), Java side. What round L8
// changed was read and run: Log.always, gga_only_reset (a retry keeps the fix state, the
// NTRIP failure and the counts), the connect thread's catch (m_link_up_ns), connect_ntrip
// (the caller's switch, the link's switch shared), and app_trace's stall_told / lasting
// stop / "steady again" lines.
// l9_j1, l9_j1b, l9_j2, l9_j2b and l9_j3 FAIL on f5dbaca at their last assertion; the
// l9_checked_* tests PASS and record what was found right. Production code is not changed.
public class test_review_log9 {

    File trace;
    final List<AutoCloseable> to_close = new ArrayList<>();
    final List<bluetooth_gnss_service> to_stop = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l9", ".txt");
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

    static final long S = 1_000_000_000L;
    static final long NIGHT_NS = 8 * 3600 * S;

    test_review_log7.svc_l7 svc() throws Exception {
        final test_review_log7.svc_l7 s = test_review_log7.svc();
        to_stop.add(s);
        return s;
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

    static List<String> after(List<String> link, long secs) {
        final List<String> later = new ArrayList<>();
        for (String l : link)
            if (Long.parseLong(l.substring(0, l.indexOf(' '))) > secs)
                later.add(l);
        return later;
    }

    // L9-J1  bluetooth_gnss_service.java:852-865 (gga_only_reset: since L8 a try made while
    // m_link_last_fail is set keeps m_fix_state / m_fix_prev / m_fix_state_ns /
    // m_fix_flapping / m_gga_only_told) with :1296-1301 (the connect thread's catch: a link
    // that drops within a minute of coming up stores LINK_DROP_KEY - also on a session's
    // FIRST link, which was not a retry) and :822-829 (note_fix_state: the same state as the
    // one kept writes nothing).
    // L8 wanted "a retry of a failed link keeps what it already told" for a link that drops
    // on every pass. But the failure memory has no age: it lasts until a link holds a minute
    // or the person starts a session, so with auto-reconnect it spans the whole outage that
    // follows a short link. The fix state told on that short link is then "already told"
    // for the link that comes up hours later.
    // Scenario: the car tablet with auto-reconnect (the largest group; the app started at
    // boot or its task swiped away, so no screen writes its "send state:" lines). In the
    // evening the receiver gets power for some seconds once more (ignition off and on, the
    // person checking it works): the link comes up, "position: valid fix, ..." is written,
    // and it drops within the minute. The receiver is off all night: quiet, counted tries.
    // In the morning the link comes up and holds for the whole drive. The trace of the
    // morning says "link: connected after failing with ..." and "link: up for a minute
    // after failing with ..." and not one word about the fix - the very thing round L8-J1
    // was about - because the state equals the one told last evening. Whether a fix came
    // and whether Android took it this morning is not in the log the person shares.
    // Rule: "Log every state change" (the link went away for a night: its fix state was
    // "nothing" in between); L8-J1.
    // The real service through connect(args), the real connect thread, stream_conn, its
    // reader, the Rust parser and on_read_object. The night is simulated by moving the
    // monotonic stamps the service keeps (m_fix_state_ns, m_link_came_ns) eight hours back.
    @Test
    public void l9_j1_a_link_that_comes_up_after_a_night_of_retries_says_what_became_of_its_fixes() throws Exception {
        final test_review_log7.svc_l7 svc = svc();
        final int port = test_review_log6.closed_port();
        final HashMap<String, Object> args = test_review_log7.tcp_args(port);

        // evening: the session's link comes up, sends fixes for 0.8 s and drops
        final test_review_log8.nmea_receiver evening = new test_review_log8.nmea_receiver(port, 800);
        to_close.add(evening);
        svc.m_link_last_fail = null; // as onStartCommand: the person's start
        pass_until_down(svc, args);
        assertEquals("premise: the evening link reached the receiver", 1, evening.accepted.get());
        final int told = svc.m_fix_state;
        assertTrue("premise: the evening link told its fix state: [" + text() + "]", told != 0 && text().contains("position: "));
        assertEquals("premise: it dropped within a minute: a failure, quiet retries from here", bluetooth_gnss_service.LINK_DROP_KEY, svc.m_link_last_fail);
        evening.close();

        // the night: the receiver is off, every pass fails
        for (int i = 0; i < 3; i++)
            pass_until_down(svc, args);
        assertNotNull("premise: still retrying after a failure", svc.m_link_last_fail);
        assertEquals("premise: the retries kept the fix state told in the evening (L8)", told, svc.m_fix_state);
        svc.m_fix_state_ns -= NIGHT_NS;
        svc.m_link_came_ns -= NIGHT_NS;

        // morning: the receiver is on again, the link comes up and holds
        final test_review_log8.nmea_receiver morning = new test_review_log8.nmea_receiver(port, 0);
        to_close.add(morning);
        final int from = text().length();
        svc.connect(args);
        for (int i = 0; i < 500 && !(svc.is_bt_connected() && svc.m_last_rx_ns != 0); i++)
            Thread.sleep(10);
        assertTrue("premise: the link is up and bytes arrive", svc.is_bt_connected() && svc.m_last_rx_ns != 0);
        Thread.sleep(500); // five epochs
        assertTrue("premise: the link-up was written: [" + text().substring(from) + "]", text().substring(from).contains("link: connected after failing with"));
        svc.m_link_up_ns -= bluetooth_gnss_service.LINK_STEADY_NS + S;
        svc.m_link_came_ns -= bluetooth_gnss_service.LINK_STEADY_NS + S;
        svc.link_steady(System.nanoTime());
        assertTrue("premise: the steady line is written: [" + text().substring(from) + "]", text().substring(from).contains("link: up for a minute after failing with"));
        Thread.sleep(500);
        assertTrue("premise: the link is still up and its fixes are judged", svc.is_bt_connected() && svc.m_fix_state != 0);

        final String s = text().substring(from);
        assertTrue("the receiver was off for a night after a link that lasted under a minute; this morning's link holds and sends a valid"
                + " fix ten times a second (fix state " + svc.m_fix_state + ": 1 = no fix, 2 = sent, 3 = not taken by Android), but the"
                + " trace of this link has no \"position:\" line and will not get one while the state stays as it is: the state told on"
                + " last evening's link was kept through every retry of the night. All the trace has for this link: ["
                + s.trim().replace("\n", " | ") + "]", s.contains("position: "));
    }

    // L9-J1b  the same kept state, read by the clock: bluetooth_gnss_service.java:822-827
    // (note_fix_state: "steady for 30 s" = now - m_fix_state_ns >= FIX_STEADY_NS while
    // m_fix_flapping) with :852-865 (a retry keeps m_fix_flapping and m_fix_state_ns).
    // A receiver at the edge of a fix: the fix comes and goes (counted), then the link
    // drops within a minute of coming up. When the link is back - half a minute or a night
    // later - the first fix of the new link has the state the old link ended in, and the
    // time the link was down counts as time the fix "held": at that first fix the trace
    // says "position: valid fix, sent to Android (steady for 30 s after the fix came and
    // went)". Nothing was steady: no fix was sent for the whole outage, and this is the new
    // link's first sentence.
    // The service's own methods in the order the connect thread, connect() and
    // on_read_object call them; the mock result is handed in (no Android here).
    @Test
    public void l9_j1b_the_time_a_link_was_down_is_not_time_a_fix_held_steady() throws Exception {
        final test_review_log7.svc_l7 svc = svc();
        svc.m_link_last_fail = null; // the person's start
        svc.gga_only_reset();
        svc.note_fix_state(false, false); // no fix yet
        svc.note_fix_state(true, true); // the fix comes
        svc.note_fix_state(false, false); // and goes: counted from here
        svc.note_fix_state(true, true);
        assertTrue("premise: the fix comes and goes, counted", svc.m_fix_flapping && text().contains(bluetooth_gnss_service.FIX_FLAP_KEY));
        // the link drops within its first minute (the connect thread's catch), the retries keep the state
        svc.m_link_last_fail = bluetooth_gnss_service.LINK_DROP_KEY;
        svc.gga_only_reset(); // connect() of the next pass
        svc.m_fix_state_ns -= NIGHT_NS; // the receiver was off for the night
        svc.gga_only_reset(); // the pass that connects
        final int from = text().length();
        svc.note_fix_state(true, true); // the first fix of the new link
        final String s = text().substring(from);
        assertFalse("the first fix of a link that came up after eight hours without one is written as a fix that held: ["
                + s.trim() + "]", s.contains("steady for 30 s"));
    }

    // L9-J2  app_trace.java:249-254 (watch_step, round L8's "steady again" line: written
    // when no stop BEGAN - was called - within STALL_EPISODE_NS of the last stop's end; a
    // stop is called only stall_after() after its last byte, 5 s for a fast receiver, and
    // the line then sets w.stalls = 0) with :236 (the episode test for the next stop uses
    // the stop's first silent moment: since - stall_end_ns <= STALL_EPISODE_NS).
    // The two disagree: a stop whose silence began 55-60 s after the last one ended is
    // inside the episode by :236, but at 60 s it is not "called" yet, so :249 writes "data
    // from the receiver steady again for 60 s, after N stops in a row" - while the data have
    // already been silent for up to 5 s - and forgets the count. The stop that follows is
    // then "the first" again and written in full, and so is the next; the third is counted,
    // and the cycle starts over: five lines for every three stops, for good, where rounds
    // L7 / L8 wanted one line at the 10th, 100th... stop.
    // Scenario: a 10 Hz receiver whose data stop for 8 s about once a minute (a receiver
    // that restarts its output every minute, a Bluetooth link that renegotiates on a
    // schedule, a logger flushing): 57 s of data, 8 s of silence, for the whole session.
    // Rule: "a repeating failure is one line per change plus a count"; a line that says
    // "steady again" must be true.
    // Pure: the watch loop's own step on a simulated clock, one tick a second for an hour.
    @Test
    public void l9_j2_stops_once_a_minute_stay_one_counted_episode_and_are_never_called_steady() {
        final int secs = 3600;
        // from 101 s: 8 s silent, 57 s of data, and again
        final List<String> link = test_review_log7.watch_hour(t -> t <= 100 || (t - 101) % 65 >= 8, secs);
        assertTrue("premise: the first two stops are written in full: " + link, link.size() >= 4
                && link.get(0).contains("no data from the receiver") && link.get(1).contains("data from the receiver again")
                && link.get(2).contains("no data from the receiver") && link.get(3).contains("data from the receiver again"));
        int steady = 0;
        for (String l : link)
            if (l.contains("steady again"))
                steady++;
        final int stops = (secs - 100) / 65;
        assertTrue("a 10 Hz receiver stopped for 8 s after every 57 s of data, " + stops + " times in the hour, never 60 s without a stop;"
                + " the trace says " + steady + " times that its data were \"steady again for 60 s\" (each time 4 s into the next"
                + " stop) and starts the count again each time: " + link.size() + " lines for " + stops + " stops, where the"
                + " first two stops and a count at the 10th would be 5: " + link, steady == 0 && link.size() <= 8);
    }

    // L9-J2b  the same two lines for a receiver with a slow rhythm, where the window is not
    // 5 s but most of the minute: stall_after() is 2 x rhythm + 1 s (21 s at one burst
    // every 10 s), so a stop that begins 39-60 s after the last one ended is not called yet
    // at 60 s. A receiver set to one fix every 10 s that misses four bursts out of every
    // nine (bursts for 40 s, then 50 s without one - a logger on a poor link) is told
    // "steady again for 60 s" 20 s into each silence, and the count never gets anywhere.
    @Test
    public void l9_j2b_a_slow_receiver_that_keeps_stopping_is_not_called_steady_inside_a_stop() {
        final int secs = 3600;
        // one burst every 10 s until 100 s; then cycles of 90 s: bursts at +0 .. +40, none until +90
        final List<String> link = test_review_log7.watch_hour(t -> t % 10 == 0 && (t <= 100 || (t - 100) % 90 <= 40), secs);
        assertTrue("premise: the first two stops are written in full: " + link, link.size() >= 4
                && link.get(0).contains("no data from the receiver") && link.get(1).contains("data from the receiver again")
                && link.get(2).contains("no data from the receiver") && link.get(3).contains("data from the receiver again"));
        int steady = 0;
        for (String l : link)
            if (l.contains("steady again"))
                steady++;
        final int stops = (secs - 100) / 90;
        assertTrue("a receiver with one burst every 10 s went silent for 50 s after every fifth burst, " + stops + " times in the hour;"
                + " the trace says " + steady + " times that its data were \"steady again for 60 s\", each time 20 s into a silence, and"
                + " starts the count again each time: " + link.size() + " lines for " + stops + " stops: " + link,
                steady == 0 && link.size() <= 10); // two episodes (a 120 s clean stretch splits them) of 4 lines + a count
    }

    // L9-J3  app_trace.java:255-259 (watch_step: "data from the receiver again after N s"
    // is written only when w.stalls <= 2) with :243-248 (round L8: a counted stop that
    // lasts STALL_EPISODE_NS is written, "no data from the receiver for 60 s (link still
    // up), after N shorter stops").
    // The stop L8 made visible has no end in the trace. If the data come back and run
    // clean for a minute, "steady again for 60 s" follows and the reader can work the time
    // out; but this is a link whose data keep stopping, and when they go on stopping the
    // stop's end is counted like the short ones: nothing is written until the count
    // reaches 10 or 100. The trace then says "no data for 60 s" about a stop that lasted
    // ten minutes, and nothing says it ever ended, or how long it was.
    // Scenario: field mapping with the receiver on a pole, the tablet at the edge of
    // Bluetooth range: three short stops, then ten minutes without a byte (link still up),
    // then the data are back, stopping for 6 s every 16 s as before. The person reports
    // "the position froze for ten minutes": the log shows a 60 s stop and no return.
    // Rule: "Log every state change" - a stop that was written has its end written, as
    // the first two stops of an episode have.
    // Pure: the watch loop's own step on a simulated clock.
    @Test
    public void l9_j3_a_long_stop_that_was_written_has_its_end_written_while_the_stops_go_on() {
        // data until 100 s; three stops of 6 s, 10 s of data between; silent 149-748; then 10 s data / 6 s silent for good
        final long back = 749;
        final List<String> link = test_review_log7.watch_hour(t -> t <= 100 || (t <= 148 ? (t - 101) % 16 >= 6 : t >= back && (t - back) % 16 < 10), 3600);
        String told = null;
        for (String l : link)
            if (l.contains("no data from the receiver for 60 s") && l.contains("shorter stops"))
                told = l;
        assertNotNull("premise: the long stop is written once it has lasted a minute (L8-J3): " + link, told);
        final List<String> later = after(link, back - 1);
        boolean ended = false;
        for (String l : later)
            ended |= l.contains("data from the receiver again after");
        assertTrue("the trace says [" + told + "]; the stop lasted 600 s and the data came back at " + back + " s, stopping every 16 s"
                + " as before. No line says the stop ended or how long it was; all the trace has after it for the rest of the hour: "
                + later, ended);
    }

    // a try that reported connected and then hangs in connect() (a name lookup, a write that
    // blocks) until the test lets it fail; close() cannot stop it
    static final class up_then_stuck implements gnss_link {
        final bluetooth_gnss_service svc;
        final java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);

        up_then_stuck(bluetooth_gnss_service svc) {
            this.svc = svc;
        }

        @Override
        public void connect() throws Exception {
            svc.on_rfcomm_connected();
            final long t0 = System.nanoTime();
            while (System.nanoTime() - t0 < 20 * S) {
                try {
                    if (go.await(1, java.util.concurrent.TimeUnit.SECONDS))
                        break;
                } catch (InterruptedException ignored) {
                    // close() interrupts: this try does not notice
                }
            }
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

    // Checked and found right on f5dbaca (PASSES), the round's questions about the kept
    // state and the catch:
    // (a) a state that is different on the retried link is written: a link that told
    //     "valid fix, sent" and dropped within its minute comes back with no fix - after the
    //     old state held 30 s the new one is written in full (on a quiet thread too); when
    //     it changes sooner it is the counted "comes and goes" line, written the first time;
    // (b) the person's (or boot's / another app's) start - onStartCommand when no link is
    //     busy sets m_link_last_fail = null before gga_only_reset - forgets the state: the
    //     same state is written again on the new session's first fix;
    // (c) a connect thread that ends after a newer link came up (a try that reported
    //     connected, hung, and failed late) does not zero the newer link's m_link_up_ns:
    //     the generation is checked first, and link_steady() still ends the newer link's
    //     failure memory a minute after it came up.
    @Test
    public void l9_checked_a_different_state_is_written_a_new_start_forgets_and_an_old_thread_zeroes_nothing() throws Exception {
        final test_review_log7.svc_l7 svc = svc();
        svc.m_link_last_fail = null;
        svc.gga_only_reset();
        svc.note_fix_state(true, true);
        svc.m_link_last_fail = bluetooth_gnss_service.LINK_DROP_KEY;
        svc.m_link_came_ns = System.nanoTime(); // the dropped link came up moments ago (L9-J1: the state is kept only then)
        svc.gga_only_reset(); // the retry's connect()
        // (a) the retried link has no fix; the old state is 40 s old
        svc.m_fix_state_ns -= 40 * S;
        int from = text().length();
        final AtomicBoolean q = Log.set_quiet(true); // as the retried link's reader thread
        try {
            svc.note_fix_state(false, false);
            svc.note_fix_state(false, false);
        } finally {
            Log.set_quiet(false);
        }
        assertTrue("the switch was this thread's", q.get());
        String s = text().substring(from);
        assertEquals("(a) written once: [" + s + "]", 1, test_review_log6.lines(s));
        assertTrue("(a) [" + s + "]", s.contains("position: no valid fix from the receiver, nothing sent"));
        // the fix is back 5 s later: comes and goes, the first time in full
        svc.m_fix_state_ns -= 5 * S;
        from = text().length();
        svc.note_fix_state(true, true);
        s = text().substring(from);
        assertTrue("(a) counted, with the state it is in now: [" + s + "]", s.contains(bluetooth_gnss_service.FIX_FLAP_KEY) && s.contains("now: sent")); // L23: the flap line names the state in one word

        // (b) the next start
        svc.m_link_last_fail = null; // onStartCommand, not busy
        svc.gga_only_reset();
        assertEquals("(b) the fix state is forgotten", 0, svc.m_fix_state);
        assertFalse("(b) and the counting", svc.m_fix_flapping);
        from = text().length();
        svc.note_fix_state(true, true);
        s = text().substring(from);
        assertTrue("(b) the new session says what became of its fixes: [" + s + "]", s.contains("position: valid fix, sent to Android") && !s.contains("comes and goes"));

        // (c) a try reports connected and hangs; the person stops it and starts again; the new link comes up
        final int port = test_review_log6.closed_port();
        final HashMap<String, Object> args = test_review_log7.tcp_args(port);
        final up_then_stuck old = new up_then_stuck(svc);
        svc.next_link = old;
        svc.connect(args);
        final Thread old_thread = svc.m_connect_thread;
        for (int i = 0; i < 500 && svc.m_link_up_ns == 0; i++)
            Thread.sleep(10);
        assertTrue("premise: the old try reported connected", svc.m_link_up_ns != 0);
        svc.close(); // Disconnect: the old thread does not notice
        Thread.sleep(50);
        assertTrue("premise: the old thread lives on", old_thread.isAlive());
        svc.next_link = null;
        final test_review_log8.nmea_receiver rx = new test_review_log8.nmea_receiver(port, 0);
        to_close.add(rx);
        svc.m_link_last_fail = "link: IOException: refused"; // the new link is a retry of a failure
        svc.connect(args);
        for (int i = 0; i < 500 && !(svc.is_bt_connected() && svc.m_link_up_ns != 0); i++)
            Thread.sleep(10);
        assertTrue("premise: the new link is up", svc.is_bt_connected() && svc.m_link_up_ns != 0);
        final long up = svc.m_link_up_ns;
        from = text().length();
        old.go.countDown(); // the old try fails now
        old_thread.join(5000);
        assertFalse("premise: the old thread ended", old_thread.isAlive());
        Thread.sleep(60);
        assertEquals("(c) the newer link's up time is untouched", up, svc.m_link_up_ns);
        svc.link_steady(up + bluetooth_gnss_service.LINK_STEADY_NS + S);
        assertEquals("(c) and it still ends the failure after its minute", null, svc.m_link_last_fail);
    }

    // Checked and found right on f5dbaca (PASSES), the NTRIP try that shares the link's
    // switch: the link comes up on a quiet retry, its first GGA starts the NTRIP try from
    // the quiet reader thread, the caster accepts. (a) The try's threads write under the
    // link's own switch (m_ntrip_quiet is m_link_quiet), nothing of the NTRIP start is
    // written; (b) the link is still quiet after connect_ntrip (the caller's switch was
    // restored); (c) link_steady() a minute later lifts both at once; (d) the caster then
    // ends the stream: the loss is written. It cannot stay quiet for good: the NTRIP
    // stream lives only as long as its link (close() ends it), and a link that is up has
    // its switch lifted at its minute by the watch loop, whatever the NTRIP side did.
    @Test
    public void l9_checked_an_ntrip_stream_started_from_a_quiet_link_is_loud_once_the_link_held_a_minute() throws Exception {
        final test_review_log7.svc_l7 svc = svc();
        final int port = test_review_log6.closed_port();
        final test_review_log4.caster caster = new test_review_log4.caster(n -> test_review_log4.OK);
        to_close.add(caster);
        final HashMap<String, Object> args = test_review_log7.tcp_args(port);
        args.put(bluetooth_gnss_service.NTRIP_ARG_HOST, "127.0.0.1");
        args.put(bluetooth_gnss_service.NTRIP_ARG_PORT, String.valueOf(caster.port()));
        args.put(bluetooth_gnss_service.NTRIP_ARG_MOUNTPOINT, "MP");
        args.put(bluetooth_gnss_service.NTRIP_ARG_USER, "user");
        args.put(bluetooth_gnss_service.NTRIP_ARG_PASS, "pw");
        args.put(bluetooth_gnss_service.NTRIP_ARG_DISABLE, false);
        svc.m_link_last_fail = null;
        for (int i = 0; i < 3; i++)
            pass_until_down(svc, args);
        assertNotNull("premise: retrying after a failure (quiet)", svc.m_link_last_fail);

        final test_review_log8.nmea_receiver rx = new test_review_log8.nmea_receiver(port, 0);
        to_close.add(rx);
        svc.last_ntrip_connect_retry = 0;
        final int from = text().length();
        svc.connect(args);
        caster.wait_conns(1);
        final Thread nt = svc.m_ntrip_connecting_thread;
        assertNotNull("premise: an NTRIP try was started", nt);
        nt.join(5000);
        for (int i = 0; i < 300 && !svc.is_ntrip_connected(); i++)
            Thread.sleep(10);
        assertTrue("premise: link and stream are up", svc.is_bt_connected() && svc.is_ntrip_connected());
        Thread.sleep(200);
        final AtomicBoolean link_q = svc.m_link_quiet;
        assertNotNull("premise: the link has a switch", link_q);
        assertTrue("(a) the stream's threads share the link's switch", svc.m_ntrip_quiet == link_q);
        assertTrue("(b) the link is still quiet in its first minute", link_q.get());
        String s = text().substring(from);
        assertFalse("(a) nothing of the NTRIP start is written in the quiet minute: [" + s + "]", s.contains("connect_ntrip") || s.contains("caster answered"));

        svc.m_link_up_ns -= bluetooth_gnss_service.LINK_STEADY_NS + S;
        svc.m_link_came_ns -= bluetooth_gnss_service.LINK_STEADY_NS + S;
        svc.link_steady(System.nanoTime());
        assertFalse("(c) one switch, lifted for the link and its NTRIP stream", link_q.get() || svc.m_ntrip_quiet.get());

        final int before_drop = text().length();
        svc.m_ntrip_up_ns -= bluetooth_gnss_service.NTRIP_STEADY_NS + S; // the stream has been up for over a minute
        caster.last().close();
        for (int i = 0; i < 500 && svc.is_ntrip_connected(); i++)
            Thread.sleep(10);
        Thread.sleep(200);
        s = text().substring(before_drop);
        assertTrue("(d) the stream's end is written: [" + s + "]", s.contains("on_target_tcp_disconnected()") && s.contains("m_conn_state_watcher ending with exception"));
    }

    // Checked and found right on f5dbaca (PASSES), the stall episode's new lines:
    // (a) a counted stop that lasts is written once, however long it lasts (no line per
    //     tick, none at the next minute);
    // (b) "steady again" is written once per episode, and a stop a clean minute later is
    //     written in full again;
    // (c) a stop that was written at its start (one of the first two) and then lasts is
    //     not written a second time by the lasting-stop branch.
    @Test
    public void l9_checked_the_lasting_stop_and_the_steady_line_are_written_once() {
        // (a) three short stops, then silent for good
        List<String> l = test_review_log7.watch_hour(t -> t <= 100 || (t <= 148 && (t - 101) % 16 >= 6), 3600);
        final List<String> later = after(l, 148);
        assertEquals("(a) one line for the stop that does not end: " + later, 1, later.size());
        assertTrue("(a) " + later, later.get(0).contains("no data from the receiver for 60 s") && later.get(0).contains("after 3 shorter stops"));

        // (b) four stops, clean for the rest; then one more stop at 2000 s
        l = test_review_log7.watch_hour(t -> t <= 100 || (t <= 164 ? (t - 101) % 16 >= 6 : t < 2000 || t > 2007), 3600);
        int steady = 0;
        for (String x : l)
            if (x.contains("steady again"))
                steady++;
        assertEquals("(b) once: " + l, 1, steady);
        assertEquals("(b) two stops in full, the end of the episode, the later stop in full: " + l, 7, l.size());
        assertTrue("(b) " + l, l.get(5).contains("no data from the receiver for 5 s") && l.get(6).contains("data from the receiver again after 9 s"));

        // (c) the first stop of a link lasts ten minutes
        l = test_review_log7.watch_hour(t -> t <= 100 || t > 700, 3600);
        assertEquals("(c) its start and its end: " + l, 2, l.size());
        assertTrue("(c) " + l, l.get(0).contains("no data from the receiver for 5 s") && l.get(1).contains("data from the receiver again after 601 s"));
    }
}
