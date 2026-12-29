package com.clearevo.batray;

import com.clearevo.libbluetooth_gnss_service.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Alerts to a phone elsewhere, through the ntfy server and topic the person gave. One loop on its own thread; a message that
 *  does not get through is tried again for an hour, the oldest goes when too many wait. The server, the topic and the token are
 *  the person's: never in the log. */
final class ntfy {
    static final int WAIT_MAX = 30, CALL_MS = 10_000;
    static final long KEEP_MS = 3600_000, AGAIN_MS = 60_000;

    private static final class message {
        final JSONObject to;
        final String body;
        final long since_ns = System.nanoTime();

        message(JSONObject to, String body) {
            this.to = to;
            this.body = body;
        }
    }

    private final ArrayBlockingQueue<message> q = new ArrayBlockingQueue<>(WAIT_MAX);
    private final Thread thread = new Thread(this::run, "ntfy");

    void start() {
        thread.setDaemon(true);
        thread.start();
    }

    void end() {
        thread.interrupt();
    }

    /** to = the settings' {server, topic, token}. */
    void send(JSONObject to, String title, String text, int priority, String tag) {
        try {
            final message m = new message(to, body(to, title, text, priority, tag));
            while (!q.offer(m))
                q.poll();
        } catch (JSONException e) {
            Log.repeat("ntfy", "ntfy text", "ntfy: a message could not be made");
        }
    }

    private static String body(JSONObject to, String title, String text, int priority, String tag) throws JSONException {
        return new JSONObject().put("topic", to.optString("topic")).put("title", title).put("message", text).put("priority", priority).put("tags", new JSONArray().put(tag)).toString();
    }

    /** One message now; null = delivered, else why not (no address in it). */
    static @org.jspecify.annotations.Nullable String now(JSONObject to, String title, String text) {
        try {
            post(to, body(to, title, text, 3, "test_tube"));
            return null;
        } catch (IOException | JSONException | RuntimeException e) {
            return why(e);
        }
    }

    private static String why(Exception e) {
        return e instanceof answer ? String.valueOf(e.getMessage()) : e.getClass().getSimpleName();
    }

    /** It will not take this message, however often it is asked; else (no internet, a busy server) it is tried again. */
    private static final class answer extends IOException {
        final boolean again;

        answer(String t, boolean again) {
            super(t);
            this.again = again;
        }
    }

    private static void post(JSONObject to, String body) throws IOException {
        if (!Boolean.TRUE.equals(core.ask("ntfy_ok", to)))
            throw new answer("the server or the topic is not filled in", false);
        if (!to.optString("server").startsWith("https://"))
            throw new answer("the server's address must begin with https://", false);
        final HttpURLConnection c = (HttpURLConnection) new URL(to.optString("server") + "/").openConnection();
        try {
            c.setConnectTimeout(CALL_MS);
            c.setReadTimeout(CALL_MS);
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            if (!to.optString("token").isEmpty())
                c.setRequestProperty("Authorization", "Bearer " + to.optString("token"));
            try (OutputStream o = c.getOutputStream()) {
                o.write(body.getBytes(StandardCharsets.UTF_8));
            }
            final int s = c.getResponseCode();
            if (s / 100 != 2)
                throw new answer("the server answered " + s, s >= 500 || s == 408 || s == 429);
        } finally {
            c.disconnect();
        }
    }

    private void run() {
        try {
            for (;;) {
                final message m = q.take();
                while (!deliver(m) && relay.ms(m.since_ns) < KEEP_MS)
                    TimeUnit.MILLISECONDS.sleep(AGAIN_MS);
            }
        } catch (InterruptedException e) {
            // the watch ended
        }
    }

    /** True: done with it. */
    private static boolean deliver(message m) {
        try {
            post(m.to, m.body);
            Log.repeat_reset("ntfy fail");
            return true;
        } catch (IOException | RuntimeException e) {
            Log.repeat("ntfy", "ntfy fail", "ntfy: not delivered (" + why(e) + ")");
            return e instanceof answer a && !a.again; // refused: the next alert is not held up by it
        }
    }
}
