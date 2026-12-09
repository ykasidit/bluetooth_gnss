package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

// Review round "log 3" of the trace-log work (commit 4b1b5d1). Each test is one case where
// personal information still reaches the trace, where the trace says nothing (or the wrong
// thing) about a state worth knowing, or where a repeating state floods it. Every test FAILS on
// 4b1b5d1; production code is not changed here.
public class test_review_log3 {

    File trace;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l3", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
    }

    @After
    public void close_trace() throws Exception {
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.logObserver = null;
        trace.delete();
    }

    String text() throws Exception {
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    static int count(String s, String what) {
        int n = 0;
        for (int i = s.indexOf(what); i >= 0; i = s.indexOf(what, i + 1))
            n++;
        return n;
    }

    static int line_count(String s) {
        return s.isEmpty() ? 0 : s.split("\n").length;
    }

    static bluetooth_gnss_service service() throws Exception {
        return (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
    }

    // a local caster: answer(n) is what the n-th connection gets after the request's blank
    // line; hold = keep the connection open (a stream) instead of closing it
    static class caster implements AutoCloseable {
        final ServerSocket ss = new ServerSocket(0, 16, InetAddress.getLoopbackAddress());
        final java.util.function.IntFunction<String> answer;
        final boolean hold;
        final AtomicInteger conns = new AtomicInteger();
        final List<Socket> held = new ArrayList<>();
        final Thread acc = new Thread(this::serve, "fake_caster_l3");

        caster(java.util.function.IntFunction<String> answer, boolean hold) throws IOException {
            this.answer = answer;
            this.hold = hold;
            acc.setDaemon(true);
            acc.start();
        }

        void serve() {
            try {
                while (true) {
                    Socket c = ss.accept();
                    try {
                        InputStream is = c.getInputStream();
                        int b, run = 0;
                        while (run < 4 && (b = is.read()) >= 0)
                            run = (b == '\r' || b == '\n') ? run + 1 : 0;
                        OutputStream os = c.getOutputStream();
                        os.write(answer.apply(conns.incrementAndGet()).getBytes(StandardCharsets.US_ASCII));
                        os.flush();
                        if (hold) {
                            synchronized (held) {
                                held.add(c);
                            }
                        } else {
                            c.close();
                        }
                    } catch (IOException e) {
                        if (ss.isClosed())
                            return;
                    }
                }
            } catch (Exception e) {
                // closed at the end of the test
            }
        }

        int port() {
            return ss.getLocalPort();
        }

        @Override
        public void close() throws IOException {
            ss.close();
            synchronized (held) {
                for (Socket s : held)
                    s.close();
            }
        }
    }

    static void ntrip_try(bluetooth_gnss_service svc, int port, String pass) throws Exception {
        svc.connect_ntrip("127.0.0.1", port, "MP", "user", pass);
        final Thread t = svc.m_ntrip_connecting_thread;
        assertNotNull("premise: the try runs on the service's NTRIP thread", t);
        t.join(10000);
        assertFalse("premise: the try ended", t.isAlive());
    }

    // L3-J1  bluetooth_gnss_service.java:577-581 (fail_key: class + the message's first 120
    // chars, numbers and all) with :625-631 (a key that differs from m_ntrip_last_fail is a
    // "new" failure: Log.repeat writes its full text) and :584 (quiet only hides the lines
    // inside connect()).
    // Scenario: the caster is down or unreachable (base off, mobile data without a route, a
    // wrong port) on a tablet that runs for days. Android's connect failures name the phone's
    // own ephemeral port, which is a new number at every try (libcore IoBridge.connectErrno ->
    // createMessageForException: "failed to connect to HOST/IP (port P) from /LOCAL (port N)
    // after Tms: ..."). So every 10 s retry has a key never seen before: the L2-J4 limiter never
    // counts, and each retry writes the whole exception with its stack again (8640 a day).
    // Part 1 is the key for two such messages; part 2 drives the real retry path with a caster
    // whose refusal line carries a changing number (the JVM's own connect errors have no port).
    @Test
    public void l3_j1_an_ntrip_failure_whose_text_carries_a_changing_number_is_still_one_failure() throws Exception {
        final String a = bluetooth_gnss_service.fail_key(new java.net.ConnectException(
                "failed to connect to caster.example.com/203.0.113.7 (port 2101) from /10.20.30.40 (port 41234) after 10000ms: isConnected failed: ECONNREFUSED (Connection refused)"));
        final String b = bluetooth_gnss_service.fail_key(new java.net.ConnectException(
                "failed to connect to caster.example.com/203.0.113.7 (port 2101) from /10.20.30.40 (port 41236) after 10000ms: isConnected failed: ECONNREFUSED (Connection refused)"));
        final bluetooth_gnss_service svc = service();
        final int tries = 10;
        int first = 0;
        try (caster c = new caster(n -> "HTTP/1.1 503 Service Unavailable, " + (40 + n) + " clients waiting\r\n\r\n", false)) {
            for (int i = 0; i < tries; i++) {
                ntrip_try(svc, c.port(), "pw");
                if (i == 0)
                    first = line_count(text());
            }
        }
        final String s = text();
        final int rest = line_count(s) - first;
        assertTrue("premise: the refusal is in the trace: " + s, s.contains("503"));
        assertTrue("the same refusal with a number that changes per try: " + first + " trace lines the first time, then " + rest
                        + " more for the next " + (tries - 1) + " tries (" + (rest / (tries - 1)) + " each, every 10 s = "
                        + (rest / (tries - 1) * 8640) + " lines a day)", rest <= (tries - 1) * 3);
        assertEquals("the same connect failure, only the phone's own port differs: two keys, so never counted as a repeat", a, b);
    }

    // L3-J2  Log.java:148-165 (mask_ipv6 masks a match only when it has "::" or a hex letter).
    // Scenario: Android prints IPv6 addresses the way java.net.Inet6Address does - all eight
    // groups, never "::" - so the "::" rule does not help there, and an address whose groups
    // are all decimal digits has no letter either. Static server addresses are often like that
    // (2001:4860:4860:0:0:0:0:8888 is one in public use); a person's own caster or network
    // receiver given a static address in their prefix (..:1234:0:0:0:2) is the same shape. The
    // connect failure then puts that host, in full, into the trace the person shares.
    @Test
    public void l3_j2_an_ipv6_host_written_without_letters_is_masked() {
        final String s = Log.scrub("start_connecting_thread exception: java.net.ConnectException: failed to connect to /2403:6200:8830:1234:0:0:0:2 (port 5000)"
                + " from /2403:6200:8830:1234:0:0:0:15 (port 40122) after 10000ms: isConnected failed: ECONNREFUSED (Connection refused)");
        final String t = Log.scrub("connect() exception: java.net.SocketTimeoutException: failed to connect to /2001:4860:4860:0:0:0:0:8888 (port 2101) after 10000ms");
        assertFalse("premise: a time is not an address", Log.scrub("at 12:34:56 the link dropped").contains("(ip)"));
        assertFalse("an IPv6 host on the person's network is in the trace: " + s, s.contains("6200:8830") || s.contains("1234:0:0"));
        assertFalse("an IPv6 host is in the trace: " + t, t.contains("4860:4860"));
    }

    // L3-J3  bluetooth_gnss_service.java:575 (m_ntrip_last_fail: set at a failure, cleared only
    // by a success) with :584/:614 (again -> quiet), :631 (Log.repeat: the 2nd..9th time
    // writes nothing) and :632 (again -> no toast). Nothing resets it when a session starts
    // (:196-200 onStartCommand, :289-293 connect(): gga_only_reset() only). The activity keeps
    // the service instance bound, so the next session runs on the same object.
    // Scenario: the caster refuses the account (wrong password). The person disconnects,
    // corrects the password in Settings - mistyped again, or the account is the problem - and
    // connects. The new session's NTRIP try is treated as "the same failure again": no
    // "connect_ntrip" lines, nothing from connect(), no exception, no toast. Its trace says
    // nothing at all about corrections, and neither does the screen. A new session must say
    // what happened in it.
    @Test
    public void l3_j3_a_new_session_whose_ntrip_fails_as_before_still_says_so() throws Exception {
        final bluetooth_gnss_service svc = service();
        try (caster c = new caster(n -> "HTTP/1.1 401 Unauthorized\r\n\r\n", false)) {
            ntrip_try(svc, c.port(), "wrnog");
            final String one = text();
            assertTrue("premise: the first session's refusal is in the trace: " + one, one.contains("401"));
            svc.gga_only_reset(); // what a new session resets (onStartCommand / connect())
            Log.d("btgnss", "connect(): a new session starts here");
            ntrip_try(svc, c.port(), "wrong");
            final String two = text().substring(one.length());
            assertTrue("the new session's NTRIP try was refused again and its trace says only: [" + two.trim() + "]",
                    two.contains("401") || two.toLowerCase().contains("ntrip") && two.toLowerCase().contains("again"));
        }
    }

    // L3-J4  Log.java:205 (m_repeats: one static table for the process) with app_trace.java:167-
    // 180 (repeat_line: nothing between the 1st and the 10th, the 10th and the 100th ...) and no
    // Log.repeat_reset at a session's start or end (only "rtcm dropped" and the NTRIP key are
    // ever reset).
    // Scenario: the receiver log is on and its storage fails (SD card pulled). Session 1 writes
    // the failure once. The person reconnects the next morning - same process, the car tablet
    // never restarts the app: the failure is still there, and this session's trace has no line
    // about it until the count reaches the next power of ten (the 100th, 1000th, 10000th read
    // since yesterday). Same for the mock-set, broadcast and CSV keys. The first occurrence in
    // a session is a change and must be written.
    @Test
    public void l3_j4_a_failure_that_repeated_in_the_last_session_is_written_again_in_a_new_one() throws Exception {
        final String msg = "write failed: ENOSPC (No space left on device)";
        Log.repeat_reset("log_bt_rx IOException: " + msg);
        final bluetooth_gnss_service svc = service();
        test_review_ux3.set(svc, "logfile_folder", trace.getParentFile());
        test_review_ux3.set(svc, "m_log_bt_rx_log_uri", "on");
        final OutputStream broken = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException(msg);
            }
        };
        final byte[] buf = "$GNGLL,,,,,,V,N*7A\r\n".getBytes(StandardCharsets.US_ASCII);
        test_review_ux3.set(svc, "m_log_bt_rx_fos", broken);
        for (int i = 0; i < 3; i++)
            svc.on_bt_rx(buf, buf.length);
        final String one = text();
        assertEquals("premise: session 1 wrote the failure once: " + one, 1, count(one, "log_bt_rx exception"));
        // the session ends and a new one starts, as close() and connect() do
        test_review_ux3.set(svc, "m_log_bt_rx_fos", null);
        svc.gga_only_reset();
        Log.d("btgnss", "connect(): a new session starts here");
        test_review_ux3.set(svc, "m_log_bt_rx_fos", broken);
        for (int i = 0; i < 3; i++)
            svc.on_bt_rx(buf, buf.length);
        final String two = text().substring(one.length());
        assertTrue("the new session's receiver log fails as before and its trace says only: [" + two.trim() + "]", two.contains("log_bt_rx"));
    }

    public static class svc_no_ctx extends bluetooth_gnss_service {
        @Override
        public android.content.Context getApplicationContext() {
            return null;
        }

        // setMock's outcome is chosen (review R1, WP7), not left to the first android.jar stub:
        // a clock that works, and "not the selected mock location app"
        @Override
        long elapsed_realtime_ns() {
            if (registered_test_providers == null)
                registered_test_providers = new java.util.HashSet<>(); // no constructor ran
            return System.nanoTime();
        }

        @Override
        Integer mock_appop_mode() {
            return test_review_ux7.svc7.APPOP_ERRORED;
        }
    }

    // L3-J5  bluetooth_gnss_service.java:700-707 (note_fix_state(true): "position: valid fix,
    // sending to Android" and m_fixes_sent++) called at :2602 BEFORE setMock, whatever setMock
    // then does; :1388 (the heartbeat's "fixes sent N").
    // Scenario: the most common report - "connected, but Google Maps has no position": the app
    // is not (or no longer) the selected mock location app, so no test provider is registered
    // and setMock gives the fix to nobody (activate_mock_location waits for its next 5 s try,
    // reported_mock_ts is 0, the screen says "Android did not take the position - nothing is sent"); or
    // setMock throws. The trace of that session says "position: valid fix, sending to Android"
    // and every heartbeat counts "fixes sent 54000": the two things L2 added to tell "sent"
    // from "not sent" say the opposite of what happened. Since review R1 the test service
    // answers "not the selected mock location app" itself, so it is the first case that runs
    // here, to setMock's end (before, setMock threw at the JVM's SystemClock stub).
    @Test
    public void l3_j5_a_fix_no_test_provider_took_is_not_logged_or_counted_as_sent() throws Exception {
        final svc_no_ctx svc = (svc_no_ctx) test_review_round1.alloc(svc_no_ctx.class);
        test_review_ux3.set(svc, "m_mock_lock", new Object()); // no constructor ran
        final HashMap<String, Object> p = new HashMap<>();
        p.put("status", "Valid");
        p.put("lat_ts", System.currentTimeMillis());
        p.put("lat", 48.1173);
        p.put("lon", 11.5167);
        p.put("hdop", 0.9);
        p.put("GN_RMC_count", 1);
        assertNotNull("premise: this RMC gives a fix to mock", bluetooth_gnss_service.fix_from_params(p, 5.0, new String[]{}));
        HashMap<String, Object> last = null;
        for (int i = 0; i < 30; i++)
            svc.onPositionUpdate(last = new HashMap<>(p));
        final Object set_ts = last.get("mock_location_set_ts"); // what the screen reads: > 0 only when a provider took the fix
        assertTrue("premise: setMock ran to its end and said so (0 = no provider): " + set_ts, set_ts instanceof Number);
        assertFalse("premise: setMock did not throw:\n" + text(), text().contains("onPositionUpdate exception"));
        assertFalse("premise: no test provider took any of the 30 fixes", set_ts instanceof Number && ((Number) set_ts).longValue() > 0);
        final String s = text();
        final String hb = svc.hb_facts();
        assertFalse("nothing reached Android, and the trace says: "
                + (s.contains("sending to Android") ? "\"position: valid fix, sending to Android\"" : "") + " | heartbeat: " + hb,
                s.contains("sending to Android") || hb.contains("fixes sent 30"));
    }

    // L3-J6  bluetooth_gnss_service.java:957-1020 (on_read_object, the Qstarz branch: setMock
    // only at fix_status >= 3; note_fix_state is never called, nothing is logged below that).
    // Scenario: a Qstarz BLE receiver (BL-1000GT, 818GT) indoors or just switched on: every
    // packet says fix_status 1 ("Fix not available"). Nothing is mocked - correct - and the
    // trace of the session has connect lines and parser qstarz_ok=N: the L2-J7 case ("no fix"
    // and "fixes went to Android" look the same), unfixed for the receivers that do not speak
    // NMEA. The heartbeat's "fixes sent" also stays 0 for a Qstarz session that does send.
    @Test
    public void l3_j6_a_qstarz_session_without_a_fix_says_so_in_the_trace() throws Exception {
        // the Qstarz path reads the monotonic clock for the notification (R4-A4): a JVM clock
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(test_review_r3a.svc_clock.class);
        final JSONObject q = new JSONObject("{\"fix_status\":1,\"fix_status_matched\":\"Fix not available\",\"rcr\":84,\"millisecond\":700,"
                + "\"latitude\":0.0,\"longitude\":0.0,\"timestamp_s\":1726303552,\"float_speed_kmh\":0.0,\"float_height_m\":0.0,"
                + "\"heading_degrees\":0.0,\"hdop\":99.0,\"vdop\":99.0,\"satellite_count_view\":3,\"satellite_count_used\":0,"
                + "\"fix_quality\":0,\"battery_percent\":100}");
        for (int i = 0; i < 30; i++)
            svc.on_read_object(new JSONObject(q.toString()));
        final String s = text().toLowerCase();
        // the service's own lines only: a reader thread another test left behind may end in this trace
        final StringBuilder own = new StringBuilder();
        for (String l : s.split("\n"))
            if (l.contains("btgnss_service"))
                own.append(l).append('\n');
        assertFalse("premise: the packets were handled without an error: " + own, own.toString().contains("exception"));
        assertTrue("30 Qstarz packets without a fix reached the service and the trace says: [" + s.trim() + "]",
                s.contains("no fix") || s.contains("no valid") || s.contains("not available") || s.contains("fix_status"));
    }

    // L3-J7  bluetooth_gnss_service.java:1050-1058 (per GGA: every 29 s "GGA sent to NTRIP (N
    // bytes)").
    // Scenario: RTK with a VRS / nearest-base caster, working as it should, for days. House
    // rule: "A steady state writes no trace line except the watch loop's heartbeat". This line
    // is written every 29 s for as long as corrections flow: 2979 lines a day, so the Log
    // page's 10000 lines hold little more than three days of nothing but this, and the lines
    // that explain a problem (the connect, a state change) scroll out behind it. The heartbeat
    // already carries the NTRIP read count. The handler and the NTRIP link are the real ones.
    @Test
    public void l3_j7_gga_sent_to_the_caster_is_not_a_trace_line_every_29_s() throws Exception {
        final bluetooth_gnss_service svc = service();
        test_review_ux3.set(svc, "m_send_gga_to_ntrip", true);
        final JSONObject gga = new JSONObject("{\"type\":\"nmea\",\"name\":\"GGA\",\"talker\":\"GP\","
                + "\"nmea\":\"$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47\"}");
        try (caster c = new caster(n -> "ICY 200 OK\r\n\r\n", true)) {
            ntrip_try(svc, c.port(), "pw");
            for (int i = 0; i < 50 && !svc.is_ntrip_connected(); i++)
                Thread.sleep(20);
            assertTrue("premise: the NTRIP stream is up", svc.is_ntrip_connected());
            final int sends = 20; // ten minutes of a working stream
            for (int i = 0; i < sends; i++) {
                test_review_ux3.set(svc, "m_last_rmc_ns", System.nanoTime()); // RMC arrives too
                test_review_ux3.set(svc, "m_last_ntrip_gga_send_ts", System.currentTimeMillis() - 30000); // 30 s later
                svc.on_read_object(new JSONObject(gga.toString()));
            }
            assertTrue("premise: the stream stayed up", svc.is_ntrip_connected());
            final int n = count(text(), "GGA sent");
            svc.m_ntrip_conn_mgr.close();
            assertTrue(n + " \"GGA sent to NTRIP\" lines for " + sends + " sends in a steady state (" + (n * 2979 / sends) + " lines a day)", n <= 2);
        }
    }

    // L3-J8  bluetooth_gnss_service.java:584-623 (a try that connects is never "again": every
    // line of connect_ntrip and ntrip_conn_mgr.connect() is written) with ntrip_conn_mgr.java:
    // 219-238 (the watcher's end: "ending with exception" + a full stack) and :1281.
    // Scenario: the caster accepts the login and then closes the stream: the account is in use
    // on another device (one session per login), a VRS mountpoint that gets no usable GGA, a
    // caster that bans a client for a while (rtk2go does). The service connects again 10 s
    // later, and again. L2-J4 made a refused connect one line per change; this failure - as
    // common - "succeeds" each time, so each cycle writes its whole block again, stack trace
    // included. One line per change plus a count is the rule here too.
    @Test
    public void l3_j8_a_caster_that_accepts_and_then_drops_every_time_is_not_written_in_full_each_cycle() throws Exception {
        final bluetooth_gnss_service svc = service();
        final int cycles = 10;
        int first = 0;
        int conns;
        try (caster c = new caster(n -> "ICY 200 OK\r\n\r\n", false)) {
            for (int i = 0; i < cycles; i++) {
                ntrip_try(svc, c.port(), "pw");
                for (int w = 0; w < 300 && svc.is_ntrip_connected(); w++)
                    Thread.sleep(20);
                assertFalse("premise: the caster dropped the stream", svc.is_ntrip_connected());
                Thread.sleep(50); // the watcher's last lines
                if (i == 0)
                    first = line_count(text());
            }
            conns = c.conns.get();
        }
        final String s = text();
        final int rest = line_count(s) - first;
        // (premise counted at the caster: a quiet retry no longer writes "caster answered" each cycle)
        assertEquals("premise: every cycle connected", cycles, conns);
        assertTrue("connect, dropped by the caster, connect again: " + first + " trace lines the first time, then " + rest + " more for the next "
                + (cycles - 1) + " identical cycles (" + (rest / (cycles - 1)) + " each, every 10 s = " + (rest / (cycles - 1) * 8640)
                + " lines a day)", rest <= (cycles - 1) * 3);
    }

    static final long S = 1_000_000_000L;

    // L3-J9  app_trace.java:262-281 (diag_add: an episode starts only on junk bytes or UBX
    // frames; refused sentences are neither) with :236-250 (junk_step).
    // Scenario: a receiver whose every sentence is refused - no checksum on any of them (DIY /
    // legacy receivers, see the Rust test L3-R2), or every checksum wrong (a USB serial bridge
    // at the wrong parity or word length). Nothing parses, nothing is sent to Android, the
    // screen waits. The trace gets "parser: first nmea_unparsed on RMC" in the first 10 s -
    // the same line one odd sentence in a healthy stream gives - and then no line until the
    // 15 min heartbeat's counts. L1-J1 says "bytes with nothing parsed for 60 s are one line";
    // that holds for junk and (L2-J8) for UBX only, not for sentences that are all refused.
    @Test
    public void l3_j9_a_receiver_whose_every_sentence_is_refused_is_named_within_five_minutes() {
        final app_trace.watch w = new app_trace.watch(0);
        final List<String> out = new ArrayList<>();
        final AtomicInteger takes = new AtomicInteger();
        for (long t = 1; t <= 300; t++)
            out.addAll(app_trace.watch_step(w, t * S, S, t * S,
                    () -> "{\"v\":1,\"counts\":{\"nmea_unparsed\":20},\"events\":["
                            + (takes.getAndIncrement() == 0 ? "\"first nmea_unparsed on RMC\",\"first nmea_unparsed on GGA\"" : "")
                            + "],\"events_dropped\":0}",
                    () -> "up"));
        assertTrue("premise: the parser's diagnostics were taken every 10 s", takes.get() >= 29);
        final List<String> rest = new ArrayList<>();
        for (String l : out)
            if (!l.contains("first nmea_unparsed"))
                rest.add(l);
        assertFalse("5 minutes, 600 sentences, every one refused and none parsed; the trace has only: " + out, rest.isEmpty());
    }
}
