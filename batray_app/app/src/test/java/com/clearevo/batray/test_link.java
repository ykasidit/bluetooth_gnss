package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/** The loop of one battery against a BMS that misbehaves; its clock runs 40 times faster. */
public class test_link {
    static final int FAST = 40;
    final List<bms_link> all = new ArrayList<>();
    final AtomicInteger got = new AtomicInteger();

    static link_logic.limits fast() {
        final link_logic.limits l = new link_logic.limits();
        l.stale_ms /= FAST;
        l.startup_ms /= FAST;
        l.handshake_ms /= FAST;
        l.nudge_ms /= FAST;
        l.quick_ms /= FAST;
        l.tick_ms = 2;
        l.gap_ms /= FAST;
        for (int i = 0; i < l.backoff_ms.length; i++)
            l.backoff_ms[i] /= FAST;
        for (int i = 0; i < l.quiet_ms.length; i++)
            l.quiet_ms[i] /= FAST;
        l.turn_ms /= FAST;
        return l;
    }

    bms_link link(int id, fake_bms b) {
        final bms_link l = new bms_link(id, id, "Bank " + id, "AA:BB:CC:00:00:0" + id, b, fast(), () -> System.nanoTime() / 1_000_000, (x, r, t) -> got.incrementAndGet());
        all.add(l);
        bms_link.start(l);
        return l;
    }

    static void until(String what, BooleanSupplier ok) throws InterruptedException {
        for (int i = 0; i < 1000; i++) {
            if (ok.getAsBoolean())
                return;
            Thread.sleep(5);
        }
        throw new AssertionError("never: " + what);
    }

    @After
    public void end() throws Exception {
        for (final bms_link l : all)
            bms_link.stop(l);
        for (final bms_link l : all)
            assertTrue("the loop ends at stop", bms_link.await_end(l, 3000));
    }

    @Test
    public void reads_and_never_polls_a_bms_that_streams() throws Exception {
        final fake_bms b = new fake_bms(10);
        final bms_link l = link(1, b);
        until("20 readings", () -> got.get() >= 20);
        assertEquals("reading", l.shown.get().phase);
        assertTrue(l.shown.get().reading, l.shown.get().reading.contains("\"soc\":55"));
        assertTrue(l.shown.get().info.contains("JK_B1A24S15P"));
        assertEquals("one 0x97, one 0x96: it beeps at each", List.of(0x97, 0x96), b.commands);
        assertEquals(1, b.opens.get());
    }

    @Test
    public void two_refusals_then_a_link_then_a_drop_then_a_link() throws Exception {
        final fake_bms b = new fake_bms(10);
        b.refuse = 2;
        final bms_link l = link(1, b);
        until("reading", () -> got.get() > 0);
        assertEquals(3, b.opens.get());
        b.drop();
        until("waiting", () -> l.shown.get().phase.equals("waiting"));
        assertTrue(l.shown.get().why, l.shown.get().why.contains("dropped"));
        assertTrue("the last reading stays on the screen", l.shown.get().reading != null);
        final int n = got.get();
        until("reading again", () -> got.get() > n + 3);
        assertEquals(1, l.shown.get().drops);
        assertEquals("a round of tries that got there is no failure", 0, l.shown.get().fails);
    }

    @Test
    public void a_bms_that_does_not_serve_the_first_asks_is_asked_again() throws Exception {
        final fake_bms b = new fake_bms(10);
        b.ignore_asks = 3;
        link(1, b);
        until("reading", () -> got.get() > 0);
        assertEquals(List.of(0x97, 0x96, 0x96, 0x96, 0x96), b.commands);
        assertEquals("on the same link", 1, b.opens.get());
    }

    @Test
    public void silence_ends_the_link_and_it_comes_back() throws Exception {
        final fake_bms b = new fake_bms(10);
        final bms_link l = link(1, b);
        until("reading", () -> got.get() > 3);
        b.mute = true;
        until("given up", () -> l.shown.get().phase.equals("waiting"));
        assertTrue(l.shown.get().why, l.shown.get().why.startsWith("no reading for"));
        b.mute = false;
        final int n = got.get();
        until("reading again", () -> got.get() > n + 3);
        assertTrue(b.opens.get() >= 2);
    }

    @Test
    public void half_frames_and_a_dead_bms_give_no_reading_and_are_left() throws Exception {
        for (int i = 0; i < 2; i++) {
            final fake_bms b = new fake_bms(10);
            b.half = i == 0;
            b.dead = i == 1;
            final bms_link l = link(1 + i, b);
            until("tried again", () -> b.opens.get() >= 2);
            assertEquals(0, got.get());
            assertTrue(l.shown.get().reading == null);
        }
    }

    @Test
    public void weeks_of_refusals_wait_longer_each_time_and_try_now_ends_the_wait() throws Exception {
        final fake_bms b = new fake_bms(10);
        b.refuse = 1_000_000;
        final bms_link l = link(1, b);
        until("3 rounds", () -> b.opens.get() >= 9);
        until("a long wait", () -> l.shown.get().phase.equals("waiting") && l.shown.get().next_at - System.nanoTime() / 1_000_000 > 700);
        final int n = b.opens.get();
        b.refuse = 0;
        bms_link.tell(l, bms_link.CMD_NOW);
        until("at once", () -> b.opens.get() > n);
        until("reading", () -> got.get() > 0);
        assertEquals("every client is closed again", b.opens.get(), b.closes.get() + 1);
    }

