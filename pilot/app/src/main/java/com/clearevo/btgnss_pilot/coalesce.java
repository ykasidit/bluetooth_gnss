package com.clearevo.btgnss_pilot;

import org.jspecify.annotations.Nullable;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Newest view state wins (pure, lock-free): the reader thread offers at 10 Hz, the UI takes at most once per frame.
 * One atomic swap each way, so every offered state is either taken once or replaced once (counted in dropped).
 */
public final class coalesce {
    private coalesce() {
    }

    public static final class slot {
        final AtomicReference<@Nullable String> state = new AtomicReference<>(null);
        final AtomicLong offered = new AtomicLong(), taken = new AtomicLong(), dropped = new AtomicLong();
    }

    public static slot offer(slot s, @Nullable String state) {
        if (state == null)
            return s;
        s.offered.incrementAndGet();
        if (s.state.getAndSet(state) != null)
            s.dropped.incrementAndGet();
        return s;
    }

    /** The newest state, or null when nothing new arrived since the last take. */
    public static @Nullable String take(slot s) {
        final String v = s.state.getAndSet(null);
        if (v != null)
            s.taken.incrementAndGet();
        return v;
    }

    public static long dropped(slot s) {
        return s.dropped.get();
    }

    public static long offered(slot s) {
        return s.offered.get();
    }
}
