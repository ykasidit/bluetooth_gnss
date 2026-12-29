package com.clearevo.batray;

import com.clearevo.bluetooth_gnss.share_logic;
import com.clearevo.bluetooth_gnss.ws_logic;
import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.chunked_input;

import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

// The readings, end-to-end encrypted, to BatRay's relay room: anyone with the link sees the batteries on
// clearevo.com/batray/. The socket code is Bluetooth GNSS's share_sender (bluetooth_gnss, reviewed there); what is sent
// is relay_logic's. One loop on its own thread for as long as sharing is on: get the room (the saved one for good, unless
// the relay says it is gone), open the socket, serve it, wait 4 s doubling to 60 s, again. The room's token, the key and
// the link are secrets: never in the log.
public final class relay {
    private relay() {
    }

    static final String TAG = "share";
    static final SecureRandom RNG = new SecureRandom();
    static final int REPLACED = 4000;

    /** JVM tests talk plain TCP to a loopback relay; never set in the app. */
    static volatile @Nullable String test_host = null;
    static volatile int test_port = 0;

    static String host() {
        final String t = test_host;
        return t != null ? t : share_logic.RELAY_HOST;
    }

    /** What the batteries and the phone say now; asked on the sender's thread. */
    interface source {
        List<relay_logic.pack> packs();

        relay_logic.phone phone();
    }

    static final class shown {
        final String state, why; // starting | connecting | live | retry | replaced | off
        final int viewers;

        shown(String state, int viewers, String why) {
            this.state = state;
            this.viewers = viewers;
            this.why = why;
        }
    }

    static final class job {
        final CountDownLatch stop = new CountDownLatch(1), ended = new CountDownLatch(1);
        final AtomicReference<@Nullable Socket> sock = new AtomicReference<>(null), raw = new AtomicReference<>(null);
        final AtomicLong write_ns = new AtomicLong(), heard_ns = new AtomicLong(), sent = new AtomicLong();
        final AtomicReference<shown> shown = new AtomicReference<>(new shown("starting", 0, ""));
        final AtomicReference<@Nullable Long> open_ns = new AtomicReference<>(null);
        final File dir;
        final String name;
        final source src;

        job(File dir, String name, source src) {
            this.dir = dir;
            this.name = name;
            this.src = src;
        }

        boolean stopped() {
            return stop.getCount() == 0;
        }
    }

    static final class stopped_exception extends IOException {
        stopped_exception() {
            super("stopped");
        }
    }

    /** Another reader took this room over: this one does not take it back (they would throw each other out for ever). */
    static final class replaced_exception extends IOException {
        replaced_exception() {
            super("another BatRay reader uses this link now");
        }
    }

    static job start(File dir, String name, source src) {
        final job j = new job(dir, name, src);
        final Thread t = new Thread(() -> run(j), "relay");
        t.setDaemon(true);
        t.start();
        return j;
    }

    /** Never blocks: the loop ends within a read tick, a socket still opening is closed after 2 s. */
    static void stop(job j) {
        if (j.stopped())
            return;
        j.stop.countDown();
        final Thread t = new Thread(() -> {
            try {
                if (j.ended.await(2, TimeUnit.SECONDS))
                    return;
            } catch (InterruptedException e) {
                // closed below
            }
            close_hard(j);
        }, "relay_stop");
        t.setDaemon(true);
        t.start();
    }

    static void run(job j) {
        int fails = 0;
        try {
            while (!j.stopped()) {
                j.open_ns.set(null);
                try {
                    j.shown.set(new shown("connecting", 0, ""));
                    serve(j, room(j));
                } catch (stopped_exception e) {
                    break;
                } catch (replaced_exception e) {
                    j.shown.set(new shown("replaced", 0, String.valueOf(e.getMessage())));
                    Log.d(TAG, "share: another reader took this link over, not taken back");
                    j.stop.await();
                    break;
                } catch (Throwable e) {
                    if (j.stopped())
                        break;
                    final String kind = share_logic.fail_text(e);
                    j.shown.set(new shown("retry", 0, kind));
                    Log.repeat(TAG, "share fail", "share: failed (" + kind + "), trying again");
                }
                final Long open = j.open_ns.get();
                final long up = open == null ? 0 : ms(open);
                if (up >= share_logic.STEADY_MS)
                    Log.repeat_reset("share fail");
                fails = share_logic.fails_after(fails, up);
                j.shown.set(new shown("retry", 0, j.shown.get().why));
                if (j.stop.await(share_logic.retry_ms(Math.max(1, fails)), TimeUnit.MILLISECONDS))
                    break;
            }
        } catch (InterruptedException e) {
            // the process is going
        } finally {
            close_quietly(j.sock.get());
            if (!j.shown.get().state.equals("replaced"))
                j.shown.set(new shown("off", 0, ""));
            Log.d(TAG, "share: ended, " + j.sent.get() + " messages sent");
            j.ended.countDown();
        }
    }

