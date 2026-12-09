package com.clearevo.libbluetooth_gnss_service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/*
 * NTRIP server output and the local caster (WP17), the shell. The receiver's RTCM 3 frames
 * (rtcm_cut: whole, CRC-24Q-checked) go
 *  - to a caster the person set up, as an NTRIP 1.0 SOURCE or 2.0 POST stream (one loop thread:
 *    connect, request, answer, then the only writer of the socket; retried 5, 10, 20, 40, then
 *    every 60 s, the schedule starting again after a stream that held a minute);
 *  - to NTRIP clients of a small caster on this phone (loopback, or the network when the person
 *    allows it), each client through out_sinks (own bounded queue and writer).
 * The reader thread calls offer(), which never blocks: the server's queue keeps the newest
 * QUEUE_FRAMES_MAX frames (old corrections are worth nothing), and a caster that takes nothing
 * for STUCK_NS has its socket closed there (a blocked write ends) and is retried.
 * The trace gets states, counts and answer codes; never the host, mountpoint, user or password.
 */
public final class ntrip_server {
    private ntrip_server() {
    }

    static final String TAG = "btgnss_ntrip_server";
    public static final int QUEUE_FRAMES_MAX = 256;
    public static final int CONNECT_TIMEOUT_MS = 10_000;
    public static final int ANSWER_TIMEOUT_MS = 10_000;
    public static final int ANSWER_LINE_MAX = 512;
    public static final int REQUEST_TIMEOUT_MS = 5_000; // a caster client's request must arrive in this
    public static final long STUCK_NS = nmea_out_rules.STUCK_NS;
    public static final int HANDSHAKES_MAX = 16; // requests being read at once; more are closed at once
    static final String FAIL_KEY = "ntrip server: failed";
    static final String CASTER_FAIL_KEY = "local caster: listen";

    // tests: a TLS factory that trusts their own certificate
    static volatile SSLSocketFactory tls_factory = null;

    public static final class state {
        final ntrip_server_rules.config cfg;
        final ntrip_server_rules.caster_config ccfg;
        final rtcm_cut.state cut = new rtcm_cut.state(); // reader thread only
        final ArrayList<byte[]> frames = new ArrayList<>(); // reader thread only
        final AtomicBoolean stopped = new AtomicBoolean(), new_link = new AtomicBoolean();
        // server
        final ArrayBlockingQueue<byte[]> q = new ArrayBlockingQueue<>(QUEUE_FRAMES_MAX);
        final AtomicLong srv_frames = new AtomicLong(), srv_bytes = new AtomicLong(), srv_dropped = new AtomicLong(), srv_tries = new AtomicLong();
        volatile Socket sock;
        volatile String srv_state = "off", srv_answer = "";
        volatile long write_since_ns, up_since_ns;
        volatile int fails;
        final java.util.HashSet<String> fail_keys = new java.util.HashSet<>(); // server thread only: the outage's counted failure kinds
        volatile Thread srv_thread;
        // caster
        final out_sinks.group cg = new out_sinks.group(TAG, "local caster");
        volatile ServerSocket css;
        volatile String caster_state = "off";
        volatile int bound_port = -1;
        final java.util.concurrent.atomic.AtomicInteger handshakes = new java.util.concurrent.atomic.AtomicInteger();
        volatile Thread caster_thread;

        state(ntrip_server_rules.config cfg, ntrip_server_rules.caster_config ccfg) {
            this.cfg = cfg;
            this.ccfg = ccfg;
        }
    }

    public static boolean any(ntrip_server_rules.config c, ntrip_server_rules.caster_config cc) {
        return (c != null && c.on) || (cc != null && cc.on);
    }

    // ---- the reader thread ----

