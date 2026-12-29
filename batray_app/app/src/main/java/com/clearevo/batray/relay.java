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
    static final long REPLACED_WAIT_MS = 5 * 60_000;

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

        /** What the status says beside the batteries (batray_core status.rs). */
        JSONObject facts();

        /** The person's inverter cut-off, for the viewers. */
        default @Nullable JSONObject cut() {
            return null;
        }

        /** A viewer asks for the log or the TV picture; an answer goes into j.answers. */
        default void asked(job j, JSONObject m) {
        }

        /** The next piece of the history a viewer asked for, or null. */
        default @Nullable JSONObject history(long now_ms, int viewers) {
            return null;
        }

        /** A viewer's list of what it has; null = the socket ended, nobody waits any more. */
        default void history_asked(@Nullable JSONObject m) {
        }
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
        final java.util.concurrent.BlockingQueue<relay_logic.out> answers = new java.util.concurrent.ArrayBlockingQueue<>(16);
        final newest<shown> shown = new newest<>(new shown("starting", 0, ""));
        final AtomicReference<@Nullable Long> open_ns = new AtomicReference<>(null);
        final File dir;
        final String name;
        final source src;
        @Nullable Long asked_ns; // when the chip was asked, and its answer; the loop's own
        String proof = "";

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

    /** Another socket took this room over: this one waits long before it takes it back (they would throw each other out). */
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
                    Log.repeat(TAG, "replaced", "share: another socket took this link over, tried again in " + REPLACED_WAIT_MS / 60_000 + " min");
                    if (j.stop.await(REPLACED_WAIT_MS, TimeUnit.MILLISECONDS)) // most likely a late one of our own: come back, but do not fight
                        break;
                    continue;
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
        final JSONObject cfg = store.load_or_null(j.dir);
        if (cfg == null)
            throw new IOException("the settings are not readable now"); // never a new link for that
        final JSONObject s = store.share(cfg);
        final String room = s.optString("room"), pub = s.optString("pub"), key = s.optString("key");
        if (share_logic.valid_id(room) && share_logic.valid_id(pub) && share_logic.valid_id(key)) {
            answer a;
            try {
                a = http(j, "GET", share_logic.API + "/room/" + room, "");
            } catch (stopped_exception e) {
                throw e;
            } catch (IOException e) {
                throw new IOException("no answer from clearevo.com", e);
            }
            if (!relay_logic.room_gone(a.status, a.body)) {
                if (a.status == 200 && !s.optBoolean("proven"))
                    prove(j, room, pub);
                return new String[]{room, pub, key};
            }
            Log.d(TAG, "share: the relay does not know the saved room any more, making a new one (a new link)");
        }
        // made without the proof, which follows: nothing about it can keep the share from starting. Only a relay that makes no
        // more rooms today is shown it at once.
        answer a = http(j, "POST", share_logic.API + "/room", "");
        final String p = a.status == 429 ? proof(j) : null;
        if (p != null && !p.isEmpty())
            a = http(j, "POST", share_logic.API + "/room", p);
        final String[] rp = a.status == 200 ? share_logic.room_of(a.body) : null;
        if (rp == null)
            throw new IOException("room " + a.status);
        final byte[] k = new byte[16];
        RNG.nextBytes(k);
        final String nk = Base64.getUrlEncoder().withoutPadding().encodeToString(k);
        if (!store.update(j.dir, (o) -> o.put("share", store.share(o).put("room", rp[0]).put("pub", rp[1]).put("key", nk).put("proven", false).put("unproven", ""))))
            throw new IOException("the link could not be saved: the phone's storage is full");
        Log.d(TAG, "share: room created");
        prove(j, rp[0], rp[1]);
        return new String[]{rp[0], rp[1], nk};
    }

    /** Set by the app: the phone's security chip (phone_proof); none in a JVM test. */
    static volatile java.util.function.@Nullable Function<byte[], List<byte[]>> chip = null;

    static final long CHIP_MS = 60_000, PROOF_MS = 8 * 60_000, CHIP_AGAIN_MS = 3 * 3600_000L;
    private static final AtomicReference<@Nullable Thread> chip_busy = new AtomicReference<>(null);

    /** The body that proves our app on a real phone, for the relay's question: "" = this phone has no answer now, null = no
     *  question (a relay from before this, or in trouble). Good for some minutes; the chip is asked again only hours later. */
    private static @Nullable String proof(job j) throws stopped_exception {
        final java.util.function.Function<byte[], List<byte[]>> c = chip;
        if (c == null)
            return null;
        if (j.asked_ns != null && ms(j.asked_ns) < CHIP_AGAIN_MS)
            return ms(j.asked_ns) < PROOF_MS ? j.proof : null;
        try {
            final answer q = http(j, "GET", share_logic.API + "/attest", "");
            if (q.status != 200)
                return null;
            final String ask = new JSONObject(q.body).getString("challenge");
            final List<byte[]> l = ask_chip(j, c, Base64.getDecoder().decode(ask));
            final org.json.JSONArray a = new org.json.JSONArray();
            for (final byte[] x : l)
                a.put(Base64.getEncoder().encodeToString(x));
            j.proof = a.length() == 0 ? "" : new JSONObject().put("challenge", ask).put("proof", a).toString();
            j.asked_ns = System.nanoTime();
            return j.proof;
        } catch (stopped_exception e) {
            throw e;
        } catch (IOException | JSONException | IllegalArgumentException e) {
            return null;
        }
    }

    /** On a thread of its own: the chip's service can hang on a broken phone. One that hangs is not joined by another. */
    private static List<byte[]> ask_chip(job j, java.util.function.Function<byte[], List<byte[]>> c, byte[] nonce) throws stopped_exception {
        final Thread old = chip_busy.get();
        if (old != null && old.isAlive())
            return List.of();
        final java.util.concurrent.BlockingQueue<List<byte[]>> got = new java.util.concurrent.ArrayBlockingQueue<>(1);
        final Thread t = new Thread(() -> {
            try {
                got.offer(c.apply(nonce));
            } catch (Throwable e) { // an Error too: it would end the app
                Log.repeat(TAG, "chip", "share: the security chip's service failed (" + e.getClass().getSimpleName() + ")");
            }
        }, "proof");
        t.setDaemon(true);
        chip_busy.set(t);
        t.start();
        List<byte[]> l = null;
        try {
            for (final long from = System.nanoTime(); l == null && ms(from) < CHIP_MS && (t.isAlive() || !got.isEmpty()); ) {
                if (j.stopped())
                    throw new stopped_exception();
                l = got.poll(200, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new stopped_exception();
        }
        return l == null ? List.of() : l;
    }

    /** What came of the proof, beside the room: `unproven` = why not, for the screen. */
    private static JSONObject proven(JSONObject share, String proof, String body) throws JSONException {
        final JSONObject r = new JSONObject(proof.isEmpty() ? "{}" : body);
        final boolean ok = r.optBoolean("proven");
        final String why = ok ? "" : r.optString("why", "this phone's security chip gave no answer");
        Log.repeat(TAG, "proven " + ok + why, "share: this phone is " + (ok ? "proven to the relay" : "not proven to the relay (" + why + ")"));
        return share.put("proven", ok).put("unproven", why);
    }

    /** The proof for a room made without one. Whatever goes wrong here, the share goes on. */
    private static void prove(job j, String room, String pub) throws stopped_exception {
        try {
            final String p = proof(j);
            if (p == null)
                return;
            final answer a = p.isEmpty() ? new answer(200, "{}") : http(j, "POST", share_logic.API + "/room/" + room + "/proof?token=" + pub, p);
            if (a.status == 200)
                store.update(j.dir, (o) -> o.put("share", proven(store.share(o), p, a.body)));
        } catch (stopped_exception e) {
            throw e;
        } catch (IOException e) {
            Log.repeat(TAG, "prove", "share: the proof was not taken (" + share_logic.fail_text(e) + ")");
        }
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
    static answer http(job j, String method, String path, String send) throws IOException {
        return http(j, method, path, send.getBytes(StandardCharsets.UTF_8), "application/json");
    }

    static answer http(job j, String method, String path, byte[] send, String type) throws IOException {
        final Socket s = open(j);
        try {
            final String host = host();
            final String req = method + " " + path + " HTTP/1.1\r\nHost: " + host + "\r\nOrigin: " + share_logic.ORIGIN
                    + "\r\nUser-Agent: BatRay-Android\r\nAccept: application/json\r\nContent-Type: " + type + "\r\n"
                    + "Content-Length: " + send.length + "\r\nConnection: close\r\n\r\n";
            s.setSoTimeout(share_logic.HTTP_MS);
            s.getOutputStream().write(req.getBytes(StandardCharsets.US_ASCII));
            s.getOutputStream().write(send);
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
            return new answer(Integer.parseInt(p[1]), new String(out.toByteArray(), StandardCharsets.UTF_8));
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
            final relay_logic.sent told = new relay_logic.sent();
            final byte[] buf = new byte[share_logic.RECV_MAX + 16];
            int have = 0, viewers = 0;
            JSONObject asks = new JSONObject();
            long last_msg = ms(up_ns), last_ping = last_msg, looked = -LOOK_MS;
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
                for (relay_logic.out m = j.answers.poll(); m != null; m = j.answers.poll())
                    send(j, out, key, m);
                if (now - looked >= LOOK_MS) {
                    looked = now;
                    for (final relay_logic.out m : relay_logic.due(told, j.src.packs(), j.src.facts(), j.name, j.src.cut(), viewers, now, System.currentTimeMillis()))
                        send(j, out, key, m);
                }
                // one piece of history a turn: the readings go first, and a slow line holds only the history back
                final JSONObject piece = viewers > 0 ? j.src.history(now, viewers) : null;
                if (piece != null)
                    send(j, out, key, relay_logic.answer("hist-file", piece.getJSONObject("v").toString(), System.currentTimeMillis(), piece.getString("to")));
                s.setSoTimeout(piece != null ? 20 : share_logic.READ_TICK_MS);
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
                        final String text = new String(f.payload, StandardCharsets.UTF_8);
                        final JSONObject ask = relay_logic.request(text);
                        if (ask != null) {
                            final JSONObject g = core.object("admit", asks, ask.optString("from"), last_msg);
                            asks = g.getJSONObject("g");
                            if (!g.getBoolean("ok"))
                                Log.repeat(TAG, "asks", "share: a viewer asks too often, not read");
                            else if (ask.optString("type").equals("hist-req"))
                                j.src.history_asked(ask);
                            else if (!ask.optString("type").equals("tv-req") || relay_logic.open_tv(ask, key))
                                j.src.asked(j, ask);
                        }
                        final int vw = share_logic.viewers_of(text);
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
            j.src.history_asked(null);
            close_quietly(s);
            j.sock.compareAndSet(s, null);
        }
    }

    static long ms(long since_ns) {
        return (System.nanoTime() - since_ns) / 1_000_000L;
    }

    static final long LOOK_MS = 400;

    static void send(job j, OutputStream out, String key, relay_logic.out m) throws IOException {
        final byte[] iv = new byte[12];
        RNG.nextBytes(iv);
        final String b = native_bms.seal(key, iv, m.text);
        final String w = "{\"type\":\"d\",\"b\":\"" + b + "\"" + (!m.to.isEmpty() ? ",\"to\":\"" + m.to + "\"" : m.slot.isEmpty() ? "" : ",\"slot\":\"" + m.slot + "\"") + "}"; // base64, a slot of ours, a checked id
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
