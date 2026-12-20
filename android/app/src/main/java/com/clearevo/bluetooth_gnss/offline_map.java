package com.clearevo.bluetooth_gnss;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.NativeParser;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.channels.FileChannel;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

// Offline maps (batray_merge phase 7): one download = one loop on its own thread. It reads only the parts of a
// PMTiles file a region needs (HTTP Range): the header and root, the leaf directories, the metadata, then the tile
// data in the ranges the engine merged; then writes a new PMTiles file of that region (the engine's layout) and
// renames it into place. Every read has a timeout and ends at Cancel; a failed read is tried 3 times. The address
// and the area never reach the trace (a position, and a host that can be the person's own): counts only.
public final class offline_map {
    private offline_map() {
    }

    static final String TAG = "btgnss_offline";
    static final int TIMEOUT_MS = 20_000;
    static final int TRIES = 3;
    static final long TRY_GAP_MS = 2_000;
    static final int FIRST_READ = 16384;
    static final long PROGRESS_NS = 250_000_000L;
    static final int DATA_BATCH = 4096;

    /** The running download: start() refuses a second, cancel() stops it. */
    static final class job {
        final CountDownLatch stop = new CountDownLatch(1);
        final AtomicReference<@Nullable HttpURLConnection> conn = new AtomicReference<>(null);
        final Consumer<JSONObject> tell;
        long progress_ns;
        /** The file as the first answer named it (ETag, else Last-Modified; the total size): every later answer must
         *  name the same file, or the download stops (a file replaced on the server mid-download: R4-J3). */
        @Nullable String etag, modified;
        long total = -1;

        /** This download's number: the page ignores a report of an older one (R7-W1). */
        final long n = NEXT_N.incrementAndGet();

        job(Consumer<JSONObject> tell) {
            this.tell = tell;
        }

        boolean stopped() {
            return stop.getCount() == 0;
        }
    }

    static final AtomicReference<@Nullable job> current = new AtomicReference<>(null);
    static final java.util.concurrent.atomic.AtomicLong NEXT_N = new java.util.concurrent.atomic.AtomicLong(0);
    /** A try counts as progress (the try count starts again) only when it brought this much, or the rest (R7-J1). */
    static final long PROGRESS_MIN = 4096;

    /** JVM tests serve the file over plain http on 127.0.0.1 (no TLS server in a unit test); never set in the app. */
    static volatile boolean loopback_http_test = false;

    static final class stopped_exception extends IOException {
        stopped_exception() {
            super("cancelled");
        }
    }

    /** A busy answer (5xx, 429, 408): tried again after wait_ms (Retry-After, capped). */
    static final class retry_exception extends IOException {
        final long wait_ms;

        retry_exception(long wait_ms) {
            super("busy");
            this.wait_ms = wait_ms;
        }
    }

    /** A local file to write; failing to open it is the phone's storage (R5S-J2). */
    static OutputStream local_out(File f) throws refused_exception {
        try {
            return new FileOutputStream(f);
        } catch (IOException e) {
            throw new refused_exception("cannot_write");
        }
    }

    static final class refused_exception extends IOException {
        final String why;

        refused_exception(String why) {
            super(why);
            this.why = why;
        }
    }

    /** The live web screen's listener (set at its start, cleared at its end): reports go to whichever screen is up,
     *  not to the one that started the download (R3-W1). */
    static final AtomicReference<@Nullable Consumer<JSONObject>> listener = new AtomicReference<>(null);
    /** The last report of the running or last download, for a screen that opens later. */
    static final AtomicReference<@Nullable JSONObject> last_report = new AtomicReference<>(null);

    public static void listen(@Nullable Consumer<JSONObject> l) {
        listener.set(l);
    }

    public static void unlisten(Consumer<JSONObject> l) {
        listener.compareAndSet(l, null);
    }

    /** The running download's last report; an earlier download's (a new one has not reported yet) is no answer. */
    public static @Nullable JSONObject last() {
        final JSONObject r = last_report.get();
        final job j = current.get();
        return r != null && j != null && r.optLong("n", -1) == j.n ? r : null;
    }

    /** start()'s answer, decided where it happens (R10-J1): never read back from running() afterwards. */
    public static final String STARTED = "started", BUSY = "busy", NO_THREAD = "no_thread";

    public static boolean start(File dir, String url, double[] region, Consumer<JSONObject> tell) {
        return STARTED.equals(start_why(dir, url, region, tell));
    }

