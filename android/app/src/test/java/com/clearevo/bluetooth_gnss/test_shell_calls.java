package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.jspecify.annotations.Nullable;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * batray_merge phase 4/8: the web screen's shell services (docs/web_pages.md "Shell services"):
 * the pure rules, the file calls on a temp folder, and the calls through shell_calls with a fake host.
 */
public class test_shell_calls {

    // ---- names

    @Test
    public void names_in_any_script_are_taken() {
        for (String ok : new String[] {"a", "app_trace.txt", "2026-12-20_10-00-00_rx.txt", "2026-12-20_10-00-00_\u5317\u306e\u7551_rx.txt",
                "with space.gpx", "-x", ".hidden", "...", "a.b.c", "\u0e44\u0e17\u0e22.csv", "\ud83d\ude00.txt", "x(1)+y.gpx",
                "1765000000000_My track (1).gpx", "\u00e9t\u00e9.kml"})
            assertNull(ok, shell_logic.name_error(ok));
    }

    @Test
    public void bad_names_are_refused_with_their_reason() {
        assertEquals("not_text", shell_logic.name_error(null));
        assertEquals("not_text", shell_logic.name_error(5));
        assertEquals("empty", shell_logic.name_error(""));
        assertEquals("dots", shell_logic.name_error("."));
        assertEquals("dots", shell_logic.name_error(".."));
        for (String sep : new String[] {"../x", "a/b", "/etc/passwd", "a\\b", "..\\x", "/", "x/"})
            assertEquals(sep, "separator", shell_logic.name_error(sep));
        for (String c : new String[] {"a\u0000b", "\u0000", "a\nb", "a\rb", "\tx", "x\u007f", "x\u0085", "x\u009f"})
            assertEquals("control", shell_logic.name_error(c));
        assertEquals("surrogate", shell_logic.name_error("x\ud800"));
        assertEquals("surrogate", shell_logic.name_error("\ude00x"));
        assertEquals("surrogate", shell_logic.name_error("\ud800\ud800"));
        // 255 UTF-8 bytes
        final String a255 = "a".repeat(255);
        assertNull(shell_logic.name_error(a255));
        assertEquals("too_long", shell_logic.name_error(a255 + "a"));
        final String ja85 = "\u5317".repeat(85); // 3 bytes each = 255
        assertNull(shell_logic.name_error(ja85));
        assertEquals("too_long", shell_logic.name_error(ja85 + "a"));
        assertEquals("too_long", shell_logic.name_error("\ud83d\ude00".repeat(64))); // 4 bytes each = 256
    }

    @Test
    public void dirs_and_write_dirs() {
        for (String d : new String[] {"log", "trace", "cache", "share_tmp", "track_layers"})
            assertEquals(d, shell_logic.dir_of(d));
        for (Object d : new Object[] {null, "", "LOG", "files", "../log", 1, "maps"})
            assertNull(shell_logic.dir_of(d));
        assertEquals(Set.of("cache", "share_tmp"), shell_logic.WRITE_DIRS);
    }

    // ---- addresses, types, sizes

    @Test
    public void only_web_mail_phone_and_map_addresses_are_opened() {
        assertEquals("https", shell_logic.url_scheme("https://github.com/ykasidit/bluetooth_gnss/issues"));
        assertEquals("https", shell_logic.url_scheme("HTTPS://example.com"));
        assertEquals("http", shell_logic.url_scheme("http://example.com/a?b=c#d"));
        assertEquals("http", shell_logic.url_scheme("http://example.com"));
        assertEquals("mailto", shell_logic.url_scheme("mailto:support@clearevo.com?subject=x%20y"));
        assertEquals("tel", shell_logic.url_scheme("tel:+6612345678"));
        assertEquals("geo", shell_logic.url_scheme("geo:13.7,100.5?z=12"));
        for (Object bad : new Object[] {null, 1, "", "https:", "https://", "https:///path", "https:example.com", "javascript:alert(1)",
                "intent://x#Intent;end", "file:///sdcard/x", "content://x/y", "ntrip://h:2101/m", "market://details?id=x",
                "https://exa mple.com", "https://example.com/\n", "https://example.com/\u0000", " https://example.com",
                "mailto", "data:text/html,x", "https://" + "a".repeat(9000), "geo:", "//example.com", "1https://x"})
            assertNull(String.valueOf(bad), shell_logic.url_scheme(bad));
    }

