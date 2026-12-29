package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.clearevo.bluetooth_gnss.ws_logic;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.zip.GZIPInputStream;

/** Review 5 (Opus): about a week in a minute. Three batteries through the real loops into the real store, the clock 12 s
 *  further at every reading; links drop, the process is "killed" between two writes, the internet goes, and one viewer
 *  keeps a copy as the page does (live rows, and asks for what it lacks). At the end: the files hold exactly what was
 *  stored, no number was given twice, the viewer's copy is the same, and memory and threads are what they were. */
public class test_review5_opus_run {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    static final long RUN_MS = Long.getLong("review5.run_ms", 50_000), STEP_MS = 12_000, T0 = 1_798_495_200_000L; // 2026-12-28 22:00 UTC
    static final String ROOM = "RRRRRRRRRRRRRRRRRRRRRR", PUB = "PPPPPPPPPPPPPPPPPPPPPP";

    static final class given {
        final int what;          // the row's content
        volatile boolean stored; // a flush that began after it came back well
        volatile boolean killed; // it waited when the process died

        given(int what) {
            this.what = what;
        }
    }

    static String day(JSONObject r) throws JSONException {
        return java.time.Instant.ofEpochMilli(r.getLong("t")).toString().substring(0, 10);
    }

    static int what(JSONObject r) throws JSONException {
        return (r.getLong("t") + "|" + r.getString("p") + "|" + r.optDouble("soc") + "|" + r.optDouble("v") + "|" + r.optDouble("i") + "|" + r.optJSONArray("c")).hashCode();
    }

    final AtomicReference<Throwable> wrong = new AtomicReference<>();

    void check(boolean ok, String text) {
        if (!ok)
            wrong.compareAndSet(null, new AssertionError(text));
    }

    /** One viewer behind a relay on the loopback. */
    final class viewer extends Thread {
        final ServerSocket s = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        final Map<String, Map<Long, Integer>> copy = new ConcurrentHashMap<>();
        final Map<String, Long> contig = new ConcurrentHashMap<>();
        final Map<String, TreeMap<Integer, byte[]>> parts = new ConcurrentHashMap<>();
        final AtomicReference<Socket> now = new AtomicReference<>();
        final AtomicLong sockets = new AtomicLong(), files = new AtomicLong(), live = new AtomicLong();
        final File dir;

