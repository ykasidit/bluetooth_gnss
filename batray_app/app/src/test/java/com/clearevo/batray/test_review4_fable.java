package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

/** Review round 4 (Fable): the changes of 0.1.2 (f572603..1af7b29). One failing test per finding. */
public class test_review4_fable {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();
    final List<bms_link> all = new ArrayList<>();
    private ServerSocket s;

    @After
    public void end() throws Exception {
        for (final bms_link l : all)
            bms_link.stop(l);
        for (final bms_link l : all)
            assertTrue("the loop ends at stop", bms_link.await_end(l, 3000));
        if (s != null)
            s.close();
        relay.test_host = null;
    }

    // R4-1. The bound on the wait for the connect turn (round 3's R3-4, limits.turn_ms 60 s) is shorter than the turns
    // that healthy batteries can stand in front of one: a battery that is out of range or switched off holds the turn
    // for gatt_port.CONNECT_MS 20 s a try, and the turn is given in order of asking. With five batteries away (the hut's
    // breaker is off, the phone was carried to the house) the fifth waits 4 x 20 s = 80 s, gives up after 60, writes
    // "another battery's connect does not end" (untrue: each ended in 20 s) and connects BESIDE the one that has the
    // turn; from then on two and more connects run at once for as long as they are away. "Two batteries never connect
    // at the same time" is the rule the turn is for, and it now breaks exactly when the stack is busiest. Here: five
    // batteries whose connect fails after 20 s of the links' own clock (test_link.FAST).
    @Test
    public void r4_1_five_batteries_out_of_range_still_connect_one_at_a_time() throws Exception {
        final AtomicInteger open = new AtomicInteger(), most = new AtomicInteger(), tries = new AtomicInteger();
        final long connect_ms = 20_000 / test_link.FAST;
        for (int id = 1; id <= 5; id++) {
            final ble_port away = new ble_port() {
                @Override
                public void open(String addr, long gen, BlockingQueue<ev> out) throws IOException, InterruptedException {
                    most.accumulateAndGet(open.incrementAndGet(), Math::max);
                    try {
                        Thread.sleep(connect_ms);
                        tries.incrementAndGet();
                        throw new IOException("connect: no answer in 20 s");
                    } finally {
                        open.decrementAndGet();
                    }
                }

                @Override
                public void write(byte[] b) {
                }

                @Override
                public void close() {
                }
            };
            final bms_link l = new bms_link(id, id, "Bank " + id, "AA:BB:CC:00:00:0" + id, away, test_link.fast(), () -> System.nanoTime() / 1_000_000, (x, r, t) -> { });
            all.add(l);
            bms_link.start(l);
        }
        Thread.sleep(6000); // 4 min of the links' clock: every battery has had its turn more than once
        assertTrue("the premise: they were tried, " + tries.get(), tries.get() >= 8);
        assertEquals("connects at the same time, at most", 1, most.get());
    }

    // R4-2. A viewer's "Upload log" asks this phone for its log (log-req). With the log switched on and clearevo.com
    // answering, the page always gives an id back (app.js readerLogRequest: its own "log request from a viewer" line is
    // new, so there is always something to send). The app sends only whole NEW lines: when the log has none since the
    // last upload (a quiet phone between two 15-minute heartbeats; "log: a viewer asked" is a counted line, written the
    // 1st, 10th, 100th time only) round() returns without sending, no id is younger than 2 minutes, and the viewer is
    // told "upload failed" - its log then says "the reader could not upload its log (upload failed)" about a phone whose
    // log is on and whose uploads all arrived. Here: everything was sent before (log_at = the log's length).
    @Test
    public void r4_2_a_viewer_that_asks_a_quiet_phone_is_not_told_that_the_upload_failed() throws Exception {
        final ServerSocket sv = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        s = sv;
        final Thread t = new Thread(() -> {
            while (!sv.isClosed()) {
                try (Socket c = sv.accept()) {
                    final InputStream in = new BufferedInputStream(c.getInputStream());
                    relay.line(in);
                    test_relay.exactly(in, Integer.parseInt(relay.headers(in).getOrDefault("content-length", "0")));
                    c.getOutputStream().write("HTTP/1.1 200 x\r\nContent-Length: 12\r\n\r\n{\"id\":\"abc\"}".getBytes(StandardCharsets.US_ASCII));
                } catch (IOException e) {
                    // the end
                }
            }
        });
        t.setDaemon(true);
        t.start();
        relay.test_host = "127.0.0.1";
        relay.test_port = sv.getLocalPort();
        final File log = new File(tmp.getRoot(), "trace.txt");
        Files.write(log.toPath(), "one\ntwo\n".getBytes(StandardCharsets.UTF_8));
        assertTrue(store.update(tmp.getRoot(), (o) -> o.put("debug", true).put("log_at", log.length())));
        final log_upload u = new log_upload(tmp.getRoot(), log, () -> "BatRay v0.1.2 Android | Maker Model | Android 12 (API 31)", new test_relay().new now_source());
        u.on = true;
        u.start();
        try {
            final relay.job share = new relay.job(tmp.getRoot(), "x", new test_relay().new now_source());
            Thread.sleep(1200); // the loop's own first round found nothing new
            u.asked(share, "n1", "v4");
            test_link.until("an answer", () -> share.answers.size() == 1);
            final JSONObject v = (JSONObject) test_rules.val(java.util.Objects.requireNonNull(share.answers.poll()));
            assertEquals("the log is on and the server answers: " + v, "", v.optString("why"));
            assertEquals("abc", v.optString("id"));
        } finally {
            relay.stop(u.j);
            assertTrue(u.j.ended.await(2, java.util.concurrent.TimeUnit.SECONDS));
        }
    }
}
