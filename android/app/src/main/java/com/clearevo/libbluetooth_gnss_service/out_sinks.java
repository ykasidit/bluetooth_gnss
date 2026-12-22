package com.clearevo.libbluetooth_gnss_service;

import java.io.Closeable;
import java.io.OutputStream;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/*
 * Clients of an output server (WP17: the local NTRIP caster, the Bluetooth SPP server), the
 * shell part they share with WP6 nmea_out's rules: each client has its own bounded queue
 * (QUEUE_CHUNKS_MAX reads / QUEUE_BYTES_MAX bytes) and its own writer thread, the only writer
 * of its stream; offer() never blocks (a full queue drops the chunk and counts it); a client
 * whose queue stayed full nmea_out_rules.STUCK_NS is closed by sweep(); at most CLIENTS_MAX.
 */
public final class out_sinks {
    /** 127.0.0.1, the address the screen names: Android's getLoopbackAddress() is ::1, which takes no IPv4 connection. */
    static java.net.InetAddress loopback4() throws java.net.UnknownHostException {
        return java.net.InetAddress.getByAddress("localhost", new byte[]{127, 0, 0, 1});
    }

    private out_sinks() {
    }

    public static final int CLIENTS_MAX = nmea_out.CLIENTS_MAX;
    public static final int QUEUE_CHUNKS_MAX = nmea_out.QUEUE_CHUNKS_MAX;
    public static final int QUEUE_BYTES_MAX = nmea_out.QUEUE_BYTES_MAX;
    public static final int TICK_MS = nmea_out.TICK_MS;

    /** A client's liveness question on an idle tick (null = not asked). */
    public interface gone_check {
        boolean gone();
    }

    public static final class sink {
        final OutputStream os;
        final Closeable conn;
        final boolean chunked; // HTTP chunks (an NTRIP 2.0 client)
        final gone_check gone;
        final ArrayBlockingQueue<byte[]> q = new ArrayBlockingQueue<>(QUEUE_CHUNKS_MAX);
        final AtomicLong queued = new AtomicLong();
        public final AtomicLong dropped = new AtomicLong();
        volatile long full_since_ns;
        volatile boolean stuck;
        final AtomicBoolean peer_closed = new AtomicBoolean(); // its reader saw the end

        public sink(OutputStream os, Closeable conn, boolean chunked, gone_check gone) {
            this.os = os;
            this.conn = conn;
            this.chunked = chunked;
            this.gone = gone;
        }
    }

    public static final class group {
        final String tag, what; // trace tag, "caster" / "bluetooth output"
        public final CopyOnWriteArrayList<sink> sinks = new CopyOnWriteArrayList<>();
        public final AtomicBoolean stopped = new AtomicBoolean();
        public final AtomicLong dropped = new AtomicLong(), served = new AtomicLong(), refused = new AtomicLong(), sent = new AtomicLong();

        public group(String tag, String what) {
            this.tag = tag;
            this.what = what;
        }
    }

    /** One chunk to every client. Never blocks. */
    public static void offer(group g, byte[] b, long now) {
        if (g.stopped.get())
            return;
        for (sink k : g.sinks)
            push(g, k, b, now);
    }

    static void push(group g, sink k, byte[] b, long now) {
        if (k.queued.get() + b.length > QUEUE_BYTES_MAX || !k.q.offer(b)) {
            k.dropped.addAndGet(b.length);
            g.dropped.addAndGet(b.length);
            if (k.full_since_ns == 0)
                k.full_since_ns = now;
            return;
        }
        k.queued.addAndGet(b.length);
        k.full_since_ns = 0;
    }

    /** CLIENTS_MAX are connected: a new one would be refused. */
    public static boolean full(group g) {
        return g.sinks.size() >= CLIENTS_MAX;
    }

    /** Counts and tells a client refused because CLIENTS_MAX are connected. */
    public static void refused(group g) {
        g.refused.incrementAndGet();
        Log.repeat(g.tag, g.what + ": client refused", g.what + ": a client was refused: " + CLIENTS_MAX + " are connected (the most)");
    }

    /** Takes a new client (accept thread): refused when full or stopped; true when taken. */
    public static boolean admit(group g, sink k) {
        if (g.stopped.get() || full(g)) {
            if (!g.stopped.get())
                refused(g); // counted before the close the client sees
            close_quietly(k.conn);
            return false;
        }
        g.sinks.add(k);
        g.served.incrementAndGet();
        Log.repeat(g.tag, g.what + ": client joins", g.what + ": a client connected (" + g.sinks.size() + " connected)");
        final Thread w = new Thread(() -> writer_run(g, k), g.what + " writer");
        w.setDaemon(true);
        w.start();
        return true;
    }

    /** Closes clients that took nothing for STUCK_NS (the accept loop's tick). */
    public static void sweep(group g, long now) {
        for (sink k : g.sinks) {
            if (k.stuck || !nmea_out_rules.stuck(k.full_since_ns, now))
                continue;
            if (k.q.isEmpty()) {
                k.full_since_ns = 0; // it took all that waited; the receiver only sent nothing since the drop (R18-C3)
                continue;
            }
            k.stuck = true;
            Log.repeat(g.tag, g.what + ": client stuck", g.what + ": closed a client that took nothing for "
                    + nmea_out_rules.STUCK_NS / 1_000_000_000L + " s (" + k.dropped.get() + " bytes dropped)");
            close_quietly(k.conn);
        }
    }

    public static void close_all(group g) {
        for (sink k : g.sinks)
            close_quietly(k.conn);
    }

    // the only reader of k.q and the only writer of k.os
    static void writer_run(group g, sink k) {
        Log.set_quiet(false);
        String why = "ended";
        try {
            while (!g.stopped.get()) {
                final byte[] b = k.q.poll(TICK_MS, TimeUnit.MILLISECONDS);
                if (b == null) {
                    if (k.peer_closed.get() || (k.gone != null && k.gone.gone())) {
                        why = "closed by the client";
                        break;
                    }
                    continue;
                }
                k.queued.addAndGet(-b.length);
                k.os.write(k.chunked ? ntrip_server_rules.chunk(b, 0, b.length) : b);
                k.os.flush();
                g.sent.addAndGet(b.length);
            }
        } catch (InterruptedException e) {
            why = "stopped";
        } catch (Throwable tr) {
            why = tr.getClass().getSimpleName();
        } finally {
            close_quietly(k.conn);
            g.sinks.remove(k);
        }
        if (!g.stopped.get())
            Log.repeat(g.tag, g.what + ": client leaves", g.what + ": a client left (" + why + ", " + g.sinks.size() + " connected, "
                    + k.dropped.get() + " bytes dropped for it)");
    }

    /** The client's reader saw its stream end: its writer leaves on the next idle tick. */
    public static void peer_closed(sink k) {
        k.peer_closed.set(true);
    }

    /** Waits up to ms for every client of a stopped group to end (tests). */
    public static boolean await_empty(group g, long ms) throws InterruptedException {
        final long end = System.nanoTime() + ms * 1_000_000L;
        while (!g.sinks.isEmpty() && System.nanoTime() < end)
            Thread.sleep(10);
        return g.sinks.isEmpty();
    }

    static void close_quietly(Closeable c) {
        try {
            if (c != null)
                c.close();
        } catch (Exception e) {
            // closing: nothing to tell
        }
    }
}
