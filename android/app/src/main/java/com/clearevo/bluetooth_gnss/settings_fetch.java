package com.clearevo.bluetooth_gnss;

import com.clearevo.libbluetooth_gnss_service.Log;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocketFactory;

/**
 * One settings link fetched for the web screen (settings_fetch / settings_fetch_cancel): one function
 * on its own thread walks the hops (each checked by settings_fetch_logic, redirects by hand); a
 * watchdog thread disconnects at the deadline; Cancel disconnects too. One fetch at a time: a new one
 * cancels the one before. The trace gets the outcome kind and a byte count, never the link or its host.
 */
final class settings_fetch {
    static final String TAG = "btgnss_link";

    /** A test's trust (a self-signed loopback server), as ntrip_conn_mgr.tls_factory. */
    static volatile @Nullable SSLSocketFactory tls_factory = null;

    /** The fetch in flight: its connection is disconnected by Cancel or the deadline. */
    static final class run {
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final AtomicBoolean timed_out = new AtomicBoolean(false);
        final AtomicReference<@Nullable HttpsURLConnection> conn = new AtomicReference<>(null);

        void stop() {
            final HttpsURLConnection c = conn.get();
            if (c != null)
                c.disconnect();
        }
    }

    static final AtomicReference<@Nullable run> current = new AtomicReference<>(null);

    private settings_fetch() {
    }

    static HashMap<String, Object> fail(String why, int code) {
        final HashMap<String, Object> m = new HashMap<>();
        m.put("error", why);
        if (code > 0)
            m.put("code", code);
        return m;
    }

    /** Cancels the fetch in flight, if any; true when there was one. */
    static boolean cancel() {
        final run r = current.getAndSet(null);
        if (r == null)
            return false;
        r.cancelled.set(true);
        r.stop();
        return true;
    }

    /** Fetches on this thread (the caller's worker): {text} or {error, code?}. */
    static HashMap<String, Object> fetch(URI first, int max_bytes, int timeout_ms, int redirects_max) {
        final run r = new run();
        final run before = current.getAndSet(r);
        if (before != null) { // one at a time: the newer one wins
            before.cancelled.set(true);
            before.stop();
        }
        final long deadline = System.nanoTime() + timeout_ms * 1_000_000L;
        final Thread dog = new Thread(() -> {
            try {
                Thread.sleep(timeout_ms);
                r.timed_out.set(true);
                r.stop();
            } catch (InterruptedException e) {
                // the fetch ended first
            }
        }, "settings_fetch_dog");
        dog.setDaemon(true);
        dog.start();
        HashMap<String, Object> out;
        try {
            out = hops(r, first, max_bytes, deadline, redirects_max);
        } catch (SocketTimeoutException e) {
            out = fail(r.cancelled.get() ? settings_fetch_logic.E_CANCELLED : settings_fetch_logic.E_TIMEOUT, 0);
        } catch (SSLException e) {
            out = fail(r.cancelled.get() ? settings_fetch_logic.E_CANCELLED : r.timed_out.get() ? settings_fetch_logic.E_TIMEOUT
                    : settings_fetch_logic.E_TLS, 0);
        } catch (IOException | RuntimeException e) {
            out = fail(r.cancelled.get() ? settings_fetch_logic.E_CANCELLED : r.timed_out.get() ? settings_fetch_logic.E_TIMEOUT
                    : settings_fetch_logic.E_NETWORK, 0);
        } finally {
            dog.interrupt();
            r.stop();
            current.compareAndSet(r, null);
        }
        if (r.cancelled.get() && !out.containsKey("text"))
            out = fail(settings_fetch_logic.E_CANCELLED, 0);
        final Object err = out.get("error");
        Log.d(TAG, "settings link: " + (err == null ? "loaded, " + ((String) out.get("text")).length() + " characters" : "not loaded (" + err
                + (out.containsKey("code") ? " " + out.get("code") : "") + ")"));
        return out;
    }

    static int left_ms(long deadline) {
        final long ms = (deadline - System.nanoTime()) / 1_000_000L;
        return (int) Math.max(1, Math.min(Integer.MAX_VALUE, ms));
    }

    static HashMap<String, Object> hops(run r, URI first, int max_bytes, long deadline, int redirects_max) throws IOException {
        URI url = first;
        for (int hop = 0;; hop++) {
            if (r.cancelled.get())
                return fail(settings_fetch_logic.E_CANCELLED, 0);
            final HttpsURLConnection c = (HttpsURLConnection) url.toURL().openConnection();
            r.conn.set(c);
            if (r.cancelled.get() || r.timed_out.get()) // a stop that came before the connection was known
                c.disconnect();
            final SSLSocketFactory f = tls_factory;
            if (f != null)
                c.setSSLSocketFactory(f);
            c.setInstanceFollowRedirects(false); // each hop is checked: a redirect to http is refused
            c.setUseCaches(false);
            c.setConnectTimeout(left_ms(deadline));
            c.setReadTimeout(left_ms(deadline));
            c.setRequestProperty("Accept", "application/json, text/plain, */*");
            final int status = c.getResponseCode();
            if (settings_fetch_logic.is_redirect(status)) {
                final String loc = c.getHeaderField("Location");
                c.disconnect();
                if (hop >= redirects_max)
                    return fail(settings_fetch_logic.E_REDIRECTS, 0);
                final URI next = settings_fetch_logic.redirect_to(url, loc);
                if (next == null)
                    return fail(settings_fetch_logic.E_NETWORK, 0);
                if (!settings_fetch_logic.hop_ok(next))
                    return fail(settings_fetch_logic.E_NON_HTTPS, 0);
                url = next;
                continue;
            }
            if (status != 200) {
                c.disconnect();
                return fail(settings_fetch_logic.E_HTTP, status);
            }
            if (c.getContentLengthLong() > max_bytes) {
                c.disconnect();
                return fail(settings_fetch_logic.E_TOO_BIG, 0);
            }
            final byte[] buf = new byte[max_bytes + 1];
            int n = 0;
            try (InputStream in = c.getInputStream()) {
                while (true) {
                    final int k = in.read(buf, n, buf.length - n);
                    if (k < 0)
                        break;
                    n += k;
                    if (n > max_bytes)
                        return fail(settings_fetch_logic.E_TOO_BIG, 0);
                    if (r.timed_out.get())
                        return fail(settings_fetch_logic.E_TIMEOUT, 0);
                }
            }
            if (r.timed_out.get())
                return fail(settings_fetch_logic.E_TIMEOUT, 0);
            final String text = settings_fetch_logic.utf8(buf, n);
            if (text == null)
                return fail(settings_fetch_logic.E_NOT_UTF8, 0);
            final HashMap<String, Object> ok = new HashMap<>();
            ok.put("text", text);
            return ok;
        }
    }
}
