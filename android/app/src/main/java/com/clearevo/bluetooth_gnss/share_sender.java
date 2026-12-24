package com.clearevo.bluetooth_gnss;

import com.clearevo.libbluetooth_gnss_service.alarm_shell;
import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.NativeParser;
import com.clearevo.libbluetooth_gnss_service.chunked_input;
import com.clearevo.libbluetooth_gnss_service.live_rows;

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
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

// Sharing (batray_merge phase 6): the phone's view state, end-to-end encrypted, to BatRay's relay room, so that
// anyone with the link sees on clearevo.com/btgnss/ what this phone shows. One share = one loop on its own thread
// (house rules: the line it is on is its state): get the room (the saved one when the relay still knows it, as
// BatRay's Publisher.start, else a new one with a new key), open the socket, then serve it - read with a 500 ms
// tick, ping every 10 s, call it dead after 30 s of silence, send the view state (sealed by the engine through JNI,
// slot "data0") at most once a second when it changed, the hello (the share name) every 10 s - and after it ends
// wait 4 s doubling to 60 s and go again. Every wait is bounded and ends at stop(); a throw is logged and the loop
// goes on (supervised). The loop is the only writer of its socket.
//
// Owned by the process while the app runs; the service ends it at the person's Disconnect (user_stop) and in
// onDestroy, so a share never outlives the session it was started in by a Disconnect, and runs with the screen off
// as long as the service does. Privacy: the trace gets states and counts only - never the room, token, key, link,
// name or a position.
public final class share_sender {
    private share_sender() {
    }

    static final String TAG = "btgnss_share";
    static final SecureRandom RNG = new SecureRandom();

    /** JVM tests talk plain TCP to a loopback relay; never set in the app. */
    static volatile @Nullable String test_host = null;
    static volatile int test_port = 0;

    /** The phone's units, theme and region (share_logic.LOOK_KEYS), set by the app's shell; read while a share runs. */
    static volatile java.util.function.Supplier<Map<String, String>> look = HashMap::new;

    public static final String STARTED = "started", BUSY = "busy", NO_CONSENT = "no_consent", NO_THREAD = "no_thread", NOT_SAVED = "not_saved";

    /** What the page and share_status read; written by the loop (and stop) only. */
    static final class shown {
        final String state, why;
        final int viewers;
        final @Nullable String link;

        shown(String state, int viewers, @Nullable String link, String why) {
            this.state = state;
            this.viewers = viewers;
            this.link = link;
            this.why = why;
        }
    }

    static final class job {
        final CountDownLatch stop = new CountDownLatch(1);
        final CountDownLatch ended = new CountDownLatch(1);
        final AtomicReference<@Nullable Socket> sock = new AtomicReference<>(null);
        final AtomicReference<@Nullable Socket> raw = new AtomicReference<>(null); // the TCP socket under it
        final AtomicLong write_ns = new AtomicLong(), heard_ns = new AtomicLong(); // a write in progress since; the relay's last message
        final AtomicReference<shown> shown = new AtomicReference<>(new shown("starting", 0, null, ""));
        final AtomicReference<@Nullable Long> open_ns = new AtomicReference<>(null); // when this pass's socket came up; null = not yet
        final AtomicInteger sent = new AtomicInteger(), dropped = new AtomicInteger();
        final AtomicReference<String @Nullable []> room = new AtomicReference<>(null); // {room, pub, key} once its socket opened
        final File dir;
        final String name;
        final long since_ms = System.currentTimeMillis(); // shown as a time, never a deadline
        final AtomicLong live_floor = new AtomicLong(live_last()); // no line from before the share started leaves the phone
        final AtomicLong live_after = new AtomicLong(live_floor.get());

        job(File dir, String name) {
            this.dir = dir;
            this.name = name;
        }

        boolean stopped() {
            return stop.getCount() == 0;
        }
    }

    static final AtomicReference<@Nullable job> current = new AtomicReference<>(null);

    static final class stopped_exception extends IOException {
        stopped_exception() {
            super("stopped");
        }
    }

