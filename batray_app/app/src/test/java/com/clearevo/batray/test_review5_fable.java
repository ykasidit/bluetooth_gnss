// BatRay for Android, (C) Kasidit Yusuf - GPL v2
package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.clearevo.libbluetooth_gnss_service.Log;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/** Review round 5 (Fable): the seam between the BatRay page and the app's service (0.2.0). One failing test per finding. */
public class test_review5_fable {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();
    test_relay.server sv;
    relay.job j;

    @Before
    public void begin() throws Exception {
        sv = new test_relay().new server();
        sv.start();
        relay.test_host = "127.0.0.1";
        relay.test_port = sv.s.getLocalPort();
        final File trace = tmp.newFile("trace.txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace);
    }

    @After
    public void end() throws Exception {
        if (j != null) {
            relay.stop(j);
            assertTrue("ends", j.ended.await(5, TimeUnit.SECONDS));
        }
        relay.test_host = null;
        sv.s.close();
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
    }

    /** A text frame of any length up to 64 KB, as a server sends it (test_relay.server.say stops at 125 bytes). */
    static void say(Socket c, String t) throws Exception {
        final byte[] b = t.getBytes(StandardCharsets.UTF_8);
        final java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        o.write(0x81);
        if (b.length < 126) {
            o.write(b.length);
        } else {
            o.write(126);
            o.write(b.length >> 8);
            o.write(b.length & 0xff);
        }
        o.write(b);
        c.getOutputStream().write(o.toByteArray());
        c.getOutputStream().flush();
    }

    // R5-1. A viewer's "Show on TV" never reaches the app. The page's viewer sends its sealed request as
    // {"type":"req","b":..} (live.js Viewer.askTv), and the relay hands the reader {"type":"req","from":..,"b":..}
    // (relay room.rs: ("req", Role::View) -> Msg { kind: "req", b, from }; its own test pins that wire text). The page's
    // reader takes exactly that (live.js: m.type === 'req' -> onReq). relay_logic.request() knows only "hist-req",
    // "tv-req" and "log-req" and looks for the text "-req" first, so the relay's message is nobody's: the page in the app
    // is never asked (state.tv stays empty), and with the page closed the viewer is not even told why not - its button
    // waits out its 20 s and says the reader gave no answer. test_tv_ask builds its requests with type "tv-req", which
    // no relay sends. Here: the fake relay sends the real wire message over the share's socket.
    @Test
    public void r5_1_a_viewers_tv_request_as_the_relay_sends_it_reaches_the_app() throws Exception {
        final List<JSONObject> asked = new CopyOnWriteArrayList<>();
        j = relay.start(tmp.getRoot(), "Sea hut", new relay.source() {
            @Override
            public List<relay_logic.pack> packs() {
                return List.of(new relay_logic.pack(0, 0, "NMC", true, "{\"ok\":true,\"soc\":55,\"packV\":51.8,\"current\":-10}", null, null, System.currentTimeMillis(), 0, 0, ""));
            }

            @Override
            public JSONObject facts() {
                return test_rules.PH;
            }

            @Override
            public void asked(relay.job from_job, JSONObject m) {
                asked.add(m);
            }
        });
        test_link.until("the share's socket", () -> sv.open.size() == 1 && sv.got.size() >= 1);
        final String key = store.share(store.load(tmp.getRoot())).getString("key");
        final String sealed = native_bms.seal(key, new byte[12], "{\"k\":\"tv-req\",\"p\":{\"id\":\"*\",\"name\":\"*\"},\"t\":" + System.currentTimeMillis() + ",\"v\":{\"act\":\"start\",\"nonce\":\"n1abcdefgh\"}}");
        assertNotNull(sealed);
        final String wire = "{\"type\":\"req\",\"from\":\"v5\",\"b\":\"" + sealed + "\"}"; // room.rs: only the ciphertext and the sender go along
        assertNotNull("the relay's message for a viewer's sealed request is read as a request", relay_logic.request(wire));
        say(sv.open.get(0), wire);
        test_link.until("the request reaches the watch (and so the page, or the answer why not)", () -> !asked.isEmpty());
        final JSONObject v = asked.get(0).optJSONObject("v");
        assertNotNull("opened with the share key: " + asked.get(0), v);
        assertEquals("start", v.getString("act"));
        assertEquals("v5", asked.get(0).getString("from"));
    }

    // R5-2. "Reset settings" in the app switches this phone's notifications off. The page clears its own keys and pushes
    // what is left (app.js resetSettings -> native.js pushSettings -> native-logic.js settingsCalls: ['alerts', {v: {}}]);
    // shell_calls.change keeps that {} as the alert settings, and alerts.settings() fills an EXISTING object from the
    // core's defaults, where channels.chrome (a browser's permission) is false. A fresh install, and 0.1.x, have it
    // on ("Notifications of this phone are on until switched off"): after a reset the app watches and tells nobody.
    @Test
    public void r5_2_reset_settings_leaves_the_phones_notifications_as_a_new_install_has_them() throws Exception {
        final File d = tmp.newFolder("cfg");
        assertTrue("a new install notifies on this phone", alerts.settings(store.load(d)).getJSONObject("channels").getBoolean("chrome"));
        assertNotNull(shell_calls.change(d, "alerts", new JSONObject("{\"v\":{}}"))); // what the page pushes after Reset settings
        assertTrue("after Reset settings too", alerts.settings(store.load(d)).getJSONObject("channels").getBoolean("chrome"));
    }
}