    /** A download whose reports go to the live screen's listener; STARTED, BUSY or NO_THREAD. */
    public static String start_why(File dir, String url, double[] region) {
        return start_why(dir, url, region, (o) -> {
            final Consumer<JSONObject> l = listener.get();
            if (l != null)
                l.accept(o);
        });
    }

    /** Start a download into dir; tell gets {"phase", "done", "total", "tiles", "error"} on the download's thread. */
    public static String start_why(File dir, String url, double[] region, Consumer<JSONObject> tell) {
        final job j = new job(tell);
        if (!current.compareAndSet(null, j))
            return BUSY;
        final Thread t = new Thread(() -> {
            try {
                run(j, dir, url, region);
            } finally {
                current.compareAndSet(j, null);
            }
        }, "offline_map");
        try {
            t.start();
        } catch (Throwable e) { // no thread to be had: the slot is free again, never "already running" for good
            current.compareAndSet(j, null);
            return NO_THREAD;
        }
        return STARTED;
    }

    /** The sweep of a dead download's files when no download runs, holding the job slot so none starts meanwhile
     *  (R4-J1); a screen opening runs it, so a dead download's temp file does not stay for good. */
    public static void sweep_idle(File dir) {
        if (!sweeping.compareAndSet(false, true))
            return; // another screen's list is sweeping: this list goes on without waiting for it
        try {
            synchronized (sweep_lock) { // never the job slot: a sweep is no download (R6S-1)
                if (current.get() != null)
                    return; // a download sweeps for itself, inside this lock, before it writes anything
                offline_tiles.sweep(dir);
            }
        } finally {
            sweeping.set(false);
        }
    }

    static final java.util.concurrent.atomic.AtomicBoolean sweeping = new java.util.concurrent.atomic.AtomicBoolean(false);

    // Guards only the two sweeps (a screen's and a download's own): the lines inside take no other lock and call
    // out to nothing but File; a download's sweep waits for a screen's to end, so no file it writes is swept.
    private static final Object sweep_lock = new Object();

    public static boolean running() {
        return current.get() != null;
    }

    public static void cancel() {
        final job j = current.get();
        if (j == null)
            return;
        j.stop.countDown();
        final HttpURLConnection c = j.conn.get();
        if (c != null) { // ends a blocked read at once; a TLS close is network work: never on the main thread
            try {
                new Thread(c::disconnect, "offline_map_cancel").start();
            } catch (Throwable e) {
                // no thread to be had (this runs on the main thread: never throw, R10-J2); the stop latch is counted
                // down, so the download ends at its next check or its read timeout
            }
        }
    }

    static void tell(job j, String phase, long done, long total, long tiles, @Nullable String error, boolean force) {
        final long now = System.nanoTime(); // monotonic; the gap between reports only
        if (!force && now - j.progress_ns < PROGRESS_NS)
            return;
        j.progress_ns = now;
        try {
            final JSONObject o = new JSONObject().put("phase", phase).put("done", done).put("total", total).put("tiles", tiles)
                    .put("n", j.n);
            if (error != null)
                o.put("error", error);
            last_report.set(o);
            j.tell.accept(o);
        } catch (JSONException e) {
            // numbers and plain strings always go into a JSONObject
        } catch (RuntimeException e) {
            // a report that could not be posted: the download goes on and its end is still reported
            Log.d(TAG, "offline map: a report failed: " + e.getClass().getSimpleName());
        }
    }

