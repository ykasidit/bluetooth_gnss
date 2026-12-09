package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.test_review_log13;
import com.clearevo.libbluetooth_gnss_service.test_review_round1;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Review round R16, reviewer B: the one writer of last_connect_dev.json (saved_args_writer).
 * Order, coalescing, what readers see, no lost last write, liveness.
 */
public class test_review_r16b_writer {
    static HashMap<String, Object> saved() {
        final HashMap<String, Object> m = new HashMap<>();
        m.put("bdaddr", "00:11:22:33:44:55");
        m.put("source", "bt");
        m.put("autostart", true);
        m.put("mock_lat_offset_meters", 25.0);
        m.put("ntrip_host", "caster.example.org");
        return m;
    }

    static HashMap<String, Object> one(String k, Object v) {
        final HashMap<String, Object> m = new HashMap<>();
        m.put(k, v);
        return m;
    }

    static void live(test_review_log13.dirs_context c, String k, Object v) {
        Util.live_args(c, false, null, null, one(k, v));
    }

    // holds the writer inside its first file write until release(); counts the writes it started
    static final class gate {
        final CountDownLatch at_write = new CountDownLatch(1), go = new CountDownLatch(1);

        gate() {
            saved_args_writer.before_write = () -> {
                at_write.countDown();
                try {
                    go.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    // released
                }
            };
        }

        void release() {
            saved_args_writer.before_write = null;
            go.countDown();
        }
    }

    static HashMap<String, Object> on_disk(test_review_log13.dirs_context c) throws Exception {
        return saved_args_writer.read(Util.get_connect_args_file(c));
    }

    @Test
    public void a_connect_tap_is_not_overwritten_by_a_change_queued_before_it() throws Exception {
        final test_review_log13.dirs_context c = test_review_r14b.ctx("r16b_order");
        Util.save_connect_args(c, saved());
        assertTrue(saved_args_writer.flush(10000));
        final int writes0 = saved_args_writer.writes.get();
        final gate g = new gate();
        final List<Boolean> answers = java.util.Collections.synchronizedList(new ArrayList<>());
        try {
            live(c, "mock_lat_offset_meters", 7.0); // the writer takes it and stands in its write
            assertTrue("the writer started", g.at_write.await(10, TimeUnit.SECONDS));
            // queued behind it, in this order: an older Settings push, then the Connect tap, then a newer change
            Util.settings_args(c, one("ntrip_host", "old.example.org"), answers::add);
            final HashMap<String, Object> tap = saved();
            tap.put("bdaddr", "AA:BB:CC:DD:EE:FF");
            tap.put("ntrip_host", "new.example.org");
            tap.put("mock_lat_offset_meters", 0.0);
            Util.queue_connect_args(c, tap);
            live(c, "mock_lat_offset_meters", 3.0);

            assertEquals("the older push is answered at once: the tap took its place", 1, answers.size());
            assertEquals(false, answers.get(0));
            // the file is still the old one, and whole; a reader in the app already gets the newest state
            assertEquals("00:11:22:33:44:55", on_disk(c).get("bdaddr"));
            assertEquals(saved().size(), on_disk(c).size());
            final HashMap<String, Object> seen = Util.load_last_connect_args(c);
            assertEquals("a tile / Tasker start right after the tap connects to the tapped receiver", "AA:BB:CC:DD:EE:FF", seen.get("bdaddr"));
            assertEquals("new.example.org", seen.get("ntrip_host"));
            assertEquals(3.0, ((Number) seen.get("mock_lat_offset_meters")).doubleValue(), 0);
        } finally {
            g.release();
        }
        assertTrue("everything queued is written", saved_args_writer.flush(10000));
        final HashMap<String, Object> got = on_disk(c);
        assertEquals("AA:BB:CC:DD:EE:FF", got.get("bdaddr"));
        assertEquals("the push queued before the tap never lands after it", "new.example.org", got.get("ntrip_host"));
        assertEquals("the change made after the tap does", 3.0, ((Number) got.get("mock_lat_offset_meters")).doubleValue(), 0);
        assertEquals("two writes: the one in flight, then the tap with what followed", 2, saved_args_writer.writes.get() - writes0);
        assertEquals(got, Util.load_last_connect_args(c));
    }

