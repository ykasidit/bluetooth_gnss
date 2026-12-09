package com.clearevo.libbluetooth_gnss_service;

/**
 * Pure: the GPS week rollover. The broadcast week number has 10 bits, so a receiver whose
 * firmware does not carry the era (many made before April 2019) reports a date exactly 1024
 * weeks back, with a correct time of day and position. gpsd and RTKLIB resolve the era from a
 * reference clock; here the phone's clock is the reference. Only a date that is a whole number
 * of eras behind it, within NEAR_MS, is taken as a rollover: anything else (a simulator, a
 * replayed file, a phone clock that is itself wrong) is left as it came.
 */
public final class gnss_time {

    public static final long ERA_MS = 1024L * 7 * 86_400_000L;
    static final long NEAR_MS = 7L * 86_400_000L;
    static final int ERAS_MAX = 2; // GPS time starts in 1980: two eras back from the third

    private gnss_time() {
    }

    /** How many 1024-week eras the receiver's date is behind the reference clock; 0 = not a rollover. */
    public static int eras_behind(long gnss_ms, long ref_ms) {
        if (gnss_ms <= 0 || ref_ms <= 0)
            return 0;
        for (int k = 1; k <= ERAS_MAX; k++) {
            if (Math.abs(gnss_ms + k * ERA_MS - ref_ms) <= NEAR_MS)
                return k;
        }
        return 0;
    }
}