    /** {room, pub, key}: the saved room while the relay may still know it, else a new one with a new key (saved first). */
    static String[] room(job j) throws IOException {
        final JSONObject s = store.share(store.load(j.dir));
        final String room = s.optString("room"), pub = s.optString("pub"), key = s.optString("key");
        if (share_logic.valid_id(room) && share_logic.valid_id(pub) && share_logic.valid_id(key)) {
            int status;
            try {
                status = http(j, "GET", share_logic.API + "/room/" + room).status;
            } catch (stopped_exception e) {
                throw e;
            } catch (IOException e) {
                throw new IOException("no answer from clearevo.com", e);
            }
            if (!relay_logic.room_gone(status))
                return new String[]{room, pub, key};
            Log.d(TAG, "share: the relay does not know the saved room any more, making a new one (a new link)");
        }
        final answer a = http(j, "POST", share_logic.API + "/room");
        final String[] rp = a.status == 200 ? share_logic.room_of(a.body) : null;
        if (rp == null)
            throw new IOException("room " + a.status);
        final byte[] k = new byte[16];
        RNG.nextBytes(k);
        final String nk = Base64.getUrlEncoder().withoutPadding().encodeToString(k);
        if (!store.update(j.dir, (o) -> o.put("share", store.share(o).put("room", rp[0]).put("pub", rp[1]).put("key", nk))))
            throw new IOException("the link could not be saved: the phone's storage is full");
        Log.d(TAG, "share: room created");
        return new String[]{rp[0], rp[1], nk};
    }

    static final class answer {
        final int status;
        final String body;

        answer(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    /** One request to the relay; the answer's status and body (capped). */
    static answer http(job j, String method, String path) throws IOException {
        final Socket s = open(j);
        try {
            final String host = host();
            final String req = method + " " + path + " HTTP/1.1\r\nHost: " + host + "\r\nOrigin: " + share_logic.ORIGIN
                    + "\r\nUser-Agent: BatRay-Android\r\nAccept: application/json\r\nContent-Type: application/json\r\n"
                    + "Content-Length: 0\r\nConnection: close\r\n\r\n";
            s.setSoTimeout(share_logic.HTTP_MS);
            s.getOutputStream().write(req.getBytes(StandardCharsets.US_ASCII));
            s.getOutputStream().flush();
            final InputStream in = new BufferedInputStream(s.getInputStream());
            final String sl = line(in);
            final String[] p = sl.split(" ", 3);
            if (p.length < 2 || !p[0].startsWith("HTTP/1.") || !p[1].matches("[0-9]{3}"))
                throw new IOException("not http");
            final Map<String, String> h = headers(in);
            InputStream body = in;
            long len = -1;
            if (h.containsKey("transfer-encoding") && h.getOrDefault("transfer-encoding", "").toLowerCase(java.util.Locale.ROOT).contains("chunked"))
                body = new chunked_input(in);
            else if (h.containsKey("content-length"))
                len = Long.parseLong(h.getOrDefault("content-length", "0").trim());
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] b = new byte[2048];
            while (len < 0 || out.size() < len) {
                if (j.stopped())
                    throw new stopped_exception();
                final int n = body.read(b, 0, (int) Math.min(b.length, len < 0 ? b.length : len - out.size()));
                if (n < 0)
                    break;
                out.write(b, 0, n);
                if (out.size() > share_logic.HTTP_BODY_MAX)
                    throw new IOException("answer too long");
            }
            return new answer(Integer.parseInt(p[1]), out.toString("UTF-8"));
        } catch (NumberFormatException e) {
            throw new IOException("bad length");
        } finally {
            close_quietly(s);
            j.sock.compareAndSet(s, null);
        }
    }

