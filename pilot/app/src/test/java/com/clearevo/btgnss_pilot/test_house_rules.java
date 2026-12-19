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

    /**
     * The source with comments removed and string / char / text-block literals emptied, in ONE pass (review R7-J1:
     * removing comments first let a string holding a comment opener hide the code after it; R6-J2: a text naming a
     * word is no use of it).
     */
    static String code(File f) throws Exception {
        return code_of(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
    }

    static String code_of(String s) {
        final StringBuilder o = new StringBuilder(s.length());
        int i = 0;
        final int n = s.length();
        while (i < n) {
            final char c = s.charAt(i);
            if (c == '/' && i + 1 < n && s.charAt(i + 1) == '/') {
                while (i < n && s.charAt(i) != '\n')
                    i++;
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                final int end = s.indexOf("*/", i + 2);
                for (int k = i; k < (end < 0 ? n : end + 2); k++)
                    if (s.charAt(k) == '\n')
                        o.append('\n'); // keep line numbers
                i = end < 0 ? n : end + 2;
            } else if (s.startsWith("\"\"\"", i)) {
                final int end = s.indexOf("\"\"\"", i + 3);
                o.append("\"\"");
                i = end < 0 ? n : end + 3;
            } else if (c == '"' || c == '\'') {
                o.append(c).append(c);
                i++;
                while (i < n && s.charAt(i) != c && s.charAt(i) != '\n')
                    i += s.charAt(i) == '\\' ? 2 : 1;
                i++;
            } else {
                o.append(c);
                i++;
            }
        }
        return o.toString();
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

    /**
     * What a logic class may name by package (review R7-J4: a deny-list leaves residue every round; this is an
     * ALLOW-list). Every import and every fully qualified name in code must start with one of these; anything else
     * (android, javax, java.util.concurrent outside atomic, java.util.logging, files, sockets...) fails.
     */
    static final String[] LOGIC_MAY_NAME = {
        "java.util.concurrent.atomic.", "java.util.function.", "java.util.regex.", "java.util.stream.",
        "java.util.List", "java.util.ArrayList", "java.util.Arrays", "java.util.Collections", "java.util.Map",
        "java.util.HashMap", "java.util.LinkedHashMap", "java.util.TreeMap", "java.util.Set", "java.util.HashSet",
        "java.util.TreeSet", "java.util.Locale", "java.util.Objects", "java.util.Iterator", "java.util.Comparator",
        "java.util.Optional", "java.util.Deque", "java.util.ArrayDeque", "java.util.BitSet",
        "java.time.", "java.math.", "java.text.", "java.nio.charset.", "java.nio.ByteBuffer", "java.nio.ByteOrder",
        "java.io.ByteArrayInputStream", "java.io.ByteArrayOutputStream", "java.io.UncheckedIOException", "java.io.IOException",
        "java.net.URI", "java.net.URLDecoder", "java.net.URLEncoder", "org.json.", "org.jspecify.",
        // plain in-memory classes (R8-J3)
        "java.util.Collection", "java.util.Base64", "java.util.StringJoiner", "java.util.zip.CRC32", "java.util.zip.Adler32",
        "java.util.zip.Checksum", "java.util.Random", "java.util.NoSuchElementException",
    };

    /** The shell classes of this package: a logic class needs no import to reach them, so they are refused by name (R8-J2). */
    static List<String> shell_classes() {
        final List<String> out = new ArrayList<>();
        final List<String> pure = logic();
        for (final File f : sources()) {
            final String n = f.getName().replace(".java", "");
            if (!pure.contains(f.getName()))
                out.add(n);
        }
        return out;
    }

    @Test
    public void logic_classes_are_pure() throws Exception {
        final Pattern qualified = Pattern.compile("\\b(?:java|javax|android|androidx|org|com|dalvik|sun|kotlin)\\.(?:[a-z_]\\w*\\.)*[A-Z]\\w*");
        // java.lang needs no import: the dangerous parts of it by name; plus clock reads and parallel streams
        final Pattern lang = Pattern.compile("\\b(Thread|ThreadLocal|Runtime|ProcessBuilder|ClassLoader)\\b|\\bClass\\.forName|"
                + "\\bSystem\\.(?!arraycopy\\b|identityHashCode\\b|lineSeparator\\b)\\w+|\\.now\\(|\\bClock\\b|parallelStream|\\.parallel\\(");
        final List<String> names = logic();
        assertTrue("view_logic, blank_logic and report_logic are found", names.size() >= 5);
        final List<String> shells = shell_classes();
        assertTrue("the shell is found", shells.contains("pilot_activity"));
        final Pattern imp = Pattern.compile("(?m)^\\s*import\\s+(static\\s+)?([\\w.]+(\\.\\*)?)\\s*;");
        for (final String name : names) {
            final String c = code(new File(src_dir(), name));
            // every import, read as an import: on-demand (.*) ones too, and any root (R8-J1)
            final Matcher im = imp.matcher(c);
            while (im.find()) {
                final String what = im.group(2).endsWith(".*") ? im.group(2).substring(0, im.group(2).length() - 1) : im.group(2);
                boolean ok = false;
                for (final String a : LOGIC_MAY_NAME)
                    ok |= im.group(3) != null ? what.equals(a) : what.startsWith(a);
                assertTrue(name + " imports " + im.group(2) + ": not on the allow-list of a logic class (an on-demand import only of an allowed package)", ok);
            }
            for (final String sh : shells)
                assertTrue(name + " uses the shell class " + sh + " of its own package", !Pattern.compile("\\b" + sh + "\\b").matcher(c).find());
            final Matcher q = qualified.matcher(c);
            while (q.find()) {
                boolean ok = false;
                for (final String a : LOGIC_MAY_NAME)
                    ok |= q.group().startsWith(a);
                assertTrue(name + " names " + q.group() + ": not on the allow-list of a logic class (decisions stay pure)", ok);
            }
            final Matcher x = lang.matcher(c);
            assertTrue(name + " uses " + (x.find() ? x.group() : "") + ": threads, processes, the clock or the console", !x.reset().find());
        }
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
            // declared by type, or by var from a new BlockingQueue / BlockingDeque (R8-J4)
            final Matcher q = Pattern.compile("Blocking(?:Queue|Deque)<(?:[^<>]|<[^<>]*>)*>\\s+(\\w+)|\\bvar\\s+(\\w+)\\s*=\\s*new\\s+[\\w.]*Blocking\\w*").matcher(s);
            while (q.find()) {
                final String v = q.group(1) != null ? q.group(1) : q.group(2);
                assertTrue(n + ": " + v + ".put / putFirst / putLast / takeFirst / takeLast has no timeout: offer / poll(n, unit)",
                        !Pattern.compile("\\b" + v + "\\.(put|putFirst|putLast|takeFirst|takeLast)\\(").matcher(s).find());
            }
            assertTrue(n + ": Process.waitFor() has no timeout (R8-J4)", !Pattern.compile("\\.waitFor\\(\\s*\\)").matcher(s).find());
            assertTrue(n + ": get() on the result of a call (a submitted future) has no timeout (R8-J4)",
                    !Pattern.compile("\\)\\s*\\.get\\(\\s*\\)").matcher(s).find());
            assertTrue(n + ": Thread.join takes a timeout (R4-G3)", !Pattern.compile("\\.join\\(\\)").matcher(s).find());
            // R5-G2: the other blocking primitives without a timeout
            assertTrue(n + ": Semaphore.acquire() has no timeout: tryAcquire(n, unit)", !Pattern.compile("\\.acquire(Uninterruptibly)?\\(\\)").matcher(s).find());
            // Future.get() without a timeout: on a future made in place, or a variable declared as one (R6-J3: an
            // AtomicLong.get() near a word "Task" is no wait)
            assertTrue(n + ": Future.get() has no timeout: get(n, unit)",
                    !Pattern.compile("new\\s+[\\w.]*(Future|FutureTask)\\w*\\s*<[^;]*?>\\s*\\((?:[^;()]|\\([^;()]*\\))*\\)\\s*\\.get\\(\\)").matcher(s).find());
            // declared as a field, local, loop variable or parameter (R7-J2)
            final Matcher fut = Pattern.compile("\\b\\w*Future\\w*\\s*<(?:[^<>]|<[^<>]*>)*>\\s+(\\w+)\\s*[=;:,)]").matcher(s);
            while (fut.find())
                assertTrue(n + ": " + fut.group(1) + ".get() has no timeout", !Pattern.compile("\\b" + fut.group(1) + "\\.get\\(\\)").matcher(s).find());
            assertTrue(n + ": LockSupport.park without a deadline", !Pattern.compile("LockSupport\\.park\\(").matcher(s).find());
            assertTrue(n + ": Lock.lock() waits without a timeout: tryLock(n, unit)", !Pattern.compile("\\.lock(Interruptibly)?\\(\\)").matcher(s).find());
            // monitor wait / notify take no arguments; NotificationManager.notify(id, n) is no monitor (R6-J3)
            // monitors: no wait() of any kind (R7-J2: wait(WAIT_MS) too), no notify() / notifyAll();
            // NotificationManager.notify(id, n) takes arguments and is no monitor (R6-J3)
            assertTrue(n + ": no wait()/notify() on monitors", !Pattern.compile("\\.wait\\(|\\.(notify|notifyAll)\\(\\s*\\)").matcher(s).find());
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
