package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.concurrent.TimeUnit;

/**
 * Final review round 13 (reviewer Fable): Android is not the JVM. Three findings in the web screen's shell, each a
 * platform rule the JVM tests cannot meet (their fakes stand where Android's own code runs on a phone).
 *
 * F1 (major)  shell_android.map_source + map_db_sqlite: a picked MBTiles file is given to Android's SQLite as the path
 *     "/proc/self/fd/<n>". SQLite never opens that link: its unix VFS turns every name into a full path first, reading
 *     each symbolic link on the way (AOSP external/sqlite dist/sqlite-autoconf-3440400/sqlite3.c: HAVE_READLINK and
 *     HAVE_LSTAT are defined for every build that is not VxWorks, lines 169-173; unixFullPathname ->
 *     appendOnePathElement, lines 44420-44446, lstat + readlink on each element; the result is then opened with
 *     O_NOFOLLOW, line 44152; the loop has been there since SQLite 3.10, so Android 8-17 alike). What is opened is the
 *     document's real path, by name, with this app's own rights: /storage/emulated/0/Download/x.mbtiles (or the
 *     provider's private path, or /mnt/media_rw/... for a USB stick). An app that targets Android 11+ may open by path
 *     only its own files and media files (developer.android.com "Access media files from shared storage", direct file
 *     paths; "Access documents and other files": other apps' files only through the Storage Access Framework), on
 *     Android 10 only its own sandbox view. So on Android 10 and later the open fails (SQLITE_CANTOPEN ->
 *     SQLiteCantOpenDatabaseException), map_file.open answers "corrupt" and the page says "The file is damaged or
 *     incomplete." for every MBTiles file the person picks - the feature "an MBTiles file" of the base map choice does
 *     not work at all, while PMTiles (read through the descriptor's own channel) does. Only Android 8-9 with the
 *     storage permission can open the path. The descriptor itself is fine: the file's first bytes are read through it
 *     just before (map_file.open, kind_of).
 *     How sure: the SQLite behaviour is read in AOSP's source and shown below with the desktop library (the same
 *     os_unix.c); that an app cannot open another app's non-media file in shared storage by path is Android's
 *     documented scoped storage. Not run on a phone.
 *
 * F3 (minor)  shell_files.rename: a recording renamed to the same name in another letter case ("walk" -> "Walk") is
 *     refused as "target exists" and the page says "Could not rename. See the Log page." The recordings are in
 *     getExternalFilesDir (Log.getLogsDir), and Android's shared storage is case-insensitive on every version the app
 *     runs on (sdcardfs before Android 11; since then /data/media is case-folded: source.android.com "sdcardfs
 *     deprecation": "casefolding ... since sdcardfs was case insensitive"), so `new File(root, "..._Walk_track.gpx")
 *     .exists()` is true while only "..._walk_track.gpx" is there - it is the file being renamed. The page's own check
 *     (recRenamePlan) compares names exactly and lets the rename through. A JVM test folder is case-sensitive; the
 *     test below gives the target name to the same file with a hard link, which is all the shell can see of a
 *     case-insensitive folder (exists() true, the same inode). Files.move would not help there either: it does nothing
 *     when source and target are the same file (UnixCopyFile.move), so the fix has to go through another name.
 *     Likelihood: low (only a change of case alone), certain when it is tried.
 *
 * F4 (minor)  shell_calls share_text: a text up to shell_logic.TEXT_CHARS_MAX (1 048 576 characters) is taken and
 *     put into one ACTION_SEND intent. A Binder transaction holds at most 1 MB for the whole process
 *     (TransactionTooLargeException's documentation); a Java string is parcelled as UTF-16, and the text goes twice:
 *     as EXTRA_TEXT and in the ClipData that Intent.migrateExtraStreamToClipData adds for ACTION_SEND on the way out
 *     of the process (frameworks/base core/java/android/content/Intent.java, android-14.0.0_r1 lines 12342-12351).
 *     So about 4 bytes a character: from roughly 250 000 characters on startActivity throws
 *     (RuntimeException: TransactionTooLargeException), shell_calls answers "failed", and the Log page's "Share
 *     selection" (pages/log.js shareSel: a trace line only, nothing on screen) does nothing at all. The Log page shows
 *     the trace's last 1 MB: "Select all" in the selection toolbar, then Share selection, is over the limit on any
 *     phone that has run for a day. Likelihood: low to medium (the designed way for a whole log is "Send the log
 *     file"); the limit itself is certain.
 *
 * Run: cd android && ./gradlew :app:testBtgnssDebugUnitTest --tests '*test_review_final13_fable'
 */
public class test_review_final13_fable {
    static File app() {
        return new File("src/main").isDirectory() ? new File(".") : new File("app");
    }

    static String read(String rel) throws Exception {
        return new String(Files.readAllBytes(new File(app(), rel).toPath()), StandardCharsets.UTF_8);
    }

    // ---- F1

