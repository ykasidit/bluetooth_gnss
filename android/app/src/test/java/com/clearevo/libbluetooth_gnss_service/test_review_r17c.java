package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;

import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

// Review round R17-C (Rust parser fuzz, Java pure rules, long run).
public class test_review_r17c {

    // The parser's map as an RMC epoch gives it: every value has its arrival time beside it.
    static Map<String, Object> epoch(long now, long pubx_at) {
        final Map<String, Object> p = new HashMap<>();
        p.put("lat", 48.1);
        p.put("lat_ts", now);
        p.put("lon", 11.5);
        p.put("lon_ts", now);
        p.put("hdop", 2.0);
        p.put("vdop", 3.0);
        p.put("UBX_POSITION_hAcc", 0.9);
        p.put("UBX_POSITION_hAcc_ts", pubx_at);
        p.put("UBX_POSITION_vAcc", 1.4);
        p.put("UBX_POSITION_vAcc_ts", pubx_at);
        return p;
    }

    // R17-C1. The parser keeps UBX_POSITION_hAcc / vAcc for the whole link. A receiver whose
    // PUBX,00 was switched off mid-session (the u-blox card offers it) kept its last estimate
    // as the accuracy shown, mocked and alarmed on, named "u-blox PUBX", for hours.
    @Test
    public void r17_c1_a_pubx_accuracy_the_receiver_stopped_sending_is_not_the_accuracy() {
        final long now = 1_800_000_000_000L;
        final status_readouts.accuracy a = status_readouts.pick(epoch(now, now - 60_000), 5.0);
        assertEquals("a PUBX value a minute older than the position is not this fix's", status_readouts.SRC_DOP, a.h_src);
        assertEquals(10.0, a.h, 1e-9);
        assertEquals(status_readouts.SRC_VDOP, a.v_src);
        assertEquals(15.0, a.v, 1e-9);
    }

    @Test
    public void r17_c1_a_pubx_accuracy_of_this_epoch_is_still_used() {
        final long now = 1_800_000_000_000L;
        for (long age : new long[]{0, 200, 1000, 5000, -300}) { // PUBX before or just after the RMC
            final status_readouts.accuracy a = status_readouts.pick(epoch(now, now - age), 5.0);
            assertEquals("age " + age, status_readouts.SRC_PUBX, a.h_src);
            assertEquals(0.9, a.h, 1e-9);
            assertEquals(status_readouts.SRC_PUBX, a.v_src);
            assertEquals(1.4, a.v, 1e-9);
        }
    }

    // a map without times (a hand-made state, no position time) is taken as before
    @Test
    public void r17_c1_a_value_without_a_time_is_taken_as_before() {
        final Map<String, Object> p = epoch(1_800_000_000_000L, 0);
        p.remove("UBX_POSITION_hAcc_ts");
        p.remove("UBX_POSITION_vAcc_ts");
        assertEquals(status_readouts.SRC_PUBX, status_readouts.pick(p, 5.0).h_src);
        final Map<String, Object> q = epoch(1_800_000_000_000L, 5);
        q.remove("lat_ts");
        assertEquals(status_readouts.SRC_PUBX, status_readouts.pick(q, 5.0).h_src);
    }

    // one of the two stale: each is judged on its own
    @Test
    public void r17_c1_horizontal_and_vertical_are_judged_separately() {
        final long now = 1_800_000_000_000L;
        final Map<String, Object> p = epoch(now, now);
        p.put("UBX_POSITION_vAcc_ts", now - 6000);
        final status_readouts.accuracy a = status_readouts.pick(p, 5.0);
        assertEquals(status_readouts.SRC_PUBX, a.h_src);
        assertEquals(status_readouts.SRC_VDOP, a.v_src);
    }
}