    public static void offer(state s, byte[] buf, int n) {
        if (s == null || s.stopped.get())
            return;
        if (s.new_link.get() && s.new_link.compareAndSet(true, false))
            rtcm_cut.reset(s.cut);
        s.frames.clear();
        rtcm_cut.feed(s.cut, buf, n, s.frames);
        final long now = System.nanoTime();
        if (s.cfg.on) {
            final long w = s.write_since_ns;
            if (w != 0 && now - w >= STUCK_NS) {
                s.write_since_ns = 0;
                Log.repeat(TAG, "ntrip server: stuck", "ntrip server: the caster took nothing for " + STUCK_NS / 1_000_000_000L + " s, closing the stream");
                close_quietly(s.sock);
            }
        }
        for (byte[] f : s.frames) {
            if (s.cfg.on && "sending".equals(s.srv_state))
                push_newest(s, f);
            if (s.ccfg.on)
                out_sinks.offer(s.cg, f, now);
        }
    }

    // the newest frames are kept: an old correction is worth nothing
    static void push_newest(state s, byte[] f) {
        while (!s.q.offer(f)) {
            final byte[] old = s.q.poll();
            if (old != null)
                s.srv_dropped.addAndGet(old.length);
        }
    }

    public static void link_up(state s) {
        if (s != null)
            s.new_link.set(true);
    }

    // ---- start / stop ----

    public static state start(ntrip_server_rules.config cfg, ntrip_server_rules.caster_config ccfg) {
        final state s = new state(cfg, ccfg);
        if (cfg.on) {
            s.srv_state = "connecting";
            s.srv_thread = new Thread(() -> server_run(s), "ntrip server");
            s.srv_thread.setDaemon(true);
            s.srv_thread.start();
        }
        if (ccfg.on) {
            s.caster_state = "starting";
            s.caster_thread = new Thread(() -> caster_run(s), "local caster");
            s.caster_thread.setDaemon(true);
            s.caster_thread.start();
        }
        return s;
    }

    /** Ends every loop and connection of s; a second call does nothing. Does not wait. */
    public static void stop(state s, String why) {
        if (s == null || !s.stopped.compareAndSet(false, true))
            return;
        s.cg.stopped.set(true);
        close_quietly(s.sock);
        close_quietly(s.css);
        out_sinks.close_all(s.cg);
        interrupt(s.srv_thread);
        interrupt(s.caster_thread);
        if (s.cfg.on)
            Log.d(TAG, "ntrip server: stopped (" + why + "); " + s.srv_frames.get() + " frames sent, " + s.srv_dropped.get() + " bytes dropped");
        if (s.ccfg.on)
            Log.d(TAG, "local caster: stopped (" + why + "); " + s.cg.served.get() + " clients served, " + s.cg.dropped.get() + " bytes dropped for slow clients");
    }

    public static boolean await_end(state s, long ms) throws InterruptedException {
        final long end = System.nanoTime() + ms * 1_000_000L;
        for (Thread t : new Thread[]{s.srv_thread, s.caster_thread}) {
            if (t == null)
                continue;
            final long left = (end - System.nanoTime()) / 1_000_000L;
            if (left > 0)
                t.join(left);
            if (t.isAlive())
                return false;
        }
        return out_sinks.await_empty(s.cg, Math.max(1, (end - System.nanoTime()) / 1_000_000L));
    }

    public static Map<String, Object> status(state s) {
        final HashMap<String, Object> m = new HashMap<>();
        if (s == null || s.stopped.get()) {
            m.put("server", "off");
            m.put("caster", "off");
            return m;
        }
        m.put("server", s.cfg.on ? s.srv_state : "off");
        if (s.cfg.on) {
            m.put("server_version", s.cfg.version);
            m.put("server_answer", s.srv_answer);
            m.put("server_frames", s.srv_frames.get());
            m.put("server_bytes", s.srv_bytes.get());
            m.put("server_dropped", s.srv_dropped.get());
            m.put("server_fails", s.fails);
            m.put("server_retry_s", ntrip_server_rules.retry_ms(s.fails) / 1000);
        }
        m.put("caster", s.ccfg.on ? s.caster_state : "off");
        if (s.ccfg.on) {
            m.put("caster_port", s.ccfg.port);
            m.put("caster_lan", s.ccfg.lan);
            m.put("caster_clients", s.cg.sinks.size());
            m.put("caster_served", s.cg.served.get());
            m.put("caster_refused", s.cg.refused.get());
            m.put("caster_dropped", s.cg.dropped.get());
        }
        m.put("rtcm_frames", s.cut.frames);
        m.put("rtcm_bad", s.cut.bad);
        m.put("rtcm_types", rtcm_cut.types_text(s.cut));
        return m;
    }