    @Test
    public void mime_types() {
        assertEquals("application/gzip", shell_logic.mime_of("application/gzip"));
        assertEquals("text/csv", shell_logic.mime_of("text/csv"));
        assertEquals("application/vnd.google-earth.kml+xml", shell_logic.mime_of("application/vnd.google-earth.kml+xml"));
        for (Object bad : new Object[] {null, "", "text", "TEXT/CSV", "text/csv; charset=x", "a/b/c", "/x", 3})
            assertEquals("application/octet-stream", shell_logic.mime_of(bad));
        assertEquals("text/csv", shell_logic.common_mime(Arrays.asList("text/csv", "text/csv")));
        assertEquals("text/*", shell_logic.common_mime(Arrays.asList("text/csv", "text/plain")));
        assertEquals("*/*", shell_logic.common_mime(Arrays.asList("text/csv", "application/gzip")));
        assertEquals("*/*", shell_logic.common_mime(new ArrayList<>()));
    }

    @Test
    public void counts_and_ranges() {
        assertEquals(0, shell_logic.count_of(0));
        assertEquals(5, shell_logic.count_of(5L));
        assertEquals(7, shell_logic.count_of(7.0)); // JavaScript numbers can come as doubles
        for (Object bad : new Object[] {null, -1, -1L, 1.5, Double.NaN, -0.5, "3", true, 1e300})
            assertEquals(String.valueOf(bad), -1, shell_logic.count_of(bad));
        assertEquals(10, shell_logic.read_len(0, 10, 100));
        assertEquals(5, shell_logic.read_len(95, 10, 100));
        assertEquals(0, shell_logic.read_len(100, 10, 100));
        assertEquals(0, shell_logic.read_len(1000, 10, 100));
        assertEquals(shell_logic.READ_MAX, shell_logic.read_len(0, Long.MAX_VALUE, Long.MAX_VALUE));
        assertEquals(10, shell_logic.size_after(5, 5, true));
        assertEquals(5, shell_logic.size_after(1000, 5, false));
        assertEquals(shell_logic.WRITE_FILE_MAX, shell_logic.size_after(shell_logic.WRITE_FILE_MAX - 1, 1, true));
        assertEquals(-1, shell_logic.size_after(shell_logic.WRITE_FILE_MAX, 1, true));
        assertEquals(-1, shell_logic.size_after(0, shell_logic.WRITE_FILE_MAX + 1, false));
    }

    @Test
    public void the_logic_class_is_pure() throws Exception {
        final String src = new String(Files.readAllBytes(src_file("shell_logic.java").toPath()), StandardCharsets.UTF_8);
        for (String bad : new String[] {"import android", "java.io.File", "System.currentTimeMillis", "nanoTime", "Thread", "Log."})
            assertFalse("shell_logic uses " + bad, src.contains(bad));
    }

    // ---- the file calls on a folder

    /** Android's file names are UTF-8; a JVM started without a UTF-8 locale cannot hold the others (tested with ASCII then). */
    static boolean utf8_names() {
        return "UTF-8".equalsIgnoreCase(System.getProperty("sun.jnu.encoding"));
    }

    @Test
    public void a_name_the_file_system_cannot_encode_is_refused_not_thrown() throws Exception {
        org.junit.Assume.assumeFalse(utf8_names());
        assertEquals(shell_logic.E_BAD_NAME, shell_files.read(tmp(), "\u5317.txt", 0, 1).code);
        assertEquals(shell_logic.E_BAD_NAME, shell_files.rename(tmp(), "a", "\u5317.txt", Set.of()).code);
    }

    static File tmp() throws Exception {
        return Files.createTempDirectory("shell").toFile();
    }

