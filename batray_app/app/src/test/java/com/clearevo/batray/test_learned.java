package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.List;

/** What a battery taught about the cut-off: from the page into the settings, from there to the viewers. */
public class test_learned {
    @Rule
    public final TemporaryFolder tmp = new TemporaryFolder();

    private static void tell(File d, String name, String a) throws Exception {
        final JSONObject r = shell_calls.change(d, name, new JSONObject(a));
        assertTrue(name, r != null && r.getBoolean("ok"));
    }

    @Test
    public void what_is_learned_reaches_the_viewers() throws Exception {
        final File d = tmp.getRoot();
        assertNull(store.cut(store.load(d)));
        tell(d, "add", "{\"name\":\"A\",\"addr\":\"C8:47:80:00:00:01\"}");
        final String id = "android-" + store.packs(store.load(d)).getJSONObject(0).getInt("id"), l = "{\"ready\":true,\"v\":46,\"soc\":17.4,\"n\":5}";
        tell(d, "cut", "{\"v\":{\"mode\":\"v\",\"pct\":10,\"v\":46}}");
        assertFalse(store.cut(store.load(d)).has("learned"));
        tell(d, "learned", "{\"id\":\"" + id + "\",\"v\":" + l + "}");
        tell(d, "learned", "{\"id\":\"android-77\",\"v\":" + l + "}"); // no such battery
        final JSONObject cut = store.cut(store.load(d));
        assertEquals("the setting stays as it was", 46, cut.getInt("v"));
        assertEquals(1, cut.getJSONObject("learned").length());
        assertEquals(17.4, cut.getJSONObject("learned").getJSONObject(id).getDouble("soc"), 0);

        final relay_logic.sent s = new relay_logic.sent();
        final JSONObject f = new JSONObject().put("ver", "0.2.4");
        assertTrue(hello(relay_logic.due(s, List.of(), f, "Hut", store.cut(store.load(d)), 0, 1000, 1_798_600_000_000L)).contains("17.4"));
        // it goes at once when it changes, not with the next ten seconds' hello
        assertEquals("", hello(relay_logic.due(s, List.of(), f, "Hut", store.cut(store.load(d)), 0, 1500, 1_798_600_000_500L)));
        tell(d, "learned", "{\"id\":\"" + id + "\",\"v\":null}");
        final String h = hello(relay_logic.due(s, List.of(), f, "Hut", store.cut(store.load(d)), 0, 2000, 1_798_600_001_000L));
        assertTrue(h, h.contains("\"v\":46") && !h.contains("17.4"));

        tell(d, "learned", "{\"id\":\"" + id + "\",\"v\":" + l + "}");
        tell(d, "remove", "{\"id\":\"" + id + "\"}");
        assertEquals("a battery that is gone takes it along", 0, store.cut(store.load(d)).getJSONObject("learned").length());
    }

    private static relay_logic.pack battery(int id, long at, int row) {
        return new relay_logic.pack(id, id, "b" + id, true, "{\"soc\":50}", null, null, at, 0, 0, row == 0 ? "" : "{\"id\":" + row + ",\"t\":" + W + "}");
    }

    private static List<Integer> rows(relay_logic.sent s, int viewers, long now, relay_logic.pack... p) throws Exception {
        final List<Integer> r = new java.util.ArrayList<>();
        for (final relay_logic.out o : relay_logic.due(s, List.of(p), new JSONObject().put("ver", "0.2.4"), "Hut", null, viewers, now, W + now))
            if (o.kind.equals("data")) {
                final JSONObject row = new JSONObject(o.text).optJSONObject("r");
                r.add(row == null ? 0 : row.getInt("id"));
            }
        return r;
    }

    private static final long W = 1_798_600_000_000L;

    /** The page's fault of review 9, looked for here too: a row held back by the one-a-second rule came after a later one. */
    @Test
    public void stored_rows_go_at_once_and_in_order() throws Exception {
        final relay_logic.sent s = new relay_logic.sent();
        assertEquals(List.of(1, 2), rows(s, 1, 1000, battery(1, W + 900, 1), battery(2, W + 900, 2)));
        assertEquals("the second battery's row is the older one", List.of(3, 4), rows(s, 1, 1400, battery(1, W + 1300, 4), battery(2, W + 1300, 3)));
        assertEquals("no row, not yet a second", List.of(), rows(s, 1, 1800, battery(1, W + 1700, 4), battery(2, W + 1700, 3)));
        assertEquals("each once", List.of(0, 0), rows(s, 1, 2500, battery(1, W + 2400, 4), battery(2, W + 2400, 3)));
        assertEquals("the row came a moment after its reading", List.of(5), rows(s, 1, 2600, battery(1, W + 2400, 5), battery(2, W + 2400, 3)));
        assertEquals("nobody watches: the kept one is enough", List.of(), rows(s, 0, 3000, battery(1, W + 2900, 6), battery(2, W + 2900, 7)));
    }

    private static String hello(List<relay_logic.out> l) {
        for (final relay_logic.out o : l)
            if (o.kind.equals("hello"))
                return o.text;
        return "";
    }
}
