// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
package com.clearevo.btgnss_pilot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/**
 * Review round 7 (code as of 52a8665): the gates of test_house_rules, both ways, as test_review4 / 5 / 6 (a copy of the
 * sources with one member or line added). Each test fails on the code as reviewed, the premise apart.
 *
 * R7-J1 (cannot fail) code() takes comments out BEFORE it empties string literals: a string that holds a comment
 * opener - the MIME wildcard of every Android share / pick intent, "* / *" without the blanks, or "image / *" - opens a
 * "comment" that runs to the end of the next doc comment, and everything between is invisible to every gate.
 * R7-J2 (cannot fail, a regression of 52a8665) the timed-waits gate: Future.get() is now found only on a variable
 * declared `Future<..> name =` or `;`. A Future that is a loop variable or a parameter (how a list of futures is
 * read) was refused before 52a8665 and passes now; a monitor wait with a named timeout (`x_lock.wait(ms)`) was
 * refused by "no wait()/notify() on monitors" until then.
 * R7-J3 (too broad) logic_classes_are_pure refuses the packages java.io / java.net / java.nio whole: the in-memory
 * classes there are how pure Java decodes and builds bytes and text (ByteBuffer, ByteOrder, ByteArrayOutputStream,
 * URLDecoder, URI) - no file, socket or device is touched.
 * R7-J4 (cannot fail) the same gate, "no IO, no threads": IO and blocking that live outside those three packages
 * pass (a process, a socket made by javax.net, java.util.logging, a sleep by TimeUnit).
 */
public class test_review7 {
    static final String IN_LOGIC = test_review4.IN_LOGIC;
    static final String IN_SHELL = test_review4.IN_SHELL;
    static final String MIME = "*" + "/" + "*";

    static boolean purity_fails(String member) throws Exception {
        return test_review4.gate_fails(test_house_rules::logic_classes_are_pure, "coalesce.java", IN_LOGIC, "    " + member + "\n" + IN_LOGIC);
    }

    static boolean waits_fails(String line) throws Exception {
        return test_review4.gate_fails(test_house_rules::the_shell_waits_on_latches_and_queues_with_a_timeout, "pilot_activity.java", IN_SHELL,
                "        " + line + "\n" + IN_SHELL);
    }

    static final String CLOCK = "public static long now() { return System.currentTimeMillis(); }";
    static final String MONITOR = "try { ui.wait(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }";

    @Test
    public void r7_premise_the_gates_pass_untouched_and_catch_a_clock_and_a_monitor_wait() throws Exception {
        assertTrue(!test_review4.gate_fails(test_house_rules::logic_classes_are_pure, null, "", ""));
        assertTrue(!test_review4.gate_fails(test_house_rules::the_shell_waits_on_latches_and_queues_with_a_timeout, null, "", ""));
        assertTrue(purity_fails(CLOCK + "\n    /** The count of drops. */"));
        assertTrue(waits_fails(MONITOR));
        assertTrue(waits_fails("final java.util.concurrent.Future<Integer> f = pool.submit(job); total += f.get();"));
        // the string alone breaks no rule
        assertTrue(!purity_fails("static final String ANY = \"" + MIME + "\";\n    /** The count of drops. */"));
        assertTrue(!waits_fails("share.setType(\"" + MIME + "\");"));
    }

    @Test
    public void r7_j1_a_string_that_holds_a_comment_opener_does_not_hide_the_code_after_it() throws Exception {
        final List<String> pass = new ArrayList<>();
        if (!purity_fails("static final String ANY = \"" + MIME + "\";\n    " + CLOCK + "\n    /** The count of drops. */"))
            pass.add("a clock read in coalesce.java after a string holding " + MIME);
        if (!waits_fails("share.setType(\"" + MIME + "\");\n        " + MONITOR))
            pass.add("a monitor wait() in pilot_activity.java after setType(\"" + MIME + "\")");
        if (!waits_fails("pick.setType(\"image/*\");\n        " + MONITOR))
            pass.add("a monitor wait() in pilot_activity.java after setType(\"image/*\")");
        assertEquals("rule breaks the gates no longer see", List.of(), pass);
    }

    @Test
    public void r7_j2_an_untimed_future_get_on_a_loop_variable_or_parameter_and_a_monitor_wait_with_a_named_timeout_fail_the_gate() throws Exception {
        final String[][] broken = {
            { "Future.get() on a loop variable", "for (final java.util.concurrent.Future<Integer> f : results) total += f.get();" },
            { "Future.get() on a lambda parameter", "final java.util.function.ToIntFunction<java.util.concurrent.Future<Integer>> rd = (java.util.concurrent.Future<Integer> f) -> f.get();" },
            { "monitor wait with a named timeout", "try { ui_lock.wait(WAIT_MS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }" },
        };
        final List<String> pass = new ArrayList<>();
        for (final String[] b : broken)
            if (!waits_fails(b[1]))
                pass.add(b[0]);
        assertEquals("lines in wake_reporter() that pass the timed-waits gate (52a8665 narrowed both patterns)", List.of(), pass);
    }

    @Test
    public void r7_j3_a_logic_class_that_uses_the_in_memory_classes_of_java_io_net_nio_passes_the_gate() throws Exception {
        final String[][] fine = {
            { "java.nio.ByteBuffer / ByteOrder", "public static int u32le(byte[] b, int at) { return java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(at); }" },
            { "java.io.ByteArrayOutputStream", "public static byte[] two(byte a, byte b) { final java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); o.write(a); o.write(b); return o.toByteArray(); }" },
            { "java.net.URLDecoder", "public static String plain(String s) { return java.net.URLDecoder.decode(s, java.nio.charset.StandardCharsets.UTF_8); }" },
            { "java.net.URI (parsing a text)", "public static String host(String u) { return java.net.URI.create(u).getHost(); }" },
        };
        final List<String> refused = new ArrayList<>();
        for (final String[] b : fine)
            if (purity_fails(b[1]))
                refused.add(b[0]);
        assertEquals("pure members of coalesce.java (bytes and text in memory, nothing opened) that fail logic_classes_are_pure", List.of(), refused);
    }

    @Test
    public void r7_j4_a_logic_class_that_does_io_or_blocks_outside_java_io_net_nio_fails_the_gate() throws Exception {
        final String[][] broken = {
            { "Runtime.exec (a process)", "public static void run(String c) throws Exception { Runtime.getRuntime().exec(new String[] { c }); }" },
            { "javax.net socket", "public static void dial(String h) throws Exception { javax.net.SocketFactory.getDefault().createSocket(h, 80).close(); }" },
            { "java.util.logging", "public static void say(String s) { java.util.logging.Logger.getGlobal().info(s); }" },
            { "TimeUnit.sleep", "public static void nap() throws InterruptedException { java.util.concurrent.TimeUnit.SECONDS.sleep(1); }" },
        };
        final List<String> pass = new ArrayList<>();
        for (final String[] b : broken)
            if (!purity_fails(b[1]))
                pass.add(b[0]);
        assertEquals("IO / blocking in coalesce.java that passes logic_classes_are_pure", List.of(), pass);
    }
}
