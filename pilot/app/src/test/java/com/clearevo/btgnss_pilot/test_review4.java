// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
package com.clearevo.btgnss_pilot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;

/**
 * Review round 4 (code as of f3ec451): each test fails on the code as reviewed.
 *
 * R4-S1 account_drops() runs on two threads (the main thread: pump / onStart / onStop / share; the reporter thread:
 * report_text() while hidden) and is not atomic: `d = dropped(); delta = d - seen.getAndSet(d)`. Two calls that
 * read different d and swap in the other order set `seen` BACK, so the drops between the two reads are counted
 * twice: dropped_hidden + dropped_visible ends above the slot's own count (a wrong number in the report).
 *
 * R4-S2 the frozen check compares three captures of the beat block taken BEAT_GAP_MS + (the time a capture takes)
 * apart; the page's beat has 8 levels, one step per state, so it repeats every 8 states = 800 ms at 10 Hz. Two
 * captures that take 50-150 ms each (a busy main thread: the PixelCopy is posted to it and answered on it) put all
 * three on the same level: "frozen" is counted for a page that drew every state.
 *
 * R4-G (gates that cannot fail): test_house_rules run over a copy of the sources with one rule broken must fail.
 * The clock (System.nanoTime) and a thread pool in a logic class, an untimed put() / join() in the shell, and an
 * untimed await() outside pilot_activity.java all pass it. build.gradle says "strings are covered by
 * StringEquality, which stays on": StringEquality is off by default in Error Prone, so with ReferenceEquality
 * disabled `a == b` on two Strings compiles clean (tried: no warning).
 *
 * R4-B1 test_boundary_bench's "us CPU / state" between threads is a burst (an hour of states in 30 ms: the
 * consumer hardly ever sleeps); CLAUDE.md states it as the cost "at 10 Hz". At a real 10 Hz every state wakes the
 * consumer, and that wake is the cost.
 */
public class test_review4 {
    static Object unsafe_new(Class<?> c) throws Exception {
        final Class<?> u = Class.forName("sun.misc.Unsafe");
        final Field f = u.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return u.getMethod("allocateInstance", Class.class).invoke(f.get(null), c);
    }

    static void set(Object o, String name, Object v) throws Exception {
        final Field f = pilot_activity.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(o, v);
    }

    /** An activity without its constructor (android.jar is stubs): only the fields account_drops() reads. */
    static pilot_activity activity() throws Exception {
        final pilot_activity a = (pilot_activity) unsafe_new(pilot_activity.class);
        set(a, "states", new coalesce.slot());
        set(a, "slot_dropped_seen", new AtomicLong());
        return a;
    }

    @Test
    public void r4_s1_premise_one_thread_counts_every_drop_once() throws Exception {
        final pilot_activity a = activity();
        final long before = pilot_activity.REP.dropped_hidden.get() + pilot_activity.REP.dropped_visible.get();
        for (int i = 0; i < 1000; i++) {
            coalesce.offer(a.states, "s");
            if (i % 7 == 0)
                a.account_drops(i % 2 == 0);
        }
        a.account_drops(true);
        assertEquals(coalesce.dropped(a.states),
                pilot_activity.REP.dropped_hidden.get() + pilot_activity.REP.dropped_visible.get() - before);
    }

