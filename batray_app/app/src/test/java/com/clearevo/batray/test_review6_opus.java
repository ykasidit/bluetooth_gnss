package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;

/** Review 6 (Opus): a renamed battery, as the service and its viewers see it. */
public class test_review6_opus {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();
    static final long T0 = 1_798_502_400_000L; // 2026-12-29 00:00 UTC
    static final String READ = "{\"soc\":50,\"packV\":52,\"current\":1,\"power\":52,\"cells\":[]}", ADDR = "AA:BB:CC:00:00:01";

    static boolean change(File d, String name, String a) throws Exception {
        final JSONObject r = shell_calls.change(d, name, new JSONObject(a));
        return r != null && r.getBoolean("ok");
    }

    static String name(File d) throws Exception {
        return store.packs(store.load(d)).getJSONObject(0).getString("name");
    }

    static String key(File d) throws Exception {
        return store.key(store.packs(store.load(d)).getJSONObject(0));
    }

    /** The name in the stored row; the row goes to the viewers as it is ("r"), who keep it and ask for it by the battery's
     *  name (app.js recordRow, hist.query({p: p.label})). */
    static String row_name(String battery, long t) throws Exception {
        return new JSONObject(history.reading(battery, READ, t)).getString("p");
    }

    /** Renamed, taken off the list, added again (what a person tries when it does not connect): it comes back under the name
     *  the BMS says, its rows go on under the one it was given. In every viewer that battery's history stays empty. */
    @Test
    public void a_battery_added_again_is_stored_under_the_name_it_has() throws Exception {
        final File d = tmp.newFolder();
        assertTrue(history.open(d));
        assertTrue(change(d, "add", "{\"name\":\"JK_B2A8S20P\",\"addr\":\"" + ADDR + "\"}"));
        assertEquals("premise", name(d), row_name(name(d), T0));
        assertTrue(change(d, "rename", "{\"id\":\"android-0\",\"name\":\"Hut\"}"));
        assertEquals("renamed", "JK_B2A8S20P", row_name(key(d), T0 + 10_000));
        assertTrue(change(d, "remove", "{\"id\":\"android-0\"}"));
        assertTrue(change(d, "add", "{\"name\":\"JK_B2A8S20P\",\"addr\":\"" + ADDR + "\"}"));
        assertEquals("JK_B2A8S20P", row_name(key(d), T0 + 20_000));
    }

    /** The settings could not be saved (a full phone): the screen says so and keeps the old name, the store has taken the
     *  new one already. */
    @Test
    public void a_rename_that_was_not_saved_changes_no_reading() throws Exception {
        final File d = tmp.newFolder();
        assertTrue(history.open(d));
        assertTrue(change(d, "add", "{\"name\":\"JK_B2A8S20P\",\"addr\":\"" + ADDR + "\"}"));
        final File t = new File(d, store.FILE + ".tmp"), in = new File(t, "x");
        assertTrue(t.mkdir() && in.createNewFile()); // it cannot be written now
        assertFalse("premise: not saved", change(d, "rename", "{\"id\":\"android-0\",\"name\":\"Hut\"}"));
        assertEquals("JK_B2A8S20P", name(d));
        assertEquals(name(d), row_name(key(d), T0));
    }

    /** The name on the screen changes; the name of the readings does not, here and in what the viewers are told. */
    @Test
    public void a_renamed_battery_keeps_the_name_of_its_readings() throws Exception {
        final File d = tmp.newFolder();
        assertTrue(change(d, "add", "{\"name\":\"JK_B2A8S20P\",\"addr\":\"" + ADDR + "\"}"));
        assertTrue(change(d, "rename", "{\"id\":\"android-0\",\"name\":\"Hut\"}"));
        assertTrue(change(d, "rename", "{\"id\":\"android-0\",\"name\":\"Sea\"}"));
        assertEquals("Sea", name(d));
        assertEquals("JK_B2A8S20P", key(d));
        assertTrue("another battery never gets it", change(d, "add", "{\"name\":\"JK_B2A8S20P\",\"addr\":\"AA:BB:CC:00:00:02\"}"));
        assertEquals("JK_B2A8S20P 2", store.key(store.packs(store.load(d)).getJSONObject(1)));
        final relay_logic.pack p = new relay_logic.pack(0, 0, "Sea", "JK_B2A8S20P", true, READ, null, null, T0, 0, 0, "");
        boolean list = false, data = false;
        for (final relay_logic.out o : relay_logic.due(new relay_logic.sent(), java.util.List.of(p), test_rules.PH, "Hut", null, 1, 1000, T0)) {
            final JSONObject e = new JSONObject(o.text);
            if (e.getString("k").equals("packs"))
                list = e.getJSONArray("v").getJSONObject(0).getString("key").equals("JK_B2A8S20P");
            if (e.getString("k").equals("data"))
                data = e.getJSONObject("p").getString("key").equals("JK_B2A8S20P") && e.getJSONObject("p").getString("name").equals("Sea");
        }
        assertTrue("" + list + data, list && data);
    }
}
