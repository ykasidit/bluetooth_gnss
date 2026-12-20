package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.TrustManagerFactory;

/**
 * batray_merge phase 4/8: settings_fetch, the Dart settings_link.dart fetch rules in Java, against an
 * https server on loopback with a throwaway self-signed certificate (the one test/settings_link_net_test.dart
 * uses; it protects nothing), trusted through settings_fetch.tls_factory.
 */
public class test_settings_fetch {
    static final String CERT = "MIIBmzCCAUGgAwIBAgIUGXnHf1lqto3f6e+lwJlP+YNE8s4wCgYIKoZIzj0EAwIwFDESMBAGA1UEAwwJbG9jYWxob3N0MCAXDTI2MTIwOTAzMDYwOFoYDzIxMjYxMTE1MDMwNjA4WjAUMRIwEAYDVQQDDAlsb2NhbGhvc3QwWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAAQIYff2pOtj0O0B3CQL9ib77HaP0GeLXYYuK6OUKbY2Upsfg1qQTbSyzAc81b9fiUha03uxcY/a9tOws4oDuxr8o28wbTAdBgNVHQ4EFgQUe3eV1kqi+0XsJmmGDX3FAxpGmm4wHwYDVR0jBBgwFoAUe3eV1kqi+0XsJmmGDX3FAxpGmm4wDwYDVR0TAQH/BAUwAwEB/zAaBgNVHREEEzARgglsb2NhbGhvc3SHBH8AAAEwCgYIKoZIzj0EAwIDSAAwRQIgAOgjj1kmB/mMdeRwHBuLwGQmJKbQ9ogRPTd+00dzv4UCIQDq0gqqeZ7aXS1qL+fDAIn5DOELk/sl4kS6gtr0F0E/rg==";
    static final String KEY = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQg39vwBstuccE7HOFQCdr5vVPZzll0feHd56f2OySJR5mhRANCAAQIYff2pOtj0O0B3CQL9ib77HaP0GeLXYYuK6OUKbY2Upsfg1qQTbSyzAc81b9fiUha03uxcY/a9tOws4oDuxr8";
    static SSLServerSocket server;
    static int port;
    static SSLContext trusting;

