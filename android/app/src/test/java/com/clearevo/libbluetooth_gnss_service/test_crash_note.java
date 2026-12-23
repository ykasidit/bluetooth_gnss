package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

// The crash the next start asks about (owner, 2026-12-23): from our handler or Android's exit record, once.
public class test_crash_note {
    @Rule
    public final TemporaryFolder dir = new TemporaryFolder();

    static app_trace.exit_info exit(int reason, long ts) {
        return new app_trace.exit_info(reason, ts, 100, 0, null);
    }

    @Test
    public void only_a_new_crash_or_freeze_of_the_last_week_counts() {
        final long now = 1_766_480_000_000L, day = 24L * 3600 * 1000;
        for (int r = 0; r <= 16; r++)
            assertEquals("reason " + r + " " + app_trace.reason_name(r), r >= 4 && r <= 6, app_trace.crash_exit(List.of(exit(r, now - 1000)), 0, now) != null);
        assertNull("told already", app_trace.crash_exit(List.of(exit(4, now - 1000)), now - 1000, now));
        assertNull("too old", app_trace.crash_exit(List.of(exit(4, now - 7 * day)), 0, now));
        assertNull(app_trace.crash_exit(null, 0, now));
        final app_trace.exit_info e = app_trace.crash_exit(List.of(exit(6, now - 5000), exit(4, now - 9000), exit(10, now - 100)), 0, now);
        assertNotNull(e);
        assertEquals("the newest", 6, e.reason);
    }

    @Test
    public void the_note_is_read_back_and_a_torn_one_is_not() {
        final long now = 1_766_480_000_000L;
        assertArrayEquals(new long[]{now - 5, 1}, app_trace.crash_of(app_trace.crash_note(now - 5, true), now));
        assertArrayEquals(new long[]{now - 5, 0}, app_trace.crash_of("ms=" + (now - 5) + "\nfro", now));
        for (String bad : new String[]{null, "", "ms=", "ms=x\nfroze=1", "froze=1", app_trace.crash_note(now - 8L * 24 * 3600 * 1000, false)})
            assertNull(bad, app_trace.crash_of(bad, now));
    }

    @Test
    public void a_crash_is_asked_about_once() throws Exception {
        final File was = trace_shell.m_note;
        try {
            trace_shell.m_note = new File(dir.getRoot(), "crash_note.txt");
            assertNull(trace_shell.crash_last());
            final long now = System.currentTimeMillis();
            trace_shell.crash_noted(now, false);
            assertArrayEquals(new long[]{now, 0}, trace_shell.crash_last());
            trace_shell.crash_told();
            assertNull(trace_shell.crash_last());
            trace_shell.crash_told(); // nothing there: no throw
            trace_shell.m_note = null;
            trace_shell.crash_noted(now, false);
            assertNull(trace_shell.crash_last());
        } finally {
            trace_shell.m_note = was;
        }
    }

    @Test
    public void the_handler_leaves_the_note() throws Exception {
        final File f = new File("src/main/java/com/clearevo/libbluetooth_gnss_service/Log.java");
        final String s = new String(Files.readAllBytes((f.isFile() ? f : new File("app/" + f)).toPath()), java.nio.charset.StandardCharsets.UTF_8);
        final String h = s.substring(s.indexOf("void install_crash_handler"));
        assertTrue(h.indexOf("trace_shell.crash_noted(") > 0 && h.indexOf("trace_shell.crash_noted(") < h.indexOf("prev.uncaughtException"));
    }

    @Test
    public void a_freeze_says_where_the_main_thread_was() {
        final String t = """
                ----- pid 1 at 2026 -----
                Cmd line: x

                "Signal Catcher" daemon
                  at a.b(C.java:1)

                "main" prio=5 tid=1 Blocked
                  | group="main" sCount=1
                  at com.clearevo.x.y(z.java:7)
                  - waiting to lock <0x1> held by thread 9
                  at android.os.Looper.loop(Looper.java:9)

                "other" prio=5
                  at n.n(n.java:1)
                """;
        assertEquals("FREEZE: the main thread was at\n\tat com.clearevo.x.y(z.java:7)\n\t- waiting to lock <0x1> held by thread 9\n\tat android.os.Looper.loop(Looper.java:9)", app_trace.freeze_text(t));
        for (String none : new String[]{null, "", "x", "\n\"main\" prio=5\n\n"})
            assertEquals("", app_trace.freeze_text(none));
        assertTrue(app_trace.freeze_text("\n\"main\"\n" + "  at a.b(c.java:1)\n".repeat(500)).split("\n").length <= 31);
    }
}
