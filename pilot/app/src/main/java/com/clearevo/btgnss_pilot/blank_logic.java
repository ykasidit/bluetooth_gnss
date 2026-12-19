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
}
