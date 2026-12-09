package com.clearevo.libbluetooth_gnss_service;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/*
 * NMEA output to other apps and devices (WP6), the shell: a TCP server (this device only, or the
 * network when the person allows it) and a TCP client to a host the person typed. What goes out
 * is the receiver's own NMEA lines, whole and checksummed (nmea_out_rules.cut), of the sentence
 * kinds switched on; binary data between them is not sent. Offsets for testing are not applied.
 *
 * Threads:
 *  - the receiver's reader thread calls offer(): it cuts lines and offers one chunk per read to
 *    each client's bounded queue; never blocks: a full queue drops the chunk and counts it.
 *  - server loop: bind, accept (1 s tick), close clients whose queue stayed full STUCK_NS; a bind
 *    that fails (port in use) is retried every RETRY_MS.
 *  - client loop: connect (CONNECT_TIMEOUT_MS), write through its own writer, retry every RETRY_MS.
 *  - one writer per connected client: the only reader of its queue, the only writer of its socket.
 * Each loop catches what it throws (logged, counted) and goes on until stop(); stop() closes every
 * socket and interrupts, so no wait outlives it by more than a tick.
 *
 * The trace gets switches, ports, client counts and state changes; never the client's host, a
 * connecting app's address or a sentence.
 */
public final class nmea_out {
    private nmea_out() {
    }

    static final String TAG = "btgnss_nmea_out";
    public static final int CLIENTS_MAX = 8; // connected to our server at once; more are refused
    public static final int QUEUE_CHUNKS_MAX = 512; // per client: reads waiting (BLE reads are 20 bytes)
    public static final int QUEUE_BYTES_MAX = 256 * 1024; // per client: bytes waiting
    public static final long RETRY_MS = 5000; // server bind and client connect retries
    public static final int CONNECT_TIMEOUT_MS = 10_000;
    public static final int TICK_MS = 1000;
    public static final long STEADY_NS = 60_000_000_000L; // a client that held this long: its end is news again

    static final class sink {
        final Socket sock;
        final boolean ours; // the TCP client's own connection, else a client of our server
        final ArrayBlockingQueue<byte[]> q = new ArrayBlockingQueue<>(QUEUE_CHUNKS_MAX);
        final AtomicLong queued = new AtomicLong(), dropped = new AtomicLong();
        final long came_ns = System.nanoTime();
        volatile long full_since_ns;
        volatile boolean stuck;

        sink(Socket sock, boolean ours) {
            this.sock = sock;
            this.ours = ours;
        }
    }

    public static final class state {
        final nmea_out_rules.config cfg;
        final nmea_out_rules.cutter cut = new nmea_out_rules.cutter(); // reader thread only
        final ByteArrayOutputStream chunk = new ByteArrayOutputStream(1024); // reader thread only
        final CopyOnWriteArrayList<sink> sinks = new CopyOnWriteArrayList<>();
        final AtomicBoolean stopped = new AtomicBoolean();
        final AtomicBoolean new_link = new AtomicBoolean(); // set at link-up, taken by the reader thread
        final AtomicLong dropped = new AtomicLong(), served = new AtomicLong(), refused = new AtomicLong();
        volatile ServerSocket ss;
        volatile Socket client_sock;
        volatile String server_state = "off", client_state = "off";
        volatile int bound_port = -1;
        volatile Thread server_thread, client_thread;

        state(nmea_out_rules.config cfg) {
            this.cfg = cfg;
        }
    }

    // the running session's output; null when off
    static final AtomicReference<state> SHARED = new AtomicReference<>();

    public static state current() {
        return SHARED.get();
    }

    // ---- the reader thread ----

    /** One read from the receiver. Never blocks. */
    public static void offer(state s, byte[] buf, int n) {
        if (s == null || s.stopped.get())
            return;
        if (s.new_link.get() && s.new_link.compareAndSet(true, false))
            nmea_out_rules.reset(s.cut);
        s.chunk.reset();
        nmea_out_rules.cut(s.cut, buf, n, s.cfg.mask, s.chunk);
        if (s.chunk.size() == 0 || s.sinks.isEmpty())
            return;
        final byte[] b = s.chunk.toByteArray();
        final long now = System.nanoTime();
        for (sink k : s.sinks)
            push(s, k, b, now);
    }