    // ---- the server loop ----

    static void server_run(state s) {
        Log.set_quiet(false);
        while (!s.stopped.get()) {
            String code;
            try {
                code = session(s);
            } catch (Throwable tr) {
                code = tr.getClass().getSimpleName();
            } finally {
                close_quietly(s.sock);
                s.write_since_ns = 0;
            }
            if (s.stopped.get())
                break;
            final long up = s.up_since_ns;
            s.up_since_ns = 0;
            if (up != 0 && System.nanoTime() - up >= ntrip_server_rules.STEADY_NS)
                s.fails = 0;
            s.fails++;
            final long wait = ntrip_server_rules.retry_ms(s.fails);
            // the exception class or the answer code: never a message (it can name the host)
            // one count per kind of failure: under one key a change of kind (no network, then a refused
            // password) was only counted, never written
            Log.repeat(TAG, fail_key(s, code), "ntrip server: " + code + (up != 0 ? " after streaming" : "") + ", trying again in " + wait / 1000 + " s");
            s.srv_state = "retrying";
            if (!sleep(wait))
                break;
        }
        s.srv_state = "off";
    }

    static final int FAIL_KEYS_MAX = 16; // kinds of failure counted apart in one outage; more share FAIL_KEY

    // server thread only
    static String fail_key(state s, String code) {
        final String k = FAIL_KEY + ": " + code;
        if (s.fail_keys.contains(k))
            return k;
        if (s.fail_keys.size() >= FAIL_KEYS_MAX)
            return FAIL_KEY;
        s.fail_keys.add(k);
        return k;
    }

    // the stream is up: the next failure of any kind is written in full again
    static void fail_keys_reset(state s) {
        Log.repeat_reset(FAIL_KEY);
        for (String k : s.fail_keys)
            Log.repeat_reset(k);
        s.fail_keys.clear();
    }

    static Socket open(state s) throws Exception {
        final Socket plain = new Socket();
        s.sock = plain;
        if (s.stopped.get())
            throw new InterruptedException("stopped");
        plain.connect(new InetSocketAddress(s.cfg.host, s.cfg.port), CONNECT_TIMEOUT_MS);
        if (!s.cfg.tls)
            return plain;
        final SSLSocketFactory f = tls_factory != null ? tls_factory : (SSLSocketFactory) SSLSocketFactory.getDefault();
        final SSLSocket ss = (SSLSocket) f.createSocket(plain, s.cfg.host, s.cfg.port, true);
        s.sock = ss;
        if (s.stopped.get())
            throw new InterruptedException("stopped");
        // as ntrip_conn_mgr: the certificate must name this caster (else the password goes to any
        // server with a trusted certificate), and a handshake nobody answers ends
        final SSLParameters sp = ss.getSSLParameters();
        sp.setEndpointIdentificationAlgorithm("HTTPS");
        ss.setSSLParameters(sp);
        ss.setSoTimeout(CONNECT_TIMEOUT_MS);
        ss.startHandshake();
        return ss;
    }

