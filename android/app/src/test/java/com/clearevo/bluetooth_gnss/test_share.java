package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.NativeParser;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// Sharing (batray_merge phase 6): the WebSocket codec, the pure share rules, the store, and the sender loop against
// a loopback relay that speaks the room protocol (relay room.rs / lib.rs: POST /room, GET /room/<id>, the pub socket,
// status, pong). The loop tests open the sealed messages with the engine through JNI (cargo build --release in rust/).
public class test_share {
    File dir, trace;
    relay r;

    @Before
    public void setup() throws Exception {
        Log.repeat_clear(); // "told once" is per process: another test class may have told it already
        dir = Files.createTempDirectory("share").toFile();
        trace = File.createTempFile("share_trace", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
    }

    @After
    public void tear() throws Exception {
        share_sender.stop("test end");
        assertTrue("the share ends", share_sender.await_end(5000));
        share_sender.test_host = null;
        if (r != null)
            r.close();
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        trace.delete();
        final File[] f = dir.listFiles();
        if (f != null)
            for (File x : f)
                x.delete();
        dir.delete();
    }

    static boolean native_loaded() {
        try {
            NativeParser.share_link("AAAAAAAAAAAAAAAAAAAAAA", "AAAAAAAAAAAAAAAAAAAAAA");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // ---- ws_logic ----

    static byte[] server_frame(int b0, byte[] payload) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(b0);
        final int n = payload.length;
        if (n < 126) {
            o.write(n);
        } else if (n <= 0xffff) {
            o.write(126);
            o.write(n >>> 8);
            o.write(n);
        } else {
            o.write(127);
            for (int i = 0; i < 8; i++)
                o.write((int) (((long) n) >>> (56 - 8 * i)));
        }
        o.write(payload, 0, n);
        return o.toByteArray();
    }

    static byte[] unmask(byte[] f) {
        int n = f[1] & 0x7f, hl = 2;
        if (n == 126) {
            n = ((f[2] & 0xff) << 8) | (f[3] & 0xff);
            hl = 4;
        } else if (n == 127) {
            n = 0;
            for (int i = 0; i < 8; i++)
                n = (n << 8) | (f[2 + i] & 0xff);
            hl = 10;
        }
        final byte[] p = new byte[n];
        for (int i = 0; i < n; i++)
            p[i] = (byte) (f[hl + 4 + i] ^ f[hl + (i & 3)]);
        return p;
    }

    @Test
    public void accept_key_is_rfc6455s_example() {
        final byte[] key = Base64.getDecoder().decode("dGhlIHNhbXBsZSBub25jZQ==");
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", ws_logic.accept_of(key));
        final Map<String, String> h = new HashMap<>();
        assertTrue(ws_logic.header_into("Upgrade: websocket", h));
        assertTrue(ws_logic.header_into("Connection: Upgrade", h));
        assertTrue(ws_logic.header_into("Sec-WebSocket-Accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", h));
        assertFalse(ws_logic.header_into("no colon", h));
        assertNull(ws_logic.handshake_error("HTTP/1.1 101 Switching Protocols", h, key));
        assertEquals("status 403", ws_logic.handshake_error("HTTP/1.1 403 Forbidden", h, key));
        assertEquals("not http", ws_logic.handshake_error("SSH-2.0", h, key));
        assertEquals("bad accept", ws_logic.handshake_error("HTTP/1.1 101 x", h, new byte[16]));
        final Map<String, String> ext = new HashMap<>(h);
        ext.put("sec-websocket-extensions", "permessage-deflate");
        assertEquals("extension not asked for", ws_logic.handshake_error("HTTP/1.1 101 x", ext, key));
        final Map<String, String> noup = new HashMap<>(h);
        noup.remove("upgrade");
        assertEquals("no upgrade", ws_logic.handshake_error("HTTP/1.1 101 x", noup, key));
        final String req = ws_logic.handshake("h", "/p?q", key, "https://o");
        assertTrue(req.startsWith("GET /p?q HTTP/1.1\r\n") && req.endsWith("\r\n\r\n"));
        assertTrue(req.contains("Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n") && req.contains("Origin: https://o\r\n"));
    }

    @Test
    public void client_frames_are_masked_and_sized_for_every_length_form() {
        final byte[] mask = {1, 2, 3, 4};
        for (int n : new int[]{0, 1, 125, 126, 127, 65535, 65536, 70000}) {
            final byte[] p = new byte[n];
            for (int i = 0; i < n; i++)
                p[i] = (byte) i;
            final byte[] f = ws_logic.frame(ws_logic.OP_TEXT, p, mask);
            assertEquals(0x81, f[0] & 0xff);
            assertTrue("mask bit", (f[1] & 0x80) != 0);
            assertEquals(n < 126 ? n : n <= 0xffff ? 126 : 127, f[1] & 0x7f);
            assertArrayEquals(p, unmask(f));
        }
        assertArrayEquals(new byte[]{0x03, (byte) 0xe8}, unmask(ws_logic.close_frame(1000, mask)));
        assertEquals(0x88, ws_logic.close_frame(1000, mask)[0] & 0xff);
    }

    @Test
    public void server_frames_parse_whole_partial_and_refused() {
        final byte[] p = "{\"type\":\"pong\"}".getBytes(StandardCharsets.UTF_8);
        final byte[] f = server_frame(0x81, p);
        for (int len = 0; len < f.length; len++)
            assertEquals("cut at " + len, ws_logic.parsed.NEED, ws_logic.parse(f, len, 1000).kind);
        final ws_logic.parsed ok = ws_logic.parse(f, f.length, 1000);
        assertEquals(ws_logic.parsed.FRAME, ok.kind);
        assertEquals(ws_logic.OP_TEXT, ok.opcode);
        assertEquals(f.length, ok.used);
        assertArrayEquals(p, ok.payload);
        // two in one read
        final byte[] two = new byte[f.length * 2];
        System.arraycopy(f, 0, two, 0, f.length);
        System.arraycopy(f, 0, two, f.length, f.length);
        assertEquals(f.length, ws_logic.parse(two, two.length, 1000).used);
        // big forms
        final byte[] big = new byte[70000];
        assertEquals(ws_logic.parsed.FRAME, ws_logic.parse(server_frame(0x82, big), 70000 + 10, 100000).kind);
        assertEquals(ws_logic.parsed.FRAME, ws_logic.parse(server_frame(0x81, new byte[300]), 304, 1000).kind);
        // refused
        assertEquals("frame over 100 bytes", ws_logic.parse(server_frame(0x82, big), 70010, 100).error);
        assertEquals("fragmented", ws_logic.parse(server_frame(0x01, p), 100, 1000).error);
        assertEquals("fragmented", ws_logic.parse(server_frame(0x80, p), 100, 1000).error);
        assertEquals("rsv bits", ws_logic.parse(server_frame(0xc1, p), 100, 1000).error);
        assertEquals("opcode 3", ws_logic.parse(server_frame(0x83, p), 100, 1000).error);
        assertEquals("control frame over 125 bytes", ws_logic.parse(server_frame(0x89, new byte[126]), 200, 1000).error);
        final byte[] masked = server_frame(0x81, p);
        masked[1] |= (byte) 0x80;
        assertEquals("masked frame from the server", ws_logic.parse(masked, masked.length, 1000).error);
        final byte[] neg = {(byte) 0x82, 127, (byte) 0x80, 0, 0, 0, 0, 0, 0, 0};
        assertEquals("length", ws_logic.parse(neg, 10, 1000).error);
        assertEquals(1000, ws_logic.close_code(new byte[]{0x03, (byte) 0xe8}));
        assertEquals(1005, ws_logic.close_code(new byte[0]));
    }

    // ---- share_logic ----

    @Test
    public void names_and_waits() {
        assertEquals("Bluetooth GNSS", share_logic.clean_name(null));
        assertEquals("Bluetooth GNSS", share_logic.clean_name(" \n\t "));
        assertEquals("My car", share_logic.clean_name("  My car "));
        assertEquals("a b", share_logic.clean_name("a\nb"));
        final String long_name = "車".repeat(60);
        assertEquals(40, share_logic.clean_name(long_name).codePointCount(0, share_logic.clean_name(long_name).length()));
        final String emoji = "\uD83D\uDE97".repeat(50); // a surrogate pair is never cut in two
        assertEquals(40, share_logic.clean_name(emoji).codePointCount(0, share_logic.clean_name(emoji).length()));
        assertEquals(4000, share_logic.retry_ms(0));
        assertEquals(4000, share_logic.retry_ms(1));
        assertEquals(8000, share_logic.retry_ms(2));
        assertEquals(32000, share_logic.retry_ms(4));
        assertEquals(60000, share_logic.retry_ms(5));
        assertEquals(60000, share_logic.retry_ms(1000));
        assertEquals(1, share_logic.fails_after(7, 60_000));
        assertEquals(8, share_logic.fails_after(7, 59_999));
    }

    @Test
    public void when_data_hello_and_pings_go() {
        assertTrue(share_logic.data_due(0, -1, false, 0));
        assertTrue(share_logic.data_due(1000, 0, true, 1));
        assertFalse(share_logic.data_due(999, 0, true, 1));
        assertFalse("unchanged with a viewer", share_logic.data_due(5000, 0, false, 1));
        assertTrue("unchanged, still every 10 s: the viewer must not call a quiet phone gone", share_logic.data_due(10000, 0, false, 1));
        assertFalse("no viewer: every 10 s", share_logic.data_due(9999, 0, true, 0));
        assertTrue(share_logic.data_due(10000, 0, false, 0));
        assertTrue(share_logic.hello_due(0, -1));
        assertFalse(share_logic.hello_due(9999, 0));
        assertTrue(share_logic.hello_due(10000, 0));
        assertEquals(share_logic.SOCK_WAIT, share_logic.sock_step(9999, 0, 0));
        assertEquals(share_logic.SOCK_PING, share_logic.sock_step(10000, 5000, 0));
        assertEquals(share_logic.SOCK_DEAD, share_logic.sock_step(30000, 0, 25000));
    }

    @Test
    public void relay_answers() {
        assertTrue(share_logic.room_reuse(200));
        assertTrue("no answer: keep it", share_logic.room_reuse(-1));
        assertTrue("any 2xx, as fetch's r.ok", share_logic.room_reuse(204));
        // review P46-O-c: live.js Publisher.start makes a new room on ANY answer that is not OK
        for (int st : new int[]{404, 400, 403, 429, 500, 503, 301, 100, 199, 300})
            assertFalse("status " + st, share_logic.room_reuse(st));
        final String[] rp = share_logic.room_of("{\"room\":\"AAAAAAAAAAAAAAAAAAAAAA\",\"pub\":\"BBBBBBBBBBBBBBBBBBBBBB\"}");
        assertNotNull(rp);
        assertEquals("AAAAAAAAAAAAAAAAAAAAAA", rp[0]);
        assertNull(share_logic.room_of("{\"room\":\"short\",\"pub\":\"BBBBBBBBBBBBBBBBBBBBBB\"}"));
        assertNull(share_logic.room_of("{\"error\":\"rooms are made from the BatRay page only\"}"));
        assertNull(share_logic.room_of("<html>"));
        assertEquals(2, share_logic.viewers_of("{\"type\":\"status\",\"viewers\":2,\"live\":true}"));
        assertEquals(-1, share_logic.viewers_of("{\"type\":\"pong\"}"));
        assertEquals(-1, share_logic.viewers_of("{\"type\":\"status\",\"viewers\":-3}"));
        assertEquals(-1, share_logic.viewers_of("{\"type\":\"hist-req\",\"from\":\"v1\"}"));
        assertEquals(-1, share_logic.viewers_of("garbage"));
    }

    @Test
    public void the_shared_view_state_leaves_out_hosts_accounts_and_files() throws Exception {
        for (String k : new String[]{"ntrip_host", "NTRIP_mountpoint", "caster", "logfile_csv", "rx_log_path", "bdaddr", "bt_addr",
                "user", "password", "tcp_host", "serial_path", "settings_url", "map_file"})
            assertTrue(k, share_logic.private_key(k));
        for (String k : new String[]{"lat", "lon", "ANY_alt", "n_sats", "hdop", "speed_kmh", "mock_location_set_accuracy", "ANY_fix_quality",
                "rx_model", "gst_rms", "used_prns", "ALL_GGA_count"})
            assertFalse(k, share_logic.private_key(k));
        final JSONObject plain = new JSONObject(share_logic.view_for_share("{\"view_v\":1,\"params\":{\"lat\":1.0,\"lon\":2.5}}"));
        assertEquals(1.0, plain.getJSONObject("params").getDouble("lat"), 0);
        assertEquals(2.5, plain.getJSONObject("params").getDouble("lon"), 0);
        final JSONObject out = new JSONObject(share_logic.view_for_share("{\"view_v\":1,\"params\":{\"lat\":1.5,\"logfile_csv\":\"x.csv\",\"ntrip_host\":\"h\"}}"));
        assertEquals(1.5, out.getJSONObject("params").getDouble("lat"), 0);
        assertFalse(out.getJSONObject("params").has("logfile_csv"));
        assertFalse(out.getJSONObject("params").has("ntrip_host"));
        assertNull(share_logic.view_for_share(null));
        assertNull(share_logic.view_for_share("{}"));
        assertNull(share_logic.view_for_share("not json"));
        assertNull(share_logic.view_for_share("{\"view_v\":0}"));
    }

    // ---- share_store ----

    @Test
    public void the_store_keeps_consent_only_as_a_stored_true() throws Exception {
        assertFalse(share_store.parse(null).consent);
        assertFalse(share_store.parse("junk").consent);
        assertFalse("a string is not a tick", share_store.parse("{\"consent\":\"true\"}").consent);
        assertFalse(share_store.parse("{\"consent\":1}").consent);
        assertFalse("agreed to a warning that named less: asked again", share_store.parse("{\"consent\":true}").consent);
        assertFalse("nor Live data", share_store.parse("{\"consent\":true,\"consent_v\":2}").consent);
        assertTrue(share_store.parse("{\"consent\":true,\"consent_v\":3}").consent);
        final String id = "AAAAAAAAAAAAAAAAAAAAAA";
        assertTrue(share_store.parse("{\"room\":\"" + id + "\",\"pub\":\"" + id + "\",\"key\":\"" + id + "\"}").has_room());
        assertFalse(share_store.parse("{\"room\":\"" + id + "\",\"pub\":\"x\",\"key\":\"" + id + "\"}").has_room());
        final share_store.saved s = share_store.with_room(share_store.with_name(share_store.with_consent(share_store.NONE, true), " Van "), id, id, id);
        final share_store.saved back = share_store.parse(share_store.text_of(s));
        assertTrue(back.consent);
        assertEquals("Van", back.name);
        assertEquals(id, back.key);
        assertFalse(share_store.load(dir).consent);
        assertTrue(share_store.update(dir, (x) -> share_store.with_consent(x, true)).consent);
        assertTrue(share_store.load(dir).consent);
        assertFalse(share_store.update(dir, (x) -> share_store.with_consent(x, false)).consent);
    }

    @Test
    public void the_consent_is_not_a_setting_a_file_or_link_can_carry() throws Exception {
        // the settings file, a link and managed configurations write Flutter's prefs (settingSpecs); the share's
        // consent lives in share.json only, so none of them can name it
        final File specs = new File("../../panels/settings-tables.js");
        assumeTrue("panels/settings-tables.js beside the app", specs.isFile());
        final String t = new String(Files.readAllBytes(specs.toPath()), StandardCharsets.UTF_8);
        assertFalse(t.contains("share_consent"));
        assertFalse(t.matches("(?s).*['\"]share_[a-z_]*['\"].*"));
    }

    @Test
    public void start_without_consent_is_refused() {
        assertEquals(share_sender.NO_CONSENT, share_sender.start(dir, "x"));
        assertFalse(share_sender.running());
        final JSONObject st = share_sender.status(dir);
        assertEquals("off", st.optString("state"));
        assertFalse(st.optBoolean("consent"));
        assertFalse(st.has("link"));
    }

    @Test
    public void calls_answer_as_the_page_expects() throws Exception {
        assertTrue(share_calls.handles("share_status"));
        assertFalse(share_calls.handles("prefs_all"));
        assertFalse(share_calls.handles(null));
        assertEquals("bad_args", share_calls.answer(dir, "share_consent", new JSONObject().put("agree", "yes")).optString("code"));
        assertEquals("no_consent", share_calls.answer(dir, "share_start", null).getJSONObject("value").optString("started"));
        assertTrue(share_calls.answer(dir, "share_consent", new JSONObject().put("agree", true)).optBoolean("ok"));
        assertTrue(share_calls.answer(dir, "share_status", null).getJSONObject("value").optBoolean("consent"));
        assertTrue(share_calls.answer(dir, "share_consent", new JSONObject().put("agree", false)).optBoolean("ok"));
        assertFalse(share_store.load(dir).consent);
        assertEquals("not_implemented", share_calls.answer(dir, "nope", null).optString("code"));
    }

    // ---- the loop, against a loopback relay ----

    static final String ROOM = "rRrRrRrRrRrRrRrRrRrRr1", PUB = "pPpPpPpPpPpPpPpPpPpPp2";

    /** The subset of the relay the publisher uses. One connection at a time, each on its own thread. */
    static final class relay {
        final ServerSocket ss;
        final List<String> requests = new CopyOnWriteArrayList<>(), origins = new CopyOnWriteArrayList<>();
        final List<String> texts = new CopyOnWriteArrayList<>();
        final AtomicInteger sockets = new AtomicInteger(), closes = new AtomicInteger();
        volatile int get_status = 200;
        volatile boolean get_garbage = false;
        volatile boolean answer_ws = true, cut_after_status = false;
        volatile OutputStream ws;

        /** A viewer's request as the relay passes it on. */
        void ask(String from, String nonce) throws Exception {
            ws.write(server_frame(0x81, ("{\"type\":\"log-req\",\"from\":\"" + from + "\",\"nonce\":\"" + nonce + "\"}").getBytes(StandardCharsets.UTF_8)));
            ws.flush();
        }

        List<JSONObject> live(String key) throws Exception {
            final List<JSONObject> out = new ArrayList<>();
            for (JSONObject e : envelopes(key, ""))
                if ("live".equals(e.optString("k")))
                    out.add(e.getJSONObject("v"));
            return out;
        }
        final List<Socket> open = Collections.synchronizedList(new ArrayList<>());
        final Thread t;

        relay() throws Exception {
            ss = new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
            t = new Thread(() -> {
                for (;;) {
                    try {
                        final Socket c = ss.accept();
                        open.add(c);
                        final Thread h = new Thread(() -> serve(c));
                        h.setDaemon(true);
                        h.start();
                    } catch (Exception e) {
                        return;
                    }
                }
            });
            t.setDaemon(true);
            t.start();
        }

        void close() throws Exception {
            ss.close();
            synchronized (open) {
                for (Socket s : open)
                    s.close();
            }
        }

        static String line(InputStream in) throws Exception {
            final StringBuilder b = new StringBuilder();
            for (int c; (c = in.read()) >= 0 && c != '\n'; )
                if (c != '\r')
                    b.append((char) c);
            return b.toString();
        }

        void serve(Socket c) {
            try {
                c.setSoTimeout(60000);
                final InputStream in = new BufferedInputStream(c.getInputStream());
                final OutputStream out = c.getOutputStream();
                final String req = line(in);
                requests.add(req);
                final Map<String, String> h = new HashMap<>();
                for (String l; !(l = line(in)).isEmpty(); )
                    ws_logic.header_into(l, h);
                origins.add(h.getOrDefault("origin", "-"));
                if (req.startsWith("POST /batray/api/room ")) {
                    final String body = "{\"room\":\"" + ROOM + "\",\"pub\":\"" + PUB + "\"}";
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n"
                            + Integer.toHexString(body.length()) + "\r\n" + body + "\r\n0\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                } else if (req.startsWith("GET /batray/api/room/") && !req.contains("/ws") && get_garbage) {
                    out.write("garbage\r\n\r\n".getBytes(StandardCharsets.UTF_8)); // not an answer: "no answer"
                } else if (req.startsWith("GET /batray/api/room/") && !req.contains("/ws")) {
                    out.write(("HTTP/1.1 " + get_status + " X\r\nContent-Length: 2\r\n\r\n{}").getBytes(StandardCharsets.UTF_8));
                } else if (req.startsWith("GET /batray/api/room/" + ROOM + "/ws?role=pub&token=" + PUB + " ")) {
                    if (!answer_ws) {
                        Thread.sleep(60000);
                        return;
                    }
                    sockets.incrementAndGet();
                    final String acc = ws_logic.accept_of(Base64.getDecoder().decode(h.getOrDefault("sec-websocket-key", "")));
                    out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: "
                            + acc + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                    out.write(server_frame(0x81, "{\"type\":\"status\",\"viewers\":1,\"live\":true}".getBytes(StandardCharsets.UTF_8)));
                    out.flush();
                    ws = out;
                    if (cut_after_status) {
                        Thread.sleep(300);
                        c.close();
                        return;
                    }
                    for (;;) {
                        final int b0 = in.read(), b1 = in.read();
                        if (b0 < 0 || b1 < 0)
                            return;
                        long n = b1 & 0x7f;
                        if (n == 126)
                            n = (in.read() << 8) | in.read();
                        else if (n == 127) {
                            n = 0;
                            for (int i = 0; i < 8; i++)
                                n = (n << 8) | in.read();
                        }
                        final byte[] m = new byte[4];
                        for (int i = 0; i < 4; i++)
                            m[i] = (byte) in.read();
                        final byte[] p = new byte[(int) n];
                        for (int i = 0; i < n; i++)
                            p[i] = (byte) (in.read() ^ m[i & 3]);
                        if ((b0 & 0x0f) == 8) {
                            closes.incrementAndGet();
                            return;
                        }
                        final String text = new String(p, StandardCharsets.UTF_8);
                        texts.add(text);
                        if (text.equals("{\"type\":\"ping\"}")) {
                            out.write(server_frame(0x81, "{\"type\":\"pong\"}".getBytes(StandardCharsets.UTF_8)));
                            out.flush();
                        }
                    }
                } else {
                    out.write("HTTP/1.1 404 X\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.UTF_8));
                }
                out.flush();
                c.close();
            } catch (Exception e) {
                // the test ended it
            }
        }

        List<JSONObject> envelopes(String key, String slot) throws Exception {
            final List<JSONObject> out = new ArrayList<>();
            for (String t : texts) {
                if (!t.contains("\"type\":\"d\""))
                    continue;
                final JSONObject m = new JSONObject(t);
                if (!slot.equals(m.optString("slot")))
                    continue;
                final String env = NativeParser.share_open(key, m.getString("b"));
                assertNotNull("opens with the link's key", env);
                out.add(new JSONObject(env));
            }
            return out;
        }
    }

    void use_relay() throws Exception {
        r = new relay();
        share_sender.test_host = "127.0.0.1";
        share_sender.test_port = r.ss.getLocalPort();
    }

    static boolean wait_for(java.util.function.BooleanSupplier c, long ms) throws InterruptedException {
        final long end = System.nanoTime() + ms * 1_000_000L;
        while (System.nanoTime() < end) {
            if (c.getAsBoolean())
                return true;
            Thread.sleep(20);
        }
        return c.getAsBoolean();
    }

    String trace_text() throws Exception {
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void a_share_creates_a_room_and_sends_sealed_view_state_and_hello_then_stops_cleanly() throws Exception {
        assumeTrue("the engine over JNI (cargo build --release in rust/)", native_loaded());
        use_relay();
        share_store.update(dir, (x) -> share_store.with_consent(x, true));
        assertEquals(share_sender.STARTED, share_sender.start(dir, " Field van "));
        assertEquals("the consent was for that start", share_sender.NO_CONSENT, share_sender.start(dir, "again"));
        share_store.update(dir, (x) -> share_store.with_consent(x, true));
        assertEquals(share_sender.BUSY, share_sender.start(dir, "again"));
        assertFalse(share_store.load(dir).consent);
        assertTrue("view state and hello sent", wait_for(() -> r.texts.stream().filter((t) -> t.contains("\"slot\":\"data0\"")).count() >= 1
                && r.texts.stream().anyMatch((t) -> t.contains("\"slot\":\"hello\"")), 5000));
        assertTrue(r.requests.get(0).startsWith("POST /batray/api/room "));
        for (String o : r.origins)
            assertEquals("the relay's own origin on every request", "https://www.clearevo.com", o);
        final share_store.saved st = share_store.load(dir);
        assertEquals(ROOM, st.room);
        assertEquals(PUB, st.pub);
        assertNotNull(st.key);
        final String key = st.key;
        final JSONObject env = r.envelopes(key, "data0").get(0);
        assertEquals("gnss", env.getString("k"));
        assertEquals("gnss", env.getJSONObject("p").getString("id"));
        assertEquals("Field van", env.getJSONObject("p").getString("name"));
        assertEquals(1, env.getJSONObject("v").getInt("view_v"));
        assertTrue(Math.abs(env.getDouble("t") - System.currentTimeMillis()) < 60_000);
        final JSONObject hello = r.envelopes(key, "hello").get(0);
        assertEquals("Field van", hello.getJSONObject("v").getString("channel"));
        // a wrong key opens nothing
        final JSONObject wire = new JSONObject(r.texts.stream().filter((t) -> t.contains("data0")).findFirst().orElse("{}"));
        assertNull(NativeParser.share_open("AAAAAAAAAAAAAAAAAAAAAA", wire.getString("b")));
        assertTrue(wait_for(() -> "live".equals(share_sender.status(dir).optString("state")) && share_sender.status(dir).optInt("viewers") == 1, 3000));
        final JSONObject s = share_sender.status(dir);
        assertEquals("https://www.clearevo.com/btgnss/?view=" + ROOM + "#k=" + key, s.optString("link"));
        assertEquals("Field van", s.optString("name"));
        // stop: the kept copy becomes "stopped", then a close frame
        final int before = r.texts.size();
        share_sender.stop("test");
        assertTrue(share_sender.await_end(3000));
        assertFalse(share_sender.running());
        assertTrue("a close frame", wait_for(() -> r.closes.get() == 1, 2000));
        final List<JSONObject> data = r.envelopes(key, "data0");
        assertTrue(r.texts.size() > before);
        assertTrue("the last view state is null: no last position stays at the relay", data.get(data.size() - 1).isNull("v"));
        assertEquals("off", share_sender.status(dir).optString("state"));
        // privacy: states and counts only
        final String tr = trace_text();
        assertTrue(tr, tr.contains("share: started") && tr.contains("share: socket open") && tr.contains("share: viewers 1") && tr.contains("share: ended"));
        for (String secret : new String[]{ROOM, PUB, key, "Field van", "/btgnss/"})
            assertFalse("trace has " + secret, tr.contains(secret));
    }

    @Test
    public void a_saved_room_is_reused_while_the_relay_knows_it_and_replaced_when_it_answers_404() throws Exception {
        assumeTrue(native_loaded());
        use_relay();
        final String old = "oOoOoOoOoOoOoOoOoOoOo3", okey = "AAECAwQFBgcICQoLDA0ODw";
        share_store.update(dir, (x) -> share_store.with_room(share_store.with_consent(x, true), ROOM, PUB, okey));
        assertEquals(share_sender.STARTED, share_sender.start(dir, null));
        assertTrue(wait_for(() -> r.sockets.get() == 1, 5000));
        assertEquals("GET /batray/api/room/" + ROOM + " HTTP/1.1", r.requests.get(0));
        assertFalse("no new room", r.requests.stream().anyMatch((q) -> q.startsWith("POST")));
        assertTrue(wait_for(() -> r.texts.stream().anyMatch((t) -> t.contains("data0")), 3000));
        assertEquals("gnss", r.envelopes(okey, "data0").get(0).getString("k"));
        share_sender.stop("test");
        assertTrue(share_sender.await_end(3000));
        // the relay forgot it: a new room and a new key
        r.requests.clear();
        r.get_status = 404;
        share_store.update(dir, (x) -> share_store.with_room(share_store.with_consent(x, true), old, PUB, okey));
        assertEquals(share_sender.STARTED, share_sender.start(dir, null));
        assertTrue(wait_for(() -> r.sockets.get() == 2, 5000));
        assertTrue(r.requests.get(1).startsWith("POST /batray/api/room "));
        final share_store.saved st = share_store.load(dir);
        assertEquals(ROOM, st.room);
        assertFalse("a new key with the new room", okey.equals(st.key));
    }

    @Test
    public void review_p46_oc_a_saved_room_is_replaced_on_500_and_429_and_kept_when_the_relay_gives_no_answer() throws Exception {
        assumeTrue(native_loaded());
        use_relay();
        final String okey = "AAECAwQFBgcICQoLDA0ODw";
        int sockets = 0;
        for (int st : new int[]{500, 429}) {
            r.requests.clear();
            r.get_status = st;
            share_store.update(dir, (x) -> share_store.with_room(share_store.with_consent(x, true), "oOoOoOoOoOoOoOoOoOoOo3", PUB, okey));
            assertEquals(share_sender.STARTED, share_sender.start(dir, null));
            final int want = ++sockets;
            assertTrue(wait_for(() -> r.sockets.get() == want, 5000));
            assertTrue(st + ": a new room (live.js: any answer that is not OK)", r.requests.stream().anyMatch((q) -> q.startsWith("POST /batray/api/room ")));
            assertFalse(st + ": a new key", okey.equals(share_store.load(dir).key));
            share_sender.stop("test");
            assertTrue(share_sender.await_end(3000));
        }
        // no answer (not HTTP): the saved room stays, as a fetch that throws
        r.requests.clear();
        r.get_status = 200;
        r.get_garbage = true;
        share_store.update(dir, (x) -> share_store.with_room(share_store.with_consent(x, true), ROOM, PUB, okey));
        assertEquals(share_sender.STARTED, share_sender.start(dir, null));
        final int want = ++sockets;
        assertTrue(wait_for(() -> r.sockets.get() == want, 5000));
        assertFalse("kept: no new room", r.requests.stream().anyMatch((q) -> q.startsWith("POST")));
        assertEquals(okey, share_store.load(dir).key);
    }

    @Test
    public void the_session_beside_the_view_names_the_receiver_and_never_a_network_address() throws Exception {
        final share_logic.session s = new share_logic.session();
        s.link = "connected";
        s.label = "Garmin GLO 2";
        s.reconnect_secs = 30;
        s.mock = new HashMap<>(Map.of("mock_send", true, "mock_lat_offset_meters", 0.0));
        s.alarms = new ArrayList<>(List.of(new HashMap<>(Map.of("id", "link", "text", "Receiver link lost"))));
        s.look = Map.of("len_unit", "ft", "ntrip_host", "caster.example");
        final JSONObject o = new JSONObject(share_logic.extra_json(s).toString());
        assertEquals("connected", o.getString("link"));
        assertEquals("Garmin GLO 2", o.getString("name"));
        assertEquals("maps are JSON objects, not text", true, o.getJSONObject("mock").getBoolean("mock_send"));
        assertEquals("link", o.getJSONArray("alarms").getJSONObject(0).getString("id"));
        assertEquals("ft", o.getJSONObject("look").getString("len_unit"));
        assertFalse("only the look", o.toString().contains("caster.example"));
        assertFalse(o.has("demo"));
        for (String[] c : new String[][]{{"tcp", "192.168.1.7:9001", "Network receiver"}, {"serial", "/dev/ttyS1", "Serial port"}, {"demo", "my_trip.nmea", ""}}) {
            s.source = c[0];
            s.label = c[1];
            final String t = share_logic.extra_json(s).toString();
            assertFalse(c[0] + ": " + t, t.contains(c[1]));
            assertEquals(c[2], new JSONObject(t).getString("name"));
        }
        s.demo = "sent";
        assertEquals("sent", share_logic.extra_json(s).getString("demo"));
        assertEquals("idle", share_sender.session_now().link);
    }

    @Test
    public void the_speed_unit_is_decided_on_the_phone_and_its_region_is_not_shared() {
        assertEquals("knots", share_logic.speed_unit_of("knots", "US"));
        assertEquals("mph", share_logic.speed_unit_of("auto", "us"));
        assertEquals("kmh", share_logic.speed_unit_of(null, "TH"));
        assertEquals("kmh", share_logic.speed_unit_of("auto", ""));
        assertFalse(share_logic.LOOK_KEYS.contains("country"));
    }

    @Test
    public void a_write_is_stuck_only_when_it_stands_and_the_relay_is_silent() {
        assertTrue(share_logic.write_stuck(5000, share_logic.DEAD_MS));
        assertFalse("a slow write while the relay answers", share_logic.write_stuck(60000, 11000));
        assertFalse("a write just begun", share_logic.write_stuck(10, 60000));
    }

    @Test
    public void the_path_is_thinned_under_the_size_and_keeps_its_gaps_and_its_newest_point() throws Exception {
        assertNull(share_logic.track_for_share(null));
        assertNull(share_logic.track_for_share("{}"));
        assertNull(share_logic.track_for_share("{\"rows\":[]}"));
        assertNull("broken rows", share_logic.track_for_share("{\"rows\":[[1]]}"));
        final org.json.JSONArray rows = new org.json.JSONArray();
        for (int i = 0; i < 3600; i++)
            rows.put(new org.json.JSONArray().put(-18.123456789 - i * 1e-4).put(-178.123456789).put(1766480000000L + i * 1000L).put(i == 0 || i == 1801));
        final String t = share_logic.track_for_share(new JSONObject().put("rows", rows).toString());
        assertNotNull(t);
        assertTrue("fits the share: " + t.length(), t.length() < 46 * 1024);
        final org.json.JSONArray out = new org.json.JSONArray(t);
        assertEquals(900, out.length());
        assertEquals(1766480000000L + 3599_000L, out.getJSONArray(899).getLong(2));
        int segs = 0;
        for (int i = 0; i < out.length(); i++)
            segs += out.getJSONArray(i).getBoolean(3) ? 1 : 0;
        assertEquals("both segments still start", 2, segs);
        assertTrue(share_logic.track_due(5, -1, 1));
        assertFalse("nobody watches", share_logic.track_due(5, -1, 0));
        assertFalse(share_logic.track_due(59_000, 0, 1));
        assertTrue(share_logic.track_due(60_000, 0, 1));
    }

    /** A view state as big as a busy receiver's: every param the parser can hold, many satellites with signals. */
    static String big_view() throws Exception {
        final JSONObject p = new JSONObject().put("lat", 13.75).put("lon", 100.5).put("speed_kmh", 3.2).put("mock_location_set_accuracy", 0.8)
                .put("n_sats", 31).put("ANY_alt", 12.5).put("hdop", 0.7).put("ANY_fix_quality", 4).put("ntrip_host", "caster.example")
                .put("logfile_csv", "2026-12-20_x_location.csv");
        for (int i = 0; i < 600; i++)
            p.put("GP_param_number_" + i, "a value of some length " + i);
        final org.json.JSONArray list = new org.json.JSONArray();
        for (int i = 0; i < 200; i++) {
            final org.json.JSONArray sigs = new org.json.JSONArray();
            for (int k = 0; k < 12; k++)
                sigs.put(new org.json.JSONArray().put(k + 1).put(30 + k));
            list.put(new JSONObject().put("sys", "GP").put("prn", i + 1).put("el", 45).put("az", 120).put("used", i % 2 == 0)
                    .put("cn0", 40).put("sigs", sigs).put("extra_field", "not drawn by the viewer"));
        }
        return new JSONObject().put("view_v", 1).put("params", p).put("sats", new JSONObject().put("list", list).put("other", "x"))
                .put("send", new JSONObject().put("state", "sent").put("values_live", true).put("fix_word_live", true))
                .put("mock_line", new JSONObject().put("kind", "sent").put("ago_s", 0.4)).put("position_live", true)
                .put("pos", new JSONObject().put("marker", new org.json.JSONArray().put(13.75).put(100.5)).put("track", "long"))
                .put("trip", new JSONObject().put("distance_m", 1234.5).put("moving_s", 600)).put("glance", "not read").toString();
    }

    @Test
    public void review_p46_ob_a_big_view_state_is_shared_as_what_the_viewer_draws_and_a_dropped_one_is_counted() throws Exception {
        assumeTrue(native_loaded());
        final String big = big_view();
        assertTrue("premise: over the engine's PLAIN_MAX 46 KB: " + big.length(), big.length() > 46 * 1024);
        final byte[] iv = new byte[12];
        final String key = "AAECAwQFBgcICQoLDA0ODw";
        assertNull("premise: the engine refuses to seal it", NativeParser.share_seal(key, iv, share_logic.KIND, share_logic.PACK_ID, "n", big, 1.0));
        final String sh = share_logic.view_for_share(big, null);
        assertNotNull(sh);
        assertTrue("shared form fits: " + sh.length(), sh.length() < 46 * 1024);
        assertNotNull("and seals", NativeParser.share_seal(key, iv, share_logic.KIND, share_logic.PACK_ID, "n", sh, 1.0));
        final JSONObject o = new JSONObject(sh);
        assertEquals(1, o.getInt("view_v"));
        assertEquals("sent", o.getJSONObject("send").getString("state"));
        assertEquals("sent", o.getJSONObject("mock_line").getString("kind"));
        assertTrue(o.getBoolean("position_live"));
        assertEquals(13.75, o.getJSONObject("pos").getJSONArray("marker").getDouble(0), 0);
        assertFalse("not the antenna's own position nor the rest of pos", o.getJSONObject("pos").has("track") || o.getJSONObject("pos").has("antenna"));
        assertEquals(1234.5, o.getJSONObject("trip").getDouble("distance_m"), 0);
        assertFalse(o.getJSONObject("trip").has("moving_s"));
        assertFalse(o.has("glance"));
        final JSONObject p = o.getJSONObject("params");
        for (String k : new String[]{"lat", "lon", "speed_kmh", "mock_location_set_accuracy", "n_sats", "ANY_alt", "hdop", "ANY_fix_quality"})
            assertTrue(k, p.has(k));
        for (String k : share_logic.VIEW_PARAMS)
            assertFalse(k + " is on the list and PRIVATE_KEY names it", share_logic.private_key(k));
        assertFalse(p.has("ntrip_host"));
        assertFalse(p.has("logfile_csv"));
        assertFalse(p.has("GP_param_number_0"));
        final org.json.JSONArray list = o.getJSONObject("sats").getJSONArray("list");
        assertEquals(share_logic.SATS_MAX, list.length());
        assertEquals(share_logic.SIGS_MAX, list.getJSONObject(0).getJSONArray("sigs").length());
        assertFalse(list.getJSONObject(0).has("extra_field"));
        assertEquals(45, list.getJSONObject(0).getInt("el"));
        // a message that still does not seal is counted, and share_status carries the count
        final share_sender.job j = new share_sender.job(dir, "n");
        share_sender.current.set(j);
        try {
            share_sender.send_d(j, new ByteArrayOutputStream(), key, share_logic.KIND, share_logic.PACK_ID, "n", big, share_logic.SLOT_DATA);
            assertEquals(1, j.dropped.get());
            assertEquals(0, j.sent.get());
            assertEquals(1, share_sender.status(dir).getInt("dropped"));
            assertTrue(trace_text().contains("share: a view state over the share's size was not sent"));
        } finally {
            j.stop.countDown();
            j.ended.countDown();
            share_sender.current.compareAndSet(j, null);
        }
    }

    @Test
    public void a_socket_the_relay_cuts_is_opened_again_after_the_wait() throws Exception {
        assumeTrue(native_loaded());
        use_relay();
        r.cut_after_status = true;
        share_store.update(dir, (x) -> share_store.with_consent(x, true));
        assertEquals(share_sender.STARTED, share_sender.start(dir, null));
        assertTrue(wait_for(() -> r.sockets.get() == 1, 5000));
        assertTrue(wait_for(() -> "retry".equals(share_sender.status(dir).optString("state")), 3000));
        assertTrue("again after 4 s", wait_for(() -> r.sockets.get() == 2, 8000));
        assertTrue(trace_text().contains("share: the relay closed the socket - reopening"));
    }

    @Test
    public void stop_while_the_relay_never_answers_the_upgrade_ends_within_seconds() throws Exception {
        assumeTrue(native_loaded());
        use_relay();
        r.answer_ws = false;
        share_store.update(dir, (x) -> share_store.with_consent(x, true));
        assertEquals(share_sender.STARTED, share_sender.start(dir, null));
        assertTrue(wait_for(() -> r.requests.stream().anyMatch((q) -> q.contains("/ws?")), 5000));
        final long t0 = System.nanoTime();
        share_sender.stop("test");
        assertTrue(share_sender.await_end(4000));
        assertTrue("ended in " + (System.nanoTime() - t0) / 1_000_000 + " ms", System.nanoTime() - t0 < TimeUnit.SECONDS.toNanos(4));
    }

    @Test
    public void a_relay_that_is_not_there_is_retried_quietly() throws Exception {
        use_relay();
        final int port = r.ss.getLocalPort();
        r.close();
        share_sender.test_port = port;
        share_store.update(dir, (x) -> share_store.with_consent(x, true));
        assertEquals(share_sender.STARTED, share_sender.start(dir, null));
        assertTrue(wait_for(() -> "retry".equals(share_sender.status(dir).optString("state")), 5000));
        assertTrue(share_sender.status(dir).optString("why").length() > 0);
        // the state is shown just before the line is written
        assertTrue(wait_for(() -> trace_has("share: failed ("), 3000));
    }

    static void feed(String body) {
        int c = 0;
        for (byte b : body.getBytes(StandardCharsets.US_ASCII))
            c ^= b;
        final byte[] l = String.format("$%s*%02X\r\n", body, c).getBytes(StandardCharsets.US_ASCII);
        NativeParser.feed_bytes(l, l.length, 0);
    }

    static List<String> texts_of(List<JSONObject> live) throws Exception {
        final List<String> out = new ArrayList<>();
        for (JSONObject v : live)
            for (int i = 0; i < v.getJSONArray("rows").length(); i++)
                out.add(v.getJSONArray("rows").getJSONArray(i).getString(4) + "|" + v.getJSONArray("rows").getJSONArray(i).getString(5));
        return out;
    }

    /** Owner, 2026-12-24: a viewer sees the live data. Only while one has it open, only lines from after the start. */
    @Test
    public void live_data_goes_out_while_a_viewer_asks_and_never_from_before_the_start() throws Exception {
        assumeTrue(native_loaded());
        use_relay();
        feed("GNGGA,000000.00,,,,,0,00,,,M,,M,,"); // before the share: stays on the phone
        share_store.update(dir, (x) -> share_store.with_consent(x, true));
        assertEquals(share_sender.STARTED, share_sender.start(dir, null));
        assertTrue(wait_for(() -> "live".equals(share_sender.status(dir).optString("state")), 5000));
        final String key = share_store.load(dir).key;
        feed("GNGGA,101500.00,1846.1234,N,09859.4321,E,1,09,0.80,312.3,M,-39.1,M,,");
        NativeParser.live_bytes(3, "$GNGGA,555,secretpos*00\r\n".getBytes(StandardCharsets.US_ASCII));
        Thread.sleep(1500);
        assertEquals("nobody has Live data open", 0, r.live(key).size());
        r.ask("v7", "hello"); // BatRay's own request: not ours
        Thread.sleep(1200);
        assertEquals(0, r.live(key).size());
        r.ask("v7", "live0");
        assertTrue(wait_for(() -> r.texts.stream().anyMatch((x) -> x.contains("\"to\":\"v7\"")), 3000));
        final List<String> got = texts_of(r.live(key));
        assertEquals(got.toString(), 2, got.size());
        assertTrue(got.get(0).startsWith("GNGGA|$GNGGA,101500.00"));
        assertEquals("sent to the caster: that it was, not what", "GNGGA|", got.get(1));
        feed("GNGGA,101501.00,1846.1234,N,09859.4321,E,1,09,0.80,312.4,M,-39.1,M,,");
        assertTrue(wait_for(() -> {
            try {
                return r.live(key).size() == 2;
            } catch (Exception e) {
                return false;
            }
        }, 3000));
        assertEquals("only the new line", 3, texts_of(r.live(key)).size());
        assertEquals(312.4, r.live(key).get(1).getJSONObject("vals").getDouble("alt"), 0);
        assertFalse("nothing new, nothing sent", wait_for(() -> {
            try {
                return r.live(key).size() > 2;
            } catch (Exception e) {
                return false;
            }
        }, 1500));
        final String tr = trace_text();
        assertTrue(tr, tr.contains("share: the person read the warning and accepted it (warning 3)"));
        assertFalse(tr.contains("GNGGA"));
    }

    @Test
    public void who_asked_for_live_data_and_for_how_long() {
        assertEquals(share_logic.LIVE_OPEN, share_logic.live_ask("{\"type\":\"log-req\",\"nonce\":\"live0\"}"));
        assertEquals(share_logic.LIVE_ON, share_logic.live_ask("{\"type\":\"log-req\",\"nonce\":\"live\"}"));
        for (String bad : new String[]{"", "x", "[]", "{\"type\":\"status\",\"nonce\":\"live\"}", "{\"type\":\"log-req\"}", "{\"type\":\"log-req\",\"nonce\":\"liver\"}"})
            assertEquals(bad, share_logic.LIVE_NONE, share_logic.live_ask(bad));
        assertEquals("v7", share_logic.asker_of("{\"from\":\"v7\"}"));
        assertEquals("", share_logic.asker_of("{\"from\":\"v\\\",\"}"));
        final Map<String, Long> to = new HashMap<>();
        assertFalse(share_logic.live_wanted(to, 0));
        share_logic.live_asked(to, "a", 1000);
        assertEquals("a", share_logic.live_only(to));
        share_logic.live_asked(to, "b", 20_000);
        assertNull("two: for all", share_logic.live_only(to));
        assertTrue(share_logic.live_wanted(to, 1000 + share_logic.LIVE_HOLD_MS));
        assertEquals("b", share_logic.live_only(to));
        assertFalse(share_logic.live_wanted(to, 20_000 + share_logic.LIVE_HOLD_MS));
        for (int i = 0; i < 1000; i++)
            share_logic.live_asked(to, "x" + i, 0);
        assertEquals(share_logic.ASKERS_MAX, to.size());
        final Map<String, Long> old = new HashMap<>(Map.of("", 1L));
        assertNull("the relay did not say who", share_logic.live_only(old));
    }

    boolean trace_has(String part) {
        try {
            return trace_text().contains(part);
        } catch (Exception e) {
            return false;
        }
    }

    /** Updates are not in step with the points (1.1 s against 1 s): each carries its last seconds' path. */
    @Test
    public void a_state_carries_the_points_since_the_last_ones() throws Exception {
        final String view = "{\"view_v\":1,\"track\":{\"n\":3,\"segments\":1,\"last\":[1.0,2.0,50000,false]},\"params\":{}}";
        assertEquals(40000, share_logic.tail_after(view));
        for (String none : new String[]{null, "", "{}", "{\"track\":{\"last\":null}}", "{\"track\":{\"last\":[1,2]}}"})
            assertEquals(-1, share_logic.tail_after(none));
        final String sh = share_logic.view_for_share(view);
        final String rows = "{\"rows\":[[1.0,2.0,48000,true],[1.0,2.0,49000,false],[1.0,2.0,50000,false],[1.0,2.0,51000,false]]}";
        final org.json.JSONArray tail = new JSONObject(share_logic.with_tail(sh, rows)).getJSONObject("track").getJSONArray("tail");
        assertEquals("up to the state's own newest point", 3, tail.length());
        assertTrue(tail.getJSONArray(0).getBoolean(3));
        for (String none : new String[]{null, "", "{}", "{\"rows\":[]}", "{\"rows\":[[1]]}"})
            assertEquals(sh, share_logic.with_tail(sh, none));
        assertNull(share_logic.with_tail(null, rows));
        final org.json.JSONArray many = new org.json.JSONArray();
        for (int i = 0; i < 500; i++)
            many.put(new org.json.JSONArray().put(1.0).put(2.0).put(i).put(false));
        assertEquals(share_logic.TAIL_MAX, new JSONObject(share_logic.with_tail(sh, new JSONObject().put("rows", many).toString())).getJSONObject("track").getJSONArray("tail").length());
    }
}