    @Test
    public void two_batteries_never_connect_at_the_same_time_and_one_bad_one_does_not_stop_the_other() throws Exception {
        final AtomicInteger open = new AtomicInteger(), most = new AtomicInteger();
        final fake_bms good = new fake_bms(10), bad = new fake_bms(10);
        bad.refuse = 1_000_000;
        final ble_port g = counted(good, open, most), x = counted(bad, open, most);
        final AtomicInteger a = new AtomicInteger();
        final bms_link l1 = new bms_link(1, 1, "good", "AA:BB:CC:00:00:01", g, fast(), () -> System.nanoTime() / 1_000_000, (l, r, t) -> a.incrementAndGet());
        final bms_link l2 = new bms_link(2, 2, "bad", "AA:BB:CC:00:00:02", x, fast(), () -> System.nanoTime() / 1_000_000, (l, r, t) -> a.addAndGet(1000));
        all.add(l1);
        all.add(l2);
        bms_link.start(l1);
        bms_link.start(l2);
        for (int i = 0; i < 5; i++) {
            until("reading", () -> a.get() > 0);
            good.drop();
            a.set(0);
        }
        until("reading", () -> a.get() > 0);
        assertTrue(a.get() < 1000);
        assertEquals(1, most.get());
    }

    static ble_port counted(fake_bms b, AtomicInteger open, AtomicInteger most) {
        return new ble_port() {
            @Override
            public void open(String addr, long gen, java.util.concurrent.BlockingQueue<ev> out) throws java.io.IOException, InterruptedException {
                most.accumulateAndGet(open.incrementAndGet(), Math::max);
                try {
                    b.open(addr, gen, out);
                } finally {
                    open.decrementAndGet();
                }
            }

            @Override
            public void write(byte[] x) {
                b.write(x);
            }

            @Override
            public void close() {
                b.close();
            }
        };
    }

    @Test
    public void a_late_event_of_an_older_link_ends_nothing() throws Exception {
        final fake_bms b = new fake_bms(10);
        final bms_link l = link(1, b);
        until("reading", () -> got.get() > 3);
        l.q.offer(new ble_port.ev(0, ble_port.ev.DOWN, 8, ble_port.NO_DATA));
        final int n = got.get();
        until("still reading", () -> got.get() > n + 5);
        assertEquals(1, b.opens.get());
    }

    @Test
    public void command_frames_are_the_pages() {
        final byte[] f = link_logic.command(0x96);
        assertEquals(20, f.length);
        int s = 0;
        for (int i = 0; i < 19; i++)
            s += f[i] & 0xff;
        assertEquals((byte) s, f[19]);
        assertEquals((byte) 0x96, f[4]);
    }

    @Test
    public void bluetooth_is_restarted_rarely() {
        assertFalse(link_logic.reset_due(599_000, 0, 0, 0));
        assertTrue(link_logic.reset_due(600_000, 0, 0, 0));
        assertFalse("twice as long the second time", link_logic.reset_due(600_000 + 1_199_000, 0, 600_000, 1));
        assertTrue(link_logic.reset_due(600_000 + 1_200_000, 0, 600_000, 1));
        assertTrue("at most every 2 h", link_logic.reset_due(link_logic.RESET_MAX_WAIT_MS, 0, 0, 60));
        assertFalse(link_logic.reset_due(link_logic.RESET_MAX_WAIT_MS - 1, 0, 0, 60));
        assertFalse("readings came", link_logic.reset_due(10_000_000, 9_990_000, 0, 0));
    }

    /** "Reconnect by itself" off: a lost link stays lost, Bluetooth back on included, until "Try now" or the switch. */
    @Test
    public void without_reconnect_by_itself_only_the_person_connects_again() throws Exception {
        final fake_bms b = new fake_bms(10);
        final bms_link l = link(1, b);
        until("reading", () -> got.get() > 0);
        l.auto = false;
        b.drop();
        until("waiting", () -> l.shown.get().phase.equals("waiting") && l.shown.get().next_at == link_logic.NONE);
        bms_link.tell(l, bms_link.CMD_BT_ON);
        Thread.sleep(1500); // 60 s of the link's own clock
        assertEquals(1, b.opens.get());
        final int n = got.get();
        bms_link.tell(l, bms_link.CMD_NOW);
        until("again", () -> b.opens.get() == 2);
        until("reading again", () -> l.shown.get().phase.equals("reading") && got.get() > n);
        b.drop();
        until("waiting", () -> l.shown.get().phase.equals("waiting"));
        l.auto = true;
        until("by itself", () -> b.opens.get() == 3);
    }

    /** Live drive: a silent battery's new link said "connected" and the live page showed "viewing live" over an old reading. */
    @Test
    public void a_link_is_live_only_once_it_gave_a_reading_itself() throws Exception {
        final fake_bms b = new fake_bms(10);
        final bms_link l = link(1, b);
        until("live", () -> l.shown.get().live());
        b.mute = true;
        until("given up", () -> l.shown.get().phase.equals("waiting"));
        assertTrue(!l.shown.get().live());
        until("a new link, silent", () -> l.shown.get().phase.equals("reading"));
        assertTrue("an old reading is not this link's", !l.shown.get().live());
        b.mute = false;
        until("live again", () -> l.shown.get().live());
    }
}
