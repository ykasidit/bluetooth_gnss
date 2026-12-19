// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
package com.clearevo.btgnss_pilot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/**
 * Review round 8 (code as of 973e405): the gates of test_house_rules (tokenizer + allow-list), both ways, as
 * test_review4 .. 7 (a copy of the sources with an import, a member or a line added). Each test fails on the code as
 * reviewed, the premise apart. Only plain Java a reviewer would not stop at is listed (no unicode escapes, no names
 * split over lines, no reflection).
 *
 * R8-J1 (cannot fail) logic_classes_are_pure: "every import and every fully qualified name must start with one of
 * these". The pattern finds a name only when it ends in a Capitalised class and starts with one of nine roots, so an
 * on-demand import (`import java.io.*;`, `import android.os.*;` - what an IDE writes after a few imports of one
 * package) is no name at all, and the classes it brings are then used by their simple names; a library whose root is
 * not listed (okhttp3, okio, timber, io.*, kotlinx) is not seen either.
 * R8-J2 (cannot fail) the same gate: a class of the pilot's own package needs no import. A logic class that reads the
 * shell (pilot_activity: the Activity, its queues, its WebView) passes - the JS gate refuses the same thing ("a logic
 * module imports only logic modules").
 * R8-J3 (too broad) the allow-list refuses plain in-memory classes of java.util that pure decoding uses:
 * java.util.Collection (the list holds Collections, List, Set, Map), Base64, StringJoiner, java.util.zip.CRC32.
 * R8-J4 (cannot fail) the timed-waits gate is still a list of spellings: an untimed put() is found only on a variable
 * DECLARED with a type that ends in BlockingQueue<..> (not `var`, not a BlockingDeque), an untimed Future.get() only
 * on a declared Future variable (not on the call that returns it), and takeFirst() / Process.waitFor() not at all.
 */
public class test_review8 {
    static final String IN_LOGIC = test_review4.IN_LOGIC;
    static final String IN_SHELL = test_review4.IN_SHELL;
    static final String PKG = "package com.clearevo.btgnss_pilot;\n";
    static final String INTR = " catch (InterruptedException e) { Thread.currentThread().interrupt(); }";

    static String src(String name) throws Exception {
        return new String(Files.readAllBytes(new File(test_house_rules.src_dir(), name).toPath()), StandardCharsets.UTF_8);
    }

    /** coalesce.java with `imports` after its package line and `member` in the class. */
    static boolean purity_fails(String imports, String member) throws Exception {
        final String s = src("coalesce.java");
        assertTrue(s.contains(PKG) && s.contains(IN_LOGIC));
        final String to = s.replace(PKG, PKG + imports).replace(IN_LOGIC, "    " + member + "\n" + IN_LOGIC);
        return test_review4.gate_fails(test_house_rules::logic_classes_are_pure, "coalesce.java", s, to);
    }

    static boolean waits_fails(String line) throws Exception {
        return test_review4.gate_fails(test_house_rules::the_shell_waits_on_latches_and_queues_with_a_timeout, "pilot_activity.java", IN_SHELL,
                "        " + line + "\n" + IN_SHELL);
    }

    @Test
    public void r8_premise_the_gates_pass_untouched_and_catch_the_same_things_spelled_in_full() throws Exception {
        assertTrue(!test_review4.gate_fails(test_house_rules::logic_classes_are_pure, null, "", ""));
        assertTrue(!test_review4.gate_fails(test_house_rules::the_shell_waits_on_latches_and_queues_with_a_timeout, null, "", ""));
        assertTrue(purity_fails("import java.io.File;\n", "public static long size(String p) { return new File(p).length(); }"));
        assertTrue(purity_fails("import android.os.SystemClock;\n", "public static long up() { return SystemClock.uptimeMillis(); }"));
        assertTrue(purity_fails("", "public static long up() { return android.os.SystemClock.uptimeMillis(); }"));
        assertTrue(!purity_fails("import java.util.List;\n", "public static int count(List<String> c) { return c.size(); }"));
        assertTrue(waits_fails("try { report_kick.put(Boolean.TRUE); }" + INTR));
        assertTrue(waits_fails("final java.util.concurrent.Future<Integer> f = pool.submit(job); total += f.get();"));
    }

