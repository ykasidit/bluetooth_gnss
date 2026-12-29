package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** Review round 3 (Fable): the app against BatRay's page, value by value. One failing test per finding; the expected
 *  values are the page's own, got by running its modules in node (clearevo_online_tools public/batray, 0.9.112). */
public class test_review3_fable {
    final List<bms_link> all = new ArrayList<>();

    @After
    public void end() throws Exception {
        for (final bms_link l : all)
            bms_link.stop(l);
        for (final bms_link l : all)
            assertTrue("the loop ends at stop", bms_link.await_end(l, 3000));
    }

    bms_link link(int id, ble_port p, AtomicInteger got) {
        final bms_link l = new bms_link(id, id, "Bank " + id, "AA:BB:CC:00:00:0" + id, p, test_link.fast(), () -> System.nanoTime() / 1_000_000, (x, r, t) -> got.incrementAndGet());
        all.add(l);
        bms_link.start(l);
        return l;
    }

    // R3-1. "fails" of a battery, in the status every viewer gets (status.packs[].fails: the reader sheet, the log line
    // "fails/h=", the weak-link line), is on the page the count of failed reconnect ROUNDS of the last hour: app.js
    // onConnFailed -> linkEvent(lq, 'fails') runs once when the three tries of a round are spent (conn.js connect():
    // h.failed only when retryDecision says no more). The app counts every TRY (bms_link.connect: note(l.fails) in the
    // catch of each one), so the same hour beside the same battery reads three times worse from the app than from a
    // Chrome reader. node: six refused connects through conn-logic retryDecision + status-logic linkEvent ->
    // {"drops":0,"fails":2}.
    @Test
    public void r3_1_failed_reconnects_are_counted_as_the_page_counts_them() throws Exception {
        final fake_bms b = new fake_bms(10);
        b.refuse = 6; // two whole rounds of three tries, then it connects
        final AtomicInteger got = new AtomicInteger();
        final bms_link l = link(1, b, got);
        test_link.until("a reading", () -> got.get() > 2);
        assertEquals("the premise: six connects were refused", 7, b.opens.get());
        assertEquals("failed reconnect rounds of the last hour, as the page's status says them", 2, l.shown.get().fails);
    }

    // R3-2. What the status says of each battery (status.packs[].v and .a: the viewer's "reader is away" box and its
    // reader sheet print them as they come) is rounded to two decimals by the page (app.js readerPacks:
    // Math.round(packV * 100) / 100); the app sends three (relay_logic.or_null). A viewer reads "51.837 V" from the app
    // where the page says "51.84 V". node: Math.round(51.8371 * 100) / 100 = 51.84, Math.round(-10.1299 * 100) / 100 = -10.13.
    @Test
    public void r3_2_the_status_gives_volts_and_amps_as_the_page_gives_them() throws Exception {
        final relay_logic.pack p = new relay_logic.pack(0, 0, "Bank 1", true, "{\"ok\":true,\"soc\":55,\"packV\":51.8371,\"current\":-10.1299}", null, null, 1_000_000, 0, 0);
        final relay_logic.phone ph = new relay_logic.phone(80, true, 60, "0.1.1", "Android 14", true);
        JSONObject status = null;
        for (final relay_logic.out o : relay_logic.due(new relay_logic.sent(), List.of(p), ph, "x", 0, 0, 1_000_500))
            if (o.kind.equals("status"))
                status = new JSONObject(o.value);
        assertTrue("a status goes out with the first messages", status != null);
        final JSONArray packs = status.getJSONArray("packs");
        assertEquals(51.84, packs.getJSONObject(0).getDouble("v"), 0);
        assertEquals(-10.13, packs.getJSONObject(0).getDouble("a"), 0);
    }

    // R3-3. The wait before the next connect after a link that GAVE readings and then fell. The page (conn-logic.js
    // afterEnd, RECONNECT_S): 10 s after a link that fell, 3 s after one that went quiet (the BMS is there, only its stream
    // stopped: come back fast), and for rounds in a row without a reading 10, 20, 40, 60 s. The app has one table
    // (link_logic.limits.backoff_ms) whose first place is 5 s for both ends: neither of the page's two values, and no
    // word in the README why. node: afterEnd('down', fails 0..5) -> 10, 10, 20, 40, 60, 60; afterEnd('stalled', fails
    // 0..6) -> 3, 3, 6, 12, 24, 48, 60. This test holds the first: the wait after a link that fell. (The quiet link's
    // 3 s needs backoff() to know how the link ended; when it does, add it here.)
    @Test
    public void r3_3_the_wait_after_a_link_that_fell_is_the_pages() {
        final link_logic.limits l = new link_logic.limits();
        final long[] page = {10_000, 10_000, 20_000, 40_000, 60_000, 60_000};
        for (int fails = 0; fails < page.length; fails++)
            assertEquals("after " + fails + " rounds in a row without a reading", page[fails], link_logic.backoff(fails, l));
    }

    // R3-4. One connect at a time, app-wide (bms_link.CONNECTING): right, but the wait for the turn has no end
    // (CONNECTING.acquire()), and its holder is "bounded by gatt_port's own timeouts" only where gatt_port waits for a
    // callback. Android's own calls in between (connectGatt, requestMtu, discoverServices, writeDescriptor, disconnect,
    // close) are calls into the Bluetooth process; on Android 12 and older they have no time limit of their own, and
    // a Bluetooth process that hangs (the "wedged stack" of the owner's logs) holds them. Then one battery's try holds
    // the turn for good and no other battery ever connects again after its next drop, with the service up, the
    // notification saying "Watching 2 batteries", and nothing in the log but the silence alerts. House rule: every wait
    // has a timeout. Here battery 1's Bluetooth call never returns; battery 2 is healthy and must still be read.
    // (The bound is the fixer's to choose; give it a field in link_logic.limits so test_link.fast() can shorten it.)
    @Test
    public void r3_4_a_bluetooth_call_that_never_returns_on_one_battery_does_not_keep_the_others_from_connecting() throws Exception {
        final CountDownLatch entered = new CountDownLatch(1);
        final ble_port hung = new ble_port() {
            @Override
            public void open(String addr, long gen, BlockingQueue<ev> out) throws InterruptedException {
                entered.countDown();
                new CountDownLatch(1).await(); // the call into Android that does not come back
            }

            @Override
            public void write(byte[] b) {
            }

            @Override
            public void close() {
            }
        };
        final AtomicInteger none = new AtomicInteger(), got = new AtomicInteger();
        link(1, hung, none);
        assertTrue("the premise: battery 1 is in its connect", entered.await(2, java.util.concurrent.TimeUnit.SECONDS));
        link(2, new fake_bms(10), got);
        for (int i = 0; i < 600 && got.get() == 0; i++) // 3 s: 120 s of the links' own clock (test_link.FAST)
            Thread.sleep(5);
        assertTrue("battery 2 is read although battery 1's connect never returns", got.get() > 0);
    }
}
