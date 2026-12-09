package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;

/*
 * Review round R20, reviewer A (truthful text). R20-A5: the Corrections section says
 * "Saved to a file: Yes, with the recording" from ntrip_status' rec_rtcm; while the recording
 * is paused rtcm_rec() writes nothing, so the answer must be false then.
 */
public class test_review_r20a {
    @Test
    public void r20_a5_corrections_are_not_reported_as_saved_while_the_recording_is_paused() throws Exception {
        final File dir = Files.createTempDirectory("r20a_rec").toFile();
        final test_wp14.svc14 s = test_wp14.svc();
        try {
            s.logfile_folder = dir;
            final byte[] b = test_wp14.msm(1077, 2);
            s.m_rec_rtcm = true;
            s.m_rec_stamp = "2026-12-09_10-00-00";
            s.logfile_rx = new File(dir, "2026-12-09_10-00-00_rx.txt");
            s.m_log_bt_rx_fos = new FileOutputStream(s.logfile_rx);
            s.rtcm_rec(b);
            final File f = new File(dir, "2026-12-09_10-00-00_rtcm.bin");
            assertEquals("premise: recording, corrections are saved and reported so", Boolean.TRUE, s.ntrip_status().get("rec_rtcm"));
            final long len = f.length();
            assertEquals("premise: one frame written", b.length, len);
            s.m_rec_paused = true;
            s.rtcm_rec(b);
            assertEquals("premise: a paused recording saves no corrections", len, f.length());
            assertEquals("corrections reported as saved while the recording is paused", Boolean.FALSE, s.ntrip_status().get("rec_rtcm"));
            s.m_rec_paused = false;
            s.rtcm_rec(b);
            assertEquals(2 * len, f.length());
            assertEquals("saved again after resume", Boolean.TRUE, s.ntrip_status().get("rec_rtcm"));
        } finally {
            s.close_log_files();
            final File[] l = dir.listFiles();
            if (l != null)
                for (File x : l)
                    x.delete();
            dir.delete();
        }
    }
}
