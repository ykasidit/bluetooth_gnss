package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.test_review_final14_opus;

import org.json.JSONObject;
import org.junit.Test;

import java.util.List;
import java.util.Locale;

/*
 * Final review round 14, reviewer Opus, F2 (the phone's side): Share live sends a DEMO replay's recorded positions with
 * nothing that says they are recorded. share_logic.view_for_share keeps view_v, send, mock_line, position_live, the
 * marker, the trip, the satellites and nine params; hello_json the name; none tells the session is a DEMO, so a viewer
 * of a DEMO sent to other apps reads "Sending location to your apps" / "OK - location sent" and a live phone's
 * position (public/btgnss app.js renderPhone). CLAUDE.md section 6: "Demo/simulated devices must be clearly labeled
 * DEMO/simulated - never look like real hardware data"; WP8: "labelled DEMO on status block, notification and map".
 */
public class test_review_final14_opus_share {
    @Test
    public void f2_a_shared_demo_replay_tells_the_viewer_it_is_a_demo() throws Exception {
        assumeTrue("the engine over JNI (cargo build --release in rust/)", test_share.native_loaded());
        final test_share t = new test_share();
        t.setup();
        final bluetooth_gnss_service was = bluetooth_gnss_service.curInstance;
        final boolean was_active = test_review_final14_opus.mock_active();
        try {
            bluetooth_gnss_service.curInstance = test_review_final14_opus.demo_sent_svc();
            t.use_relay();
            share_store.update(t.dir, (x) -> share_store.with_consent(x, true));
            assertEquals(share_sender.STARTED, share_sender.start(t.dir, "Field van"));
            assertTrue(test_share.wait_for(() -> t.r.texts.stream().anyMatch((x) -> x.contains("\"slot\":\"data0\"")), 5000));
            final String key = share_store.load(t.dir).key;
            final List<JSONObject> data = t.r.envelopes(key, "data0"), hello = t.r.envelopes(key, "hello");
            final JSONObject v = data.get(data.size() - 1).getJSONObject("v");
            assertEquals("premise: the viewer is told this phone sends live", "sending", v.getJSONObject("send").getString("state"));
            final String all = (data + " " + hello).toLowerCase(Locale.ROOT);
            assertTrue("nothing the viewer gets says DEMO: " + v, all.contains("demo"));
        } finally {
            bluetooth_gnss_service.curInstance = was;
            test_review_final14_opus.set_mock_active(was_active); // shared by every test of this JVM
            t.tear();
        }
    }
}
