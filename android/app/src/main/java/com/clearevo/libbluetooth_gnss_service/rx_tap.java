package com.clearevo.libbluetooth_gnss_service;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

/*
 * The tap behind the Receiver data page: what the receiver sends, copied from the one delivery
 * point of every source (rfcomm_conn_mgr.deliver_rx: Bluetooth classic, BLE, USB, TCP) into a
 * bounded queue while the page is open, and nothing otherwise (one volatile read per read).
 *
 * Threads: the reader threads only offer() (never block: a full queue drops the read and counts
 * it); the page's poll (main thread, the method channel) is the one reader of the queue and the
 * one writer of the framer. The page polls every 250 ms; a tap not polled for IDLE_NS closes
 * itself (the page was killed without closing it).
 *
 * Memory only: the lines hold positions and never go to the trace, logcat or the Log page.
 * Sends are logged as kind and length only (send_log_text).
 */
public final class rx_tap {

    public static final int QUEUE_BYTES_MAX = 512 * 1024; // bytes waiting for the page
    public static final int QUEUE_ENTRIES_MAX = 4096; // reads waiting (a BLE read is 20 bytes)
    public static final int POLL_LINES_MAX = 2000; // lines one poll hands over; older ones are counted
    public static final long IDLE_NS = 10_000_000_000L;
    public static final int SEND_MAX = 64 * 1024; // bytes one send may carry (a whole picked file)

    // one read from the receiver, or a decoded parser object
    static final class entry {
        final byte[] data;
        final int hint;
        final JSONObject obj;
        final long ts;

        entry(byte[] data, int hint, JSONObject obj, long ts) {
            this.data = data;
            this.hint = hint;
            this.obj = obj;
            this.ts = ts;
        }

        int bytes() {
            return data == null ? 64 : data.length;
        }
    }

    public static final class state {
        volatile boolean open = false;
        volatile long last_poll_ns = 0;
        final ArrayBlockingQueue<entry> q = new ArrayBlockingQueue<>(QUEUE_ENTRIES_MAX);
        final AtomicLong queued_bytes = new AtomicLong();
        final AtomicLong dropped_bytes = new AtomicLong();
        final rx_frames.state framer = new rx_frames.state(); // poll() only
    }

    // the process's one tap: the page and the receiver link live in the same process
    public static final state shared = new state();

    public static final class polled {
        public final List<rx_frames.item> lines;
        public final long dropped_bytes; // reads the queue had no room for
        public final int dropped_lines; // lines past POLL_LINES_MAX in one poll

        polled(List<rx_frames.item> lines, long dropped_bytes, int dropped_lines) {
            this.lines = lines;
            this.dropped_bytes = dropped_bytes;
            this.dropped_lines = dropped_lines;
        }
    }

    /** The page opened: start copying. Main thread. */
    public static void open(state s, long now_ns) {
        drain(s);
        s.dropped_bytes.set(0);
        rx_frames.reset(s.framer);
        s.last_poll_ns = now_ns;
        s.open = true;
    }

    /** The page closed: stop copying, forget what waits. */
    public static void close(state s) {
        s.open = false;
        drain(s);
    }

    static void drain(state s) {
        entry e;
        while ((e = s.q.poll()) != null)
            s.queued_bytes.addAndGet(-e.bytes());
    }

    /** One read from the receiver (reader thread). Never blocks. */
    public static void offer(state s, byte[] buf, int n, int hint, long now_ns, long wall_ms) {
        if (!s.open || buf == null || n <= 0)
            return;
        if (now_ns - s.last_poll_ns > IDLE_NS) {
            close(s);
            return;
        }
        n = Math.min(n, buf.length);
        if (s.queued_bytes.get() + n > QUEUE_BYTES_MAX) {
            s.dropped_bytes.addAndGet(n);
            return;
        }
        final byte[] copy = java.util.Arrays.copyOf(buf, n);
        if (s.q.offer(new entry(copy, hint, null, wall_ms)))
            s.queued_bytes.addAndGet(n);
        else
            s.dropped_bytes.addAndGet(n);
    }

