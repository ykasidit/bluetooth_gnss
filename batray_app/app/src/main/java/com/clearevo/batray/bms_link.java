package com.clearevo.batray;

import com.clearevo.libbluetooth_gnss_service.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

// The connection to one battery: ONE loop on its own thread (house rules), the only writer of its state. The line it is
// on is the state: connect (up to 3 tries) -> serve until it falls or goes quiet -> wait -> again, for as long as the
// app watches. Android's callbacks and the person's taps only post to the queue; every wait has a timeout. Two
// batteries never connect at the same time (one Bluetooth connect at a time, app-wide).
public final class bms_link {
    static final String TAG = "bms";
    static final Semaphore CONNECTING = new Semaphore(1, true);
    static final int QUEUE_MAX = 1024;
    public static final int CMD_NOW = 1, CMD_BT_ON = 2;

    /** What everybody else reads; a new one is published at every change. */
    public static final class view {
        public final String phase; // connecting | reading | waiting | stopped
        public final int attempt;
        public final long next_at;                      // waiting: when it goes on (monotonic)
        public final @Nullable String reading, info, settings; // the decoder's JSON
        public final long reading_at, reading_wall_ms;  // NONE = no reading yet
        public final int drops, fails;                  // of the last hour
        public final String why;                        // the last failure, for a person
        private final boolean fed;                      // this link gave a reading

        view(String phase, int attempt, long next_at, @Nullable String reading, @Nullable String info, @Nullable String settings, long reading_at, long reading_wall_ms, int drops, int fails, String why, boolean fed) {
            this.fed = fed;
            this.phase = phase;
            this.attempt = attempt;
            this.next_at = next_at;
            this.reading = reading;
            this.info = info;
            this.settings = settings;
            this.reading_at = reading_at;
            this.reading_wall_ms = reading_wall_ms;
            this.drops = drops;
            this.fails = fails;
            this.why = why;
        }

        /** Up and reading now: a new link over an old reading is not. */
        boolean live() {
            return phase.equals("reading") && fed;
        }
    }

    /** Called on the link's thread for every reading (JSON, wall clock ms). */
    interface on_reading {
        void got(bms_link l, String reading, long wall_ms);
    }

    volatile boolean auto = true; // "Reconnect by itself"
    private boolean fed;
    private boolean quiet;        // how the last link ended; the loop's own
    final int id, slot;     // the battery's number, and its place at the relay and in native_bms
    final String addr, key; // key = its readings' name in the store
    volatile String name; // the person can change it while the link is up
    final ble_port port;
    final link_logic.limits lim;
    final LongSupplier clock;
    final on_reading sink;
    final LinkedBlockingQueue<ble_port.ev> q = new LinkedBlockingQueue<>(QUEUE_MAX);
    final AtomicBoolean stop = new AtomicBoolean();
    final newest<view> shown;
    final AtomicReference<@Nullable Thread> thread = new AtomicReference<>(null);

    // the loop's own (its thread only)
    private long gen;
    private String phase = "connecting", why = "";
    private int attempt;
    private long next_at = link_logic.NONE, reading_at = link_logic.NONE, reading_wall = link_logic.NONE;
    private @Nullable String reading, info, settings;
    private final ArrayDeque<Long> drops = new ArrayDeque<>(), fails = new ArrayDeque<>();
    private int others;

    bms_link(int id, int slot, String name, String addr, ble_port port, link_logic.limits lim, LongSupplier clock, on_reading sink) {
        this(id, slot, name, name, addr, port, lim, clock, sink);
    }

    bms_link(int id, int slot, String name, String key, String addr, ble_port port, link_logic.limits lim, LongSupplier clock, on_reading sink) {
        this.id = id;
        this.slot = slot;
        this.name = name;
        this.key = key;
        this.addr = addr;
        this.port = port;
        this.lim = lim;
        this.clock = clock;
        this.sink = sink;
        this.shown = new newest<>(new view("connecting", 0, link_logic.NONE, null, null, null, link_logic.NONE, link_logic.NONE, 0, 0, "", false));
    }

    static void start(bms_link l) {
        final Thread t = new Thread(() -> supervise(l), "bms_" + l.id);
        t.setDaemon(true);
        if (l.thread.compareAndSet(null, t))
            t.start();
    }

    /** Ends the loop; never blocks. */
    static void stop(bms_link l) {
        l.stop.set(true);
        final Thread t = l.thread.get();
        if (t != null)
            t.interrupt();
    }

    static boolean await_end(bms_link l, long ms) throws InterruptedException {
        final Thread t = l.thread.get();
        if (t == null)
            return true;
        t.join(ms);
        return !t.isAlive();
    }