    /** A connected socket to the relay (TLS with its name checked; plain only to a JVM test's loopback). */
    static Socket open(job j) throws IOException {
        if (j.stopped())
            throw new stopped_exception();
        final String th = test_host;
        final String host = host();
        final int port = th != null ? test_port : 443;
        final Socket plain = new Socket();
        j.raw.set(plain);
        j.sock.set(plain);
        if (j.stopped()) { // stop() ran between the check and the set: it may have looked at no socket
            close_quietly(plain);
            throw new stopped_exception();
        }
        try {
            plain.connect(new InetSocketAddress(host, port), share_logic.CONNECT_MS);
            if (th != null)
                return plain;
            final SSLSocket ss = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(plain, host, port, true);
            j.sock.set(ss);
            final SSLParameters p = ss.getSSLParameters();
            p.setEndpointIdentificationAlgorithm("HTTPS"); // the relay's name against its certificate
            ss.setSSLParameters(p);
            ss.setSoTimeout(share_logic.CONNECT_MS);
            ss.startHandshake();
            return ss;
        } catch (IOException e) {
            close_quietly(plain);
            if (j.stopped())
                throw new stopped_exception();
            throw e;
        }
    }

    static String line(InputStream in) throws IOException {
        final StringBuilder b = new StringBuilder();
        for (;;) {
            final int c = in.read();
            if (c < 0)
                throw new IOException("closed in the header");
            if (c == '\n')
                break;
            if (c != '\r')
                b.append((char) c);
            if (b.length() > ws_logic.HEADER_LINE_MAX)
                throw new IOException("header line too long");
        }
        return b.toString();
    }

    static Map<String, String> headers(InputStream in) throws IOException {
        final Map<String, String> h = new HashMap<>();
        for (int i = 0; ; i++) {
            if (i > ws_logic.HEADER_LINES_MAX)
                throw new IOException("too many header lines");
            final String l = line(in);
            if (l.isEmpty())
                return h;
            ws_logic.header_into(l, h);
        }
    }

    static byte[] mask() {
        final byte[] m = new byte[4];
        RNG.nextBytes(m);
        return m;
    }

    /** Every write of the loop: the guard sees how long it takes (a socket's read timeout does not bound a write). */
    static void put(job j, OutputStream out, byte[] b) throws IOException {
        j.write_ns.set(System.nanoTime());
        try {
            out.write(b);
            out.flush();
        } finally {
            j.write_ns.set(0);
        }
    }

    /** While a socket is served: on a path that died the send buffer fills and the loop stands in write(), where it
     *  cannot see the 30 s of silence itself. This thread closes the socket then, and the write throws. */
    static void guard(job j, CountDownLatch over) {
        final Thread t = new Thread(() -> {
            try {
                while (!over.await(1, TimeUnit.SECONDS)) {
                    final long w = j.write_ns.get();
                    if (w != 0 && ms(w) >= 5000 && ms(j.heard_ns.get()) >= share_logic.DEAD_MS) {
                        Log.repeat(TAG, "share dead", "share: no answer from the relay for 30 s - reopening");
                        close_hard(j);
                        return;
                    }
                }
            } catch (InterruptedException e) {
                close_hard(j);
            }
        }, "share_guard");
        t.setDaemon(true);
        t.start();
    }

    /** Closes a socket another thread may stand in: the plain one first (a TLS close may wait for the write). */
    static void close_hard(job j) {
        close_quietly(j.raw.get());
        close_quietly(j.sock.get());
    }

