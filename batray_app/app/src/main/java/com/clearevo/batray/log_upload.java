package com.clearevo.batray;

import com.clearevo.bluetooth_gnss.share_logic;
import com.clearevo.libbluetooth_gnss_service.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** While the person has it on (off until then): the log's new lines go to clearevo.com every 15 minutes, as the BatRay page
 *  does it, so a phone nobody is near can be looked into. One loop on its own thread; what could not be sent stays for the
 *  next time, over a restart too. */
final class log_upload {
    static final long EVERY_MS = 15 * 60_000, LOOK_MS = 500;
    static final int FIRST = 256 * 1024, MOST = 1024 * 1024; // the first time, and ever at once: the newest
    static final long NONE = -1;

    final relay.job j;
    final File log;
    final Supplier<String> head;
    private final BlockingQueue<ask> asks = new ArrayBlockingQueue<>(4);
    private final BlockingQueue<Boolean> tap = new ArrayBlockingQueue<>(1);
    private boolean tapped; // sent once although it is switched off
    volatile String last_id = ""; // the newest upload and when; the loop's own
    private long id_ns;
    volatile boolean on;
    volatile long sent_wall;       // the last one that arrived, 0 = none in this run
    volatile String why = "";      // the last one did not

    log_upload(File dir, File log, Supplier<String> head, relay.source src) {
        this.j = new relay.job(dir, "log", src);
        this.log = log;
        this.head = head;
    }

    void start() {
        final Thread t = new Thread(this::run, "log_upload");
        t.setDaemon(true);
        t.start();
    }

    /** From the share's thread: a viewer wants this log beside its own. Never switches anything on. */
    void asked(relay.job share, String nonce, String from) {
        asks.offer(new ask(share, nonce, from));
    }

    private void run() {
        long last = 0;
        boolean was = false;
        try {
            while (!j.stopped()) {
                final ask a = asks.poll(LOOK_MS, TimeUnit.MILLISECONDS);
                final boolean now = on;
                if (a != null && core.ask("log_ask", now, last_id, 0, relay.ms(id_ns)).equals("upload")) {
                    Log.d("log", "log: a viewer asked for it"); // first, as the page does
                    round(true);
                }
                if (a != null)
                    answer(a, now);
                if (tap.poll() != null) {
                    tapped = true;
                    round(true);
                    tapped = false;
                }
                if (now && (!was || relay.ms(last) >= EVERY_MS)) {
                    last = System.nanoTime();
                    round();
                }
                was = now;
            }
        } catch (InterruptedException e) {
            // the process is going
        } finally {
            j.ended.countDown();
        }
    }

    private void answer(ask a, boolean is_on) {
        if (!is_on)
            Log.repeat("log", "log asked", "log: a viewer asked for it, it is switched off");
        final boolean fresh = core.ask("log_ask", is_on, last_id, 0, relay.ms(id_ns)).equals("reuse");
        try {
            a.share.answers.offer(relay_logic.answer("log-id", new JSONObject().put("nonce", a.nonce).put("id", fresh ? last_id : JSONObject.NULL)
                    .put("why", !is_on ? "off" : fresh ? "" : "upload failed").put("sid", "android").toString(), System.currentTimeMillis(), a.from));
        } catch (JSONException e) {
            // no NaN in it
        }
    }

    private static final class ask {
        final relay.job share;
        final String nonce, from;

        ask(relay.job share, String nonce, String from) {
            this.share = share;
            this.nonce = nonce;
            this.from = from;
        }
    }

    /** The person's tap: now, and what came of it ("" = sent). */
    void now() {
        tap.offer(Boolean.TRUE);
    }

    void round() {
        round(false);
    }

    private void round(boolean asked) {
        try {
            final JSONObject cfg = store.load_or_null(j.dir);
            if (cfg == null || !(tapped || cfg.optBoolean("debug")))
                return;
            final long from = from(log.length(), cfg.optLong("log_at", NONE));
            final byte[] b = read(log, from);
            final int n = whole(b);
            if (n == 0 && !asked)
                return;
            final int skip = from == 0 || from == cfg.optLong("log_at", NONE) ? 0 : first(b);
            final String text = head.get() + "\n---\n" + (n == 0 ? (tapped ? "sent by hand; nothing new since the last upload\n" : "a viewer asked; nothing new since the last upload\n") : new String(b, skip, n - skip, StandardCharsets.UTF_8));
            final relay.answer a = relay.http(j, "POST", share_logic.API + "/log", text.getBytes(StandardCharsets.UTF_8), "text/plain");
            if (a.status != 200)
                throw new IOException("answer " + a.status);
            // switched off and on meanwhile = started anew: that one is not given this one's place
            store.update(j.dir, (s) -> {
                if (s.optLong("log_at", NONE) == cfg.optLong("log_at", NONE))
                    s.put("log_at", from + n);
            });
            last_id = id_of(a.body);
            id_ns = System.nanoTime();
            sent_wall = System.currentTimeMillis();
            why = "";
            Log.repeat("log", "log sent", "log: sent to clearevo.com");
        } catch (IOException e) {
            if (j.stopped())
                return;
            why = share_logic.fail_text(e);
            Log.repeat("log", "log fail", "log: not sent (" + why + ")");
        }
    }

    private static String id_of(String body) {
        try {
            return new JSONObject(body).optString("id");
        } catch (JSONException e) {
            return "";
        }
    }

    /** Where to read from: behind what was sent, else (the first time, or a log started again) near the end. */
    static long from(long len, long at) {
        return at < 0 || at > len ? Math.max(0, len - FIRST) : Math.max(at, len - MOST);
    }

    private static byte[] read(File f, long from) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            final byte[] b = new byte[(int) Math.max(0, Math.min(r.length() - from, MOST))];
            r.seek(from);
            r.readFully(b);
            return b;
        }
    }

    /** Whole lines only: the bytes up to the last line's end. */
    static int whole(byte[] b) {
        int n = b.length;
        while (n > 0 && b[n - 1] != '\n')
            n--;
        return n;
    }

    /** The start of the first whole line. */
    static int first(byte[] b) {
        int i = 0;
        while (i < b.length && b[i] != '\n')
            i++;
        return Math.min(i + 1, b.length);
    }
}
