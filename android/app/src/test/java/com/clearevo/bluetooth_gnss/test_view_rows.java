package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.clearevo.libbluetooth_gnss_service.NativeParser;
import com.clearevo.libbluetooth_gnss_service.json_value;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.HashMap;

/**
 * batray_merge phase 4/8: view_track / view_samples / view_clear_* read the Rust view state over JNI
 * (clearevo_engine view_rows) and reach the page as the engine wrote them. Needs `cargo build --release`
 * in rust/ (the host-built library, as test_review_p45_view_feed).
 */
public class test_view_rows {
    static final long T0 = 1_700_000_000_000L;

    static void fix(int i, long ts) {
        final String ev = "{\"lat\":" + (48.1 + i * 1e-4) + ",\"lon\":11.5,\"alt\":" + (500.0 + i) + ",\"ANY_rmc_ts\":" + ts
                + ",\"ANY_fix_quality\":4,\"mock_location_set_ts\":" + ts + ",\"mock_location_system_ts\":" + ts + "}";
        assertEquals(0, NativeParser.view_event(ev, ts + 100));
    }

    static JSONObject call(String method, Object after) throws Exception {
        final HashMap<String, Object> a = new HashMap<>();
        if (after != null)
            a.put("after_ms", after);
        final test_shell_calls.answer r = test_shell_calls.call(new test_shell_calls.fake_host(), method, a);
        assertEquals(null, r.code);
        // the answer as the bridge writes it to the page
        return new JSONObject(json_value.write(r.value));
    }

    @Test
    public void track_and_samples_in_pages_through_the_bridge() throws Exception {
        NativeParser.view_reset(3);
        for (int i = 0; i < 10; i++)
            fix(i, T0 + i * 1000L);
        final JSONObject t = call("view_track", null);
        final JSONArray rows = t.getJSONArray("rows");
        assertEquals(10, rows.length());
        assertEquals(4, rows.getJSONArray(0).length());
        assertEquals(t.getLong("first_ms"), rows.getJSONArray(0).getLong(2));
        assertTrue(rows.getJSONArray(0).getBoolean(3));
        final long cursor = rows.getJSONArray(6).getLong(2);
        assertEquals(3, call("view_track", cursor).getJSONArray("rows").length());
        assertEquals("a whole number as a double", 3, call("view_track", (double) cursor).getJSONArray("rows").length());

        final JSONObject s = call("view_samples", Long.MIN_VALUE);
        final JSONArray sr = s.getJSONArray("rows");
        assertEquals(10, sr.length());
        final JSONArray r0 = sr.getJSONArray(0);
        assertEquals(5, r0.length());
        assertEquals(500.0, r0.getDouble(2), 0);
        assertEquals(4, r0.getInt(3));
        assertEquals(s.getLong("first_ms"), r0.getLong(4));

        final long tg = t.getLong("gen"), sg = s.getLong("gen");
        test_shell_calls.call(new test_shell_calls.fake_host(), "view_clear_track", null);
        final JSONObject t2 = call("view_track", null);
        assertEquals(tg + 1, t2.getLong("gen"));
        assertEquals(0, t2.getJSONArray("rows").length());
        assertTrue(t2.isNull("first_ms"));
        assertEquals("samples kept", 10, call("view_samples", null).getJSONArray("rows").length());
        test_shell_calls.call(new test_shell_calls.fake_host(), "view_clear_samples", null);
        assertEquals(sg + 1, call("view_samples", null).getLong("gen"));
        assertTrue(new JSONObject(NativeParser.view_json()).getJSONObject("trip").getLong("session_ms") > 0);
        test_shell_calls.call(new test_shell_calls.fake_host(), "view_clear_trip", null);
        assertEquals(0, new JSONObject(NativeParser.view_json()).getJSONObject("trip").getLong("session_ms"));
        NativeParser.view_reset(3);
    }

    @Test
    public void a_bad_cursor_is_refused() throws Exception {
        for (Object bad : new Object[] {"1", true, Double.NaN, Double.POSITIVE_INFINITY}) {
            final HashMap<String, Object> a = new HashMap<>();
            a.put("after_ms", bad);
            assertEquals(String.valueOf(bad), "bad_args", test_shell_calls.call(new test_shell_calls.fake_host(), "view_track", a).code);
        }
    }
}