    @Test
    public void r4_s1_drops_accounted_from_two_threads_are_counted_once() throws Exception {
        final pilot_activity a = activity();
        final long before = pilot_activity.REP.dropped_hidden.get() + pilot_activity.REP.dropped_visible.get();
        final AtomicBoolean stop = new AtomicBoolean(false);
        // the reader while the app is hidden: nobody takes, every offer after the first is a drop
        final Thread reader = new Thread(() -> {
            while (!stop.get())
                coalesce.offer(a.states, "s");
        }, "reader");
        // the reporter (a report written while hidden) and the main thread (onStart, the pump)
        final Thread reporter = new Thread(() -> {
            while (!stop.get())
                a.account_drops(false);
        }, "reporter");
        final Thread main = new Thread(() -> {
            while (!stop.get())
                a.account_drops(true);
        }, "main");
        reader.start();
        reporter.start();
        main.start();
        Thread.sleep(2000);
        stop.set(true);
        for (final Thread t : new Thread[] { reader, reporter, main }) {
            t.join(10_000);
            assertTrue(t.getName() + " ended", !t.isAlive());
        }
        a.account_drops(true);
        final long counted = pilot_activity.REP.dropped_hidden.get() + pilot_activity.REP.dropped_visible.get() - before;
        assertEquals("dropped_hidden + dropped_visible = the slot's drops (each drop has one cause)",
                coalesce.dropped(a.states), counted);
    }

    /** The page's beat: `(st.seq % N) * step`, read from app.js. */
    static int beat_levels() throws Exception {
        final String js = new String(Files.readAllBytes(new File(nmea_t.pilot_dir(), "web/app.js").toPath()), StandardCharsets.UTF_8);
        final Matcher m = Pattern.compile("\\(st\\.seq % (\\d+)\\) \\* (\\d+)").matcher(js);
        assertTrue("the beat line of app.js", m.find());
        assertTrue("levels differ by more than the tolerance", Integer.parseInt(m.group(2)) > pilot_activity.BLANK_TOL);
        return Integer.parseInt(m.group(1));
    }

    /** The beat level the page shows at time t: one state every EPOCH_MS, drawn at once. */
    static long level_at(long t_ms, int levels) {
        return (t_ms / demo_10hz.EPOCH_MS) % levels;
    }

    @Test
    public void r4_s2_three_beat_captures_of_a_page_that_draws_every_state_never_look_alike() throws Exception {
        final int levels = beat_levels();
        // a capture that takes `lat` ms (post to the main thread + PixelCopy + its callback); the checker sleeps
        // BEAT_GAP_MS after each capture came back. Up to 150 ms: far below CAPTURE_WAIT_MS, which the code allows.
        final StringBuilder bad = new StringBuilder();
        int n = 0;
        for (long lat = 0; lat <= 150; lat += 5)
            for (long phase = 0; phase < demo_10hz.EPOCH_MS; phase += 5) {
                final long t0 = 10_000 + phase + lat;
                final long t1 = t0 + pilot_activity.BEAT_GAP_MS + lat;
                final long t2 = t1 + pilot_activity.BEAT_GAP_MS + lat;
                if (level_at(t0, levels) == level_at(t1, levels) && level_at(t1, levels) == level_at(t2, levels)) {
                    if (n++ < 5)
                        bad.append(" [capture takes ").append(lat).append(" ms, first at +").append(phase).append(" ms in an epoch]");
                }
            }
        assertEquals("a live page judged frozen in " + n + " timings, e.g." + bad, 0, n);
    }

    // ---- gates ---------------------------------------------------------------------------------------------------

    interface gate {
        void run(test_house_rules t) throws Exception;
    }

    /** True when the gate fails over a copy of the pilot's Java with `from` replaced by `to` in `file` (null: untouched). */
    static boolean gate_fails(gate g, String file, String from, String to) throws Exception {
        final File real = nmea_t.pilot_dir();
        final Path tmp = Files.createTempDirectory("pilot-gate");
        final String rel = "app/src/main/java/com/clearevo/btgnss_pilot";
        final String user_dir = System.getProperty("user.dir");
        try {
            Files.createDirectories(tmp.resolve("pilot/web/test"));
            final Path dst = Files.createDirectories(tmp.resolve("pilot/" + rel));
            final File[] fs = new File(real, rel).listFiles((d, n) -> n.endsWith(".java"));
            assertTrue(fs != null && fs.length >= 6);
            for (final File f : fs) {
                String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                if (f.getName().equals(file)) {
                    assertTrue("the line to break is in " + file, s.contains(from));
                    s = s.replace(from, to);
                }
                Files.write(dst.resolve(f.getName()), s.getBytes(StandardCharsets.UTF_8));
            }
            Files.copy(new File(real, "app/build.gradle").toPath(), tmp.resolve("pilot/app/build.gradle"));
            System.setProperty("user.dir", tmp.resolve("pilot").toString()); // nmea_t.pilot_dir() starts here
            try {
                g.run(new test_house_rules());
                return false;
            } catch (AssertionError e) {
                return true;
            }
        } finally {
            System.setProperty("user.dir", user_dir);
            try (java.util.stream.Stream<Path> w = Files.walk(tmp)) {
                final List<Path> all = w.sorted(java.util.Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList());
                for (final Path p : all)
                    Files.delete(p);
            }
        }
    }