        viewer(File dir) throws IOException {
            this.dir = dir;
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
                        } catch (IOException e) {
                            // a cut line
                        } catch (Throwable e) {
                            wrong.compareAndSet(null, e);
                        }
                    });
                    t.setDaemon(true);
                    t.start();
                }
            } catch (IOException e) {
                // the end
            }
        }

        void say(Socket c, String t) throws IOException {
            final byte[] b = t.getBytes(StandardCharsets.UTF_8);
            final ByteArrayOutputStream f = new ByteArrayOutputStream();
            f.write(0x81);
            if (b.length < 126) {
                f.write(b.length);
            } else {
                f.write(126);
                f.write(b.length >> 8);
                f.write(b.length & 255);
            }
            f.write(b);
            synchronized (this) {
                c.getOutputStream().write(f.toByteArray());
            }
        }

        void ask() throws IOException, JSONException {
            final Socket c = now.get();
            if (c == null)
                return;
            final JSONArray have = new JSONArray();
            for (final Map.Entry<String, Map<Long, Integer>> d : copy.entrySet())
                have.put(new JSONObject().put("day", d.getKey()).put("rows", d.getValue().size()).put("contig", contig.getOrDefault(d.getKey(), 0L)).put("maxId", d.getValue().keySet().stream().mapToLong((x) -> x).max().orElse(0)));
            say(c, new JSONObject().put("type", "hist-req").put("from", "v1").put("have", have).toString());
        }

        void serve(Socket c) throws Exception {
            final InputStream in = new BufferedInputStream(c.getInputStream());
            final OutputStream o = c.getOutputStream();
            final String l = relay.line(in);
            final Map<String, String> h = relay.headers(in);
            if (!l.contains("/ws?")) {
                final String a = l.startsWith("POST /batray/api/room ") ? "{\"room\":\"" + ROOM + "\",\"pub\":\"" + PUB + "\"}" : "{}";
                o.write(("HTTP/1.1 200 x\r\nContent-Length: " + a.length() + "\r\n\r\n" + a).getBytes(StandardCharsets.UTF_8));
                c.close();
                return;
            }
            o.write(("HTTP/1.1 101 x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + ws_logic.accept_of(Base64.getDecoder().decode(h.get("sec-websocket-key"))) + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            sockets.incrementAndGet();
            parts.clear();
            now.set(c);
            say(c, "{\"type\":\"status\",\"viewers\":1,\"live\":true}");
            final String key = store.share(store.load(dir)).getString("key");
            for (;;) {
                final byte[] m = test_relay.frame(in);
                if (m == null)
                    continue;
                final JSONObject e = new JSONObject(new String(m, StandardCharsets.UTF_8));
                if (e.getString("type").equals("ping"))
                    say(c, "{\"type\":\"pong\"}");
                else
                    take(test_relay.open(key, e));
            }
        }

        void row(JSONObject r, String from) throws JSONException {
            final String d = day(r);
            final Integer old = copy.computeIfAbsent(d, (x) -> new ConcurrentHashMap<>()).put(r.getLong("id"), what(r));
            check(old == null || old == what(r), "the viewer has two rows " + d + " " + r.getLong("id") + " (" + from + ")");
        }

        void take(JSONObject e) throws Exception {
            if (e.optJSONObject("r") != null) {
                live.incrementAndGet();
                row(e.getJSONObject("r"), "live");
            }
            if (!e.getString("k").equals("hist-file"))
                return;
            final JSONObject v = e.getJSONObject("v");
            final String id = v.getString("day") + " " + v.getLong("after");
            final TreeMap<Integer, byte[]> p = parts.computeIfAbsent(id, (x) -> new TreeMap<>());
            p.put(v.getInt("n"), Base64.getDecoder().decode(v.getString("b64")));
            if (p.size() < v.getInt("of"))
                return;
            parts.remove(id);
            final ByteArrayOutputStream z = new ByteArrayOutputStream();
            for (final byte[] b : p.values())
                z.write(b);
            final JSONArray a = new JSONArray(new String(new GZIPInputStream(new ByteArrayInputStream(z.toByteArray())).readAllBytes(), StandardCharsets.UTF_8));
            assertEquals(v.getInt("rows"), a.length());
            for (int i = 0; i < a.length(); i++)
                row(a.getJSONObject(i), "file");
            files.incrementAndGet();
            if (v.getLong("after") <= contig.getOrDefault(v.getString("day"), 0L)) // the page's receivedContig: whole up to its last row
                contig.merge(v.getString("day"), a.getJSONObject(a.length() - 1).getLong("id"), Math::max);
        }
    }

    static long heap() throws InterruptedException {
        for (int i = 0; i < 3; i++) {
            System.gc();
            Thread.sleep(50);
        }
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }

    static JSONObject op(String name) {
        return history.op(name);
    }

    @Test
    public void a_week_of_drops_kills_gaps_and_day_turns() throws Exception {
        final File dir = tmp.newFolder(), other = tmp.newFolder();
        final String db = history.dir(dir).getPath();
        final AtomicLong wall = new AtomicLong(T0), readings = new AtomicLong();
        final Map<String, Map<Long, given>> truth = new ConcurrentHashMap<>();
        final ReentrantReadWriteLock life = new ReentrantReadWriteLock(); // write = the process is dead
        final Map<Integer, String> rows = new ConcurrentHashMap<>();
        assertNull(native_bms.store_open(db, (double) wall.get()));

        final List<fake_bms> bms = new ArrayList<>();
        final List<bms_link> links = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            final fake_bms b = new fake_bms(4);
            bms.add(b);
            final bms_link l = new bms_link(i, i, "Bank " + i, "AA:BB:CC:00:00:0" + i, b, test_link.fast(), () -> System.nanoTime() / 1_000_000, (x, json, t) -> {
                life.readLock().lock();
                try {
                    b.soc = (int) (readings.incrementAndGet() % 100);
                    final String r = history.reading(x.name, json, wall.addAndGet(STEP_MS));
                    if (r.isEmpty())
                        return;
                    final JSONObject o = new JSONObject(r);
                    check(o.getInt("soc") == new JSONObject(json).getInt("soc"), "another reading's row");
                    check(truth.computeIfAbsent(day(o), (d) -> new ConcurrentHashMap<>()).putIfAbsent(o.getLong("id"), new given(what(o))) == null, "number " + o.getLong("id") + " of " + day(o) + " was given twice");
                    rows.put(x.id, r);
                } catch (JSONException e) {
                    wrong.compareAndSet(null, e);
                } finally {
                    life.readLock().unlock();
                }
            });
            links.add(l);
        }
        final viewer v = new viewer(dir);
        v.start();
        relay.test_host = "127.0.0.1";
        relay.test_port = v.s.getLocalPort();
        final relay.job j = relay.start(dir, "run", new relay.source() {
            @Override
            public List<relay_logic.pack> packs() {
                final List<relay_logic.pack> o = new ArrayList<>();
                for (final bms_link l : links) {
                    final bms_link.view x = l.shown.get();
                    o.add(new relay_logic.pack(l.id, l.slot, l.name, x.live(), x.reading, x.info, x.settings, Math.max(0, x.reading_wall_ms), x.drops, x.fails, rows.getOrDefault(l.id, "")));
                }
                return o;
            }

            @Override
            public JSONObject facts() {
                return test_rules.PH;
            }

            @Override
            public void history_asked(JSONObject m) {
                life.readLock().lock(); // a call does not outlive the process
                try {
                    history.call(m == null ? op("ask_stop") : op("ask").put("from", m.optString("from")).put("have", m.opt("have")));
                } catch (IOException | JSONException e) {
                    // not open
                } finally {
                    life.readLock().unlock();
                }
            }

            @Override
            public JSONObject history(long now_ms, int viewers) {
                life.readLock().lock();
                try {
                    return history.call(op("ask_next").put("now", now_ms).put("viewers", viewers)) instanceof JSONObject o ? o : null;
                } catch (IOException | JSONException e) {
                    return null;
                } finally {
                    life.readLock().unlock();
                }
            }
        });
        int kills = 0, drops = 0, cuts = 0, threads0 = 0;
        long heap0 = 0;
        try {
            for (final bms_link l : links)
                bms_link.start(l);
            final Random rnd = new Random(5);
            final long from = System.nanoTime();
            long flushed = 0, killed = relay.ms(from), dropped = 0, cut = 0, asked = 0;
            while (relay.ms(from) < RUN_MS && wrong.get() == null) {
                final long now = relay.ms(from);
                Thread.sleep(10);
                if (now - flushed > 150) {
                    flushed = now;
                    flush(truth);
                }
                if (now - dropped > 700) {
                    dropped = now;
                    final int k = rnd.nextInt(3);
                    if (links.get(k).shown.get().phase.equals("reading")) {
                        bms.get(k).drop();
                        drops++;
                    }
                }
                if (now - killed > 1900) { // what waits is gone with the process; the files are as they are
                    killed = now;
                    life.writeLock().lock();
                    try {
                        assertNull(native_bms.store_open(history.dir(other).getPath(), (double) wall.get()));
                        assertNull(native_bms.store_open(db, (double) wall.get()));
                        for (final given g : waiting(truth))
                            g.killed = true;
                        kills++;
                    } finally {
                        life.writeLock().unlock();
                    }
                }
                if (now - cut > 9000) {
                    cut = now;
                    final Socket c = v.now.getAndSet(null);
                    if (c != null) {
                        c.close();
                        cuts++;
                    }
                }
                if (now - asked > 2500) {
                    asked = now;
                    try {
                        v.ask();
                    } catch (IOException e) {
                        // cut
                    }
                }
                if (heap0 == 0 && now > RUN_MS / 3) {
                    heap0 = heap();
                    threads0 = Thread.activeCount();
                }
            }
            final long heap1 = heap();
            final int threads1 = Thread.activeCount();
            for (final bms_link l : links)
                bms_link.stop(l);
            for (final bms_link l : links)
                assertTrue(bms_link.await_end(l, 3000));
            flush(truth);
            if (wrong.get() != null)
                throw new AssertionError(wrong.get());

            // the files against the truth
            final Map<String, Map<Long, Integer>> files = new TreeMap<>();
            int n = 0, lost = 0;
            for (final Map.Entry<String, Map<Long, given>> d : truth.entrySet()) {
                final Map<Long, Integer> f = new TreeMap<>();
                for (long after = 0; ; ) {
                    final JSONArray a = ((JSONObject) history.call(op("rows").put("day", d.getKey()).put("after", after).put("limit", 5000))).getJSONArray("rows");
                    for (int i = 0; i < a.length(); i++) {
                        final JSONObject r = a.getJSONObject(i);
                        after = r.getLong("id");
                        f.put(after, what(r));
                    }
                    if (a.length() == 0)
                        break;
                }
                for (final Map.Entry<Long, given> g : d.getValue().entrySet()) {
                    final Integer x = f.get(g.getKey());
                    assertTrue(d.getKey() + " " + g.getKey() + " was stored and is not there, of " + d.getValue().size() + " given and " + f.size() + " there", x != null || !g.getValue().stored);
                    assertTrue(d.getKey() + " " + g.getKey() + " is another row", x == null || x == g.getValue().what);
                    assertTrue("lost without a kill", x != null || g.getValue().killed);
                    lost += x == null ? 1 : 0;
                }
                assertTrue("rows nobody read", d.getValue().keySet().containsAll(f.keySet()));
                n += f.size();
                files.put(d.getKey(), f);
            }
            // the viewer gets all of it
            String lacks = "";
            for (int i = 0; i < 60; i++) {
                lacks = "";
                for (final Map.Entry<String, Map<Long, Integer>> d : files.entrySet())
                    if (!v.copy.getOrDefault(d.getKey(), Map.of()).entrySet().containsAll(d.getValue().entrySet()))
                        lacks += " " + d.getKey();
                if (lacks.isEmpty())
                    break;
                if (i % 5 == 0)
                    try {
                        v.ask();
                    } catch (IOException e) {
                        // not back yet
                    }
                Thread.sleep(1000);
            }
            assertEquals("the viewer lacks rows of", "", lacks);
            for (final Map.Entry<String, Map<Long, Integer>> d : v.copy.entrySet())
                for (final Map.Entry<Long, Integer> r : d.getValue().entrySet())
                    assertEquals("the viewer's " + d.getKey() + " " + r.getKey(), truth.get(d.getKey()).get(r.getKey()).what, (int) r.getValue());
            if (wrong.get() != null)
                throw new AssertionError(wrong.get());

            System.out.println("review5 run: " + files.size() + " days, " + readings + " readings, " + n + " rows, " + lost + " lost with " + kills + " kills, " + drops + " drops, " + cuts + " cuts, " + v.sockets + " sockets, "
                    + v.files + " files, " + v.live + " live rows, heap " + heap0 / 1_000_000 + " -> " + heap1 / 1_000_000 + " MB, threads " + threads0 + " -> " + threads1);
            assertTrue("premise: a run", files.size() >= 3 && kills > 5 && drops > 10 && cuts > 2 && v.live.get() > 20);
            assertTrue("memory " + heap0 + " -> " + heap1, heap1 - heap0 < 40_000_000); // the truth and the copy themselves are some of it
            assertTrue("threads " + threads0 + " -> " + threads1, threads1 <= threads0 + 5);
        } finally {
            for (final bms_link l : links)
                bms_link.stop(l);
            relay.stop(j);
            relay.test_host = null;
            v.s.close();
            native_bms.store_open(history.dir(other).getPath(), (double) wall.get());
        }
    }

    private static List<given> waiting(Map<String, Map<Long, given>> truth) {
        final List<given> l = new ArrayList<>();
        for (final Map<Long, given> d : truth.values())
            for (final given g : d.values())
                if (!g.stored && !g.killed)
                    l.add(g);
        return l;
    }

    private static void flush(Map<String, Map<Long, given>> truth) {
        final List<given> l = waiting(truth);
        if (history.flush())
            for (final given g : l)
                g.stored = true;
    }
}
