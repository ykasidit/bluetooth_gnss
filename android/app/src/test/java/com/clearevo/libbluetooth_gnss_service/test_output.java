package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/*
 * WP6, output to other apps and devices: location extras on the mocked fix (location_extras,
 * keys as Eos Positioning's "Using Android Location Extras" rev 1.2 lists them) and the NMEA
 * TCP server / client (nmea_out_rules pure, nmea_out over real local sockets).
 */
public class test_output {

    // ---- helpers ----

    static String nmea(String body) {
        int x = 0;
        for (int i = 0; i < body.length(); i++)
            x ^= body.charAt(i);
        return String.format(Locale.US, "$%s*%02X", body, x);
    }

    static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    static final List<String> EOS_KEYS = Arrays.asList("satellites", "totalSatInView", "pdop", "hdop", "vdop", "diffAge", "diffStatus", "diffID",
            "3drms", "vrms", "hrms", "mslHeight", "undulation", "receiverModel", "mockProvider", "utcTime", "xOffset", "yOffset", "zOffset", "antHeight");

    // the parser's state at an RMC, as the Rust parser keys it (put_param: key, ANY_key, key_ts)
    static Map<String, Object> nmea_state(long now) {
        final HashMap<String, Object> p = new HashMap<>();
        p.put("lat", 13.75);
        p.put("lat_ts", now);
        p.put("lon", 100.5);
        p.put("alt", 12.3456);
        p.put("geoidal_height", -27.9);
        p.put("hdop", 0.8);
        p.put("vdop", 1.25);
        p.put("pdop", 1.4);
        p.put("GP_n_sats_in_view", 12L);
        p.put("GP_n_sats_in_view_ts", now);
        p.put("GL_n_sats_in_view", 8L);
        p.put("GL_n_sats_in_view_ts", now - 1);
        p.put("GN_fix_quality", "Rtk");
        p.put("GN_fix_quality_ts", now - 400);
        p.put("diff_age_s", 1.5);
        p.put("diff_station", 123L);
        p.put("gst_lat_sd", 0.012);
        p.put("gst_lon_sd", 0.016);
        p.put("gst_alt_sd", 0.03);
        p.put("rx_model", "ZED-F9P");
        p.put("ANY_rmc_ts", 1765195323400L); // 2025-12-08 12:02:03.400 UTC
        return p;
    }

    // ---- location extras ----

    @Test
    public void e1_extras_carry_the_published_keys_with_string_values() {
        final Map<String, Object> p = nmea_state(System.currentTimeMillis());
        final Map<String, Object> x = location_extras.of(p, 20, status_readouts.pick(p, 5.0));
        assertEquals(20, x.get("satellites")); // Android's own extra: an int, as before
        assertEquals("20", x.get("totalSatInView"));
        assertEquals("1.4", x.get("pdop"));
        assertEquals("0.8", x.get("hdop"));
        assertEquals("1.25", x.get("vdop"));
        assertEquals("1.5", x.get("diffAge"));
        assertEquals("4", x.get("diffStatus"));
        assertEquals("123", x.get("diffID"));
        assertEquals("0.02", x.get("hrms")); // GST sqrt(0.012^2 + 0.016^2)
        assertEquals("0.03", x.get("vrms"));
        assertEquals("0.036", x.get("3drms"));
        assertEquals("12.346", x.get("mslHeight"));
        assertEquals("-27.9", x.get("undulation"));
        assertEquals("ZED-F9P", x.get("receiverModel"));
        assertEquals("BluetoothGNSS", x.get("mockProvider"));
        assertEquals("120203.40", x.get("utcTime"));
        for (Map.Entry<String, Object> e : x.entrySet()) {
            assertTrue("a key from the published list: " + e.getKey(), EOS_KEYS.contains(e.getKey()));
            if (!e.getKey().equals("satellites"))
                assertTrue("Eos: every value a string: " + e.getKey(), e.getValue() instanceof String);
        }
    }

    @Test
    public void e2_unknown_values_are_left_out_never_0_or_nan() {
        final long now = System.currentTimeMillis();
        final HashMap<String, Object> p = new HashMap<>();
        p.put("lat", 13.75);
        p.put("lat_ts", now);
        p.put("lon", 100.5);
        p.put("hdop", 1.2); // a DOP alone: our accuracy is HDOP x CEP, a guess, not an RMS
        p.put("vdop", null); // a blank NMEA field
        p.put("pdop", 0.0);
        p.put("alt", null);
        p.put("GN_fix_quality", "Invalid");
        p.put("GN_fix_quality_ts", now);
        final Map<String, Object> x = location_extras.of(p, 0, status_readouts.pick(p, 5.0));
        assertEquals("1.2", x.get("hdop"));
        assertEquals("BluetoothGNSS", x.get("mockProvider"));
        for (String k : new String[]{"satellites", "totalSatInView", "pdop", "vdop", "diffAge", "diffStatus", "diffID", "hrms", "vrms", "3drms",
                "mslHeight", "undulation", "receiverModel", "utcTime", "xOffset", "yOffset", "zOffset", "antHeight"})
            assertFalse("left out: " + k + " in " + x, x.containsKey(k));
        for (Object v : x.values())
            assertFalse(String.valueOf(v).contains("NaN") || String.valueOf(v).contains("Infinity"));
    }