    @BeforeClass
    public static void start() throws Exception {
        final Certificate cert = CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(Base64.getDecoder().decode(CERT)));
        final PrivateKey key = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(KEY)));
        final KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(null, null);
        ks.setKeyEntry("k", key, "x".toCharArray(), new Certificate[] {cert});
        final KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, "x".toCharArray());
        final SSLContext sc = SSLContext.getInstance("TLS");
        sc.init(kmf.getKeyManagers(), null, null);
        server = (SSLServerSocket) sc.getServerSocketFactory().createServerSocket(0, 50, InetAddress.getLoopbackAddress());
        port = server.getLocalPort();
        final KeyStore ts = KeyStore.getInstance("PKCS12");
        ts.load(null, null);
        ts.setCertificateEntry("c", cert);
        final TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ts);
        trusting = SSLContext.getInstance("TLS");
        trusting.init(null, tmf.getTrustManagers(), null);
        final Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    final Socket s = server.accept();
                    new Thread(() -> serve(s)).start();
                } catch (Exception e) {
                    // closed
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    @AfterClass
    public static void stop() throws Exception {
        settings_fetch.tls_factory = null;
        server.close();
    }

    static void serve(Socket s) {
        try (Socket c = s) {
            final InputStream in = c.getInputStream();
            final StringBuilder head = new StringBuilder();
            while (!head.toString().endsWith("\r\n\r\n")) {
                final int b = in.read();
                if (b < 0)
                    return;
                head.append((char) b);
            }
            final String path = head.toString().split(" ")[1];
            final OutputStream o = c.getOutputStream();
            final String base = "https://localhost:" + port;
            switch (path) {
                case "/ok":
                    send(o, 200, "Content-Type: application/json\r\n", "{\"a\": \"\u5317\"}".getBytes(StandardCharsets.UTF_8), true);
                    break;
                case "/r1":
                    send(o, 302, "Location: /r2\r\n", new byte[0], true);
                    break;
                case "/r2":
                    send(o, 301, "Location: " + base + "/ok\r\n", new byte[0], true);
                    break;
                case "/loop":
                    send(o, 307, "Location: /loop\r\n", new byte[0], true);
                    break;
                case "/tohttp":
                    send(o, 302, "Location: http://localhost:" + port + "/ok\r\n", new byte[0], true);
                    break;
                case "/touser":
                    send(o, 302, "Location: https://u:p@localhost:" + port + "/ok\r\n", new byte[0], true);
                    break;
                case "/noplace":
                    send(o, 302, "", new byte[0], true);
                    break;
                case "/404":
                    send(o, 404, "", "no".getBytes(StandardCharsets.UTF_8), true);
                    break;
                case "/big":
                    send(o, 200, "Content-Length: " + (settings_fetch_logic.BYTES_MAX + 1) + "\r\nConnection: close\r\n", null, false);
                    break;
                case "/stream":
                    // no length: the cap holds while reading
                    o.write("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    for (int i = 0; i < 200; i++)
                        o.write(new byte[8192]);
                    break;
                case "/latin":
                    send(o, 200, "", new byte[] {'a', (byte) 0xe9, 'b'}, true);
                    break;
                case "/drip":
                    o.write("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    o.flush();
                    for (int i = 0; i < 100; i++) {
                        o.write('{');
                        o.flush();
                        Thread.sleep(100);
                    }
                    break;
                case "/hang":
                    Thread.sleep(30000);
                    break;
                default:
                    send(o, 500, "", new byte[0], true);
            }
            o.flush();
        } catch (Exception e) {
            // the client left
        }
    }

    static void send(OutputStream o, int status, String headers, byte[] body, boolean length) throws Exception {
        final String h = "HTTP/1.1 " + status + " X\r\n" + headers + (length && body != null ? "Content-Length: " + body.length + "\r\n" : "")
                + "Connection: close\r\n\r\n";
        o.write(h.getBytes(StandardCharsets.UTF_8));
        if (body != null)
            o.write(body);
    }

    static Map<String, Object> get(String path, int ms, int hops) {
        settings_fetch.tls_factory = trusting.getSocketFactory();
        return settings_fetch.fetch(URI.create("https://localhost:" + port + path), settings_fetch_logic.BYTES_MAX, ms, hops);
    }

    @Test
    public void a_file_and_its_redirects() {
        assertEquals("{\"a\": \"\u5317\"}", get("/ok", 5000, 3).get("text"));
        assertEquals("two hops, relative and absolute", "{\"a\": \"\u5317\"}", get("/r1", 5000, 3).get("text"));
        assertEquals(settings_fetch_logic.E_REDIRECTS, get("/r1", 5000, 1).get("error"));
        assertEquals(settings_fetch_logic.E_REDIRECTS, get("/loop", 5000, 3).get("error"));
        assertEquals(settings_fetch_logic.E_NON_HTTPS, get("/tohttp", 5000, 3).get("error"));
        assertEquals("a name and password in a hop", settings_fetch_logic.E_NON_HTTPS, get("/touser", 5000, 3).get("error"));
        assertEquals(settings_fetch_logic.E_NETWORK, get("/noplace", 5000, 3).get("error"));
    }

    @Test
    public void what_is_refused() {
        final Map<String, Object> nf = get("/404", 5000, 3);
        assertEquals(settings_fetch_logic.E_HTTP, nf.get("error"));
        assertEquals(404, nf.get("code"));
        assertEquals(settings_fetch_logic.E_TOO_BIG, get("/big", 5000, 3).get("error"));
        assertEquals(settings_fetch_logic.E_TOO_BIG, get("/stream", 5000, 3).get("error"));
        assertEquals(settings_fetch_logic.E_NOT_UTF8, get("/latin", 5000, 3).get("error"));
        final long t0 = System.nanoTime();
        assertEquals("a server that drips holds no fetch past its time", settings_fetch_logic.E_TIMEOUT, get("/drip", 1500, 3).get("error"));
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 5000);
        assertEquals(settings_fetch_logic.E_TIMEOUT, get("/hang", 1000, 3).get("error"));
    }

    @Test
    public void a_certificate_nobody_trusts_is_tls() {
        settings_fetch.tls_factory = null;
        assertEquals(settings_fetch_logic.E_TLS, settings_fetch.fetch(URI.create("https://localhost:" + port + "/ok"), 1000, 5000, 3).get("error"));
    }

    @Test
    public void cancel_ends_the_fetch_in_flight() throws Exception {
        final Map<String, Object>[] out = new Map[1];
        final Thread t = new Thread(() -> out[0] = get("/hang", 20000, 3));
        t.start();
        for (int i = 0; i < 100 && settings_fetch.current.get() == null; i++)
            Thread.sleep(20);
        Thread.sleep(300);
        assertTrue(settings_fetch.cancel());
        t.join(5000);
        assertNotNull(out[0]);
        assertEquals(settings_fetch_logic.E_CANCELLED, out[0].get("error"));
        assertNull(settings_fetch.current.get());
        assertTrue("nothing in flight", !settings_fetch.cancel());
    }

    @Test
    public void links_a_page_may_ask_for() {
        assertNotNull(settings_fetch_logic.url_of("https://example.com/s.json"));
        assertNotNull(settings_fetch_logic.url_of("  HTTPS://example.com:8443/a?b=c  "));
        for (Object bad : new Object[] {null, 3, "", "http://example.com/s.json", "https://u:p@example.com/", "https://u@example.com/",
                "https:///x", "https://", "ftp://example.com", "https://exa mple.com", "https://example.com/\u00a0", "https://example.com/\u3000x",
                "https://example.com:99999/", "https://" + "a".repeat(2050), "javascript:x", "https://example.com/\nx"})
            assertNull(String.valueOf(bad), settings_fetch_logic.url_of(bad));
        assertEquals(-1, settings_fetch_logic.arg(settings_fetch_logic.BYTES_MAX + 1, 5, 1, settings_fetch_logic.BYTES_MAX));
        assertEquals(5, settings_fetch_logic.arg(null, 5, 1, 10));
        assertEquals(0, settings_fetch_logic.arg(0, 3, 0, 3));
        assertEquals(-1, settings_fetch_logic.arg(1.5, 3, 0, 3));
        assertEquals("caf\u00e9", settings_fetch_logic.utf8("caf\u00e9".getBytes(StandardCharsets.UTF_8), 5));
        assertNull(settings_fetch_logic.utf8(new byte[] {(byte) 0xc3}, 1));
        assertNull("an overlong form", settings_fetch_logic.utf8(new byte[] {(byte) 0xc0, (byte) 0xaf}, 2));
        assertNull("a surrogate", settings_fetch_logic.utf8(new byte[] {(byte) 0xed, (byte) 0xa0, (byte) 0x80}, 3));
        assertEquals(URI.create("https://h/b"), settings_fetch_logic.redirect_to(URI.create("https://h/a"), "/b"));
        assertNull(settings_fetch_logic.redirect_to(URI.create("https://h/a"), null));
        assertNull(settings_fetch_logic.redirect_to(URI.create("https://h/a"), "ht tp://x"));
    }

    @Test
    public void through_the_call() throws Exception {
        settings_fetch.tls_factory = trusting.getSocketFactory();
        final HashMap<String, Object> a = new HashMap<>();
        a.put("url", "https://localhost:" + port + "/ok");
        a.put("max_bytes", 1000);
        a.put("timeout_ms", 5000);
        a.put("redirects_max", 3);
        final test_shell_calls.answer r = test_shell_calls.call(new test_shell_calls.fake_host(), "settings_fetch", a);
        assertEquals("{\"a\": \"\u5317\"}", ((Map<?, ?>) r.value).get("text"));
        a.put("url", "http://localhost/");
        assertEquals(shell_logic.E_BAD_URL, test_shell_calls.call(new test_shell_calls.fake_host(), "settings_fetch", a).code);
        a.put("url", "https://localhost:" + port + "/ok");
        a.put("timeout_ms", 20001);
        assertEquals(shell_logic.E_BAD_ARGS, test_shell_calls.call(new test_shell_calls.fake_host(), "settings_fetch", a).code);
        assertNull(test_shell_calls.call(new test_shell_calls.fake_host(), "settings_fetch_cancel", null).value);
    }
}