    static void run(job j, File dir, String url, double[] region) {
        long h = 0;
        File tmp = null, part = null;
        try {
            final String bad = offline_map_logic.url_error(url);
            if (bad != null && !(loopback_http_test && url.startsWith("http://127.0.0.1:")))
                throw new refused_exception(bad);
            if (!dir.isDirectory() && !dir.mkdirs())
                throw new refused_exception("no_folder");
            synchronized (sweep_lock) {
                offline_tiles.sweep(dir); // what a download that died left (R3-J5); only this job writes there now
            }
            final long[] ids = offline_tiles.ids(dir); // every file: an id is never reused while its file is there
            if (offline_tiles.readable_count(dir) >= offline_map_logic.FILES_MAX) // the maps the page shows (R5-J2)
                throw new refused_exception("too_many_maps");
            final long id = offline_map_logic.next_id(ids);
            tell(j, "index", 0, 0, 0, null, true);
            final byte[] first = fetch_bytes(j, url, 0, FIRST_READ);
            final JSONObject open = answer(NativeParser.pm_open(first, region_json(region)));
            h = open.getLong("h");
            if (offline_map_logic.mime_of(open.optInt("tile_type")) == null)
                throw new refused_exception("tile_type"); // no screen can draw it (R3-J3)
            if (!offline_map_logic.served_compression(open.optInt("tile_compression")))
                throw new refused_exception("tile_compression"); // brotli / zstd tiles cannot be served as they are
            int leaves = 0;
            long leaf_bytes = 0;
            // each answer names every leaf still missing; one pass reads a level, the engine stops at 4 levels and
            // 100000 leaves, so this ends
            for (JSONArray need = open.getJSONArray("leaves"); need.length() > 0; ) {
                JSONArray next = need;
                for (int i = 0; i < need.length(); i++) {
                    final JSONArray r = need.getJSONArray(i);
                    final long off = r.getLong(0), len = r.getLong(1);
                    if (len <= 0 || len > offline_map_logic.DIR_BYTES_MAX)
                        throw new refused_exception("bad_directory"); // the engine's DIR_MAX: not fetched at all (R4-P1)
                    leaf_bytes += len;
                    if (leaf_bytes > offline_map_logic.LEAF_BYTES_TOTAL_MAX)
                        throw new refused_exception("too_large"); // the index alone is too big: bounded before it is fetched (R5S-J4)
                    next = answer(NativeParser.pm_leaf(h, off, fetch_bytes(j, url, off, (int) len))).getJSONArray("leaves");
                    leaves++;
                    tell(j, "index", leaves, 0, 0, null, false);
                }
                need = next;
            }
            final JSONArray meta = open.getJSONArray("meta");
            final long meta_len = meta.getLong(1);
            if (meta_len < 0 || meta_len > 16L << 20)
                throw new refused_exception("bad_metadata");
            final byte[] metadata = meta_len == 0 ? new byte[0] : fetch_bytes(j, url, meta.getLong(0), (int) meta_len);
            final JSONArray rj = answer(NativeParser.pm_ranges(h)).getJSONArray("ranges");
            final long[][] ranges = new long[rj.length()][];
            for (int i = 0; i < rj.length(); i++)
                ranges[i] = new long[]{rj.getJSONArray(i).getLong(0), rj.getJSONArray(i).getLong(1)};
            if (ranges.length == 0)
                throw new refused_exception("no_tiles"); // the file has nothing in this area or at these zoom levels (R3-J4)
            final long total = offline_map_logic.ranges_bytes(ranges);
            if (total < 0)
                throw new refused_exception("too_large");
            if (!offline_map_logic.room_for(total, dir.getUsableSpace()))
                throw new refused_exception("no_space");
            tmp = new File(dir, "tmp_" + id + ".ranges");
            long done = 0;
            tell(j, "tiles", 0, total, 0, null, true); // the index is read: the bar has a size from here (R8S-2)
            try (OutputStream file = local_out(tmp)) {
                final long[] told = {0};
                // a range can be hundreds of MB: progress is told as its bytes arrive (throttled in tell), not per range
                final OutputStream o = new java.io.FilterOutputStream(file) {
                    @Override
                    public void write(byte[] b, int off, int len) throws IOException {
                        file.write(b, off, len);
                        final long was = told[0];
                        told[0] += len;
                        // the first bytes after the index and every whole MB are told at once; between, throttled
                        tell(j, "tiles", told[0], total, 0, null, was == 0 || (was >> 20) != (told[0] >> 20));
                    }
                };
                for (long[] r : ranges) {
                    fetch(j, url, r[0], r[1], o);
                    done += r[1];
                    told[0] = done;
                    tell(j, "tiles", done, total, 0, null, false);
                }
            }
            tell(j, "write", total, total, 0, null, true);
            final byte[] head = NativeParser.pm_head(h, metadata);
            if (head == null)
                throw new refused_exception("cannot_write");
            part = new File(dir, offline_map_logic.file_name(id) + ".part");
            final long tiles;
            try {
                tiles = write(j, h, head, ranges, tmp, part);
            } catch (refused_exception | stopped_exception e) {
                throw e;
            } catch (IOException e) {
                throw new refused_exception("cannot_write"); // the phone's storage, not the server (R5S-J2)
            }
            final File out = new File(dir, offline_map_logic.file_name(id));
            if (!part.renameTo(out))
                throw new refused_exception("cannot_write");
            part = null;
            Log.d(TAG, "offline map: saved, " + tiles + " tile blobs, " + out.length() + " bytes, " + leaves + " leaf directories read");
            tell(j, "done", total, total, tiles, null, true);
        } catch (stopped_exception e) {
            Log.d(TAG, "offline map: download cancelled");
            tell(j, "cancelled", 0, 0, 0, null, true);
        } catch (refused_exception e) {
            Log.d(TAG, "offline map: download failed: " + e.why);
            tell(j, "error", 0, 0, 0, e.why, true);
        } catch (retry_exception e) {
            if (j.stopped()) { // a Cancel that landed on the last busy answer
                Log.d(TAG, "offline map: download cancelled");
                tell(j, "cancelled", 0, 0, 0, null, true);
            } else {
                Log.d(TAG, "offline map: download failed: the server stayed busy"); // it answered: not "no answer" (R7S-2)
                tell(j, "error", 0, 0, 0, "server_busy", true);
            }
        } catch (Throwable t) {
            if (j.stopped()) { // a cancel that ended a read shows up as an IOException of the read
                Log.d(TAG, "offline map: download cancelled");
                tell(j, "cancelled", 0, 0, 0, null, true);
            } else {
                Log.d(TAG, "offline map: download failed: " + t.getClass().getSimpleName());
                tell(j, "error", 0, 0, 0, "network", true);
            }
        } finally {
            if (h != 0)
                NativeParser.pm_close(h);
            if (tmp != null && tmp.exists() && !tmp.delete())
                Log.d(TAG, "offline map: a temp file could not be removed");
            if (part != null && part.exists() && !part.delete())
                Log.d(TAG, "offline map: a part file could not be removed");
        }
    }

