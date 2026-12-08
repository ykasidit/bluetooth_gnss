package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// Review JR1 (Dec 2026): each test fails on the code as reviewed and should pass once fixed.
public class test_review_jr1 {

    static final String GGA = "$GNGGA,092725.00,4717.11399,N,00833.91590,E,4,12,0.60,499.6,M,48.0,M,1.2,0123*60";

    final List<String> logged = new ArrayList<>();
    final List<AutoCloseable> open = new ArrayList<>();
    Thread parked;

    @After
    public void cleanup() throws Exception {
        Log.logObserver = null;
        if (parked != null)
            parked.interrupt();
        for (AutoCloseable c : open)
            c.close();
    }

    Thread park() {
        parked = new Thread(() -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
            }
        });
        parked.setDaemon(true);
        parked.start();
        return parked;
    }

    // an ntrip_conn_mgr that is_connected(): a real local socket and a live watcher thread
    ntrip_conn_mgr connected_ntrip(ServerSocket ss) throws Exception {
        ntrip_conn_mgr m = new ntrip_conn_mgr("127.0.0.1", ss.getLocalPort(), "MP", "u", "p", null);
        Socket c = new Socket("127.0.0.1", ss.getLocalPort());
        open.add(c);
        m.m_tcp_server_sock = c;
        m.m_sock_os = c.getOutputStream();
        m.start_writer(); // as connect does once the stream is up
        Thread.sleep(100); // its start line is not one of the lines counted below
        open.add(m::close);
        m.m_conn_state_watcher = park();
        assertTrue(m.is_connected());
        return m;
    }

    static JSONObject gga_object() throws Exception {
        JSONObject o = new JSONObject();
        o.put("type", "nmea");
        o.put("talker", "GN");
        o.put("name", "GGA");
        o.put("nmea", GGA);
        return o;
    }

    // feeds n GGA objects to the real on_read_object; returns the trace lines it wrote
    List<String> feed_ggas(bluetooth_gnss_service svc, int n) throws Exception {
        logged.clear();
        Log.logObserver = (d, level, tag, msg) -> {
            synchronized (logged) {
                logged.add(msg);
            }
        };
        PrintStream old = System.out;
        System.setOut(new PrintStream(new ByteArrayOutputStream()));
        try {
            JSONObject o = gga_object();
            for (int i = 0; i < n; i++)
                svc.on_read_object(o);
        } finally {
            System.setOut(old);
            Log.logObserver = null;
        }
        return new ArrayList<>(logged);
    }

    // JR1-1: with NTRIP connected, every GGA (10 a second on a 10 Hz receiver) wrote
    // "ntrip already connected - omit this call" to app_trace.txt (formatted, written, flushed,
    // and println'd to logcat): ~100 MB a day, so the 100 MB trace starts again daily and the
    // lines that explain a problem are gone. A steady state must not log per sentence.
    @Test
    public void no_trace_line_per_gga_while_ntrip_connected() throws Exception {
        bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        try (ServerSocket ss = new ServerSocket(0)) {
            svc.m_all_ntrip_params_specified = true;
            svc.m_ntrip_conn_mgr = connected_ntrip(ss);
            List<String> lines = feed_ggas(svc, 600); // one minute at 10 Hz
            assertTrue(lines.size() + " trace lines for 600 GGA while NTRIP is connected, e.g. \"" + (lines.isEmpty() ? "" : lines.get(0)) + "\"",
                    lines.size() <= 2);
        }
    }

    // JR1-1: the same while a connect to the caster is in flight (up to 10 s per try, for as long
    // as the caster is unreachable)
    @Test
    public void no_trace_line_per_gga_while_ntrip_connecting() throws Exception {
        bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        svc.m_all_ntrip_params_specified = true;
        svc.m_ntrip_connecting_thread = park();
        List<String> lines = feed_ggas(svc, 100); // 10 s at 10 Hz
        assertTrue(lines.size() + " trace lines for 100 GGA while NTRIP is connecting, e.g. \"" + (lines.isEmpty() ? "" : lines.get(0)) + "\"",
                lines.size() <= 2);
    }

    // JR1-4: the GGA sent to the caster every 29 s was also written to app_trace.txt, the file
    // users share for support: their position, to the metre, twice a minute. The caster needs
    // it; the trace does not (CLAUDE.md: nothing secret goes to app_trace.txt).
    @Test
    public void position_sent_to_ntrip_is_not_in_the_trace() throws Exception {
        bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        try (ServerSocket ss = new ServerSocket(0)) {
            svc.m_ntrip_conn_mgr = connected_ntrip(ss);
            svc.m_send_gga_to_ntrip = true;
            List<String> lines = feed_ggas(svc, 1);
            try (Socket srv = ss.accept()) {
                srv.setSoTimeout(5000);
                byte[] b = new byte[GGA.length()];
                int n = srv.getInputStream().readNBytes(b, 0, b.length);
                assertEquals("the caster got the GGA", GGA, new String(b, 0, n, StandardCharsets.US_ASCII));
            }
            for (String l : lines)
                assertFalse("position in the trace log: " + l, l.contains("4717.11399") || l.contains("00833.91590"));
        }
    }

    static boolean native_loaded() {
        try {
            NativeParser.reset();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // JR1-5: a receiver set to RMC only (the usual way to get 10 Hz through a slow link), or one
    // that sends GNS instead of GGA, has no altitude. The fix then carries alt = NaN, and setMock
    // gave it to Android as a real altitude: Location.hasAltitude() true, getAltitude() NaN in
    // every app. Speed, bearing and vertical accuracy are guarded; altitude is not.
    @Test
    public void unknown_altitude_is_not_mocked_as_nan() throws Exception {
        assumeTrue("host librust_lib_bluetooth_gnss.so not on java.library.path", native_loaded());
        final bluetooth_gnss_service.fix[] got = new bluetooth_gnss_service.fix[1];
        rfcomm_conn_callbacks cb = new rfcomm_conn_callbacks() {
            public void on_rfcomm_connected() {}
            public void on_rfcomm_disconnected() {}
            public void on_target_tcp_connected() {}
            public void on_target_tcp_disconnected() {}
            public void on_bt_rx(byte[] buf, int n) {}
            public void on_read_object(JSONObject o) {
                try {
                    if (!"RMC".equals(o.optString("name")))
                        return;
                    Map<String, Object> p = bluetooth_gnss_service.jsonToMap(o.getJSONObject("state"));
                    got[0] = bluetooth_gnss_service.fix_from_params(p, 4.0, bluetooth_gnss_service.SATS_USED_KEYS);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
        };
        NativeParser.reset();
        byte[] rmc = "$GNRMC,095520.00,A,2733.35607,S,15302.15703,E,12.042,84.40,240719,,,A,V*1F\r\n".getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < 3; i++)
            rfcomm_conn_mgr.deliver_rx(rmc, rmc.length, 0, cb, NativeParser::feed_bytes);
        NativeParser.reset();
        assertNotNull("an RMC-only receiver gives a fix", got[0]);
        assertEquals(-27.5559345, got[0].lat, 1e-9);
        assertTrue("no GGA: the altitude is unknown", Double.isNaN(got[0].alt));
        // setMock needs Android; its source must not hand an unknown altitude to Location
        String s = new String(Files.readAllBytes(new File("src/main/java/com/clearevo/libbluetooth_gnss_service/bluetooth_gnss_service.java").toPath()), StandardCharsets.UTF_8);
        int at = s.indexOf("newLocation.setAltitude(");
        assertTrue(at > 0);
        String before = s.substring(at - 120, at);
        assertTrue("setMock sets the altitude without checking it is known (NaN goes to Android):\n" + before.trim() + "\n" + s.substring(at, s.indexOf('\n', at)),
                before.contains("isNaN(altitude)") || before.contains("alt_known") || before.contains("mock_alt_valid"));
    }
}
