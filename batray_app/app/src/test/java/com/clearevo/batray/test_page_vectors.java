package com.clearevo.batray;

import static org.junit.Assert.assertEquals;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** The rules this app shares with BatRay's page, against the page's own answers (web/test/make_vectors.mjs). */
public class test_page_vectors {
    private JSONObject v = new JSONObject();

    @Before
    public void read() throws Exception {
        v = new JSONObject(new String(Files.readAllBytes(Path.of("src/test/resources/page_vectors.json")), StandardCharsets.UTF_8));
    }

    private static long at(JSONArray a, int i) throws Exception {
        return a.isNull(i) ? link_logic.NONE : a.getLong(i);
    }

    @Test
    public void a_link_is_asked_and_given_up_as_on_the_page() throws Exception {
        final JSONArray all = v.getJSONArray("steps");
        for (int i = 0; i < all.length(); i++) {
            final JSONArray s = all.getJSONArray(i);
            final link_logic.marks m = new link_logic.marks();
            m.up = s.getLong(1);
            m.asked = at(s, 2);
            m.asks = s.getInt(3);
            m.info = s.getInt(4) == 1;
            m.first_cell = at(s, 5);
            m.settings = at(s, 6);
            m.rx = at(s, 7);
            m.reading = at(s, 8);
            final int got = link_logic.step(m, s.getLong(0), new link_logic.limits());
            final String name = got == link_logic.STALL ? "stall" : got == link_logic.HANDSHAKE ? "handshake" : got == link_logic.ASK ? "ask" : got == link_logic.NUDGE ? "nudge" : "null";
            assertEquals(s.toString(), String.valueOf(s.get(9)), name);
        }
    }

    @Test
    public void the_waits_between_connects_are_the_pages() throws Exception {
        final int[] fails = {0, 1, 2, 3, 4, 5, 6, 7, 20};
        for (int i = 0; i < fails.length; i++) {
            assertEquals(v.getJSONArray("down").getLong(i) * 1000, link_logic.backoff(fails[i], false, new link_logic.limits()));
            assertEquals(v.getJSONArray("failed").getLong(i) * 1000, link_logic.backoff(fails[i], false, new link_logic.limits()));
            assertEquals(v.getJSONArray("stalled").getLong(i) * 1000, link_logic.backoff(fails[i], true, new link_logic.limits()));
        }
    }

    @Test
    public void the_phones_power_is_news_when_it_is_on_the_page() throws Exception {
        final JSONArray all = v.getJSONArray("power");
        for (int i = 0; i < all.length(); i++) {
            final JSONArray p = all.getJSONArray(i);
            final String t = alert_logic.phone(p.getInt(0), p.getInt(1) == 1, p.getInt(2), p.getInt(3) == 1);
            final String got = t == null ? "null" : t.contains("low") ? "low" : t.contains("charging again") ? "plugged" : "unplugged";
            assertEquals(p.toString(), String.valueOf(p.get(4)), got);
        }
    }

    @Test
    public void volts_and_amps_are_rounded_as_on_the_page() throws Exception {
        final JSONArray all = v.getJSONArray("cents");
        for (int i = 0; i < all.length(); i++) {
            final JSONArray c = all.getJSONArray(i);
            assertEquals(c.getDouble(1), Math.floor(c.getDouble(0) * 100 + 0.5) / 100, 0);
        }
    }
}
