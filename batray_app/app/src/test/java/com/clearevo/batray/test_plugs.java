package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.DataInputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** The three kinds of smart plug answer through the app's own library. What they say is tested in Rust (smart_home). */
public class test_plugs {
    static JSONObject step(int id, String in, long now) throws Exception {
        return plugs.tuya_step(id, new JSONObject().put("in", in).put("now", now).put("t", 1_798_600_000L));
    }

    @Test
    public void shelly() throws Exception {
        final JSONObject q = (JSONObject) plugs.ask("shelly_set", 2, 0, true);
        assertEquals("/rpc", q.getString("path"));
        assertTrue(q.getJSONObject("body").getJSONObject("params").getBoolean("on"));
        final JSONArray s = (JSONArray) plugs.ask("shelly_state", new JSONObject("{\"switch:0\":{\"id\":0,\"output\":true,\"apower\":8.9}}"));
        assertEquals(8.9, s.getJSONObject(0).getDouble("w"), 0);
        refused(() -> plugs.ask("shelly_set", 2, 0, null));
    }

    @Test
    public void sonoff() throws Exception {
        final String iv = Base64.getEncoder().encodeToString(new byte[16]);
        final JSONObject dev = new JSONObject().put("id", "10010afa40").put("sealed", true);
        final JSONObject b = ((JSONObject) plugs.ask("sonoff_ask", dev, "a device key", iv, new JSONObject().put("on", true))).getJSONObject("body");
        final JSONObject r = (JSONObject) plugs.ask("sonoff_found", new JSONObject().put("id", "10010afa40").put("encrypt", "true").put("iv", iv).put("data1", b.getString("data")), "a device key");
        assertTrue("what is sealed opens again", r.getJSONObject("state").getJSONArray("switches").getJSONObject(0).getBoolean("on"));
        refused(() -> plugs.ask("sonoff_ask", dev, "", iv, new JSONObject()));
    }

    @Test
    public void tuya_over_a_socket() throws Exception {
        final JSONObject cfg = new JSONObject().put("id", "bf0000000000000000test").put("key", "0123456789abcdef").put("version", "3.3");
        assertFalse(plugs.tuya_open(1, new JSONObject().put("id", "x").put("key", "short").put("version", "3.3")));
        refused(() -> step(1, "tick", 0));
        assertTrue(plugs.tuya_open(1, cfg));
        assertTrue(step(1, "tick", 0).getBoolean("dial"));
        try (ServerSocket l = new ServerSocket(0, 1, InetAddress.getLoopbackAddress()); Socket me = new Socket(l.getInetAddress(), l.getLocalPort()); Socket plug = l.accept()) {
            me.setSoTimeout(5000);
            plug.setSoTimeout(5000);
            assertEquals("ready", step(1, "connected", 1).getJSONArray("events").getJSONObject(0).getString("k"));
            me.getOutputStream().write(Base64.getDecoder().decode(step(1, "query", 2).getJSONArray("tx").getString(0)));
            final byte[] h = new byte[16];
            new DataInputStream(plug.getInputStream()).readFully(h);
            assertArray(new byte[] {0, 0, 0x55, (byte) 0xaa}, Arrays.copyOf(h, 4));
            assertEquals("it asks for the state", 10, h[11]);
            plug.getOutputStream().write(STATUS); // made by tinytuya
            final byte[] b = new byte[STATUS.length];
            final InputStream in = me.getInputStream();
            new DataInputStream(in).readFully(b);
            final JSONObject e = plugs.tuya_step(1, new JSONObject().put("in", "rx").put("b64", Base64.getEncoder().encodeToString(b)).put("now", 3)).getJSONArray("events").getJSONObject(0);
            assertEquals("dps", e.getString("k"));
            assertTrue(e.getJSONObject("dps").getBoolean("1"));
        }
        assertEquals("lost", step(1, "closed", 4).getJSONArray("events").getJSONObject(0).getString("k"));
        native_bms.tuya_close(1);
        refused(() -> step(1, "tick", 5));
    }

    interface asked {
        Object run() throws Exception;
    }

    static void refused(asked a) throws Exception {
        final Object r;
        try {
            r = a.run();
        } catch (IllegalArgumentException e) {
            return;
        }
        fail("not refused: " + r);
    }

    static void assertArray(byte[] want, byte[] got) {
        assertEquals(Arrays.toString(want), Arrays.toString(got));
    }

    static final byte[] STATUS = java.util.HexFormat.of().parseHex("000055aa000000020000000a0000006c00000000ad463bf2ffb98038ce0b3dab8e1b0313aa194e22d886d550c260e71ec84884e791fdb359eaeac89425354ca79a14a527e1128f43cd4bc1325c9efcca15bf784f85bd909cd8773e55f6c6d29dba7eaa830bd858035f0bb4b1c019fc6b18e0f91de3b945dc0000aa55");
}
