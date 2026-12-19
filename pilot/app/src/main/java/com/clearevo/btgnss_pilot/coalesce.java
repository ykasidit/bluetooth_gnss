package com.clearevo.btgnss_pilot;

/**
 * Newest view state wins (pure, thread-safe slot): the reader thread offers at 10 Hz, the UI takes
 * at most once per frame; a state replaced before it was taken is counted in dropped.
 */
public final class coalesce {
    private coalesce() {
    }

    public static final class slot {
        String state;
        long offered, taken, dropped;
    }

    public static slot slot() {
        return new slot();
    }

    public static slot offer(slot s, String state) {
        if (state == null)
            return s;
        synchronized (s) { // takes no other lock, calls nothing
            if (s.state != null)
                s.dropped++;
            s.state = state;
            s.offered++;
        }
        return s;
    }

    /** The newest state, or null when nothing new arrived since the last take. */
    public static String take(slot s) {
        synchronized (s) {
            final String v = s.state;
            s.state = null;
            if (v != null)
                s.taken++;
            return v;
        }
    }

    public static long dropped(slot s) {
        synchronized (s) {
            return s.dropped;
        }
    }

    public static long offered(slot s) {
        synchronized (s) {
            return s.offered;
        }
    }
}
