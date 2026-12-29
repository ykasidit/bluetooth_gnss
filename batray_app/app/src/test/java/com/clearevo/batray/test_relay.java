package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.clearevo.bluetooth_gnss.ws_logic;
import com.clearevo.libbluetooth_gnss_service.Log;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** The sender against a loopback relay that speaks the room protocol; the messages are opened with Java's own AES. */
public class test_relay {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    static final String ROOM = "RRRRRRRRRRRRRRRRRRRRRR", PUB = "PPPPPPPPPPPPPPPPPPPPPP";

    /** POST /room, GET /room/<id>, the socket. `status` = the answer to GET; `end` = a close code sent after the first messages. */
    final class server extends Thread {
        final ServerSocket s = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        final AtomicInteger made = new AtomicInteger(), sockets = new AtomicInteger(), proofs = new AtomicInteger();
        final List<JSONObject> got = new CopyOnWriteArrayList<>();
        final List<Socket> open = new CopyOnWriteArrayList<>();
        volatile int status = 200, end = 0;
        volatile boolean asks;

        server() throws IOException {
            setDaemon(true);
        }

        @Override
        public void run() {
            try {
                for (;;) {
                    final Socket c = s.accept();
                    final Thread t = new Thread(() -> {
                        try {
                            serve(c);
                        } catch (Exception e) {
                            // the client went
                        }
                    });
                    t.setDaemon(true);
                    t.start();
                }
            } catch (IOException e) {
                // closed
            }
        }

        private void answer(Socket c, int code, String body) throws IOException {
            c.getOutputStream().write(("HTTP/1.1 " + code + " x\r\nContent-Length: " + body.length() + "\r\n\r\n" + body).getBytes(StandardCharsets.UTF_8));
            c.close();
        }

        void serve(Socket c) throws Exception {
            final InputStream in = new BufferedInputStream(c.getInputStream());
            final String l = relay.line(in);
            final java.util.Map<String, String> h = relay.headers(in);
            final String sent = new String(exactly(in, Integer.parseInt(h.getOrDefault("content-length", "0"))), StandardCharsets.US_ASCII);
            final String ok = "\"proven\":" + (sent.contains("AQID") && sent.contains("BAUG"));
            if (l.startsWith("GET /batray/api/attest ") && asks) {
                answer(c, 200, "{\"challenge\":\"AQID\"}");
            } else if (l.startsWith("POST /batray/api/room/" + ROOM + "/proof?token=" + PUB + " ")) {
                proofs.incrementAndGet();
                answer(c, 200, "{" + ok + "}");
            } else if (l.startsWith("POST /batray/api/room ")) {
                answer(c, 200, "{\"room\":\"" + ROOM + "\",\"pub\":\"" + PUB + "\"," + ok + "}");
                made.incrementAndGet();
            } else if (l.startsWith("GET /batray/api/room/" + ROOM + " ")) {
                answer(c, status, status == 404 ? "{\"error\":\"no such room\"}" : "{}");
            } else if (l.startsWith("GET /batray/api/room/" + ROOM + "/ws?role=pub&token=" + PUB + " ")) {
                assertEquals("https://www.clearevo.com", h.get("origin"));
                c.getOutputStream().write(("HTTP/1.1 101 x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: "
                        + accept(h.get("sec-websocket-key")) + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                open.add(c);
                sockets.incrementAndGet();
                say(c, "{\"type\":\"status\",\"viewers\":2,\"live\":true}");
                while (true) {
                    final byte[] m = frame(in);
                    if (m == null)
                        continue;
                    final JSONObject o = new JSONObject(new String(m, StandardCharsets.UTF_8));
                    if (o.getString("type").equals("ping"))
                        say(c, "{\"type\":\"pong\"}");
                    else
                        got.add(o);
                    if (end != 0 && o.optString("slot").equals("status")) {
                        c.getOutputStream().write(new byte[]{(byte) 0x88, 2, (byte) (end >> 8), (byte) end});
                        return;
                    }
                }
            } else {
                answer(c, 500, "{}");
            }
        }

        void say(Socket c, String t) throws IOException {
            final byte[] b = t.getBytes(StandardCharsets.UTF_8);
            final byte[] f = new byte[b.length + 2];
            f[0] = (byte) 0x81;
            f[1] = (byte) b.length;
            System.arraycopy(b, 0, f, 2, b.length);
            c.getOutputStream().write(f);
        }

        String accept(String key) {
            return ws_logic.accept_of(Base64.getDecoder().decode(key));
        }
    }

    static byte[] exactly(InputStream in, int n) throws IOException {
        final byte[] b = in.readNBytes(n);
        if (b.length < n)
            throw new IOException("end");
        return b;
    }

    static byte[] frame(InputStream in) throws IOException {
        final byte[] h = exactly(in, 2);
        int n = h[1] & 0x7f;
        if (n == 126) {
            final byte[] x = exactly(in, 2);
            n = ((x[0] & 0xff) << 8) | (x[1] & 0xff);
        }
        final byte[] k = exactly(in, 4), b = exactly(in, n);
        for (int i = 0; i < n; i++)
            b[i] ^= k[i % 4];
        return (h[0] & 15) == 1 ? b : null;
    }

    static JSONObject open(String key, JSONObject m) throws Exception {
        final byte[] b = Base64.getDecoder().decode(m.getString("b"));
        final Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(Base64.getUrlDecoder().decode(key), "AES"), new GCMParameterSpec(128, b, 0, 12));
        return new JSONObject(new String(c.doFinal(b, 12, b.length - 12), StandardCharsets.UTF_8));
    }

    final class now_source implements relay.source {
        @Override
        public List<relay_logic.pack> packs() {
            return List.of(new relay_logic.pack(0, 0, "NMC", true, "{\"ok\":true,\"soc\":55,\"packV\":51.8,\"current\":-10}", null, null, System.currentTimeMillis(), 0, 0));
        }