    /** The mechanism, with the desktop SQLite (the same unix VFS): a database named by /proc/self/fd/<n> is opened by
     *  the link's target path, not through the descriptor. Skipped where python3 with sqlite3 is not installed. */
    @Test
    public void f1_premise_sqlite_opens_the_path_a_descriptor_link_names_not_the_descriptor() throws Exception {
        final File dir = Files.createTempDirectory("f13_sqlite").toFile();
        final String py = """
                import sqlite3, os, sys
                p = os.path.join(sys.argv[1], 'a.mbtiles')
                c = sqlite3.connect(p); c.execute('create table metadata(name, value)'); c.commit(); c.close()
                fd = os.open(p, os.O_RDONLY)
                link = '/proc/self/fd/%d' % fd
                sqlite3.connect('file:' + link + '?mode=ro', uri=True).execute('select count(*) from metadata').fetchall()
                os.remove(p)  # the descriptor stays good, the path cannot be opened any more (a phone: not this app's to open)
                assert os.pread(fd, 15, 0) == b'SQLite format 3'
                try:
                    sqlite3.connect('file:' + link + '?mode=ro', uri=True).execute('select count(*) from metadata').fetchall()
                    print('OPENED')
                except sqlite3.OperationalError as e:
                    print('REFUSED', e)
                """;
        final Process p;
        try {
            p = new ProcessBuilder("python3", "-c", py, dir.getPath()).redirectErrorStream(true).start();
        } catch (java.io.IOException e) {
            Assume.assumeTrue("python3 is not installed", false);
            return;
        }
        final String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        assertTrue(p.waitFor(30, TimeUnit.SECONDS));
        Assume.assumeTrue("python3 without sqlite3 or /proc: " + out, out.startsWith("OPENED") || out.startsWith("REFUSED"));
        assertTrue("SQLite read the database through the descriptor after its path was gone: " + out, out.startsWith("REFUSED"));
    }

    @Test
    public void f1_a_picked_mbtiles_file_is_not_given_to_sqlite_as_a_descriptor_link() throws Exception {
        final String host = read("src/main/java/com/clearevo/bluetooth_gnss/shell_android.java");
        final int at = host.indexOf("source map_source(String uri)");
        assertTrue("premise: shell_android.map_source is where the picked file is opened", at > 0);
        final int end = host.indexOf("@Override", at);
        final String body = host.substring(at, end > at ? end : host.length());
        final String db = read("src/main/java/com/clearevo/bluetooth_gnss/map_db_sqlite.java");
        assertTrue("premise: an MBTiles file is opened by Android's SQLite from a path", db.contains("SQLiteDatabase.openDatabase(path"));
        assertFalse("shell_android.map_source names the picked file \"/proc/self/fd/<n>\" for SQLite. SQLite opens the path that link"
                + " points to (it resolves every symbolic link of a name before the open), by name and with this app's own rights:"
                + " on Android 10+ a file picked from Downloads, a USB stick or a cloud provider cannot be opened that way, so every"
                + " picked MBTiles file is \"damaged or incomplete\"", body.contains("/proc/self/fd/"));
    }

    // ---- F3

    @Test
    public void f3_a_recording_renamed_to_another_letter_case_is_not_refused_as_taken() throws Exception {
        final File root = Files.createTempDirectory("f13_rename").toFile();
        final String from = "2026-12-22_10-00-00_walk_track.gpx", to = "2026-12-22_10-00-00_Walk_track.gpx";
        final File a = new File(root, from), b = new File(root, to);
        Files.write(a.toPath(), "<gpx/>".getBytes(StandardCharsets.UTF_8));
        // Android's shared storage (where the recordings are) finds a file by any letter case: the new name "exists"
        // and is the file itself. A case-sensitive test folder shows the shell the same with a second name of the file
        Files.createLink(b.toPath(), a.toPath());
        assertTrue("premise: the new name is found", b.exists());
        assertTrue("premise: and is the file being renamed", Files.isSameFile(a.toPath(), b.toPath()));
        assertNull("premise: the page lets it through (the names differ)", shell_logic.name_error(to));
        final shell_files.outcome o = shell_files.rename(root, from, to, new HashSet<>());
        assertNull("renaming a recording to its own name in another letter case is refused (" + o.code + " / " + o.message
                + "): the page says \"Could not rename. See the Log page.\"", o.code);
        assertFalse("the old spelling is gone", a.exists());
        assertTrue("the new spelling is there", b.exists());
        assertEquals("<gpx/>", new String(Files.readAllBytes(b.toPath()), StandardCharsets.UTF_8));
    }

    // ---- F4

    /** What one share intent can carry as text: Binder's 1 MB for the process, the text in it twice as UTF-16 (the
     *  extra and the clip), nothing else in flight. A generous bound: a real phone has less. */
    static final int BINDER_TEXT_CHARS_MAX = (1024 * 1024) / 4;

    @Test
    public void f4_a_text_too_long_for_one_intent_is_not_handed_to_the_share_sheet_as_text() throws Exception {
        final test_shell_calls.fake_host h = new test_shell_calls.fake_host();
        final int n = 300_000; // a third of the Log page's 1 MB: 1.2 MB in the intent
        assertTrue("premise: the shell takes a text of this length", n <= shell_logic.TEXT_CHARS_MAX);
        assertTrue("premise: one intent cannot carry it", n > BINDER_TEXT_CHARS_MAX);
        final test_shell_calls.answer r = test_shell_calls.call(h, "share_text", test_shell_calls.args("text", "x".repeat(n), "subject", "s"));
        int as_text = 0;
        for (String s : h.seen)
            if (s.startsWith("text "))
                as_text = Math.max(as_text, s.length() - "text ".length() - " | s".length());
        assertTrue("share_text gave the share sheet one text of " + as_text + " characters (answer: " + (r.code == null ? "shared" : r.code)
                + "). An ACTION_SEND intent carries it twice as UTF-16 (EXTRA_TEXT and its ClipData): over Binder's 1 MB, startActivity"
                + " throws TransactionTooLargeException on a phone and the Log page's Share selection does nothing. A text this long"
                + " needs another way (a file) or a refusal the page can show", as_text <= BINDER_TEXT_CHARS_MAX);
    }
}
