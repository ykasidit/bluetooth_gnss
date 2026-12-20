package com.clearevo.bluetooth_gnss;

import static com.clearevo.bluetooth_gnss.test_shell_calls.args;
import static com.clearevo.bluetooth_gnss.test_shell_calls.b64;
import static com.clearevo.bluetooth_gnss.test_shell_calls.call;
import static com.clearevo.bluetooth_gnss.test_shell_calls.tmp;
import static com.clearevo.bluetooth_gnss.test_shell_calls.unb64;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Review P46-O-a: without external storage the log folder is the app's private files folder (Log.getLogsDir),
 * beside share.json (the share room's key and publisher token), last_connect_dev.json and other private files.
 * The page's file calls on "log" reach only recording names (track_rules.SUFFIXES), on "trace" only app_trace*;
 * every other name is bad_name and left out of files_list, a link included.
 */
public class test_review_p46_files {

    static final String[] PRIVATE = {"share.json", "last_connect_dev.json", "last_run.txt", "x.json", "rx.txt", "_rx.txt"};

    static test_shell_calls.fake_host host(File files) {
        final test_shell_calls.fake_host h = new test_shell_calls.fake_host();
        h.dirs.put("log", files);
        h.dirs.put("trace", files);
        return h;
    }

    static File private_folder() throws Exception {
        final File files = new File(tmp(), "files");
        files.mkdir();
        for (String n : PRIVATE)
            Files.write(new File(files, n).toPath(), ("secret " + n).getBytes(StandardCharsets.UTF_8));
        Files.write(new File(files, "app_trace.txt").toPath(), "trace".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(files, "2026-12-20_10-00-00_rx.txt").toPath(), "rx".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(files, "2026-12-20_10-00-00_Field 3_location.csv").toPath(), "csv".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(files, "2026-12-20_10-00-00_rtcm.bin").toPath(), new byte[] {1});
        return files;
    }

    static List<String> names(Object listed) {
        final List<String> l = new ArrayList<>();
        for (Object o : (List<?>) listed)
            l.add((String) ((Map<?, ?>) o).get("name"));
        return l;
    }

    @Test
    public void the_rule_itself() {
        for (String suf : com.clearevo.libbluetooth_gnss_service.track_rules.SUFFIXES)
            assertNull(suf, shell_logic.page_name_error("log", "2026-12-20_10-00-00" + suf));
        for (String n : PRIVATE)
            assertEquals(n, "not_recording", shell_logic.page_name_error("log", n));
        assertEquals("app_trace.txt", "not_recording", shell_logic.page_name_error("log", "app_trace.txt"));
        assertNull(shell_logic.page_name_error("trace", "app_trace.txt"));
        for (String n : PRIVATE)
            assertEquals(n, "not_trace", shell_logic.page_name_error("trace", n));
        assertEquals("not_trace", shell_logic.page_name_error("trace", "2026-12-20_10-00-00_rx.txt"));
        assertNull("the page's own folders", shell_logic.page_name_error("cache", "share.json"));
        assertNull(shell_logic.page_name_error("share_tmp", "x.json"));
    }

    @Test
    public void a_private_file_beside_the_recordings_is_never_listed_read_renamed_or_deleted() throws Exception {
        final File files = private_folder();
        final test_shell_calls.fake_host h = host(files);
        assertEquals(Arrays.asList("2026-12-20_10-00-00_Field 3_location.csv", "2026-12-20_10-00-00_rtcm.bin", "2026-12-20_10-00-00_rx.txt"),
                names(call(h, "files_list", args("dir", "log")).value));
        assertEquals(Arrays.asList("app_trace.txt"), names(call(h, "files_list", args("dir", "trace")).value));
        for (String dir : new String[] {"log", "trace"}) {
            for (String n : PRIVATE) {
                assertEquals(dir + " read " + n, shell_logic.E_BAD_NAME, call(h, "file_read", args("dir", dir, "name", n, "offset", 0, "len", 100)).code);
                assertEquals(dir + " delete " + n, shell_logic.E_BAD_NAME, call(h, "file_delete", args("dir", dir, "name", n)).code);
                assertEquals(dir + " rename " + n, shell_logic.E_BAD_NAME, call(h, "file_rename", args("dir", dir, "from", n, "to", "2026-12-20_11-00-00_rx.txt")).code);
                assertEquals(dir + " share " + n, shell_logic.E_BAD_NAME, call(h, "share_file", args("dir", dir, "name", n)).code);
            }
        }
        // a recording renamed onto a private name
        assertEquals(shell_logic.E_BAD_NAME, call(h, "file_rename", args("dir", "log", "from", "2026-12-20_10-00-00_rx.txt", "to", "share.json")).code);
        assertEquals("the trace is not reached through log", shell_logic.E_BAD_NAME,
                call(h, "file_read", args("dir", "log", "name", "app_trace.txt", "offset", 0, "len", 10)).code);
        for (String n : PRIVATE)
            assertEquals(n, "secret " + n, new String(Files.readAllBytes(new File(files, n).toPath()), StandardCharsets.UTF_8));
        // what the pages need still works
        assertEquals("rx", unb64(call(h, "file_read", args("dir", "log", "name", "2026-12-20_10-00-00_rx.txt", "offset", 0, "len", 10)).value));
        assertEquals("trace", unb64(call(h, "file_read", args("dir", "trace", "name", "app_trace.txt", "offset", 0, "len", 10)).value));
        assertEquals(true, call(h, "file_rename", args("dir", "log", "from", "2026-12-20_10-00-00_rx.txt", "to", "2026-12-20_10-00-00_Field 3_rx.txt")).value);
        assertEquals(true, call(h, "file_delete", args("dir", "log", "name", "2026-12-20_10-00-00_rtcm.bin")).value);
        assertEquals(true, ((Map<?, ?>) call(h, "share_file", args("dir", "log", "name", "2026-12-20_10-00-00_Field 3_location.csv")).value).get("shared"));
    }

    @Test
    public void a_link_with_a_recording_name_to_a_private_file_is_refused_and_not_listed() throws Exception {
        final File files = private_folder();
        final test_shell_calls.fake_host h = host(files);
        try {
            Files.createSymbolicLink(new File(files, "2026-12-21_10-00-00_rx.txt").toPath(), new File(files, "share.json").toPath());
            Files.createSymbolicLink(new File(files, "app_trace_link.txt").toPath(), new File(files, "last_connect_dev.json").toPath());
        } catch (UnsupportedOperationException e) {
            return; // no links on this file system
        }
        assertTrue(!names(call(h, "files_list", args("dir", "log")).value).contains("2026-12-21_10-00-00_rx.txt"));
        assertTrue(!names(call(h, "files_list", args("dir", "trace")).value).contains("app_trace_link.txt"));
        assertEquals(shell_logic.E_BAD_NAME, call(h, "file_read", args("dir", "log", "name", "2026-12-21_10-00-00_rx.txt", "offset", 0, "len", 100)).code);
        assertEquals(shell_logic.E_BAD_NAME, call(h, "file_read", args("dir", "trace", "name", "app_trace_link.txt", "offset", 0, "len", 100)).code);
        assertEquals(shell_logic.E_BAD_NAME, call(h, "share_file", args("dir", "log", "name", "2026-12-21_10-00-00_rx.txt")).code);
        assertEquals(shell_logic.E_BAD_NAME, call(h, "file_delete", args("dir", "log", "name", "2026-12-21_10-00-00_rx.txt")).code);
        assertEquals("secret share.json", new String(Files.readAllBytes(new File(files, "share.json").toPath()), StandardCharsets.UTF_8));
    }

    @Test
    public void the_page_own_folders_keep_any_name() throws Exception {
        final File base = tmp();
        final test_shell_calls.fake_host h = new test_shell_calls.fake_host();
        h.dirs.put("share_tmp", new File(base, "share_tmp"));
        assertEquals(3L, ((Map<?, ?>) call(h, "file_write", args("dir", "share_tmp", "name", "bluetooth_gnss_settings_x.json", "b64", b64("abc"))).value).get("bytes"));
        assertEquals(Arrays.asList("bluetooth_gnss_settings_x.json"), names(call(h, "files_list", args("dir", "share_tmp")).value));
    }
}
