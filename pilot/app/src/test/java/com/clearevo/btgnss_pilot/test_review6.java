// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
package com.clearevo.btgnss_pilot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/**
 * Review round 6 (code as of f682c1d): the gates of test_house_rules, both ways, as test_review4 / test_review5 (a copy
 * of the sources with one member added). Each test fails on the code as reviewed, the premise apart.
 *
 * R6-J1 (cannot fail) logic_classes_are_pure, "no IO": files are looked for by a list of class names and the network
 * not at all. A socket, a URL stream, an HTTP connection, a PrintWriter on a file name and a FileChannel all pass.
 * R6-J2 (too broad) the same gate reads string literals and takes "Date" / "File" / "Timer" / "Calendar" in a text
 * for the class: a logic class that only NAMES one in a sentence or a JSON key is refused.
 * R6-J3 (too broad) the_shell_waits_on_latches_and_queues_with_a_timeout: "no wait()/notify() on monitors" matches
 * any .notify( call, so NotificationManager.notify(id, n) - how Android posts a notification - is refused; and
 * "Future.get() has no timeout" matches any .get() later in a statement that names a Future or a ...Task, so an
 * AtomicLong.get() inside a FutureTask's lambda, or passed to a method named ...Task, is refused.
 */
public class test_review6 {
    static final String IN_LOGIC = test_review4.IN_LOGIC;
    static final String IN_SHELL = test_review4.IN_SHELL;

    static boolean purity_fails(String member) throws Exception {
        return test_review4.gate_fails(test_house_rules::logic_classes_are_pure, "coalesce.java", IN_LOGIC, "    " + member + "\n" + IN_LOGIC);
    }

    static boolean waits_fails(String line) throws Exception {
        return test_review4.gate_fails(test_house_rules::the_shell_waits_on_latches_and_queues_with_a_timeout, "pilot_activity.java", IN_SHELL,
                "        " + line + "\n" + IN_SHELL);
    }

    @Test
    public void r6_premise_the_gates_pass_untouched_and_catch_a_file_and_a_monitor_wait() throws Exception {
        assertTrue(!test_review4.gate_fails(test_house_rules::logic_classes_are_pure, null, "", ""));
        assertTrue(!test_review4.gate_fails(test_house_rules::the_shell_waits_on_latches_and_queues_with_a_timeout, null, "", ""));
        assertTrue(purity_fails("public static boolean there(String p) { return new java.io.File(p).exists(); }"));
        assertTrue(waits_fails("try { ui.wait(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }"));
        assertTrue(waits_fails("ui.notifyAll();"));
        // java.time date arithmetic is let through on purpose (the gate's own comment)
        assertTrue(!purity_fails("public static Object day() { return java.time.LocalDate.of(2026, 12, 19); }"));
    }

    @Test
    public void r6_j1_a_logic_class_that_does_network_or_file_io_fails_the_gate_whichever_api() throws Exception {
        final String[][] broken = {
            { "java.net.Socket", "public static void dial(String h) throws java.io.IOException { new java.net.Socket(h, 80).close(); }" },
            { "URL.openStream()", "public static int rd(String u) throws java.io.IOException { try (java.io.InputStream i = new java.net.URL(u).openStream()) { return i.read(); } }" },
            { "HttpURLConnection", "public static int code(java.net.HttpURLConnection c) throws java.io.IOException { return c.getResponseCode(); }" },
            { "PrintWriter(file name)", "public static void wr(String p) throws java.io.IOException { try (java.io.PrintWriter w = new java.io.PrintWriter(p)) { w.print(1); } }" },
            { "FileChannel.open", "public static long len(String p) throws java.io.IOException { try (java.nio.channels.FileChannel c = java.nio.channels.FileChannel.open(java.nio.file.Path.of(p))) { return c.size(); } }" },
        };
        final List<String> pass = new ArrayList<>();
        for (final String[] b : broken)
            if (!purity_fails(b[1]))
                pass.add(b[0]);
        assertEquals("IO in coalesce.java that passes logic_classes_are_pure (its comment: no IO)", List.of(), pass);
    }

    @Test
    public void r6_j2_a_logic_class_that_only_names_a_listed_word_in_a_text_passes_the_gate() throws Exception {
        final String[][] fine = {
            { "\"Date used\"", "static final String LABEL = \"Date used\";" },
            { "\"File\" as a JSON key", "static final String KEY = \"File\";" },
            { "\"Timer\"", "static final String NAME = \"Timer\";" },
            { "\"Calendar week\"", "static final String UNIT = \"Calendar week\";" },
        };
        final List<String> refused = new ArrayList<>();
        for (final String[] b : fine)
            if (purity_fails(b[1]))
                refused.add(b[0]);
        assertEquals("texts in coalesce.java (no clock, file or thread is touched) that fail logic_classes_are_pure", List.of(), refused);
    }

    @Test
    public void r6_j3_a_notification_and_an_atomic_get_in_the_shell_are_not_taken_for_untimed_waits() throws Exception {
        final String[][] fine = {
            { "NotificationManager.notify(id, n)", "getSystemService(android.app.NotificationManager.class).notify(1, new android.app.Notification());" },
            { "AtomicLong.get() in a FutureTask's lambda", "ui.post(new java.util.concurrent.FutureTask<Boolean>(() -> REP.sent.get() > 0));" },
            { "AtomicLong.get() passed to a method named ...Task", "postTask(REP.sent.get());" },
        };
        final List<String> refused = new ArrayList<>();
        for (final String[] b : fine)
            if (waits_fails(b[1]))
                refused.add(b[0]);
        assertEquals("lines in wake_reporter() that wait for nothing and fail the timed-waits gate", List.of(), refused);
    }
}
