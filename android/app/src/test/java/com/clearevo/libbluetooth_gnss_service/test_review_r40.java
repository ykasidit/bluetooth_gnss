package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

// Review round R40-5: a receiver that sends fixes but no GSV is asked once per session for GSV
// output. The rule (gsv_ask, pure) and the service's hook (gsv_ask_step in onPositionUpdate):
// the link and the fixes are untouched when the write is refused or throws.
public class test_review_r40 {

    static final long S = 1_000_000_000L;
    final StringBuilder lines = new StringBuilder();

    @Before
    public void observe() {
        Log.logObserver = (d, level, tag, msg) -> {
            synchronized (lines) {
                lines.append(msg).append('\n');
            }
        };
    }

    @After
    public void tidy() {
        Log.logObserver = null;
    }

    String text() {
        synchronized (lines) {
            return lines.toString();
        }
    }

    static int count(String all, String what) {
        return all.split(java.util.regex.Pattern.quote(what), -1).length - 1;
    }

    // ---- the pure rule ----

    /** Fixes every `every_ms` for `secs` seconds; the step results that were not NOTHING. */
    static List<Integer> run(gsv_ask.state s, boolean on, long from_ns, int secs, long every_ms, boolean fix, boolean gsv) {
        final List<Integer> out = new ArrayList<>();
        for (long t = 0; t <= secs * 1000L; t += every_ms) {
            final int r = gsv_ask.step(s, on, fix, gsv, from_ns + t * 1_000_000L);
            if (r != gsv_ask.NOTHING)
                out.add(r);
        }
        return out;
    }

    @Test
    public void asks_once_after_10_s_of_fixes_without_gsv() {
        for (long every : new long[]{100, 1000, 5000, 10000}) {
            final gsv_ask.state s = new gsv_ask.state();
            int asks = 0;
            long first_ask_ms = -1;
            for (long t = 0; t <= 600_000; t += every) {
                if (gsv_ask.step(s, true, true, false, 100 * S + t * 1_000_000L) == gsv_ask.ASK) {
                    asks++;
                    first_ask_ms = t;
                }
            }
            assertEquals("exactly one request in 10 minutes (" + every + " ms)", 1, asks);
            assertTrue("not before 10 s of fixes and 4 of them: asked at " + first_ask_ms + " ms (" + every + " ms)",
                    first_ask_ms >= 10_000 && first_ask_ms >= 3 * every && first_ask_ms <= Math.max(10_000, 3 * every) + every);
            assertTrue("at least 4 fixes were seen", s.fixes >= gsv_ask.FIXES_MIN);
            assertEquals("the interval measured (" + every + " ms)", every, Math.round(s.gap_ns / 1e6), every / 10);
            assertTrue(gsv_ask.done(s));
        }
    }

    @Test
    public void never_asks_when_off_without_fixes_or_with_gsv() {
        gsv_ask.state s = new gsv_ask.state();
        assertTrue("setting off", run(s, false, S, 600, 1000, true, false).isEmpty());
        s = new gsv_ask.state();
        assertTrue("no usable fix", run(s, true, S, 600, 1000, false, false).isEmpty());
        s = new gsv_ask.state();
        assertTrue("the receiver sends GSV", run(s, true, S, 600, 1000, true, true).isEmpty());
        assertTrue(gsv_ask.done(s));
        // GSV seen once in the session (before a fix): never asked later, also after a reconnect
        s = new gsv_ask.state();
        gsv_ask.step(s, true, false, true, S);
        gsv_ask.link_up(s);
        assertTrue(run(s, true, 2 * S, 600, 1000, true, false).isEmpty());
        assertEquals("null state (a service no start reached)", gsv_ask.NOTHING, gsv_ask.step(null, true, true, false, S));
        assertTrue(gsv_ask.done(null));
    }

