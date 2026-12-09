package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

// Review round R31, reviewer B: the R30-B trace line "an RMC sentence arrived after all".
public class test_review_r31b {

    static final String LATE_LINE = "an RMC sentence arrived after all";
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

    int count(String what) {
        final String all;
        synchronized (lines) {
            all = lines.toString();
        }
        int n = 0;
        for (int i = all.indexOf(what); i >= 0; i = all.indexOf(what, i + 1))
            n++;
        return n;
    }

    // R31-B1  bluetooth_gnss_service.java gga_only_reset: `m_rmc_late_told` was cleared at every
    // connect while `m_gga_only_told` is kept for a retry of a failed link (L8-J1), so on a link
    // that keeps dropping every reconnect's first RMC wrote "an RMC sentence arrived after all"
    // again (Log.always: one line per drop, L23), though "GGA but no RMC" was not said again.
    @Test
    public void r31_b1_a_link_that_keeps_dropping_says_rmc_arrived_after_all_once() throws Exception {
        final test_review_ux4.recording_service svc = test_review_r30b.svc();
        for (int t = 1; t <= 12; t++) {
            test_review_r30b.advance(svc, 1);
            svc.on_read_object(test_review_log2.gga());
        }
        assertEquals("premise: 'GGA but no RMC' was written", 1, count(test_review_r30b.NO_RMC_LINE));
        svc.on_read_object(test_review_r30b.rmc());
        assertEquals("premise: the late RMC is said", 1, count(LATE_LINE));
        for (int drop = 0; drop < 5; drop++) {
            // the link dropped and auto-reconnect connects again: a retry of a failed link
            svc.m_link_last_fail = "lost";
            svc.m_link_came_ns = System.nanoTime();
            svc.gga_only_reset();
            assertTrue("premise: the retry keeps what it told", svc.m_gga_only_told);
            svc.on_read_object(test_review_log2.gga());
            svc.on_read_object(test_review_r30b.rmc());
        }
        assertEquals("premise: 'GGA but no RMC' is not written again", 1, count(test_review_r30b.NO_RMC_LINE));
        assertEquals("written again at every reconnect", 1, count(LATE_LINE));
    }

    // a new session (not a retry) tells both again
    @Test
    public void r31_b1_a_new_session_tells_it_again() throws Exception {
        final test_review_ux4.recording_service svc = test_review_r30b.svc();
        for (int s = 1; s <= 2; s++) {
            for (int t = 1; t <= 12; t++) {
                test_review_r30b.advance(svc, 1);
                svc.on_read_object(test_review_log2.gga());
            }
            svc.on_read_object(test_review_r30b.rmc());
            svc.on_read_object(test_review_r30b.rmc());
            assertEquals(s, count(test_review_r30b.NO_RMC_LINE));
            assertEquals(s, count(LATE_LINE));
            svc.m_link_last_fail = null;
            svc.gga_only_reset();
        }
    }
}
