package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.clearevo.libbluetooth_gnss_service.test_review_log13;
import com.clearevo.libbluetooth_gnss_service.test_review_round1;

import org.junit.Test;

import java.util.HashMap;

/**
 * Review round R14, reviewer B.
 *
 * R14-B4: MainActivity's "setLiveArgs" (what Settings > Sent to Android, the offset banner's
 * "Remove offset", the map's test offset and a settings import send at each change) reached
 * only a bound, running service. The saved connect args (last_connect_dev.json) kept the values
 * of the last Connect tap, and a Tasker CONNECT, the quick tile, the widget and a boot start
 * connect with those: after "Remove offset" or "Send positions to Android" off, such a start
 * sent shifted positions again (or sent at all) while the screen, which reads the stored
 * settings, showed no offset banner and "turned off". The alarm settings already went to the
 * saved args (set_alarms).
 */
public class test_review_r14b {
    static test_review_log13.dirs_context ctx(String name) throws Exception {
        final test_review_log13.dirs_context c = (test_review_log13.dirs_context) test_review_round1.alloc(test_review_log13.dirs_context.class);
        c.files = java.nio.file.Files.createTempDirectory(name).toFile();
        return c;
    }

    @Test
    public void live_settings_reach_the_saved_connect_args() throws Exception {
        final test_review_log13.dirs_context c = ctx("r14b_live");
        final HashMap<String, Object> saved = new HashMap<>();
        saved.put("bdaddr", "00:11:22:33:44:55");
        saved.put("mock_send", true);
        saved.put("mock_lat_offset_meters", 25.0);
        saved.put("mock_hold_kmh", 3);
        saved.put("reconnect", true);
        Util.save_connect_args(c, saved);

        // the person removes the offset and turns sending off, no session running (service null)
        final HashMap<String, Object> live = new HashMap<>();
        live.put("mock_send", false);
        live.put("mock_lat_offset_meters", 0.0);
        live.put("mock_hold_kmh", 0);
        live.put("mock_datum", "off");
        Util.live_args(c, false, null, null, live);

        // what a Tasker CONNECT / tile / boot start loads
        final HashMap<String, Object> got = Util.load_last_connect_args(c);
        assertNotNull(got);
        assertEquals("the next start from outside the app must not send while the screen says off", false, got.get("mock_send"));
        assertEquals("the removed offset must not come back", 0.0, ((Number) got.get("mock_lat_offset_meters")).doubleValue(), 0);
        assertEquals(0.0, ((Number) got.get("mock_hold_kmh")).doubleValue(), 0);
        assertEquals("off", got.get("mock_datum"));
        assertEquals("the receiver and the rest are untouched", "00:11:22:33:44:55", got.get("bdaddr"));
        assertEquals(true, got.get("reconnect"));
        assertEquals(saved.size() + 1, got.size());
    }

    @Test
    public void nothing_saved_yet_or_no_args_changes_nothing() throws Exception {
        final test_review_log13.dirs_context c = ctx("r14b_none");
        final HashMap<String, Object> live = new HashMap<>();
        live.put("mock_send", false);
        Util.live_args(c, false, null, null, live); // never connected from the app: no file is made
        assertTrue(saved_args_writer.flush(10000)); // R16-B1: the write is queued
        assertFalse(Util.get_connect_args_file(c).exists());
        Util.live_args(c, false, null, null, null); // never throws
        final HashMap<String, Object> saved = new HashMap<>();
        saved.put("mock_send", true);
        Util.save_connect_args(c, saved);
        Util.live_args(c, false, null, null, null);
        Util.live_args(c, false, null, null, new HashMap<>());
        assertEquals(true, Util.load_last_connect_args(c).get("mock_send"));
        // a damaged saved file is left for the next Connect to rewrite, without a throw
        java.nio.file.Files.write(Util.get_connect_args_file(c).toPath(), "{not json".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Util.live_args(c, false, null, null, live);
        assertTrue(saved_args_writer.flush(10000));
        assertTrue(Util.get_connect_args_file(c).isFile());
    }
}
