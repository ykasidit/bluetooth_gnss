// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
package com.clearevo.btgnss_pilot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

/** coalesce (docs/pilot_spec.md "Data path" 4, amendment A16): one slot, the newest state wins. */
public class test_coalesce {
    @Test
    public void an_empty_slot_gives_nothing() {
        coalesce.slot s = new coalesce.slot();
        assertNull(coalesce.take(s));
        assertNull("still nothing", coalesce.take(s));
        assertEquals(0, coalesce.dropped(s));
    }

    @Test
    public void what_was_offered_is_taken_once() {
        coalesce.slot s = new coalesce.slot();
        assertSame("offer returns its slot", s, coalesce.offer(s, "a"));
        assertEquals("a", coalesce.take(s));
        assertNull("taken means gone", coalesce.take(s));
        assertEquals("nothing was replaced", 0, coalesce.dropped(s));
    }

    @Test
    public void the_newest_wins_and_the_replaced_ones_are_counted() {
        coalesce.slot s = new coalesce.slot();
        coalesce.offer(s, "1");
        coalesce.offer(s, "2");
        coalesce.offer(s, "3");
        assertEquals(2, coalesce.dropped(s));
        assertEquals("3", coalesce.take(s));
        assertEquals("taking does not change the count", 2, coalesce.dropped(s));
        coalesce.offer(s, "4");
        assertEquals("an offer into an empty slot drops nothing", 2, coalesce.dropped(s));
        coalesce.offer(s, "5");
        assertEquals(3, coalesce.dropped(s));
        assertEquals("5", coalesce.take(s));
    }

    @Test
    public void a_null_state_is_not_an_offer() {
        coalesce.slot s = new coalesce.slot();
        assertSame(s, coalesce.offer(s, null));
        assertNull(coalesce.take(s));
        coalesce.offer(s, "kept");
        coalesce.offer(s, null);
        assertEquals("a null neither replaces nor counts", 0, coalesce.dropped(s));
        assertEquals("kept", coalesce.take(s));
    }

    @Test
    public void two_slots_share_nothing() {
        coalesce.slot a = new coalesce.slot(), b = new coalesce.slot();
        coalesce.offer(a, "a1");
        coalesce.offer(a, "a2");
        coalesce.offer(b, "b1");
        assertEquals(1, coalesce.dropped(a));
        assertEquals(0, coalesce.dropped(b));
        assertEquals("b1", coalesce.take(b));
        assertEquals("a2", coalesce.take(a));
    }

    /** A hidden activity takes nothing for a day: the slot holds one state, the rest are counted. */
    @Test
    public void a_day_at_10_hz_without_a_take_holds_one_state() {
        coalesce.slot s = new coalesce.slot();
        long n = 864_000;
        for (long i = 1; i <= n; i++)
            coalesce.offer(s, Long.toString(i));
        assertEquals(n - 1, coalesce.dropped(s));
        assertEquals(Long.toString(n), coalesce.take(s));
        assertNull(coalesce.take(s));
    }

    /**
     * Liveness and accounting with the reader thread offering and the UI thread taking: every state is either
     * taken or counted as dropped, takes come in order, and both threads end (join with a timeout).
     */
    @Test
    public void a_writer_and_a_taker_on_two_threads_lose_nothing_uncounted() throws Exception {
        final coalesce.slot s = new coalesce.slot();
        final long n = 300_000;
        final AtomicLong taken = new AtomicLong();
        final AtomicReference<String> wrong = new AtomicReference<>();
        final AtomicBoolean done = new AtomicBoolean();
        Thread writer = new Thread(() -> {
            for (long i = 1; i <= n; i++)
                coalesce.offer(s, Long.toString(i));
            done.set(true);
        }, "writer");
        Thread taker = new Thread(() -> {
            long last = 0;
            for (;;) {
                boolean was_done = done.get();
                String v = coalesce.take(s);
                if (v == null) {
                    if (was_done)
                        return;
                    Thread.onSpinWait(); // a spin hint, not the scheduler (Error Prone ThreadPriorityCheck)
                    continue;
                }
                long x = Long.parseLong(v);
                if (x <= last)
                    wrong.compareAndSet(null, x + " taken after " + last);
                last = x;
                taken.incrementAndGet();
            }
        }, "taker");
        taker.start();
        writer.start();
        writer.join(20_000);
        taker.join(20_000);
        assertFalse("writer hung", writer.isAlive());
        assertFalse("taker hung", taker.isAlive());
        assertNull(wrong.get(), wrong.get());
        assertNull("the slot is empty at the end", coalesce.take(s));
        assertEquals("taken + dropped = offered", n, taken.get() + coalesce.dropped(s));
        assertTrue("the taker saw states", taken.get() >= 1);
    }
}