    /** The receiver link came up (any thread): the next read starts on a new line. */
    public static void link_up(state s) {
        if (s != null)
            s.new_link.set(true);
    }

    static void push(state s, sink k, byte[] b, long now) {
        if (k.queued.get() + b.length > QUEUE_BYTES_MAX || !k.q.offer(b)) {
            k.dropped.addAndGet(b.length);
            s.dropped.addAndGet(b.length);
            if (k.full_since_ns == 0)
                k.full_since_ns = now;
            return;
        }
        k.queued.addAndGet(b.length);
        k.full_since_ns = 0;
    }

    // ---- start / stop ----

    public static state start(nmea_out_rules.config cfg) {
        final state s = new state(cfg);
        if (!cfg.any())
            return s;
        if (cfg.server) {
            s.server_state = "starting";
            s.server_thread = new Thread(() -> server_run(s), "nmea_out server");
            s.server_thread.setDaemon(true);
            s.server_thread.start();
        }
        if (cfg.client) {
            s.client_state = "connecting";
            s.client_thread = new Thread(() -> client_run(s), "nmea_out client");
            s.client_thread.setDaemon(true);
            s.client_thread.start();
        }
        return s;
    }

    /** Ends every loop and connection of s; a second call does nothing. Does not wait. */
    public static void stop(state s, String why) {
        if (s == null || !s.stopped.compareAndSet(false, true))
            return;
        close_quietly(s.ss);
        close_quietly(s.client_sock);
        for (sink k : s.sinks)
            close_quietly(k.sock);
        interrupt(s.server_thread);
        interrupt(s.client_thread);
        if (s.cfg.any())
            Log.d(TAG, "output: stopped (" + why + "); " + s.cut.lines_out + " sentences out, " + s.served.get() + " clients served, "
                    + s.dropped.get() + " bytes dropped for clients that did not keep up");
    }

    /** Waits up to ms for the loops of a stopped s to end (tests; the service never waits). */
    public static boolean await_end(state s, long ms) throws InterruptedException {
        final long end = System.nanoTime() + ms * 1_000_000L;
        for (Thread t : new Thread[]{s.server_thread, s.client_thread}) {
            if (t == null)
                continue;
            final long left = (end - System.nanoTime()) / 1_000_000L;
            if (left > 0)
                t.join(left);
            if (t.isAlive())
                return false;
        }
        while (!s.sinks.isEmpty() && System.nanoTime() < end)
            Thread.sleep(10);
        return s.sinks.isEmpty();
    }

    /** The session's output: the old one (if any) stopped first, so its port is free. No lock. */
    public static void start_shared(nmea_out_rules.config cfg) {
        stop(SHARED.getAndSet(null), "new session");
        stop(SHARED.getAndSet(cfg.any() ? start(cfg) : null), "new session"); // a start that raced this one
    }

    public static void stop_shared(String why) {
        stop(SHARED.getAndSet(null), why);
    }

    /** For the screen: states, ports, counts. */
    public static Map<String, Object> status(state s) {
        final HashMap<String, Object> m = new HashMap<>();
        if (s == null || s.stopped.get()) {
            m.put("server", "off");
            m.put("client", "off");
            return m;
        }
        m.put("server", s.server_state);
        m.put("port", s.cfg.port);
        m.put("lan", s.cfg.lan);
        m.put("client", s.client_state);
        m.put("client_port", s.cfg.client_port);
        m.put("clients", clients(s));
        m.put("served", s.served.get());
        m.put("refused", s.refused.get());
        m.put("sentences", s.cut.lines_out);
        m.put("dropped_bytes", s.dropped.get());
        m.put("sentence_kinds", nmea_out_rules.mask_text(s.cfg.mask));
        return m;
    }