    static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    static String unb64(Object o) {
        return new String(Base64.getDecoder().decode((String) ((Map<?, ?>) o).get("b64")), StandardCharsets.UTF_8);
    }

    @Test
    public void write_append_read_list() throws Exception {
        final File root = new File(tmp(), "share_tmp"); // made by the first write
        shell_files.outcome o = shell_files.write(root, "a.txt", b64("hello "), false);
        assertNull(o.code);
        assertEquals(6L, ((Map<?, ?>) o.value).get("bytes"));
        o = shell_files.write(root, "a.txt", b64("world"), true);
        assertEquals(11L, ((Map<?, ?>) o.value).get("bytes"));
        assertEquals("hello world", unb64(shell_files.read(root, "a.txt", 0, 100).value));
        assertEquals("world", unb64(shell_files.read(root, "a.txt", 6, 100).value));
        assertEquals("wo", unb64(shell_files.read(root, "a.txt", 6.0, 2).value));
        final Map<?, ?> past = (Map<?, ?>) shell_files.read(root, "a.txt", 50, 10).value;
        assertEquals("", past.get("b64"));
        assertEquals(11L, past.get("total"));
        o = shell_files.write(root, "a.txt", b64("new"), false);
        assertEquals("not appended: replaced", 3L, ((Map<?, ?>) o.value).get("bytes"));
        final boolean utf8 = utf8_names();
        shell_files.write(root, utf8 ? "\u5317\u306e\u7551.txt" : "z.txt", b64("x"), null);
        new File(root, "sub").mkdir();
        @SuppressWarnings("unchecked") final List<Map<String, Object>> l = (List<Map<String, Object>>) shell_files.list(root).value;
        assertEquals("files only, by name", 2, l.size());
        assertEquals("a.txt", l.get(0).get("name"));
        assertEquals(3L, l.get(0).get("bytes"));
        assertTrue(((Long) l.get(0).get("mtime_ms")) > 0);
        assertEquals(utf8 ? "\u5317\u306e\u7551.txt" : "z.txt", l.get(1).get("name"));
        assertEquals(0, ((List<?>) shell_files.list(new File(root, "none")).value).size());
    }

    @Test
    public void bad_file_calls_are_refused() throws Exception {
        final File base = tmp();
        final File root = new File(base, "cache");
        root.mkdir();
        Files.write(new File(base, "secret").toPath(), "s".getBytes(StandardCharsets.UTF_8));
        assertEquals(shell_logic.E_BAD_NAME, shell_files.read(root, "../secret", 0, 10).code);
        assertEquals(shell_logic.E_BAD_NAME, shell_files.read(root, new File(base, "secret").getAbsolutePath(), 0, 10).code);
        assertEquals(shell_logic.E_BAD_NAME, shell_files.write(root, "..", b64("x"), false).code);
        assertEquals(shell_logic.E_BAD_NAME, shell_files.write(root, "a\u0000b", b64("x"), false).code);
        assertEquals(shell_logic.E_BAD_NAME, shell_files.delete(root, "../secret", Set.of()).code);
        assertTrue("never touched", new File(base, "secret").isFile());
        // a link inside the folder that leads out of it
        try {
            Files.createSymbolicLink(new File(root, "link").toPath(), new File(base, "secret").toPath());
            assertEquals(shell_logic.E_BAD_NAME, shell_files.read(root, "link", 0, 10).code);
            assertEquals(shell_logic.E_BAD_NAME, shell_files.write(root, "link", b64("x"), false).code);
            assertEquals("s", new String(Files.readAllBytes(new File(base, "secret").toPath()), StandardCharsets.UTF_8));
        } catch (UnsupportedOperationException e) {
            // no links on this file system
        }
        assertEquals(shell_logic.E_NOT_FOUND, shell_files.read(root, "none", 0, 10).code);
        assertEquals(shell_logic.E_BAD_ARGS, shell_files.read(root, "a", -1, 10).code);
        assertEquals(shell_logic.E_BAD_ARGS, shell_files.read(root, "a", 0, shell_logic.READ_MAX + 1).code);
        assertEquals(shell_logic.E_BAD_ARGS, shell_files.read(root, "a", 0, 1.5).code);
        assertEquals(shell_logic.E_BAD_ARGS, shell_files.read(root, "a", null, 10).code);
        assertEquals(shell_logic.E_BAD_ARGS, shell_files.write(root, "a", "not base64!", false).code);
        assertEquals(shell_logic.E_BAD_ARGS, shell_files.write(root, "a", null, false).code);
        assertEquals(shell_logic.E_BAD_ARGS, shell_files.write(root, "a", b64("x"), "yes").code);
        new File(root, "dir").mkdir();
        assertEquals(shell_logic.E_EXISTS, shell_files.write(root, "dir", b64("x"), false).code);
        assertEquals(shell_logic.E_NOT_FOUND, shell_files.delete(root, "dir", Set.of()).code);
        assertEquals(shell_logic.E_NOT_FOUND, shell_files.delete(root, "none", Set.of()).code);
    }

