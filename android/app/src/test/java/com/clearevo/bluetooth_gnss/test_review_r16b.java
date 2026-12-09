package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.clearevo.libbluetooth_gnss_service.test_review_log13;

import org.junit.Test;

import java.io.File;
import java.util.HashMap;

/**
 * Review round R16, reviewer B.
 *
 * R16-B1: since R14-B4 / R15-B1 every keystroke of a test-offset field ("setLiveArgs"), every
 * changed alarm setting ("set_alarms") and every changed setting ("settings_args") read
 * last_connect_dev.json and wrote it back with an fsync on the thread that handles the method
 * channel: Android's main thread. The storage's speed decided how long the screen stood still.
 *
 * R16-B2: "setLiveArgs" told only a bound service (m_service). After a resume, or for a session
 * a Tasker / tile / boot start made, the activity is not bound yet: the running session kept the
 * offset, hold or send switch the screen no longer showed ("set_experimental", "set_alarms" and
 * the status questions already go through state_source).
 */
public class test_review_r16b {
    static HashMap<String, Object> saved() {
        final HashMap<String, Object> m = new HashMap<>();
        m.put("bdaddr", "00:11:22:33:44:55");
        m.put("mock_lat_offset_meters", 25.0);
        return m;
    }

    // The storage as a pipe nobody reads: opening the temp file blocks, as a write on worn or
    // busy flash does for a time. The caller (the main thread on a phone) must come back at once.
    @Test
    public void a_storage_that_does_not_answer_does_not_hold_the_caller() throws Exception {
        final test_review_log13.dirs_context c = test_review_r14b.ctx("r16b_stuck");
        Util.save_connect_args(c, saved());
        final File f = Util.get_connect_args_file(c);
        final File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        boolean fifo = false;
        try {
            fifo = new ProcessBuilder("mkfifo", tmp.getPath()).start().waitFor() == 0;
        } catch (Exception e) {
            // no mkfifo on this machine
        }
        assumeTrue("needs mkfifo", fifo);
        final HashMap<String, Object> live = new HashMap<>();
        live.put("mock_lat_offset_meters", 0.0);
        final Thread caller = new Thread(() -> Util.update_saved_args(c, live, new String[] {"mock_lat_offset_meters"}), "r16b_main");
        caller.setDaemon(true);
        caller.start();
        caller.join(3000);
        final boolean held = caller.isAlive();
        // let the write go on: read the pipe to its end, then take it away
        final Thread drain = new Thread(() -> {
            try (java.io.FileInputStream in = new java.io.FileInputStream(tmp)) {
                final byte[] b = new byte[4096];
                while (in.read(b) >= 0) {
                    // the writer closes its end
                }
            } catch (Exception e) {
                // gone
            }
        }, "r16b_drain");
        drain.setDaemon(true);
        drain.start();
        caller.join(10000);
        assertFalse("the caller of a settings change waited for the file write (3 s and more)", held);
        // R17-B1: a write that failed on the pipe (no fsync) is tried again; done before the next test counts writes
        final long was = saved_args_writer.retry_ms;
        saved_args_writer.retry_ms = 50;
        try {
            final long end = System.nanoTime() + 10_000_000_000L;
            for (;;) {
                synchronized (saved_args_writer.LOCK) {
                    if (saved_args_writer.kept.isEmpty() && saved_args_writer.pending.isEmpty() && saved_args_writer.inflight.isEmpty())
                        break;
                    saved_args_writer.LOCK.notifyAll(); // the writer may be in its 30 s wait
                }
                assertTrue("the kept write was never done", System.nanoTime() < end);
                Thread.sleep(20);
            }
        } finally {
            saved_args_writer.retry_ms = was;
        }
    }

    @Test
    public void the_method_channel_handlers_queue_the_saved_args_and_write_no_file() throws Exception {
        final String main = test_review_r14c_surface.src("MainActivity.java");
        final String connect = test_review_r14c_surface.after(main, "call.method.equals(\"connect\")", 900);
        assertTrue("a Connect tap's args go to the one writer:\n" + connect, connect.contains("Util.queue_connect_args("));
        assertFalse("not written on the main thread", connect.contains("Util.save_connect_args("));
        final String settings = test_review_r14c_surface.after(main, "call.method.equals(\"settings_args\")", 500);
        assertTrue("answered when the writer is done, on the main thread:\n" + settings,
                settings.contains("m_handler.post(() -> result.success(changed))"));
        final String util = test_review_r14c_surface.src("Util.java");
        final String upd = test_review_r14c_surface.after(util, "public static void update_saved_args(", 450);
        assertFalse("update_saved_args writes no file itself:\n" + upd, upd.contains("save_connect_args(") || upd.contains("write_whole("));
        assertEquals("one place writes the file besides the sync save the tests and no handler use", 1,
                count(test_review_r14c_surface.src("saved_args_writer.java"), "Util.write_whole("));
    }

    static int count(String s, String part) {
        int n = 0;
        for (int i = s.indexOf(part); i >= 0; i = s.indexOf(part, i + 1))
            n++;
        return n;
    }

    // ---- R16-B2 ----

    @Test
    public void setLiveArgs_tells_the_running_service_bound_or_not() throws Exception {
        final String h = test_review_r14c_surface.after(test_review_r14c_surface.src("MainActivity.java"), "call.method.equals(\"setLiveArgs\")", 300);
        assertTrue("through state_source, like set_experimental and set_alarms:\n" + h,
                h.contains("Util.live_args(getApplicationContext(), mBound, m_service, bluetooth_gnss_service.curInstance, call.arguments())"));
    }
}
