package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/** Live data and raw recorder, review round 1, reviewer Opus: one failing test a finding. */
public class test_review_live1_opus {
    final test_raw_rec t = new test_raw_rec();
    File trace;

    /** A DEMO shown on this phone only (test_review_live1_opus_share). */
    public static bluetooth_gnss_service demo_local_svc() throws Exception {
        final bluetooth_gnss_service svc = test_review_r3c.sent_svc();
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_DEMO);
        test_review_ux3.set(svc, "m_demo_mock", false);
        assertEquals("local", svc.demo_session());
        return svc;
    }

    @Before
    public void setup() throws Exception {
        t.tmp.create();
        t.none_runs();
        Log.repeat_clear();
        trace = File.createTempFile("live1_trace", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
    }

    @After
    public void tear() throws Exception {
        t.end();
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        trace.delete();
        t.tmp.delete();
    }

    String trace_text() throws Exception {
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    /*
     * O2  raw_rec.run: the first turn (begin) gzips what a killed run left, up to 32 MB, before switch_to sets g_on. Until
     * then offer() and mark() find no recorder: what the receiver sends meanwhile, "connected" included, is lost and not
     * counted as dropped. START_STICKY starts a killed session again within seconds, so this is each kill's restart.
     */
    @Test(timeout = 120_000)
    public void o2_what_comes_while_a_killed_runs_segment_is_being_closed_is_kept_or_counted() throws Exception {
        assertTrue(t.dir().mkdirs());
        final Random rnd = new Random(4);
        try (FileOutputStream os = new FileOutputStream(new File(t.dir(), raw_format.name_of(test_raw_rec.T0 - 3600_000, 7)))) {
            os.write(raw_format.header("a", "1", "i", "1", 7, 1, 1, "bt"));
            for (int i = 0; i < 128; i++) { // 32 MB
                final byte[] b = new byte[250_000];
                rnd.nextBytes(b);
                os.write(raw_format.data(List.of(new raw_format.rec(i, raw_format.RX, 0, 0, b)), 0, 1, 0));
            }
        }
        final raw_rec.state s = t.real();
        Thread.sleep(100); // the process is up, the link comes
        raw_rec.mark("connected");
        test_raw_rec.rx("$GPGGA,first");
        for (int i = 0; i < 6000 && raw_rec.g_on == null; i++)
            Thread.sleep(10);
        assertTrue("premise: it runs", raw_rec.g_on != null);
        test_raw_rec.rx("$GPGGA,later");
        assertTrue(raw_rec.stop(s, 60_000));
        final List<String> marks = t.marks();
        boolean first = false, later = false;
        for (raw_format.batch b : t.batches())
            for (raw_format.rec r : b.recs) {
                final String x = new String(r.bytes, StandardCharsets.US_ASCII);
                first |= x.equals("$GPGGA,first");
                later |= x.equals("$GPGGA,later");
            }
        assertTrue("premise", later);
        assertTrue("the first bytes and \"connected\" are gone, and nothing says so; marks: " + marks,
                (first && marks.contains("connected")) || marks.stream().anyMatch(m -> m.startsWith("dropped")));
    }

    /*
     * O3  raw_rec.export joins the RX bytes of every segment. A DEMO replay goes through deliver_rx too (header source
     * "demo"), so the file shared as "raw receiver data" has the replay's positions between the receiver's, unmarked
     * (CLAUDE.md: simulated data never looks like a real receiver's).
     */
    @Test
    public void o3_a_demo_replay_is_not_shared_as_the_receivers_data() throws Exception {
        final raw_rec.state s = t.fake();
        test_raw_rec.rx("$GPGGA,real\r\n");
        raw_rec.source(bluetooth_gnss_service.SOURCE_DEMO);
        test_raw_rec.rx("$GPGGA,replayed\r\n");
        raw_rec.step(s, test_raw_rec.SEAL());
        final File out = new File(t.tmp.getRoot(), "share_tmp");
        final Map<String, Object> m = raw_rec.export(out, 0);
        assertNull(m.get("error"));
        final String got;
        try (InputStream in = new GZIPInputStream(new FileInputStream(new File(out, String.valueOf(m.get("name")))))) {
            got = new String(in.readAllBytes(), StandardCharsets.US_ASCII);
        }
        assertTrue("premise", got.contains("real"));
        assertFalse("the replay is in the shared receiver data: " + got, got.contains("replayed"));
    }

    /*
     * O4  raw_rec.step resets the count of "raw data: stopped" at the first turn that works. With the free space around
     * the floor (another app fills and frees it) each minute's retry works for a moment and stops again: one full line
     * a minute, 1440 a day, in a trace that must hold days (CLAUDE.md section 5; the L23 rule for an episode).
     */
    @Test
    public void o4_free_space_around_the_floor_is_one_episode_in_the_trace() throws Exception {
        final raw_rec.state s = t.fake();
        for (int i = 0; i < 120; i++) { // two hours
            t.free = 10_000_000_000L;
            t.pass(raw_rec.RETRY_MS);
            test_raw_rec.rx("a");
            raw_rec.step(s, null);
            assertFalse("premise: it goes on", s.full);
            t.free = 1000;
            t.pass(raw_rec.SPACE_MS);
            test_raw_rec.rx("b");
            raw_rec.step(s, null);
            assertTrue("premise: it stops", s.full);
        }
        final int n = trace_text().split("not being kept for now", -1).length - 1;
        assertTrue("lines for one episode of two hours: " + n, n <= 10);
    }

    JSONArray rows_after(long seq) throws Exception {
        return new JSONObject(NativeParser.live_rows(seq, 0, 2000)).getJSONArray("rows");
    }

    static long last() throws Exception {
        return new JSONObject(NativeParser.live_rows(-1, 0, 0)).getLong("last");
    }

    void need_library() {
        try {
            NativeParser.live_clear();
        } catch (Throwable e) {
            assumeTrue("cargo build --release in rust/ first", false);
        }
    }

    /*
     * O5  rust/src/lib.rs NativeParser_reset does not set Pending::now_ms (only feed_bytes does), so "values start again"
     * at a new link carries the time of the last read of the link before: hours back after a night without the receiver,
     * behind rows that are newer.
     */
    @Test
    public void o5_the_row_of_a_new_link_has_the_time_of_the_new_link() throws Exception {
        need_library();
        NativeParser.reset();
        final byte[] g = test_live_rows.nmea("GNGGA,101500.00,1846.1234,N,09859.4321,E,1,09,0.80,312.3,M,-39.1,M,,").getBytes(StandardCharsets.US_ASCII);
        NativeParser.feed_bytes(g, g.length, 0);
        final long from = last();
        Thread.sleep(1500); // the night
        live_rows.event(live_rows.LINK_DOWN);
        final long now = System.currentTimeMillis();
        NativeParser.reset(); // start_connecting_thread
        final JSONArray a = rows_after(from);
        assertEquals("premise: " + a, "values start again", a.getJSONArray(1).getString(4));
        assertTrue("the row is " + (now - a.getJSONArray(1).getLong(1)) + " ms old when it is made: " + a, a.getJSONArray(1).getLong(1) >= now - 200);
    }

    /*
     * O6  bluetooth_gnss_service.close writes LINK_LOST whenever m_link_lost is still set. It stays set between the loss
     * and the next try and after the give-up, so the person's Disconnect (or the service's end) then adds a second
     * "receiver link lost" for a link that was lost long before.
     */
    @Test
    public void o6_a_link_is_lost_once() throws Exception {
        need_library();
        final bluetooth_gnss_service svc = test_review_r3c.sent_svc();
        final AtomicBoolean up = new AtomicBoolean(true);
        svc.g_rfcomm_mgr = (gnss_link) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {gnss_link.class}, (p, m, a) -> {
            if (m.getName().equals("close"))
                up.set(false);
            return m.getReturnType() == boolean.class ? up.get() : null;
        });
        final long from = last();
        svc.on_rfcomm_disconnected(); // the receiver is gone; auto-reconnect waits
        svc.close(); // the person's Disconnect
        final List<String> ids = test_live_rows.ids(new JSONObject(NativeParser.live_rows(from, 0, 2000)));
        ids.removeIf(x -> !x.startsWith("ev receiver"));
        assertTrue("premise: " + ids, ids.contains("ev receiver link lost"));
        assertEquals("one loss, told once", 1, java.util.Collections.frequency(ids, "ev receiver link lost"));
    }

    /** O1 with no relay there to see the DEMO begin and end: the line the viewers may have starts behind it (live_rows.session). */
    @Test
    public void o1_a_local_demos_lines_stay_private_without_the_sender() throws Exception {
        need_library();
        live_rows.session(false);
        live_rows.event(live_rows.LINK_UP);
        final long before = live_rows.private_to();
        live_rows.session(true);
        live_rows.event(live_rows.LINK_UP);
        final long demo = last();
        assertEquals("while it runs", demo, live_rows.private_to());
        live_rows.session(false);
        live_rows.event(live_rows.LINK_UP);
        assertEquals("after it", demo, live_rows.private_to());
        assertTrue("" + before, before < demo && last() > demo);
    }
}
