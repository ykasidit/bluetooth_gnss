package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.clearevo.libbluetooth_gnss_service.surface_rules;
import com.clearevo.libbluetooth_gnss_service.test_review_log13;

import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Review round R17, reviewer B: the one writer of last_connect_dev.json when a write fails,
 * and the tile / widget right after a first Connect tap.
 */
public class test_review_r17b {
    static final long RETRY_MS = saved_args_writer.retry_ms;

    @After
    public void clean() {
        saved_args_writer.retry_ms = RETRY_MS;
        saved_args_writer.before_write = null;
    }

    static HashMap<String, Object> one(String k, Object v) {
        return test_review_r16b_writer.one(k, v);
    }

    // the storage refuses the write: the temp file's place is taken by a directory
    static File block(test_review_log13.dirs_context c) throws Exception {
        final File f = Util.get_connect_args_file(c);
        final File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        assertTrue(tmp.mkdir());
        assertTrue(new File(tmp, "x").createNewFile()); // not empty: it cannot be deleted either
        return tmp;
    }

    static void unblock(File tmp) {
        assertTrue(new File(tmp, "x").delete());
        assertTrue(tmp.delete());
    }

    interface check {
        boolean ok() throws Exception;
    }

    static boolean wait_for(check c, long ms) throws Exception {
        final long end = System.nanoTime() + ms * 1_000_000L;
        for (;;) {
            boolean ok;
            try {
                ok = c.ok();
            } catch (Exception e) {
                ok = false;
            }
            if (ok)
                return true;
            if (System.nanoTime() > end)
                return false;
            Thread.sleep(10);
        }
    }

    // R17-B1
    @Test(timeout = 60000)
    public void a_write_that_failed_is_kept_shown_to_readers_and_tried_again() throws Exception {
        final test_review_log13.dirs_context c = test_review_r14b.ctx("r17b_fail");
        Util.save_connect_args(c, test_review_r16b_writer.saved());
        saved_args_writer.retry_ms = 100;
        final File tmp = block(c);
        final List<Boolean> answers = java.util.Collections.synchronizedList(new ArrayList<>());
        // "Start at boot" turned off in Settings while the storage refuses writes
        Util.settings_args(c, one("autostart", false), answers::add);
        assertTrue("the push is answered although the write failed (Dart's single-flight push must not wait for good)",
                wait_for(() -> answers.size() == 1, 10000));
        assertEquals("not written", false, answers.get(0));
        assertEquals("premise: the file is the old one", true, test_review_r16b_writer.on_disk(c).get("autostart"));
        assertEquals("a Tasker / tile start in this process forgot the setting whose write failed",
                false, Util.load_last_connect_args(c).get("autostart"));
        // then a Connect tap on another receiver and a live change
        final HashMap<String, Object> tap = test_review_r16b_writer.saved();
        tap.put("bdaddr", "AA:BB:CC:DD:EE:FF");
        tap.put("autostart", false);
        Util.queue_connect_args(c, tap);
        Util.live_args(c, false, null, null, one("mock_lat_offset_meters", 4.0));
        Thread.sleep(500); // some failed tries
        assertEquals("readers keep the tapped receiver while the storage refuses", "AA:BB:CC:DD:EE:FF", Util.load_last_connect_args(c).get("bdaddr"));
        assertEquals("premise: still the old file, whole", "00:11:22:33:44:55", test_review_r16b_writer.on_disk(c).get("bdaddr"));
        // room again: written without any new change
        unblock(tmp);
        assertTrue("a failed write was never tried again: a boot start would use the old receiver and settings",
                wait_for(() -> "AA:BB:CC:DD:EE:FF".equals(test_review_r16b_writer.on_disk(c).get("bdaddr")), 10000));
        assertTrue(saved_args_writer.flush(10000));
        final HashMap<String, Object> got = test_review_r16b_writer.on_disk(c);
        assertEquals(false, got.get("autostart"));
        assertEquals(4.0, ((Number) got.get("mock_lat_offset_meters")).doubleValue(), 0);
        assertEquals(got, Util.load_last_connect_args(c));
    }

    // a failed write followed by a newer change: the newer value wins, in order
    @Test(timeout = 60000)
    public void a_change_made_while_a_write_keeps_failing_wins_over_the_kept_one() throws Exception {
        final test_review_log13.dirs_context c = test_review_r14b.ctx("r17b_order");
        Util.save_connect_args(c, test_review_r16b_writer.saved());
        saved_args_writer.retry_ms = 50;
        final File tmp = block(c);
        Util.live_args(c, false, null, null, one("mock_lat_offset_meters", 1.0));
        Thread.sleep(200);
        Util.live_args(c, false, null, null, one("mock_lat_offset_meters", 2.0));
        Thread.sleep(200);
        unblock(tmp);
        assertTrue(wait_for(() -> ((Number) test_review_r16b_writer.on_disk(c).get("mock_lat_offset_meters")).doubleValue() != 25.0, 10000));
        assertTrue(saved_args_writer.flush(10000));
        assertEquals(2.0, ((Number) test_review_r16b_writer.on_disk(c).get("mock_lat_offset_meters")).doubleValue(), 0);
        assertEquals("the receiver is untouched", "00:11:22:33:44:55", test_review_r16b_writer.on_disk(c).get("bdaddr"));
    }

    // nothing saved and nothing tapped: no file is made, nothing is kept to retry
    @Test(timeout = 60000)
    public void guard_no_file_is_made_without_a_connect_tap() throws Exception {
        final test_review_log13.dirs_context c = test_review_r14b.ctx("r17b_none");
        Util.live_args(c, false, null, null, one("mock_lat_offset_meters", 1.0));
        assertTrue(saved_args_writer.flush(10000));
        assertFalse(Util.get_connect_args_file(c).exists());
    }

    // R17-B2
    @Test(timeout = 60000)
    public void the_tile_can_connect_right_after_the_first_connect_tap() throws Exception {
        final test_review_log13.dirs_context c = test_review_r14b.ctx("r17b_tile");
        assertEquals("premise: nothing saved", surface_rules.ACT_OPEN, surface_shell.view_now(c).action);
        final test_review_r16b_writer.gate g = new test_review_r16b_writer.gate();
        try {
            // MainActivity's "connect": queue, then surface_shell.refresh at once
            Util.queue_connect_args(c, test_review_r16b_writer.saved());
            assertTrue("premise: the writer stands before its write", g.at_write.await(10, TimeUnit.SECONDS));
            assertFalse("premise: no file yet", Util.get_connect_args_file(c).isFile());
            assertEquals("the redraw after a first Connect tap still said there is nothing to connect to",
                    surface_rules.ACT_CONNECT, surface_shell.view_now(c).action);
        } finally {
            g.release();
        }
        assertTrue(saved_args_writer.flush(10000));
        assertEquals(surface_rules.ACT_CONNECT, surface_shell.view_now(c).action);
    }
}
