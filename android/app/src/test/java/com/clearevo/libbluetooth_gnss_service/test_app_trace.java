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
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

// Trace log coverage (Dec 2026, owner: "the log must point out what went wrong"). Each test
// simulates one Java-side failure and checks the trace says what happened. All failed before
// app_trace / the crash handler / the scrubber existed.
public class test_app_trace {

    File trace;
    Thread.UncaughtExceptionHandler saved_default;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        saved_default = Thread.getDefaultUncaughtExceptionHandler();
    }

    @After
    public void close_trace() throws Exception {
        Thread.setDefaultUncaughtExceptionHandler(saved_default);
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        trace.delete();
    }

    String text() throws Exception {
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    // J1: an exception nobody caught on a worker thread killed the app with nothing in the trace
    // (only logcat, which users cannot share). Now the trace names the thread, the exception and
    // where it was thrown, and Android's own handler still runs after it.
    @Test
    public void j1_uncaught_exception_is_in_the_trace() throws Exception {
        final AtomicReference<Throwable> android_saw = new AtomicReference<>();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> android_saw.set(e)); // stands in for Android's
        Log.install_crash_handler();
        Log.install_crash_handler(); // twice: still one entry, and no loop into itself
        Thread t = new Thread(() -> {
            throw new IllegalStateException("rtcm queue index -1");
        }, "ntrip_reader");
        t.start();
        t.join(5000);
        String s = text();
        assertTrue(s, s.contains("CRASH"));
        assertTrue(s, s.contains("ntrip_reader"));
        assertTrue(s, s.contains("IllegalStateException: rtcm queue index -1"));
        assertTrue(s, s.contains("test_app_trace"));  // the frame it was thrown from
        assertEquals(s, 1, s.split("CRASH", -1).length - 1);
        assertNotNull("Android's handler must still run", android_saw.get());
    }

    // J2: Android killed the process during a session (low memory, the person swiping it away, a
    // native crash): the next start said nothing, so a log ended mid-session with no reason.
    // Now the start reports the unfinished session, when it was last alive, and Android's own
    // exit record (API 30+), each exit once.
    @Test
    public void j2_killed_session_is_reported_at_the_next_start() {
        final long start = 1_765_000_000_000L, alive = start + 3_600_000L, now = alive + 120_000L;
        String rec = app_trace.run_record(start, alive, true, "2026.12.061", 0);
        List<app_trace.exit_info> exits = Arrays.asList(
                new app_trace.exit_info(app_trace.REASON_LOW_MEMORY, alive + 5_000, 125, 0, "lmk"),
                new app_trace.exit_info(app_trace.REASON_CRASH_NATIVE, start - 86_400_000L, 100, 6, "older, logged before"));
        List<String> lines = app_trace.start_report(rec, exits, start - 1, now);
        String s = String.join("\n", lines);
        assertTrue(s, s.contains("previous run ended during a session without a stop"));
        assertTrue(s, s.contains("last alive " + Log.format(alive)));
        assertTrue(s, s.contains("2026.12.061"));
        assertTrue(s, s.contains("low memory"));
        assertTrue(s, s.contains("foreground service"));
        assertFalse("an exit already reported is not reported again: " + s, s.contains("older, logged before"));
        assertEquals(alive + 5_000, app_trace.last_exit_ts(exits, start - 1));

        // a session that was stopped: nothing to say about it
        String clean = app_trace.run_record(start, alive, false, "2026.12.061", 0);
        String c = String.join("\n", app_trace.start_report(clean, new ArrayList<>(), 0, now));
        assertFalse(c, c.contains("without a stop"));
        // garbage or a missing file is no crash and no claim
        assertTrue(app_trace.start_report("junk=\n\u0000", null, 0, now).isEmpty());
        assertTrue(app_trace.start_report(null, null, 0, now).isEmpty());
    }

    // J3: the receiver link stayed "connected" while no byte arrived (a Bluetooth stall, a
    // receiver that hung): the trace showed a session that simply stopped producing fixes. Now
    // the watch loop says when the data stopped and when it came back, once each, relays the
    // parser's own events (Rust diag) at once and its error counts in the heartbeat.
    @Test
    public void j3_silent_link_and_parser_trouble_are_logged() {
        final long S = 1_000_000_000L;
        app_trace.watch w = new app_trace.watch(0);
        final String[] diag = {"{\"v\":1,\"counts\":{},\"events\":[],\"events_dropped\":0}"};
        final List<String> out = new ArrayList<>();
        final long link_up = 1;
        long last_rx = 1;
        for (long t = 1; t <= 20 * 60; t++) {
            if (t <= 3 || t >= 20)
                last_rx = t * S;
            if (t == 10)
                diag[0] = "{\"v\":1,\"counts\":{\"nmea_ok\":40,\"nmea_checksum\":2},\"events\":[\"first nmea_checksum on GGA\"],\"events_dropped\":0}";
            else if (t > 10)
                diag[0] = "{\"v\":1,\"counts\":{\"nmea_ok\":10},\"events\":[],\"events_dropped\":0}";
            out.addAll(app_trace.watch_step(w, t * S, link_up * S, last_rx, () -> diag[0], () -> "up"));
        }
        String s = String.join("\n", out);
        assertEquals(s, 1, count(s, "no data from the receiver for 5 s"));
        assertEquals(s, 1, count(s, "data from the receiver again after 17 s"));
        assertEquals(s, 1, count(s, "parser: first nmea_checksum on GGA"));
        assertTrue(s, s.contains("nmea_checksum=2"));
        assertEquals("one heartbeat in 20 min: " + s, 1, count(s, "hb: "));
        // a line per change, not per tick: the 20 minutes wrote only these
        assertTrue(s, out.size() <= 5);
        // no link: silence is not a stall
        app_trace.watch idle = new app_trace.watch(0);
        List<String> none = new ArrayList<>();
        for (long t = 1; t <= 60; t++)
            none.addAll(app_trace.watch_step(idle, t * S, 0, 0, () -> diag[0], () -> "up"));
        assertFalse(String.join("\n", none), String.join("\n", none).contains("no data"));
    }

    // J4: what users share must not hold where they were or their receiver's address. Android's
    // setTestProviderLocation error quotes the whole Location; exceptions and NMEA errors quote
    // sentences; connect lines named the Bluetooth address.
    @Test
    public void j4_trace_holds_no_position_or_address() throws Exception {
        Log.d("t", "setTestProviderLocation: IllegalArgumentException: Incomplete location object, missing timestamp or accuracy? Location[gps 13.756331,100.501765 hAcc=5.0 et=+1d2h alt=12.0]");
        Log.d("t", "connecting to: 00:1A:7D:DA:71:13");
        Log.d("t", "parse failed: $GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,47.0,M,,*47 and !AIVDM,1,1,,A,15M67,0*1C");
        Log.d("t", "fix lat=13.756331 lon: 100.501765 \"latitude\":13.75, \"longitude\":100.50");
        String s = text();
        for (String leak : new String[]{"13.756", "100.501", "00:1A:7D:DA", "4807.038", "01131", "15M67", "13.75", "100.50"})
            assertFalse(leak + " in: " + s, trace_leak.holds(s, leak));
        assertTrue(s, s.contains("..:71:13"));  // still tells two receivers apart
        assertTrue(s, s.contains("$GPGGA,"));   // which sentence, not what it said
        assertTrue(s, s.contains("Location["));
    }

    static int count(String s, String what) {
        return s.split(java.util.regex.Pattern.quote(what), -1).length - 1;
    }
}
