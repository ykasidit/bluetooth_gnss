package com.clearevo.libbluetooth_gnss_service;

/**
 * When the corrections link tries again and whether it stays up while the receiver is away
 * (WP14, Dec 2026). Pure: counts and times in, decisions out; the service is the shell.
 */
public final class ntrip_link_rules {
    private ntrip_link_rules() {
    }

    public static final long RETRY_FIRST_MS = 10_000; // the wait before 2026-12 for every retry
    public static final long RETRY_MAX_MS = 300_000; // 5 min: a caster that is down for hours is asked 12 times an hour
    public static final int RETRY_FLAT_TRIES = 6; // the first minute keeps the 10 s rhythm: a short outage (tunnel, cell hand-over) comes back at once
    // the receiver link lost while auto-reconnect retries: the caster stays connected this long
    public static final long KEEP_AWAY_MAX_NS = 600_000_000_000L; // 10 min

    /**
     * The wait before the next try after `tries` tries since the last stream that held a minute:
     * none before the first, 10 s for RETRY_FLAT_TRIES tries, then 20 s, 40 s ... up to RETRY_MAX_MS.
     */
    public static long retry_delay_ms(int tries) {
        if (tries <= 0)
            return 0;
        long d = RETRY_FIRST_MS;
        for (int i = RETRY_FLAT_TRIES; i < tries && d < RETRY_MAX_MS; i++)
            d *= 2;
        return Math.min(d, RETRY_MAX_MS);
    }

    /** A try is due: `delay_ms` passed since the last one (0 = none yet); monotonic ms. */
    public static boolean retry_due(long last_try_ms, long now_ms, int tries) {
        return last_try_ms == 0 || now_ms - last_try_ms > retry_delay_ms(tries);
    }

    /**
     * The receiver link ended: keep the caster's stream only when the link was lost (not the
     * person's Disconnect) and auto-reconnect is trying again.
     */
    public static boolean keep_caster(boolean link_lost, boolean auto_reconnecting) {
        return link_lost && auto_reconnecting;
    }

    /** The kept stream is closed after KEEP_AWAY_MAX_NS without the receiver; away_ns 0 = not away. */
    public static boolean keep_expired(long away_ns, long now_ns) {
        return away_ns != 0 && now_ns - away_ns >= KEEP_AWAY_MAX_NS;
    }
}
