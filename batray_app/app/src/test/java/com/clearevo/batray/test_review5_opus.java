package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileInputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;

/** Review 5 (Opus): the service over months with nobody at the phone. One failing test per finding, and two checks that hold. */
public class test_review5_opus {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    static final class ctx extends android.content.ContextWrapper {
        final File dir;

        ctx(File dir) {
            super(null);
            this.dir = dir;
        }

        @Override
        public File getFilesDir() {
            return dir;
        }
    }

    static class quiet_shell implements watcher.shell {
        @Override
        public void show(String title, String text) {
        }

        @Override
        public void alert(String key, String title, String text, boolean urgent) {
        }

        @Override
        public void language(String lang) {
        }
    }

    static boolean kept() {
        try {
            history.call(history.op("facts"));
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    /** The store could not be opened when the service started (a full phone, just after an update that takes the old files
     *  over). There is room again a moment later; the service runs on for months and keeps nothing. */
    @Test
    public void a_store_that_did_not_open_at_the_start_is_tried_again() throws Exception {
        final File d = tmp.newFolder();
        final File db = new File(d, "db");
        Files.write(db.toPath(), new byte[]{1}); // a folder that cannot be made now
        final watcher w = new watcher(new ctx(d), new quiet_shell());
        watcher.clock = () -> System.nanoTime() / 1_000_000; // Android's stands still on a PC
        w.thread.start();
        try {
            Thread.sleep(1500);
            assertFalse("premise: not open", new File(db, "ids.json").exists());
            assertTrue(db.delete());
            for (int i = 0; i < 250 && !db.isDirectory(); i++)
                Thread.sleep(100); // 25 s: two of the loop's flushes
            assertTrue("nothing is stored until the service starts again", db.isDirectory() && kept());
        } finally {
            w.end();
            w.thread.join(5000);
            watcher.clock = android.os.SystemClock::elapsedRealtime;
        }
    }

    /** Exit (or Android's stop) while the loop is at work, not in its wait: its interrupt is still set when the record is
     *  written, and the write fails. The next run tells the viewers of a run whose end is not known. */
    @Test
    public void a_stop_in_the_middle_of_a_look_is_a_clean_end_too() throws Exception {
        final File d = tmp.newFolder();
        final AtomicReference<watcher> w = new AtomicReference<>();
        final CountDownLatch shown = new CountDownLatch(1);
        w.set(new watcher(new ctx(d), new quiet_shell() {
            @Override
            public void show(String title, String text) {
                w.get().end(); // onDestroy at this moment
                shown.countDown();
            }
        }));
        w.get().thread.start();
        assertTrue(shown.await(10, TimeUnit.SECONDS));
        w.get().thread.join(5000);
        final JSONObject r = run_record.take(d);
        assertNotNull("the record is empty", r);
        assertTrue(r.toString(), r.getBoolean("clean"));
    }

    /** A wrong token, one alert, the person puts it right (the test message arrives). The alerts from then on wait behind the
     *  one with the old token, which is tried for an hour. The page posts each by itself. */
    @Test
    public void an_alert_the_server_refuses_does_not_hold_up_the_ones_behind_it() throws Exception {
        final File ks = new File(tmp.getRoot(), "k.p12");
        final Process p = new ProcessBuilder(System.getProperty("java.home") + "/bin/keytool", "-genkeypair", "-alias", "t", "-keyalg", "EC", "-storetype", "PKCS12", "-keystore", ks.getPath(),
                "-storepass", "testtest", "-dname", "CN=127.0.0.1", "-ext", "SAN=ip:127.0.0.1").redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        assertEquals(0, p.waitFor());
        final KeyStore k = KeyStore.getInstance("PKCS12");
        try (FileInputStream i = new FileInputStream(ks)) {
            k.load(i, "testtest".toCharArray());
        }
        final KeyManagerFactory km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(k, "testtest".toCharArray());
        final TrustManagerFactory tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(k);
        final SSLContext c = SSLContext.getInstance("TLS");
        c.init(km.getKeyManagers(), tm.getTrustManagers(), null);
        final SSLServerSocket s = (SSLServerSocket) c.getServerSocketFactory().createServerSocket(0, 50, InetAddress.getLoopbackAddress());
        final List<String> got = new CopyOnWriteArrayList<>(), refused = new CopyOnWriteArrayList<>();
        final Thread t = new Thread(() -> {
            while (!s.isClosed())
                try (Socket x = s.accept()) {
                    relay.line(x.getInputStream());
                    final java.util.Map<String, String> h = relay.headers(x.getInputStream());
                    final String m = new String(test_relay.exactly(x.getInputStream(), Integer.parseInt(h.getOrDefault("content-length", "0"))), StandardCharsets.UTF_8);
                    final boolean ok = "Bearer right".equals(h.get("authorization"));
                    (ok ? got : refused).add(m);
                    x.getOutputStream().write(("HTTP/1.1 " + (ok ? 200 : 401) + " x\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                } catch (java.io.IOException e) {
                    // the next one, or closed
                }
        });
        t.setDaemon(true);
        t.start();
        final SSLSocketFactory before = HttpsURLConnection.getDefaultSSLSocketFactory();
        HttpsURLConnection.setDefaultSSLSocketFactory(c.getSocketFactory());
        final ntfy n = new ntfy();
        n.start();
        try {
            final JSONObject to = new JSONObject().put("server", "https://127.0.0.1:" + s.getLocalPort()).put("topic", "sea");
            n.send(new JSONObject(to.toString()).put("token", "wrong"), "a", "battery low", 4, "battery");
            test_link.until("refused", () -> refused.size() == 1);
            final JSONObject right = new JSONObject(to.toString()).put("token", "right");
            assertEquals("premise: the test message arrives", null, ntfy.now(right, "t", "test"));
            n.send(right, "b", "battery critically low", 5, "battery");
            for (int i = 0; i < 100 && got.size() < 2; i++)
                Thread.sleep(100);
            assertEquals("the critical alert after 10 s: " + got, 2, got.size());
        } finally {
            n.end();
            HttpsURLConnection.setDefaultSSLSocketFactory(before);
            s.close();
        }
    }

    /** jkbms.js queuedAfterGap: a notification after more than 12 s without one waited somewhere while the app stood still;
     *  the page drops the link and reads anew. Here it becomes a reading of now, stored and shared as live. */
    @Test
    public void a_reading_that_waited_through_a_standstill_is_not_one_of_now() throws Exception {
        final AtomicLong slept = new AtomicLong();
        final CountDownLatch asleep = new CountDownLatch(1), wake = new CountDownLatch(1);
        final List<Integer> socs = new CopyOnWriteArrayList<>();
        final fake_bms b = new fake_bms(1_000_000); // one frame an ask
        final bms_link l = new bms_link(1, 1, "Bank", "AA:BB:CC:00:00:01", b, new link_logic.limits(), () -> System.nanoTime() / 1_000_000 + slept.get(), (x, r, t) -> {
            try {
                socs.add(new JSONObject(r).optInt("soc"));
            } catch (JSONException e) {
                socs.add(-1);
            }
            if (socs.size() > 1)
                return;
            asleep.countDown();
            try {
                wake.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        bms_link.start(l);
        try {
            assertTrue(asleep.await(10, TimeUnit.SECONDS)); // the loop stands in the first reading
            l.q.offer(new ble_port.ev(l_gen(l), ble_port.ev.DATA, 0, fake_bms.cells(20))); // half a second later, one piece (the packets are 517 bytes)
            slept.set(3600_000);
            wake.countDown();
            Thread.sleep(2000);
            assertEquals("an hour old, told as now", List.of(55), socs);
        } finally {
            bms_link.stop(l);
            assertTrue(bms_link.await_end(l, 3000));
        }
    }

    private static long l_gen(bms_link l) throws Exception {
        final java.lang.reflect.Field f = bms_link.class.getDeclaredField("gen");
        f.setAccessible(true);
        return f.getLong(l);
    }

    /** What 0.1.x kept (batteries, link, switched-off rules) is what 0.2 runs on. */
    @Test
    public void the_settings_of_the_first_versions_are_kept() throws Exception {
        final File d = tmp.newFolder();
        Files.write(new File(d, store.FILE).toPath(), ("{\"watch\":true,\"next\":3,\"packs\":[{\"id\":2,\"slot\":1,\"name\":\"Sea\",\"addr\":\"AA:BB:CC:00:00:01\"}],"
                + "\"share\":{\"on\":true,\"name\":\"hut\",\"room\":\"r\",\"pub\":\"p\",\"key\":\"k\"},\"off\":[\"soc_low\",\"phone\"]}").getBytes(StandardCharsets.UTF_8));
        final JSONObject c = store.load(d), a = alerts.settings(c);
        assertFalse(a.getJSONObject("rules").getJSONObject("socLow").getBoolean("on"));
        assertFalse(a.getJSONObject("events").getBoolean("phone"));
        assertTrue(a.getJSONObject("rules").getJSONObject("socCritical").getBoolean("on"));
        assertTrue(a.getJSONObject("channels").getBoolean("chrome"));
        final JSONArray p = store.packs(c);
        assertEquals("Sea", p.getJSONObject(0).getString("name"));
        assertEquals("k", store.share(c).getString("key"));
    }
}
