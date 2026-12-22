package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.test_review_round1;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.net.Socket;
import java.util.ArrayList;

/**
 * Final review round 9 (reviewer Fable): the Java shell, the service and the seams.
 *
 * F1  A share started while no session runs still ends when the screen is hidden, once the service has had any
 * start in its life (final 5 F1 was fixed only for a service that never had one). MainActivity keeps the service
 * bound while it is on screen, so the instance outlives the session: after the person's Disconnect (stopService on
 * a bound service destroys nothing), after a connect that failed without auto-reconnect and after the idle stop
 * (stopSelf, R37-2) the same instance lives on with m_last_start_id still that start's id - nothing ever puts it
 * back. The person then taps Share live > Start with no receiver connected (the Share page offers it; Disconnect
 * had ended the earlier share), taps "Share link", and the messenger covers the screen: onStop unbinds, Android
 * destroys the service, and onDestroy's test "m_last_start_id > 0" stops the share ("service ended") and replaces
 * the relay's kept view with "sharing stopped". Back in the app the Share page says off; the link just sent shows
 * a stopped share.
 *
 * F2  A running share throws its room and key away - the link the person sent stops working - when the relay
 * answers ONE room check with an error while the share reconnects. share_sender.run() calls room() at every pass
 * of its loop, so after each lost socket (a tunnel, a cell change, a relay restart) it asks GET /room/<id> again
 * and takes any answer that is not 2xx (500, 503, 429 ...) as "the room is gone": POST /room, a new key, saved
 * over the old one. BatRay's Publisher, which the sender says it follows ("as BatRay's Publisher.start"), checks
 * the earlier room once, in start(); its run loop reopens the socket of the room it has for as long as the share
 * runs (clearevo_online_tools public/batray/live.js run()). On the relay GET /room/<id> is the one room's Durable
 * Object and POST /room makes another one, so an error of that one object (reset by a relay deploy - which is
 * also what closed the socket - or a storage hiccup) is answered 500 while the POST beside it succeeds. The page
 * then shows another link without a word; everyone who has the link the person sent sees the last retained
 * state and "offline" for the rest of the trip.
 */
public class test_review_final9_fable {
    final test_share h = new test_share();

    @Before
    public void setup() throws Exception {
        h.setup();
    }

    @After
    public void tear() throws Exception {
        h.tear();
    }

    static void set(Object o, String field, Object v) throws Exception {
        final Field f = bluetooth_gnss_service.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(o, v);
    }

    @Test
    public void f1_a_share_started_after_the_session_ended_outlives_the_service_the_hidden_screen_lets_go() throws Exception {
        assumeTrue("the engine over JNI (cargo build --release in rust/)", test_share.native_loaded());
        h.use_relay();
        share_store.update(h.dir, (x) -> share_store.with_consent(x, true));
        // the service the screen keeps bound: it had a session (onStartCommand: m_last_start_id = startId, m_started),
        // which ended - the person's Disconnect, or a failed connect and the idle stop 10 s later (m_started false).
        // The bound instance is not destroyed by stopService / stopSelf, and no path resets m_last_start_id
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        set(svc, "m_last_start_id", 1);
        set(svc, "m_started", false);
        // Disconnect ended whatever share ran with the session (user_stop); now, no session: Share live > Start
        bluetooth_gnss_service.user_stop();
        assertTrue("premise: no share runs after the Disconnect", share_sender.await_end(5000));
        assertEquals(share_sender.STARTED, share_sender.start(h.dir, null));
        assertTrue("premise: live", test_share.wait_for(() -> "live".equals(share_sender.status(h.dir).optString("state")), 10_000));
        // "Share link" opens another app over the screen: onStop unbinds, Android destroys the service
        try {
            svc.onDestroy();
        } catch (Throwable android_stub) {
            // the rest of onDestroy needs a phone; what it does to the share came first
        }
        Thread.sleep(1500); // a stop would be through by now (a read tick is 500 ms)
        final String state = share_sender.status(h.dir).optString("state");
        assertTrue("a share the person started with no session goes on while the app is behind another one, whatever"
                + " sessions the bound service had before; state: " + state, share_sender.running());
        assertEquals("live", state);
        assertEquals("no close frame: the viewer still gets the phone", 0, h.r.closes.get());
    }

    @Test
    public void f2_a_running_share_keeps_its_link_when_one_room_check_is_answered_with_an_error_at_a_reconnect() throws Exception {
        assumeTrue("the engine over JNI (cargo build --release in rust/)", test_share.native_loaded());
        h.use_relay();
        share_store.update(h.dir, (x) -> share_store.with_consent(x, true));
        assertEquals(share_sender.STARTED, share_sender.start(h.dir, null));
        assertTrue("premise: live", test_share.wait_for(() -> "live".equals(share_sender.status(h.dir).optString("state")), 10_000));
        final String link = share_sender.status(h.dir).optString("link");
        final String key = share_store.load(h.dir).key;
        assertTrue("premise: the link the person sends", link.contains("#k="));
        assertEquals("premise: one room was made, at the start", 1, h.r.requests.stream().filter((q) -> q.startsWith("POST /batray/api/room ")).count());
        // the relay restarts (a deploy): every socket closes, and for a moment the room's object answers 500
        h.r.get_status = 500;
        synchronized (h.r.open) {
            for (Socket c : new ArrayList<>(h.r.open))
                c.close();
        }
        // the sender waits 4 s and comes back: its room check gets the one bad answer
        assertTrue("premise: the share reconnects", test_share.wait_for(() -> h.r.sockets.get() >= 2, 15_000));
        h.r.get_status = 200;
        assertTrue("premise: live again", test_share.wait_for(() -> "live".equals(share_sender.status(h.dir).optString("state")), 10_000));
        assertEquals("a running share made no second room: the socket of the room it has is reopened (BatRay live.js run())",
                1, h.r.requests.stream().filter((q) -> q.startsWith("POST /batray/api/room ")).count());
        assertEquals("the key in the link the person sent is still the share's key", key, share_store.load(h.dir).key);
        assertEquals("the page shows the link that was sent", link, share_sender.status(h.dir).optString("link"));
    }
}