    @Test
    public void keystrokes_during_a_slow_write_are_one_write_and_the_last_value_wins() throws Exception {
        final test_review_log13.dirs_context c = test_review_r14b.ctx("r16b_coalesce");
        final File f = Util.get_connect_args_file(c);
        Util.save_connect_args(c, saved());
        assertTrue(saved_args_writer.flush(10000));
        final int writes0 = saved_args_writer.writes.get();
        final gate g = new gate();
        final AtomicInteger answered = new AtomicInteger(), changed = new AtomicInteger();
        try {
            live(c, "mock_lat_offset_meters", -1.0);
            assertTrue(g.at_write.await(10, TimeUnit.SECONDS));
            for (int i = 1; i <= 500; i++) {
                live(c, "mock_lat_offset_meters", (double) i); // a digit typed
                Util.settings_args(c, one("ntrip_host", "host" + i + ".example.org"), v -> { // a letter typed
                    answered.incrementAndGet();
                    if (v)
                        changed.incrementAndGet();
                });
                int n = 0;
                synchronized (saved_args_writer.LOCK) {
                    for (saved_args_writer.op o : saved_args_writer.pending)
                        if (o.file.equals(f))
                            n++;
                }
                assertTrue("queued changes are bounded: " + n, n <= saved_args_writer.PENDING_MAX);
            }
            assertEquals("no answer before the write", 0, answered.get());
            assertEquals(500.0, ((Number) Util.load_last_connect_args(c).get("mock_lat_offset_meters")).doubleValue(), 0);
        } finally {
            g.release();
        }
        assertTrue(saved_args_writer.flush(10000));
        final long end = System.nanoTime() + 10_000_000_000L;
        while (answered.get() < 500 && System.nanoTime() < end)
            Thread.sleep(5);
        assertEquals("every push is answered once", 500, answered.get());
        assertEquals("and told the file changed", 500, changed.get());
        final HashMap<String, Object> got = on_disk(c);
        assertEquals(500.0, ((Number) got.get("mock_lat_offset_meters")).doubleValue(), 0);
        assertEquals("host500.example.org", got.get("ntrip_host"));
        assertEquals("the receiver is untouched", "00:11:22:33:44:55", got.get("bdaddr"));
        assertEquals("1000 changes during one slow write are one more write", 2, saved_args_writer.writes.get() - writes0);
    }

    @Test
    public void the_last_change_is_never_lost_and_an_unchanged_value_writes_nothing() throws Exception {
        final test_review_log13.dirs_context c = test_review_r14b.ctx("r16b_last");
        final File f = Util.get_connect_args_file(c);
        Util.save_connect_args(c, saved());
        for (int i = 0; i < 200; i++) {
            live(c, "mock_lat_offset_meters", (double) i);
            if (i % 20 == 19) {
                assertTrue(saved_args_writer.flush(10000));
                assertEquals((double) i, ((Number) on_disk(c).get("mock_lat_offset_meters")).doubleValue(), 0);
            }
        }
        assertTrue(saved_args_writer.flush(10000));
        assertEquals(199.0, ((Number) on_disk(c).get("mock_lat_offset_meters")).doubleValue(), 0);

        // the same values again (a number is read back as a Double): the file is not written
        assertTrue(f.setLastModified(1_000_000_000_000L));
        final int writes0 = saved_args_writer.writes.get();
        live(c, "mock_lat_offset_meters", 199);
        final HashMap<String, Object> alarms = one("autostart", true);
        Util.update_saved_args(c, alarms, new String[] {"autostart", "not_given"});
        final HashMap<String, Object> same = saved();
        same.put("mock_lat_offset_meters", 199.0);
        Util.queue_connect_args(c, same);
        assertTrue(saved_args_writer.flush(10000));
        assertEquals(1_000_000_000_000L, f.lastModified());
        assertEquals(0, saved_args_writer.writes.get() - writes0);
        assertFalse("no temp file is left", new File(f.getParentFile(), f.getName() + ".tmp").exists());
    }

    @Test
    public void nothing_saved_or_a_damaged_file_stays_so_until_a_connect_tap() throws Exception {
        final test_review_log13.dirs_context c = test_review_r14b.ctx("r16b_none");
        final File f = Util.get_connect_args_file(c);
        final List<Boolean> answers = java.util.Collections.synchronizedList(new ArrayList<>());
        live(c, "mock_send", false);
        Util.settings_args(c, one("autostart", false), answers::add);
        Util.settings_args(c, null, answers::add);
        Util.settings_args(c, new HashMap<>(), answers::add);
        Util.settings_args(c, one("bdaddr", "other"), answers::add); // only a kept key: nothing to do
        Util.update_saved_args(c, null, new String[] {"x"});
        Util.live_args(c, false, null, null, null);
        assertTrue(saved_args_writer.flush(10000));
        assertFalse("never connected from the app: no file is made", f.exists());
        try {
            Util.load_last_connect_args(c);
            fail("no saved args: a reader is told so");
        } catch (java.io.IOException e) {
            // as a plain file read
        }
        java.nio.file.Files.write(f.toPath(), "{not json".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        live(c, "mock_send", false);
        Util.settings_args(c, one("autostart", false), answers::add);
        assertTrue(saved_args_writer.flush(10000));
        assertEquals("a damaged file is left as it is", "{not json", new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8));
        final long end = System.nanoTime() + 10_000_000_000L;
        while (answers.size() < 5 && System.nanoTime() < end)
            Thread.sleep(5);
        assertEquals(java.util.Arrays.asList(false, false, false, false, false), new ArrayList<>(answers));
        // the next Connect tap rewrites it, and a reader sees the tap before it is on disk
        final gate g = new gate();
        try {
            Util.queue_connect_args(c, saved());
            assertTrue(g.at_write.await(10, TimeUnit.SECONDS));
            assertEquals("00:11:22:33:44:55", Util.load_last_connect_args(c).get("bdaddr"));
        } finally {
            g.release();
        }
        assertTrue(saved_args_writer.flush(10000));
        assertEquals(saved().size(), on_disk(c).size());
    }

