package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;

import java.io.ByteArrayOutputStream;

import org.junit.Test;

// Review round R7-A: what the recording card says must be what the files hold.
public class test_review_r7a {

    static String rows(test_review_r3a.svc_clock svc, String source, boolean demo_mock) throws Exception {
        final ByteArrayOutputStream csv = new ByteArrayOutputStream();
        test_review_ux3.set(svc, "m_source", source);
        svc.m_demo_mock = demo_mock;
        svc.m_log_bt_rx_csv_fos = csv;
        for (int i = 0; i < 3; i++) {
            svc.now_ns += 1_000_000_000L;
            svc.onPositionUpdate(test_review_r3a.epoch(true));
        }
        svc.onPositionUpdate(test_review_r3a.epoch(false)); // a void epoch is no row
        return csv.toString("US-ASCII");
    }

    static int count(String csv) {
        return csv.isEmpty() ? 0 : csv.split("\n").length;
    }

    // R7-A3 bluetooth_gnss_service.java setMock.
    // A DEMO replay shown here only (the default DEMO) with recording on: the card says
    // "Recording", the Positions file is created with its header, and setMock returned before
    // the row was written - the positions file stayed empty for the whole replay and a GPX made
    // from it has no point. With "Send positions to Android" off the rows are written (R2-C1).
    @Test
    public void r7a3_an_unmocked_demo_records_its_positions() throws Exception {
        final test_review_r3a.svc_clock svc = test_review_r5a.sending_svc();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            final String real = rows(svc, bluetooth_gnss_service.SOURCE_BT, false);
            assertEquals("premise: a receiver's valid fixes are rows: " + real, 3, count(real));

            final String demo = rows(svc, bluetooth_gnss_service.SOURCE_DEMO, false);
            assertEquals("the replay's valid fixes are rows: " + demo, 3, count(demo));
            for (String row : demo.split("\n")) {
                final String[] f = row.split(",");
                assertEquals(row, 13, f.length);
                assertEquals("the replay's own position, nothing applied", 48.1, Double.parseDouble(f[1]), 1e-9);
                assertEquals(11.5, Double.parseDouble(f[2]), 1e-9);
            }
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }

    // negative: not recording (no file open) writes nothing and does not throw; paused writes nothing
    @Test
    public void r7a3_no_row_when_not_recording_or_paused() throws Exception {
        final test_review_r3a.svc_clock svc = test_review_r5a.sending_svc();
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_DEMO);
        svc.m_demo_mock = false;
        svc.m_log_bt_rx_csv_fos = null;
        svc.onPositionUpdate(test_review_r3a.epoch(true));
        final ByteArrayOutputStream csv = new ByteArrayOutputStream();
        svc.m_log_bt_rx_csv_fos = csv;
        svc.m_rec_paused = true;
        svc.onPositionUpdate(test_review_r3a.epoch(true));
        assertEquals(csv.toString("US-ASCII"), 0, csv.size());
    }
}
