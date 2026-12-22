package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.clearevo.libbluetooth_gnss_service.track_import;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

/** A picked MBTiles file is copied into the app once (final review 13 F1: Android's SQLite opens by path only). */
public class test_mbtiles_copy {
    static File picked(int size, int seed) throws IOException {
        final byte[] b = new byte[size];
        new Random(seed).nextBytes(b);
        final File f = File.createTempFile("picked", ".mbtiles");
        Files.write(f.toPath(), b);
        return f;
    }

    static File dir() throws IOException {
        return new File(Files.createTempDirectory("mbt").toFile(), "mapfile");
    }

    static File copy(File dir, String uri, File f) throws IOException {
        try (FileChannel ch = FileChannel.open(f.toPath(), StandardOpenOption.READ)) {
            return mbtiles_copy.file(dir, uri, ch, 0, () -> true);
        }
    }

    @Test
    public void copied_whole_once_and_used_again() throws Exception {
        final File f = picked(300_000, 1), d = dir();
        final File c = copy(d, "content://a", f);
        assertArrayEquals(Files.readAllBytes(f.toPath()), Files.readAllBytes(c.toPath()));
        assertTrue(c.setLastModified(1_000_000_000_000L));
        final File again = copy(d, "content://a", f);
        assertEquals(c, again);
        assertEquals("not copied a second time", 1_000_000_000_000L, again.lastModified());
    }

    @Test
    public void a_changed_file_or_another_one_replaces_the_copy() throws Exception {
        final File f = picked(5000, 1), d = dir();
        final File c = copy(d, "content://a", f);
        final byte[] b = Files.readAllBytes(f.toPath());
        b[27]++; // SQLite's change counter
        Files.write(f.toPath(), b);
        final File c2 = copy(d, "content://a", f);
        assertNotEquals(c, c2);
        assertArrayEquals(b, Files.readAllBytes(c2.toPath()));
        copy(d, "content://b", picked(4000, 2));
        assertEquals("one copy is kept", 1, d.list().length);
    }

    @Test
    public void an_open_no_longer_wanted_or_without_room_leaves_nothing() throws Exception {
        final File f = picked(500_000, 3), d = dir();
        final AtomicInteger asked = new AtomicInteger();
        try (FileChannel ch = FileChannel.open(f.toPath(), StandardOpenOption.READ)) {
            try {
                mbtiles_copy.file(d, "u", ch, 0, () -> asked.incrementAndGet() < 4);
                fail("went on");
            } catch (IOException e) {
                assertEquals("closed", e.getMessage());
            }
            assertEquals(0, d.list().length);
            try {
                mbtiles_copy.file(d, "u", ch, Long.MAX_VALUE / 4, () -> true);
                fail("no room asked");
            } catch (track_import.no_space_exception e) {
                assertEquals("no_space", e.getMessage());
            }
            assertEquals(0, d.list().length);
        }
    }

    @Test
    public void a_cut_copy_of_an_earlier_run_is_removed() throws Exception {
        final File d = dir();
        assertTrue(d.mkdirs());
        final File old = new File(d, "copy1_x.part");
        assertTrue(old.createNewFile());
        copy(d, "u", picked(200, 4));
        assertFalse(old.exists());
    }

    /** Through map_file.open: SQLite gets the copy's path; a PMTiles file frees it. */
    @Test
    public void the_open_hands_sqlite_the_copy() throws Exception {
        final File f = File.createTempFile("map", ".mbtiles"), d = dir();
        final byte[] b = new byte[4096];
        System.arraycopy("SQLite format 3".getBytes(java.nio.charset.StandardCharsets.US_ASCII), 0, b, 0, 15);
        Files.write(f.toPath(), b);
        final String[] got = {""};
        final test_shell_calls.fake_host h = new test_shell_calls.fake_host() {
            @Override
            public map_file.source map_source(String uri) throws Exception {
                final FileChannel ch = FileChannel.open(f.toPath(), StandardOpenOption.READ);
                return new map_file.source(ch, "", ch, d);
            }

            @Override
            public map_file.db mbtiles(String path) {
                got[0] = path;
                final test_map_file.fake_db q = new test_map_file.fake_db();
                q.meta.put("format", "png");
                q.meta.put("minzoom", "0");
                q.meta.put("maxzoom", "2");
                return q;
            }
        };
        map_file.open(h, map_file.next_gen(), "content://m", 0);
        assertEquals(d, new File(got[0]).getParentFile());
        assertArrayEquals(b, Files.readAllBytes(new File(got[0]).toPath()));
        got[0] = "";
        assertEquals("noSpace", map_file.open(h, map_file.next_gen(), "content://other", Long.MAX_VALUE / 4).get("refused"));
        assertEquals("", got[0]);
        map_file.close();
    }
}
