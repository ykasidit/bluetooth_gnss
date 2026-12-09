package com.clearevo.libbluetooth_gnss_service;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/*
 * NMEA output over UDP and a Bluetooth serial (SPP) server (WP17), the shell. The lines are
 * the receiver's own, whole and checksummed (nmea_out_rules.cut, its own cutter), of the
 * sentence kinds switched on for the TCP output.
 *  - UDP: one sender thread, the only reader of a bounded queue (QUEUE_MAX datagrams; full =
 *    dropped and counted) and the only user of its socket; a host that does not resolve or a
 *    send that fails is retried every RETRY_MS, and what waited meanwhile is dropped.
 *  - Bluetooth: one accept loop over a bt_listener (Android: an RFCOMM server socket with the
 *    Serial Port Profile UUID; tests: a fake); each connected device goes through out_sinks
 *    (own queue and writer) and its accept thread reads and drops what it sends.
 * offer() runs on the receiver's reader thread and never blocks.
 */
public final class out_udp_bt {
    private out_udp_bt() {
    }

    static final String TAG = "btgnss_out_udp_bt";
    public static final int QUEUE_MAX = 512;
    public static final long RETRY_MS = nmea_out.RETRY_MS;
    public static final int ACCEPT_TICK_MS = 1000;
    public static final String SPP_NAME = "Bluetooth GNSS NMEA";
    static final String UDP_FAIL_KEY = "output: udp send";
    static final String BT_FAIL_KEY = "output: bluetooth listen";

    /** A connected device. */
    public static final class bt_client {
        public final InputStream in;
        public final OutputStream out;
        public final Closeable conn;

        public bt_client(InputStream in, OutputStream out, Closeable conn) {
            this.in = in;
            this.out = out;
            this.conn = conn;
        }
    }

    /** The server socket seam: Android's RFCOMM listener, or a test fake. */
    public interface bt_listener extends Closeable {
        /** A device that connected within ms, or null on the tick. */
        bt_client accept(int ms) throws IOException;
    }

    public interface bt_factory {
        bt_listener open(String name) throws IOException;
    }

    static volatile bt_factory factory = bt_spp_server::open;

    public static final class state {
        final out_udp_bt_rules.config cfg;
        final nmea_out_rules.cutter cut = new nmea_out_rules.cutter(); // reader thread only
        final ByteArrayOutputStream chunk = new ByteArrayOutputStream(1024); // reader thread only
        final AtomicBoolean stopped = new AtomicBoolean(), new_link = new AtomicBoolean();
        final ArrayBlockingQueue<byte[]> q = new ArrayBlockingQueue<>(QUEUE_MAX);
        final AtomicLong udp_sent = new AtomicLong(), udp_dropped = new AtomicLong(), udp_failed = new AtomicLong();
        final out_sinks.group bg = new out_sinks.group(TAG, "bluetooth output");
        volatile DatagramSocket ds;
        volatile bt_listener bl;
        volatile String udp_state = "off", bt_state = "off";
        volatile Thread udp_thread, bt_thread;

        state(out_udp_bt_rules.config cfg) {
            this.cfg = cfg;
        }
    }

    public static void offer(state s, byte[] buf, int n) {
        if (s == null || s.stopped.get())
            return;
        if (s.new_link.get() && s.new_link.compareAndSet(true, false))
            nmea_out_rules.reset(s.cut);
        s.chunk.reset();
        nmea_out_rules.cut(s.cut, buf, n, s.cfg.mask, s.chunk);
        if (s.chunk.size() == 0)
            return;
        final byte[] b = s.chunk.toByteArray();
        if (s.cfg.udp) {
            for (byte[] d : out_udp_bt_rules.datagrams(b, b.length, out_udp_bt_rules.DATAGRAM_MAX))
                if (!s.q.offer(d))
                    s.udp_dropped.addAndGet(d.length);
        }
        if (s.cfg.bt)
            out_sinks.offer(s.bg, b, System.nanoTime());
    }

    public static void link_up(state s) {
        if (s != null)
            s.new_link.set(true);
    }

    public static state start(out_udp_bt_rules.config cfg) {
        final state s = new state(cfg);
        if (!cfg.any())
            return s;
        if (cfg.udp) {
            s.udp_state = "starting";
            s.udp_thread = new Thread(() -> udp_run(s), "udp output");
            s.udp_thread.setDaemon(true);
            s.udp_thread.start();
        }
        if (cfg.bt) {
            s.bt_state = "starting";
            s.bt_thread = new Thread(() -> bt_run(s), "bluetooth output");
            s.bt_thread.setDaemon(true);
            s.bt_thread.start();
        }
        return s;
    }

    public static void stop(state s, String why) {
        if (s == null || !s.stopped.compareAndSet(false, true))
            return;
        s.bg.stopped.set(true);
        close_quietly(s.ds);
        close_quietly(s.bl);
        out_sinks.close_all(s.bg);
        interrupt(s.udp_thread);
        interrupt(s.bt_thread);
        if (s.cfg.any())
            Log.d(TAG, "output: udp / bluetooth stopped (" + why + "); " + s.udp_sent.get() + " datagrams sent, " + s.bg.served.get()
                    + " bluetooth clients served");
    }

    public static boolean await_end(state s, long ms) throws InterruptedException {
        final long end = System.nanoTime() + ms * 1_000_000L;
        for (Thread t : new Thread[]{s.udp_thread, s.bt_thread}) {
            if (t == null)
                continue;
            final long left = (end - System.nanoTime()) / 1_000_000L;
            if (left > 0)
                t.join(left);
            if (t.isAlive())
                return false;
        }
        return out_sinks.await_empty(s.bg, Math.max(1, (end - System.nanoTime()) / 1_000_000L));
    }