    @Test
    public void e3_values_of_an_older_epoch_are_not_this_fixs() {
        final long now = System.currentTimeMillis();
        final Map<String, Object> p = nmea_state(now);
        p.put("GL_n_sats_in_view_ts", now - 60_000); // GLONASS left the sky a minute ago: its count is old
        p.put("GN_fix_quality_ts", now - 60_000); // GGA stopped
        final Map<String, Object> x = location_extras.of(p, 9, status_readouts.pick(p, 5.0));
        assertEquals("12", x.get("totalSatInView"));
        assertFalse(x.containsKey("diffStatus"));
        // only GGA's 1 / 2 / 4 / 5 are diffStatus values (Eos); PPS, dead reckoning... are left out
        for (String q : new String[]{"Gps", "DGps", "Pps", "Rtk", "FloatRtk", "Estimated", "Manual", "Simulation", "Invalid", "junk"}) {
            p.put("GN_fix_quality", q);
            p.put("GN_fix_quality_ts", now);
            final Object st = location_extras.of(p, 9, null).get("diffStatus");
            final String want = q.equals("Gps") ? "1" : q.equals("DGps") ? "2" : q.equals("Rtk") ? "4" : q.equals("FloatRtk") ? "5" : null;
            assertEquals(q, want, st);
        }
    }

    @Test
    public void e4_garbage_is_left_out() {
        final long now = System.currentTimeMillis();
        final HashMap<String, Object> p = new HashMap<>();
        p.put("lat_ts", now);
        p.put("hdop", "abc");
        p.put("vdop", Double.POSITIVE_INFINITY);
        p.put("pdop", -1.0);
        p.put("diff_age_s", Double.NaN);
        p.put("diff_station", -3L);
        p.put("alt", "12,5");
        p.put("geoidal_height", Double.NEGATIVE_INFINITY);
        p.put("rx_model", "\u0001\u0002   ");
        p.put("ANY_rmc_ts", -1L);
        p.put("GP_n_sats_in_view", -4L);
        p.put("GP_n_sats_in_view_ts", now);
        final Map<String, Object> x = location_extras.of(p, -2, null);
        assertEquals(Collections.singletonMap("mockProvider", "BluetoothGNSS"), x);
        // a long model name with control characters: printable ASCII, cut
        p.put("rx_model", "\u0007NEO-M8N\n" + new String(new char[100]).replace('\0', 'x'));
        final String m = (String) location_extras.of(p, 0, null).get("receiverModel");
        assertTrue(m, m.startsWith("NEO-M8N"));
        assertEquals(location_extras.MODEL_MAX, m.length());
    }

    @Test
    public void e5_qstarz_packet_gives_its_own_values() {
        final HashMap<String, Object> p = new HashMap<>(); // a Qstarz packet: one snapshot, no *_ts keys
        p.put("hdop", 1.850000023841858);
        p.put("vdop", 0.9700000286102295);
        p.put("satellite_count_view", 20);
        p.put("satellite_count_used", 4);
        p.put("fix_quality", 1);
        p.put("timestamp_s", 1726303552L);
        p.put("millisecond", 700L);
        p.put("float_height_m", 27.68); // MSL or ellipsoidal is not documented: not sent as mslHeight
        final Map<String, Object> x = location_extras.of(p, 4, status_readouts.pick(p, 5.0));
        assertEquals(4, x.get("satellites"));
        assertEquals("20", x.get("totalSatInView"));
        assertEquals("1.85", x.get("hdop"));
        assertEquals("0.97", x.get("vdop"));
        assertEquals("1", x.get("diffStatus"));
        assertEquals("084552.70", x.get("utcTime")); // 2024-09-14 08:45:52.700 UTC
        assertFalse(x.containsKey("mslHeight"));
        assertFalse(x.containsKey("hrms"));
    }

    @Test
    public void e6_pubx_accuracy_is_a_receiver_estimate_dop_is_not() {
        final Map<String, Object> p = nmea_state(System.currentTimeMillis());
        p.remove("gst_lat_sd");
        p.remove("gst_lon_sd");
        p.remove("gst_alt_sd");
        p.put("UBX_POSITION_hAcc", 0.5);
        Map<String, Object> x = location_extras.of(p, 9, status_readouts.pick(p, 5.0));
        assertEquals("0.5", x.get("hrms"));
        assertFalse("vertical is VDOP x CEP: a guess", x.containsKey("vrms"));
        assertFalse(x.containsKey("3drms"));
        p.remove("UBX_POSITION_hAcc");
        x = location_extras.of(p, 9, status_readouts.pick(p, 5.0));
        assertFalse(x.containsKey("hrms"));
    }