    @Test
    public void r8_j1_an_on_demand_import_or_a_library_of_another_root_in_a_logic_class_fails_the_gate() throws Exception {
        final String[][] broken = {
            { "import java.io.*; new File(p).length()", "import java.io.*;\n", "public static long size(String p) { return new File(p).length(); }" },
            { "import android.os.*; SystemClock.uptimeMillis()", "import android.os.*;\n", "public static long up() { return SystemClock.uptimeMillis(); }" },
            { "import android.util.*; Log.i(..)", "import android.util.*;\n", "public static void say(String s) { Log.i(\"pilot\", s); }" },
            { "import java.util.concurrent.*; TimeUnit.SECONDS.sleep(1)", "import java.util.concurrent.*;\n",
                "public static void nap() throws InterruptedException { TimeUnit.SECONDS.sleep(1); }" },
            { "import okhttp3.OkHttpClient (a root the pattern does not know)", "import okhttp3.OkHttpClient;\n", "static final OkHttpClient HTTP = new OkHttpClient();" },
        };
        final List<String> pass = new ArrayList<>();
        for (final String[] b : broken)
            if (!purity_fails(b[1], b[2]))
                pass.add(b[0]);
        assertEquals("files, the Android clock and log, a sleep and a network client in coalesce.java that pass logic_classes_are_pure", List.of(), pass);
    }

    @Test
    public void r8_j2_a_logic_class_that_uses_the_shell_of_its_own_package_fails_the_gate() throws Exception {
        final String[][] broken = {
            { "reads a static of the Activity", "public static String tag() { return pilot_activity.TAG; }" },
            { "takes the Activity and uses its queue", "public static void kick(pilot_activity a) { a.report_kick.offer(Boolean.TRUE); }" },
        };
        final List<String> pass = new ArrayList<>();
        for (final String[] b : broken)
            if (!purity_fails("", b[1]))
                pass.add(b[0]);
        assertEquals("members of coalesce.java that reach the shell (pilot_activity) and pass logic_classes_are_pure", List.of(), pass);
    }

    @Test
    public void r8_j3_a_logic_class_that_uses_plain_in_memory_classes_of_java_util_passes_the_gate() throws Exception {
        final String[][] fine = {
            { "java.util.Collection", "import java.util.Collection;\n", "public static int count(Collection<String> c) { return c.size(); }" },
            { "java.util.Base64", "", "public static byte[] b64(String s) { return java.util.Base64.getDecoder().decode(s); }" },
            { "java.util.StringJoiner", "", "public static String both(String a, String b) { return new java.util.StringJoiner(\",\").add(a).add(b).toString(); }" },
            { "java.util.zip.CRC32", "", "public static long crc(byte[] b) { final java.util.zip.CRC32 c = new java.util.zip.CRC32(); c.update(b); return c.getValue(); }" },
        };
        final List<String> refused = new ArrayList<>();
        for (final String[] b : fine)
            if (purity_fails(b[1], b[2]))
                refused.add(b[0]);
        assertEquals("pure members of coalesce.java (values in memory, nothing opened) that fail logic_classes_are_pure", List.of(), refused);
    }

    @Test
    public void r8_j4_an_untimed_wait_spelled_another_way_fails_the_gate() throws Exception {
        final String[][] broken = {
            { "Future.get() on the call that returns the future", "try { total += pool.submit(job).get(); } catch (Exception e) { Log.w(TAG, e); }" },
            { "put() on a queue declared with var", "final var q = new LinkedBlockingQueue<Boolean>(1); try { q.put(Boolean.TRUE); }" + INTR },
            { "put() on a BlockingDeque", "final java.util.concurrent.BlockingDeque<Boolean> d = new java.util.concurrent.LinkedBlockingDeque<>(1); try { d.put(Boolean.TRUE); }" + INTR },
            { "takeFirst() on a BlockingDeque", "final java.util.concurrent.BlockingDeque<Boolean> d = new java.util.concurrent.LinkedBlockingDeque<>(1); try { d.takeFirst(); }" + INTR },
            { "Process.waitFor()", "try { new ProcessBuilder(\"logcat\", \"-c\").start().waitFor(); } catch (Exception e) { Log.w(TAG, e); }" },
        };
        final List<String> pass = new ArrayList<>();
        for (final String[] b : broken)
            if (!waits_fails(b[1]))
                pass.add(b[0]);
        assertEquals("untimed waits in wake_reporter() that pass the timed-waits gate", List.of(), pass);
    }
}