    static final String IN_LOGIC = "    public static long dropped(slot s) {";
    static final String IN_SHELL = "        report_kick.offer(Boolean.TRUE);";

    @Test
    public void r4_g_premise_the_gates_pass_untouched_and_catch_what_they_name() throws Exception {
        assertTrue(!gate_fails(test_house_rules::logic_classes_are_pure, null, "", ""));
        assertTrue(!gate_fails(test_house_rules::the_shell_waits_on_latches_and_queues_with_a_timeout, null, "", ""));
        assertTrue(gate_fails(test_house_rules::logic_classes_are_pure, "coalesce.java", IN_LOGIC,
                "    public static long now() { return System.currentTimeMillis(); }\n" + IN_LOGIC));
        assertTrue(gate_fails(test_house_rules::the_shell_waits_on_latches_and_queues_with_a_timeout, "pilot_activity.java",
                "done.await(CAPTURE_WAIT_MS, TimeUnit.MILLISECONDS)", "done.await()")); // (an if since the R4 fix)
    }

    @Test
    public void r4_g1_a_logic_class_that_reads_the_clock_fails_the_gate() throws Exception {
        assertTrue("System.nanoTime() in coalesce.java passes logic_classes_are_pure (no clock)",
                gate_fails(test_house_rules::logic_classes_are_pure, "coalesce.java", IN_LOGIC,
                        "    public static long now() { return System.nanoTime(); }\n" + IN_LOGIC));
    }

    @Test
    public void r4_g2_a_logic_class_that_starts_threads_fails_the_gate() throws Exception {
        assertTrue("an executor in coalesce.java passes logic_classes_are_pure (no threads)",
                gate_fails(test_house_rules::logic_classes_are_pure, "coalesce.java", IN_LOGIC,
                        "    public static void bg(Runnable r) { java.util.concurrent.Executors.newSingleThreadExecutor().execute(r); }\n" + IN_LOGIC));
    }

    @Test
    public void r4_g3_an_untimed_put_or_join_in_the_shell_fails_the_gate() throws Exception {
        assertTrue("BlockingQueue.put() (blocks without a timeout when full) passes the timed-waits gate",
                gate_fails(test_house_rules::the_shell_waits_on_latches_and_queues_with_a_timeout, "pilot_activity.java", IN_SHELL,
                        "        try { report_kick.put(Boolean.TRUE); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }"));
        assertTrue("Thread.join() without a timeout (in onDestroy: the main thread) passes the timed-waits gate",
                gate_fails(test_house_rules::the_shell_waits_on_latches_and_queues_with_a_timeout, "pilot_activity.java", "        interrupt(checker);",
                        "        interrupt(checker);\n        try { if (checker != null) checker.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }"));
    }

    @Test
    public void r4_g4_an_untimed_await_outside_pilot_activity_fails_the_gate() throws Exception {
        assertTrue("CountDownLatch.await() in another source file passes: only pilot_activity.java is read",
                gate_fails(test_house_rules::the_shell_waits_on_latches_and_queues_with_a_timeout, "coalesce.java", IN_LOGIC,
                        "    public static void park() throws InterruptedException { new java.util.concurrent.CountDownLatch(1).await(); }\n" + IN_LOGIC));
    }