    static boolean native_loaded() {
        try {
            NativeParser.reset();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // the real path: bytes -> rfcomm_conn_mgr.deliver_rx -> Rust parser over JNI -> state at the RMC
    // -> fix_from_params (what is mocked) and location_extras (its extras)
    @Test
    public void e7_extras_through_the_real_parser() throws Exception {
        assumeTrue("needs rust/target/release (cargo build --release)", native_loaded());
        NativeParser.reset();
        final List<Map<String, Object>> states = new ArrayList<>();
        final rfcomm_conn_callbacks cb = new rfcomm_conn_callbacks() {
            public void on_rfcomm_connected() {}
            public void on_rfcomm_disconnected() {}
            public void on_target_tcp_connected() {}
            public void on_target_tcp_disconnected() {}
            public void on_read_object(JSONObject o) {
                try {
                    if (o.has("nmea") && "RMC".equals(o.optString("name")))
                        states.add(bluetooth_gnss_service.jsonToMap(o.getJSONObject("state")));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
        };
        final String[] epoch = {
                "GNGGA,120203.40,1345.0000,N,10030.0000,E,4,12,0.80,12.346,M,-27.900,M,1.5,0123",
                "GNGSA,A,3,01,02,03,04,05,06,07,08,09,10,11,12,1.40,0.80,1.25",
                "GPGSV,2,1,05,01,40,083,46,02,17,308,41,03,07,344,39,04,22,228,45",
                "GPGSV,2,2,05,05,10,100,30",
                "GNGST,120203.40,0.5,0.02,0.01,45.0,0.012,0.016,0.030",
                "GNRMC,120203.40,A,1345.0000,N,10030.0000,E,0.0,,081225,,,A",
        };
        for (int k = 0; k < 2; k++) {
            for (String s : epoch) {
                final byte[] b = ascii(nmea(s.replace("120203.40", k == 0 ? "120203.40" : "120203.60")) + "\r\n");
                rfcomm_conn_mgr.deliver_rx(b, b.length, 0, cb, NativeParser::feed_bytes);
            }
        }
        assertFalse("premise: the parser gave RMC states", states.isEmpty());
        final Map<String, Object> p = states.get(states.size() - 1);
        final bluetooth_gnss_service.fix f = bluetooth_gnss_service.fix_from_params(p, 5.0, bluetooth_gnss_service.SATS_USED_KEYS);
        assertNotNull(f);
        final Map<String, Object> x = location_extras.of(p, f.n_sats, f.acc);
        assertEquals(x.toString(), "4", x.get("diffStatus"));
        assertEquals(x.toString(), "1.5", x.get("diffAge"));
        assertEquals(x.toString(), "123", x.get("diffID"));
        assertEquals(x.toString(), "0.8", x.get("hdop"));
        assertEquals(x.toString(), "1.25", x.get("vdop"));
        assertEquals(x.toString(), "1.4", x.get("pdop"));
        assertEquals(x.toString(), "12.346", x.get("mslHeight"));
        assertEquals(x.toString(), "-27.9", x.get("undulation"));
        assertEquals(x.toString(), "0.02", x.get("hrms"));
        assertEquals(x.toString(), "0.03", x.get("vrms"));
        assertEquals(x.toString(), "120203.60", x.get("utcTime"));
        assertEquals(x.toString(), "5", x.get("totalSatInView"));
        assertEquals(x.toString(), 12, x.get("satellites"));
        for (String k : x.keySet())
            assertTrue(k, EOS_KEYS.contains(k));
    }

    // ---- output rules (pure) ----

    static String cut(nmea_out_rules.cutter c, int mask, byte[]... reads) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] r : reads)
            nmea_out_rules.cut(c, r, r.length, mask, out);
        return new String(out.toByteArray(), StandardCharsets.US_ASCII);
    }

    @Test
    public void r1_whole_checksummed_lines_only_across_reads() {
        final String gga = nmea("GPGGA,120203.40,1345.0000,N,10030.0000,E,1,08,0.9,12.3,M,-27.9,M,,");
        final String rmc = nmea("GNRMC,120203.40,A,1345.0000,N,10030.0000,E,0.0,,081225,,,A");
        final nmea_out_rules.cutter c = new nmea_out_rules.cutter();
        final byte[] all = ascii(gga + "\r\n" + rmc + "\n");
        // a read per byte (BLE-sized and smaller): same output
        final List<byte[]> bytes = new ArrayList<>();
        for (byte b : all)
            bytes.add(new byte[]{b});
        assertEquals(gga + "\r\n" + rmc + "\r\n", cut(c, nmea_out_rules.ALL, bytes.toArray(new byte[0][])));
        assertEquals(2, c.lines_out);
        // damaged checksum, cut-short line, binary UBX/RTCM between lines, an overlong line
        final nmea_out_rules.cutter d = new nmea_out_rules.cutter();
        final byte[] ubx = {(byte) 0xb5, 0x62, 1, 7, 4, 0, 1, 2, 3, 4, 0x10, 0x20};
        final String bad = gga.substring(0, gga.length() - 1) + (gga.endsWith("0") ? "1" : "0");
        final String longl = nmea("GPTXT," + new String(new char[300]).replace('\0', 'A'));
        final String out = cut(d, nmea_out_rules.ALL, ascii(bad + "\r\n"), ascii("$GPGGA,1202"), ascii(rmc + "\r\n"), ubx,
                new byte[]{(byte) 0xd3, 0, 4, '$', 'G', 1, 2, 3}, ascii("\r\n" + longl + "\r\n" + gga + "\r\n"));
        assertEquals(rmc + "\r\n" + gga + "\r\n", out);
        assertTrue(d.lines_bad >= 3);
    }

    @Test
    public void r2_sentence_switches() {
        final String[] lines = {nmea("GPGGA,1,2"), nmea("GNRMC,1,2"), nmea("GPVTG,1"), nmea("GNGSA,A,3"), nmea("GLGSV,1,1,00"), nmea("GPGLL,1"),
                nmea("GNGST,1"), nmea("PUBX,00,1"), nmea("GPZDA,1"), nmea("PGRMZ,1"), nmea("GPGGAX,1")};
        final StringBuilder in = new StringBuilder();
        for (String l : lines)
            in.append(l).append("\r\n");
        assertEquals(nmea("GPGGA,1,2") + "\r\n" + nmea("GNRMC,1,2") + "\r\n",
                cut(new nmea_out_rules.cutter(), nmea_out_rules.mask("GGA, rmc"), ascii(in.toString())));
        final String other = cut(new nmea_out_rules.cutter(), nmea_out_rules.mask("OTHER"), ascii(in.toString()));
        assertEquals(nmea("GNGST,1") + "\r\n" + nmea("PUBX,00,1") + "\r\n" + nmea("GPZDA,1") + "\r\n" + nmea("PGRMZ,1") + "\r\n"
                + nmea("GPGGAX,1") + "\r\n", other);
        assertEquals("", cut(new nmea_out_rules.cutter(), nmea_out_rules.mask(""), ascii(in.toString())));
        assertEquals(nmea_out_rules.ALL, nmea_out_rules.mask(null));
        assertEquals(0, nmea_out_rules.mask("junk,,"));
        assertEquals("GGA,GSV,OTHER", nmea_out_rules.mask_text(nmea_out_rules.mask("other,gsv,GGA")));
    }

    @Test
    public void r3_options_from_args() {
        final HashMap<String, Object> a = new HashMap<>();
        nmea_out_rules.config c = nmea_out_rules.from_args(a);
        assertFalse("nothing on unless switched on", c.any());
        assertEquals(nmea_out_rules.DEFAULT_PORT, c.port);
        assertFalse(c.lan);
        a.put(nmea_out_rules.ARG_SERVER, true);
        a.put(nmea_out_rules.ARG_PORT, "  20175 ");
        c = nmea_out_rules.from_args(a);
        assertTrue(c.server);
        assertEquals(20175, c.port);
        for (Object bad : new Object[]{"80", "70000", "x", -1, 1023, ""}) {
            a.put(nmea_out_rules.ARG_PORT, bad);
            assertFalse(String.valueOf(bad), nmea_out_rules.from_args(a).server);
        }
        a.put(nmea_out_rules.ARG_PORT, 10110);
        a.put(nmea_out_rules.ARG_LAN, "true");
        assertTrue(nmea_out_rules.from_args(a).lan);
        a.put(nmea_out_rules.ARG_CLIENT, true);
        assertFalse("no host: the client is off", nmea_out_rules.from_args(a).client);
        for (String bad : new String[]{"http://x", "user@host", "a b", "host/path"}) {
            a.put(nmea_out_rules.ARG_CLIENT_HOST, bad);
            assertFalse(bad, nmea_out_rules.from_args(a).client);
        }
        a.put(nmea_out_rules.ARG_CLIENT_HOST, " rtk-base.myfarm.example ");
        c = nmea_out_rules.from_args(a);
        assertTrue(c.client);
        assertEquals("rtk-base.myfarm.example", c.host);
        assertEquals(nmea_out_rules.DEFAULT_PORT, c.client_port);
        final String log = nmea_out_rules.for_log(c);
        assertFalse(log, log.contains("myfarm"));
        assertTrue(log, log.contains("host (set)"));
        a.put(nmea_out_rules.ARG_SENTENCES, "");
        assertFalse("no sentence switched on: nothing to send", nmea_out_rules.from_args(a).any());
        // the connect args the trace gets mask the host
        a.put(nmea_out_rules.ARG_CLIENT_HOST, "192.168.7.77");
        assertFalse(bluetooth_gnss_service.args_for_log(a).contains("192.168"));
    }

    // ---- sockets ----

    File trace;
    PrintStream out0;
    ByteArrayOutputStream out;
    final List<String> seen = new ArrayList<>();
    final List<nmea_out.state> started = new ArrayList<>();
    final List<java.io.Closeable> closeables = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_out", ".txt");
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
        for (nmea_out.state s : started)
            nmea_out.stop(s, "test end");
        for (nmea_out.state s : started)
            assertTrue("loops end after stop", nmea_out.await_end(s, 5000));
        for (java.io.Closeable c : closeables)
            nmea_out.close_quietly(c);
        nmea_out.stop_shared("test end");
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

    static int free_port() throws Exception {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    nmea_out.state start(boolean server, boolean lan, int port, boolean client, String host, int cport, String sentences) {
        final HashMap<String, Object> a = new HashMap<>();
        a.put(nmea_out_rules.ARG_SERVER, server);
        a.put(nmea_out_rules.ARG_LAN, lan);
        a.put(nmea_out_rules.ARG_PORT, port);
        a.put(nmea_out_rules.ARG_CLIENT, client);
        a.put(nmea_out_rules.ARG_CLIENT_HOST, host);
        a.put(nmea_out_rules.ARG_CLIENT_PORT, cport);
        if (sentences != null)
            a.put(nmea_out_rules.ARG_SENTENCES, sentences);
        final nmea_out.state s = nmea_out.start(nmea_out_rules.from_args(a));
        started.add(s);
        return s;
    }

    static void wait_for(String what, java.util.function.BooleanSupplier ok, long ms) throws Exception {
        final long end = System.nanoTime() + ms * 1_000_000L;
        while (!ok.getAsBoolean()) {
            if (System.nanoTime() > end)
                throw new AssertionError("timed out waiting for: " + what);
            Thread.sleep(10);
        }
    }

    void wait_for_line(String line) throws Exception {
        wait_for("the line: " + line, () -> {
            try {
                return sinks().contains(line);
            } catch (Exception e) {
                return false;
            }
        }, 5000);
    }

    Socket connect(int port) throws Exception {
        final Socket c = new Socket();
        c.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 2000);
        c.setSoTimeout(3000);
        closeables.add(c);
        return c;
    }

    static String read_n(InputStream in, int n) throws Exception {
        final byte[] b = new byte[n];
        int got = 0;
        while (got < n) {
            final int r = in.read(b, got, n - got);
            if (r < 0)
                break;
            got += r;
        }
        return new String(b, 0, got, StandardCharsets.US_ASCII);
    }

    static final String GGA = nmea("GPGGA,120203.40,1345.0000,N,10030.0000,E,1,08,0.9,12.3,M,-27.9,M,,");
    static final String GSV = nmea("GPGSV,1,1,01,01,40,083,46");

    @Test
    public void s1_several_clients_get_the_same_lines() throws Exception {
        final int port = free_port();
        final nmea_out.state s = start(true, false, port, false, "", 0, "GGA");
        wait_for("listening", () -> "listening".equals(s.server_state), 3000);
        final Socket[] cs = {connect(port), connect(port), connect(port)};
        wait_for("3 clients", () -> nmea_out.clients(s) == 3, 3000);
        final byte[] read = ascii(GGA + "\r\n" + GSV + "\r\n");
        for (int i = 0; i < 5; i++)
            nmea_out.offer(s, read, read.length);
        final String want = String.join("", Collections.nCopies(5, GGA + "\r\n"));
        for (Socket c : cs)
            assertEquals(want, read_n(c.getInputStream(), want.length()));
        assertEquals(3, ((Number) nmea_out.status(s).get("clients")).intValue());
        assertEquals(5L, ((Number) nmea_out.status(s).get("sentences")).longValue());
        final String t = sinks();
        assertTrue(t, t.contains("output: server listening on port " + port + " (this device only)"));
        assertTrue(t, t.contains("output: a client connected (1 connected)"));
        assertFalse("no sentence in the trace", t.contains("GPGGA") || t.contains("1345.0000"));
    }

    @Test
    public void s2_a_client_that_never_reads_never_blocks_the_receiver() throws Exception {
        final int port = free_port();
        final nmea_out.state s = start(true, false, port, false, "", 0, null);
        wait_for("listening", () -> "listening".equals(s.server_state), 3000);
        final Socket stuck = new Socket(); // never reads
        closeables.add(stuck);
        stuck.setReceiveBufferSize(4096); // before connect: a small window
        stuck.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 2000);
        final Socket good = connect(port);
        good.setSoTimeout(0); // its reader waits for data, however long the machine stalls
        wait_for("2 clients", () -> nmea_out.clients(s) == 2, 3000);
        nmea_out.sink good_k = null;
        for (nmea_out.sink k : s.sinks)
            if (k.sock.getPort() == good.getLocalPort())
                good_k = k;
        assertNotNull("the reading client's queue", good_k);
        final nmea_out.sink gk = good_k;
        final StringBuilder line = new StringBuilder();
        for (int i = 0; i < 10; i++)
            line.append(GGA).append("\r\n");
        final byte[] read = ascii(line.toString()); // ~720 bytes a read
        // the good client reads everything, on its own thread
        final long total_reads = 20000; // ~14 MB: far over the socket buffers and QUEUE_BYTES_MAX
        final java.util.concurrent.atomic.AtomicLong got = new java.util.concurrent.atomic.AtomicLong();
        final Thread reader = new Thread(() -> {
            try {
                final InputStream in = good.getInputStream();
                final byte[] b = new byte[65536];
                int r;
                while (got.get() < total_reads * read.length && (r = in.read(b)) > 0)
                    got.addAndGet(r);
            } catch (Exception e) {
                // counted below
            }
        });
        reader.start();
        long max_offer_ns = 0, slow_offers = 0;
        for (long i = 0; i < total_reads; i++) {
            // the reading client keeps up by condition: its own queue has room before the next read
            // (a receiver sends far less than this loop; the stuck client's queue is never waited for)
            wait_for("room in the reading client's queue", () -> gk.q.size() < nmea_out.QUEUE_CHUNKS_MAX / 2
                    && gk.queued.get() < nmea_out.QUEUE_BYTES_MAX / 2, 60_000);
            final long t0 = System.nanoTime();
            nmea_out.offer(s, read, read.length);
            final long dt = System.nanoTime() - t0;
            max_offer_ns = Math.max(max_offer_ns, dt);
            if (dt >= 200_000_000L)
                slow_offers++;
        }
        final long want = total_reads * read.length;
        wait_for("the reading client got every byte (" + got.get() + " of " + want + ")", () -> got.get() >= want, 60_000);
        reader.join(20_000);
        assertEquals("the reading client got every byte", want, got.get());
        assertEquals("nothing was dropped for the reading client", 0, gk.dropped.get());
        // a wait on the stuck client would last until it is closed (STUCK_NS, 30 s) or for good;
        // a loaded test machine can hold any single call for a moment, so: none near that, and
        // at most a handful over 200 ms
        assertTrue("offer never waits on a client: max " + max_offer_ns / 1_000_000 + " ms",
                max_offer_ns < nmea_out_rules.STUCK_NS / 6);
        assertTrue("offers over 200 ms: " + slow_offers + " of " + total_reads, slow_offers <= 5);
        final long dropped = ((Number) nmea_out.status(s).get("dropped_bytes")).longValue();
        assertTrue("the stuck client's chunks were dropped and counted: " + dropped, dropped > 0);
        nmea_out.sink st = null;
        for (nmea_out.sink k : s.sinks)
            if (k.dropped.get() > 0)
                st = k;
        assertNotNull(st);
        assertEquals("only the stuck one dropped", dropped, st.dropped.get());
        assertTrue("bounded: " + st.queued.get(), st.queued.get() <= nmea_out.QUEUE_BYTES_MAX);
        // the server loop closes it once it took nothing for STUCK_NS (now moved forward)
        nmea_out.sweep(s, false, st.full_since_ns + nmea_out_rules.STUCK_NS);
        wait_for("the stuck client is gone", () -> nmea_out.clients(s) == 1, 5000);
        final String t = sinks();
        assertTrue(t, t.contains("output: closed a client that took nothing for 30 s"));
    }

