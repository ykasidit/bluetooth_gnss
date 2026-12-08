package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.Arrays;
import java.util.List;

// Review round 6, reviewer B (Dec 2026).
public class test_review_r6b {

    // R6-B2 bluetooth_gnss_service.java session_info().
    // The Recorded files page learned the open files only from position events; over a lost link
    // (files kept for auto-reconnect) there is none and it offered them for deletion. The session
    // now names them itself, and only while they are open.
    @Test
    public void r6b2_session_info_names_the_open_files_only_while_recording() throws Exception {
        final test_review_r3a.svc_clock svc = test_review_r4a.service();
        assertEquals("not recording: no open file", 0, ((List<?>) svc.session_info().get("rec_files")).size());

        svc.logfile_rx = new File("/some/folder/2026-12-08_00-52-05_rx.txt");
        svc.logfile_location = new File("/some/folder/2026-12-08_00-52-05_location.csv");
        assertEquals("names left from a closed recording are not open files", 0, ((List<?>) svc.session_info().get("rec_files")).size());

        test_review_ux3.set(svc, "m_log_bt_rx_fos", new ByteArrayOutputStream());
        svc.rec_link_lost(); // the link dropped with auto-reconnect on: the files stay open
        final List<?> open = (List<?>) svc.session_info().get("rec_files");
        assertEquals("names only, never the folder", Arrays.asList("2026-12-08_00-52-05_rx.txt", "2026-12-08_00-52-05_location.csv"), open);
        assertTrue(svc.rec_pause(true));
        assertEquals("paused: still open", 2, ((List<?>) svc.session_info().get("rec_files")).size());

        svc.close_log_files(); // give-up or Disconnect
        assertEquals(0, ((List<?>) svc.session_info().get("rec_files")).size());
    }
}
