package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONArray;
import org.junit.After;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * WP16 binary positions (experimental ubx_only / racebox): NAV-PVT or a RaceBox data message
 * through the real parser over JNI and the real on_read_object, into fix_from_params; off = a
 * counts-only event and one trace line; NMEA RMC present = the binary position is not used.
 */
public class test_binary_position {

    public static class svc_pvt extends test_review_r3a.svc_clock {
        volatile boolean allow;
        List<HashMap<String, Object>> got; // set by svc(): built without its constructor

        @Override
        boolean exp_allows(String id) {
            return allow || !(experimental.UBX_ONLY.equals(id) || experimental.RACEBOX.equals(id));
        }

        @Override
        public void onPositionUpdate(HashMap<String, Object> m) {
            got.add(m);
        }
    }

    @After
    public void tidy() {
        Log.logObserver = null;
    }

    static svc_pvt svc(boolean allow) throws Exception {
        final svc_pvt svc = (svc_pvt) test_review_round1.alloc(svc_pvt.class);
        svc.allow = allow;
        svc.got = Collections.synchronizedList(new ArrayList<>());
        return svc;
    }

    // ---- frames ----

    static byte[] ubx(int cls, int id, byte[] payload) {
        final byte[] f = new byte[payload.length + 8];
        f[0] = (byte) 0xb5;
        f[1] = 0x62;
        f[2] = (byte) cls;
        f[3] = (byte) id;
        f[4] = (byte) (payload.length & 0xff);
        f[5] = (byte) (payload.length >> 8);
        System.arraycopy(payload, 0, f, 6, payload.length);
        int a = 0, b = 0;
        for (int i = 2; i < f.length - 2; i++) {
            a = (a + (f[i] & 0xff)) & 0xff;
            b = (b + a) & 0xff;
        }
        f[f.length - 2] = (byte) a;
        f[f.length - 1] = (byte) b;
        return f;
    }