    // threads hammering every entry point: none hangs, the file is whole at every look, and the
    // end state is the last tap with the last changes
    @Test
    public void liveness_under_changes_taps_and_readers_from_several_threads() throws Exception {
        final test_review_log13.dirs_context c = test_review_r14b.ctx("r16b_live");
        Util.save_connect_args(c, saved());
        final AtomicInteger bad = new AtomicInteger(), answered = new AtomicInteger(), asked = new AtomicInteger();
        final String[] first_bad = {null};
        final java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean(false);
        final List<Thread> ts = new ArrayList<>();
        for (int t = 0; t < 2; t++) {
            final int id = t;
            ts.add(new Thread(() -> {
                for (int i = 0; !stop.get(); i++) {
                    live(c, "mock_lat_offset_meters", (double) i);
                    asked.incrementAndGet();
                    Util.settings_args(c, one("ntrip_host", "h" + id + "-" + i), v -> answered.incrementAndGet());
                    if (i % 50 == 0) {
                        try {
                            Util.queue_connect_args(c, saved());
                        } catch (Exception e) {
                            bad.incrementAndGet();
                        }
                    }
                }
            }, "r16b_changer" + t));
        }
        for (int t = 0; t < 2; t++) {
            ts.add(new Thread(() -> {
                while (!stop.get()) {
                    String why = null;
                    try {
                        final HashMap<String, Object> disk = on_disk(c);
                        final HashMap<String, Object> seen = Util.load_last_connect_args(c);
                        if (disk == null || disk.size() != saved().size())
                            why = "the file is not a whole map";
                        else if (seen == null || seen.size() != saved().size())
                            why = "a reader got " + (seen == null ? "nothing" : seen.size() + " keys");
                    } catch (Throwable tr) {
                        why = tr.getClass().getSimpleName();
                    }
                    if (why != null && bad.getAndIncrement() == 0)
                        first_bad[0] = why;
                }
            }, "r16b_reader" + t));
        }
        for (Thread t : ts)
            t.start();
        Thread.sleep(1500);
        stop.set(true);
        for (Thread t : ts) {
            t.join(10000);
            assertFalse(t.getName() + " hangs", t.isAlive());
        }
        live(c, "mock_lat_offset_meters", 42.0);
        assertTrue("the writer catches up", saved_args_writer.flush(20000));
        final long end = System.nanoTime() + 10_000_000_000L;
        while (answered.get() < asked.get() && System.nanoTime() < end)
            Thread.sleep(5);
        assertEquals("every push is answered once", asked.get(), answered.get());
        assertEquals("first: " + first_bad[0], 0, bad.get());
        assertEquals(42.0, ((Number) on_disk(c).get("mock_lat_offset_meters")).doubleValue(), 0);
        assertEquals(on_disk(c), Util.load_last_connect_args(c));
        final File[] left = c.files.listFiles();
        assertNotNull(left);
        assertEquals("only the args file is left in the folder", 1, left.length);
    }

    // ---- R16-B2 ----

    public static class svc_live extends bluetooth_gnss_service {
        int told;
        HashMap<String, Object> last;

        @Override
        public void setLiveArgs(HashMap<String, Object> a) {
            told++;
            last = a;
        }
    }

    @Test
    public void a_running_service_the_activity_is_not_bound_to_gets_the_live_settings() throws Exception {
        final test_review_log13.dirs_context c = test_review_r14b.ctx("r16b_bound");
        final svc_live running = (svc_live) test_review_round1.alloc(svc_live.class);
        final svc_live bound = (svc_live) test_review_round1.alloc(svc_live.class);
        final HashMap<String, Object> off = one("mock_lat_offset_meters", 0.0);
        // after a resume, or a session a Tasker / boot start made: m_service is null, mBound false
        assertSame(running, Util.live_args(c, false, null, running, off));
        assertEquals("the running session drops the offset the screen no longer shows", 1, running.told);
        assertSame(off, running.last);
        assertSame(running, Util.live_args(c, true, null, running, off));
        assertSame(bound, Util.live_args(c, true, bound, running, off));
        assertEquals(1, bound.told);
        assertEquals("only one service is told", 2, running.told);
        assertNull("no service: only the saved args follow", Util.live_args(c, false, null, null, off));
    }
}
