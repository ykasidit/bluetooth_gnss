package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Review round 10 (Opus) of batray_merge phase 7, offline maps, at 9fb3884 (engine a4730b5).
 *
 * R10-J1 (MainActivity.offline_get, R9-J1) start() answers false, then running() is read to tell "another runs" from
 * "no thread". The two reads are not one: a download that ends between them (its finally frees the slot) makes a
 * refusal for "already running" come out as "cannot_start", which the page words as "The download could not start
 * (the phone had no room for it)" - untrue, no thread failed (CLAUDE.md "Content and honesty"). The test replays
 * offline_get's two reads against real downloads that end on their own (a refused address ends at once, no engine
 * needed) and counts the false-then-not-running answers; in a JVM Thread.start() never fails here, so every one of
 * them is that race.
 *
 * R10-J2 (offline_map.cancel) The thread that disconnects the connection is started bare on the caller's thread,
 * which is the main thread (MainActivity on_msg "offline_cancel"). Where R8S-2 / R9-J1 hold that a thread may not be
 * had (OutOfMemoryError "pthread_create failed"), start() and main_work.run catch it; cancel() does not, so a Cancel
 * tap under the same memory pressure throws out of on_msg on the main thread and ends the app. A JVM cannot make
 * Thread.start() fail on demand, so this reads the source (as test_review_r9opus_offline).
 */
/*
 * R10-W1 (offline_tiles.list, offline-logic.js offlineStyle) A saved map never names whose data it is: the source
 * file's metadata "attribution" (PMTiles spec: the attribution string; OpenStreetMap-based files carry
 * "(c) OpenStreetMap contributors", which the ODbL requires to be shown) is copied into the saved file, but list()
 * gives the page no attribution and offlineStyle writes 'Offline map' for every source. The online styles carry
 * their credit (sky-logic OSM_ATTR, tested); the same data saved for offline use loses it.
 */
public class test_review_r10opus_offline {
    static String src(String name) throws Exception {
        File f = new File("src/main/java/com/clearevo/bluetooth_gnss/" + name);
        if (!f.isFile())
            f = new File("app/src/main/java/com/clearevo/bluetooth_gnss/" + name);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @After
    public void end() throws Exception {
        offline_map.cancel();
        for (int i = 0; i < 200 && offline_map.running(); i++)
            Thread.sleep(10);
    }

    @Test
    public void r10_j1_a_download_that_ends_between_the_two_reads_is_not_told_as_cannot_start() throws Exception {
        final String wa = src("MainActivity.java");
        // fixed (R10-J1): offline_get takes start_why()'s answer and reads no running() after it
        assertTrue("offline_get tells the reason start_why() decided",
                wa.contains("offline_map.start_why(maps_dir, url, region)") && !wa.contains("offline_map.running() ? \"already_running\""));
        final File dir = Files.createTempDirectory("r10j1").toFile();
        final double[] region = {100, 13, 100.1, 13.1, 10, 12};
        int refused = 0, wrong = 0;
        final long until = System.nanoTime() + 20_000_000_000L;
        final long free = System.nanoTime() + 5_000_000_000L;
        while (offline_map.running() && System.nanoTime() < free)
            Thread.sleep(5);
        for (int trial = 0; trial < 20000 && wrong == 0 && System.nanoTime() < until; trial++) {
            // a download that ends at once (an http address is refused before any read or engine call)
            assertTrue(offline_map.start(dir, "http://example.org/a.pmtiles", region, (o) -> {
            }));
            for (;;) { // the page's second tap while it runs, read exactly as offline_get reads it
                final String why = offline_map.start_why(dir, "http://example.org/b.pmtiles", region, (o) -> {
                });
                if (offline_map.STARTED.equals(why))
                    break; // the first had ended before this tap: the second runs (and ends at once)
                refused++;
                final String told = offline_map.BUSY.equals(why) ? "already_running" : "cannot_start"; // as offline_get
                if (told.equals("cannot_start")) {
                    wrong++;
                    break;
                }
            }
            final long wait = System.nanoTime() + 5_000_000_000L;
            while (offline_map.running() && System.nanoTime() < wait)
                Thread.yield();
        }
        final File[] left = dir.listFiles();
        if (left != null)
            for (File x : left)
                assertTrue(x.delete());
        assertTrue(dir.delete());
        assertEquals("of " + refused + " refusals because a download ran, " + wrong + " were told \"cannot_start\" (\"the phone had "
                + "no room for it\") while every thread started: the download ended between start() and running()", 0, wrong);
    }

    @Test
    public void r10_j2_cancel_does_not_throw_when_no_thread_can_be_had() throws Exception {
        final String om = src("offline_map.java");
        final Matcher m = Pattern.compile("public static void cancel\\(\\) \\{(.*?)\\n    \\}", Pattern.DOTALL).matcher(om);
        assertTrue("premise: offline_map.cancel()", m.find());
        final String body = m.group(1);
        assertTrue("premise: cancel() starts a thread to disconnect", body.contains("new Thread(c::disconnect"));
        assertTrue("cancel() starts its disconnect thread with no catch: on the main thread (MainActivity on_msg "
                        + "\"offline_cancel\") a Thread.start() that fails (R8S-2) ends the app; start() and main_work.run catch it",
                Pattern.compile("try \\{[^}]*new Thread\\(c::disconnect[^}]*\\}\\s*catch \\((Throwable|OutOfMemoryError|Error)", Pattern.DOTALL)
                        .matcher(body).find());
    }

    /** The fixture with its metadata replaced by `json` (gzipped as its directories, appended at the end). */
    static byte[] with_metadata(byte[] src, String json) throws Exception {
        final java.io.ByteArrayOutputStream z = new java.io.ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream g = new java.util.zip.GZIPOutputStream(z)) {
            g.write(json.getBytes(StandardCharsets.UTF_8));
        }
        final byte[] m = z.toByteArray();
        assertEquals("premise: the fixture's directories and metadata are gzip", 2, src[97]);
        final byte[] out = java.util.Arrays.copyOf(src, src.length + m.length);
        System.arraycopy(m, 0, out, src.length, m.length);
        final java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(out).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.putLong(24, src.length); // metadata offset
        b.putLong(32, m.length); // metadata length
        return out;
    }

