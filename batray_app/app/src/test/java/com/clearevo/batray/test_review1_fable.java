package com.clearevo.batray;

import static org.junit.Assert.assertEquals;

import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.Method;

/** Review round 1 (Fable): what a JVM can reach of the Android boundary. Each test fails until its finding is fixed. */
public class test_review1_fable {
    static JSONObject card(long errors, long age_ms) throws Exception {
        final long now = 10_000_000;
        final bms_link.view v = new bms_link.view("reading", 0, link_logic.NONE, "{\"ok\":true,\"soc\":100,\"errors\":" + errors + "}", null, null, now - age_ms, 0, 0, 0, "", true);
        final Method live = shell_calls.class.getDeclaredMethod("live", JSONObject.class, bms_link.view.class, long.class, String.class);
        live.setAccessible(true);
        final JSONObject o = new JSONObject();
        live.invoke(null, o, v, now, null);
        return o;
    }

    // F5. The card's red line "BMS: ..." (main.js showCard, from shell_calls.live "faults") is made from every bit of the
    // BMS's line, while the alert rule leaves out what alert_logic.NOT_FAULTS calls news: "fully charged" (bit 4), the
    // GPS module (18, 28) and the password reminder (19), which the owner's own pack has set for good (BatRay 0.9.90
    // note). So a healthy, full battery stands on the screen with an alarm that no alert ever told, for as long as the
    // bit is set: the one line a person looks at to see that something is wrong is always on.
    @Test
    public void f5_news_of_the_bms_is_not_shown_as_its_alarm() throws Exception {
        assertEquals("the password reminder and 'fully charged' are no alarm", "", card(1L << 19 | 1L << 4, 1000).optString("faults"));
        assertEquals("a fault is still told", "Cell voltage too low", card(1L << 11 | 1L << 19, 1000).optString("faults"));
    }
}
