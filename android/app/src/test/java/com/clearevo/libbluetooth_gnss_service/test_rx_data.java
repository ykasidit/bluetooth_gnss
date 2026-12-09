package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.LinkedBlockingQueue;

/*
 * The Receiver data page's Java side (WP4): rx_frames (the framer), rx_tap (the bounded tap
 * filled by rfcomm_conn_mgr.deliver_rx, the delivery point of every source), the service's send
 * and Save, and the privacy rule: the lines hold positions and never reach the trace, logcat
 * or the Log page.
 */
public class test_rx_data {

    // ---- frames ----

    static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    static String nmea(String body) {
        int x = 0;
        for (int i = 0; i < body.length(); i++)
            x ^= body.charAt(i);
        return String.format(Locale.US, "$%s*%02X", body, x);
    }

    static byte[] ubx(int cls, int id, byte[] payload) {
        final byte[] f = new byte[8 + payload.length];
        f[0] = (byte) 0xb5;
        f[1] = 0x62;
        f[2] = (byte) cls;
        f[3] = (byte) id;
        f[4] = (byte) (payload.length & 0xff);
        f[5] = (byte) (payload.length >> 8);
        System.arraycopy(payload, 0, f, 6, payload.length);
        final int[] ck = rx_frames.ubx_ck(f, 2, 4 + payload.length);
        f[6 + payload.length] = (byte) ck[0];
        f[7 + payload.length] = (byte) ck[1];
        return f;
    }

    static byte[] rtcm(int msg, int len) {
        final byte[] f = new byte[6 + len];
        f[0] = (byte) 0xd3;
        f[1] = (byte) ((len >> 8) & 3);
        f[2] = (byte) (len & 0xff);
        f[3] = (byte) (msg >> 4);
        f[4] = (byte) ((msg & 15) << 4);
        for (int i = 5; i < 3 + len; i++)
            f[i] = (byte) (i * 7);
        final int crc = rx_frames.crc24q(f, 0, 3 + len);
        f[3 + len] = (byte) (crc >> 16);
        f[4 + len] = (byte) (crc >> 8);
        f[5 + len] = (byte) crc;
        return f;
    }

