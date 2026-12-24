package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.test_review_live1_opus;

import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

/*
 * Live data review round 1, reviewer Opus, O1. A DEMO shown on this phone only is never shared; share_sender.serve moves
 * live_after past its lines ("not for the viewers later either"). But "live0" (a viewer opens Live data) sets live_after
 * back to job.live_floor, which stays where the share started: every viewer who opens Live data after the DEMO gets the
 * DEMO's lines, with positions, as this phone's receiver.
 */
public class test_review_live1_opus_share {
    @Test
    public void o1_lines_of_a_demo_shown_here_only_never_go_to_a_viewer_who_opens_live_data_later() throws Exception {
        assumeTrue("the engine over JNI (cargo build --release in rust/)", test_share.native_loaded());
        final test_share t = new test_share();
        t.setup();
        final bluetooth_gnss_service was = bluetooth_gnss_service.curInstance;
        try {
            bluetooth_gnss_service.curInstance = null;
            t.use_relay();
            share_store.update(t.dir, (x) -> share_store.with_consent(x, true));
            assertEquals(share_sender.STARTED, share_sender.start(t.dir, "Field van"));
            assertTrue(test_share.wait_for(() -> "live".equals(share_sender.status(t.dir).optString("state")), 5000));
            final String key = share_store.load(t.dir).key;
            bluetooth_gnss_service.curInstance = test_review_live1_opus.demo_local_svc();
            Thread.sleep(1200); // the loop sees the DEMO
            test_share.feed("GNGGA,090000.00,1111.1111,N,02222.2222,E,1,09,0.80,312.3,M,-39.1,M,,");
            Thread.sleep(1200); // ... and moves past its line
            bluetooth_gnss_service.curInstance = null; // the DEMO is over
            Thread.sleep(600);
            test_share.feed("GNGGA,101500.00,1846.1234,N,09859.4321,E,1,09,0.80,312.3,M,-39.1,M,,");
            t.r.ask("v7", "live0");
            assertTrue(test_share.wait_for(() -> {
                try {
                    return !t.r.live(key).isEmpty();
                } catch (Exception e) {
                    return false;
                }
            }, 5000));
            final List<JSONObject> live = t.r.live(key);
            assertTrue("premise: the receiver's own line comes: " + live, live.toString().contains("1846.1234"));
            assertTrue("a DEMO line shown on the phone only went to the viewer: " + live, !live.toString().contains("1111.1111"));
        } finally {
            bluetooth_gnss_service.curInstance = was;
            t.tear();
        }
    }
}