    // one connection: returns why it ended (an answer code, "ended", "closed by the caster")
    static String session(state s) throws Exception {
        s.srv_tries.incrementAndGet();
        s.srv_state = "connecting";
        final Socket so = open(s);
        so.setSoTimeout(ANSWER_TIMEOUT_MS);
        so.setTcpNoDelay(true);
        final OutputStream os = so.getOutputStream();
        os.write(ntrip_server_rules.request(s.cfg));
        os.flush();
        final InputStream is = so.getInputStream();
        final String line = read_line(is);
        final String code = ntrip_server_rules.answer(line);
        s.srv_answer = code;
        if (!ntrip_server_rules.OK.equals(code))
            return code;
        if (line != null && line.startsWith("HTTP/")) {
            for (int i = 0; i < ntrip_server_rules.REQUEST_LINES_MAX; i++) {
                final String h = read_line(is);
                if (h == null || h.isEmpty())
                    break;
            }
        }
        s.q.clear();
        s.srv_state = "sending";
        s.up_since_ns = System.nanoTime();
        Log.d(TAG, "ntrip server: the caster accepted the stream (NTRIP " + s.cfg.version + ".0)" + (s.fails > 0 ? " after failing" : ""));
        fail_keys_reset(s);
        while (!s.stopped.get()) {
            final byte[] f = s.q.poll(out_sinks.TICK_MS, TimeUnit.MILLISECONDS);
            if (f == null) {
                if (!(so instanceof SSLSocket) && nmea_out.peer_gone(so))
                    return "closed by the caster";
                continue;
            }
            s.write_since_ns = System.nanoTime();
            os.write(s.cfg.version == 2 ? ntrip_server_rules.chunk(f, 0, f.length) : f);
            os.flush();
            s.write_since_ns = 0;
            s.srv_frames.incrementAndGet();
            s.srv_bytes.addAndGet(f.length);
        }
        return "stopped";
    }

    /** One line up to LF (CR cut), at most ANSWER_LINE_MAX bytes; null at the end of the stream. */
    // a socket's bytes until a deadline (monotonic): each read waits only for what is left of it
    static final class deadline_in extends InputStream {
        final Socket c;
        final InputStream is;
        final long end_ns;

        deadline_in(Socket c, long end_ns) throws IOException {
            this.c = c;
            this.is = c.getInputStream();
            this.end_ns = end_ns;
        }

        @Override
        public int read() throws IOException {
            final long left_ms = (end_ns - System.nanoTime()) / 1_000_000L;
            if (left_ms <= 0)
                throw new java.net.SocketTimeoutException("request deadline");
            c.setSoTimeout((int) left_ms);
            return is.read();
        }
    }

    static String read_line(InputStream is) throws Exception {
        final ByteArrayOutputStream b = new ByteArrayOutputStream(64);
        while (b.size() < ANSWER_LINE_MAX) {
            final int c = is.read();
            if (c < 0)
                return b.size() == 0 ? null : b.toString("ISO-8859-1");
            if (c == '\n')
                break;
            if (c != '\r')
                b.write(c);
        }
        return b.toString("ISO-8859-1");
    }

    // ---- the local caster ----

    static void caster_run(state s) {
        Log.set_quiet(false);
        boolean failed = false;
        while (!s.stopped.get()) {
            try {
                failed = caster_serve(s, failed);
            } catch (Throwable tr) {
                if (s.stopped.get())
                    break;
                failed = true;
                Log.repeat(TAG, CASTER_FAIL_KEY, "local caster: could not listen on port " + s.ccfg.port + ": " + tr.getClass().getSimpleName()
                        + ", trying again every " + nmea_out.RETRY_MS / 1000 + " s");
                s.caster_state = tr instanceof java.net.BindException ? "port in use" : "failed";
            } finally {
                close_quietly(s.css);
                s.bound_port = -1;
            }
            if (!s.stopped.get() && !sleep(nmea_out.RETRY_MS))
                break;
        }
        s.caster_state = "off";
    }

