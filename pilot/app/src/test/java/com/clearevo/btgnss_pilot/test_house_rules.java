// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
package com.clearevo.btgnss_pilot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;

/**
 * The house rules as a gate over the pilot's Java (owner 2026-12-19, CLAUDE.md "Code"): no synchronized method
 * (it locks the whole object, a static one the whole class); a synchronized block only on a private lock object
 * named *_lock; the logic classes are pure (no Android, no threads, no clock, no IO); Error Prone + NullAway run on
 * every compile with -Werror (build.gradle). Comments are left out before matching.
 */
public class test_house_rules {
    /** pure classes not named *_logic.java; every *_logic.java is pure too (found, not listed: R4) */
    static final String[] PURE = { "demo_10hz.java", "coalesce.java" };

    static List<String> logic() {
        final List<String> out = new ArrayList<>(List.of(PURE));
        for (final File f : sources())
            if (f.getName().endsWith("_logic.java"))
                out.add(f.getName());
        return out;
    }

    static File src_dir() {
        return new File(nmea_t.pilot_dir(), "app/src/main/java/com/clearevo/btgnss_pilot");
    }

    static String code(File f) throws Exception {
        final String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        // comments gone and string / char literals emptied: a text naming a word is no use of it (R6-J2)
        return s.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "")
                .replaceAll("\"(?:[^\"\\\\\\n]|\\\\.)*\"", "\"\"").replaceAll("'(?:[^'\\\\\\n]|\\\\.)*'", "' '");
    }

    static List<File> sources() {
        final List<File> out = new ArrayList<>();
        final File[] fs = src_dir().listFiles((d, n) -> n.endsWith(".java"));
        assertTrue("sources found", fs != null && fs.length >= 6);
        for (final File f : fs)
            out.add(f);
        return out;
    }

    @Test
    public void no_synchronized_method_anywhere() throws Exception {
        final Pattern m = Pattern.compile("\\bsynchronized\\b(?!\\s*\\()");
        for (final File f : sources()) {
            final Matcher x = m.matcher(code(f));
            assertTrue(f.getName() + ": a synchronized method or modifier - use atomics, a queue, or a block on a private *_lock", !x.find());
        }
    }

    @Test
    public void a_synchronized_block_locks_only_a_private_lock_object() throws Exception {
        final Pattern m = Pattern.compile("\\bsynchronized\\s*\\(\\s*([^)]+)\\)");
        for (final File f : sources()) {
            final Matcher x = m.matcher(code(f));
            while (x.find())
                assertTrue(f.getName() + ": synchronized (" + x.group(1) + ") - only a private lock object named *_lock",
                        x.group(1).trim().matches("([a-z_]+\\.)?[a-z_]+_lock"));
        }
    }

    @Test
    public void logic_classes_are_pure() throws Exception {
        // Android, threads (Thread, executors, timers), the clock (any), files, logs (R4-G1, R4-G2)
        // R5-G1: any clock read (now(), Clock, Calendar, Date; java.time date arithmetic like LocalDate.of is pure), any other thread (futures, pools, parallel streams),
        // any file or console IO
        // network and file IO by package, not by class name (R6-J1): java.io / java.net / java.nio, by import or full
        // name; java.nio.charset is text encoding, pure
        final Pattern bad = Pattern.compile("\\bjava\\.(io|net)\\.|\\bjava\\.nio\\.(?!charset\\.)|import android\\.|\\bnew Thread\\b|\\bThread\\.|Executor|\\bTimer\\b|"
                + "CompletableFuture|ForkJoin|parallelStream|\\.parallel\\(|"
                + "System\\.(currentTimeMillis|nanoTime|out|err|in)\\b|SystemClock|\\bClock\\b|"
                + "\\b(ZonedDateTime|LocalDateTime|LocalDate|LocalTime|OffsetDateTime)\\.now|\\.now\\(|Calendar|\\bDate\\b|"
                + "\\bFile\\b|File(In|Out)putStream|FileReader|FileWriter|RandomAccessFile|Files\\.|Paths\\.|\\bLog\\.");
        final List<String> names = logic();
        assertTrue("view_logic, blank_logic and report_logic are found", names.size() >= 5);
        int n = 0;
        for (final String name : names) {
            final Matcher x = bad.matcher(code(new File(src_dir(), name)));
            assertTrue(name + " touches " + (x.find() ? x.group() : "") + ": decisions stay pure, the shell acts on them", !x.reset().find());
            n++;
        }
        assertEquals(names.size(), n);
    }

    @Test
    public void the_shell_waits_on_latches_and_queues_with_a_timeout() throws Exception {
        for (final File f : sources()) { // every file, not only the activity (R4-G4)
            final String s = code(f);
            final String n = f.getName();
            assertTrue(n + ": CountDownLatch.await takes a timeout", !Pattern.compile("\\.await\\(\\)").matcher(s).find());
            assertTrue(n + ": a queue take / poll takes a timeout", !Pattern.compile("\\.take\\(\\)|\\.poll\\(\\)").matcher(s).find());
            // put() on a BlockingQueue blocks with no timeout when it is full: offer, with or without one (R4-G3);
            // the element type may itself be generic (R5-G2)
            final Matcher q = Pattern.compile("BlockingQueue<(?:[^<>]|<[^<>]*>)*>\\s+(\\w+)").matcher(s);
            while (q.find())
                assertTrue(n + ": " + q.group(1) + ".put(...) has no timeout: use offer", !Pattern.compile("\\b" + q.group(1) + "\\.put\\(").matcher(s).find());
            assertTrue(n + ": Thread.join takes a timeout (R4-G3)", !Pattern.compile("\\.join\\(\\)").matcher(s).find());
            // R5-G2: the other blocking primitives without a timeout
            assertTrue(n + ": Semaphore.acquire() has no timeout: tryAcquire(n, unit)", !Pattern.compile("\\.acquire(Uninterruptibly)?\\(\\)").matcher(s).find());
            // Future.get() without a timeout: on a future made in place, or a variable declared as one (R6-J3: an
            // AtomicLong.get() near a word "Task" is no wait)
            assertTrue(n + ": Future.get() has no timeout: get(n, unit)",
                    !Pattern.compile("new\\s+[\\w.]*(Future|FutureTask)\\w*\\s*<[^;]*?>\\s*\\((?:[^;()]|\\([^;()]*\\))*\\)\\s*\\.get\\(\\)").matcher(s).find());
            final Matcher fut = Pattern.compile("\\b\\w*Future\\w*\\s*<(?:[^<>]|<[^<>]*>)*>\\s+(\\w+)\\s*[=;]").matcher(s);
            while (fut.find())
                assertTrue(n + ": " + fut.group(1) + ".get() has no timeout", !Pattern.compile("\\b" + fut.group(1) + "\\.get\\(\\)").matcher(s).find());
            assertTrue(n + ": LockSupport.park without a deadline", !Pattern.compile("LockSupport\\.park\\(").matcher(s).find());
            assertTrue(n + ": Lock.lock() waits without a timeout: tryLock(n, unit)", !Pattern.compile("\\.lock(Interruptibly)?\\(\\)").matcher(s).find());
            // monitor wait / notify take no arguments; NotificationManager.notify(id, n) is no monitor (R6-J3)
            assertTrue(n + ": no wait()/notify() on monitors", !Pattern.compile("\\.(wait|notify|notifyAll)\\(\\s*\\)|\\.wait\\(\\s*\\d").matcher(s).find());
        }
    }

    @Test
    public void error_prone_and_nullaway_run_on_every_compile_with_werror() throws Exception {
        final String g = new String(Files.readAllBytes(new File(nmea_t.pilot_dir(), "app/build.gradle").toPath()), StandardCharsets.UTF_8);
        assertTrue(g.contains("id \"net.ltgt.errorprone\""));
        assertTrue(g.contains("error(\"NullAway\")"));
        assertTrue("ReferenceEquality (== on Strings, boxed numbers) stays on for the build; only the shell suppresses it (R4-G5)",
                !g.contains("disable(\"ReferenceEquality\")"));
        assertTrue(g.contains("\"-Werror\""));
        assertTrue("AGP 9 needs Error Prone on the annotation processor path, or it never runs",
                g.contains("annotationProcessor \"com.google.errorprone:error_prone_core"));
    }
}