    static byte[] cat(byte[]... parts) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts)
            o.write(p, 0, p.length);
        return o.toByteArray();
    }

    static List<rx_frames.item> frame(byte[] all, int chunk) {
        final rx_frames.state s = new rx_frames.state();
        final List<rx_frames.item> out = new ArrayList<>();
        for (int i = 0; i < all.length; i += chunk) {
            final int n = Math.min(chunk, all.length - i);
            rx_frames.feed(s, java.util.Arrays.copyOfRange(all, i, i + n), n, 0, 1000, out);
        }
        return out;
    }

    static String ids(List<rx_frames.item> l) {
        final StringBuilder sb = new StringBuilder();
        for (rx_frames.item it : l)
            sb.append(it.id).append('|');
        return sb.toString();
    }

    static final String GGA = nmea("GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,");
    static final String RMC = nmea("GNRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W");

    @Test
    public void nmea_lines_whole_whatever_the_read_size() {
        final byte[] all = ascii(GGA + "\r\n" + RMC + "\r\n" + "$PUBX,00,123519.00,4807.03800,N*00\r\n");
        for (int chunk : new int[]{1, 2, 7, 20, 64, 4096}) {
            final List<rx_frames.item> l = frame(all, chunk);
            assertEquals("chunk " + chunk, "GPGGA|GNRMC|PUBX|", ids(l));
            assertEquals(GGA, l.get(0).text);
            assertEquals(rx_frames.CS_OK, l.get(0).cs);
            assertEquals(rx_frames.CS_OK, l.get(1).cs);
            assertEquals("a wrong checksum is shown as wrong", rx_frames.CS_BAD, l.get(2).cs);
            assertEquals("nmea", l.get(0).kind);
            assertEquals(GGA.length() + 2, l.get(0).n);
        }
        assertEquals(rx_frames.CS_NONE, rx_frames.nmea_cs("$GPTXT,01,01,02,no checksum"));
        assertEquals(rx_frames.CS_NONE, rx_frames.nmea_cs("$GPGGA,1*ZZ"));
        assertEquals("?", rx_frames.nmea_id("$gp,1"));
        assertEquals("?", rx_frames.nmea_id("$,1"));
        assertEquals("?", rx_frames.nmea_id("$ABCDEFGHIJKL,1"));
    }

    @Test
    public void ubx_and_rtcm_frames_named_and_checked() {
        final byte[] ack = ubx(0x05, 0x01, new byte[]{0x06, 0x01});
        final byte[] nak = ubx(0x05, 0x00, new byte[]{0x06, 0x08});
        final byte[] ver = new byte[30 + 10 + 30];
        System.arraycopy(ascii("ROM CORE 3.01 (107888)"), 0, ver, 0, 22);
        System.arraycopy(ascii("00080000"), 0, ver, 30, 8);
        System.arraycopy(ascii("PROTVER=18.00"), 0, ver, 40, 13);
        final byte[] all = cat(ascii(GGA + "\r\n"), ack, nak, ubx(0x0a, 0x04, ver), rtcm(1005, 19), ubx(0x7f, 0x7e, new byte[3]),
                ubx(0x04, 0x02, ascii("ANTSTATUS=OK")), ascii(RMC + "\r\n"));
        for (int chunk : new int[]{1, 5, 4096}) {
            final List<rx_frames.item> l = frame(all, chunk);
            assertEquals("chunk " + chunk, "GPGGA|UBX ACK-ACK|UBX ACK-NAK|UBX MON-VER|RTCM3 1005|UBX 7F-7E|UBX INF-NOTICE|GNRMC|", ids(l));
            assertEquals("accepted: CFG-MSG", l.get(1).info);
            assertEquals("refused: CFG-RATE", l.get(2).info);
            assertEquals("software ROM CORE 3.01 (107888), hardware 00080000, PROTVER=18.00", l.get(3).info);
            assertEquals("ANTSTATUS=OK", l.get(6).info);
            assertTrue(l.get(1).text.startsWith("B5 62 05 01 02 00 06 01"));
            assertEquals("rtcm", l.get(4).kind);
        }
    }

    @Test
    public void damaged_frames_are_hex_never_lost_lines_never_a_crash() {
        final byte[] bad_ubx = ubx(0x01, 0x07, new byte[92]);
        bad_ubx[20] ^= 0x40; // checksum no longer matches
        final byte[] bad_rtcm = rtcm(1077, 40);
        bad_rtcm[10] ^= 1;
        final byte[] huge_len = {(byte) 0xb5, 0x62, 0x01, 0x07, (byte) 0xff, (byte) 0xff};
        final byte[] all = cat(bad_ubx, ascii(GGA + "\r\n"), bad_rtcm, ascii(RMC + "\r\n"), huge_len, ascii(GGA + "\r\n"));
        final List<rx_frames.item> l = frame(all, 3);
        final List<String> nmea = new ArrayList<>();
        int bin_bytes = 0;
        for (rx_frames.item it : l) {
            if (it.kind.equals("nmea"))
                nmea.add(it.id);
            else
                assertEquals("bin", it.kind);
            if (it.kind.equals("bin"))
                bin_bytes += it.n;
        }
        assertEquals("[GPGGA, GNRMC, GPGGA]", nmea.toString());
        assertEquals("every damaged byte is shown", bad_ubx.length + bad_rtcm.length + huge_len.length, bin_bytes);

        // a text answer (no $) is a text line; CR/LF alone is nothing
        final List<rx_frames.item> t = frame(ascii("OK\r\n\r\n\n$GPTXT,01,01,02,ANT OK*00\r\n"), 4);
        assertEquals("text|GPTXT|", ids(t));
        assertEquals("OK", t.get(0).text);

        // a sentence that never ends: cut at LINE_MAX as text, never held for ever
        final StringBuilder sb = new StringBuilder("$GPGGA");
        while (sb.length() < 3 * rx_frames.LINE_MAX)
            sb.append(",1");
        final List<rx_frames.item> long_l = frame(ascii(sb.toString()), 50);
        assertFalse(long_l.isEmpty());
        for (rx_frames.item it : long_l)
            assertTrue(it.text.length() <= rx_frames.LINE_MAX);
    }

    @Test
    public void random_garbage_never_crashes_and_keeps_its_buffer_bounded() {
        final Random r = new Random(7);
        final rx_frames.state s = new rx_frames.state();
        final List<rx_frames.item> out = new ArrayList<>();
        long in = 0, shown = 0;
        for (int i = 0; i < 3000; i++) {
            final byte[] b = new byte[1 + r.nextInt(600)];
            r.nextBytes(b);
            if (i % 5 == 0)
                b[r.nextInt(b.length)] = (byte) 0xb5;
            rx_frames.feed(s, b, b.length, 0, 0, out);
            in += b.length;
            assertTrue(s.len <= rx_frames.PEND_MAX);
        }
        for (rx_frames.item it : out)
            shown += it.n;
        assertTrue("bytes shown + held = bytes in (CR/LF-only runs aside): " + shown + " " + s.len + " " + in, shown + s.len <= in && shown + s.len > in * 9 / 10);
        // nothing in, nothing out
        final List<rx_frames.item> none = new ArrayList<>();
        rx_frames.feed(s, null, 5, 0, 0, none);
        rx_frames.feed(s, new byte[0], 0, 0, 0, none);
        rx_frames.feed(s, new byte[3], -1, 0, 0, none);
        assertTrue(none.isEmpty());
    }

    @Test
    public void qstarz_chunk_and_decoded_objects() throws Exception {
        final List<rx_frames.item> out = new ArrayList<>();
        rx_frames.feed(new rx_frames.state(), new byte[]{1, 2, 3}, 3, 1, 5, out);
        assertEquals("QSTARZ BLE", out.get(0).id);
        assertEquals("01 02 03", out.get(0).text);

        final JSONObject pvt = new JSONObject("{\"type\":\"ubx\",\"ubx_type\":\"NAV-PVT\",\"fix_type\":\"3D\",\"num_sv\":14,\"lat\":-33.8567844,"
                + "\"lon\":151.2152967,\"h_msl_mm\":12345,\"h_acc_mm\":520,\"p_dop\":1.2,\"year\":2026,\"month\":12,\"day\":8,\"hour\":1,\"min\":2,\"sec\":3}");
        assertTrue(rx_frames.decoded_kind(pvt));
        assertEquals("3D, 14 sats, 33.8567844 S 151.2152967 E, MSL 12.3 m, hAcc 0.52 m, pDOP 1.20, 2026-12-08 01:02:03 UTC",
                rx_frames.summary(pvt, 0).text);
        final JSONObject bare = new JSONObject("{\"type\":\"ubx\",\"ubx_type\":\"NAV-PVT\"}");
        assertEquals("-, - sats, position -, MSL - m, hAcc - m, pDOP -, time -", rx_frames.summary(bare, 0).text);
        final JSONObject q = new JSONObject("{\"fix_status\":3,\"fix_status_matched\":\"3D fix\",\"rcr\":1,\"satellite_count_used\":9,"
                + "\"satellite_count_view\":12,\"latitude\":13.75,\"longitude\":100.5,\"float_height_m\":5.5,\"float_speed_kmh\":0,\"battery_percent\":80}");
        assertTrue(rx_frames.decoded_kind(q));
        assertEquals("QSTARZ", rx_frames.summary(q, 0).id);
        assertEquals("3D fix, 9 of 12 sats used, 13.7500000 N 100.5000000 E, height 5.5 m, speed 0.0 km/h, battery 80 %", rx_frames.summary(q, 0).text);
        assertFalse(rx_frames.decoded_kind(new JSONObject("{\"type\":\"nmea\"}")));
        assertFalse(rx_frames.decoded_kind(new JSONObject("{\"type\":\"ubx\",\"ubx_type\":\"0x0A-0x04\"}")));
        assertFalse(rx_frames.decoded_kind(null));
    }

    // ---- the tap ----

    @Test
    public void closed_tap_copies_nothing() {
        final rx_tap.state s = new rx_tap.state();
        rx_tap.offer(s, ascii(GGA + "\r\n"), GGA.length() + 2, 0, 1, 1);
        assertEquals(0, s.q.size());
        assertEquals(0, s.queued_bytes.get());
    }

    @Test
    public void open_tap_hands_lines_to_the_poll_and_drops_when_full_without_blocking() throws Exception {
        final rx_tap.state s = new rx_tap.state();
        rx_tap.open(s, 0);
        rx_tap.offer(s, ascii(GGA + "\r\n" + RMC.substring(0, 10)), GGA.length() + 12, 0, 1, 1);
        rx_tap.offer(s, ascii(RMC.substring(10) + "\r\n"), RMC.length() - 8, 0, 2, 2);
        rx_tap.polled p = rx_tap.poll(s, 3);
        assertEquals("GPGGA|GNRMC|", ids(p.lines));
        assertEquals(0, p.dropped_bytes);
        assertEquals(0, s.queued_bytes.get());

        // the page stops polling: the reader thread never waits, the excess is counted
        final byte[] k = new byte[1024];
        final long t0 = System.nanoTime();
        for (int i = 0; i < 2000; i++)
            rx_tap.offer(s, k, k.length, 0, 5, 5);
        assertTrue("never blocks", System.nanoTime() - t0 < 2_000_000_000L);
        assertTrue(s.queued_bytes.get() <= rx_tap.QUEUE_BYTES_MAX);
        p = rx_tap.poll(s, 6);
        assertEquals(2000L * 1024 - rx_tap.QUEUE_BYTES_MAX, p.dropped_bytes);
        assertTrue(p.lines.size() <= rx_tap.POLL_LINES_MAX);
        assertEquals("bin lines past the cap are counted", 512 * 1024 / rx_frames.BIN_RUN_MAX - rx_tap.POLL_LINES_MAX, p.dropped_lines);

        // a page that went away without closing: the tap closes itself after IDLE_NS
        rx_tap.offer(s, k, k.length, 0, 6 + rx_tap.IDLE_NS + 1, 7);
        assertFalse(s.open);
        assertEquals(0, s.q.size());
        // and the next poll opens it again
        rx_tap.poll(s, 6 + rx_tap.IDLE_NS + 2);
        assertTrue(s.open);
        rx_tap.close(s);
        assertFalse(s.open);
    }

    @Test
    public void poll_map_is_what_dart_reads() {
        final rx_tap.state s = new rx_tap.state();
        rx_tap.open(s, 0);
        rx_tap.offer(s, ascii(GGA + "\r\n"), GGA.length() + 2, 0, 1, 1234);
        final java.util.Map<String, Object> m = rx_tap.poll_map(rx_tap.poll(s, 2), true, false);
        assertEquals(true, m.get("connected"));
        assertEquals(false, m.get("writable"));
        @SuppressWarnings("unchecked") final java.util.Map<String, Object> l = (java.util.Map<String, Object>) ((List<?>) m.get("lines")).get(0);
        assertEquals("nmea", l.get("k"));
        assertEquals("GPGGA", l.get("id"));
        assertEquals(GGA, l.get("t"));
        assertEquals(1234L, l.get("ts"));
        assertEquals(1, l.get("cs"));
    }

    // the real delivery point of every source, with the real Rust parser: the page gets the
    // raw lines and the decoded NAV-PVT, the service gets every object as before
    static final class cb_rec implements rfcomm_conn_callbacks {
        final List<JSONObject> objects = new ArrayList<>();
        int rx = 0;

        public void on_rfcomm_connected() {
        }

        public void on_rfcomm_disconnected() {
        }

        public void on_read_object(JSONObject o) {
            objects.add(o);
        }

        public void on_bt_rx(byte[] b, int n) {
            rx += n;
        }

        public void on_target_tcp_connected() {
        }

        public void on_target_tcp_disconnected() {
        }
    }

    static byte[] nav_pvt() {
        final byte[] p = new byte[92];
        p[4] = (byte) 0xea; // year 2026
        p[5] = 0x07;
        p[6] = 12;
        p[7] = 8;
        p[20] = 3; // 3D
        p[23] = 11; // sats
        final int lon = 1005018000, lat = 137563000;
        for (int i = 0; i < 4; i++) {
            p[24 + i] = (byte) (lon >> (8 * i));
            p[28 + i] = (byte) (lat >> (8 * i));
        }
        return ubx(0x01, 0x07, p);
    }

    // stream_conn's reader loop until the stream ends (it throws "end of stream" then)
    static void read_to_end(java.io.InputStream in, rfcomm_conn_callbacks cb) {
        try {
            stream_conn.read_loop(in, cb, NativeParser::feed_bytes, () -> false);
        } catch (java.io.IOException e) {
            assertEquals("end of stream", e.getMessage());
        }
    }

    @Test
    public void every_source_reaches_the_tap_through_deliver_rx() throws Exception {
        rx_tap.open(rx_tap.shared, System.nanoTime());
        try {
            NativeParser.reset();
            final cb_rec cb = new cb_rec();
            final byte[] all = cat(ascii(GGA + "\r\n"), nav_pvt(), ascii(RMC + "\r\n"));
            // Bluetooth classic / BLE NUS: the watcher's / GATT callback's call
            rfcomm_conn_mgr.deliver_rx(all, all.length, 0, cb, NativeParser::feed_bytes);
            rx_tap.polled p = rx_tap.poll(rx_tap.shared, System.nanoTime());
            // the decoded line follows the read its frame came in
            assertEquals("GPGGA|UBX NAV-PVT|GNRMC|NAV-PVT|", ids(p.lines));
            assertTrue(p.lines.get(3).text, p.lines.get(3).text.startsWith("3D, 11 sats, 13.7563000 N 100.5018000 E"));
            assertTrue("the service still gets the parser's objects", cb.objects.size() >= 3);
            assertEquals(all.length, cb.rx);

            // USB serial / TCP: stream_conn's reader loop
            NativeParser.reset();
            final ByteArrayInputStream in = new ByteArrayInputStream(cat(ascii(RMC + "\r\n"), ascii(GGA + "\r\n")));
            read_to_end(in, cb);
            p = rx_tap.poll(rx_tap.shared, System.nanoTime());
            assertEquals("GNRMC|GPGGA|", ids(p.lines));

            // BLE Qstarz characteristic (hint 1)
            rfcomm_conn_mgr.deliver_rx(new byte[20], 20, 1, cb, (b, n, h) -> "[]");
            p = rx_tap.poll(rx_tap.shared, System.nanoTime());
            assertEquals("QSTARZ BLE|", ids(p.lines));
        } finally {
            rx_tap.close(rx_tap.shared);
            NativeParser.reset();
        }
        // closed again: the read path copies nothing
        rfcomm_conn_mgr.deliver_rx(ascii(GGA + "\r\n"), GGA.length() + 2, 0, new cb_rec(), (b, n, h) -> "[]");
        assertEquals(0, rx_tap.shared.q.size());
    }

    @Test
    public void send_checks_and_kinds() {
        assertEquals(rx_tap.NOT_CONNECTED, rx_tap.send_check(false, true, new byte[1]));
        assertEquals(rx_tap.NO_WRITES, rx_tap.send_check(true, false, new byte[1]));
        assertEquals(rx_tap.BAD_SIZE, rx_tap.send_check(true, true, new byte[0]));
        assertEquals(rx_tap.BAD_SIZE, rx_tap.send_check(true, true, null));
        assertEquals(rx_tap.BAD_SIZE, rx_tap.send_check(true, true, new byte[rx_tap.SEND_MAX + 1]));
        assertEquals(rx_tap.SENT, rx_tap.send_check(true, true, new byte[rx_tap.SEND_MAX]));
        assertEquals("text", rx_tap.send_kind("text"));
        assertEquals("other", rx_tap.send_kind("4807.038,N"));
        assertEquals("other", rx_tap.send_kind(null));
        assertEquals("other", rx_tap.send_kind(5));
    }

    // ---- the service: send, Save, and the privacy rule ----

    File trace;
    PrintStream out0;
    ByteArrayOutputStream out;
    final List<String> seen = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_rx", ".txt");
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
        System.setOut(out0);
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
        rx_tap.close(rx_tap.shared);
    }

    /** Everything the three sinks got: trace file, logcat stand-in, Log page observer. */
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

    static final class link implements gnss_link {
        final LinkedBlockingQueue<byte[]> q = new LinkedBlockingQueue<>();
        boolean up = true, writes = true;

        public void connect() {
        }

        public boolean is_connected() {
            return up;
        }

        public boolean is_conn_state_watcher_alive() {
            return up;
        }

        public void add_send_buffer(byte[] buffer) {
            q.add(buffer);
        }

        public boolean takes_writes() {
            return writes;
        }

        public void close() {
        }
    }

    static bluetooth_gnss_service svc(gnss_link l) throws Exception {
        final bluetooth_gnss_service s = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        s.g_rfcomm_mgr = l;
        return s;
    }

    @Test
    public void send_goes_to_the_link_write_queue_and_is_logged_as_kind_and_length_only() throws Exception {
        final link l = new link();
        final bluetooth_gnss_service s = svc(l);
        final byte[] cmd = ascii(nmea("PUBX,41,1,0007,0003,19200,0") + "\r\n");
        assertEquals(rx_tap.SENT, s.rx_send(cmd, "text"));
        assertEquals(1, l.q.size());
        assertTrue(java.util.Arrays.equals(cmd, l.q.poll()));
        assertTrue(s.link_takes_writes());
        // a base position typed by the person: sent, never logged
        final byte[] base = ascii("$PQTMCFGSVIN,W,2,0,0,-1234567.8901,5432109.8765,1234567.1234*00\r\n");
        assertEquals(rx_tap.SENT, s.rx_send(base, "text"));
        assertEquals(rx_tap.SENT, s.rx_send(new byte[]{1, 2, 3}, "file"));
        final String all = sinks();
        assertTrue(all, all.contains("receiver data: sent " + cmd.length + " bytes (text) to the receiver"));
        assertFalse("command bytes in a log: " + all, all.contains("PUBX") || all.contains("1234567") || all.contains("PQTM"));
        assertFalse("a file's parts are not logged one by one", all.contains("bytes (file)"));

        assertEquals(2, l.q.size());
        l.q.clear();
        l.writes = false; // Bluetooth LE
        assertEquals(rx_tap.NO_WRITES, s.rx_send(cmd, "text"));
        assertFalse(s.link_takes_writes());
        l.up = false;
        assertEquals(rx_tap.NOT_CONNECTED, s.rx_send(cmd, "text"));
        assertEquals(rx_tap.NOT_CONNECTED, svc(null).rx_send(cmd, "text"));
        assertTrue(l.q.isEmpty());
    }

    @Test
    public void ble_link_takes_no_writes() throws Exception {
        final rfcomm_conn_mgr m = (rfcomm_conn_mgr) test_review_round1.alloc(rfcomm_conn_mgr.class);
        m.m_ble_mode = true;
        assertFalse(m.takes_writes());
        m.m_ble_mode = false;
        assertTrue(m.takes_writes());
    }

    @Test
    public void save_starts_and_stops_the_existing_rx_log_in_a_running_session() throws Exception {
        final File dir = Files.createTempDirectory("rxlog").toFile();
        try {
            final bluetooth_gnss_service s = svc(new link());
            s.logfile_folder = dir;
            s.log_name_sdf = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US);
            s.m_log_bt_rx_log_uri = "";
            assertTrue(s.rx_log_set(true));
            assertTrue(s.rx_log_set(true)); // already on: the same file
            s.on_bt_rx(ascii(GGA + "\r\n"), GGA.length() + 2);
            s.m_log_bt_rx_fos.flush();
            final File rx = s.logfile_rx;
            assertTrue(rx.getName().endsWith("_rx.txt"));
            assertEquals(GGA + "\r\n", new String(Files.readAllBytes(rx.toPath()), StandardCharsets.US_ASCII));
            assertTrue(s.rx_log_set(false));
            assertNull(s.m_log_bt_rx_fos);
            assertEquals("", s.m_log_bt_rx_log_uri);
            s.on_bt_rx(ascii(RMC + "\r\n"), RMC.length() + 2); // stopped: nothing more
            assertEquals(GGA.length() + 2, rx.length());
            final String all = sinks();
            assertTrue(all.contains("receiver data: saving started"));
            assertTrue(all.contains("receiver data: saving stopped"));
            assertFalse(trace_leak.holds(all, "4807"));
        } finally {
            for (File f : dir.listFiles())
                f.delete();
            dir.delete();
        }
    }

    // The privacy rule through the real path: positions in NMEA and NAV-PVT, read with the page
    // open, polled, framed and decoded - none of it reaches the trace, logcat or the Log page.
    @Test
    public void lines_with_positions_never_reach_the_trace_logcat_or_the_log_page() throws Exception {
        rx_tap.open(rx_tap.shared, System.nanoTime());
        NativeParser.reset();
        final cb_rec cb = new cb_rec();
        final byte[] all = cat(ascii(GGA + "\r\n"), nav_pvt(), ascii(RMC + "\r\n"), ascii("$GPGGA,garbage 4807.038\r\n"),
                new byte[]{(byte) 0xb5, 0x62, 1, 7, 5, 0, 1});
        for (int i = 0; i < 50; i++)
            rfcomm_conn_mgr.deliver_rx(all, all.length, 0, cb, NativeParser::feed_bytes);
        final ByteArrayInputStream in = new ByteArrayInputStream(all);
        read_to_end(in, cb);
        final rx_tap.polled p = rx_tap.poll(rx_tap.shared, System.nanoTime());
        final java.util.Map<String, Object> m = rx_tap.poll_map(p, true, true);
        assertTrue("premise: the page got the positions", m.toString().contains("4807.038") && m.toString().contains("13.7563000"));
        NativeParser.reset();
        final String sunk = sinks();
        for (String pos : new String[]{"4807", "01131", "13.756", "100.501", "1005018000", "137563000"})
            assertFalse(pos + " in a log: " + sunk, trace_leak.holds(sunk, pos));
    }
}
