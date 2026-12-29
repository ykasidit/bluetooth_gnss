package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** The log's upload against a loopback server: nothing before the person's yes, each line once, nothing lost by a failure. */
public class test_log_upload {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    static final String HEAD = "BatRay v0.1.1 Android | Maker Model | Android 12 (API 31)";
    final List<String> got = new CopyOnWriteArrayList<>();
    volatile int code = 200;
    private ServerSocket s;

    private log_upload begin() throws IOException {
        final ServerSocket sv = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        s = sv;
        final Thread t = new Thread(() -> {
            while (!sv.isClosed()) {
                try (Socket c = sv.accept()) {
                    final InputStream in = new BufferedInputStream(c.getInputStream());
                    assertEquals("POST /batray/api/log HTTP/1.1", relay.line(in));
                    final java.util.Map<String, String> h = relay.headers(in);
                    assertEquals("https://www.clearevo.com", h.get("origin"));
                    got.add(new String(test_relay.exactly(in, Integer.parseInt(h.getOrDefault("content-length", "0"))), StandardCharsets.UTF_8));
                    c.getOutputStream().write(("HTTP/1.1 " + code + " x\r\nContent-Length: 12\r\n\r\n{\"id\":\"abc\"}").getBytes(StandardCharsets.US_ASCII));
                } catch (IOException e) {
                    // the end
                }
            }
        });
        t.setDaemon(true);
        t.start();
        relay.test_host = "127.0.0.1";
        relay.test_port = sv.getLocalPort();
        return new log_upload(tmp.getRoot(), new File(tmp.getRoot(), "trace.txt"), () -> HEAD, new test_relay().new now_source());
    }

    @After
    public void end() throws IOException {
        if (s != null)
            s.close();
        relay.test_host = null;
    }

    private void add(log_upload u, String t) throws IOException {
        Files.write(u.log.toPath(), t.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private void debug(boolean on) throws Exception {
        assertTrue(shell_calls.change(tmp.getRoot(), "debug", new org.json.JSONObject().put("on", on)).getBoolean("ok"));
    }

    private static String body(String t) {
        return t.substring(t.indexOf("\n---\n") + 5);
    }

    @Test
    public void nothing_leaves_before_the_yes_and_each_line_leaves_once() throws Exception {
        final log_upload u = begin();
        add(u, "one\ntwo\n");
        u.round();
        assertEquals(0, got.size());
        debug(true);
        u.round();
        assertEquals(HEAD + "\n---\none\ntwo\n", got.get(0));
        u.round();
        assertEquals("nothing new, nothing sent", 1, got.size());
        add(u, "thr\u00e9e\nhalf a li");
        code = 500;
        u.round();
        assertTrue(u.why, u.why.contains("500") || !u.why.isEmpty());
        code = 200;
        add(u, "ne\n");
        u.round();
        assertEquals("what failed comes again, whole lines only", "thr\u00e9e\nhalf a line\n", body(got.get(2)));
        assertEquals("", u.why);
        debug(false);
        add(u, "after\n");
        u.round();
        assertEquals(3, got.size());
    }

    @Test
    public void a_long_backlog_is_cut_to_the_newest_whole_lines_and_a_log_started_again_is_read() throws Exception {
        final log_upload u = begin();
        final StringBuilder b = new StringBuilder();
        for (int i = 0; b.length() < 3 * log_upload.MOST; i++)
            b.append("line ").append(i).append(" \u00e9\u00e9\n");
        add(u, b.toString());
        debug(true);
        u.round();
        assertTrue(body(got.get(0)).length() <= log_upload.FIRST);
        assertTrue("starts with a whole line", body(got.get(0)).startsWith("line "));
        assertTrue(b.toString().endsWith(body(got.get(0))));
        Files.write(u.log.toPath(), "new log\n".getBytes(StandardCharsets.UTF_8));
        u.round();
        assertEquals("new log\n", body(got.get(1)));
        assertEquals(log_upload.MOST, 5L * log_upload.MOST - log_upload.from(5L * log_upload.MOST, 10));
    }

    @Test
    public void the_loop_sends_soon_after_the_switch_and_ends_at_once() throws Exception {
        final log_upload u = begin();
        add(u, "one\n");
        debug(true);
        u.on = true;
        u.start();
        test_link.until("sent", () -> got.size() == 1);
        assertFalse(u.j.stopped());
        relay.stop(u.j);
        assertTrue(u.j.ended.await(2, java.util.concurrent.TimeUnit.SECONDS));
    }

    /** A viewer's "Upload log" brings this phone's, as from the page: only while the person has it on, once in 2 minutes. */
    @Test
    public void a_viewer_that_asks_gets_the_uploads_id_and_never_switches_it_on() throws Exception {
        assertEquals("n1 v4", String.join(" ", java.util.Objects.requireNonNull(relay_logic.log_asked("{\"type\":\"log-req\",\"from\":\"v4\",\"nonce\":\"n1\"}"))));
        for (final String bad : new String[]{"{\"type\":\"log-req\"}", "{\"type\":\"log-req\",\"from\":\"v\\\"4\",\"nonce\":\"n\"}", "log-req", "{\"type\":\"status\",\"x\":\"log-req\"}"})
            assertTrue(bad, relay_logic.log_asked(bad) == null);
        final log_upload u = begin();
        add(u, "one\n");
        u.start();
        final relay.job share = new relay.job(tmp.getRoot(), "x", new test_relay().new now_source());
        u.asked(share, "n1", "v4");
        test_link.until("told", () -> share.answers.size() == 1);
        relay_logic.out o = java.util.Objects.requireNonNull(share.answers.poll());
        assertEquals("v4", o.to);
        assertTrue(o.value, o.value.contains("\"why\":\"off\"") && o.value.contains("\"id\":null"));
        assertEquals(0, got.size());
        debug(true);
        u.on = true;
        u.asked(share, "n2", "v5");
        test_link.until("told", () -> share.answers.size() == 1);
        o = java.util.Objects.requireNonNull(share.answers.poll());
        assertTrue(o.value, o.value.contains("\"id\":\"abc\"") && o.value.contains("n2"));
        relay.stop(u.j);
        assertTrue(u.j.ended.await(2, java.util.concurrent.TimeUnit.SECONDS));
    }
}
