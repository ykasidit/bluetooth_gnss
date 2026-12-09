package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.clearevo.libbluetooth_gnss_service.test_review_log13;

import org.junit.Test;

import java.util.HashMap;

/**
 * Review round R15, reviewer B.
 *
 * R15-B1: the saved connect args (last_connect_dev.json: Tasker CONNECT, quick tile, widget,
 * boot start) kept every setting but "Sent to Android" and the alarms as it was at the last
 * Connect tap. Settings now gives its connect settings at each change ("settings_args").
 */
public class test_review_r15b {
    static HashMap<String, Object> saved() {
        final HashMap<String, Object> m = new HashMap<>();
        m.put("bdaddr", "00:11:22:33:44:55");
        m.put("source", "demo");
        m.put("demo_uri", "");
        m.put("demo_mock", true);
        m.put("autostart", true);
        m.put("nmea_out_server", true);
        m.put("nmea_out_lan", true);
        m.put("ntrip_host", "caster.example.org");
        m.put("ntrip_pass", "secret-pass");
        m.put("disable_ntrip", false);
        m.put("log_bt_rx_log_uri", "/data/log");
        m.put("reconnect_interval_secs", 15);
        m.put("corr_src", "usb_radio");
        m.put("mock_lat_offset_meters", 0.0);
        return m;
    }

    // R16-B1: settings_args is queued for the one writer; its answer comes when the file is done
    static boolean settings_now(test_review_log13.dirs_context c, HashMap<String, Object> args) throws Exception {
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        final boolean[] changed = {false};
        Util.settings_args(c, args, v -> {
            changed[0] = v;
            done.countDown();
        });
        assertTrue("answered", done.await(10, java.util.concurrent.TimeUnit.SECONDS));
        return changed[0];
    }

    @Test
    public void settings_changed_since_the_connect_tap_reach_a_start_from_outside_the_app() throws Exception {
        final test_review_log13.dirs_context c = test_review_r14b.ctx("r15b_follow");
        Util.save_connect_args(c, saved());

        final HashMap<String, Object> now = new HashMap<>();
        now.put("demo_mock", false);
        now.put("autostart", false);
        now.put("nmea_out_server", true);
        now.put("nmea_out_lan", false);
        now.put("ntrip_host", "");
        now.put("ntrip_pass", "");
        now.put("disable_ntrip", true);
        now.put("log_bt_rx_log_uri", "");
        now.put("reconnect_interval_secs", 60);
        now.put("corr_src", "ntrip");
        now.put("rec_gpx", true); // a key the last Connect tap did not have yet
        assertTrue(settings_now(c, now));

        final HashMap<String, Object> got = Util.load_last_connect_args(c);
        assertEquals("Start at boot off: Autostart reads this", false, got.get("autostart"));
        assertEquals("a DEMO replay is not sent to apps as real", false, got.get("demo_mock"));
        assertEquals("the output stays closed to the network", false, got.get("nmea_out_lan"));
        assertEquals("", got.get("ntrip_host"));
        assertEquals("a removed caster's password does not stay", "", got.get("ntrip_pass"));
        assertEquals(true, got.get("disable_ntrip"));
        assertEquals("", got.get("log_bt_rx_log_uri"));
        assertEquals(60.0, ((Number) got.get("reconnect_interval_secs")).doubleValue(), 0);
        assertEquals("ntrip", got.get("corr_src"));
        assertEquals(true, got.get("rec_gpx"));
        assertEquals("the receiver is the last Connect tap's", "00:11:22:33:44:55", got.get("bdaddr"));
        assertEquals("demo", got.get("source"));
        assertEquals(0.0, ((Number) got.get("mock_lat_offset_meters")).doubleValue(), 0);
    }

    @Test
    public void the_receiver_and_the_keys_of_one_start_are_never_written() throws Exception {
        final test_review_log13.dirs_context c = test_review_r14b.ctx("r15b_keep");
        Util.save_connect_args(c, saved());
        final HashMap<String, Object> now = new HashMap<>();
        for (String k : Util.SETTINGS_ARGS_KEEP)
            now.put(k, "other");
        now.put("autostart", null); // a missing value changes nothing
        assertFalse("nothing to write", settings_now(c, now));
        final HashMap<String, Object> got = Util.load_last_connect_args(c);
        assertEquals(saved().size(), got.size());
        assertEquals("00:11:22:33:44:55", got.get("bdaddr"));
        assertEquals("demo", got.get("source"));
        assertEquals("", got.get("demo_uri"));
        assertFalse("open an app is the person's own start only", got.containsKey("open_app"));
        assertFalse(got.containsKey("started_by"));
        assertFalse(got.containsKey("start_stop_gen"));
        assertEquals(true, got.get("autostart"));
    }

    @Test
    public void the_file_is_written_only_on_a_change_and_never_made_or_thrown_on() throws Exception {
        final test_review_log13.dirs_context c = test_review_r14b.ctx("r15b_same");
        final HashMap<String, Object> now = new HashMap<>();
        now.put("autostart", false);
        assertFalse("never connected from the app: no file is made", settings_now(c, now));
        assertFalse(Util.get_connect_args_file(c).exists());
        assertFalse(settings_now(c, null));
        Util.save_connect_args(c, saved());
        assertFalse(settings_now(c, new HashMap<>()));

        // the same values (a number comes back from the file as a Double): no write
        final HashMap<String, Object> same = new HashMap<>();
        same.put("autostart", true);
        same.put("reconnect_interval_secs", 15);
        same.put("ntrip_host", "caster.example.org");
        final java.io.File f = Util.get_connect_args_file(c);
        assertTrue(f.setLastModified(1_000_000_000_000L));
        assertFalse(settings_now(c, same));
        assertEquals("not written again", 1_000_000_000_000L, f.lastModified());

        // a damaged file is left for the next Connect to rewrite
        java.nio.file.Files.write(f.toPath(), "{not json".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertFalse(settings_now(c, now));
        assertTrue(f.isFile());
    }
}