    static int clients(state s) {
        int n = 0;
        for (sink k : s.sinks)
            if (!k.ours)
                n++;
        return n;
    }

    // ---- loops ----

    static final String SERVER_FAIL_KEY = "output: server listen";

    static void server_run(state s) {
        Log.set_quiet(false); // its own switch: not the starter's
        boolean failed = false;
        while (!s.stopped.get()) {
            try {
                failed = serve(s, failed);
            } catch (Throwable tr) {
                if (s.stopped.get())
                    break;
                failed = true;
                s.server_state = tr instanceof java.net.BindException ? "port in use" : "failed";
                Log.repeat(TAG, SERVER_FAIL_KEY, "output: the server could not listen on port " + s.cfg.port
                        + ": " + tr.getClass().getSimpleName() + (tr instanceof java.net.BindException ? " (port in use?)" : "")
                        + ", trying again every " + RETRY_MS / 1000 + " s");
            } finally {
                close_quietly(s.ss);
                s.bound_port = -1;
            }
            if (!s.stopped.get() && !sleep(RETRY_MS))
                break;
        }
        s.server_state = "off";
    }

    // returns when stopped (false) or throws; failed = the last try failed
    static boolean serve(state s, boolean failed) throws Exception {
        final ServerSocket ss = new ServerSocket();
        s.ss = ss;
        if (s.stopped.get()) {
            ss.close(); // stop() ran before s.ss was set
            return false;
        }
        ss.setReuseAddress(true);
        // this device only unless the person allowed the network: the loopback address, never 0.0.0.0
        ss.bind(new InetSocketAddress(s.cfg.lan ? null : InetAddress.getLoopbackAddress(), s.cfg.port), CLIENTS_MAX);
        ss.setSoTimeout(TICK_MS);
        s.bound_port = ss.getLocalPort();
        s.server_state = "listening";
        Log.d(TAG, "output: server listening on port " + s.bound_port + (s.cfg.lan ? " (other devices allowed)" : " (this device only)")
                + (failed ? " after failing" : ""));
        Log.repeat_reset(SERVER_FAIL_KEY);
        while (!s.stopped.get()) {
            try {
                admit(s, ss.accept());
            } catch (SocketTimeoutException e) {
                // the tick
            }
            sweep(s, false, System.nanoTime());
        }
        return false;
    }

    static void admit(state s, Socket c) {
        if (s.stopped.get() || clients(s) >= CLIENTS_MAX) {
            close_quietly(c);
            if (!s.stopped.get()) {
                s.refused.incrementAndGet();
                Log.repeat(TAG, "output: client refused", "output: a client was refused: " + CLIENTS_MAX + " are connected (the most)");
            }
            return;
        }
        try {
            c.setTcpNoDelay(true);
        } catch (Exception e) {
            // the link still works without it
        }
        final sink k = new sink(c, false);
        s.sinks.add(k);
        s.served.incrementAndGet();
        Log.repeat(TAG, "output: client joins", "output: a client connected (" + clients(s) + " connected)");
        final Thread w = new Thread(() -> writer_run(s, k), "nmea_out writer");
        w.setDaemon(true);
        w.start();
    }

    // close the clients (of the server, or the TCP client's own) that took nothing for STUCK_NS
    static void sweep(state s, boolean ours, long now) {
        for (sink k : s.sinks) {
            if (k.ours != ours || k.stuck || !nmea_out_rules.stuck(k.full_since_ns, now))
                continue;
            if (k.q.isEmpty()) {
                k.full_since_ns = 0; // it took all that waited; the receiver only sent nothing since the drop (R18-C3)
                continue;
            }
            k.stuck = true;
            Log.repeat(TAG, "output: client stuck", "output: closed a client that took nothing for " + nmea_out_rules.STUCK_NS / 1_000_000_000L
                    + " s (" + k.dropped.get() + " bytes dropped)");
            close_quietly(k.sock);
        }
    }

