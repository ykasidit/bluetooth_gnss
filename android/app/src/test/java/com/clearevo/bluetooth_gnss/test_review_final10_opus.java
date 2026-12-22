package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.geoid_grid;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.Base64;

/**
 * Final review round 10 (reviewer Opus): the storage floor of files the app makes.
 *
 * F1  With under 250 MB free nothing the page makes can be shared, recording or not. shell_files.write keeps
 * shell_logic.WRITE_FREE_MIN = 250 MB free so that a made file never ends the running recording (final 7 F1), but
 * it asks that of every write: with no recording there is nothing to protect. The log file (a 100 MB trace packs to
 * about 7 MB, a normal one to a few KB), a settings export (a few KB), the receiver data lines and a GPX of a small
 * track are all refused. The Log page's own check (log-logic.js gzipRoomOk: twice the packed size) says there is
 * room, so the person reads "Could not send the log file. Try Open a GitHub issue, or copy lines from the log." with
 * no word about storage - and the log is what they need when "Logging stopped: storage almost full" (under 200 MB).
 *
 * F2  Importing a geoid model copies up to 1 GB without looking at the free space (geoid_grid.install ->
 * track_import.copy_bounded), so on a phone with little room it takes the disk below the 200 MB at which the
 * running recording is ended for good (the same harm as final 7 F1, by another writer); a disk that is really full
 * is answered "unreadable", shown as "The file could not be read.".
 */
public class test_review_final10_opus {
    static final long MB = 1_000_000L;

    /** A folder on a disk with `start` bytes free; what is written into it takes its room. */
    static final class disk extends File {
        final long start;

        disk(File dir, long start) {
            super(dir.getPath());
            this.start = start;
        }

        @Override
        public long getUsableSpace() {
            long used = 0;
            final File[] fs = new File(getPath()).listFiles();
            if (fs != null)
                for (File f : fs)
                    used += f.length();
            return start - used;
        }
    }

    File dir;

    @Before
    public void make_dir() throws Exception {
        dir = Files.createTempDirectory("final10").toFile();
    }

    @After
    public void remove_dir() {
        final File[] fs = dir.listFiles();
        if (fs != null)
            for (File f : fs)
                f.delete();
        dir.delete();
    }

    static boolean recording_goes_on(long usable) throws Exception {
        final Method m = bluetooth_gnss_service.class.getDeclaredMethod("rx_log_space_ok", long.class);
        m.setAccessible(true);
        return (Boolean) m.invoke(null, usable);
    }

    static test_shell_calls.answer write_log(test_shell_calls.fake_host h, String b64) throws Exception {
        return test_shell_calls.call(h, "file_write",
                test_shell_calls.args("dir", "share_tmp", "name", "bluetooth_gnss_log.txt.gz", "b64", b64, "append", false));
    }

    @Test
    public void f1_a_small_file_is_made_for_sharing_on_a_phone_with_little_space_and_no_recording() throws Exception {
        final test_shell_calls.fake_host h = new test_shell_calls.fake_host();
        assertTrue("premise: no recording is open", h.busy_names("log").isEmpty());
        // a packed log of 100 KB, as the Log page writes it (pages/log.js gzipTrace)
        final String b64 = Base64.getEncoder().encodeToString(new byte[100_000]);
        h.dirs.put("share_tmp", new disk(dir, 900 * MB));
        assertEquals("premise: taken when there is much room", null, write_log(h, b64).code);
        h.dirs.put("share_tmp", new disk(dir, 240 * MB));
        assertEquals("240 MB free, no recording, a 100 KB file to share (null = written)", null, write_log(h, b64).code);
        assertEquals(100_000, new File(dir, "bluetooth_gnss_log.txt.gz").length());
    }

    @Test
    public void f2_a_geoid_import_leaves_the_running_recording_the_room_it_stops_without() throws Exception {
        // a good GTX of 16 MB: 2000 x 2000 points, 1 minute
        final int n = 2000;
        final ByteBuffer b = ByteBuffer.allocate(geoid_grid.HEADER_BYTES + 4 * n * n);
        b.putDouble(0).putDouble(100).putDouble(1 / 60.0).putDouble(1 / 60.0).putInt(n).putInt(n);
        final byte[] gtx = b.array();
        final String[] why = {null};
        assertNotNull("premise: the file is a good model: " + why[0], geoid_grid.header(gtx, gtx.length, why));
        final disk d = new disk(dir, 210 * MB);
        assertTrue("premise: before the import the recording has its room", recording_goes_on(d.getUsableSpace()));
        final geoid_grid.header h = geoid_grid.install(new ByteArrayInputStream(gtx), d, why);
        assertTrue("the import was " + (h != null ? "taken" : "refused (" + why[0] + ")") + " and leaves " + d.getUsableSpace() / MB
                + " MB: the recording that runs is ended under 200 MB (\"Logging stopped: storage almost full\")", recording_goes_on(d.getUsableSpace()));
    }
}