    @Test
    public void fixes_must_arrive_without_a_break_and_two_in_one_read_are_not_a_rate() {
        final gsv_ask.state s = new gsv_ask.state();
        long t = 50 * S;
        for (int i = 0; i < 9; i++, t += S)
            assertEquals(gsv_ask.NOTHING, gsv_ask.step(s, true, true, false, t));
        assertEquals("a fix lost: the count starts again", gsv_ask.NOTHING, gsv_ask.step(s, true, false, false, t));
        for (int i = 0; i < 10; i++, t += S)
            assertEquals("second " + i + " after the break", gsv_ask.NOTHING, gsv_ask.step(s, true, true, false, t));
        // the 11th arrives in the same read as the 12th: the interval is still about 1 s
        assertEquals(gsv_ask.ASK, gsv_ask.step(s, true, true, false, t));
        assertEquals(1, gsv_ask.rate_of(s.gap_ns));
        // time going back never asks
        final gsv_ask.state b = new gsv_ask.state();
        gsv_ask.step(b, true, true, false, 100 * S);
        for (int i = 0; i < 20; i++)
            assertEquals(gsv_ask.NOTHING, gsv_ask.step(b, true, true, false, 90 * S - i));
    }

    @Test
    public void a_reconnect_of_the_session_does_not_ask_again() {
        final gsv_ask.state s = new gsv_ask.state();
        assertEquals(1, run(s, true, S, 60, 1000, true, false).size());
        for (int link = 1; link <= 20; link++) {
            gsv_ask.link_up(s);
            assertTrue("link " + link, run(s, true, link * 1000 * S, 600, 1000, true, false).isEmpty());
        }
    }

    @Test
    public void gsv_within_30_s_of_the_request_is_told_once() {
        gsv_ask.state s = new gsv_ask.state();
        run(s, true, S, 11, 1000, true, false);
        final long asked = s.asked_ns;
        assertFalse("waiting for the answer", gsv_ask.done(s));
        assertEquals(gsv_ask.STARTED, gsv_ask.step(s, true, true, true, asked + 3 * S));
        assertEquals("once", gsv_ask.NOTHING, gsv_ask.step(s, true, true, true, asked + 4 * S));
        assertTrue(gsv_ask.done(s));
        // later than 30 s: not called an answer, and nothing more is watched
        s = new gsv_ask.state();
        run(s, true, S, 11, 1000, true, false);
        assertEquals(gsv_ask.NOTHING, gsv_ask.step(s, true, true, false, s.asked_ns + 31 * S));
        assertTrue(gsv_ask.done(s));
        assertEquals(gsv_ask.NOTHING, gsv_ask.step(s, true, true, true, s.asked_ns + 40 * S));
        // a request that was not written has no answer
        s = new gsv_ask.state();
        run(s, true, S, 11, 1000, true, false);
        gsv_ask.not_sent(s);
        assertTrue(gsv_ask.done(s));
        assertEquals(gsv_ask.NOTHING, gsv_ask.step(s, true, true, true, 20 * S));
    }

    @Test
    public void the_request_is_the_documented_gsv_rate_sentence_only() {
        // UBX-13003221 R28 31.3.3.1: $PUBX,40,msgId,rddc,rus1,rus2,rusb,rspi,reserved*cs; its
        // own example checks the checksum code
        assertEquals("$PUBX,40,GLL,1,0,0,0,0,0*5D\r\n", gsv_ask.sentence("PUBX,40,GLL,1,0,0,0,0,0"));
        final List<byte[]> one = gsv_ask.commands(S);
        assertEquals("$PUBX,40,GSV,1,1,1,1,1,0*58\r\n", new String(one.get(0), StandardCharsets.US_ASCII));
        // 10 fixes a second: every 10th epoch, so about one list a second
        assertTrue(new String(gsv_ask.commands(S / 10).get(0), StandardCharsets.US_ASCII).startsWith("$PUBX,40,GSV,10,10,10,10,10,0*"));
        assertEquals(1, gsv_ask.rate_of(0));
        assertEquals(1, gsv_ask.rate_of(-5));
        assertEquals(1, gsv_ask.rate_of(10 * S));
        assertEquals(gsv_ask.RATE_MAX, gsv_ask.rate_of(1));
        for (long gap : new long[]{0, 1, S / 10, S, 30 * S, Long.MAX_VALUE})
            // R42: the owner's opt-out families (MediaTek's whole list, SiRF, Garmin...) are in test_review_r42
            for (byte[] c : gsv_ask.commands(gap, test_review_r41.R41_OFF)) {
                final String t = new String(c, StandardCharsets.US_ASCII);
                assertTrue("only a GSV message's rate: " + t, t.contains("GSV") && t.endsWith("\r\n") && t.length() < 82);
                assertFalse("never a whole output list or a save: " + t, t.contains("PMTK") || t.contains("PSRF") || t.contains("PGRM"));
            }
    }