    // the only reader of k.q and the only writer of k.sock
    static void writer_run(state s, sink k) {
        String why = "ended";
        try {
            final OutputStream os = k.sock.getOutputStream();
            while (!s.stopped.get() && !k.sock.isClosed()) {
                final byte[] b = k.q.poll(TICK_MS, TimeUnit.MILLISECONDS);
                if (b == null) {
                    if (!k.ours && peer_gone(k.sock)) {
                        why = "closed by the client";
                        break;
                    }
                    continue;
                }
                k.queued.addAndGet(-b.length);
                os.write(b);
                os.flush();
            }
        } catch (InterruptedException e) {
            why = "stopped";
        } catch (Throwable tr) {
            why = tr.getClass().getSimpleName();
        } finally {
            close_quietly(k.sock);
            s.sinks.remove(k);
        }
        if (s.stopped.get() || k.ours)
            return; // the stop line / the client loop tells it
        final boolean steady = System.nanoTime() - k.came_ns >= STEADY_NS;
        Log.repeat(TAG, "output: client leaves", "output: a client left (" + why + ", " + clients(s) + " connected, " + k.dropped.get() + " bytes dropped for it)");
        if (steady) {
            Log.repeat_reset("output: client joins");
            Log.repeat_reset("output: client leaves");
        }
    }

    // Asked on an idle tick only: with nothing to write, a client that closed is not noticed by
    // a failed write and kept its place of the CLIENTS_MAX for good (R10-C1). What a client
    // sends is not used: one byte of it is dropped per ask.
    static boolean peer_gone(Socket so) {
        try {
            so.setSoTimeout(1);
            return so.getInputStream().read() < 0;
        } catch (SocketTimeoutException e) {
            return false; // there, and silent
        } catch (Exception e) {
            return true;
        }
    }

    static void client_run(state s) {
        Log.set_quiet(false);
        final String fail_key = "output: client connect";
        boolean failed = false;
        while (!s.stopped.get()) {
            final Socket so = new Socket();
            s.client_sock = so;
            if (s.stopped.get()) {
                close_quietly(so);
                break;
            }
            try {
                s.client_state = "connecting";
                so.connect(new InetSocketAddress(s.cfg.host, s.cfg.client_port), CONNECT_TIMEOUT_MS);
                so.setTcpNoDelay(true);
                final sink k = new sink(so, true);
                s.sinks.add(k);
                s.served.incrementAndGet();
                s.client_state = "connected";
                Log.d(TAG, "output: connected to the host (set), port " + s.cfg.client_port + (failed ? " after failing" : ""));
                failed = false;
                Log.repeat_reset(fail_key);
                final Thread w = new Thread(() -> writer_run(s, k), "nmea_out client writer");
                w.setDaemon(true);
                w.start();
                while (!s.stopped.get() && w.isAlive()) {
                    sweep(s, true, System.nanoTime());
                    w.join(TICK_MS);
                }
                if (s.stopped.get())
                    break;
                failed = true;
                s.client_state = "retrying";
                Log.repeat(TAG, fail_key, "output: the connection to the host ended (" + k.dropped.get() + " bytes dropped), trying again every "
                        + RETRY_MS / 1000 + " s");
            } catch (InterruptedException e) {
                break;
            } catch (Throwable tr) {
                if (s.stopped.get())
                    break;
                failed = true;
                s.client_state = "retrying";
                // the exception's text can name the host or its address: its class only
                Log.repeat(TAG, fail_key, "output: could not connect to the host (set), port " + s.cfg.client_port + ": "
                        + tr.getClass().getSimpleName() + ", trying again every " + RETRY_MS / 1000 + " s");
            } finally {
                close_quietly(so);
            }
            if (!s.stopped.get() && !sleep(RETRY_MS))
                break;
        }
        s.client_state = "off";
    }

    // ---- helpers ----

    static boolean sleep(long ms) {
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException e) {
            return false;
        }
    }

    static void interrupt(Thread t) {
        if (t != null)
            t.interrupt();
    }

    static void close_quietly(java.io.Closeable c) {
        try {
            if (c != null)
                c.close();
        } catch (Exception e) {
            // closing: nothing to tell
        }
    }
}
