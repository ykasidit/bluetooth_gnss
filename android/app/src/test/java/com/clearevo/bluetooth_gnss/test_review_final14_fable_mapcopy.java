package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.FileNotFoundException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.HashMap;

/**
 * Final review round 14 (Fable), on round 13's fix (mbtiles_copy).
 *
 * F2 (minor)  The app's own copy of a picked MBTiles file (as large as the file: such files are often hundreds of MB
 *     to several GB) is removed only when ANOTHER map file is opened (mbtiles_copy.prune in file() and for a PMTiles
 *     file). Nothing else ever removes it:
 *     - the picked file is deleted or moved, or its permission is gone: map_file.open answers "notOpened" ("The file
 *       could not be opened. Choose it again.") and the copy, which no open can use again (its name needs the picked
 *       file's own header), stays;
 *     - the person goes back to OpenStreetMap or any other base map (panels/pages/map.js setBase): no call reaches
 *       Java, the copy stays for as long as the app is installed.
 *     The copy is in getNoBackupFilesDir()/mapfile: no screen of the app shows it or its size, and the only way to
 *     get the room back is Android's "Clear storage", which also removes every setting and recording index. The page
 *     never says a copy is made.
 *     This test holds the first case (the unambiguous one); whether leaving the file base frees the copy at once or
 *     the layers sheet gets a "remove the copy (N MB)" line is the owner's call.
 *
 * Run: cd android && ./gradlew :app:testBtgnssDebugUnitTest --tests '*test_review_final14_fable_mapcopy'
 */
public class test_review_final14_fable_mapcopy {
    @Test
    public void f2_the_copy_of_a_map_file_that_can_no_longer_be_opened_does_not_stay_for_good() throws Exception {
        final File f = File.createTempFile("map", ".mbtiles");
        final File d = new File(Files.createTempDirectory("f14mbt").toFile(), "mapfile");
        final byte[] b = new byte[300_000];
        System.arraycopy("SQLite format 3".getBytes(StandardCharsets.US_ASCII), 0, b, 0, 15);
        Files.write(f.toPath(), b);
        final boolean[] gone = {false};
        final test_shell_calls.fake_host h = new test_shell_calls.fake_host() {
            @Override
            public map_file.source map_source(String uri) throws Exception {
                if (gone[0])
                    throw new FileNotFoundException("No such file or directory"); // what a provider answers for a deleted document
                final FileChannel ch = FileChannel.open(f.toPath(), StandardOpenOption.READ);
                return new map_file.source(ch, "", ch, d);
            }

            @Override
            public File map_copy_dir() {
                return d;
            }

            @Override
            public map_file.db mbtiles(String path) {
                final test_map_file.fake_db q = new test_map_file.fake_db();
                q.meta.put("format", "png");
                q.meta.put("minzoom", "0");
                q.meta.put("maxzoom", "2");
                return q;
            }
        };
        try {
            final HashMap<String, Object> first = map_file.open(h, map_file.next_gen(), "content://picked", 0);
            assertNotNull("premise: the file opens: " + first, first.get("url"));
            final String[] copies = d.list();
            assertTrue("premise: one copy of the whole file is in the app's folder: " + Arrays.toString(copies),
                    copies != null && copies.length == 1 && new File(d, copies[0]).length() == b.length);
            map_file.close(); // the person leaves the map

            assertTrue(f.delete()); // the person deletes the picked file (or moves it: its address is gone)
            gone[0] = true;
            final HashMap<String, Object> again = map_file.open(h, map_file.next_gen(), "content://picked", 0);
            assertEquals("premise: the page is told to choose the file again", map_file.NOT_OPENED, again.get("refused"));
            final String[] left = d.list();
            long bytes = 0;
            if (left != null)
                for (String n : left)
                    bytes += new File(d, n).length();
            assertEquals("The picked map file is gone and the page says \"The file could not be opened. Choose it again.\", but the"
                    + " app's own copy of it is still in its private folder (" + Arrays.toString(left) + "): no later open can use"
                    + " it (its name is made from the picked file's header), no screen shows it, and nothing removes it until"
                    + " another map FILE is opened. With a real MBTiles file that is hundreds of MB to GB the person can only get"
                    + " back with Android's Clear storage. Bytes left", 0, bytes);
        } finally {
            map_file.close();
        }
    }
}
