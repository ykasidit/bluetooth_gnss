package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/*
 * WP14 (Dec 2026): the phone's position as the caster's GGA (mock fixes refused), the NTRIP
 * retry back-off, the caster kept while the receiver reconnects, the stream's systems and
 * bands from RTCM MSM headers and the station position (1005/1006), corrections data saved
 * beside the recording, the antHeight Location extra and the course low-pass filter.
 */
public class test_wp14 {

    File trace;
    final List<AutoCloseable> to_close = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_wp14", ".txt");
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
        Thread.sleep(50);
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
    }

    String text() throws Exception {
        Log.m_log_operations_fos.flush();
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    // the service on a clock the test sets (Location fixes carry elapsed-realtime times)
    public static class svc14 extends bluetooth_gnss_service {
        volatile long now_ns;

        @Override
        long elapsed_realtime_ns() {
            return now_ns;
        }
    }

    static svc14 svc() throws Exception {
        final svc14 s = (svc14) test_review_round1.alloc(svc14.class);
        test_review_ux3.set(s, "m_wake_guard", new Object());
        test_review_ux3.set(s, "m_mock_lock", new Object());
        s.m_phone_loc_permitted = true;
        return s;
    }

    // ---- RTCM frames built bit by bit

    static final class bitw {
        final byte[] b;
        int off; // bit 0 of the payload

        bitw(int bytes) {
            b = new byte[bytes];
        }

        void put(int pos, int len, long v) {
            for (int i = 0; i < len; i++) {
                final int bit = (int) ((v >> (len - 1 - i)) & 1);
                final int p = off + pos + i;
                if (bit != 0)
                    b[p >> 3] |= (byte) (1 << (7 - (p & 7)));
            }
        }
    }

    // a whole frame with the CRC: payload bits written by `w` starting at bit 0 of the payload
    static byte[] frame(int payload_len, java.util.function.Consumer<bitw> w) {
        final bitw x = new bitw(6 + payload_len);
        x.b[0] = (byte) 0xD3;
        x.b[1] = (byte) (payload_len >> 8 & 3);
        x.b[2] = (byte) payload_len;
        x.off = 24;
        w.accept(x);
        x.off = 0;
        final int crc = rx_frames.crc24q(x.b, 0, 3 + payload_len);
        x.b[3 + payload_len] = (byte) (crc >> 16);
        x.b[4 + payload_len] = (byte) (crc >> 8);
        x.b[5 + payload_len] = (byte) crc;
        return x.b;
    }

    // an MSM header with one satellite and the given signal IDs (1..32), cell mask 1 bit
    static byte[] msm(int type, int... sig_ids) {
        long mask = 0;
        for (int id : sig_ids)
            mask |= 1L << (32 - id);
        final long m = mask;
        return frame(30, w -> {
            w.put(0, 12, type);
            w.put(12, 12, 1234); // station
            w.put(24, 30, 123456); // epoch
            w.put(73, 64, 1L << 40); // one satellite (bits beyond 64 unused)
            w.put(137, 32, m);
        });
    }

    static byte[] st1005(double x, double y, double z) {
        return frame(19, w -> {
            w.put(0, 12, 1005);
            w.put(12, 12, 77);
            final int p = 12 + 12 + 6 + 4;
            w.put(p, 38, Math.round(x / 0.0001) & ((1L << 38) - 1));
            w.put(p + 40, 38, Math.round(y / 0.0001) & ((1L << 38) - 1));
            w.put(p + 80, 38, Math.round(z / 0.0001) & ((1L << 38) - 1));
        });
    }

    static byte[] cat(byte[]... parts) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts)
            o.write(p, 0, p.length);
        return o.toByteArray();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> sys(Map<String, Object> snap, String name) {
        return (Map<String, Object>) ((Map<String, Object>) snap.get("systems")).get(name);
    }

    // ---- 3. systems and bands in the stream

    @Test
    public void msm_signal_masks_name_the_bands_per_system() {
        final ntrip_stats st = new ntrip_stats();
        // GPS MSM7: 1C, 2W, 5Q; Galileo MSM4: 1C, 7Q; BeiDou MSM5: 2I, 5P, 7D and 1S (tentative: unknown)
        ntrip_stats.add(st, cat(msm(1077, 2, 10, 23), msm(1094, 2, 15), msm(1125, 2, 23, 25, 5)), 1);
        // GLONASS legacy L1+L2 and a GPS MSM4 (a lower level than the MSM7 seen)
        ntrip_stats.add(st, cat(frame(10, w -> w.put(0, 12, 1012)), msm(1074, 2)), 2);
        final Map<String, Object> m = ntrip_stats.snapshot(st, 3);
        assertEquals(Arrays.asList("L1", "L2", "L5"), sys(m, "GPS").get("bands"));
        assertEquals(7, sys(m, "GPS").get("msm"));
        assertEquals(Arrays.asList("E1", "E5b"), sys(m, "Galileo").get("bands"));
        assertEquals(4, sys(m, "Galileo").get("msm"));
        assertEquals(Arrays.asList("B1I", "B2a", "B2b"), sys(m, "BeiDou").get("bands"));
        assertEquals(Arrays.asList("G1", "G2"), sys(m, "GLONASS").get("bands"));
        assertEquals(0, sys(m, "GLONASS").get("msm"));
        assertNull("not in the stream", sys(m, "QZSS"));
        assertEquals(1L, m.get("unknown_signals"));
        assertNull("no 1005 yet", m.get("base_lat"));
    }

    @Test
    public void station_position_from_1005_and_bad_frames_are_ignored() {
        final rtcm_summary.state s = new rtcm_summary.state();
        // ECEF of 48.1173 N 11.5167 E, 520 m (WGS84)
        final double la = Math.toRadians(48.1173), lo = Math.toRadians(11.5167), h = 520;
        final double a = 6378137.0, e2 = 6.69437999014e-3, n = a / Math.sqrt(1 - e2 * Math.sin(la) * Math.sin(la));
        final double x = (n + h) * Math.cos(la) * Math.cos(lo), y = (n + h) * Math.cos(la) * Math.sin(lo), z = (n * (1 - e2) + h) * Math.sin(la);
        rtcm_summary.note(s, st1005(x, y, z));
        final HashMap<String, Object> m = new HashMap<>();
        rtcm_summary.put(s, m);
        assertEquals(48.1173, (Double) m.get("base_lat"), 1e-6);
        assertEquals(11.5167, (Double) m.get("base_lon"), 1e-6);
        // southern / western hemisphere: negative ECEF values (38-bit two's complement)
        final rtcm_summary.state s2 = new rtcm_summary.state();
        rtcm_summary.note(s2, st1005(-x, -y, -z));
        final HashMap<String, Object> m2 = new HashMap<>();
        rtcm_summary.put(s2, m2);
        assertEquals(-48.1173, (Double) m2.get("base_lat"), 1e-6);
        // through the stream counter, as the service feeds it
        final ntrip_stats st = new ntrip_stats();
        ntrip_stats.add(st, cat(msm(1077, 2), st1005(x, y, z)), 1);
        assertEquals(48.1173, (Double) ntrip_stats.snapshot(st, 2).get("base_lat"), 1e-6);
        assertEquals(11.5167 - 180, (Double) m2.get("base_lon"), 1e-6);
        // a base that sends 0,0,0, a truncated MSM, garbage and null: nothing, no throw
        final rtcm_summary.state s3 = new rtcm_summary.state();
        rtcm_summary.note(s3, st1005(0, 0, 0));
        rtcm_summary.note(s3, Arrays.copyOf(msm(1077, 2), 12));
        rtcm_summary.note(s3, new byte[]{1, 2, 3, 4, 5, 6, 7});
        rtcm_summary.note(s3, null);
        final HashMap<String, Object> m3 = new HashMap<>();
        rtcm_summary.put(s3, m3);
        assertNull(m3.get("base_lat"));
        assertTrue(((Map<?, ?>) m3.get("systems")).isEmpty());
        assertNull(rtcm_summary.unhex("zz 01"));
        assertArrayEquals(new byte[]{(byte) 0xd3, 1}, rtcm_summary.unhex("D3 01 ... (+5 bytes)"));
    }

    static void assertArrayEquals(byte[] a, byte[] b) {
        org.junit.Assert.assertArrayEquals(a, b);
    }

    @Test
    public void a_session_reset_forgets_the_summary() {
        final ntrip_stats st = new ntrip_stats();
        ntrip_stats.add(st, msm(1077, 2), 1);
        ntrip_stats.reset(st);
        assertTrue(((Map<?, ?>) ntrip_stats.snapshot(st, 2).get("systems")).isEmpty());
    }

    // ---- 2. back-off and the kept caster

    @Test
    public void retries_back_off_from_10_s_to_5_min() {
        assertEquals(0, ntrip_link_rules.retry_delay_ms(0));
        assertEquals(10_000, ntrip_link_rules.retry_delay_ms(1));
        assertEquals("the first minute keeps the old rhythm", 10_000, ntrip_link_rules.retry_delay_ms(6));
        assertEquals(20_000, ntrip_link_rules.retry_delay_ms(7));
        assertEquals(40_000, ntrip_link_rules.retry_delay_ms(8));
        assertEquals(160_000, ntrip_link_rules.retry_delay_ms(10));
        assertEquals(300_000, ntrip_link_rules.retry_delay_ms(11));
        assertEquals(300_000, ntrip_link_rules.retry_delay_ms(1_000_000));
        assertEquals(300_000, ntrip_link_rules.retry_delay_ms(Integer.MAX_VALUE));
        assertTrue(ntrip_link_rules.retry_due(0, 5, 7));
        assertFalse(ntrip_link_rules.retry_due(1_000_000, 1_010_000, 1));
        assertTrue(ntrip_link_rules.retry_due(1_000_000, 1_010_001, 1));
        assertFalse(ntrip_link_rules.retry_due(1_000_000, 1_040_000, 8));
        assertTrue(ntrip_link_rules.retry_due(1_000_000, 1_040_001, 8));
        assertTrue(ntrip_link_rules.keep_caster(true, true));
        assertFalse("the person's Disconnect", ntrip_link_rules.keep_caster(false, true));
        assertFalse("no retries", ntrip_link_rules.keep_caster(true, false));
        assertFalse(ntrip_link_rules.keep_expired(0, Long.MAX_VALUE));
        assertFalse(ntrip_link_rules.keep_expired(100, 100 + ntrip_link_rules.KEEP_AWAY_MAX_NS - 1));
        assertTrue(ntrip_link_rules.keep_expired(100, 100 + ntrip_link_rules.KEEP_AWAY_MAX_NS));
    }

    @Test
    public void a_refusing_caster_is_tried_again_later_each_time() throws Exception {
        final svc14 s = svc();
        s.g_rfcomm_mgr = new test_ntrip_parity.send_link();
        // nothing listens on port 9 of loopback: every try fails at once
        s.ntrip_session(test_ntrip_parity.args("127.0.0.1", 9, "MP", ntrip_cfg.K_GGA_SRC, "fixed", ntrip_cfg.K_GGA_POS, "1,1"));
        s.ntrip_tick(System.nanoTime());
        assertTrue(test_ntrip_parity.wait_for(() -> s.m_ntrip_reason != null && !s.is_trying_ntrip_connect(), 5000));
        assertEquals(1, s.m_ntrip_tries);
        // 15 s later: a second try (10 s after the first)
        s.last_ntrip_connect_retry = bluetooth_gnss_service.mono_ms() - 15_000;
        s.ntrip_tick(System.nanoTime());
        assertTrue(test_ntrip_parity.wait_for(() -> !s.is_trying_ntrip_connect(), 5000));
        assertEquals(2, s.m_ntrip_tries);
        // a minute of tries later (six), 15 s after the last: not yet (the seventh waits 20 s)
        s.m_ntrip_tries = 7;
        s.last_ntrip_connect_retry = bluetooth_gnss_service.mono_ms() - 15_000;
        s.ntrip_tick(System.nanoTime());
        assertEquals(7, s.m_ntrip_tries);
        assertEquals(20L, s.ntrip_status().get("retry_s"));
        s.last_ntrip_connect_retry = bluetooth_gnss_service.mono_ms() - 21_000;
        s.ntrip_tick(System.nanoTime());
        assertEquals(8, s.m_ntrip_tries);
        assertTrue(test_ntrip_parity.wait_for(() -> !s.is_trying_ntrip_connect(), 5000));
        s.close();
        assertEquals("a new session starts the back-off again", 0, s.m_ntrip_tries);
    }

    // a caster that sends RTCM once a second until released
    test_ntrip_parity.caster streaming() throws Exception {
        final test_ntrip_parity.caster c = test_ntrip_parity.caster.plain(false, (n, req, sock, os) -> {
            os.write("ICY 200 OK\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            for (int i = 0; i < 300; i++) {
                os.write(msm(1077, 2, 10));
                os.flush();
                Thread.sleep(50);
            }
        });
        to_close.add(c);
        return c;
    }

    // a thread that stands for the auto-reconnect loop while the test runs
    Thread alive_loop() {
        final Thread t = new Thread(() -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException ignored) {
            }
        });
        t.setDaemon(true);
        t.start();
        to_close.add(t::interrupt);
        return t;
    }

    @Test
    public void the_caster_stays_while_the_receiver_reconnects_and_feeds_it_when_back() throws Exception {
        final test_ntrip_parity.caster ca = streaming();
        final svc14 s = svc();
        final test_ntrip_parity.send_link link = new test_ntrip_parity.send_link();
        s.g_rfcomm_mgr = link;
        s.ntrip_session(test_ntrip_parity.args("127.0.0.1", ca.port(), "MP", ntrip_cfg.K_GGA, "false"));
        s.ntrip_tick(System.nanoTime());
        assertTrue(test_ntrip_parity.wait_for(s::is_ntrip_connected, 5000));
        assertTrue(test_ntrip_parity.wait_for(() -> !link.sent.isEmpty(), 5000));
        // the link is lost while auto-reconnect retries: close() as on_rfcomm_disconnected calls it
        s.m_auto_reconnect = true;
        s.m_auto_reconnect_thread = alive_loop();
        s.m_link_lost = true;
        s.close();
        assertTrue("kept", s.is_ntrip_connected());
        assertTrue(s.m_ntrip_away_ns != 0);
        final int sent_before = link.sent.size();
        assertTrue(test_ntrip_parity.wait_for(() -> s.m_ntrip_dropped_away > 0, 5000));
        assertEquals("nothing written to the closed link", sent_before, link.sent.size());
        assertNotNull(s.ntrip_status().get("kept_away_s"));
        // a reconnect try (connect() resets the session's GGA state) keeps the stream's time up
        s.gga_only_reset();
        assertTrue(s.m_ntrip_up_ns != 0);
        // back: corrections go to the receiver again
        s.ntrip_receiver_back();
        assertEquals(0, s.m_ntrip_away_ns);
        assertTrue(test_ntrip_parity.wait_for(() -> link.sent.size() > sent_before, 5000));
        assertTrue(text(), text().contains("ntrip: kept connected while the receiver reconnects"));
        assertTrue(text(), text().contains("ntrip: the receiver is back after"));
        // the person's Disconnect: auto-reconnect is stopped first, then close() ends it all
        s.m_auto_reconnect_thread = null;
        s.close();
        assertFalse(s.is_ntrip_connected());
    }

    @Test
    public void a_kept_caster_is_closed_after_10_min_without_the_receiver() throws Exception {
        final test_ntrip_parity.caster ca = streaming();
        final svc14 s = svc();
        final test_ntrip_parity.send_link link = new test_ntrip_parity.send_link();
        s.g_rfcomm_mgr = link;
        s.ntrip_session(test_ntrip_parity.args("127.0.0.1", ca.port(), "MP", ntrip_cfg.K_GGA, "false"));
        s.ntrip_tick(System.nanoTime());
        assertTrue(test_ntrip_parity.wait_for(s::is_ntrip_connected, 5000));
        s.m_auto_reconnect = true;
        s.m_auto_reconnect_thread = alive_loop();
        s.m_link_lost = true;
        s.close();
        assertTrue(s.is_ntrip_connected());
        s.g_rfcomm_mgr = new gnss_link() { // the receiver still away
            public void connect() {
            }

            public boolean is_connected() {
                return false;
            }

            public boolean is_conn_state_watcher_alive() {
                return false;
            }

            public void add_send_buffer(byte[] b) {
            }

            public void close() {
            }
        };
        s.ntrip_tick(System.nanoTime()); // 0 s away: kept
        assertTrue(s.is_ntrip_connected());
        s.m_ntrip_away_ns = System.nanoTime() - ntrip_link_rules.KEEP_AWAY_MAX_NS - 1;
        s.ntrip_tick(System.nanoTime());
        assertFalse(s.is_ntrip_connected());
        assertEquals(0, s.m_ntrip_away_ns);
        assertTrue(text(), text().contains("ntrip: closed, the receiver did not come back within 10 min"));
    }

    @Test
    public void a_disconnect_without_auto_reconnect_closes_the_caster() throws Exception {
        final test_ntrip_parity.caster ca = streaming();
        final svc14 s = svc();
        s.g_rfcomm_mgr = new test_ntrip_parity.send_link();
        s.ntrip_session(test_ntrip_parity.args("127.0.0.1", ca.port(), "MP", ntrip_cfg.K_GGA, "false"));
        s.ntrip_tick(System.nanoTime());
        assertTrue(test_ntrip_parity.wait_for(s::is_ntrip_connected, 5000));
        s.m_link_lost = true; // lost, but no auto-reconnect
        s.close();
        assertFalse(s.is_ntrip_connected());
        assertEquals(0, s.m_ntrip_away_ns);
    }

    // ---- 1. the phone's position as GGA

    @Test
    public void phone_fix_refuses_mock_and_bad_fixes_and_ages_out() {
        final phone_fix.state s = new phone_fix.state();
        final long t = 1_000_000_000_000L;
        assertEquals(phone_fix.NO_FIX, phone_fix.reason(s, t, true));
        assertFalse("this app's own mock", phone_fix.offer(s, 48.1, 11.5, true, t));
        assertNull(phone_fix.pick(s, t));
        assertEquals(phone_fix.ONLY_MOCK, phone_fix.reason(s, t, true));
        assertFalse(phone_fix.offer(s, Double.NaN, 11.5, false, t));
        assertFalse(phone_fix.offer(s, 91, 11.5, false, t));
        assertFalse(phone_fix.offer(s, 10, 181, false, t));
        assertFalse("0,0: no fix", phone_fix.offer(s, 0, 0, false, t));
        assertFalse("no time", phone_fix.offer(s, 48.1, 11.5, false, 0));
        assertTrue(phone_fix.offer(s, 48.1, 11.5, false, t));
        assertArrayEquals2(new double[]{48.1, 11.5}, phone_fix.pick(s, t + 1));
        assertNull(phone_fix.reason(s, t + 1, true));
        assertEquals(phone_fix.NO_PERMISSION, phone_fix.reason(s, t + 1, false));
        assertFalse("an older fix does not replace a newer one", phone_fix.offer(s, 1, 1, false, t - 5));
        assertTrue(phone_fix.offer(s, 48.2, 11.6, false, t + 10));
        assertArrayEquals2(new double[]{48.2, 11.6}, phone_fix.pick(s, t + 10));
        assertNotNull(phone_fix.pick(s, t + 10 + phone_fix.MAX_AGE_NS));
        assertNull("too old", phone_fix.pick(s, t + 11 + phone_fix.MAX_AGE_NS));
        assertNull(phone_fix.pick(null, t));
        final String log = phone_fix.for_log(s);
        assertFalse(log, log.contains("48.") || log.contains("11.5"));
        assertTrue(log, log.contains("2 taken, 1 refused (this app's own mock), 5 refused (bad)"));
    }

    static void assertArrayEquals2(double[] a, double[] b) {
        org.junit.Assert.assertArrayEquals(a, b, 0);
    }

    @Test
    public void phone_source_is_parsed_and_never_forwards_or_waits_for_the_receivers_gga() {
        final ntrip_cfg c = ntrip_cfg.from_args(test_ntrip_parity.args("caster.example", 2101, "MP", ntrip_cfg.K_GGA_SRC, "phone"));
        assertEquals(ntrip_cfg.GGA_PHONE, c.gga_src);
        assertTrue(ntrip_cfg.sends_phone_gga(c));
        assertFalse(ntrip_cfg.sends_fixed_gga(c));
        assertFalse(ntrip_cfg.forwards_receiver_gga(c));
        assertFalse(ntrip_cfg.starts_on_receiver_gga(c));
        assertTrue(ntrip_cfg.for_log(c), ntrip_cfg.for_log(c).contains("GGA the phone's position every 29 s"));
        final ntrip_cfg off = ntrip_cfg.from_args(test_ntrip_parity.args("caster.example", 2101, "MP", ntrip_cfg.K_GGA_SRC, "phone", ntrip_cfg.K_GGA, "false"));
        assertFalse(ntrip_cfg.sends_phone_gga(off));
        assertEquals("unknown = the receiver", ntrip_cfg.GGA_RX, ntrip_cfg.from_args(test_ntrip_parity.args("c", 1, "M", ntrip_cfg.K_GGA_SRC, "tablet")).gga_src);
    }

    @Test
    public void phone_source_sends_only_a_real_phone_fix_and_says_why_not() throws Exception {
        final ByteArrayOutputStream from_client = new ByteArrayOutputStream();
        final test_ntrip_parity.caster ca = test_ntrip_parity.caster.plain(false, (n, req, c, os) -> {
            os.write("ICY 200 OK\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            os.write(msm(1077, 2));
            os.flush();
            final InputStream is = c.getInputStream();
            c.setSoTimeout(8000);
            final byte[] b = new byte[200];
            final int k = is.read(b);
            synchronized (from_client) {
                from_client.write(b, 0, Math.max(0, k));
                from_client.notifyAll();
            }
            Thread.sleep(3000);
        });
        to_close.add(ca);
        final svc14 s = svc();
        s.now_ns = 5_000_000_000_000L;
        s.g_rfcomm_mgr = new test_ntrip_parity.send_link();
        s.ntrip_session(test_ntrip_parity.args("127.0.0.1", ca.port(), "MYBASE01", ntrip_cfg.K_GGA_SRC, "phone", ntrip_cfg.K_GGA_EVERY, "1"));
        assertNotNull("made at the session start (the location shell cannot start on a JVM)", s.m_phone_fix);
        assertFalse(s.m_send_gga_to_ntrip);
        s.ntrip_tick(System.nanoTime()); // starts without a GGA from the receiver
        assertTrue(test_ntrip_parity.wait_for(s::is_ntrip_connected, 5000));
        // only this app's own mock fixes: nothing goes out, and the screen is told why
        phone_fix.offer(s.m_phone_fix, 13.7563, 100.5018, true, s.now_ns);
        s.ntrip_tick(System.nanoTime());
        Thread.sleep(300);
        synchronized (from_client) {
            assertEquals(0, from_client.size());
        }
        assertEquals(phone_fix.ONLY_MOCK, s.ntrip_status().get("gga_reason"));
        // a real fix: its position goes to the caster
        phone_fix.offer(s.m_phone_fix, 13.7563, 100.5018, false, s.now_ns);
        s.ntrip_tick(System.nanoTime());
        synchronized (from_client) {
            if (from_client.size() == 0)
                from_client.wait(5000);
        }
        final String gga = new String(from_client.toByteArray(), StandardCharsets.US_ASCII);
        assertTrue(gga, gga.startsWith("$GPGGA,") && gga.contains(",1345.37800,N,10030.10800,E,"));
        assertNull(s.ntrip_status().get("gga_reason"));
        s.close();
        assertNull("stopped with the corrections", s.m_phone_fix);
        final String tr = text();
        for (String secret : new String[]{"1345.3", "13.7563", "100.50", "10030", "MYBASE01", "hunter2"})
            assertFalse(secret + " in the trace:\n" + tr, tr.contains(secret));
        assertTrue(tr, tr.contains("GGA from the phone's own position sent to the caster"));
    }

    // ---- 5. corrections data to a file

    @Test
    public void rtcm_file_names_are_recordings_of_the_same_set() {
        assertEquals("2026-12-08_10-00-00_rtcm.bin", track_rules.rtcm_name("2026-12-08_10-00-00_rx.txt"));
        assertEquals("2026-12-08_10-00-00_2_rtcm.bin", track_rules.rtcm_name("2026-12-08_10-00-00_2_rx.txt"));
        assertNull(track_rules.rtcm_name("2026-12-08_10-00-00_location.csv"));
        assertNull(track_rules.rtcm_name("my_rx.txt"));
        assertNull(track_rules.rtcm_name(null));
        assertEquals("2026-12-08_10-00-00_2_rtcm.bin", track_rules.rtcm_name_for("2026-12-08_10-00-00_2"));
        assertNull(track_rules.rtcm_name_for(null));
        assertNull(track_rules.rtcm_name_for("../x"));
        assertTrue(Arrays.asList(track_rules.SUFFIXES).contains("_rtcm.bin"));
        assertTrue(track_rules.is_recorded_name("2026-12-08_10-00-00_rtcm.bin"));
        assertFalse(track_rules.is_recorded_name("2026-12-08_10-00-00_rtcm.bin.tmp"));
        // the space cap counts and deletes it like the other recordings, never while open
        final List<track_rules.file_info> l = Arrays.asList(
                new track_rules.file_info("2026-12-01_10-00-00_rtcm.bin", 3 * track_rules.MB, 1),
                new track_rules.file_info("2026-12-02_10-00-00_rx.txt", 1 * track_rules.MB, 2),
                new track_rules.file_info("2026-12-03_10-00-00_rtcm.bin", 3 * track_rules.MB, 3));
        assertEquals(Arrays.asList("2026-12-01_10-00-00_rtcm.bin", "2026-12-02_10-00-00_rx.txt"),
                track_rules.over_cap(l, 3, new HashSet<>()));
        assertEquals(Arrays.asList("2026-12-02_10-00-00_rx.txt", "2026-12-03_10-00-00_rtcm.bin"),
                track_rules.over_cap(l, 3, new HashSet<>(Arrays.asList("2026-12-01_10-00-00_rtcm.bin"))));
    }

    @Test
    public void corrections_bytes_are_saved_beside_the_raw_log_only_while_recording() throws Exception {
        final File dir = Files.createTempDirectory("wp14_rec").toFile();
        to_close.add(() -> {
            for (File f : dir.listFiles())
                f.delete();
            dir.delete();
        });
        final svc14 s = svc();
        s.logfile_folder = dir;
        final byte[] b = cat(msm(1077, 2), st1005(4e6, 8e5, 4.7e6));
        s.m_rec_rtcm = true;
        s.rtcm_rec(b); // no recording open: nothing
        assertEquals(0, dir.listFiles().length);
        s.m_rec_stamp = "2026-12-08_10-00-00";
        s.logfile_rx = new File(dir, "2026-12-08_10-00-00_rx.txt");
        s.m_log_bt_rx_fos = new FileOutputStream(s.logfile_rx);
        s.rtcm_rec(b);
        s.rtcm_rec(b);
        s.m_rec_paused = true;
        s.rtcm_rec(b); // paused: not written
        s.m_rec_paused = false;
        final File f = new File(dir, "2026-12-08_10-00-00_rtcm.bin");
        assertTrue(f.exists());
        assertEquals(f, s.logfile_rtcm);
        assertTrue(s.session_info().get("rec_files").toString(), ((List<?>) s.session_info().get("rec_files")).contains(f.getName()));
        s.close_log_streams();
        assertNull(s.m_rtcm_fos);
        org.junit.Assert.assertArrayEquals(cat(b, b), Files.readAllBytes(f.toPath()));
        // switched off: no file for the next set
        s.m_rec_rtcm = false;
        s.m_rec_stamp = "2026-12-08_11-00-00";
        s.logfile_rx = new File(dir, "2026-12-08_11-00-00_rx.txt");
        s.m_log_bt_rx_fos = new FileOutputStream(s.logfile_rx);
        s.rtcm_rec(b);
        assertFalse(new File(dir, "2026-12-08_11-00-00_rtcm.bin").exists());
        s.close_log_files();
        assertFalse(text(), text().contains("_rtcm.bin"));
        assertFalse(text(), text().contains("10-00-00"));
    }

    // ---- 6. antHeight

    @Test
    public void ant_height_extra_only_while_the_antenna_height_is_set() {
        final Map<String, Object> p = test_output.nmea_state(System.currentTimeMillis());
        assertFalse(location_extras.of(p, 9, null).containsKey("antHeight"));
        p.put("mock_antenna_height_m", 1.8);
        assertEquals("1.8", location_extras.of(p, 9, null).get("antHeight"));
        p.put("mock_antenna_height_m", 2.0);
        assertEquals("2", location_extras.of(p, 9, null).get("antHeight"));
        for (Object bad : new Object[]{0.0, -1.0, Double.NaN, 101.0, "x", null}) {
            p.put("mock_antenna_height_m", bad);
            assertFalse(String.valueOf(bad), location_extras.of(p, 9, null).containsKey("antHeight"));
        }
        for (String k : new String[]{"xOffset", "yOffset", "zOffset"})
            assertFalse(location_extras.of(p, 9, null).containsKey(k));
    }

    // ---- 7. course low-pass filter

    @Test
    public void course_filter_is_off_by_default_and_parsed_strictly() {
        assertEquals(0, mock_opts.DEFAULTS.course_filter);
        assertEquals(0, mock_opts.from_args(new HashMap<>()).course_filter);
        final HashMap<String, Object> a = new HashMap<>();
        for (Object[] c : new Object[][]{{3, 3}, {"5", 5}, {5.0, 5}, {0, 0}, {6, 0}, {-1, 0}, {2.5, 0}, {"x", 0}, {Double.NaN, 0}}) {
            a.put(mock_opts.ARG_COURSE_FILTER, c[0]);
            assertEquals(String.valueOf(c[0]), c[1], mock_opts.from_args(a).course_filter);
        }
        a.put(mock_opts.ARG_COURSE_FILTER, 3);
        assertTrue(mock_opts.for_log(mock_opts.from_args(a)).endsWith("course filter 3"));
        assertTrue(mock_opts.for_log(mock_opts.DEFAULTS).endsWith("course filter off"));
    }

    @Test
    public void course_filter_smooths_wraps_at_north_and_restarts_after_a_stop_or_gap() {
        final mock_opts.course s = new mock_opts.course();
        final long t = 1_000_000_000L;
        assertEquals("off passes through", 123.4, mock_opts.course_step(s, 123.4, 0, t), 0);
        assertEquals("the first course is taken as it is", 90, mock_opts.course_step(s, 90, 1, t), 1e-9);
        // level 1 = half way: 90 then 180 -> 135
        assertEquals(135, mock_opts.course_step(s, 180, 1, t + 1), 1e-9);
        // 359 and 1 average to north, never 180
        final mock_opts.course w = new mock_opts.course();
        mock_opts.course_step(w, 359, 1, t);
        final double north = mock_opts.course_step(w, 1, 1, t + 1);
        assertTrue(String.valueOf(north), north < 0.001 || north > 359.999);
        // stronger levels follow more slowly
        final mock_opts.course a = new mock_opts.course(), b = new mock_opts.course();
        mock_opts.course_step(a, 0, 1, t);
        mock_opts.course_step(b, 0, 5, t);
        final double fa = mock_opts.course_step(a, 60, 1, t + 1), fb = mock_opts.course_step(b, 60, 5, t + 1);
        assertTrue(fa + " " + fb, fb > 0 && fb < fa && fa < 60);
        // stopped (NaN: below the bearing gate): nothing sent, the next course starts fresh
        assertTrue(Double.isNaN(mock_opts.course_step(a, Double.NaN, 1, t + 2)));
        assertEquals(200, mock_opts.course_step(a, 200, 1, t + 3), 1e-9);
        // a gap over 5 s starts fresh too
        assertEquals(10, mock_opts.course_step(a, 10, 1, t + 3 + mock_opts.COURSE_GAP_NS + 1), 1e-9);
        // a steady course stays exactly that course; results stay in [0, 360)
        final mock_opts.course c = new mock_opts.course();
        for (int i = 0; i < 100; i++) {
            final double v = mock_opts.course_step(c, 270, 5, t + i);
            assertEquals(270, v, 1e-6);
        }
        final mock_opts.course o = new mock_opts.course();
        mock_opts.course_step(o, 0, 1, t);
        final double opp = mock_opts.course_step(o, 180, 1, t + 1); // exactly opposite: the new one
        assertTrue(opp >= 0 && opp < 360);
        assertTrue(Double.isInfinite(mock_opts.course_step(o, Double.POSITIVE_INFINITY, 1, t + 2)));
    }
}