    /** Open the room's socket and serve it until it ends. */
    static void serve(job j, String[] r) throws IOException, JSONException {
        final String key = r[2];
        final Socket s = open(j);
        final CountDownLatch over = new CountDownLatch(1);
        j.heard_ns.set(System.nanoTime());
        guard(j, over);
        try {
            final byte[] k16 = new byte[16];
            RNG.nextBytes(k16);
            final OutputStream out = s.getOutputStream();
            put(j, out, ws_logic.handshake(host(), share_logic.API + "/room/" + r[0] + "/ws?role=pub&token=" + r[1], k16, share_logic.ORIGIN)
                    .getBytes(StandardCharsets.US_ASCII));
            s.setSoTimeout(share_logic.CONNECT_MS);
            final InputStream in = new BufferedInputStream(s.getInputStream());
            final String why = ws_logic.handshake_error(line(in), headers(in), k16);
            if (why != null)
                throw new IOException("upgrade refused: " + why);
            s.setSoTimeout(share_logic.READ_TICK_MS);
            final long up_ns = System.nanoTime();
            j.open_ns.set(up_ns);
            j.shown.set(new shown("live", 0, ""));
            Log.d(TAG, "share: socket open");
            final relay_logic.sent sent = new relay_logic.sent();
            final byte[] buf = new byte[share_logic.RECV_MAX + 16];
            int have = 0, viewers = 0;
            long last_msg = ms(up_ns), last_ping = last_msg;
            for (;;) {
                final long now = ms(up_ns);
                if (j.stopped()) {
                    put(j, out, ws_logic.close_frame(1000, mask()));
                    throw new stopped_exception();
                }
                final int step = share_logic.sock_step(now, last_msg, last_ping);
                if (step == share_logic.SOCK_DEAD)
                    throw new IOException("no answer from the relay for 30 s");
                if (step == share_logic.SOCK_PING) {
                    put(j, out, ws_logic.text_frame("{\"type\":\"ping\"}", mask()));
                    last_ping = now;
                }
                final List<relay_logic.pack> packs = j.src.packs();
                final long wall = System.currentTimeMillis();
                for (final relay_logic.out m : relay_logic.due(sent, packs, j.src.phone(), j.name, viewers, now, wall)) {
                    long t = wall;
                    for (final relay_logic.pack p : packs)
                        if (m.kind.equals("data") && m.id.equals(relay_logic.pack_id(p.id)))
                            t = p.at_ms;
                    send(j, out, key, m, t);
                }
                final int n;
                try {
                    n = in.read(buf, have, buf.length - have);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                if (n < 0)
                    throw new IOException("the relay closed the socket");
                have += n;
                for (;;) {
                    final ws_logic.parsed f = ws_logic.parse(buf, have, share_logic.RECV_MAX);
                    if (f.kind == ws_logic.parsed.NEED)
                        break;
                    if (f.kind == ws_logic.parsed.ERROR)
                        throw new IOException("frame: " + f.error);
                    System.arraycopy(buf, f.used, buf, 0, have - f.used);
                    have -= f.used;
                    last_msg = ms(up_ns);
                    j.heard_ns.set(System.nanoTime());
                    if (f.opcode == ws_logic.OP_PING) {
                        put(j, out, ws_logic.frame(ws_logic.OP_PONG, f.payload, mask()));
                    } else if (f.opcode == ws_logic.OP_CLOSE) {
                        final int code = ws_logic.close_code(f.payload);
                        put(j, out, ws_logic.close_frame(1000, mask()));
                        if (code == REPLACED)
                            throw new replaced_exception();
                        throw new IOException("the relay closed the socket (" + code + ")");
                    } else if (f.opcode == ws_logic.OP_TEXT) {
                        final int vw = share_logic.viewers_of(new String(f.payload, StandardCharsets.UTF_8));
                        if (vw >= 0 && vw != viewers) {
                            Log.repeat(TAG, "viewers", "share: viewers " + vw);
                            viewers = vw;
                            j.shown.set(new shown("live", vw, ""));
                        }
                    }
                }
                if (have >= buf.length)
                    throw new IOException("frame too long");
            }
        } finally {
            over.countDown();
            close_quietly(s);
            j.sock.compareAndSet(s, null);
        }
    }

    static long ms(long since_ns) {
        return (System.nanoTime() - since_ns) / 1_000_000L;
    }

    static void send(job j, OutputStream out, String key, relay_logic.out m, long t) throws IOException {
        final byte[] iv = new byte[12];
        RNG.nextBytes(iv);
        final String b = native_bms.seal(key, iv, m.kind, m.id, m.name, m.value, (double) t);
        final String w = "{\"type\":\"d\",\"b\":\"" + b + "\",\"slot\":\"" + m.slot + "\"}"; // base64, and a slot of ours
        if (b == null || w.length() > share_logic.SEND_MAX) {
            Log.repeat(TAG, "share too big", "share: a " + m.kind + " message could not be sent");
            return;
        }
        put(j, out, ws_logic.text_frame(w, mask()));
        j.sent.incrementAndGet();
    }

    static void close_quietly(@Nullable Socket s) {
        if (s == null)
            return;
        try {
            s.close();
        } catch (IOException e) {
            // closing: nothing to tell
        }
    }
}
