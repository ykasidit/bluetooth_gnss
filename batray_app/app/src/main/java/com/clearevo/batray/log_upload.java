package com.clearevo.batray;

import com.clearevo.bluetooth_gnss.share_logic;
import com.clearevo.libbluetooth_gnss_service.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** While the person has it on (off until then): the log's new lines go to clearevo.com every 15 minutes, as the BatRay page
 *  does it, so a phone nobody is near can be looked into. One loop on its own thread; what could not be sent stays for the
 *  next time, over a restart too. */
final class log_upload {
    static final long EVERY_MS = 15 * 60_000, LOOK_MS = 2000;
    static final int FIRST = 256 * 1024, MOST = 1024 * 1024; // the first time, and ever at once: the newest
    static final long NONE = -1;

    final relay.job j;
    final File log;
    final Supplier<String> head;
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

    private void run() {
        long last = 0;
        boolean was = false;
        try {
            while (!j.stop.await(LOOK_MS, TimeUnit.MILLISECONDS)) {
                if (on && (!was || relay.ms(last) >= EVERY_MS)) {
                    last = System.nanoTime();
                    round();
                }
                was = on;
            }
        } catch (InterruptedException e) {
            // the process is going
        } finally {
            j.ended.countDown();
        }
    }

    void round() {
        try {
            final JSONObject cfg = store.load_or_null(j.dir);
            if (cfg == null || !cfg.optBoolean("debug"))
                return;
            final long from = from(log.length(), cfg.optLong("log_at", NONE));
            final byte[] b = read(log, from);
            final int n = whole(b);
            if (n == 0)
                return;
            final int skip = from == 0 || from == cfg.optLong("log_at", NONE) ? 0 : first(b);
            final String text = head.get() + "\n---\n" + new String(b, skip, n - skip, StandardCharsets.UTF_8);
            final relay.answer a = relay.http(j, "POST", share_logic.API + "/log", text.getBytes(StandardCharsets.UTF_8), "text/plain");
            if (a.status != 200)
                throw new IOException("answer " + a.status);
            // switched off and on meanwhile = started anew: that one is not given this one's place
            store.update(j.dir, (s) -> {
                if (s.optLong("log_at", NONE) == cfg.optLong("log_at", NONE))
                    s.put("log_at", from + n);
            });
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
