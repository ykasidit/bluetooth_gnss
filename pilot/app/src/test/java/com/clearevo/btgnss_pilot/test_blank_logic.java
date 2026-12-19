// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
package com.clearevo.btgnss_pilot;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import org.junit.Test;

/**
 * blank_logic.is_blank (docs/pilot_spec.md amendment A6): the judge of a PixelCopy of the WebView. A blank
 * WebView after background / foreground has an intact DOM, so only Java can see it.
 */
public class test_blank_logic {
    static int[] filled(int n, int argb) {
        int[] p = new int[n];
        Arrays.fill(p, argb);
        return p;
    }

    @Test
    public void one_colour_is_blank() {
        assertTrue(blank_logic.is_blank(filled(32 * 32, 0xFFFFFFFF), 0));
        assertTrue(blank_logic.is_blank(filled(32 * 32, 0xFF000000), 0));
        assertTrue("fully transparent too", blank_logic.is_blank(filled(32 * 32, 0x00000000), 8));
        assertTrue(blank_logic.is_blank(new int[] { 0xFF123456 }, 0));
    }

    @Test
    public void a_drawn_view_is_not_blank() {
        int[] p = filled(32 * 32, 0xFF0B1B2B);
        p[500] = 0xFF39D98A;
        assertFalse("one satellite dot is a picture", blank_logic.is_blank(p, 8));
        int[] ramp = new int[32 * 32];
        for (int i = 0; i < ramp.length; i++)
            ramp[i] = 0xFF000000 | (i % 256) << 8;
        assertFalse(blank_logic.is_blank(ramp, 8));
        int[] last = filled(64, 0xFF202020);
        last[63] = 0xFFFFFFFF;
        assertFalse("the last pixel counts", blank_logic.is_blank(last, 8));
    }

    @Test
    public void noise_within_the_tolerance_is_still_blank() {
        int[] p = filled(1024, 0xFF808080);
        p[1] = 0xFF888078;
        p[7] = 0xFF7C8480;
        assertTrue(blank_logic.is_blank(p, 8));
        assertFalse("the same picture with no tolerance", blank_logic.is_blank(p, 0));
        p[9] = 0xFF898080;
        assertFalse("9 over on red", blank_logic.is_blank(p, 8));
    }

    @Test
    public void each_channel_counts_alpha_included() {
        for (int shift : new int[] { 0, 8, 16, 24 }) {
            int[] p = filled(16, 0x80808080);
            p[3] = 0x80808080 + (0x20 << shift);
            assertFalse("channel at bit " + shift, blank_logic.is_blank(p, 8));
            p[3] = 0x80808080 - (0x20 << shift);
            assertFalse("channel at bit " + shift + ", lower", blank_logic.is_blank(p, 8));
        }
        int[] p = filled(16, 0xFF0000FF);
        p[5] = 0xFF0001FE;
        assertTrue("a carry between channels is 1 in each, not a big step", blank_logic.is_blank(p, 1));
        p = filled(16, 0xFFFFFFFF);
        p[5] = 0x00FFFFFF;
        assertFalse("high alpha against none (the int's sign bit)", blank_logic.is_blank(p, 8));
    }

    @Test
    public void no_pixels_is_no_evidence() {
        assertFalse(blank_logic.is_blank(null, 8));
        assertFalse(blank_logic.is_blank(new int[0], 8));
    }

    @Test
    public void a_negative_tolerance_is_none() {
        int[] p = filled(16, 0xFF101010);
        assertTrue(blank_logic.is_blank(p, -5));
        p[2] = 0xFF101011;
        assertFalse(blank_logic.is_blank(p, -5));
    }

    /** review R1 S5: a frozen surface is not uniform, so is_blank misses it; the beat block's captures do not. */
    @Test
    public void captures_of_the_beat_block_that_stay_alike_are_a_frozen_surface() {
        int[] dark = filled(16, 0xFF202020), light = filled(16, 0xFF808080);
        assertTrue(blank_logic.all_alike(new int[][] { dark, dark.clone(), dark.clone() }, 8));
        assertFalse("the block changed: drawn", blank_logic.all_alike(new int[][] { dark, dark, light }, 8));
        assertFalse(blank_logic.all_alike(new int[][] { light, dark, dark }, 8));
        int[] noisy = dark.clone();
        noisy[3] = 0xFF242424;
        assertTrue("within the tolerance", blank_logic.all_alike(new int[][] { dark, noisy }, 8));
    }

    @Test
    public void too_few_or_broken_captures_are_no_evidence_of_a_freeze() {
        int[] a = filled(16, 0xFF202020);
        assertFalse(blank_logic.all_alike(null, 8));
        assertFalse(blank_logic.all_alike(new int[][] { a }, 8));
        assertFalse(blank_logic.all_alike(new int[][] { a, null }, 8));
        assertFalse(blank_logic.all_alike(new int[][] { a, new int[0] }, 8));
        assertFalse("different sizes", blank_logic.all_alike(new int[][] { a, filled(4, 0xFF202020) }, 8));
    }
}
