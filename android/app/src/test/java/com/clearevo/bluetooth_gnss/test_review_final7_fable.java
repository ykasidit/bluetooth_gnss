package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;

import org.junit.Test;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.Base64;

/**
 * Final review round 7 (reviewer Fable): the Java shell and the Rust glue.
 *
 * F1  A file the page makes for sharing may take the storage below the floor the running recording stops at.
 * shell_files.write (final 6: files up to 2 GiB) refuses a write only when it would leave under
 * shell_logic.WRITE_FREE_MIN = 50 MiB free; the page asks for 3 x the positions' size before it starts
 * (panels/pages/recorded.js), which is about what the GPX takes. The made file is written into share_tmp, a
 * folder of the recordings' own folder (shell_android.dir: Log.getLogsDir), and stays there until the next
 * share or the app's next start (track-files.js clearShareTmp: "never right after one"). The service ends a
 * recording for good - every file of it closed, "Logging stopped: storage almost full", no reopen at a
 * reconnect - at its next megabyte once that folder has under MIN_FREE_BYTES_FOR_RX_LOG = 200 MB free
 * (bluetooth_gnss_service.log_bt_rx). So with a recording running, "Share" of earlier recordings as GPX on a
 * phone or tablet with little room (free between about 3 x and the GPX + 200 MB: 100 MB of CSV and 400 MB free
 * do it) ends today's recording, although the phone had room for it before the share and has again once
 * share_tmp is emptied. Until final 6 a made file ended at 64 MiB; now one file can take 2 GiB down to 50 MiB.
 * The test is one accepted write on a folder that still had the recording's room: after it the recording's own
 * rule says "stop".
 */
public class test_review_final7_fable {

    /** A folder whose free space the test names (the disk the recordings and share_tmp share). */
    static final class disk extends File {
        long free;

        disk(File dir, long free) {
            super(dir.getPath());
            this.free = free;
        }

        @Override
        public long getUsableSpace() {
            return free;
        }
    }

    static boolean recording_goes_on(long usable) throws Exception {
        final Method m = bluetooth_gnss_service.class.getDeclaredMethod("rx_log_space_ok", long.class);
        m.setAccessible(true);
        return (Boolean) m.invoke(null, usable);
    }

    @Test
    public void f1_a_made_share_file_leaves_the_running_recording_the_room_it_stops_without() throws Exception {
        final File dir = Files.createTempDirectory("final7_f1").toFile();
        try {
            // 1 MiB of GPX text, as the page writes it (track-files.js WRITE_AT), into share_tmp beside the recordings
            final byte[] piece = new byte[1 << 20];
            java.util.Arrays.fill(piece, (byte) 'x');
            final String b64 = Base64.getEncoder().encodeToString(piece);
            // the recordings' disk has just over the room a recording needs: a megabyte more
            final disk share_tmp = new disk(dir, 200_000_000L + 1_000_000L);
            assertTrue("premise: before the share the running recording has its room", recording_goes_on(share_tmp.free));
            final shell_files.outcome o = shell_files.write(share_tmp, "2026-12-21_track.gpx", b64, true);
            if (o.code == null)
                share_tmp.free -= piece.length; // the piece is on the disk now
            else
                assertEquals("premise: the only refusal is the storage", shell_logic.E_IO, o.code);
            assertTrue("the room left on the recordings' disk by a made share file (" + share_tmp.free / 1_000_000 + " MB; the write was "
                    + (o.code == null ? "taken" : "refused") + "): the recording that runs stops under 200 MB (\"Logging stopped: storage almost"
                    + " full\") and is not opened again in this session", recording_goes_on(share_tmp.free));
        } finally {
            final File[] fs = dir.listFiles();
            if (fs != null)
                for (File f : fs)
                    f.delete();
            dir.delete();
        }
    }
}