    static ByteBuffer le(int n) {
        return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** NAV-PVT, 92 bytes, 3D fix, 2026-12-09 10:11:12 UTC. */
    static byte[] nav_pvt(double lat, double lon, int fix_type, int flags, int hacc_mm) {
        final ByteBuffer p = le(92);
        p.putInt(0, 123456000);
        p.putShort(4, (short) 2026);
        p.put(6, (byte) 12).put(7, (byte) 9).put(8, (byte) 10).put(9, (byte) 11).put(10, (byte) 12);
        p.put(11, (byte) 0x07);
        p.put(20, (byte) fix_type).put(21, (byte) flags).put(23, (byte) 14);
        p.putInt(24, (int) Math.round(lon * 1e7));
        p.putInt(28, (int) Math.round(lat * 1e7));
        p.putInt(32, 100500).putInt(36, 52500);
        p.putInt(40, hacc_mm).putInt(44, 2500);
        p.putInt(60, 5000); // 5 m/s
        p.putInt(64, 9000000); // 90 deg
        p.putShort(76, (short) 150);
        return ubx(0x01, 0x07, p.array());
    }

    /** RaceBox data message (class 0xFF id 0x01, 80 bytes), the layout the cited client reads. */
    static byte[] racebox(double lat, double lon, int battery) {
        final ByteBuffer p = le(80);
        p.putInt(0, 118286240);
        p.putShort(4, (short) 2022);
        p.put(6, (byte) 1).put(7, (byte) 10).put(8, (byte) 8).put(9, (byte) 51).put(10, (byte) 8);
        p.put(11, (byte) 0x37);
        p.put(20, (byte) 3).put(21, (byte) 0x01).put(23, (byte) 11);
        p.putInt(24, (int) Math.round(lon * 1e7));
        p.putInt(28, (int) Math.round(lat * 1e7));
        p.putInt(32, 278200).putInt(36, 239930);
        p.putInt(40, 923).putInt(44, 2141);
        p.putInt(48, 126).putInt(52, 0);
        p.putShort(64, (short) 155);
        p.put(66, (byte) 0);
        p.put(67, (byte) battery);
        return ubx(0xff, 0x01, p.array());
    }

    static void feed(svc_pvt svc, byte[] bytes) throws Exception {
        final String out = NativeParser.feed_bytes(bytes, bytes.length, 0);
        final JSONArray a = new JSONArray(out);
        for (int i = 0; i < a.length(); i++)
            svc.on_read_object(a.getJSONObject(i));
    }

    static void native_needed() {
        assumeTrue("host librust_lib_bluetooth_gnss.so not on java.library.path (cargo build --release in rust/)", test_longrun.native_loaded());
        NativeParser.reset();
    }

    // ---- pure ----

    @Test
    public void rmc_wins_and_the_feature_decides() {
        final long s = 1_000_000_000L;
        assertEquals(pvt_rules.USE, pvt_rules.decide(true, 0, 10 * s));
        assertEquals(pvt_rules.OFF, pvt_rules.decide(false, 0, 10 * s));
        assertEquals("an RMC 2 s ago", pvt_rules.NMEA_PRESENT, pvt_rules.decide(true, 8 * s, 10 * s));
        assertEquals("an RMC 2 s ago, feature off: NMEA is used, nothing to say", pvt_rules.NMEA_PRESENT, pvt_rules.decide(false, 8 * s, 10 * s));
        assertEquals("RMC stopped 3 s ago", pvt_rules.USE, pvt_rules.decide(true, 7 * s, 10 * s));
        assertEquals(experimental.RACEBOX, pvt_rules.feature("racebox"));
        assertEquals(experimental.UBX_ONLY, pvt_rules.feature("ubx"));
        assertEquals(experimental.UBX_ONLY, pvt_rules.feature(null));
        assertFalse(pvt_rules.off_line("ubx_only").matches(".*\\d.*"));
    }

    @Test
    public void racebox_by_name() {
        assertTrue(pvt_rules.is_racebox_name("RaceBox Mini S 3241234567"));
        assertTrue(pvt_rules.is_racebox_name(" racebox micro"));
        assertFalse(pvt_rules.is_racebox_name("Garmin GLO"));
        assertFalse(pvt_rules.is_racebox_name("My RaceBox"));
        assertFalse(pvt_rules.is_racebox_name(null));
    }

    @Test
    public void racebox_battery_by_model_name() {
        final HashMap<String, Object> mini = new HashMap<>(Map.of("racebox_battery_raw", 0x80 | 77));
        pvt_rules.racebox_battery(mini, "RaceBox Mini S 1234567890");
        assertEquals(77, mini.get("rx_battery_pct"));
        assertEquals(true, mini.get("rx_charging"));
        assertFalse(mini.containsKey("racebox_battery_raw"));

        final HashMap<String, Object> micro = new HashMap<>(Map.of("racebox_battery_raw", 121));
        pvt_rules.racebox_battery(micro, "RaceBox Micro 3240001234");
        assertEquals(12.1, (Double) micro.get("rx_input_v"), 1e-9);
        assertNull(micro.get("rx_battery_pct"));

        final HashMap<String, Object> other = new HashMap<>(Map.of("racebox_battery_raw", 50));
        pvt_rules.racebox_battery(other, null);
        assertTrue("unknown model: nothing shown", other.isEmpty());

        final HashMap<String, Object> bad = new HashMap<>(Map.of("racebox_battery_raw", 0x7f));
        pvt_rules.racebox_battery(bad, "RaceBox Mini");
        assertNull("127 % is not a percentage", bad.get("rx_battery_pct"));

        final HashMap<String, Object> junk = new HashMap<>(Map.of("racebox_battery_raw", "x"));
        pvt_rules.racebox_battery(junk, "RaceBox Mini");
        assertTrue(junk.isEmpty());
    }

    @Test
    public void accuracy_from_the_frame_after_gst_and_pubx() {
        final HashMap<String, Object> p = new HashMap<>(Map.of("pvt_hacc_m", 0.9, "pvt_vacc_m", 2.1, "pvt_source", "RaceBox", "hdop", 1.0));
        status_readouts.accuracy a = status_readouts.pick(p, 4.0);
        assertEquals(0.9, a.h, 1e-9);
        assertEquals(status_readouts.SRC_RACEBOX, a.h_src);
        assertEquals(2.1, a.v, 1e-9);
        p.put("pvt_source", "NAV-PVT");
        assertEquals(status_readouts.SRC_PVT, status_readouts.pick(p, 4.0).h_src);
        p.put("gst_lat_sd", 0.3);
        p.put("gst_lon_sd", 0.4);
        assertEquals("GST first", 0.5, status_readouts.pick(p, 4.0).h, 1e-9);
        final HashMap<String, Object> zero = new HashMap<>(Map.of("pvt_hacc_m", 0.0, "hdop", 1.0));
        assertEquals("0 is not an accuracy: DOP x CEP", 4.0, status_readouts.pick(zero, 4.0).h, 1e-9);
    }

    // ---- end to end ----

    @Test
    public void nav_pvt_alone_becomes_a_fix_with_the_feature_on() throws Exception {
        native_needed();
        final svc_pvt svc = svc(true);
        feed(svc, nav_pvt(35.6812345, 139.7671234, 3, 0x01, 1500));
        assertEquals(1, svc.got.size());
        final HashMap<String, Object> st = svc.got.get(0);
        final bluetooth_gnss_service.fix f = bluetooth_gnss_service.fix_from_params(st, 4.0, bluetooth_gnss_service.SATS_USED_KEYS);
        assertNotNull("a fix: " + st, f);
        assertEquals(35.6812345, f.lat, 1e-7);
        assertEquals(139.7671234, f.lon, 1e-7);
        assertEquals(1.5, f.accuracy, 1e-6);
        assertEquals(status_readouts.SRC_PVT, f.acc.h_src);
        assertEquals(5.0, f.speed_m_s, 1e-3);
        assertEquals(90.0, f.bearing, 1e-6);
        assertEquals(14, f.n_sats);
        assertEquals(java.time.Instant.parse("2026-12-09T10:11:12Z").toEpochMilli(), f.gnss_ts);
    }

    @Test
    public void racebox_message_in_ble_sized_chunks_with_battery() throws Exception {
        native_needed();
        final svc_pvt svc = svc(true);
        test_review_ux3.set(svc, "m_dev_name", "RaceBox Mini 0123456789");
        final byte[] fr = racebox(42.6719035, 23.2887238, 0x80 | 64);
        for (int i = 0; i < fr.length; i += 20)
            feed(svc, java.util.Arrays.copyOfRange(fr, i, Math.min(fr.length, i + 20)));
        assertEquals(1, svc.got.size());
        final HashMap<String, Object> st = svc.got.get(0);
        assertEquals(64, st.get("rx_battery_pct"));
        assertEquals(true, st.get("rx_charging"));
        final bluetooth_gnss_service.fix f = bluetooth_gnss_service.fix_from_params(st, 4.0, bluetooth_gnss_service.SATS_USED_KEYS);
        assertNotNull(f);
        assertEquals(42.6719035, f.lat, 1e-7);
        assertEquals(0.923, f.accuracy, 1e-6);
        assertEquals(status_readouts.SRC_RACEBOX, f.acc.h_src);
    }

    @Test
    public void feature_off_counts_only_and_tells_the_trace_once_without_a_position() throws Exception {
        native_needed();
        final StringBuilder lines = new StringBuilder();
        Log.logObserver = (d, level, tag, msg) -> lines.append(msg).append('\n');
        final svc_pvt svc = svc(false);
        for (int i = 0; i < 5; i++)
            feed(svc, nav_pvt(35.6812345, 139.7671234, 3, 0x01, 1500));
        assertEquals("one counts-only event a second", 1, svc.got.size());
        final HashMap<String, Object> m = svc.got.get(0);
        assertEquals(true, m.get("gga_only"));
        assertEquals("ubx_only", m.get("pvt_off"));
        assertFalse("no position in it", m.containsKey("lat"));
        final String t = lines.toString();
        assertEquals(t, 1, t.split("experimental feature ubx_only is off", -1).length - 1);
        assertFalse(t, t.contains("35.68") || t.contains("139.76"));
    }

    @Test
    public void nmea_rmc_present_wins() throws Exception {
        native_needed();
        final svc_pvt svc = svc(true);
        svc.m_last_rmc_ns = System.nanoTime();
        feed(svc, nav_pvt(35.6812345, 139.7671234, 3, 0x01, 1500));
        assertTrue("the receiver's NMEA position is the one used", svc.got.isEmpty());
    }

    @Test
    public void no_fix_damaged_or_truncated_frames_give_no_position() throws Exception {
        native_needed();
        final svc_pvt svc = svc(true);
        // fixType 0 and gnssFixOK clear: a state with status Invalid, never a fix
        feed(svc, nav_pvt(35.6812345, 139.7671234, 0, 0x00, 1500));
        for (HashMap<String, Object> st : svc.got)
            assertNull(bluetooth_gnss_service.fix_from_params(st, 4.0, bluetooth_gnss_service.SATS_USED_KEYS));
        svc.got.clear();
        final byte[] bad = nav_pvt(35.6812345, 139.7671234, 3, 0x01, 1500);
        bad[40] ^= 0x10; // checksum no longer matches
        feed(svc, bad);
        feed(svc, java.util.Arrays.copyOf(nav_pvt(1, 2, 3, 1, 1), 50));
        feed(svc, new byte[] {(byte) 0xb5, 0x62, 0x01, 0x07, 0x05, 0x00, 1, 2, 3, 4, 5, 0, 0});
        for (HashMap<String, Object> st : svc.got)
            assertNull("damaged / short frames: " + st, bluetooth_gnss_service.fix_from_params(st, 4.0, bluetooth_gnss_service.SATS_USED_KEYS));
    }

    // ---- WP20: HNR-PVT ----

    /** HNR-PVT, 72 bytes (UBX-13003221): nano at 12, gpsFix 16, flags 17, position from 20. */
    static byte[] hnr_pvt(double lat, double lon, int itow) {
        final ByteBuffer p = le(72);
        p.putInt(0, itow);
        p.putShort(4, (short) 2026);
        p.put(6, (byte) 12).put(7, (byte) 9).put(8, (byte) 10).put(9, (byte) 11).put(10, (byte) 12);
        p.put(11, (byte) 0x07);
        p.put(16, (byte) 3).put(17, (byte) 0x01);
        p.putInt(20, (int) Math.round(lon * 1e7));
        p.putInt(24, (int) Math.round(lat * 1e7));
        p.putInt(28, 100500).putInt(32, 52500);
        p.putInt(36, 5000).putInt(44, 9000000);
        p.putInt(52, 700).putInt(56, 1200);
        return ubx(0x28, 0x00, p.array());
    }

    @Test
    public void hnr_pvt_is_the_position_beside_nav_pvt() throws Exception {
        native_needed();
        final svc_pvt svc = svc(true);
        feed(svc, nav_pvt(35.6812345, 139.7671234, 3, 0x01, 1500));
        feed(svc, hnr_pvt(35.6812400, 139.7671300, 123456040));
        feed(svc, nav_pvt(35.6812345, 139.7671234, 3, 0x01, 1500)); // same epoch: context only
        assertEquals("NAV-PVT, then HNR-PVT; the next NAV-PVT feeds the context only", 2, svc.got.size());
        final HashMap<String, Object> st = svc.got.get(1);
        final bluetooth_gnss_service.fix f = bluetooth_gnss_service.fix_from_params(st, 4.0, bluetooth_gnss_service.SATS_USED_KEYS);
        assertNotNull("a fix: " + st, f);
        assertEquals(35.68124, f.lat, 1e-7);
        assertEquals(0.7, f.accuracy, 1e-6);
        assertEquals(status_readouts.SRC_HNR, f.acc.h_src);
        assertEquals("satellites used from NAV-PVT of the epoch", 14, f.n_sats);
    }

    @Test
    public void hnr_pvt_needs_the_ubx_only_switch() throws Exception {
        native_needed();
        final svc_pvt svc = svc(false);
        feed(svc, hnr_pvt(35.6812400, 139.7671300, 1000));
        assertEquals(1, svc.got.size());
        assertEquals("ubx_only", svc.got.get(0).get("pvt_off"));
        assertFalse(svc.got.get(0).containsKey("lat"));
    }
}
