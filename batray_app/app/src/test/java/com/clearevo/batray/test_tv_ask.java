// BatRay for Android, (C) Kasidit Yusuf - GPL v2
package com.clearevo.batray;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

/** A viewer's TV request comes sealed with the share key; one sealed with another key is nobody's. */
public class test_tv_ask {
    static final String KEY = "AAECAwQFBgcICQoLDA0ODw", OTHER = "AQECAwQFBgcICQoLDA0ODw";

    static JSONObject ask(String key, String text) throws Exception {
        return new JSONObject().put("type", "tv-req").put("from", "v1").put("b", String.valueOf(native_bms.seal(key, new byte[12], text)));
    }

    @Test
    public void a_request_is_opened_with_the_key() throws Exception {
        final JSONObject m = ask(KEY, "{\"k\":\"tv-req\",\"v\":{\"act\":\"start\",\"nonce\":\"n1\"}}");
        assertTrue(relay_logic.open_tv(m, KEY));
        assertEquals("start", m.getJSONObject("v").getString("act"));
        assertEquals("v1", m.getString("from"));
        assertFalse(m.has("b"));
    }

    @Test
    public void anything_else_is_not() throws Exception {
        assertFalse(relay_logic.open_tv(ask(OTHER, "{\"k\":\"tv-req\",\"v\":{\"act\":\"start\"}}"), KEY));
        assertFalse(relay_logic.open_tv(ask(KEY, "{\"k\":\"data\",\"v\":{\"act\":\"start\"}}"), KEY));
        assertFalse(relay_logic.open_tv(ask(KEY, "not json"), KEY));
        assertFalse(relay_logic.open_tv(new JSONObject().put("type", "tv-req").put("b", "%%%"), KEY));
        assertFalse(relay_logic.open_tv(new JSONObject().put("type", "tv-req"), KEY));
    }
}