        @Override
        public relay_logic.phone phone() {
            return test_rules.PH;
        }
    }

    server sv;
    relay.job j;
    File trace;

    @Before
    public void begin() throws Exception {
        sv = new server();
        sv.start();
        relay.test_host = "127.0.0.1";
        relay.test_port = sv.s.getLocalPort();
        trace = tmp.newFile("trace.txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace);
    }

    @After
    public void end() throws Exception {
        if (j != null) {
            relay.stop(j);
            assertTrue("ends", j.ended.await(5, TimeUnit.SECONDS));
        }
        relay.test_host = null;
        sv.s.close();
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
    }

    File dir() {
        return tmp.getRoot();
    }

    @Test
    public void a_viewer_can_read_it_and_the_log_tells_no_secret() throws Exception {
        j = relay.start(dir(), "Sea hut", new now_source());
        test_link.until("messages", () -> sv.got.stream().filter((o) -> o.optString("slot").equals("data0")).count() >= 2);
        final String key = store.share(store.load(dir())).getString("key");
        for (final JSONObject m : sv.got) {
            final JSONObject e = open(key, m);
            assertEquals(m.getString("slot").replaceAll("[0-9]", ""), e.getString("k"));
            assertTrue(Math.abs(e.getLong("t") - System.currentTimeMillis()) < 10_000);
            if (e.getString("k").equals("data"))
                assertEquals(55, e.getJSONObject("v").getInt("soc"));
            if (e.getString("k").equals("packs"))
                assertEquals("android-0", e.getJSONArray("v").getJSONObject(0).getString("id"));
        }
        test_link.until("viewers", () -> j.shown.get().viewers == 2);
        final String t = new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
        assertTrue(t, t.contains("room created"));
        for (final String secret : new String[]{ROOM, PUB, key, "Sea hut"})
            assertFalse("in the log: " + secret, t.contains(secret));
    }

    @Test
    public void the_link_stays_after_a_restart_and_through_server_errors() throws Exception {
        j = relay.start(dir(), "x", new now_source());
        test_link.until("live", () -> sv.sockets.get() == 1);
        final String key = store.share(store.load(dir())).getString("key");
        relay.stop(j);
        assertTrue(j.ended.await(5, TimeUnit.SECONDS));
        for (final int s : new int[]{200, 500, 429}) {
            sv.status = s;
            final int n = sv.sockets.get();
            j = relay.start(dir(), "x", new now_source());
            test_link.until("live again " + s, () -> sv.sockets.get() == n + 1);
            relay.stop(j);
            assertTrue(j.ended.await(5, TimeUnit.SECONDS));
        }
        assertEquals("one room for good", 1, sv.made.get());
        assertEquals(key, store.share(store.load(dir())).getString("key"));
        sv.status = 404;
        final int n = sv.sockets.get();
        j = relay.start(dir(), "x", new now_source());
        test_link.until("a new room", () -> sv.sockets.get() == n + 1);
        assertEquals(2, sv.made.get());
    }

    @Test
    public void it_comes_back_after_a_cut_but_does_not_fight_another_reader() throws Exception {
        j = relay.start(dir(), "x", new now_source());
        test_link.until("live", () -> sv.sockets.get() == 1);
        sv.open.get(0).close();
        test_link.until("again", () -> sv.sockets.get() == 2 || !j.shown.get().state.equals("live"));
        for (int i = 0; i < 3 && sv.sockets.get() < 2; i++)
            Thread.sleep(2000);
        assertEquals(2, sv.sockets.get());
        sv.end = 4000;
        sv.open.get(1).close();
        for (int i = 0; i < 50 && !j.shown.get().state.equals("replaced"); i++)
            Thread.sleep(200);
        assertEquals("replaced", j.shown.get().state);
        Thread.sleep(500);
        assertEquals(3, sv.sockets.get());
    }

    private boolean run_with(java.util.function.Function<byte[], List<byte[]>> chip) throws Exception {
        relay.chip = chip;
        try {
            final int n = sv.sockets.get();
            j = relay.start(dir(), "x", new now_source());
            test_link.until("live", () -> sv.sockets.get() > n);
            relay.stop(j);
            assertTrue(j.ended.await(5, TimeUnit.SECONDS));
            return store.share(store.load(dir())).optBoolean("proven");
        } finally {
            relay.chip = null;
        }
    }

    /** The proof goes with the new room; a room from before it is proven later, once, and stays the same room. A phone that
     *  cannot, a chip that throws and a relay that does not ask share all the same, and only the first two are told. */
    @Test
    public void the_phone_proves_itself_and_a_phone_that_cannot_shares_all_the_same() throws Exception {
        assertFalse("a relay that does not ask", run_with((q) -> List.of(new byte[]{4, 5, 6})));
        final JSONObject before = store.share(store.load(dir()));
        assertEquals("", before.getString("unproven"));
        sv.asks = true;
        assertFalse(run_with((q) -> List.of()));
        assertTrue(store.share(store.load(dir())).getString("unproven").contains("security chip"));
        assertFalse(run_with((q) -> {
            throw new IllegalStateException("test: the chip fails");
        }));
        assertEquals("nothing to send", 0, sv.proofs.get());
        assertTrue(run_with((q) -> List.of(new byte[]{4, 5, 6})));
        assertTrue(run_with((q) -> List.of()));
        final JSONObject after = store.share(store.load(dir()));
        assertEquals("one room for good", 1, sv.made.get());
        assertEquals(before.getString("key"), after.getString("key"));
        assertEquals("", after.getString("unproven"));
        assertEquals("a proven room is not asked again", 1, sv.proofs.get());
    }
}
