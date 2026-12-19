package com.clearevo.btgnss_pilot;

/** Judges a PixelCopy of the WebView (pure, A6): blank = every pixel within tolerance of the first, per channel. */
public final class blank_logic {
    private blank_logic() {
    }

    /** null or empty = false (no evidence); a negative tolerance is none. */
    public static boolean is_blank(int[] argb, int tolerance) {
        if (argb == null || argb.length == 0)
            return false;
        final int tol = Math.max(0, tolerance);
        final int first = argb[0];
        for (final int p : argb)
            for (int shift = 0; shift < 32; shift += 8)
                if (Math.abs(((p >>> shift) & 0xFF) - ((first >>> shift) & 0xFF)) > tol)
                    return false;
        return true;
    }

    /**
     * Frozen surface (review R1 S5): the page changes its beat block with every rendered state, so captures
     * of that block taken apart while states are sent differ; all alike = the surface is not being drawn.
     * Fewer than two captures, a null or an empty one, or captures of different sizes = false (no evidence).
     */
    public static boolean all_alike(int[][] caps, int tolerance) {
        if (caps == null || caps.length < 2)
            return false;
        final int tol = Math.max(0, tolerance);
        for (final int[] c : caps)
            if (c == null || c.length == 0 || c.length != caps[0].length)
                return false;
        for (int k = 1; k < caps.length; k++)
            for (int i = 0; i < caps[0].length; i++)
                for (int shift = 0; shift < 32; shift += 8)
                    if (Math.abs(((caps[k][i] >>> shift) & 0xFF) - ((caps[0][i] >>> shift) & 0xFF)) > tol)
                        return false;
        return true;
    }
}