    /** CMD_NOW, CMD_BT_ON: ends a wait early. */
    static void tell(bms_link l, int cmd) {
        l.q.offer(new ble_port.ev(0, ble_port.ev.CMD, cmd, ble_port.NO_DATA));
    }

    private static void supervise(bms_link l) {
        while (!l.stop.get()) {
            try {
                run(l);
            } catch (InterruptedException e) {
                break;
            } catch (Throwable e) { // a bug must not end the watch: say it, close the link, start again
                Log.repeat(TAG, "loop " + l.id + e.getClass().getSimpleName(), l.name + ": the loop failed and starts again\n" + Log.short_stack(e, 6));
                l.port.close();
                try {
                    Thread.sleep(l.lim.backoff_ms[0]);
                } catch (InterruptedException x) {
                    break;
                }
            }
        }
        l.port.close();
        l.phase = "stopped";
        publish(l);
        Log.d(TAG, l.name + ": stopped");
    }

    private static void run(bms_link l) throws InterruptedException {
        int failed = 0; // rounds in a row without a reading
        while (!l.stop.get()) {
            final boolean up = connect(l);
            final boolean got = up && serve(l);
            failed = got ? 0 : failed + 1;
            if (!up)
                note(l.fails, l.clock.getAsLong()); // a round of tries, as the page counts
            wait_next(l, link_logic.backoff(failed, up && l.quiet, l.lim));
        }
    }

    private static final AtomicLong TURNS = new AtomicLong();

    /** False when one battery's connect holds the turn for all of `ms`, longer than gatt_port lets a try last: Android
     *  itself hangs there, so go on beside it. Batteries taking turns are waited for. */
    private static boolean take_turn(long ms) throws InterruptedException {
        for (;;) {
            final long before = TURNS.get();
            if (CONNECTING.tryAcquire(ms, TimeUnit.MILLISECONDS)) {
                TURNS.incrementAndGet();
                return true;
            }
            if (TURNS.get() == before)
                return false;
        }
    }

    /** One round: up to 3 tries, a fresh Bluetooth client each. */
    private static boolean connect(bms_link l) throws InterruptedException {
        for (int n = 1; n <= l.lim.tries; n++) {
            l.phase = "connecting";
            l.attempt = n;
            publish(l);
            final boolean turn = take_turn(l.lim.turn_ms);
            if (!turn)
                Log.repeat(TAG, "turn " + l.id, l.name + ": another battery's connect does not end, going on without waiting");
            final long t0 = l.clock.getAsLong();
            try {
                l.gen++;
                l.q.clear();
                native_bms.open(l.slot);
                l.port.open(l.addr, l.gen, l.q);
                final long c = Log.repeat_count("connect " + l.id);
                Log.d(TAG, l.name + ": connected on try " + n + " in " + (l.clock.getAsLong() - t0) + " ms" + (c > 0 ? ", after " + c + " failed tries" : ""));
                Log.repeat_reset("connect " + l.id);
                l.why = "";
                return true;
            } catch (IOException e) {
                l.port.close();
                l.why = String.valueOf(e.getMessage());
                Log.repeat(TAG, "connect " + l.id, l.name + ": try " + n + " failed after " + (l.clock.getAsLong() - t0) + " ms: " + l.why);
            } finally {
                if (turn)
                    CONNECTING.release();
            }
            if (n < l.lim.tries)
                Thread.sleep(l.lim.gap_ms);
        }
        return false;
    }

    /** A link that is up, until it falls: true when it gave a reading. */
    private static boolean serve(bms_link l) throws InterruptedException {
        final link_logic.marks m = new link_logic.marks();
        final long t0 = l.clock.getAsLong();
        m.up = t0;
        l.others = 0;
        l.fed = false;
        l.phase = "reading";
        l.attempt = 0;
        publish(l);
        String end;
        l.quiet = false;
        try {
            for (;;) {
                final ble_port.ev e = l.q.poll(l.lim.tick_ms, TimeUnit.MILLISECONDS);
                final long now = l.clock.getAsLong();
                if (e != null && e.gen == l.gen) {
                    if (e.kind == ble_port.ev.DOWN) {
                        end = "the link dropped (Android code " + e.status + ")";
                        break;
                    }
                    if (e.kind == ble_port.ev.DATA) {
                        if (m.rx != link_logic.NONE && now - m.rx > l.lim.stale_ms) { // it waited while the app stood still: old news
                            end = "the app stood still for " + (now - m.rx) / 1000 + " s";
                            break;
                        }
                        take(l, m, e.data, now);
                    }
                }
                final int s = link_logic.step(m, now, l.lim);
                if (s == link_logic.STALL) {
                    l.quiet = true;
                    end = "no reading for " + (now - (m.reading == link_logic.NONE ? m.up : m.reading)) / 1000 + " s";
                    break;
                }
                if (s == link_logic.NOTHING)
                    continue;
                if (s == link_logic.ASK)
                    m.asks++;
                if (s != link_logic.HANDSHAKE)
                    Log.repeat(TAG, "ask " + l.id + s, l.name + (s == link_logic.ASK ? ": no cell readings yet, asking again" : ": quiet for 3 s, asking again"));
                m.asked = now;
                l.port.write(link_logic.command(link_logic.CMD_CELL_INFO));
            }
        } catch (IOException e) {
            end = String.valueOf(e.getMessage());
        } finally {
            l.port.close();
        }
        final boolean got = m.reading != link_logic.NONE;
        note(l.drops, l.clock.getAsLong());
        l.why = end;
        final long up_s = (l.clock.getAsLong() - t0) / 1000;
        if (got && up_s >= 600) // a link that held is news when it ends; one that keeps falling is counted
            Log.repeat_reset("end " + l.id);
        Log.repeat(TAG, "end " + l.id, l.name + ": " + end + ", after " + up_s + " s" + (got ? "" : " without a reading"));
        return got;
    }

