package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.clearevo.libbluetooth_gnss_service.Log;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Review round 6 (Opus) of batray_merge phase 7, offline maps, at 1c2a978 (engine aa23467).
 *
 * R6-W1  (MainActivity.send_maps, R5-J2's busy fallback) A list that main_work refuses (LIVE_MAX map IO jobs alive)
 * or that fails returns an empty array, and send_maps then sends nothing at all. The download's end report rides
 * the same message (send_maps(job) for done / error / cancelled: maps_listener sends no offline_job for those
 * phases), so it is lost with the list: the page keeps the last progress report ("Saving the map..."), its Download
 * button disabled and Cancel shown, until some later list happens to come. Before 1c2a978 the fallback was an empty
 * list and the job report still reached the page.
 *
 * R6-W2  (offline_map.sweep_idle) The marker job that holds the job slot during the sweep is a "download" to everyone
 * who reads the slot: running() is true and last() is handed out as its report. A list whose answer is made while
 * another list sweeps tells the page {"running": true, "job": <the last report of an earlier download>}: the page
 * shows that old report again ("Saved." of a map the person has since deleted, or an old error; with no earlier
 * download in this process, "Reading the map file's index..." with Cancel and a disabled Download, until the next
 * list). A Download tap in that window is refused "A download is already running." while none runs.
 *
 * R6-J1  (offline_tiles.get, called by list(), unreadable() and readable_count()) A saved file the reader refuses is
 * opened again, 16 KB read and parsed by the engine, and "offline map N: not readable: ..." is written to the trace
 * at every get(): twice per list (list() then unreadable()), once more at every download's start. The same
 * unchanging state, a line each time the page lists (house rule: a repeating failure is one line per change plus a
 * count, Log.repeat).
 */
public class test_review_r6_offline {
    File dir;
    final List<String> lines = Collections.synchronizedList(new ArrayList<>());

    @After
    public void end() throws Exception {
        Log.logObserver = null;
        offline_map.cancel();
        for (int i = 0; i < 100 && offline_map.running(); i++)
            Thread.sleep(50);
        MainActivity.maps_live.set(0);
        offline_map.last_report.set(null);
        if (dir != null) {
            for (long id : offline_tiles.ids(dir))
                offline_tiles.delete(dir, id);
            final File[] f = dir.listFiles();
            if (f != null)
                for (File x : f)
                    x.delete();
            dir.delete();
        }
    }

    /** The web screen's messages to the page, kept (static: the screen is made without its constructor). */
    static final List<String> sent = Collections.synchronizedList(new ArrayList<>());
    static volatile CountDownLatch got = new CountDownLatch(1);

    public static class act extends MainActivity {
        @Override
        boolean send(String s) {
            sent.add(s);
            got.countDown();
            return true;
        }
    }

    /** runOnUiThread of the screen below: the main thread's work runs in place. */
    public static void on_ui(Runnable r) {
        r.run();
    }

    static Class<?> ui_class; // a class is defined once per JVM

    /** The web screen with runOnUiThread overridden (final in android.jar at compile time, not in the test jar). */
    static synchronized MainActivity screen(File maps) throws Exception {
        sent.clear();
        got = new CountDownLatch(1);
        if (ui_class == null) {
            final String pkg = "com/clearevo/bluetooth_gnss/";
            final java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            final java.io.DataOutputStream o = new java.io.DataOutputStream(bo);
            o.writeInt(0xCAFEBABE);
            o.writeShort(0);
            o.writeShort(52);
            o.writeShort(14);
            o.writeByte(1); o.writeUTF(pkg + "r6_screen");                    // 1
            o.writeByte(7); o.writeShort(1);                                  // 2 this
            o.writeByte(1); o.writeUTF(pkg + "test_review_r6_offline$act");   // 3
            o.writeByte(7); o.writeShort(3);                                  // 4 super
            o.writeByte(1); o.writeUTF("runOnUiThread");                      // 5
            o.writeByte(1); o.writeUTF("(Ljava/lang/Runnable;)V");            // 6
            o.writeByte(1); o.writeUTF("Code");                               // 7
            o.writeByte(1); o.writeUTF(pkg + "test_review_r6_offline");       // 8
            o.writeByte(7); o.writeShort(8);                                  // 9
            o.writeByte(1); o.writeUTF("on_ui");                              // 10
            o.writeByte(1); o.writeUTF("(Ljava/lang/Runnable;)V");            // 11
            o.writeByte(12); o.writeShort(10); o.writeShort(11);              // 12
            o.writeByte(10); o.writeShort(9); o.writeShort(12);               // 13
            o.writeShort(0x0021);
            o.writeShort(2);
            o.writeShort(4);
            o.writeShort(0);
            o.writeShort(0);
            o.writeShort(1);
            o.writeShort(0x0001); o.writeShort(5); o.writeShort(6); o.writeShort(1);
            o.writeShort(7); o.writeInt(17);
            o.writeShort(1); o.writeShort(2); o.writeInt(5);
            o.write(new byte[] {0x2B, (byte) 0xB8, 0, 13, (byte) 0xB1}); // on_ui(r); return
            o.writeShort(0); o.writeShort(0);
            o.writeShort(0);
            ui_class = (Class<?>) java.lang.invoke.MethodHandles.Lookup.class.getMethod("defineClass", byte[].class)
                    .invoke(java.lang.invoke.MethodHandles.lookup(), (Object) bo.toByteArray());
        }
        final MainActivity a = (MainActivity) com.clearevo.libbluetooth_gnss_service.test_review_round1.alloc(ui_class);
        a.maps_dir = maps;
        return a;
    }

    static JSONObject report(String phase, String error) throws Exception {
        final JSONObject o = new JSONObject().put("phase", phase).put("done", 0).put("total", 0).put("tiles", 0);
        if (error != null)
            o.put("error", error);
        return o;
    }

    // ---- R6-W1 ----

    @Test
    public void r6_w1_premise_a_list_carries_the_download_end_report() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r6_offline").toFile();
        final MainActivity a = screen(dir);
        a.send_maps(report("done", null));
        assertTrue("premise: the list was sent", got.await(10, TimeUnit.SECONDS));
        final JSONObject m = new JSONObject(sent.get(0));
        assertEquals("done", m.getJSONObject("job").getString("phase"));
    }

    @Test
    public void r6_w1_a_download_end_report_is_not_lost_when_the_list_is_busy() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r6_offline").toFile();
        final MainActivity a = screen(dir);
        MainActivity.maps_live.set(main_work.LIVE_MAX); // four map IO jobs (lists, deletes) still run
        a.send_maps(report("done", null)); // the download's end (maps_listener: done -> send_maps(job), no offline_job)
        got.await(2, TimeUnit.SECONDS);
        boolean told = false;
        for (String s : sent) {
            final JSONObject m = new JSONObject(s);
            final JSONObject j = m.optJSONObject("job");
            if (j != null && "done".equals(j.optString("phase")))
                told = true;
        }
        assertTrue("the download ended while the list was busy; the page was sent " + sent
                + " and keeps showing the download as running (\"Saving the map...\", Cancel, Download disabled)", told);
    }

    // ---- R6-W2 ----

    @Test
    public void r6_w2_a_sweep_is_not_told_to_the_page_as_a_running_download() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r6_offline").toFile();
        assertTrue(new File(dir, "tmp_7.ranges").createNewFile()); // what a download that died left
        offline_map.last_report.set(report("error", "network")); // an earlier download in this process failed
        final CountDownLatch in_sweep = new CountDownLatch(1), go = new CountDownLatch(1);
        Log.logObserver = (d, level, tag, msg) -> {
            if (msg.contains("files of an unfinished download removed") && Thread.currentThread().getName().equals("r6_sweep")) {
                in_sweep.countDown(); // inside sweep_idle: the slot is held
                try {
                    go.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        final Thread sweeper = new Thread(() -> offline_map.sweep_idle(dir), "r6_sweep"); // the screen's list, sweeping
        sweeper.start();
        try {
            assertTrue("premise: a sweep holds the job slot", in_sweep.await(10, TimeUnit.SECONDS));
            final MainActivity a = screen(dir);
            a.send_maps(null); // a second list (a Delete, a page reload) answers meanwhile
            assertTrue("premise: the list was sent", got.await(10, TimeUnit.SECONDS));
            final JSONObject m = new JSONObject(sent.get(0));
            final boolean refused = !offline_map.start(dir, "http://127.0.0.1:1/x.pmtiles", offline_map_logic.region(-10, 35, 30, 60, 2, 5),
                    (o) -> {
                    });
            assertFalse("no download runs, only a sweep; the page was told " + m
                    + " (the old report comes back, or \"Reading the map file's index...\" with Cancel)", m.optBoolean("running"));
            assertFalse("a Download tap during the sweep is refused \"A download is already running.\" while none runs", refused);
        } finally {
            go.countDown();
            sweeper.join(10000);
        }
    }

    // ---- R6-J1 ----

    @Test
    public void r6_j1_a_damaged_map_is_not_written_to_the_trace_at_every_list() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r6_offline").toFile();
        Files.write(new File(dir, offline_map_logic.file_name(1)).toPath(), new byte[4096]); // a header the reader refuses
        Log.logObserver = (d, level, tag, msg) -> lines.add(msg);
        for (int k = 0; k < 5; k++) { // five lists: MainActivity.send_maps runs list() then unreadable()
            offline_tiles.list(dir);
            assertEquals("premise: it is listed apart as damaged", 1, offline_tiles.unreadable(dir).length());
        }
        int n = 0;
        synchronized (lines) {
            for (String l : lines)
                if (l.contains("offline map 1: not readable"))
                    n++;
        }
        assertTrue("one unchanged damaged file wrote " + n + " trace lines over five lists of the page", n <= 1);
    }
}