    @Test
    public void r4_g5_string_equality_is_checked_while_reference_equality_is_off() throws Exception {
        // Error Prone 2.54 has no StringEquality check: ReferenceEquality is what catches == on Strings. So it stays on
        // in build.gradle, and only the shell (WebView identity is its ownership check) suppresses it, with a reason.
        final String g = new String(Files.readAllBytes(new File(nmea_t.pilot_dir(), "app/build.gradle").toPath()), StandardCharsets.UTF_8);
        assertTrue("ReferenceEquality is not switched off for the whole build", !g.contains("disable(\"ReferenceEquality\")"));
        final File dir = new File(nmea_t.pilot_dir(), "app/src/main/java/com/clearevo/btgnss_pilot");
        final File[] fs = dir.listFiles((d, n) -> n.endsWith(".java"));
        assertTrue(fs != null && fs.length >= 6);
        for (final File f : fs) {
            final String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            if (s.contains("@SuppressWarnings(\"ReferenceEquality\")"))
                assertEquals("only the shell suppresses ReferenceEquality", "pilot_activity.java", f.getName());
        }
    }

    // ---- the bench ----------------------------------------------------------------------------------------------

    /** Consumer CPU per state, us: `n` states through a bounded blocking queue, one every `gap_ms` (0 = a burst). */
    static double lbq_consumer_us(int n, long gap_ms) throws Exception {
        final java.util.concurrent.LinkedBlockingQueue<String> q = new java.util.concurrent.LinkedBlockingQueue<>(1024);
        final AtomicLong cpu = new AtomicLong(-1);
        final Thread cons = new Thread(() -> {
            final long c0 = test_boundary_bench.cpu_ns();
            try {
                for (int i = 0; i < n; i++)
                    if (q.poll(10, java.util.concurrent.TimeUnit.SECONDS) == null)
                        return;
            } catch (InterruptedException e) {
                return;
            }
            cpu.set(test_boundary_bench.cpu_ns() - c0);
        }, "consumer");
        cons.start();
        final String s = "x".repeat(2000);
        for (int i = 0; i < n; i++) {
            if (gap_ms > 0)
                Thread.sleep(gap_ms);
            q.put(s);
        }
        cons.join(20_000);
        assertTrue("every state arrived", cpu.get() >= 0);
        return cpu.get() / 1000.0 / n;
    }

    @Test
    public void r4_b1_the_per_state_cost_the_bench_reports_is_the_cost_at_a_real_10_hz() throws Exception {
        lbq_consumer_us(20_000, 0); // warm up
        final double burst = lbq_consumer_us(36_000, 0); // what thread_to_thread_an_hour_of_states_five_ways measures
        final double paced = lbq_consumer_us(50, 100); // 5 s at 10 Hz: what the app does
        System.out.println(String.format(java.util.Locale.US, "BENCH review4: LinkedBlockingQueue consumer, burst %.2f us / state, paced 10 Hz %.1f us / state", burst, paced));
        // a burst and a real 10 Hz differ by a wake per state: the bench reports both, and CLAUDE.md says which is which
        final String bench = new String(Files.readAllBytes(new File(nmea_t.pilot_dir(), "app/src/test/java/com/clearevo/btgnss_pilot/test_boundary_bench.java").toPath()), StandardCharsets.UTF_8);
        assertTrue("the bench has paced rows for each carrier, the polled ConcurrentLinkedQueue included",
                bench.contains("paced_10hz_consumer_cpu_per_carrier") && bench.contains("clq()") && bench.contains("os_pipe()"));
        final String md = new String(Files.readAllBytes(new File(nmea_t.pilot_dir(), "../../clearevo_online_tools/CLAUDE.md").toPath()), StandardCharsets.UTF_8);
        final String b = md.substring(md.indexOf("one byte stream each way"));
        assertTrue("CLAUDE.md states the burst numbers as a burst and gives the paced 10 Hz ones",
                b.contains("burst") && b.contains("paced"));
    }
}
