// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
package com.clearevo.btgnss_pilot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.Test;

/**
 * Review round 5 (code as of 7d87230): each test fails on the code as reviewed, premises apart.
 *
 * R5-S1 the 24-level beat (R4-S2's fix) repeats every 2.4 s at 10 Hz. The round-4 test sweeps captures that take up
 * to 150 ms; the checker judges any capture that comes back within CAPTURE_WAIT_MS (2 s). Captures that take about
 * 1.7 s (a main thread that is that busy: the PixelCopy is posted to it and answered on it) put all three on the
 * same level again: "frozen" is counted for a page that drew every state. The checker never looks at how long its
 * own captures took.
 *
 * R5-G (gates that cannot fail, as R4-G: test_house_rules over a copy of the sources with one rule broken):
 * G1 "the clock (any)" / "threads" / "IO" in a logic class: java.time's now(), Clock, Calendar, a Date by its full
 * name, CompletableFuture / ForkJoinPool / parallel streams, FileInputStream / FileWriter / System.out all pass.
 * G2 "untimed waits in every file": Semaphore.acquire(), Future.get(), LockSupport.park(), Lock.lock(), and put()
 * on a queue whose element type is itself generic (the gate's `BlockingQueue<[^>]*>\s+name` stops at the first >).
 * G3 ReferenceEquality "stays on": pilot_activity suppresses it for the WHOLE class, which is where the page's
 * strings arrive (on_msg). `if (raw == "ready")` there compiles clean (tried: BUILD SUCCESSFUL; the same line in
 * view_logic fails the build). The round-4 gate only checks which file carries the annotation.
 */
public class test_review5 {
    static int beat_levels() throws Exception {
        return test_review4.beat_levels();
    }

    @Test
    public void r5_s1_premise_captures_that_take_up_to_150_ms_never_look_alike() throws Exception {
        assertEquals(0, alike_timings(beat_levels(), 150).size());
    }

    /** Timings (capture latency, phase in an epoch) at which three captures of a live page show one level. */
    static List<String> alike_timings(int levels, long max_lat) {
        final List<String> bad = new ArrayList<>();
        for (long lat = 0; lat <= max_lat; lat += 5)
            for (long phase = 0; phase < demo_10hz.EPOCH_MS; phase += 5) {
                final long t0 = 10_000 + phase + lat;
                final long t1 = t0 + pilot_activity.BEAT_GAP_MS + lat;
                final long t2 = t1 + pilot_activity.BEAT_GAP_MS + lat;
                if (test_review4.level_at(t0, levels) == test_review4.level_at(t1, levels)
                        && test_review4.level_at(t1, levels) == test_review4.level_at(t2, levels))
                    bad.add("[capture takes " + lat + " ms, first at +" + phase + " ms in an epoch]");
            }
        return bad;
    }

    @Test
    public void r5_s1_three_beat_captures_of_a_live_page_never_look_alike_at_any_latency_the_checker_judges() throws Exception {
        // capture() gives pixels for any answer within CAPTURE_WAIT_MS, and checker_run judges them all
        final List<String> bad = alike_timings(beat_levels(), pilot_activity.CAPTURE_WAIT_MS - 5);
        assertEquals("a live page judged frozen in " + bad.size() + " timings, e.g. " + bad.subList(0, Math.min(3, bad.size()))
                + ": the beat repeats every " + beat_levels() * demo_10hz.EPOCH_MS + " ms, and a capture may take up to "
                + pilot_activity.CAPTURE_WAIT_MS + " ms", 0, bad.size());
    }

    // ---- gates ---------------------------------------------------------------------------------------------------

    static final String IN_LOGIC = test_review4.IN_LOGIC;
    static final String IN_SHELL = test_review4.IN_SHELL;

    /** The lines of `broken` (name -> a member added to coalesce.java) that the purity gate lets through. */
    static List<String> passes_purity(String[][] broken) throws Exception {
        final List<String> out = new ArrayList<>();
        for (final String[] b : broken)
            if (!test_review4.gate_fails(test_house_rules::logic_classes_are_pure, "coalesce.java", IN_LOGIC, "    " + b[1] + "\n" + IN_LOGIC))
                out.add(b[0]);
        return out;
    }

