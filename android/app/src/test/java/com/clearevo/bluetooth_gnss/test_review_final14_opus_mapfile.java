package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import org.junit.Test;

import java.io.File;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;

/*
 * Final review round 14, reviewer Opus, F5: map_file.java open / open_mbtiles. Since round 13 a picked MBTiles file is
 * copied into the app's storage before SQLite reads it. When the file is then refused (vector tiles, no index, an
 * unsupported or corrupt file) the copy, as big as the file, stays: nothing deletes it but the next map file opened.
 */
public class test_review_final14_opus_mapfile {
    @Test
    public void f5_a_refused_mbtiles_file_leaves_no_copy_in_the_app() throws Exception {
        final File f = File.createTempFile("map", ".mbtiles"), d = test_mbtiles_copy.dir();
        final byte[] b = new byte[4096];
        System.arraycopy("SQLite format 3".getBytes(StandardCharsets.US_ASCII), 0, b, 0, 15);
        Files.write(f.toPath(), b);
        final test_shell_calls.fake_host h = new test_shell_calls.fake_host() {
            @Override
            public map_file.source map_source(String uri) throws Exception {
                final FileChannel ch = FileChannel.open(f.toPath(), StandardOpenOption.READ);
                return new map_file.source(ch, "", ch, d);
            }

            @Override
            public map_file.db mbtiles(String path) {
                final test_map_file.fake_db q = new test_map_file.fake_db();
                q.meta.put("format", "pbf"); // vector tiles, the common kind of MBTiles download
                return q;
            }
        };
        final HashMap<String, Object> a = map_file.open(h, map_file.next_gen(), "content://m", 0);
        assertEquals("premise: refused", "vector", a.get("refused"));
        map_file.close();
        final String[] left = d.list();
        assertNotNull(left);
        assertEquals("files left in the app's own storage after the refusal", 0, left.length);
    }
}