    /** Start sharing under the consent just given, which counts for this start only. STARTED, BUSY (one runs), NO_CONSENT
     *  or NO_THREAD. */
    public static String start(File dir, @Nullable String typed_name) {
        final AtomicReference<share_store.saved> was = new AtomicReference<>(share_store.NONE);
        final share_store.saved after = share_store.update(dir, (s) -> {
            was.set(s);
            return s.consent ? share_store.with_consent(s, false) : s;
        });
        final share_store.saved st = was.get();
        if (!st.consent)
            return NO_CONSENT;
        if (after.consent) // the phone's storage is full: a consent that cannot be used up is not used
            return NOT_SAVED;
        Log.d(TAG, "share: the person read the warning and accepted it (warning " + share_store.CONSENT_V + ")");
        final String name = share_logic.clean_name(typed_name == null ? st.name : typed_name);
        final job j = new job(dir, name);
        if (!current.compareAndSet(null, j))
            return BUSY;
        if (!name.equals(st.name))
            share_store.update(dir, (s) -> share_store.with_name(s, name));
        final Thread t = new Thread(() -> run(j), "share_sender");
        t.setDaemon(true);
        try {
            t.start();
        } catch (Throwable e) {
            current.compareAndSet(j, null);
            Log.repeat(TAG, "share no thread", "share: could not start its thread (" + share_logic.fail_text(e) + ")");
            return NO_THREAD;
        }
        Log.d(TAG, "share: started");
        return STARTED;
    }

    /** Stop the running share (Stop on the page, the person's Disconnect, the service ending). Never blocks: the
     *  loop sends its last message and closes within a read tick; a socket still opening is closed after 2 s. */
    public static void stop(String why) {
        final job j = current.get();
        if (j == null || j.stopped())
            return;
        j.stop.countDown();
        Log.d(TAG, "share: stop asked (" + why + ")");
        final Thread t = new Thread(() -> {
            try {
                if (!j.ended.await(2, TimeUnit.SECONDS))
                    close_hard(j); // a connect or handshake in progress: it throws now
            } catch (InterruptedException e) {
                close_hard(j);
            }
        }, "share_stop");
        t.setDaemon(true);
        try {
            t.start();
        } catch (Throwable e) {
            close_hard(j);
        }
    }

    public static boolean running() {
        return current.get() != null;
    }

    /** share_status's answer: the running share's state, else "off" with the consent. */
    public static JSONObject status(File dir) {
        final job j = current.get();
        final boolean consent = share_store.load(dir).consent;
        if (j == null)
            return share_logic.status_json("off", 0, 0, 0, 0, null, share_store.load(dir).name, null, consent);
        final shown s = j.shown.get();
        return share_logic.status_json(j.stopped() ? "stopping" : s.state, s.viewers, j.since_ms, j.sent.get(), j.dropped.get(),
                s.link, j.name, s.why.isEmpty() ? null : s.why, consent);
    }

    /** Wait the end of the running share (tests). */
    static boolean await_end(long ms) throws InterruptedException {
        final job j = current.get();
        return j == null || j.ended.await(ms, TimeUnit.MILLISECONDS);
    }

    // ---- the loop ----
    static void run(job j) {
        int fails = 0;
        try {
            while (!j.stopped()) {
                j.open_ns.set(null);
                try {
                    // a room this share was live in is not asked about again: one error answer at a reconnect had made a
                    // new room and a new key, and the link sent to people was dead (final 9 F2)
                    final String[] had = j.room.get();
                    final String[] r = had != null ? had : room(j);
                    final String link = NativeParser.share_link(r[0], r[2]);
                    j.shown.set(new shown("connecting", 0, link, ""));
                    serve(j, r, link);
                    fails = after_socket(j, fails);
                } catch (stopped_exception e) {
                    break;
                } catch (Throwable e) {
                    if (j.stopped())
                        break;
                    fails = after_socket(j, fails); // a reset is how most sockets end: its up time counts too
                    final String kind = share_logic.fail_text(e);
                    final shown s = j.shown.get();
                    j.shown.set(new shown("retry", 0, s.link, kind));
                    Log.repeat(TAG, "share fail", "share: failed (" + kind + "), trying again");
                }
                if (j.stopped())
                    break;
                final shown s = j.shown.get();
                j.shown.set(new shown("retry", 0, s.link, s.why));
                if (j.stop.await(share_logic.retry_ms(Math.max(1, fails)), TimeUnit.MILLISECONDS))
                    break;
            }
        } catch (InterruptedException e) {
            // the process is going: the share ends with it
        } finally {
            close_quietly(j.sock.get());
            Log.d(TAG, "share: ended | sent " + j.sent.get() + " | dropped " + j.dropped.get());
            current.compareAndSet(j, null);
            j.ended.countDown();
        }
    }

