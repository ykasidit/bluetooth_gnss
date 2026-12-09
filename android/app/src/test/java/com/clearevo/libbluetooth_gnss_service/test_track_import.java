package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;

/** WP12: a track file from another app is copied bounded in size and count, under a safe name. */
public class test_track_import {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void a_name_is_the_last_path_part_without_control_or_reserved_characters() {
        assertEquals("walk.gpx", track_import.safe_name("walk.gpx"));
        assertEquals("walk.gpx", track_import.safe_name("../../etc/walk.gpx"));
        assertEquals("walk.gpx", track_import.safe_name("C:\\x\\walk.gpx"));
        assertEquals("a_b_.kml", track_import.safe_name("a\nb*.kml"));
        assertEquals("_", track_import.safe_name(".."));
        assertEquals("", track_import.safe_name(null));
        assertEquals("", track_import.safe_name("dir/"));
        assertEquals(100, track_import.safe_name(new String(new char[500]).replace('\0', 'x')).length());
        assertEquals("ルート.gpx", track_import.safe_name("ルート.gpx"));
    }

    @Test
    public void a_copy_over_the_cap_is_refused_and_leaves_nothing() throws Exception {
        final File d = tmp.newFolder();
        final File ok = new File(d, "a.gpx");
        assertTrue(track_import.copy_bounded(new ByteArrayInputStream(new byte[1000]), ok, 1000));
        assertEquals(1000, ok.length());
        final File big = new File(d, "b.gpx");
        assertFalse(track_import.copy_bounded(new ByteArrayInputStream(new byte[1001]), big, 1000));
        assertFalse(big.exists());
        // a stream that fails half way leaves nothing either
        final File torn = new File(d, "c.gpx");
        final InputStream bad = new InputStream() {
            int n = 0;

            @Override
            public int read() throws java.io.IOException {
                if (n++ > 10)
                    throw new java.io.IOException("gone");
                return 'x';
            }
        };
        try {
            track_import.copy_bounded(bad, torn, 1000);
            assertTrue("no throw", false);
        } catch (java.io.IOException e) {
            assertFalse(torn.exists());
        }
    }

    @Test
    public void the_cache_keeps_the_newest_copies_and_a_name_is_never_reused() throws Exception {
        final File d = tmp.newFolder();
        for (int i = 0; i < 15; i++) {
            final File f = track_import.dest(d, "t.gpx", 1000);
            Files.write(f.toPath(), new byte[] {(byte) i});
            assertTrue(f.setLastModified(1_000_000L + i * 1000L));
        }
        assertEquals(15, d.listFiles().length);
        track_import.prune(d, track_import.KEEP);
        final File[] left = d.listFiles();
        assertEquals(track_import.KEEP, left.length);
        for (File f : left)
            assertTrue(f.getName(), Files.readAllBytes(f.toPath())[0] >= 5);
        assertTrue(track_import.dest(d, "", 5).getName().endsWith("_track"));
        track_import.prune(new File(d, "missing"), 1); // no folder: nothing to do
    }
}
