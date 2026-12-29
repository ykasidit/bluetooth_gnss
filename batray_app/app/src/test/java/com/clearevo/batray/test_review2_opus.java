package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import com.clearevo.bluetooth_gnss.share_logic;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Review round 2 (Opus): one failing test per finding. */
public class test_review2_opus {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** A relay that asks for a proof and answers POST /room with `with` (a body that holds one) or `without`. */
    @SuppressWarnings("StaticAssignmentInConstructor") // the test points the app at this relay
    private static final class door implements AutoCloseable {
        final ServerSocket s = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        final AtomicInteger with = new AtomicInteger(), without = new AtomicInteger();

        door(int with_code, int without_code) throws IOException {
            final Thread t = new Thread(() -> {
                while (!s.isClosed()) {
                    try (Socket c = s.accept()) {
                        final InputStream in = new BufferedInputStream(c.getInputStream());
                        final String l = relay.line(in);
                        final String sent = new String(test_relay.exactly(in, Integer.parseInt(relay.headers(in).getOrDefault("content-length", "0"))), StandardCharsets.US_ASCII);
                        int code = 500;
                        String body = "{}";
                        if (l.startsWith("GET " + share_logic.API + "/attest ")) {
                            code = 200;
                            body = "{\"challenge\":\"AQID\"}";
                        } else if (l.startsWith("POST " + share_logic.API + "/room ")) {
                            final boolean p = sent.contains("proof");
                            (p ? with : without).incrementAndGet();
                            code = p ? with_code : without_code;
                            body = code == 200 ? "{\"room\":\"" + test_relay.ROOM + "\",\"pub\":\"" + test_relay.PUB + "\"}" : "{\"error\":\"no\"}";
                        }
                        c.getOutputStream().write(("HTTP/1.1 " + code + " x\r\nContent-Length: " + body.length() + "\r\n\r\n" + body).getBytes(StandardCharsets.US_ASCII));
                    } catch (IOException e) {
                        // the client went, or the end
                    }
                }
            });
            t.setDaemon(true);
            t.start();
            relay.test_host = "127.0.0.1";
            relay.test_port = s.getLocalPort();
        }

        @Override
        public void close() throws IOException {
            s.close();
            relay.test_host = null;
            relay.chip = null;
        }
    }

    /** P1. The relay makes no new room for hours (429: the day is used up, or this address is). Every try, one a minute,
     *  asks the chip for a new key; "tried once a share run" holds only for a room that exists. With a chip service that
     *  hangs, every try leaves one more thread standing in it. */
    @Test
    public void p1_a_relay_that_makes_no_room_does_not_have_the_chip_asked_at_every_try() throws Exception {
        final AtomicInteger asked = new AtomicInteger();
        try (door d = new door(429, 429)) {
            relay.chip = (q) -> {
                asked.incrementAndGet();
                return List.of(new byte[]{4, 5, 6});
            };
            final relay.job j = relay.start(tmp.getRoot(), "x", new test_relay().new now_source());
            try {
                for (int i = 0; i < 150 && d.with.get() + d.without.get() < 3; i++)
                    Thread.sleep(100);
                assertTrue("three tries", d.with.get() + d.without.get() >= 3);
                assertEquals("keys made by the chip in three tries, within its answer's 10 minutes", 1, asked.get());
            } finally {
                relay.stop(j);
                assertTrue(j.ended.await(5, TimeUnit.SECONDS));
            }
        }
    }

    /** P2. A body with a proof that the server (or what stands before it) does not digest must not keep the share from
     *  starting: a room without a proof is there for the asking. */
    @Test
    public void p2_a_proof_the_server_cannot_take_does_not_stop_the_share() throws Exception {
        try (door d = new door(500, 200)) {
            relay.chip = (q) -> List.of(new byte[]{4, 5, 6});
            final relay.job j = relay.start(tmp.getRoot(), "x", new test_relay().new now_source());
            try {
                for (int i = 0; i < 150 && d.with.get() < 3 && d.without.get() == 0; i++)
                    Thread.sleep(100);
                assertNotEquals("tries with the proof " + d.with.get() + ", without it", 0, d.without.get());
            } finally {
                relay.stop(j);
                assertTrue(j.ended.await(5, TimeUnit.SECONDS));
            }
        }
    }

