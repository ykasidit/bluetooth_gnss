package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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
import java.util.concurrent.LinkedBlockingQueue;

// Review round "log 2" of the trace-log work (commit ca580d6). Each test is one case where
// personal information still reaches the trace, where the trace says nothing about a failure
// worth knowing, or where a repeating failure floods it. Every test FAILS on ca580d6;
// production code is not changed here.
public class test_review_log2 {

    File trace;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l2", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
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

    int lines() throws Exception {
        String s = text();
        return s.isEmpty() ? 0 : s.split("\n").length;
    }

    static final long S = 1_000_000_000L;

    // a local caster: answers every connection with the same bytes after the request's blank line
    static class caster implements AutoCloseable {
        final ServerSocket ss = new ServerSocket(0, 16, InetAddress.getLoopbackAddress());
        final byte[] answer;
        final Thread acc = new Thread(this::serve, "fake_caster");

        caster(String answer) throws IOException {
            this.answer = answer.getBytes(StandardCharsets.US_ASCII);
            acc.setDaemon(true);
            acc.start();
        }

        void serve() {
            try {
                while (true) {
                    try (Socket c = ss.accept()) {
                        InputStream is = c.getInputStream();
                        int b, run = 0;
                        while (run < 4 && (b = is.read()) >= 0)
                            run = (b == '\r' || b == '\n') ? run + 1 : 0;
                        OutputStream os = c.getOutputStream();
                        os.write(answer);
                        os.flush();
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
        }
    }

    static final String MOUNT = "SOMCHAI_FARM_F9P";

    static String sourcetable(int rows) {
        StringBuilder b = new StringBuilder("SOURCETABLE 200 OK\r\n");
        for (int i = 0; i < rows; i++)
            b.append("STR;").append(i == 0 ? MOUNT : "MOUNT" + i).append(";Chiang Mai ").append(i)
                    .append(";RTCM 3.2;1005(1),1077(1);2;GPS+GLO;NONE;THA;18.7953;98.9986;0;0;u-blox;none;N;N;0;\r\n");
        return b.append("ENDSOURCETABLE\r\n").toString();
    }

    // L2-J1  ntrip_conn_mgr.java:310 (read_is_get_lines_until: Log.d of EVERY response line).
    // Scenario: Settings > Corrections > "Test" / choosing a stream. L1 made MainActivity and
    // Dart log the stream list "as counts only", but the reader below them still writes each
    // sourcetable row to the trace, one line per row: the mountpoint names (masked everywhere
    // else since L1-J5) and each base station's latitude / longitude - on the person's own
    // caster that is the position of their base, i.e. of their farm or house. Log.scrub has
    // no rule for "name;...;18.7953;98.9986" (no lat= key, no NMEA shape). A public caster
    // (rtk2go, some thousand rows) costs some thousand trace lines per tap (cap 10000 rows).
    @Test
    public void l2_j1_reading_the_stream_list_does_not_write_its_rows_to_the_trace() throws Exception {
        try (caster c = new caster(sourcetable(200))) {
            ntrip_conn_mgr m = new ntrip_conn_mgr("127.0.0.1", c.port(), "", "user", "pass", null);
            ArrayList<String> rows = m.get_mount_point_list();
            m.close();
            assertTrue("premise: the real reader got the list: " + rows.size(), rows.size() >= 200);
        }
        String s = text();
        int n = lines();
        assertFalse("the mountpoint name (the person's own name for their base) is in the trace", s.contains(MOUNT));
        assertFalse("a base station's position (18.7953;98.9986) is in the trace", s.contains("18.7953") || s.contains("98.9986"));
        assertTrue(n + " trace lines for one stream list of 200 rows", n <= 30);
    }

    // L2-J2  ntrip_conn_mgr.java:175 ("mountpoint not available on this caster ...: " +
    // m_mount_point) -> :231 (Log.d "connect() exception: " + stack) and
    // bluetooth_gnss_service.java:603 (the same exception again) and :611 (toast_long("NTRIP
    // Connect Failed: " + ex) -> "toast msg: ..." at :763).
    // Scenario: the base is off or the mountpoint was renamed: the caster answers the stream
    // request with its sourcetable. This is the most common NTRIP failure, repeated every 10 s
    // while it lasts, and each time the mountpoint name the rest of the code masks
    // (args_for_log, request_for_log, Dart secretSettings) is written three times.
    @Test
    public void l2_j2_a_mountpoint_that_is_not_available_is_not_named_in_the_trace() throws Exception {
        Exception caught = null;
        try (caster c = new caster("SOURCETABLE 200 OK\r\nENDSOURCETABLE\r\n")) {
            ntrip_conn_mgr m = new ntrip_conn_mgr("127.0.0.1", c.port(), MOUNT, "user", "pass", null);
            try {
                m.connect();
            } catch (Exception e) {
                caught = e;
            }
            m.close();
        }
        assertNotNull("premise: the connect to an unavailable mountpoint fails", caught);
        // what the service's NTRIP thread then writes with it (bluetooth_gnss_service.java:603, :611/:763)
        Log.d("btgnss", "m_ntrip_conn_mgr.conenct() exception: " + Log.getStackTraceString(caught));
        Log.d("btgnss", "toast msg: NTRIP Connect Failed: " + caught);
        String s = text();
        assertTrue("premise: the failure itself is in the trace: " + s, s.contains("connect() exception"));
        assertFalse("the mountpoint name is in the trace:\n" + s, s.contains(MOUNT));
    }

    // L2-J3  Log.java:139-142 (P_IPV4 and P_RESOLVE: IPv4 literals and names only).
    // Scenario: the L1-J3 fix masks "failed to connect to /192.168.1.50 ..."; the same Android
    // text for a receiver, caster or phone with an IPv6 address passes untouched: a network
    // receiver on a home network with IPv6 (ULA fd.. or a global prefix, which identifies the
    // household's line), and the phone's own address after "from" (on mobile data this is
    // often IPv6 even when the target is IPv4-mapped). P_RESOLVE stops at "/" and ":".
    @Test
    public void l2_j3_an_ipv6_host_in_a_connect_failure_is_masked() throws Exception {
        Log.d("btgnss", "start_connecting_thread exception: " + Log.getStackTraceString(new java.net.ConnectException(
                "failed to connect to /fd12:3456:789a:1::50 (port 5000) from /2001:db8:85a3:8d3:1319:8a2e:370:7348 (port 41234) after 10000ms: isConnected failed: ECONNREFUSED (Connection refused)")));
        Log.d("btgnss", "connect() exception: " + Log.getStackTraceString(new java.net.SocketTimeoutException(
                "failed to connect to base.example/fe80::1ff:fe23:4567:890a%wlan0 (port 2101) from /fe80::a1b2:c3d4:e5f6:789%wlan0 (port 40122) after 10000ms")));
        String s = text();
        assertTrue("premise: the failures are in the trace: " + s, s.contains("failed to connect to"));
        for (String leak : new String[]{"fd12:3456", "2001:db8:85a3", "fe80::1ff", "a1b2:c3d4"})
            assertFalse("an IPv6 address on the person's network (" + leak + ") is in the trace:\n" + s, s.contains(leak));
    }

    // L2-J4  bluetooth_gnss_service.java:355-369 (a new NTRIP try every 10 s) with :574/:596/:603
    // and ntrip_conn_mgr.java:92/:106/:135/:139/:231/:310/:351 (each try's lines, two of them
    // full stack traces).
    // Scenario: the caster refuses the account (password changed, subscription ended) or the
    // base is off, on a tablet that runs for days. Every 10 s the same failure writes the same
    // block again; nothing notes that it is the same as before. House rule: a repeating failure
    // is one line per change plus a count. The first lines of the session - the ones that
    // explain it - leave the Log page's 10000 lines within hours.
    @Test
    public void l2_j4_an_ntrip_failure_that_repeats_every_10_s_is_not_written_in_full_each_time() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        final int tries = 10;
        int first = 0;
        try (caster c = new caster("HTTP/1.1 401 Unauthorized\r\n\r\n")) {
            for (int i = 0; i < tries; i++) {
                svc.connect_ntrip("127.0.0.1", c.port(), "MP", "user", "wrong");
                final Thread t = svc.m_ntrip_connecting_thread;
                assertNotNull("premise: the try runs on the service's NTRIP thread", t);
                t.join(10000);
                assertFalse("premise: the try ended", t.isAlive());
                if (i == 0)
                    first = lines();
            }
        }
        final String s = text();
        final int rest = lines() - first;
        assertTrue("premise: the refusal is in the trace: " + s, s.contains("401"));
        assertTrue("the same NTRIP refusal: " + first + " trace lines the first time, then " + rest + " more for the next " + (tries - 1)
                        + " identical tries (" + (rest / (tries - 1)) + " each, every 10 s = " + (rest / (tries - 1) * 8640) + " lines a day)",
                rest <= (tries - 1) * 3);
    }

    // L2-J5  bluetooth_gnss_service.java:1091-1095 (on_bt_rx -> log_bt_rx per read) and :1127
    // (catch: log "log_bt_rx exception: " + the stack, every time).
    // Scenario: the person switched on the receiver log; the storage fails under it (SD card
    // pulled or unmounted, EIO, the file's volume full between the 1 MB free-space checks).
    // Every read from the receiver (10 or more a second) then writes a stack trace to the
    // trace: per-read lines in a repeating failure. The handler is the real one.
    @Test
    public void l2_j5_a_receiver_log_that_cannot_be_written_is_one_line_not_one_per_read() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        test_review_ux3.set(svc, "logfile_folder", trace.getParentFile());
        test_review_ux3.set(svc, "m_log_bt_rx_log_uri", "on");
        test_review_ux3.set(svc, "m_log_bt_rx_fos", new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("write failed: EIO (I/O error)");
            }
        });
        final byte[] buf = "$GNGLL,,,,,,V,N*7A\r\n".getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < 600; i++) // one minute at 10 reads a second
            svc.on_bt_rx(buf, buf.length);
        final int n = lines();
        assertTrue("premise: the write failure is in the trace", text().contains("log_bt_rx exception"));
        assertTrue(n + " trace lines for one minute of a receiver log that cannot be written (600 reads)", n <= 20);
    }

    static JSONObject gga() throws Exception {
        return new JSONObject("{\"type\":\"nmea\",\"name\":\"GGA\",\"talker\":\"GP\","
                + "\"nmea\":\"$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47\"}");
    }

    // L2-J6  bluetooth_gnss_service.java:986-994 (on_read_object: the GGA-only verdict goes to
    // the screen as an event) with :2513-2522 (onPositionUpdate: forwarded, nothing logged).
    // Scenario: a receiver set to send GGA but not RMC (u-blox configs made for RTK tools, DIY
    // receivers). The screen says "The receiver sends no RMC sentence - nothing is sent". The
    // trace of that session has: connected, parser nmea_ok=N, no error. Nothing in it says
    // that no RMC came, so the person's report "connected but Google Maps has no position"
    // cannot be answered from the log. One line when the verdict is first reached is enough.
    @Test
    public void l2_j6_a_receiver_that_sends_no_rmc_is_named_in_the_trace() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        svc.gga_only_reset();
        test_review_ux3.set(svc, "m_session_ns", System.nanoTime() - 12 * S); // linked 12 s ago (past the first-RMC wait), no RMC since
        final long sent_before = svc.m_last_gga_only_ns;
        for (int i = 0; i < 50; i++)
            svc.on_read_object(gga());
        assertTrue("premise: the service reached its 'GGA but no RMC' verdict", svc.m_last_gga_only_ns != sent_before);
        final String s = text();
        assertTrue("10 s of GGA without RMC, the screen is told, the trace says: [" + s + "]", s.contains("RMC"));
    }

    public static class svc_no_ctx extends bluetooth_gnss_service {
        @Override
        public android.content.Context getApplicationContext() {
            return null;
        }
    }

    // L2-J7  bluetooth_gnss_service.java:2542-2547 (onPositionUpdate: fix_from_params == null ->
    // nothing) and :1658 (mock_fix_usable).
    // Scenario: the receiver has no fix for the whole session (indoors, antenna unplugged, a
    // metallised windscreen): every RMC is void. Nothing is mocked - correct - and nothing is
    // written: no line when the session has no usable fix, none when the first fix is sent to
    // Android, none when fixes stop. The heartbeat (hb_facts, :1327) has rx bytes and NTRIP
    // reads but no count of positions sent. From the trace, "the receiver never had a fix" and
    // "fixes went to Android all along" look the same. (The premise's broadcast failure is
    // this JVM's missing Context.)
    @Test
    public void l2_j7_a_session_whose_rmc_is_void_says_so_in_the_trace() throws Exception {
        final svc_no_ctx svc = (svc_no_ctx) test_review_round1.alloc(svc_no_ctx.class);
        final HashMap<String, Object> p = new HashMap<>();
        p.put("status", "Invalid");
        p.put("lat_ts", 0L);
        p.put("GN_RMC_count", 1);
        assertNull("premise: a void RMC gives no fix to mock", bluetooth_gnss_service.fix_from_params(p, 5.0, new String[]{}));
        for (int i = 0; i < 30; i++)
            svc.onPositionUpdate(new HashMap<>(p));
        // without the stack frames (this test's own name is in them)
        final StringBuilder b = new StringBuilder();
        for (String l : text().split("\n"))
            if (!l.startsWith("\tat "))
                b.append(l.toLowerCase()).append('\n');
        final String s = b.toString();
        assertTrue("30 void RMC (no fix) reached the service and the trace has no line about it: [" + (s.length() > 600 ? s.substring(0, 600) + "..." : s) + "]",
                s.contains("no fix") || s.contains("void") || s.contains("no valid") || s.contains("not valid") || s.contains("invalid"));
    }

    // L2-J8  app_trace.java:206-250 (diag_add: only junk with nothing parsed is an episode).
    // Scenario: OSM mappers with a u-blox F9P set to UBX only (NMEA output off, the usual
    // high-rate configuration). The parser reads every frame (ubx_ok), so there is no junk
    // line and no stall line; the service uses NMEA only (on_read_object returns for objects
    // without "nmea"), so nothing is sent to Android and the screen waits. For 15 minutes the
    // trace has no line; then the heartbeat shows ubx_ok=N, which only someone who knows the
    // code reads as "no NMEA". As L1-J1 for junk: say it once, within a minute or two.
    @Test
    public void l2_j8_a_receiver_that_sends_only_ubx_is_named_within_two_minutes() {
        app_trace.watch w = new app_trace.watch(0);
        final List<String> out = new ArrayList<>();
        final String ubx = "{\"v\":1,\"counts\":{\"ubx_ok\":100},\"events\":[],\"events_dropped\":0}";
        for (long t = 1; t <= 120; t++)
            out.addAll(app_trace.watch_step(w, t * S, S, t * S, () -> ubx, () -> "up"));
        String s = String.join("\n", out).toLowerCase();
        assertTrue("2 minutes of UBX frames and not one NMEA sentence (nothing can be sent to Android); the trace says: [" + s + "]",
                s.contains("ubx") || s.contains("nmea"));
    }

    // L2-J9  rfcomm_conn_mgr.java:441-444 (add_send_buffer) and :508-512 (offer_bounded: the
    // oldest buffer is dropped without a word).
    // Scenario: RTK with NTRIP. The receiver stops taking writes (Bluetooth output stalled, a
    // receiver with no RX line connected on its serial bridge): the 256-buffer queue fills and
    // every new RTCM buffer pushes an old one out. The heartbeat keeps saying "ntrip on, N
    // reads" with N growing - the caster side looks perfect - and the fix never becomes RTK.
    // Dropped corrections are not counted or logged anywhere.
    @Test
    public void l2_j9_rtcm_dropped_because_the_receiver_takes_no_writes_is_in_the_trace() throws Exception {
        final LinkedBlockingQueue<byte[]> q = new LinkedBlockingQueue<>();
        final byte[] rtcm = new byte[300];
        for (int i = 0; i < 2000; i++) // ~half an hour of corrections with no writer taking them
            rfcomm_conn_mgr.offer_bounded(q, rtcm, rfcomm_conn_mgr.MAX_OUTGOING_BUFFERS);
        assertEquals("premise: the queue is bounded", rfcomm_conn_mgr.MAX_OUTGOING_BUFFERS, q.size());
        final String s = text().toLowerCase();
        assertTrue("1744 RTCM buffers were dropped unsent and the trace says: [" + s + "]", s.contains("drop") || s.contains("not sent") || s.contains("full"));
        assertTrue("the drops are one line per change, not one per buffer: " + lines() + " lines", lines() <= 20);
    }
}
