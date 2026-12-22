package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.test_review_round1;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;

/**
 * Final review round 5 (reviewer Fable): the Java shell, the service and the boundaries.
 *
 * F1  A share started while no receiver is connected ends as soon as the screen is hidden. MainActivity binds the
 * service at every onStart (BIND_AUTO_CREATE) and unbinds at onStop; a service that was only bound (never started:
 * no session) is destroyed by Android at that unbind, and bluetooth_gnss_service.onDestroy() stops the share
 * ("service ended") whether or not the service ever had a session. The Share page offers Start with no session, and
 * its own "Share link" button opens another app over the screen: the person starts sharing, sends the link, comes
 * back to connect the receiver - and the share is off, the viewer reads "sharing stopped" for good.
 *
 * F2  An intent from any other app turns on "send the DEMO replay to Android as the phone's position" without the
 * person: bluetooth.CONNECT (MainActivity and StartConnectionReceiver are exported) takes "source" and "demo_mock"
 * from its config extra (Util.apply_connect_overrides: every BT_CONNECT_ARGS key). In the app that switch is set
 * only after its own warning dialog, and a settings file or a device manager's configuration lists it as risky
 * and asks; the intent asks nobody. The replayed file (the bundled track, or one the sender names with demo_uri)
 * then is what Google Maps and every other app get as the location.
 */
public class test_review_final5_fable {
    final test_share h = new test_share();

    @Before
    public void setup() throws Exception {
        h.setup();
    }

    @After
    public void tear() throws Exception {
        h.tear();
    }

    @Test
    public void f1_a_share_started_without_a_session_outlives_the_bound_only_service_the_hidden_screen_lets_go() throws Exception {
        assumeTrue("the engine over JNI (cargo build --release in rust/)", test_share.native_loaded());
        h.use_relay();
        share_store.update(h.dir, (x) -> share_store.with_consent(x, true));
        // the Share page's Start with no receiver connected: no Connect was tapped, the service was never started
        assertEquals(share_sender.STARTED, share_sender.start(h.dir, null));
        assertTrue("premise: live", test_share.wait_for(() -> "live".equals(share_sender.status(h.dir).optString("state")), 10_000));
        // the service MainActivity's onStart bound into being (BIND_AUTO_CREATE): no onStartCommand ever ran on it
        final bluetooth_gnss_service bound_only = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        // the screen is hidden (the share sheet's app, Home): onStop unbinds, Android destroys the bound-only service
        try {
            bound_only.onDestroy();
        } catch (Throwable android_stub) {
            // the rest of onDestroy needs a phone; what it does to the share came first
        }
        Thread.sleep(1500); // a stop would be through by now (a read tick is 500 ms)
        final String state = share_sender.status(h.dir).optString("state");
        assertTrue("the share the person started goes on while the app is behind another one; state: " + state, share_sender.running());
        assertEquals("live", state);
        assertEquals("no close frame: the viewer still gets the phone", 0, h.r.closes.get());
    }

    @Test
    public void f2_another_apps_connect_intent_cannot_turn_on_sending_the_demo_replay_as_the_position() throws Exception {
        // what the last Connect tap saved: a real receiver, the DEMO never sent to Android
        final HashMap<String, Object> saved = new HashMap<>();
        saved.put("bdaddr", "00:11:22:33:44:55");
        saved.put("source", "bt");
        saved.put("demo_mock", false);
        // bluetooth.CONNECT's config extra, from any app on the phone (no permission needed)
        Util.apply_connect_overrides(saved, new JSONObject("{source:\"demo\", demo_mock:true}"));
        assertNotEquals("the intent may start a DEMO replay, but not make it the phone's position: only the person's own"
                + " tick (after the warning) sets demo_mock", true, saved.get("demo_mock"));
        assertFalse("nor as text", "true".equalsIgnoreCase(String.valueOf(saved.get("demo_mock"))));
    }
}