    @Test
    public void s3_a_client_that_leaves_is_removed_and_counted() throws Exception {
        final int port = free_port();
        final nmea_out.state s = start(true, false, port, false, "", 0, null);
        wait_for("listening", () -> "listening".equals(s.server_state), 3000);
        final Socket c = connect(port);
        wait_for("1 client", () -> nmea_out.clients(s) == 1, 3000);
        c.close();
        final byte[] read = ascii(GGA + "\r\n");
        wait_for("the writer saw the close", () -> {
            nmea_out.offer(s, read, read.length);
            return nmea_out.clients(s) == 0;
        }, 5000);
        final Socket c2 = connect(port);
        wait_for("a new client", () -> nmea_out.clients(s) == 1, 3000);
        nmea_out.offer(s, read, read.length);
        assertEquals(GGA + "\r\n", read_n(c2.getInputStream(), GGA.length() + 2));
        assertEquals(2L, ((Number) nmea_out.status(s).get("served")).longValue());
        final String t = sinks();
        assertTrue(t, t.contains("output: a client left ("));
    }

    @Test
    public void s4_port_in_use_is_retried_and_taken_once_free() throws Exception {
        final int port = free_port();
        final ServerSocket other = new ServerSocket();
        other.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
        closeables.add(other);
        final nmea_out.state s = start(true, false, port, false, "", 0, null);
        wait_for("port in use", () -> "port in use".equals(s.server_state), 3000);
        // the state is set before its line is written: wait for the line itself
        wait_for_line("output: the server could not listen on port " + port + ": BindException (port in use?), trying again every 5 s");
        other.close();
        wait_for("listening after the retry", () -> "listening".equals(s.server_state), nmea_out.RETRY_MS + 3000);
        wait_for_line("output: server listening on port " + port + " (this device only) after failing");
    }