    private static void take(bms_link l, link_logic.marks m, byte[] data, long now) {
        m.rx = now;
        final String s = native_bms.feed(l.slot, data);
        if (s == null || s.length() <= 2)
            return;
        try {
            final JSONArray a = new JSONArray(s);
            for (int i = 0; i < a.length(); i++) {
                final JSONObject o = a.getJSONObject(i);
                final String k = o.optString("k");
                switch (k) {
                    case "info":
                        m.info = true;
                        l.info = o.getJSONObject("v").toString();
                        break;
                    case "settings":
                        m.settings = now;
                        l.settings = o.getJSONObject("v").toString();
                        break;
                    case "data":
                        if (m.first_cell == link_logic.NONE) {
                            m.first_cell = now;
                            Log.d(TAG, l.name + ": first reading " + (now - m.up) + " ms after the link came up, " + (m.asks + 1) + " asks");
                        }
                        m.reading = now;
                        l.fed = true;
                        l.reading = o.getJSONObject("v").toString();
                        l.reading_at = now;
                        l.reading_wall = System.currentTimeMillis();
                        l.sink.got(l, l.reading, l.reading_wall);
                        break;
                    case "bad":
                        if (m.first_cell == link_logic.NONE)
                            m.first_cell = now; // it streams, only not in a layout we know: the stall ends it
                        Log.repeat(TAG, "bad " + l.id, l.name + ": a cell frame in an unknown layout");
                        break;
                    case "other":
                        if (l.others++ < 3)
                            Log.repeat(TAG, "other " + l.id, l.name + ": not a frame: " + o.optString("hex"));
                        break;
                    default:
                        Log.repeat(TAG, "note " + l.id + o.optString("text"), l.name + ": " + o.optString("text"));
                }
            }
        } catch (JSONException e) {
            Log.repeat(TAG, "json " + l.id, l.name + ": the decoder's answer was not readable");
        }
        publish(l);
    }

    private static void wait_next(bms_link l, long ms) throws InterruptedException {
        final long until = l.clock.getAsLong() + ms;
        l.phase = "waiting";
        l.attempt = 0;
        l.next_at = until;
        publish(l);
        for (;;) {
            final boolean auto = l.auto;
            final long left = until - l.clock.getAsLong(), next = auto ? until : link_logic.NONE;
            if (l.stop.get() || (auto && left <= 0))
                break;
            if (l.next_at != next) {
                l.next_at = next;
                publish(l);
            }
            final ble_port.ev e = l.q.poll(auto ? Math.min(left, 1000) : 1000, TimeUnit.MILLISECONDS);
            if (e != null && e.kind == ble_port.ev.CMD && (l.auto || e.status == CMD_NOW))
                break; // "try now", or Bluetooth came back
        }
        l.next_at = link_logic.NONE;
    }

    static final long HOUR_MS = 3600_000;

    private static void note(ArrayDeque<Long> d, long now) {
        d.addLast(now);
        while (d.size() > 999)
            d.removeFirst();
    }

    private static int hour(ArrayDeque<Long> d, long now) {
        while (!d.isEmpty() && now - d.getFirst() > HOUR_MS)
            d.removeFirst();
        return d.size();
    }

    private static void publish(bms_link l) {
        final long now = l.clock.getAsLong();
        l.shown.set(new view(l.phase, l.attempt, l.next_at, l.reading, l.info, l.settings, l.reading_at, l.reading_wall, hour(l.drops, now), hour(l.fails, now), l.why, l.fed));
    }
}
