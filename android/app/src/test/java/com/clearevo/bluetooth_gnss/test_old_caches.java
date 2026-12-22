package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;

public class test_old_caches {
    @Test
    public void only_what_the_flutter_builds_left_goes() throws Exception {
        final File c = Files.createTempDirectory("cache").toFile();
        assertTrue(new File(c, "fm_cache/a/b").mkdirs());
        assertTrue(new File(c, "share_plus").mkdirs());
        assertTrue(new File(c, "track_layers").mkdirs());
        Files.write(new File(c, "fm_cache/a/b/tile").toPath(), new byte[10]);
        Files.write(new File(c, "track_layers/t.gpx").toPath(), new byte[10]);
        assertEquals(2, old_caches.remove(c));
        assertFalse(new File(c, "fm_cache").exists());
        assertFalse(new File(c, "share_plus").exists());
        assertTrue(new File(c, "track_layers/t.gpx").exists());
        assertEquals(0, old_caches.remove(c));
        old_caches.delete(c);
    }
}