    @Test
    public void gsv_is_found_by_its_counts() {
        final HashMap<String, Object> p = test_review_r1.rmc_params();
        assertFalse(gsv_ask.has_gsv(p));
        assertFalse(gsv_ask.has_gsv(null));
        p.put("GP_GSV_count", 0);
        p.put("GL_GSV_count", "3");
        assertFalse("0 and text are not a count", gsv_ask.has_gsv(p));
        p.put("GA_GSV_count", 2);
        assertTrue(gsv_ask.has_gsv(p));
    }

    // R40-4: the parser's per-id counts (Rust got_kind) reach the "link: ended" and heartbeat
    // lines as they are: the trace says which sentences came, so "no GSV" can be read from it
    @Test
    public void r40_4_the_trace_counts_name_the_sentences_taken() {
        final app_trace.watch w = new app_trace.watch(0);
        app_trace.diag_add(w, "{\"v\":1,\"counts\":{\"nmea_ok\":99,\"got_GGA\":33,\"got_RMC\":33,\"got_GSA\":33,\"nmea_unparsed\":1},\"events\":[],\"events_dropped\":0}");
        final String t = app_trace.counts_text(w);
        assertEquals("got_GGA=33 got_GSA=33 got_RMC=33 nmea_ok=99 nmea_unparsed=1", t);
        assertFalse("no GSV came, and the line shows it", t.contains("got_GSV"));
    }

    // ---- through the service's real onPositionUpdate ----

    static class link extends test_review_log4.no_write_link {
        final List<byte[]> sent = new ArrayList<>();
        boolean writes = true, up = true;
        RuntimeException fail;

        @Override
        public boolean is_connected() {
            return up;
        }

        @Override
        public boolean takes_writes() {
            return writes;
        }

        @Override
        public void add_send_buffer(byte[] b) {
            if (fail != null)
                throw fail;
            sent.add(b);
        }
    }

    static final String SENT = "position: valid fix";

    /** A session with `l` as its link whose fixes have arrived for `secs` seconds. */
    test_review_log7.svc_l7 session(link l, boolean on) throws Exception {
        final test_review_log7.svc_l7 svc = test_review_log7.svc();
        bluetooth_gnss_service.g_mock_location_active = false;
        svc.g_rfcomm_mgr = l;
        svc.m_gsv_ask = new gsv_ask.state();
        svc.m_gsv_ask_on = on;
        svc.gga_only_reset();
        return svc;
    }