    @Test
    public void r10_w1_a_saved_map_keeps_the_attribution_its_file_names() throws Exception {
        org.junit.Assume.assumeTrue("host librust_lib_bluetooth_gnss.so (cargo build --release in rust/)", test_offline_map.native_loaded());
        final String attr = "(c) OpenStreetMap contributors";
        final byte[] src = with_metadata(test_offline_map.fixture(), "{\"name\":\"r10\",\"attribution\":\"" + attr + "\"}");
        final test_offline_map t = new test_offline_map();
        try {
            t.make_dir();
            final String url = t.serve(src, true, new java.util.concurrent.atomic.AtomicInteger(0),
                    java.util.Collections.synchronizedList(new java.util.ArrayList<>()), new java.util.concurrent.CountDownLatch(0));
            final org.json.JSONObject last = t.download(url, offline_map_logic.region(-10, 35, 30, 60, 2, 4));
            assertEquals(last.toString(), "done", last.getString("phase"));
            final byte[] saved = Files.readAllBytes(new File(t.dir, offline_map_logic.file_name(1)).toPath());
            final java.nio.ByteBuffer h = java.nio.ByteBuffer.wrap(saved).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            final int mo = (int) h.getLong(24), ml = (int) h.getLong(32);
            final String meta;
            try (java.util.zip.GZIPInputStream g = new java.util.zip.GZIPInputStream(
                    new java.io.ByteArrayInputStream(saved, mo, ml))) {
                meta = new String(g.readAllBytes(), StandardCharsets.UTF_8);
            }
            assertTrue("premise: the saved file holds the source's metadata: " + meta, meta.contains(attr));
            final org.json.JSONArray list = offline_tiles.list(t.dir);
            assertEquals(1, list.length());
            assertTrue("the page's list of saved maps carries no attribution (" + list.getJSONObject(0)
                            + "), so the offline style can only say 'Offline map' over data whose file names '" + attr + "'",
                    list.getJSONObject(0).toString().contains("OpenStreetMap"));
        } finally {
            t.end();
        }
    }
}
