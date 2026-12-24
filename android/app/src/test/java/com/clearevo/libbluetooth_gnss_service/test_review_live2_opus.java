package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Live data and raw recorder, review round 2, reviewer Opus. */
public class test_review_live2_opus {
    final test_raw_rec t = new test_raw_rec();

    @Before
    public void setup() throws Exception {
        t.tmp.create();
        t.none_runs();
    }

    @After
    public void tear() throws Exception {
        t.end();
        t.tmp.delete();
    }

    /*
     * P1  raw_rec.turn reads the monotonic clock once, before begin(); write() then takes the wall clock and makes the
     * batch's offset of the two. Since the O2 fix lines wait in the queue while begin() closes a killed run's segment (up
     * to 32 MB to gzip), so the first batch's wall time is late by as long as that took: the lines after a kill's
     * restart stand seconds in the future, over the ones of the next batch.
     */
    @Test
    public void p1_the_first_lines_after_a_restart_have_their_own_time() throws Exception {
        final long[] closing = {20_000}; // how long closing the old segment takes (the free space is asked in it)
        final raw_rec.state s = new raw_rec.state(new raw_rec.env(t.dir(), () -> t.wall, () -> t.mono, () -> {
            return true;
        }, () -> {
            t.pass(closing[0]);
            closing[0] = 0;
            if (raw_rec.g_on != null && !sent) {
                sent = true;
                test_raw_rec.rx("$GPGGA,first"); // comes while it is closed
                came = t.wall;
            }
            return 10_000_000_000L;
        }, () -> 20_000_000L, () -> "1.2", () -> "7"));
        raw_rec.CUR.set(s);
        raw_rec.step(s, null);
        assertTrue("premise", sent);
        raw_rec.step(s, test_raw_rec.SEAL());
        long at = 0;
        for (raw_format.batch b : t.batches())
            for (raw_format.rec r : b.recs)
                if (r.kind == raw_format.RX)
                    at = b.wall_ms + (r.at_ms - b.mono_ms);
        assertEquals("ms the line's time is off", 0, at - came);
    }

    boolean sent;
    long came;
}
