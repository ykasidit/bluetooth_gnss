package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Review 7 (Fable): a battery's key under the settings an older version left. */
public class test_review7_fable {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();
    static final String A = "AA:BB:CC:00:00:01", B = "AA:BB:CC:00:00:02", MODEL = "JK_B2A8S20P";

    static boolean change(File d, String name, String a) throws Exception {
        final JSONObject r = shell_calls.change(d, name, new JSONObject(a));
        return r != null && r.getBoolean("ok");
    }

    /** Settings of 0.1.0 / 0.1.1: a battery, no "names", no "keys", no "key" (store.java of that time). The battery is taken
     *  off the list (remove_pack notes its key under its address, but not that the name is taken), a second one of the same
     *  model is added and gets the plain name and so the same key, then the first is added again and gets its key back:
     *  two batteries that are read now store under one key. The store keeps one row a key every 3 s and one row a key and
     *  time, so each loses readings to the other and both charts show both batteries, here and at every viewer. */
    @Test
    public void two_batteries_never_store_under_one_key_after_an_older_versions_settings() throws Exception {
        final File d = tmp.newFolder();
        Files.write(new File(d, store.FILE).toPath(), ("{\"watch\":true,\"next\":1,\"packs\":[{\"id\":0,\"slot\":0,\"name\":\"" + MODEL + "\",\"addr\":\"" + A + "\"}]}").getBytes(StandardCharsets.UTF_8));
        assertEquals("premise: its readings are under its name", MODEL, store.key(store.packs(store.load(d)).getJSONObject(0)));
        assertTrue(change(d, "remove", "{\"id\":\"android-0\"}"));
        assertTrue(change(d, "add", "{\"name\":\"" + MODEL + "\",\"addr\":\"" + B + "\"}"));
        assertTrue(change(d, "add", "{\"name\":\"" + MODEL + "\",\"addr\":\"" + A + "\"}"));
        final JSONArray p = store.packs(store.load(d));
        assertEquals("premise: both are on the list", 2, p.length());
        assertNotEquals("premise: they are told apart on the screen", p.getJSONObject(0).getString("name"), p.getJSONObject(1).getString("name"));
        assertNotEquals("two batteries, one key: " + p, store.key(p.getJSONObject(0)), store.key(p.getJSONObject(1)));
    }

    /** Cast: CastContext.getSharedInstance(Context, Executor) is Tasks.call(executor, callable), and the callable is what
     *  loads Google's cast module from Play services (play-services-cast-framework 22.1.0: CastContext.zzc -> zzag.zza,
     *  DynamiteModule); the form with an Executor exists so that this is not done on the main thread. tv_cast hands it
     *  Runnable::run from the main thread, so the load runs there, in the tap: the screen, and the watch service's own
     *  main-thread work (its start within 5 s, its receivers), wait for Play services. */
    @Test
    public void the_cast_library_is_not_loaded_on_the_main_thread() throws Exception {
        final String s = new String(Files.readAllBytes(new File("src/main/java/com/clearevo/batray/tv_cast.java").toPath()), StandardCharsets.UTF_8);
        final java.util.regex.Matcher m = java.util.regex.Pattern.compile("getSharedInstance\\(\\s*\\w+\\s*,\\s*([^)]+)\\)").matcher(s);
        assertTrue("premise: the library is started with an executor", m.find());
        final String ex = m.group(1).trim();
        assertTrue("the caller's own thread loads the library: " + ex, !ex.equals("Runnable::run") && !ex.contains("main") && !ex.contains("getMainExecutor"));
    }
}