    /** A parser object; only the decoded kinds (NAV-PVT, Qstarz) are kept. Reader thread. */
    public static void offer_object(state s, JSONObject o, long wall_ms) {
        if (!s.open || !rx_frames.decoded_kind(o))
            return;
        final entry e = new entry(null, 0, o, wall_ms);
        if (s.queued_bytes.get() + e.bytes() <= QUEUE_BYTES_MAX && s.q.offer(e))
            s.queued_bytes.addAndGet(e.bytes());
    }

    /** The page's poll (main thread): the lines since the last one. Opens a tap that closed itself. */
    public static polled poll(state s, long now_ns) {
        if (!s.open)
            open(s, now_ns);
        s.last_poll_ns = now_ns;
        final List<rx_frames.item> out = new ArrayList<>();
        entry e;
        while ((e = s.q.poll()) != null) {
            s.queued_bytes.addAndGet(-e.bytes());
            if (e.obj != null)
                out.add(rx_frames.summary(e.obj, e.ts));
            else
                rx_frames.feed(s.framer, e.data, e.data.length, e.hint, e.ts, out);
        }
        int dropped = 0;
        if (out.size() > POLL_LINES_MAX) {
            dropped = out.size() - POLL_LINES_MAX;
            out.subList(0, dropped).clear();
        }
        return new polled(out, s.dropped_bytes.getAndSet(0), dropped);
    }

    /** The poll as the method channel sends it to Dart. */
    public static Map<String, Object> poll_map(polled p, boolean connected, boolean writable) {
        final List<Object> lines = new ArrayList<>(p.lines.size());
        for (rx_frames.item it : p.lines) {
            final Map<String, Object> m = new HashMap<>();
            m.put("k", it.kind);
            m.put("id", it.id);
            m.put("t", it.text);
            m.put("i", it.info);
            m.put("ts", it.ts);
            m.put("cs", it.cs);
            m.put("n", it.n);
            lines.add(m);
        }
        final Map<String, Object> r = new HashMap<>();
        r.put("lines", lines);
        r.put("dropped_bytes", p.dropped_bytes);
        r.put("dropped_lines", p.dropped_lines);
        r.put("connected", connected);
        r.put("writable", writable);
        return r;
    }

    // ---- sending ----

    public static final String SENT = "sent", NOT_CONNECTED = "not_connected", NO_WRITES = "no_writes", BAD_SIZE = "bad_size";

    /** Whether a send can go: SENT when it can, else why not. */
    public static String send_check(boolean connected, boolean takes_writes, byte[] data) {
        if (!connected)
            return NOT_CONNECTED;
        if (!takes_writes)
            return NO_WRITES;
        if (data == null || data.length == 0 || data.length > SEND_MAX)
            return BAD_SIZE;
        return SENT;
    }

    /** The kinds a send may name; anything else is "other" (the kind reaches the trace). */
    public static String send_kind(Object kind) {
        if ("text".equals(kind) || "hex".equals(kind) || "file".equals(kind) || "preset".equals(kind)
                || UBLOX_FILE.equals(kind) || experimental.UBLOX.equals(kind) || experimental.UBLOX_BASE.equals(kind) || experimental.SEPTENTRIO.equals(kind))
            return (String) kind;
        return "other";
    }

    public static final String EXP_OFF = "exp_off";

    /** A u-center configuration file sent from the u-blox card (WP20), one message at a time. */
    public static final String UBLOX_FILE = "ublox_file";

    /** The experimental feature a send of this kind needs (WP17, WP20), or null. */
    public static String send_feature(String kind) {
        if (experimental.UBLOX_BASE.equals(kind) || experimental.SEPTENTRIO.equals(kind))
            return kind;
        if (UBLOX_FILE.equals(kind) || experimental.UBLOX.equals(kind)) // the card's file send and its own writes
            return experimental.UBLOX;
        return null;
    }

    /** The trace line for a send: kind and length, never the bytes (a command can carry a position). */
    public static String send_log_text(String kind, int n) {
        return "receiver data: sent " + n + " bytes (" + send_kind(kind) + ") to the receiver";
    }
}