    /** P3. The one try of a run that lasts months met a moment's trouble (the relay's 500 or 429, a cut, Google's list not
     *  answering, a phone just started that has no certificate yet): the next connection must try again. */
    @Test
    public void p3_a_moments_trouble_does_not_leave_the_phone_unproven_for_months() throws Exception {
        final test_relay r = new test_relay();
        r.tmp.create();
        r.begin();
        try {
            r.j = relay.start(r.dir(), "x", r.new now_source());
            test_link.until("a room", () -> r.sv.sockets.get() == 1);
            relay.stop(r.j);
            assertTrue(r.j.ended.await(5, TimeUnit.SECONDS));
            relay.chip = (q) -> List.of(new byte[]{4, 5, 6});
            r.j = relay.start(r.dir(), "x", r.new now_source()); // GET /attest: 500
            test_link.until("live", () -> r.sv.sockets.get() == 2);
            r.sv.asks = true;
            r.sv.open.get(1).close();
            for (int i = 0; i < 150 && r.sv.sockets.get() < 3; i++)
                Thread.sleep(100);
            assertEquals("the share came back", 3, r.sv.sockets.get());
            assertEquals("proofs sent by the new connection", 1, r.sv.proofs.get());
        } finally {
            relay.chip = null;
            r.end();
            r.tmp.delete();
        }
    }

    /** P4. The settings could not be read at the moment the watch started: nothing "goes on as before", there is no
     *  before. It has to be read again, not wait for somebody to change a setting. */
    @Test
    public void p4_a_failed_read_at_the_start_does_not_leave_nothing_watched() throws Exception {
        final File d = tmp.getRoot(), f = new File(d, store.FILE), good = new File(d, "good");
        assertTrue(store.update(d, (s) -> store.add_pack(s, "NMC", "AA:BB:CC:00:00:01")));
        Files.move(f.toPath(), good.toPath());
        Files.createSymbolicLink(f.toPath(), new File("/proc/self/mem").toPath()); // an I/O error
        final Context c = new ContextWrapper(null) {
            @Override
            public File getFilesDir() {
                return d;
            }
        };
        final watcher w = new watcher(c, new watcher.shell() {
            @Override
            public void language(String lang) {
            }

            @Override
            public void show(String title, String text) {
            }

            @Override
            public void alert(String key, String title, String text, boolean urgent) {
            }
        });
        w.thread.start();
        try {
            Thread.sleep(1500);
            assertTrue(w.links.isEmpty());
            Files.move(good.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
            for (int i = 0; i < 60 && w.links.isEmpty(); i++)
                Thread.sleep(100);
            assertTrue("alive", w.thread.isAlive());
            assertEquals("batteries watched 6 s after the settings can be read again", 1, w.links.size());
        } finally {
            w.end();
            w.thread.join(5000);
        }
    }

    /** P5. Round 1's O4, in the day files: a new BMS of the same model has the name of the one it replaced, and its chart
     *  shows the readings of the battery that is gone. */
    @Test
    public void p5_a_new_battery_does_not_get_the_chart_of_a_removed_one() throws Exception {
        final File d = tmp.getRoot();
        final long w = test_review1_opus.W;
        store.update(d, (s) -> store.add_pack(s, "JK_PB2A16S20P", "AA:BB:CC:00:00:01"));
        assertTrue(history.open(d));
        for (long t = w - 600_000; t < w; t += 3000)
            history.reading(name(d), test_rules.reading(90, 54, 3.4).toString(), t);
        store.update(d, (s) -> store.remove_pack(s, 0));
        store.update(d, (s) -> store.add_pack(s, "JK_PB2A16S20P", "AA:BB:CC:00:00:02"));
        assertEquals("another battery, never read, with a chart at 90 %", java.util.List.of(), test_rules.chart(name(d), w - 600_000, w, (String) core.ask("day_key", w - 1)));
    }

    /** P6. A name of nothing but what is taken out (a quote, a comma) leaves the battery without one. */
    @Test
    public void p6_a_battery_always_has_a_name() throws Exception {
        final File d = tmp.getRoot();
        store.update(d, (s) -> store.add_pack(s, "NMC", "AA:BB:CC:00:00:01"));
        store.update(d, (s) -> store.rename_pack(s, 0, "\""));
        assertNotEquals("", name(d));
    }

    private static String name(File d) throws Exception {
        final JSONObject p = store.packs(store.load(d)).getJSONObject(0);
        return p.getString("name");
    }
}