    @Test
    public void r5_g1_a_logic_class_that_reads_a_clock_fails_the_gate_whichever_clock() throws Exception {
        final List<String> pass = passes_purity(new String[][] {
            { "java.time.Clock", "public static long now() { return java.time.Clock.systemUTC().millis(); }" },
            { "ZonedDateTime.now()", "public static Object now() { return java.time.ZonedDateTime.now(); }" },
            { "LocalDate.now()", "public static Object now() { return java.time.LocalDate.now(); }" },
            { "Calendar.getInstance()", "public static long now() { return java.util.Calendar.getInstance().getTimeInMillis(); }" },
            { "new java.util.Date()", "public static long now() { return new java.util.Date().getTime(); }" },
        });
        assertEquals("clocks in coalesce.java that pass logic_classes_are_pure (its comment: the clock (any))", List.of(), pass);
    }

    @Test
    public void r5_g1_a_logic_class_that_runs_on_other_threads_or_does_io_fails_the_gate() throws Exception {
        final List<String> pass = passes_purity(new String[][] {
            { "CompletableFuture.runAsync", "public static void bg(Runnable r) { java.util.concurrent.CompletableFuture.runAsync(r); }" },
            { "ForkJoinPool.commonPool()", "public static void bg(Runnable r) { java.util.concurrent.ForkJoinPool.commonPool().execute(r); }" },
            { "parallelStream()", "public static long n(java.util.List<String> l) { return l.parallelStream().count(); }" },
            { "FileInputStream", "public static int rd(String p) throws java.io.IOException { try (java.io.FileInputStream i = new java.io.FileInputStream(p)) { return i.read(); } }" },
            { "FileWriter", "public static void wr(String p) throws java.io.IOException { try (java.io.FileWriter w = new java.io.FileWriter(p)) { w.write(1); } }" },
            { "System.out", "public static void say(String s) { System.out.println(s); }" },
        });
        assertEquals("threads / IO in coalesce.java that pass logic_classes_are_pure", List.of(), pass);
    }

    @Test
    public void r5_g2_an_untimed_wait_in_the_shell_fails_the_gate_whichever_primitive() throws Exception {
        final String[][] broken = {
            { "Semaphore.acquire()", "        try { new java.util.concurrent.Semaphore(0).acquire(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }" },
            { "Future.get()", "        try { new java.util.concurrent.FutureTask<Boolean>(() -> true).get(); } catch (InterruptedException | java.util.concurrent.ExecutionException e) { Thread.currentThread().interrupt(); }" },
            { "LockSupport.park()", "        java.util.concurrent.locks.LockSupport.park();" },
            { "Lock.lock()", "        new java.util.concurrent.locks.ReentrantLock().lock();" },
            { "put() on a queue of a generic type",
                "        final LinkedBlockingQueue<java.util.List<String>> lists = new LinkedBlockingQueue<>(1);\n"
                + "        try { lists.put(java.util.List.of()); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }" },
        };
        final List<String> pass = new ArrayList<>();
        for (final String[] b : broken)
            if (!test_review4.gate_fails(test_house_rules::the_shell_waits_on_latches_and_queues_with_a_timeout, "pilot_activity.java", IN_SHELL, b[1] + "\n" + IN_SHELL))
                pass.add(b[0]);
        assertEquals("waits without a timeout in wake_reporter() (the main thread) that pass the timed-waits gate", List.of(), pass);
    }

    @Test
    public void r5_g3_reference_equality_is_not_switched_off_for_a_whole_class() throws Exception {
        final File dir = new File(nmea_t.pilot_dir(), "app/src/main/java/com/clearevo/btgnss_pilot");
        final File[] fs = dir.listFiles((d, n) -> n.endsWith(".java"));
        assertTrue(fs != null && fs.length >= 6);
        final Pattern whole_class = Pattern.compile("@SuppressWarnings\\(\\s*\\{?\\s*\"ReferenceEquality\"[^)]*\\)\\s*(public\\s+|final\\s+|static\\s+|abstract\\s+)*class\\s+(\\w+)");
        final List<String> off = new ArrayList<>();
        for (final File f : fs) {
            final java.util.regex.Matcher m = whole_class.matcher(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            while (m.find())
                off.add(m.group(2));
        }
        assertEquals("classes where == on two Strings compiles clean (suppress it on the WebView identity helper or lines only)", List.of(), off);
    }
}
