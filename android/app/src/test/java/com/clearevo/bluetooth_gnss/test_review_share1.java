package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.junit.Test;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

// review_share1: tests that show a defect of the live share's sender.
public class test_review_share1 {
    static final String ROOM = "AAAAAAAAAAAAAAAAAAAAAA", PUB = "BBBBBBBBBBBBBBBBBBBBBB", KEY = "AAECAwQFBgcICQoLDA0ODw";

    /** A relay whose path dies: it upgrades, says one viewer watches, and then nothing goes through either way. */
    static void serve(Socket c, AtomicInteger upgrades) {
        try {
            final InputStream in = new BufferedInputStream(c.getInputStream(), 512);
            final String req = test_share.relay.line(in);
            final Map<String, String> h = new HashMap<>();
            for (String l = test_share.relay.line(in); !l.isEmpty(); l = test_share.relay.line(in))
                ws_logic.header_into(l, h);
            if (!req.contains("/ws?")) {
                c.getOutputStream().write("HTTP/1.1 200 X\r\nContent-Length: 2\r\n\r\n{}".getBytes(StandardCharsets.UTF_8));
                c.close();
                return;
            }
            c.getOutputStream().write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: "
                    + ws_logic.accept_of(Base64.getDecoder().decode(h.get("sec-websocket-key"))) + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            c.getOutputStream().write(test_share.server_frame(0x81, "{\"type\":\"status\",\"viewers\":1,\"live\":true}".getBytes(StandardCharsets.UTF_8)));
            c.getOutputStream().flush();
            upgrades.incrementAndGet();
        } catch (Exception e) {
            // the test ended it
        }
    }

    /**
     * The path to the relay dies without a close (a drive out of coverage) while someone watches: the sender must call the
     * socket dead after DEAD_MS 30 s and open another. The states of 30 s do not fit the socket's send buffer (a phone's is
     * tens of KB at one state a second), so the loop stands in write(), which SO_TIMEOUT does not bound, and never looks at
     * the clock again: the share stays "live" and silent until TCP itself gives up, minutes later.
     */
    @Test
    public void a_dead_path_is_noticed_in_30_s_also_when_the_send_buffer_is_full() throws Exception {
        assumeTrue("the engine over JNI (cargo build --release in rust/)", test_share.native_loaded());
        final File dir = Files.createTempDirectory("share1").toFile();
        final AtomicInteger upgrades = new AtomicInteger(), tick = new AtomicInteger();
        final List<Socket> socks = new CopyOnWriteArrayList<>();
        final var was = share_sender.look;
        try (ServerSocket ss = new ServerSocket()) {
            ss.setReceiveBufferSize(4096);
            ss.bind(new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            final Thread t = new Thread(() -> {
                try {
                    for (; ; ) {
                        final Socket c = ss.accept();
                        socks.add(c);
                        new Thread(() -> serve(c, upgrades)).start();
                    }
                } catch (Exception e) {
                    // closed
                }
            });
            t.setDaemon(true);
            t.start();
            share_sender.test_host = ss.getInetAddress().getHostAddress();
            share_sender.test_port = ss.getLocalPort();
            // a state that changes every second, of about 4 KB sealed, as while driving
            share_sender.look = () -> {
                final HashMap<String, String> m = new HashMap<>();
                for (String k : share_logic.LOOK_KEYS)
                    m.put(k, String.format("%0200d", tick.incrementAndGet()));
                return m;
            };
            share_store.update(dir, (x) -> share_store.with_room(share_store.with_consent(x, true), ROOM, PUB, KEY));
            assertEquals(share_sender.STARTED, share_sender.start(dir, "n"));
            assertTrue("premise: live", test_share.wait_for(() -> upgrades.get() == 1 && "live".equals(share_sender.status(dir).optString("state")), 10000));
            final share_sender.job j = share_sender.current.get();
            j.sock.get().setSendBufferSize(32 * 1024); // the kernel doubles it; loopback's own is megabytes, a phone's is not
            final long t0 = System.nanoTime();
            final boolean again = test_share.wait_for(() -> upgrades.get() >= 2, share_logic.DEAD_MS + share_logic.RETRY_MIN_MS + 8000);
            assertTrue("no new socket " + (System.nanoTime() - t0) / 1_000_000_000L + " s after the path died; the share says "
                    + share_sender.status(dir).optString("state") + ", messages written " + j.sent.get(), again);
        } finally {
            share_sender.stop("test end");
            share_sender.await_end(5000);
            share_sender.test_host = null;
            share_sender.look = was;
            for (Socket s : socks)
                s.close();
            for (File f : dir.listFiles())
                f.delete();
            dir.delete();
        }
    }
}
