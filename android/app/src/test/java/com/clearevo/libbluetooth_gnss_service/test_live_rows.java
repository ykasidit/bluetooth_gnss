package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Live data (docs/live_data_spec.md): the rows as the service's hooks and the parser make them, over JNI. */
public class test_live_rows {
    @Before
    public void library() {
        try {
            NativeParser.live_clear();
        } catch (Throwable t) {
            assumeTrue("cargo build --release in rust/ first", false);
        }
    }

    static String nmea(String body) {
        int c = 0;
        for (byte b : body.getBytes(StandardCharsets.US_ASCII))
            c ^= b;
        return String.format("$%s*%02X\r\n", body, c);
    }

    static JSONObject since(long after) throws Exception {
        return new JSONObject(NativeParser.live_rows(after, 0, 2000));
    }

    static List<String> ids(JSONObject o) throws Exception {
        final List<String> out = new ArrayList<>();
        final JSONArray a = o.getJSONArray("rows");
        for (int i = 0; i < a.length(); i++)
            out.add(a.getJSONArray(i).getString(2) + " " + a.getJSONArray(i).getString(4));
        return out;
    }

    @Test
    public void every_source_is_in_one_list_in_order() throws Exception {
        all_sources();
    }

    static void all_sources() throws Exception {
        final long from = since(-1).getLong("last");
        final byte[] g = nmea("GNGGA,101500.00,1846.1234,N,09859.4321,E,1,09,0.80,312.3,M,-39.1,M,,").getBytes(StandardCharsets.US_ASCII);
        live_rows.event(live_rows.LINK_UP);
        NativeParser.feed_bytes(g, g.length, 0);
        live_rows.up(g);
        live_rows.corr(test_ntrip_parity.rtcm(1077, 200));
        live_rows.tx(new byte[]{(byte) 0xB5, 0x62, 0x0A, 0x04, 0, 0, 0x0E, 0x34});
        live_rows.event(live_rows.LINK_DOWN);
        live_rows.tx(new byte[0]);
        live_rows.tx(null);
        final JSONObject o = since(from);
        assertEquals(List.of("ev receiver connected", "rx GNGGA", "up GNGGA", "corr RTCM3 1077", "tx UBX MON-VER", "ev receiver disconnected"), ids(o));
        assertEquals(1, o.getInt("v"));
        final long t = o.getJSONArray("rows").getJSONArray(1).getLong(1);
        assertTrue("the phone's clock", Math.abs(System.currentTimeMillis() - t) < 60_000);
        assertEquals(o.getLong("last"), o.getJSONArray("rows").getJSONArray(5).getLong(0));
    }

    /** Four threads at once, as the receiver's reader, the caster's, the sender and the screen are. */
    @Test(timeout = 60_000)
    public void many_threads_lose_nothing_and_never_hang() throws Exception {
        final long from = since(-1).getLong("last");
        final int n = 1500;
        final List<Thread> ts = new ArrayList<>();
        ts.add(new Thread(() -> {
            for (int i = 0; i < n; i++) {
                final byte[] g = nmea("GNGGA,10" + String.format("%02d%02d", i / 60 % 60, i % 60) + ".00,1846.1234,N,09859.4321,E,1,09,0.80,312.3,M,-39.1,M,,").getBytes(StandardCharsets.US_ASCII);
                NativeParser.feed_bytes(g, g.length, 0);
            }
        }));
        ts.add(new Thread(() -> {
            for (int i = 0; i < n; i++)
                live_rows.corr(test_ntrip_parity.rtcm(1077, 60));
        }));
        ts.add(new Thread(() -> {
            for (int i = 0; i < n; i++)
                live_rows.event("receiver connected");
        }));
        final List<Long> seen = new ArrayList<>();
        final Thread reader = new Thread(() -> {
            try {
                long at = from;
                while (seen.size() < 3 * n) {
                    final JSONArray a = since(at).getJSONArray("rows");
                    for (int i = 0; i < a.length(); i++) {
                        at = a.getJSONArray(i).getLong(0);
                        seen.add(at);
                    }
                    Thread.sleep(2);
                }
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        for (Thread t : ts)
            t.start();
        reader.start();
        for (Thread t : ts)
            t.join(30_000);
        reader.join(30_000);
        assertFalse(reader.isAlive());
        assertEquals("every row once, in order", 3 * n, seen.size());
        for (int i = 0; i < seen.size(); i++)
            assertEquals(from + 1 + i, (long) seen.get(i));
    }

    /** The trace never holds a line. */
    @Test
    public void rows_do_not_go_to_the_log() throws Exception {
        final java.io.File trace = java.io.File.createTempFile("app_trace_live", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new java.io.FileOutputStream(trace, false);
        try {
            all_sources();
        } finally {
            Log.m_log_operations_fos.close();
            Log.m_log_operations_fos = null;
            Log.traceFile = null;
        }
        assertEquals("", new String(java.nio.file.Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8));
        trace.delete();
    }
}