    public static Map<String, Object> status(state s) {
        final HashMap<String, Object> m = new HashMap<>();
        if (s == null || s.stopped.get()) {
            m.put("udp", "off");
            m.put("bt", "off");
            return m;
        }
        m.put("udp", s.cfg.udp ? s.udp_state : "off");
        if (s.cfg.udp) {
            m.put("udp_port", s.cfg.port);
            m.put("udp_where", out_udp_bt_rules.loopback(s.cfg.host) ? "device" : out_udp_bt_rules.broadcast(s.cfg.host) ? "broadcast" : "host");
            m.put("udp_sent", s.udp_sent.get());
            m.put("udp_dropped", s.udp_dropped.get());
        }
        m.put("bt", s.cfg.bt ? s.bt_state : "off");
        if (s.cfg.bt) {
            m.put("bt_clients", s.bg.sinks.size());
            m.put("bt_served", s.bg.served.get());
            m.put("bt_refused", s.bg.refused.get());
            m.put("bt_dropped", s.bg.dropped.get());
        }
        return m;
    }

    // ---- UDP ----

    static void udp_run(state s) {
        Log.set_quiet(false);
        boolean failed = false;
        while (!s.stopped.get()) {
            try {
                final InetAddress a = InetAddress.getByName(s.cfg.host);
                final DatagramSocket ds = new DatagramSocket();
                s.ds = ds;
                if (s.stopped.get()) {
                    ds.close();
                    break;
                }
                ds.setBroadcast(true);
                // what was queued while nothing could be sent is as old as the outage: never sent as live (R18-C2)
                for (byte[] old; (old = s.q.poll()) != null;)
                    s.udp_dropped.addAndGet(old.length);
                s.udp_state = "sending";
                // a socket opens with no network at all: only a send that went out ends an outage (R19-C2)
                if (!failed)
                    Log.d(TAG, "output: udp sending to port " + s.cfg.port);
                while (!s.stopped.get()) {
                    final byte[] d = s.q.poll(out_sinks.TICK_MS, TimeUnit.MILLISECONDS);
                    if (d == null)
                        continue;
                    ds.send(new DatagramPacket(d, d.length, a, s.cfg.port));
                    s.udp_sent.incrementAndGet();
                    if (failed) {
                        failed = false;
                        Log.d(TAG, "output: udp sending to port " + s.cfg.port + " after failing (" + Log.repeat_count(UDP_FAIL_KEY) + " tries)");
                        Log.repeat_reset(UDP_FAIL_KEY);
                    }
                }
            } catch (InterruptedException e) {
                break;
            } catch (Throwable tr) {
                if (s.stopped.get())
                    break;
                failed = true;
                s.udp_failed.incrementAndGet();
                // the class only: a resolver message names the host
                Log.repeat(TAG, UDP_FAIL_KEY, "output: udp could not send: " + tr.getClass().getSimpleName() + ", trying again every "
                        + RETRY_MS / 1000 + " s");
                s.udp_state = "retrying";
            } finally {
                close_quietly(s.ds);
            }
            if (!s.stopped.get() && !sleep(RETRY_MS))
                break;
        }
        s.udp_state = "off";
    }

    // ---- Bluetooth ----

    static void bt_run(state s) {
        Log.set_quiet(false);
        boolean failed = false;
        while (!s.stopped.get()) {
            try {
                final bt_listener l = factory.open(SPP_NAME);
                s.bl = l;
                if (s.stopped.get()) {
                    close_quietly(l);
                    break;
                }
                s.bt_state = "listening";
                Log.d(TAG, "output: bluetooth server listening" + (failed ? " after failing" : ""));
                Log.repeat_reset(BT_FAIL_KEY);
                failed = false;
                while (!s.stopped.get()) {
                    final bt_client c = l.accept(ACCEPT_TICK_MS);
                    if (c != null) {
                        final Thread t = new Thread(() -> bt_client_run(s, c), "bluetooth output client");
                        t.setDaemon(true);
                        t.start();
                    }
                    out_sinks.sweep(s.bg, System.nanoTime());
                }
            } catch (Throwable tr) {
                if (s.stopped.get())
                    break;
                failed = true;
                Log.repeat(TAG, BT_FAIL_KEY, "output: bluetooth server: " + tr.getClass().getSimpleName() + ", trying again every "
                        + RETRY_MS / 1000 + " s");
                s.bt_state = "retrying";
            } finally {
                close_quietly(s.bl);
            }
            if (!s.stopped.get() && !sleep(RETRY_MS))
                break;
        }
        s.bt_state = "off";
    }

    // a connected device: joins the group, then this thread reads and drops what it sends
    static void bt_client_run(state s, bt_client c) {
        Log.set_quiet(false);
        final out_sinks.sink k = new out_sinks.sink(c.out, c.conn, false, null);
        if (!out_sinks.admit(s.bg, k))
            return;
        final byte[] b = new byte[512];
        try {
            while (!s.bg.stopped.get() && s.bg.sinks.contains(k))
                if (c.in.read(b) < 0)
                    break;
        } catch (Throwable tr) {
            // the writer tells why it ended
        }
        out_sinks.peer_closed(k);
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

    static void close_quietly(Closeable c) {
        try {
            if (c != null)
                c.close();
        } catch (Exception e) {
            // closing: nothing to tell
        }
    }
}