    static boolean caster_serve(state s, boolean failed) throws Exception {
        final ServerSocket ss = new ServerSocket();
        s.css = ss;
        if (s.stopped.get()) {
            ss.close();
            return false;
        }
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress(s.ccfg.lan ? null : InetAddress.getLoopbackAddress(), s.ccfg.port), out_sinks.CLIENTS_MAX);
        ss.setSoTimeout(out_sinks.TICK_MS);
        s.bound_port = ss.getLocalPort();
        s.caster_state = "listening";
        Log.d(TAG, "local caster: listening on port " + s.bound_port + (s.ccfg.lan ? " (other devices allowed)" : " (this device only)") + (failed ? " after failing" : ""));
        Log.repeat_reset(CASTER_FAIL_KEY);
        while (!s.stopped.get()) {
            try {
                final Socket c = ss.accept();
                if (s.handshakes.incrementAndGet() > HANDSHAKES_MAX) {
                    s.handshakes.decrementAndGet();
                    s.cg.refused.incrementAndGet();
                    close_quietly(c);
                    continue;
                }
                final Thread t = new Thread(() -> {
                    try {
                        handshake(s, c);
                    } finally {
                        s.handshakes.decrementAndGet();
                    }
                }, "local caster client");
                t.setDaemon(true);
                t.start();
            } catch (SocketTimeoutException e) {
                // the tick
            }
            out_sinks.sweep(s.cg, System.nanoTime());
        }
        return false;
    }

    // reads one request (bounded in time and size) and answers it; a stream client joins the group
    static void handshake(state s, Socket c) {
        Log.set_quiet(false);
        boolean kept = false;
        try {
            c.setTcpNoDelay(true);
            // the whole request in REQUEST_TIMEOUT_MS, not each byte of it
            final InputStream is = new deadline_in(c, System.nanoTime() + REQUEST_TIMEOUT_MS * 1_000_000L);
            final List<String> lines = new ArrayList<>();
            while (lines.size() < ntrip_server_rules.REQUEST_LINES_MAX) {
                final String l = read_line(is);
                if (l == null || l.isEmpty())
                    break;
                if (l.length() >= ntrip_server_rules.REQUEST_LINE_MAX)
                    break;
                lines.add(l);
            }
            final ntrip_server_rules.request r = ntrip_server_rules.parse_request(lines);
            final OutputStream os = c.getOutputStream();
            if (!r.ok) {
                os.write(ntrip_server_rules.answer_bad());
                os.flush();
                Log.repeat(TAG, "local caster: bad request", "local caster: a request that is not NTRIP was refused");
                return;
            }
            if (r.table || !r.mount.equals(s.ccfg.mount)) {
                os.write(ntrip_server_rules.answer_table(r.v2, s.ccfg.mount, rtcm_cut.types_text(s.cut)));
                os.flush();
                return;
            }
            if (out_sinks.full(s.cg)) {
                os.write(ntrip_server_rules.answer_full());
                os.flush();
                out_sinks.refused(s.cg);
                return;
            }
            os.write(ntrip_server_rules.answer_stream(r.v2));
            os.flush();
            final out_sinks.sink k = new out_sinks.sink(os, c, r.v2, null);
            kept = out_sinks.admit(s.cg, k);
            if (kept) {
                c.setSoTimeout(REQUEST_TIMEOUT_MS); // drain's tick
                drain(s.cg, k, c.getInputStream()); // this thread reads what the client sends (GGA lines): dropped, never kept
            }
        } catch (Throwable tr) {
            Log.repeat(TAG, "local caster: request failed", "local caster: a client's request failed: " + tr.getClass().getSimpleName());
        } finally {
            if (!kept)
                close_quietly(c);
        }
    }

    /** Reads and drops what a client sends until it closes or leaves the group; then closes it. */
    static void drain(out_sinks.group g, out_sinks.sink k, InputStream is) {
        final byte[] b = new byte[512];
        try {
            while (!g.stopped.get() && g.sinks.contains(k)) {
                try {
                    if (is.read(b) < 0)
                        break;
                } catch (SocketTimeoutException e) {
                    // the tick: still in the group?
                }
            }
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

    static void close_quietly(java.io.Closeable c) {
        try {
            if (c != null)
                c.close();
        } catch (Exception e) {
            // closing: nothing to tell
        }
    }

    static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }
}