    @Test
    public void the_64_mib_cap_holds_over_appends() throws Exception {
        final File root = tmp();
        final File f = new File(root, "big");
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "rw")) {
            r.setLength(shell_logic.WRITE_FILE_MAX - 2); // sparse
        }
        assertNull(shell_files.write(root, "big", b64("ab"), true).code);
        assertEquals(shell_logic.E_TOO_BIG, shell_files.write(root, "big", b64("c"), true).code);
        assertEquals("unchanged", shell_logic.WRITE_FILE_MAX, f.length());
        assertNull("a replace starts from 0", shell_files.write(root, "big", b64("c"), false).code);
        assertEquals(1, f.length());
    }

    @Test
    public void delete_and_rename_keep_off_open_files_and_never_replace() throws Exception {
        final File root = tmp();
        for (String n : new String[] {"2026-12-20_10-00-00_rx.txt", "2026-12-20_10-00-00_location.csv", "app_trace.txt", "old.csv", "taken.csv"})
            Files.write(new File(root, n).toPath(), n.getBytes(StandardCharsets.UTF_8));
        final Set<String> busy = Set.of("2026-12-20_10-00-00_rx.txt", "app_trace.txt");
        assertEquals(shell_logic.E_FILE_OPEN, shell_files.delete(root, "app_trace.txt", busy).code);
        assertEquals(shell_logic.E_FILE_OPEN, shell_files.delete(root, "2026-12-20_10-00-00_rx.txt", busy).code);
        assertEquals(shell_logic.E_FILE_OPEN, shell_files.rename(root, "2026-12-20_10-00-00_rx.txt", "x.txt", busy).code);
        assertEquals("onto an open file", shell_logic.E_FILE_OPEN, shell_files.rename(root, "old.csv", "app_trace.txt", busy).code);
        assertEquals(shell_logic.E_EXISTS, shell_files.rename(root, "old.csv", "taken.csv", busy).code);
        assertEquals("old.csv", new String(Files.readAllBytes(new File(root, "old.csv").toPath()), StandardCharsets.UTF_8));
        assertEquals("taken.csv", new String(Files.readAllBytes(new File(root, "taken.csv").toPath()), StandardCharsets.UTF_8));
        assertEquals(shell_logic.E_NOT_FOUND, shell_files.rename(root, "none", "y", busy).code);
        assertEquals(shell_logic.E_BAD_NAME, shell_files.rename(root, "old.csv", "../y", busy).code);
        final String label = utf8_names() ? "\u5317\u306e\u7551" : "field";
        assertEquals(true, shell_files.rename(root, "2026-12-20_10-00-00_location.csv", "2026-12-20_10-00-00_" + label + "_location.csv", busy).value);
        assertTrue(new File(root, "2026-12-20_10-00-00_" + label + "_location.csv").isFile());
        assertEquals(true, shell_files.delete(root, "old.csv", busy).value);
        assertFalse(new File(root, "old.csv").exists());
        assertTrue("open files untouched", new File(root, "app_trace.txt").isFile() && new File(root, "2026-12-20_10-00-00_rx.txt").isFile());
    }

    // ---- through shell_calls with a fake host

    static final class answer implements app_result {
        final CountDownLatch done = new CountDownLatch(1);
        volatile @Nullable Object value;
        volatile @Nullable String code;
        volatile boolean not_impl;

        @Override
        public void success(@Nullable Object v) {
            value = v;
            done.countDown();
        }

        @Override
        public void error(String c, @Nullable String m, @Nullable Object d) {
            code = c;
            done.countDown();
        }

        @Override
        public void notImplemented() {
            not_impl = true;
            done.countDown();
        }

        answer await() throws InterruptedException {
            assertTrue("answered", done.await(10, TimeUnit.SECONDS));
            return this;
        }
    }

    static class fake_host implements shell_host {
        final HashMap<String, File> dirs = new HashMap<>();
        final Set<String> busy = new HashSet<>();
        final List<String> seen = new ArrayList<>();
        volatile @Nullable Thread posted_on;
        boolean app_took = true;
        List<File> shared_files = new ArrayList<>();
        List<String> shared_mimes = new ArrayList<>();

        @Override
        public @Nullable File dir(String kind) {
            return dirs.get(kind);
        }

        @Override
        public Set<String> busy_names(String kind) {
            return busy;
        }

        @Override
        public void post(Runnable r) {
            posted_on = Thread.currentThread();
            r.run();
        }

        @Override
        public Map<String, Object> app_info() {
            final HashMap<String, Object> m = new HashMap<>();
            m.put("version", "2026.12.201");
            m.put("build", 202612201L);
            return m;
        }

        @Override
        public boolean view(String url) {
            seen.add("view " + url);
            return app_took;
        }

        @Override
        public boolean share_text(String text, @Nullable String subject) {
            seen.add("text " + text + " | " + subject);
            return true;
        }

        @Override
        public boolean share_files(List<File> files, List<String> mimes, @Nullable String subject, @Nullable String text) {
            shared_files = files;
            shared_mimes = mimes;
            seen.add("files " + files.size() + " | " + subject + " | " + text);
            return true;
        }

        @Nullable String download_name = "in Downloads.txt.gz";
        boolean disk_full;

        @Override
        public @Nullable String save_download(File f, String mime) throws java.io.IOException {
            seen.add("download " + f.getName() + " " + mime);
            if (disk_full)
                throw new java.io.IOException("No space left on device");
            return download_name;
        }

        @Override
        public void keep_screen_on(boolean on) {
            seen.add("screen " + on);
        }

        @Override
        public void copy_text(String text) {
            seen.add("copy " + text);
        }

        @Override
        public void exit_app() {
            seen.add("exit");
        }

        long @org.jspecify.annotations.Nullable [] crash = null;

        @Override
        public long @org.jspecify.annotations.Nullable [] crash_last() {
            return crash;
        }

        @Override
        public void crash_told() {
            crash = null;
        }

        /** map_file_open: uri -> a local file (the picked file's stand-in), and the MBTiles fake for a path. */
        final HashMap<String, File> map_files = new HashMap<>();
        final HashMap<String, map_file.db> dbs = new HashMap<>();

        @Override
        public map_file.@Nullable source map_source(String uri) throws Exception {
            final File f = map_files.get(uri);
            if (f == null)
                return null;
            final java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r");
            return new map_file.source(raf.getChannel(), f.getPath(), raf);
        }

        @Override
        public map_file.db mbtiles(String path) throws Exception {
            final map_file.db d = dbs.get(path);
            if (d == null)
                throw new java.io.IOException("not a database");
            return d;
        }
    }

    static HashMap<String, Object> args(Object... kv) {
        final HashMap<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2)
            m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    static answer call(shell_host h, String method, @Nullable Object a) throws InterruptedException {
        final answer r = new answer();
        shell_calls.handle(h, new app_call(method, a), r);
        return r.await();
    }

    @Test
    public void platform_calls_reach_the_host() throws Exception {
        final fake_host h = new fake_host();
        assertEquals("2026.12.201", ((Map<?, ?>) call(h, "app_info", null).value).get("version"));
        assertEquals(true, call(h, "open_url", args("url", "https://example.com")).value);
        h.app_took = false;
        assertEquals("no app: false", false, call(h, "open_url", args("url", "geo:1,2")).value);
        assertEquals(shell_logic.E_BAD_URL, call(h, "open_url", args("url", "file:///x")).code);
        assertEquals(shell_logic.E_BAD_URL, call(h, "open_url", null).code);
        assertEquals(true, ((Map<?, ?>) call(h, "share_text", args("text", "t", "subject", "s")).value).get("shared"));
        assertEquals(shell_logic.E_BAD_ARGS, call(h, "share_text", args("subject", "s")).code);
        assertEquals(shell_logic.E_BAD_ARGS, call(h, "share_text", args("text", "t", "subject", 3)).code);
        assertEquals(true, call(h, "keep_screen_on", args("on", true)).value);
        assertEquals(shell_logic.E_BAD_ARGS, call(h, "keep_screen_on", args("on", "yes")).code);
        assertEquals(true, call(h, "copy_text", args("text", "c")).value);
        assertEquals(shell_logic.E_BAD_ARGS, call(h, "copy_text", args()).code);
        assertEquals("args not a map", shell_logic.E_FAILED, call(h, "open_url", "https://example.com").code);
        assertEquals(Arrays.asList("view https://example.com", "view geo:1,2", "text t | s", "screen true", "copy c"), h.seen);
    }

    @Test
    public void file_calls_run_off_the_calling_thread_and_answer_through_post() throws Exception {
        final fake_host h = new fake_host();
        final File base = tmp();
        h.dirs.put("cache", new File(base, "cache"));
        h.dirs.put("log", new File(base, "log"));
        new File(base, "log").mkdir();
        answer a = call(h, "file_write", args("dir", "cache", "name", "x.gz", "b64", b64("abc"), "append", false));
        assertEquals(3L, ((Map<?, ?>) a.value).get("bytes"));
        assertNotNull(h.posted_on);
        assertTrue("the work ran on a worker", h.posted_on != Thread.currentThread() && h.posted_on.getName().startsWith("main_work_"));
        assertEquals("abc", unb64(call(h, "file_read", args("dir", "cache", "name", "x.gz", "offset", 0, "len", 10)).value));
        assertEquals(1, ((List<?>) call(h, "files_list", args("dir", "cache")).value).size());
        assertEquals("never the recordings", shell_logic.E_BAD_DIR, call(h, "file_write", args("dir", "log", "name", "a", "b64", b64("x"))).code);
        assertEquals(shell_logic.E_BAD_DIR, call(h, "files_list", args("dir", "/sdcard")).code);
        assertEquals("a folder the phone has not", shell_logic.E_NO_DIR, call(h, "files_list", args("dir", "trace")).code);
        Files.write(new File(base, "log/r_rx.txt").toPath(), new byte[] {1});
        h.busy.add("r_rx.txt");
        assertEquals(shell_logic.E_FILE_OPEN, call(h, "file_delete", args("dir", "log", "name", "r_rx.txt")).code);
        assertEquals(shell_logic.E_FILE_OPEN, call(h, "file_rename", args("dir", "log", "from", "r_rx.txt", "to", "s_rx.txt")).code);
        h.busy.clear();
        assertEquals(true, call(h, "file_rename", args("dir", "log", "from", "r_rx.txt", "to", "s_rx.txt")).value);
        assertEquals(true, call(h, "file_delete", args("dir", "log", "name", "s_rx.txt")).value);
        assertEquals(shell_logic.E_BAD_NAME, call(h, "file_read", args("dir", "log", "name", "../cache/x.gz", "offset", 0, "len", 1)).code);
    }

    @Test
    public void a_file_goes_to_downloads() throws Exception {
        final fake_host h = new fake_host();
        final File st = new File(tmp(), "share_tmp");
        st.mkdir();
        h.dirs.put("share_tmp", st);
        Files.write(new File(st, "t.txt.gz").toPath(), new byte[] {1});
        final Map<String, Object> file = args("dir", "share_tmp", "name", "t.txt.gz", "mime", "application/gzip");
        assertEquals("the name it got there", "in Downloads.txt.gz", ((Map<?, ?>) call(h, "save_download", file).value).get("name"));
        assertTrue(h.seen.contains("download t.txt.gz application/gzip"));
        h.download_name = null;
        final answer none = call(h, "save_download", file);
        assertTrue("no way on this phone", ((Map<?, ?>) none.value).containsKey("name") && ((Map<?, ?>) none.value).get("name") == null);
        h.disk_full = true;
        assertEquals(shell_logic.E_IO, call(h, "save_download", file).code);
        assertEquals(shell_logic.E_NOT_FOUND, call(h, "save_download", args("dir", "share_tmp", "name", "gone.txt.gz")).code);
        assertEquals(shell_logic.E_BAD_NAME, call(h, "save_download", args("dir", "share_tmp", "name", "../t.txt.gz")).code);
        assertEquals(shell_logic.E_BAD_DIR, call(h, "save_download", args("dir", "x", "name", "t.txt.gz")).code);
        assertEquals(shell_logic.E_NO_DIR, call(h, "save_download", args("dir", "log", "name", "t.txt.gz")).code);
    }

    @Test
    public void shares_name_files_in_the_shell_folders_only() throws Exception {
        final fake_host h = new fake_host();
        final File base = tmp();
        final File st = new File(base, "share_tmp"), log = new File(base, "log");
        st.mkdir();
        log.mkdir();
        h.dirs.put("share_tmp", st);
        h.dirs.put("log", log);
        Files.write(new File(st, "t.txt.gz").toPath(), new byte[] {1});
        Files.write(new File(log, "a_track.gpx").toPath(), new byte[] {1});
        answer a = call(h, "share_file", args("dir", "share_tmp", "name", "t.txt.gz", "mime", "application/gzip", "subject", "s", "text", "body"));
        assertEquals(true, ((Map<?, ?>) a.value).get("shared"));
        assertEquals(new File(st, "t.txt.gz").getName(), h.shared_files.get(0).getName());
        assertEquals(Arrays.asList("application/gzip"), h.shared_mimes);
        a = call(h, "share_files", args("files", Arrays.asList(args("dir", "share_tmp", "name", "t.txt.gz", "mime", "application/gzip"),
                args("dir", "log", "name", "a_track.gpx", "mime", "bad type")), "text", "two"));
        assertEquals(true, ((Map<?, ?>) a.value).get("shared"));
        assertEquals(2, h.shared_files.size());
        assertEquals(Arrays.asList("application/gzip", "application/octet-stream"), h.shared_mimes);
        assertEquals(shell_logic.E_NOT_FOUND, call(h, "share_file", args("dir", "log", "name", "none_track.gpx")).code);
        assertEquals(shell_logic.E_BAD_NAME, call(h, "share_file", args("dir", "log", "name", "../share_tmp/t.txt.gz")).code);
        assertEquals("one bad file refuses the whole share", shell_logic.E_NOT_FOUND, call(h, "share_files", args("files",
                Arrays.asList(args("dir", "log", "name", "a_track.gpx"), args("dir", "log", "name", "gone_track.gpx")))).code);
        assertEquals(shell_logic.E_BAD_ARGS, call(h, "share_files", args("files", new ArrayList<>())).code);
        assertEquals(shell_logic.E_BAD_ARGS, call(h, "share_files", args("files", Arrays.asList("x"))).code);
        assertEquals(shell_logic.E_BAD_DIR, call(h, "share_file", args("dir", "x", "name", "a")).code);
        assertEquals(shell_logic.E_BAD_ARGS, call(h, "share_file", args("dir", "log", "name", "a_track.gpx", "text", 1)).code);
        final List<Object> many = new ArrayList<>();
        for (int i = 0; i <= shell_logic.SHARE_FILES_MAX; i++)
            many.add(args("dir", "log", "name", "a_track.gpx"));
        assertEquals(shell_logic.E_BAD_ARGS, call(h, "share_files", args("files", many)).code);
        assertEquals("two shares reached the host, nothing else", 2, h.seen.size());
    }

    @Test
    public void a_busy_worker_pool_is_answered_at_once() throws Exception {
        final fake_host h = new fake_host();
        h.dirs.put("cache", tmp());
        shell_calls.live.set(main_work.LIVE_MAX);
        try {
            assertEquals(shell_logic.E_BUSY, call(h, "files_list", args("dir", "cache")).code);
        } finally {
            shell_calls.live.set(0);
        }
    }

    // ---- the wiring: the web screen's calls reach shell_calls, never Flutter's handler

    static File src_file(String name) {
        File f = new File("src/main/java/com/clearevo/bluetooth_gnss/" + name);
        if (!f.isFile())
            f = new File("app/src/main/java/com/clearevo/bluetooth_gnss/" + name);
        return f;
    }

    static String src(String name) throws Exception {
        return new String(Files.readAllBytes(src_file(name).toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void handle_web_hands_the_shell_methods_to_shell_calls() throws Exception {
        final String c = src("app_calls.java");
        final String web = c.substring(c.indexOf("public void handle_web("));
        final String body = web.substring(0, web.indexOf("\n    }\n"));
        assertTrue(body, body.contains("if (shell_calls.METHODS.contains(call.method))\n                    shell_calls.handle(m_shell, call, result);"));
        assertTrue(c.contains("final shell_host m_shell = new shell_android(this);"));
        assertEquals(Set.of("exit_app", "crash_last", "crash_told", "app_info", "open_url", "share_text", "share_file", "share_files", "save_download", "keep_screen_on", "copy_text",
                "files_list", "file_read", "file_write", "file_delete", "file_rename", "view_track", "view_samples", "view_clear_track",
                "view_clear_samples", "view_clear_trip", "settings_fetch", "settings_fetch_cancel", "map_file_open", "close_map_file",
                "raw_status", "raw_delete", "raw_export", "raw_export_cancel", "live_rows", "live_clear"), shell_calls.METHODS);
        // not one of Flutter's methods (a name taken by both would be answered by the shell for the web only)
        File g = new File("src/test/resources/bm_golden/method_channel.txt");
        if (!g.isFile())
            g = new File("app/src/test/resources/bm_golden/method_channel.txt");
        for (String m : Files.readAllLines(g.toPath(), StandardCharsets.UTF_8))
            assertFalse(m, shell_calls.METHODS.contains(m) && !m.equals(shell_calls.CLOSE_MAP_FILE)); // the web screen closes its own file
        // the provider the shares go through
        File man = new File("src/main/AndroidManifest.xml");
        if (!man.isFile())
            man = new File("app/src/main/AndroidManifest.xml");
        final String mf = new String(Files.readAllBytes(man.toPath()), StandardCharsets.UTF_8);
        assertTrue(mf.contains("android:name=\".share_provider\"") && mf.contains("android:authorities=\"${applicationId}.files\"")
                && mf.contains("@xml/share_paths") && mf.contains("android:exported=\"false\""));
        assertTrue(src("shell_android.java").contains("return c.getPackageName() + \".files\";"));
    }

    @Test
    public void the_shell_logs_no_name_path_address_or_text() throws Exception {
        final Set<String> bad = Set.of("url", "text", "subject", "name", "names", "root", "roots", "files", "f", "path", "args",
                "call", "getMessage", "getName", "getPath", "getAbsolutePath", "arguments", "argument");
        int lines = 0;
        for (String file : new String[] {"shell_calls.java", "shell_files.java", "shell_android.java", "settings_fetch.java", "map_file.java", "map_db_sqlite.java"}) {
            for (String l : src(file).split("\n")) {
                if (!l.matches(".*\\bLog\\.(d|repeat|always)\\(.*") || l.trim().startsWith("//"))
                    continue;
                lines++;
                final String code = l.replaceAll("\"(\\\\.|[^\"\\\\])*\"", "\"\""); // string literals out
                for (String id : code.split("[^A-Za-z0-9_]+"))
                    assertFalse(file + " logs " + id + ": " + l.trim(), bad.contains(id));
            }
        }
        assertTrue("premise: the shell has log lines", lines >= 3);
    }
}