    static String region_json(double[] r) throws JSONException {
        return new JSONObject().put("min_lon", r[0]).put("min_lat", r[1]).put("max_lon", r[2]).put("max_lat", r[3])
                .put("min_zoom", (int) r[4]).put("max_zoom", (int) r[5]).toString();
    }

    /** An engine answer; its "error" becomes a refusal (the engine's words name a format, never a place). */
    static JSONObject answer(@Nullable String s) throws refused_exception {
        if (s == null)
            throw new refused_exception("engine");
        try {
            final JSONObject o = new JSONObject(s);
            if (o.has("error"))
                throw new refused_exception(offline_map_logic.engine_reason(o.optString("error")));
            return o;
        } catch (JSONException e) {
            throw new refused_exception("engine");
        }
    }

    /** head, then each tile blob the engine names, copied from the fetched ranges. Returns the blob count. */
    static long write(job j, long h, byte[] head, long[][] ranges, File tmp, File part) throws IOException {
        final long[] starts = offline_map_logic.starts(ranges);
        long n = 0;
        try (RandomAccessFile in = new RandomAccessFile(tmp, "r");
             FileOutputStream os = new FileOutputStream(part)) {
            final FileChannel ic = in.getChannel(), oc = os.getChannel();
            os.write(head);
            for (int from = 0; ; from += DATA_BATCH) {
                if (j.stopped())
                    throw new stopped_exception();
                final long[] d = NativeParser.pm_data(h, from, DATA_BATCH);
                if (d == null)
                    throw new refused_exception("cannot_write");
                if (d.length == 0)
                    break;
                for (int i = 0; i + 1 < d.length; i += 2) {
                    final long pos = offline_map_logic.locate(ranges, starts, d[i], d[i + 1]);
                    if (pos < 0)
                        throw new refused_exception("cannot_write");
                    for (long left = d[i + 1], at = pos; left > 0; ) {
                        final long k = ic.transferTo(at, left, oc);
                        if (k <= 0)
                            throw new refused_exception("cannot_write");
                        at += k;
                        left -= k;
                    }
                    n++;
                }
            }
            os.getFD().sync();
        }
        return n;
    }

    static byte[] fetch_bytes(job j, String url, long start, int len) throws IOException {
        final ByteArrayOutputStream b = new ByteArrayOutputStream(Math.min(len, 1 << 20));
        fetch(j, url, start, len, b);
        return b.toByteArray();
    }

