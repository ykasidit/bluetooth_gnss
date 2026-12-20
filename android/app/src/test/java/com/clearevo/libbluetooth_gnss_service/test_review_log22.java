package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/*
 * Trace review round L22 (Dec 2026, on 893a098). L21 changed no Java code. Read for this round:
 * every way a Java line reaches logcat or the Log page without Log.scrub - android.util.Log,
 * System.out / System.err, printStackTrace in both packages (only Log.java's own: the app's own
 * trace path, its length, a stack of a file error, and the already scrubbed line in _write);
 * Log._log / _write / repeat / always and the crash handler (all end in _write, which scrubs
 * before the Log page's observer, logcat and the file get the line); MainActivity's method
 * handler (it catches every Throwable, so Flutter's own "Failed to handle method call" logcat
 * line with the exception's text is never written); the service's, rfcomm / ntrip / tcp / usb
 * managers', trace_shell's and the two receivers' Log calls again for a value of the person's.
 *
 * No finding met the round's bar on the Java side.
 * l22_checked_*: pass - verified and pinned.
 */
public class test_review_log22 {

    File trace;
    PrintStream out0;
    ByteArrayOutputStream out;
    final List<String> seen = new ArrayList<>();

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l22", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = (d, level, tag, msg) -> {
            synchronized (seen) {
                seen.add(msg);
            }
        };
        Log.set_quiet(false);
        Log.repeat_clear();
        out0 = System.out;
        out = new ByteArrayOutputStream();
        System.setOut(new PrintStream(out, true, "UTF-8"));
    }

    @After
    public void close_trace() throws Exception {
        System.setOut(out0);
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
    }

    /** The lines with `mark` in the three places a line goes: {trace file, logcat stand-in, Log page observer}. */
    String[] sinks(String mark) throws Exception {
        Log.m_log_operations_fos.flush();
        System.out.flush();
        final StringBuilder file = new StringBuilder(), cat = new StringBuilder(), page = new StringBuilder();
        for (String l : new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8).split("\n")) {
            if (l.contains(mark))
                file.append(l.substring(l.indexOf(mark))).append('\n');
        }
        for (String l : out.toString("UTF-8").split("\n")) {
            if (l.contains(mark))
                cat.append(l.substring(l.indexOf(mark))).append('\n');
        }
        synchronized (seen) {
            for (String m : seen) {
                for (String l : m.split("\n")) {
                    if (l.contains(mark))
                        page.append(l.substring(l.indexOf(mark)).trim()).append('\n');
                }
            }
        }
        return new String[]{file.toString(), cat.toString(), page.toString()};
    }

    static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    static void java_files(File dir, List<File> into) {
        final File[] l = dir.listFiles();
        if (l == null)
            return;
        for (File f : l) {
            if (f.isDirectory())
                java_files(f, into);
            else if (f.getName().endsWith(".java"))
                into.add(f);
        }
    }

    // No Java line goes to logcat past the scrubber: outside Log.java no shipped source calls
    // android.util.Log, System.out / System.err or printStackTrace (comment lines aside), and
    // inside Log.java the direct calls carry only the app's own trace file (its path under the
    // app's own folder, its length), a stack of a failed file write, or - in _write - the line
    // after scrub(). A new direct call fails here until what it can carry was read.
    @Test
    public void l22_checked_only_log_java_writes_to_logcat_and_only_after_scrub_or_without_a_value() throws Exception {
        final List<File> files = new ArrayList<>();
        java_files(new File("src/main/java"), files);
        assertTrue("premise: the shipped sources are read: " + files.size(), files.size() >= 20);
        final TreeSet<String> direct = new TreeSet<>();
        final List<String> in_log = new ArrayList<>();
        for (File f : files) {
            for (String line : read(f).split("\n")) {
                final String l = line.trim();
                if (l.startsWith("//") || l.startsWith("*") || l.startsWith("/*"))
                    continue;
                final String code = l.contains("//") ? l.substring(0, l.indexOf("//")) : l;
                if (code.contains("android.util.Log.") || code.contains("System.out") || code.contains("System.err")
                        || code.contains("printStackTrace") || code.contains("import android.util.Log")) {
                    direct.add(f.getName());
                    if (f.getName().equals("Log.java"))
                        in_log.add(code.trim());
                }
            }
        }
        assertEquals("files that write to logcat themselves", "[Log.java]", direct.toString());
        for (String l : in_log) {
            final boolean known = l.contains("\"initTraceFile\"") || l.contains("\"clearTraceFile start\"") || l.contains("\"clearTraceFile done\"")
                    || l.contains("traceFile.length()") || l.contains("traceFile.getAbsolutePath()")
                    || l.contains("open tracefile failed") || l.contains("clearTracefileException") || l.contains("append_logfile failed")
                    || l.contains("logObserver.onLog exception") || l.equals("System.out.println(s);");
            assertTrue("a direct logcat line in Log.java that was not read for what it can carry: " + l, known);
        }
        final String src = read(new File("src/main/java/com/clearevo/libbluetooth_gnss_service/Log.java"));
        final int w = src.indexOf("static void _write(");
        final int scrub = src.indexOf("msg = scrub(msg);", w), observer = src.indexOf("logObserver.onLog(", w),
                print = src.indexOf("System.out.println(s);", w), file = src.indexOf("append_logfile(tag, s);", w);
        assertTrue("_write scrubs first, then the Log page, logcat and the file get the line",
                w > 0 && scrub > w && scrub < observer && observer < print && print < file);
        // MainActivity's handler: a throw inside it would be logged by Flutter's engine with the exception's text
        final String act = read(new File("src/main/java/com/clearevo/bluetooth_gnss/app_calls.java"));
        final int handler = act.indexOf("public void handle(final app_call call"), caught = act.indexOf("} catch (Throwable tr) {", handler),
                answered = act.indexOf("result.success(return_success_val);", handler);
        assertTrue("the method handler catches every Throwable before it answers", handler > 0 && caught > handler && answered > caught);
    }

    // "The trace, the Log page and logcat lines are one thing": every kind of write - a plain
    // line, a once-per-change line, a counted failure (first time and its count line), the crash
    // text - gives the Log page's observer, logcat and the file the same scrubbed text; a line on
    // a quiet thread reaches none of the three. The values are what a TCP receiver named by a host
    // name, a position link and a receiver's address look like in Android's own exception texts.
    @Test
    public void l22_checked_every_kind_of_write_gives_the_log_page_logcat_and_the_file_the_same_scrubbed_line() throws Exception {
        final String fail = "l22mark java.net.ConnectException: failed to connect to gps-bridge.lan/192.168.8.1 (port 2947) "
                + "from /192.168.8.105 (port 41234) after 10000ms: isConnected failed: EHOSTUNREACH (No route to host)";
        Log.d("btgnss", fail);
        Log.always("btgnss", "l22mark position: valid fix sent, last Location[gps 48.208200,16.373800 hAcc=3.0 et=+1d2h3m4s alt=171.0 {Bundle[mParcelledData.dataSize=96]}]");
        final Exception e = new java.net.UnknownHostException("Unable to resolve host \"gps-bridge.lan\": No address associated with hostname");
        final String key = "link: " + bluetooth_gnss_service.fail_key(e);
        for (int i = 0; i < 10; i++)
            Log.repeat("btgnss", key, "l22mark start_connecting_thread exception: " + Log.short_stack(e, 2));
        Log._write("E", "app", "l22mark " + app_trace.crash_text("rfcomm 00:11:22:AA:BB:CC",
                new IllegalStateException("share https://www.google.com/maps/search/?api=1&query=48.2082,16.3738 lat=48.2082 lon: 16.3738")));
        final Thread quiet = new Thread(() -> {
            Log.set_quiet(true);
            Log.d("btgnss", "l22quiet a retry's step");
        });
        quiet.start();
        quiet.join(5000);
        assertFalse("premise: the quiet thread ended", quiet.isAlive());

        final String[] s = sinks("l22mark");
        assertEquals("the file and logcat differ", s[0], s[1]);
        assertEquals("the file and the Log page differ", s[0], s[2]);
        final String all = s[0];
        for (String bad : new String[]{"gps-bridge", "192.168", "48.2082", "16.3738", "48.208200", "00:11:22:AA", "google.com", "171.0"})
            assertFalse(bad + " left in:\n" + all, all.contains(bad));
        // what a developer needs stays
        assertTrue(all, all.contains("failed to connect to (host) (port 2947)"));
        assertTrue(all, all.contains("EHOSTUNREACH (No route to host)"));
        assertTrue(all, all.contains("position: valid fix sent, last Location[..]"));
        assertTrue(all, all.contains("UnknownHostException: Unable to resolve host (host)"));
        assertTrue(all, all.contains("CRASH: uncaught exception in thread \"rfcomm ..:BB:CC\": java.lang.IllegalStateException"));
        assertFalse("the key of a counted failure names the host: " + key, key.contains("gps-bridge"));
        // (the count line is scrubbed once more: the ":" after "(host)" goes with the second pass)
        final String again = "again (10 times): link: UnknownHostException: Unable to resolve host (host)";
        int full = 0, counted = 0;
        for (String l : new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8).split("\n")) {
            if (l.contains("l22mark start_connecting_thread exception"))
                full++;
            if (l.contains(again))
                counted++;
        }
        assertEquals("the failure in full once", 1, full);
        assertEquals("then its count at the 10th time", 1, counted);
        for (String q : sinks("l22quiet"))
            assertEquals("a quiet thread's line reached a sink", "", q);
    }
}