    @Test
    public void s5_network_switch_off_binds_loopback_only() throws Exception {
        final int port = free_port();
        final nmea_out.state s = start(true, false, port, false, "", 0, null);
        wait_for("listening", () -> "listening".equals(s.server_state), 3000);
        assertTrue(s.ss.getInetAddress().isLoopbackAddress());
        // from another address of this machine: refused
        final InetAddress lan = lan_address();
        if (lan != null) {
            boolean refused = false;
            try (Socket c = new Socket()) {
                c.connect(new InetSocketAddress(lan, port), 2000);
            } catch (Exception e) {
                refused = true;
            }
            assertTrue("not reachable on " + lan, refused);
        }
        nmea_out.stop(s, "next");
        assertTrue(nmea_out.await_end(s, 5000));
        final nmea_out.state n = start(true, true, port, false, "", 0, null);
        wait_for("listening", () -> "listening".equals(n.server_state), 3000);
        assertTrue("the second switch: every address", n.ss.getInetAddress().isAnyLocalAddress());
        assertTrue(sinks().contains("(other devices allowed)"));
        if (lan != null) {
            try (Socket c = new Socket()) {
                c.connect(new InetSocketAddress(lan, port), 2000);
            }
        }
    }

    static InetAddress lan_address() throws Exception {
        for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!ni.isUp() || ni.isLoopback())
                continue;
            for (InetAddress a : Collections.list(ni.getInetAddresses()))
                if (a instanceof Inet4Address && !a.isLoopbackAddress())
                    return a;
        }
        return null;
    }

    @Test
    public void s6_the_ninth_client_is_refused() throws Exception {
        final int port = free_port();
        final nmea_out.state s = start(true, false, port, false, "", 0, null);
        wait_for("listening", () -> "listening".equals(s.server_state), 3000);
        for (int i = 0; i < nmea_out.CLIENTS_MAX; i++)
            connect(port);
        wait_for("full", () -> nmea_out.clients(s) == nmea_out.CLIENTS_MAX, 3000);
        final Socket extra = connect(port);
        assertEquals("closed by the server", -1, extra.getInputStream().read());
        // admit() closes the socket first and counts after: wait for the count, not for the close (R6-C)
        wait_for("the refusal is counted", () -> ((Number) nmea_out.status(s).get("refused")).longValue() >= 1, 3000);
        assertEquals(1L, ((Number) nmea_out.status(s).get("refused")).longValue());
        assertEquals(nmea_out.CLIENTS_MAX, nmea_out.clients(s));
    }

    @Test
    public void s7_tcp_client_sends_reconnects_and_stops() throws Exception {
        final ServerSocket app = new ServerSocket(0, 4, InetAddress.getLoopbackAddress()); // an app that listens
        closeables.add(app);
        app.setSoTimeout(5000);
        final nmea_out.state s = start(false, false, nmea_out_rules.DEFAULT_PORT, true, "localhost", app.getLocalPort(), "GGA");
        Socket in = app.accept();
        closeables.add(in);
        in.setSoTimeout(3000);
        wait_for("connected", () -> "connected".equals(s.client_state), 3000);
        final byte[] read = ascii(GSV + "\r\n" + GGA + "\r\n");
        nmea_out.offer(s, read, read.length);
        assertEquals(GGA + "\r\n", read_n(in.getInputStream(), GGA.length() + 2));
        // the app closes: the client notices at its next write and connects again after RETRY_MS
        in.close();
        wait_for("retrying", () -> {
            nmea_out.offer(s, read, read.length);
            return "retrying".equals(s.client_state);
        }, 5000);
        app.setSoTimeout((int) nmea_out.RETRY_MS + 5000);
        in = app.accept();
        closeables.add(in);
        in.setSoTimeout(3000);
        wait_for("connected again", () -> "connected".equals(s.client_state), 3000);
        nmea_out.offer(s, read, read.length);
        assertEquals(GGA + "\r\n", read_n(in.getInputStream(), GGA.length() + 2));
        nmea_out.stop(s, "session ended");
        assertTrue(nmea_out.await_end(s, 5000));
        assertEquals("off", nmea_out.status(s).get("client"));
        assertEquals("the stop closes the connection", -1, in.getInputStream().read());
    }

    @Test
    public void s8_unreachable_host_retries_quietly_and_never_names_it() throws Exception {
        final int dead = free_port(); // nobody listens there
        final nmea_out.state s = start(false, false, 0, true, "127.0.0.1", dead, null);
        wait_for("retrying", () -> "retrying".equals(s.client_state), 5000);
        Thread.sleep(nmea_out.RETRY_MS + 1000); // a second failed try: counted, not written
        final String t = sinks();
        synchronized (seen) {
            assertEquals(t, 1, seen.stream().filter(m -> m.contains("could not connect to the host")).count());
        }
        assertTrue(t, t.contains("output: could not connect to the host (set), port " + dead + ": ConnectException, trying again every 5 s"));
        assertFalse(t, t.contains("127.0.0.1"));
        nmea_out.stop(s, "x");
        assertTrue("stop wakes the retry sleep", nmea_out.await_end(s, 2000));
    }

    @Test
    public void s9_stop_frees_the_port_and_ends_every_client() throws Exception {
        final int port = free_port();
        nmea_out.start_shared(nmea_out_rules.from_args(new HashMap<>(Map.of(nmea_out_rules.ARG_SERVER, true, nmea_out_rules.ARG_PORT, port))));
        final nmea_out.state s = nmea_out.current();
        assertNotNull(s);
        wait_for("listening", () -> "listening".equals(s.server_state), 3000);
        final Socket c = connect(port);
        wait_for("1 client", () -> nmea_out.clients(s) == 1, 3000);
        nmea_out.stop_shared("session ended");
        assertNull(nmea_out.current());
        assertTrue(nmea_out.await_end(s, 5000));
        assertEquals(-1, c.getInputStream().read());
        try (ServerSocket again = new ServerSocket()) {
            again.setReuseAddress(true);
            again.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
        }
        assertEquals("off", nmea_out.status(nmea_out.current()).get("server"));
        // after the stop, reads go nowhere and cost nothing
        final byte[] read = ascii(GGA + "\r\n");
        nmea_out.offer(nmea_out.current(), read, read.length);
        nmea_out.offer(s, read, read.length);
        assertTrue(sinks().contains("output: stopped (session ended); 0 sentences out, 1 clients served, 0 bytes dropped"));
        // a new session replaces the old one: one server at a time
        nmea_out.start_shared(nmea_out_rules.from_args(new HashMap<>(Map.of(nmea_out_rules.ARG_SERVER, true, nmea_out_rules.ARG_PORT, port))));
        final nmea_out.state a = nmea_out.current();
        wait_for("listening", () -> "listening".equals(a.server_state), 3000);
        nmea_out.start_shared(nmea_out_rules.from_args(new HashMap<>(Map.of(nmea_out_rules.ARG_SERVER, true, nmea_out_rules.ARG_PORT, port))));
        final nmea_out.state b = nmea_out.current();
        assertTrue(a.stopped.get());
        wait_for("the new one listens on the same port", () -> "listening".equals(b.server_state), 3000);
        started.add(a);
        started.add(b);
    }

    @Test
    public void s10_nothing_personal_in_the_trace() throws Exception {
        final int port = free_port();
        final nmea_out.state s = start(true, true, port, true, "rtk-base.myfarm.example", free_port(), null);
        wait_for("listening", () -> "listening".equals(s.server_state), 3000);
        wait_for("client tried", () -> "retrying".equals(s.client_state), 15000);
        final Socket c = connect(port);
        wait_for("1 client", () -> nmea_out.clients(s) == 1, 3000);
        final byte[] read = ascii(GGA + "\r\n");
        nmea_out.offer(s, read, read.length);
        read_n(c.getInputStream(), read.length);
        c.close();
        wait_for("gone", () -> {
            nmea_out.offer(s, read, read.length);
            return nmea_out.clients(s) == 0;
        }, 5000);
        // the writer tells "a client left" after it is off the list: a stop before that line keeps it unsaid
        wait_for("the leave is told", () -> {
            try {
                return sinks().contains("output: a client left");
            } catch (Exception e) {
                return false;
            }
        }, 3000);
        nmea_out.stop(s, "end");
        final String t = sinks();
        for (String bad : new String[]{"myfarm", "rtk-base", "127.0.0.1", "/127", "1345.0000", "GPGGA"})
            assertFalse(bad + " in " + t, t.contains(bad));
        assertTrue(t, t.contains("output: a client left"));
    }

    @Test
    public void utc_time_is_cut_never_rounded_to_sixty_seconds() {
        java.util.HashMap<String, Object> p = new java.util.HashMap<>();
        p.put("ANY_rmc_ts", (double) (12 * 3_600_000L + 2 * 60_000L + 59_996L));
        assertEquals("120259.99", location_extras.utc_time(p));
        p.put("ANY_rmc_ts", (double) (23 * 3_600_000L + 59 * 60_000L + 59_999L));
        assertEquals("235959.99", location_extras.utc_time(p));
        p.put("ANY_rmc_ts", (double) (12 * 3_600_000L + 3 * 60_000L + 400L));
        assertEquals("120300.40", location_extras.utc_time(p));
    }
}