    /** `n` fixes, the run of fixes moved back by `secs` after the first. */
    static List<HashMap<String, Object>> fixes(bluetooth_gnss_service svc, int n, int secs, boolean gsv) throws Exception {
        final List<HashMap<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            test_review_ux3.set(svc, "m_next_mock_activation_ms", 0L);
            final HashMap<String, Object> p = test_review_r1.rmc_params();
            if (gsv)
                p.put("GP_GSV_count", i + 1);
            svc.onPositionUpdate(p);
            out.add(p);
            if (i == 0 && svc.m_gsv_ask.first_fix_ns != 0)
                svc.m_gsv_ask.first_fix_ns -= secs * S;
        }
        return out;
    }

    @Test
    public void r40_5_the_service_asks_once_and_writes_one_trace_line() throws Exception {
        final link l = new link();
        final test_review_log7.svc_l7 svc = session(l, true);
        fixes(svc, 3, 0, false);
        assertEquals("nothing in the first seconds", 0, l.sent.size());
        svc.gga_only_reset(); // (the helper moves a run's start: begin a new run)
        fixes(svc, 30, 12, false);
        final int n = gsv_ask.commands(S).size(); // R41: one sentence per receiver family
        assertEquals("one request: " + text(), n, l.sent.size());
        assertTrue(new String(l.sent.get(0), StandardCharsets.US_ASCII).startsWith("$PUBX,40,GSV,"));
        assertEquals(text(), 1, count(text(), gsv_ask.asked_line(0, n)));
        assertFalse("never the bytes in the trace: " + text(), text().contains("PUBX"));
        // a reconnect of the same session: nothing more
        for (int r = 0; r < 5; r++) {
            svc.gga_only_reset();
            fixes(svc, 30, 12, false);
        }
        assertEquals(n, l.sent.size());
        assertEquals(1, count(text(), "asked the receiver once"));
        assertFalse(text(), text().contains("onPositionUpdate exception"));
    }

    @Test
    public void r40_5_gsv_starting_after_the_request_is_one_line() throws Exception {
        final link l = new link();
        final test_review_log7.svc_l7 svc = session(l, true);
        fixes(svc, 10, 12, false);
        assertEquals(gsv_ask.commands(S).size(), l.sent.size());
        fixes(svc, 10, 0, true);
        assertEquals(text(), 1, count(text(), gsv_ask.STARTED_LINE));
    }

    @Test
    public void r40_5_nothing_is_sent_when_off_with_gsv_or_for_a_demo() throws Exception {
        link l = new link();
        test_review_log7.svc_l7 svc = session(l, false);
        fixes(svc, 30, 12, false);
        assertEquals("setting off", 0, l.sent.size());
        l = new link();
        svc = session(l, true);
        fixes(svc, 30, 12, true);
        assertEquals("the receiver sends GSV", 0, l.sent.size());
        l = new link();
        svc = session(l, true);
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_DEMO);
        test_review_ux3.set(svc, "m_demo_mock", true);
        fixes(svc, 30, 12, false);
        assertEquals("a DEMO replay is not a receiver", 0, l.sent.size());
        assertFalse(text(), text().contains("satellites:"));
        // a service no start reached (the state is null): nothing, no exception
        svc = test_review_log7.svc();
        svc.g_rfcomm_mgr = l;
        svc.gga_only_reset();
        for (int i = 0; i < 5; i++)
            svc.onPositionUpdate(test_review_r1.rmc_params());
        assertFalse(text(), text().contains("request for GSV output failed"));
    }

    /** What a fix leaves behind for the screen and the trace, without the stamps. */
    static String outcome(List<HashMap<String, Object>> evs) {
        final StringBuilder sb = new StringBuilder();
        for (HashMap<String, Object> e : evs)
            sb.append(e.get("lat")).append(' ').append(e.get("lon")).append(' ').append(e.get("mock_location_set_ts") != null).append(' ')
                    .append(e.get("accuracy_h_src")).append(' ').append(e.get("fix_status")).append('\n');
        return sb.toString();
    }

    // the link and the fixes are untouched when the write is refused or throws
    @Test
    public void r40_5_a_refused_or_throwing_write_changes_nothing() throws Exception {
        final link plain = new link();
        final test_review_log7.svc_l7 ref = session(plain, false);
        final String want = outcome(fixes(ref, 30, 12, false));
        assertNotNull(want);

        final link ble = new link();
        ble.writes = false; // Bluetooth LE: the link takes no writes
        test_review_log7.svc_l7 svc = session(ble, true);
        assertEquals(want, outcome(fixes(svc, 30, 12, false)));
        assertEquals(0, ble.sent.size());
        assertEquals("said once: " + text(), 1, count(text(), gsv_ask.NOT_SENT_LINE));
        assertTrue("no retry", gsv_ask.done(svc.m_gsv_ask));
        assertTrue(ble.up);

        final link down = new link();
        down.up = false;
        svc = session(down, true);
        assertEquals(want, outcome(fixes(svc, 30, 12, false)));
        assertEquals(0, down.sent.size());

        final link bad = new link();
        bad.fail = new IllegalStateException("queue 48.1173");
        svc = session(bad, true);
        final int notes = svc.notes.size();
        assertEquals("every fix handled as without the request", want, outcome(fixes(svc, 30, 12, false)));
        assertEquals("the failure is one counted line: " + text(), 1, count(text(), "the request for GSV output failed"));
        assertFalse(text(), text().contains("onPositionUpdate exception"));
        assertTrue("no retry after a throw", gsv_ask.done(svc.m_gsv_ask));
        assertEquals("the session's notifications are as before", notes, svc.notes.size());
        assertEquals("no loss reported", 0, svc.loss_calls.get());
        assertFalse(svc.closing);
        assertFalse("the exception's own words stay out of the trace: " + text(), text().contains("48.1173"));
        assertEquals("no asked line for a request that was not written: " + text(), 0, count(text(), "asked the receiver once"));
    }
}