    /** Bytes [start, start + len) of the file into sink, tried TRIES times; a part that is not that range is refused.
     *  The bytes a try wrote before it broke are counted (R3-J1): the next try goes on from there. A part shorter than
     *  asked is taken only when the server says it ends at the file's end (part_len), never by its length (R3-J2). */
    static void fetch(job j, String url, long start, long len, OutputStream sink) throws IOException {
        final long[] got = {0};
        final boolean[] at_end = {false};
        IOException last = null;
        for (int t = 0; t < TRIES; t++) {
            final long before = got[0];
            if (t > 0) {
                final long gap = last instanceof retry_exception ? Math.max(TRY_GAP_MS, ((retry_exception) last).wait_ms) : TRY_GAP_MS;
                try {
                    if (j.stop.await(gap, TimeUnit.MILLISECONDS))
                        throw new stopped_exception();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new stopped_exception();
                }
            }
            try {
                fetch_once(j, url, start + got[0], len - got[0], sink, got, at_end);
                if (got[0] == len)
                    return;
                if (at_end[0] && got[0] > 0) {
                    if (start == 0)
                        return; // the first read of a file under 16 KB
                    throw new refused_exception("file_cut"); // the file is shorter than its own index says (R4-J2)
                }
            } catch (refused_exception | stopped_exception e) {
                throw e;
            } catch (IOException e) {
                if (j.stopped())
                    throw new stopped_exception();
                last = e;
                if (got[0] - before >= PROGRESS_MIN && !(e instanceof retry_exception))
                    t = -1; // a real step forward (at least 4 KB): try again at once, TRIES counts tries without one
                // (R6S-2); such requests are at most len / 4 KB, and a server that cuts every answer shorter gets the
                // 2 s gap and three tries (R7-J1)
            }
        }
        if (last != null)
            throw last;
        throw new refused_exception("short_answer");
    }

    /** One request; every byte written to sink is added to got[0] as it goes; at_end[0]: the part ends the file. */
    static void fetch_once(job j, String url, long start, long len, OutputStream sink, long[] got, boolean[] at_end) throws IOException {
        if (j.stopped())
            throw new stopped_exception();
        final HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        j.conn.set(c);
        try {
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setInstanceFollowRedirects(false); // the page says "from the address you type and from nowhere else" (R12S-1)
            c.setRequestProperty("Range", "bytes=" + start + "-" + (start + len - 1));
            c.setRequestProperty("Accept-Encoding", "identity");
            if (j.etag != null && !j.etag.startsWith("W/")) // If-Match compares strongly: a weak tag never matches (R5S-J1)
                c.setRequestProperty("If-Match", j.etag);
            if (j.stopped())
                throw new stopped_exception();
            final int status = c.getResponseCode();
            if (status == 200)
                throw new refused_exception("no_range_support");
            if (status >= 300 && status < 400)
                throw new refused_exception("redirected");
            if (status == 404 || status == 410)
                throw new refused_exception("not_found");
            if (status == 401 || status == 403)
                throw new refused_exception("refused_by_server");
            if (status == 412)
                throw new refused_exception("file_changed");
            if (status == 206 && !offline_map_logic.same_file(j, c.getHeaderField("ETag"), c.getHeaderField("Last-Modified"),
                    offline_map_logic.range_total(c.getHeaderField("Content-Range"))))
                throw new refused_exception("file_changed");
            final long want = offline_map_logic.part_len(status, c.getHeaderField("Content-Range"), start, len);
            if (want < 0) {
                if (offline_map_logic.retryable(status)) // 5xx, 429, 408: busy, not refused (R5S-J3)
                    throw new retry_exception(offline_map_logic.retry_after_ms(c.getHeaderField("Retry-After")));
                throw new refused_exception("bad_answer");
            }
            at_end[0] = want < len; // part_len takes a short part only when it ends at the file's end
            long n = 0;
            final byte[] buf = new byte[65536];
            try (InputStream in = c.getInputStream()) {
                while (n < want) {
                    if (j.stopped())
                        throw new stopped_exception();
                    final int k = in.read(buf, 0, (int) Math.min(buf.length, want - n));
                    if (k < 0)
                        break;
                    try {
                        sink.write(buf, 0, k);
                    } catch (IOException e) {
                        throw new refused_exception("cannot_write"); // the phone's storage: never retried as a read (R5S-J2)
                    }
                    n += k;
                    got[0] += k;
                }
            }
            if (n < want)
                throw new IOException("the answer ended early");
        } finally {
            j.conn.set(null);
            c.disconnect();
        }
    }
}