    /** The failure count after a pass; a socket that held STEADY_MS, however it ended, starts the backoff again. */
    static int after_socket(job j, int fails) {
        final Long open = j.open_ns.get();
        final long up_ms = open == null ? 0 : ms(open);
        if (up_ms >= share_logic.STEADY_MS)
            Log.repeat_reset("share fail");
        return share_logic.fails_after(fails, up_ms);
    }

    /** {room, pub, key}: the saved room while the relay knows it, else a new one (saved). */
    static String[] room(job j) throws IOException {
        final share_store.saved st = share_store.load(j.dir);
        if (st.has_room() && st.room != null && st.pub != null && st.key != null) {
            int status;
            try {
                status = http(j, "GET", share_logic.API + "/room/" + st.room).status;
            } catch (stopped_exception e) {
                throw e;
            } catch (IOException e) {
                status = -1; // no answer: keep it (live.js: a fetch that throws keeps the room; any non-OK answer does not)
            }
            if (share_logic.room_reuse(status)) {
                Log.d(TAG, "share: room reused");
                return new String[]{st.room, st.pub, st.key};
            }
            Log.d(TAG, "share: the saved room is gone - making a new one (a new link)");
        }
        final answer a = http(j, "POST", share_logic.API + "/room");
        final String[] rp = a.status == 200 ? share_logic.room_of(a.body) : null;
        if (rp == null)
            throw new IOException("room " + a.status);
        final byte[] k = new byte[16];
        RNG.nextBytes(k);
        final String key = Base64.getUrlEncoder().withoutPadding().encodeToString(k);
        share_store.update(j.dir, (s) -> share_store.with_room(s, rp[0], rp[1], key));
        Log.d(TAG, "share: room created");
        return new String[]{rp[0], rp[1], key};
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
            final String host = test_host != null ? test_host : share_logic.RELAY_HOST;
            final String req = method + " " + path + " HTTP/1.1\r\nHost: " + host + "\r\nOrigin: " + share_logic.ORIGIN
                    + "\r\nUser-Agent: BluetoothGNSS\r\nAccept: application/json\r\nContent-Type: application/json\r\n"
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
        final String host = th != null ? th : share_logic.RELAY_HOST;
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
                    if (w != 0 && share_logic.write_stuck(ms(w), ms(j.heard_ns.get()))) {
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

    /** Open the room's socket and serve it until it ends; how long it was up (ms). */
    static void serve(job j, String[] r, @Nullable String link) throws IOException {
        final String room = r[0], pub = r[1], key = r[2];
        final Socket s = open(j);
        final CountDownLatch over = new CountDownLatch(1);
        j.heard_ns.set(System.nanoTime());
        guard(j, over);
        try {
            final byte[] k16 = new byte[16];
            RNG.nextBytes(k16);
            final String host = test_host != null ? test_host : share_logic.RELAY_HOST;
            final OutputStream out = s.getOutputStream();
            put(j, out, ws_logic.handshake(host, share_logic.API + "/room/" + room + "/ws?role=pub&token=" + pub, k16, share_logic.ORIGIN)
                    .getBytes(StandardCharsets.US_ASCII));
            s.setSoTimeout(share_logic.CONNECT_MS);
            final InputStream in = new BufferedInputStream(s.getInputStream());
            final String why = ws_logic.handshake_error(line(in), headers(in), k16);
            if (why != null) {
                if (why.equals("status 404") || why.equals("status 403"))
                    j.room.set(null); // the relay does not know this room (or its token) any more: ask again
                throw new IOException("upgrade refused: " + why);
            }
            s.setSoTimeout(share_logic.READ_TICK_MS);
            final long up_ns = System.nanoTime();
            j.open_ns.set(up_ns);
            j.room.set(r);
            j.shown.set(new shown("live", 0, link, ""));
            Log.d(TAG, "share: socket open");
            final byte[] buf = new byte[share_logic.RECV_MAX + 16];
            int have = 0, viewers = 0;
            long last_msg = ms(up_ns), last_ping = last_msg, last_data = -1, last_hello = -1, last_track = -1, version = -1;
            long last_live = -1;
            final Map<String, Long> live_to = new HashMap<>(); // the viewers who have Live data open -> until when it is sent
            String last_extra = "";
            for (;;) {
                final long now = ms(up_ns);
                if (j.stopped()) {
                    send_end(j, out, key);
                    put(j, out, ws_logic.close_frame(1000, mask()));
                    throw new stopped_exception();
                }
                final int step = share_logic.sock_step(now, last_msg, last_ping);
                if (step == share_logic.SOCK_DEAD) {
                    Log.repeat(TAG, "share dead", "share: no answer from the relay for 30 s - reopening");
                    return;
                }
                if (step == share_logic.SOCK_PING) {
                    put(j, out, ws_logic.text_frame("{\"type\":\"ping\"}", mask()));
                    last_ping = now;
                }
                if (share_logic.hello_due(now, last_hello)) {
                    send_d(j, out, key, "hello", "*", "*", share_logic.hello_json(j.name), share_logic.SLOT_HELLO);
                    last_hello = now;
                }
                final long v = NativeParser.view_version();
                final share_logic.session sn = session_now();
                final boolean shares = share_logic.shares_session(sn.demo);
                final JSONObject extra = share_logic.extra_json(sn);
                final String extra_text = extra.toString();
                if (share_logic.data_due(now, last_data, v != version || !extra_text.equals(last_extra), viewers)) {
                    final String state = shares ? NativeParser.view_json() : null;
                    final long tail = share_logic.tail_after(state);
                    final String view = share_logic.with_tail(share_logic.view_for_share(state, extra), tail < 0 ? null : NativeParser.view_rows(1, tail));
                    if (view != null)
                        send_d(j, out, key, share_logic.KIND, share_logic.PACK_ID, j.name, view, share_logic.SLOT_DATA);
                    last_data = now;
                    last_extra = extra_text;
                    version = v;
                }
                if (shares && share_logic.track_due(now, last_track, viewers)) {
                    final String track = share_logic.track_for_share(NativeParser.view_rows(1, -1));
                    if (track != null)
                        send_d(j, out, key, share_logic.KIND_TRACK, share_logic.PACK_ID, j.name, track, null); // not kept by the relay
                    last_track = now;
                }
                // a DEMO shown here only: its lines are not for the viewers later either
                j.live_floor.accumulateAndGet(shares ? live_rows.private_to() : live_last(), Math::max);
                j.live_after.accumulateAndGet(j.live_floor.get(), Math::max);
                if (shares && share_logic.live_wanted(live_to, now) && viewers > 0 && (last_live < 0 || now - last_live >= share_logic.LIVE_MS)) {
                    final String rows = NativeParser.live_share(j.live_after.get(), j.live_floor.get(), share_logic.LIVE_BYTES);
                    final long last = share_logic.live_last_of(rows);
                    if (last > j.live_after.get()) {
                        // not kept by the relay; a single viewer's own, so the others do not pay for it
                        send_d(j, out, key, share_logic.KIND_LIVE, share_logic.PACK_ID, j.name, rows, null, share_logic.live_only(live_to));
                        j.live_after.set(last);
                    }
                    last_live = now;
                }
                int n;
                try {
                    n = in.read(buf, have, buf.length - have);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                if (n < 0) {
                    Log.repeat(TAG, "share closed", "share: the relay closed the socket - reopening");
                    return;
                }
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
                        Log.repeat(TAG, "share closed", "share: the relay closed the socket (" + ws_logic.close_code(f.payload) + ") - reopening");
                        put(j, out, ws_logic.close_frame(1000, mask()));
                        return;
                    } else if (f.opcode == ws_logic.OP_TEXT) {
                        final String msg = new String(f.payload, StandardCharsets.UTF_8);
                        final int ask = share_logic.live_ask(msg);
                        if (ask != share_logic.LIVE_NONE) {
                            if (ask == share_logic.LIVE_OPEN)
                                j.live_after.set(j.live_floor.get()); // what the last lines were, for the one who just opened it
                            share_logic.live_asked(live_to, share_logic.asker_of(msg), ms(up_ns));
                        }
                        final int vw = share_logic.viewers_of(msg);
                        if (vw >= 0 && vw != viewers) {
                            Log.d(TAG, "share: viewers " + vw);
                            if (vw > viewers)
                                last_track = -1; // the newcomer has no path yet
                            viewers = vw;
                            j.shown.set(new shown("live", vw, link, ""));
                            last_data = -1; // a new viewer has the retained copy; send the newest at once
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

    /** What the session is doing now, from the service; "idle" without one. A session between two states gives what it can. */
    static share_logic.session session_now() {
        final share_logic.session o = new share_logic.session();
        o.look = look.get();
        final bluetooth_gnss_service s = bluetooth_gnss_service.curInstance;
        if (s == null)
            return o;
        o.demo = s.demo_session();
        o.link = web_logic.link_state(true, s.is_bt_connected(), s.is_trying_bt_connect(), s.is_auto_reconnecting());
        o.label = s.get_connected_device_alias();
        final Map<String, Object> info = s.session_info();
        o.source = info.get("source") instanceof String t ? t : "bt";
        o.reconnect_secs = info.get("reconnect_secs") instanceof Number n ? n.intValue() : o.reconnect_secs;
        o.recording = Boolean.TRUE.equals(info.get("recording"));
        o.mock = info.get("mock");
        final Map<String, Object> al = alarm_shell.status(s);
        o.alarms = al.get("active");
        o.silenced = Boolean.TRUE.equals(al.get("silenced"));
        return o;
    }

    /** The number of the newest Live data line. */
    static long live_last() {
        return live_rows.last();
    }

    static long ms(long since_ns) {
        return (System.nanoTime() - since_ns) / 1_000_000L;
    }

    static void send_d(job j, OutputStream out, String key, String kind, String id, String name, String v_json, @Nullable String slot)
            throws IOException {
        send_d(j, out, key, kind, id, name, v_json, slot, null);
    }

    /** to: the one viewer it is for (the relay's id for it), null = all of them. */
    static void send_d(job j, OutputStream out, String key, String kind, String id, String name, String v_json, @Nullable String slot, @Nullable String to)
            throws IOException {
        final byte[] iv = new byte[12];
        RNG.nextBytes(iv);
        final String b = NativeParser.share_seal(key, iv, kind, id, name, v_json, (double) System.currentTimeMillis());
        if (b == null) {
            j.dropped.incrementAndGet(); // over the engine's PLAIN_MAX: the page shows the count (P46-O-b)
            Log.repeat(TAG, "share too big", "share: a view state over the share's size was not sent");
            return;
        }
        final String m = "{\"type\":\"d\",\"b\":\"" + b + (slot == null ? "" : "\",\"slot\":\"" + slot) + (to == null ? "" : "\",\"to\":\"" + to) + "\"}"; // b: base64, slot: ours, to: letters and digits (asker_of)
        if (m.length() > share_logic.SEND_MAX) {
            j.dropped.incrementAndGet();
            Log.repeat(TAG, "share too big", "share: a view state over the relay's message size was not sent");
            return;
        }
        put(j, out, ws_logic.text_frame(m, mask()));
        j.sent.incrementAndGet();
    }

    /** At a stop: the relay's kept copy of the view state becomes "sharing stopped" (no last position stays). */
    static void send_end(job j, OutputStream out, String key) {
        try {
            send_d(j, out, key, share_logic.KIND, share_logic.PACK_ID, j.name, "null", share_logic.SLOT_DATA);
        } catch (IOException e) {
            // the socket is going anyway; the relay keeps the last view state then (said in the warning)
        }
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
