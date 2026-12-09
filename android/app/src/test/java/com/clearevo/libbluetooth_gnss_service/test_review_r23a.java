package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;

// Review round R23, reviewer A: the rates of a receiver set to one position every 5 s or more.
public class test_review_r23a {

    static final long MS = 1_000_000L;

    // R23-A2: the rate was measured only over fixes at most 5 s apart, so a 5 s receiver had a
    // rate when its fix came a little early and none when it came a little late.
    @Test
    public void a_5_s_receiver_has_a_steady_rate() {
        final status_readouts.rates r = new status_readouts.rates();
        final long[] jitter_ms = {0, 3, -2, 4, -4, 1, 5, -5, 2, 0, 6, -6};
        long t = 100_000 * MS, b = 0;
        status_readouts.rate_add(r, t, b);
        int with = 0;
        for (int i = 0; i < jitter_ms.length; i++) {
            t += (5000 + jitter_ms[i]) * MS;
            b += 480;
            status_readouts.rate_add(r, t, b);
            final HashMap<String, Object> out = new HashMap<>();
            status_readouts.put_rates(r, out);
            if (out.containsKey("rx_rate_hz")) {
                with++;
                assertEquals("fix " + i, 0.2, (Double) out.get("rx_rate_hz"), 0.001);
                assertEquals("fix " + i, 96.0, (Double) out.get("rx_bytes_per_s"), 0.5);
            }
        }
        assertEquals("fixes of a 5 s receiver that carried a rate", jitter_ms.length, with);
    }

    @Test
    public void a_10_s_and_a_30_s_receiver_have_a_rate() {
        for (final long gap_s : new long[]{10, 30}) {
            final status_readouts.rates r = new status_readouts.rates();
            for (int i = 0; i < 4; i++)
                status_readouts.rate_add(r, (1000 + i * gap_s * 1000) * MS, i * 100L);
            assertEquals(1.0 / gap_s, status_readouts.rate_hz(r), 1e-9);
            assertEquals(100.0 / gap_s, status_readouts.rate_bps(r), 1e-9);
        }
    }

    // Negative: a stop is not an interval, and a fast receiver is still measured over the window.
    @Test
    public void a_stop_is_not_a_rate_and_fast_receivers_are_unchanged() {
        final status_readouts.rates r = new status_readouts.rates();
        long t = 1000 * MS;
        for (int i = 0; i < 20; i++) {
            t += 1000 * MS;
            status_readouts.rate_add(r, t, i * 100L);
        }
        assertEquals(1.0, status_readouts.rate_hz(r), 1e-9);
        t += 30_001 * MS;
        status_readouts.rate_add(r, t, 5000);
        assertTrue("a fix 30.001 s after the last one", Double.isNaN(status_readouts.rate_hz(r)));
        final HashMap<String, Object> out = new HashMap<>();
        status_readouts.put_rates(r, out);
        assertFalse(out.containsKey("rx_rate_hz"));
        assertFalse(out.containsKey("rx_bytes_per_s"));
        // one fix alone, and the byte counter going back over a slow interval
        final status_readouts.rates one = new status_readouts.rates();
        status_readouts.rate_add(one, t, 0);
        assertTrue(Double.isNaN(status_readouts.rate_hz(one)));
        status_readouts.rate_add(one, t + 8000 * MS, -1);
        assertEquals(0.125, status_readouts.rate_hz(one), 1e-9);
        assertTrue(Double.isNaN(status_readouts.rate_bps(one)));
        // 10 Hz: the whole window, not the last interval
        final status_readouts.rates f = new status_readouts.rates();
        for (int i = 0; i < 100; i++)
            status_readouts.rate_add(f, (1000 + i * 100L + (i == 99 ? 40 : 0)) * MS, i * 10L);
        assertEquals(10.0, status_readouts.rate_hz(f), 0.2);
    }
}
