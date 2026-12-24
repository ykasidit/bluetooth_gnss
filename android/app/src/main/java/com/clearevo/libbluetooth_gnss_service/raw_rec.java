package com.clearevo.libbluetooth_gnss_service;

import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;

import com.clearevo.bluetooth_gnss.shell_logic;

import org.jspecify.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * The raw recorder (docs/live_data_spec.md section 3): the last 24 hours of the exact bytes that came in and went out,
 * before any decoding, in the app's private folder; raw_format has the format and the rules. One per process: one
 * daemon thread owns the files and the state, the readers only offer() to a bounded queue. The setting is read each
 * time the thread wakes, so it works at once. The trace gets states and counts, never a byte of it.
 */
public final class raw_rec {
    static final String TAG = "raw_rec";
    public static final String PREF = "raw_keep"; // on unless false
    public static final String DIR = "raw"; // under getFilesDir(); in no backup (res/xml)
    static final String INSTALL = "install_id";

    static final int QUEUE_MAX = 20_000;
    static final long QUEUE_BYTES_MAX = 8L * 1000 * 1000;
    static final long WRITE_MS = 1000; // one write a second
    static final long IDLE_MS = 60_000; // the wait while nothing comes; new data, a command or the page end it
    static final long QUIET_SEAL_MS = 5 * 60_000; // nothing came: the segment is closed
    static final long SPACE_MS = 10_000; // how often the free space is asked while writing
    static final long RETRY_MS = 60_000; // after a full disk or an IO error
    static final long EPISODE_MS = 10 * 60_000; // a stop within this of the last one is the same episode in the trace
    static final long HOUSE_MS = 3600_000; // retention while idle
    static final long ANSWER_MS = 20_000; // "Delete now" waits at most this for the thread (it may be gzipping)

    /** What the recorder needs from outside: Android's, or a test's. */
    static final class env {
        final File dir;
        final LongSupplier wall_ms;
        final LongSupplier mono_ms; // counts deep sleep too
        final BooleanSupplier keep;
        final LongSupplier free; // bytes left on the storage
        final LongSupplier floor; // what is left to others (shell_logic.free_floor)
        final Supplier<String> version;
        final Supplier<String> boot;

        env(File dir, LongSupplier wall_ms, LongSupplier mono_ms, BooleanSupplier keep, LongSupplier free, LongSupplier floor,
            Supplier<String> version, Supplier<String> boot) {
            this.dir = dir;
            this.wall_ms = wall_ms;
            this.mono_ms = mono_ms;
            this.keep = keep;
            this.free = free;
            this.floor = floor;
            this.version = version;
            this.boot = boot;
        }
    }

    static final class item {
        final String source;
        final raw_format.rec r;

        item(String source, raw_format.rec r) {
            this.source = source;
            this.r = r;
        }
    }

    enum what { WAKE, SEAL, DELETE }

    static final class cmd {
        final what w;
        final CountDownLatch done = new CountDownLatch(1);
        volatile long bytes = -1; // DELETE: how much went

        cmd(what w) {
            this.w = w;
        }
    }

    /** The recorder. Fields without a word on threads belong to its own thread. */
    static final class state {
        final env e;
        final BlockingQueue<item> q = new LinkedBlockingQueue<>(QUEUE_MAX); // any thread offers
        final AtomicLong q_bytes = new AtomicLong();
        final AtomicLong dropped = new AtomicLong(); // reads the full queue refused, any thread
        final BlockingQueue<cmd> ctl = new ArrayBlockingQueue<>(16); // any thread
        final AtomicBoolean stopped = new AtomicBoolean();
        volatile boolean on; // offers are taken
        volatile boolean idle; // the thread is in its long wait: an offer wakes it
        volatile boolean full; // stopped for want of space or an IO error (the page says so)
        volatile @Nullable Thread thread;

        final HashMap<String, Long> ended = new HashMap<>(); // this run's segments: when their last data came, monotonic
        final long wall0, mono0; // the wall clock as this run began: a later jump of it makes no file older
        @Nullable FileOutputStream os;
        @Nullable File file;
        String source = "";
        long seq; // the last one given
        long opened_ms, turn_ms, last_data_ms, bytes, space_ms, house_ms, retry_ms;
        long good_ms; // since when it goes on after a stop
        boolean told_on, told_stop, started;

        state(env e) {
            this.e = e;
            wall0 = e.wall_ms.getAsLong();
            mono0 = e.mono_ms.getAsLong();
        }
    }

    private raw_rec() {
    }

    static final AtomicReference<@Nullable state> CUR = new AtomicReference<>();
    /** CUR while it takes data, else null: what an offer reads. */
    static volatile @Nullable state g_on;
    /** The kind of source of the link being opened ("bt", "usb", "tcp", "demo"...), never a name or an address. */
    static volatile String g_source = "";

    // ---- the service's side: never blocks, one volatile read while off ----

    public static void source(@Nullable String kind) {
        g_source = kind == null ? "" : kind;
    }

    public static void offer(int kind, int flags, byte @Nullable [] buf, int n) {
        final state s = g_on;
        if (s != null && buf != null)
            offer(s, kind, flags, buf, n);
    }

    public static void mark(String text) {
        final state s = g_on;
        if (s != null) {
            final byte[] b = text.getBytes(StandardCharsets.UTF_8);
            offer(s, raw_format.MARK, 0, b, b.length);
        }
    }

    /** Bytes on their way to the receiver, handed back for the link; a link that writes nothing (Bluetooth LE) sends none. */
    public static byte[] tx(@Nullable gnss_link l, byte[] b) {
        if (g_on != null && l != null && l.takes_writes())
            offer(raw_format.TX, 0, b, b.length);
        return b;
    }

    static void offer(state s, int kind, int flags, byte[] buf, int n) {
        final long at = s.e.mono_ms.getAsLong();
        final String src = g_source;
        for (int from = 0; from < n; from += raw_format.BYTES_MAX) {
            final byte[] b = java.util.Arrays.copyOfRange(buf, from, Math.min(n, from + raw_format.BYTES_MAX));
            if (s.q_bytes.addAndGet(b.length) > QUEUE_BYTES_MAX || !s.q.offer(new item(src, new raw_format.rec(at, kind, 0, flags, b)))) {
                s.q_bytes.addAndGet(-b.length);
                s.dropped.incrementAndGet();
                return;
            }
        }
        if (s.idle)
            wake(s);
    }

    static void wake(state s) {
        s.ctl.offer(new cmd(what.WAKE)); // full: it is awake already
    }

    /** The service ends (Exit app, no session left): what is queued is written and the segment closed. Never blocks. */
    public static void seal() {
        final state s = CUR.get();
        if (s != null)
            s.ctl.offer(new cmd(what.SEAL));
    }

    // ---- start and stop ----

    /** The process begins (gnss_app). */
    public static void init(Context ctx) {
        try {
            final File dir = new File(ctx.getFilesDir(), DIR);
            start(new env(dir, System::currentTimeMillis, SystemClock::elapsedRealtime, () -> pref(ctx), dir::getUsableSpace, raw_rec::floor,
                    () -> version(ctx), () -> "" + Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.BOOT_COUNT, -1)));
        } catch (RuntimeException ex) {
            Log.always(TAG, "raw data: not started (" + ex.getClass().getSimpleName() + ")");
        }
    }

    static boolean pref(Context ctx) {
        try {
            return ctx.getSharedPreferences(flutter_prefs.FILE, Context.MODE_PRIVATE).getBoolean(flutter_prefs.store_key(PREF), true);
        } catch (ClassCastException ex) {
            return true; // not a switch's value: the default
        }
    }

    static String version(Context ctx) {
        try {
            final String v = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
            return v == null ? "" : v;
        } catch (android.content.pm.PackageManager.NameNotFoundException ex) {
            return "";
        }
    }

    static long floor() {
        final bluetooth_gnss_service svc = bluetooth_gnss_service.curInstance;
        return shell_logic.free_floor(svc == null ? java.util.Set.of() : new java.util.HashSet<>(svc.rec_files_open()));
    }

    /** Starts the recorder, null when one runs. */
    static @Nullable state start(env e) {
        final state s = new state(e);
        if (!CUR.compareAndSet(null, s))
            return null;
        final Thread t = new Thread(() -> run(s), "raw_rec");
        t.setDaemon(true);
        s.thread = t;
        t.start();
        return s;
    }

    /** Ends the thread; what is queued is written first. True when it ended within ms. */
    static boolean stop(state s, long ms) throws InterruptedException {
        s.stopped.set(true);
        wake(s);
        final Thread t = s.thread;
        if (t != null)
            t.join(ms);
        return t == null || !t.isAlive();
    }

    // ---- the thread ----

    static void run(state s) {
        Log.set_quiet(false);
        cmd c = null;
        try {
            while (!s.stopped.get()) {
                step(s, c);
                s.idle = s.os == null;
                final long wait = s.idle ? (s.q.isEmpty() ? IDLE_MS : 0) : Math.max(1, s.turn_ms + WRITE_MS - s.e.mono_ms.getAsLong());
                c = s.ctl.poll(Math.min(wait, IDLE_MS), TimeUnit.MILLISECONDS);
                s.idle = false;
            }
            step(s, new cmd(what.SEAL));
        } catch (InterruptedException ex) {
            // nobody interrupts it; the leftover segment is closed at the next start
        } finally {
            g_on = null;
            s.on = false;
            CUR.compareAndSet(s, null);
        }
    }

    /** One turn, supervised: a throw is counted, the segment left as it is (closed at the next house keeping), and it goes on. */
    static void step(state s, @Nullable cmd c) {
        try {
            turn(s, c);
            if (s.full && s.on) {
                s.full = false;
                s.good_ms = s.turn_ms;
            }
            if (s.told_stop && !s.full && s.turn_ms - s.good_ms >= EPISODE_MS) {
                s.told_stop = false;
                Log.repeat_reset("raw data: stopped"); // before that, a stop is one of the same episode: counted
            }
        } catch (IOException | RuntimeException ex) {
            abandon(s);
            pause(s);
            s.told_stop = true;
            Log.repeat(TAG, "raw data: stopped", "raw data: not being kept for now (" + ex.getClass().getSimpleName() + "), tried again each minute");
        } finally {
            if (c != null)
                c.done.countDown();
        }
    }

    static void turn(state s, @Nullable cmd c) throws IOException {
        final long now = s.e.mono_ms.getAsLong();
        s.turn_ms = now;
        switch_to(s, s.e.keep.getAsBoolean(), now); // first: what comes while a killed run's segment is closed waits in the queue
        if (!s.started) {
            begin(s);
            s.started = true;
        }
        if (c != null && c.w == what.DELETE)
            c.bytes = delete_all(s);
        write(s, now);
        final boolean quiet = s.os != null && now - s.last_data_ms >= QUIET_SEAL_MS;
        if (s.os != null && (!s.on || quiet || (c != null && c.w == what.SEAL) || now - s.opened_ms >= raw_format.SEGMENT_MS))
            seal(s);
        if (now - s.house_ms >= HOUSE_MS)
            house(s, 0);
    }

    /** The setting, and the retry after a full disk. */
    static void switch_to(state s, boolean keep, long now) {
        if (keep != s.told_on) {
            s.told_on = keep;
            Log.always(TAG, keep ? "raw data: the last 24 hours are kept" : "raw data: turned off, nothing new is kept");
        }
        final boolean on = keep && (!s.full || now - s.retry_ms >= RETRY_MS);
        if (on == s.on)
            return;
        s.on = on;
        if (CUR.get() == s)
            g_on = on ? s : null;
        if (on && s.full)
            offer(s, raw_format.MARK, 0, "again after a stop: no space or a write error".getBytes(StandardCharsets.UTF_8), 45);
    }

    static void pause(state s) {
        g_on = null;
        s.on = false;
        s.full = true;
        s.retry_ms = s.e.mono_ms.getAsLong();
        drain(s); // nowhere to put it
    }

    static List<item> drain(state s) {
        final ArrayList<item> l = new ArrayList<>();
        s.q.drainTo(l);
        long n = 0;
        for (item i : l)
            n += i.r.bytes.length;
        s.q_bytes.addAndGet(-n);
        return l;
    }

    static void write(state s, long now) throws IOException {
        final List<item> l = drain(s);
        final long lost = s.dropped.getAndSet(0);
        if (lost > 0) {
            final byte[] b = ("dropped " + lost).getBytes(StandardCharsets.UTF_8);
            l.add(new item(l.isEmpty() ? g_source : l.get(l.size() - 1).source, new raw_format.rec(now, raw_format.MARK, 0, 0, b)));
            Log.repeat(TAG, "raw data: dropped", "raw data: the queue was full, " + lost + " reads are not in the raw data");
        }
        if (l.isEmpty() || !s.on) // turned off: what came since the last write is not kept either
            return;
        for (int i = 0; i < l.size(); ) {
            final ArrayList<raw_format.rec> run = new ArrayList<>(); // of one source: it is the header's
            final String src = l.get(i).source;
            for (; i < l.size() && l.get(i).source.equals(src); i++)
                run.add(l.get(i).r);
            for (int k = 0; k < run.size(); ) {
                if (s.os != null && (!s.source.equals(src) || s.bytes >= raw_format.SEGMENT_BYTES))
                    seal(s);
                if (now - s.space_ms >= SPACE_MS)
                    room(s, now);
                final FileOutputStream os = s.os != null ? s.os : open(s, src);
                final int n = raw_format.batch_fit(run, k);
                final byte[] b = raw_format.data(run, k, k + n, s.e.wall_ms.getAsLong() - s.e.mono_ms.getAsLong()); // both now: closing a segment takes seconds
                os.write(b);
                s.bytes += b.length;
                s.last_data_ms = now;
                k += n;
            }
        }
    }

    static FileOutputStream open(state s, String src) throws IOException {
        house(s, raw_format.SEGMENT_BYTES);
        room(s, s.e.mono_ms.getAsLong());
        final long wall = s.e.wall_ms.getAsLong(), now = s.e.mono_ms.getAsLong();
        final File f = new File(s.e.dir, raw_format.name_of(wall, ++s.seq));
        final FileOutputStream os = new FileOutputStream(f);
        s.os = os;
        s.file = f;
        s.source = src;
        s.opened_ms = now;
        s.last_data_ms = now;
        final byte[] h = raw_format.header("Bluetooth GNSS", s.e.version.get(), install(s), s.e.boot.get(), s.seq, wall, now, src);
        os.write(h);
        s.bytes = h.length;
        return os;
    }

    /** Throws when the storage is nearly full also without the closed segments. */
    static void room(state s, long now) throws IOException {
        s.space_ms = now;
        if (s.e.free.getAsLong() >= s.e.floor.getAsLong())
            return;
        house(s, 0);
        if (s.e.free.getAsLong() < s.e.floor.getAsLong())
            throw new IOException("storage nearly full");
    }

    static void close_file(state s) throws IOException {
        final FileOutputStream os = s.os;
        final File f = s.file;
        s.os = null;
        s.file = null;
        if (f != null)
            s.ended.put(base(f.getName()), s.last_data_ms);
        if (os != null)
            os.close();
    }

    static void abandon(state s) {
        try {
            close_file(s);
        } catch (IOException ex) {
            // what was written stays; a torn end is dropped when it is gzipped
        }
    }

    static void seal(state s) throws IOException {
        close_file(s);
        house(s, 0);
    }

    /** The first turn of a process: the folder, the number to go on from. */
    static void begin(state s) throws IOException {
        if (!s.e.dir.isDirectory() && !s.e.dir.mkdirs() && !s.e.dir.isDirectory())
            throw new IOException("no folder");
        int left = 0;
        for (File f : files(s.e.dir)) {
            final raw_format.name n = raw_format.parse_name(f.getName());
            if (n != null) {
                s.seq = Math.max(s.seq, n.seq);
                left += n.gz ? 0 : 1;
            }
        }
        if (left > 0)
            Log.always(TAG, "raw data: " + left + " segments of an earlier run were left open, closing them");
        house(s, 0);
    }

    static String base(String name) {
        return name.substring(0, name.indexOf(raw_format.PLAIN));
    }

    static List<File> files(File dir) {
        final File[] l = dir.listFiles();
        return l == null ? List.of() : List.of(l);
    }

    /** What is over the 24 hours, the size or the free space goes, then closed plain segments are gzipped. reserve: for the segment about to be opened. */
    static void house(state s, long reserve) {
        s.house_ms = s.e.mono_ms.getAsLong();
        retain(s, reserve);
        for (File f : files(s.e.dir)) {
            final raw_format.name n = raw_format.parse_name(f.getName());
            if (n == null || (n.gz && !n.tmp) || f.equals(s.file))
                continue;
            if (n.tmp) {
                f.delete(); // a gzip that was cut short; its plain file is still there
                continue;
            }
            retain(s, reserve + f.length()); // both files exist for a moment
            try {
                if (f.exists())
                    gzip(f);
                Log.repeat_reset("raw data: gzip");
            } catch (IOException ex) {
                Log.repeat(TAG, "raw data: gzip", "raw data: a segment stays uncompressed for now (" + ex.getClass().getSimpleName() + ")");
            }
        }
    }

    static void retain(state s, long reserve) {
        final long now = s.wall0 + (s.e.mono_ms.getAsLong() - s.mono0);
        final ArrayList<raw_format.seg> l = new ArrayList<>();
        for (File f : files(s.e.dir)) {
            final raw_format.name n = raw_format.parse_name(f.getName());
            if (n == null)
                continue;
            final Long end = s.ended.get(base(f.getName()));
            final boolean open = f.equals(s.file);
            l.add(new raw_format.seg(f.getName(), n.seq, f.length(), open ? now : end == null ? f.lastModified() : s.wall0 + (end - s.mono0), open));
        }
        final long cap = raw_format.KEEP_BYTES - reserve - (s.file == null ? 0 : raw_format.SEGMENT_BYTES - Math.min(s.bytes, raw_format.SEGMENT_BYTES));
        for (String n : raw_format.retention(l, now, raw_format.KEEP_MS, cap, s.e.free.getAsLong(), s.e.floor.getAsLong())) {
            if (new File(s.e.dir, n).delete())
                s.ended.remove(base(n));
        }
    }

    /** A closed plain segment -> .gz (temp name, fsync, rename), its torn tail dropped; one without a data batch goes. */
    static void gzip(File f) throws IOException {
        final long mtime = f.lastModified();
        final long end;
        int batches = 0;
        try (InputStream in = new FileInputStream(f)) {
            final raw_format.reader r = new raw_format.reader(in);
            for (raw_format.batch b = raw_format.next(r); b != null; b = raw_format.next(r))
                batches += b.header == null ? 1 : 0;
            end = r.good_end;
        }
        if (batches == 0) {
            f.delete();
            return;
        }
        final File tmp = new File(f.getPath() + ".gz.tmp"), gz = new File(f.getPath() + ".gz");
        try (FileInputStream in = new FileInputStream(f); FileOutputStream os = new FileOutputStream(tmp); GZIPOutputStream z = new GZIPOutputStream(os, 64 * 1024)) {
            final byte[] b = new byte[64 * 1024];
            for (long at = 0; at < end; ) {
                final int n = in.read(b, 0, (int) Math.min(b.length, end - at));
                if (n < 0)
                    throw new IOException("the segment got shorter");
                z.write(b, 0, n);
                at += n;
            }
            z.finish();
            os.getFD().sync();
        } catch (IOException ex) {
            tmp.delete();
            throw ex;
        }
        tmp.setLastModified(mtime); // its age, for the next run
        Files.move(tmp.toPath(), gz.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        f.delete();
    }

    static String install(state s) throws IOException {
        final File f = new File(s.e.dir, INSTALL);
        if (f.isFile() && f.length() == 36)
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        final String id = UUID.randomUUID().toString();
        Files.write(f.toPath(), id.getBytes(StandardCharsets.UTF_8));
        return id;
    }

    static long delete_all(state s) {
        export_cancel(); // a copy being made is of what goes now
        drain(s);
        s.dropped.set(0);
        abandon(s);
        long n = 0;
        for (File f : files(s.e.dir)) {
            final long len = f.length();
            if (raw_format.parse_name(f.getName()) != null && f.delete())
                n += len;
        }
        s.ended.clear();
        Log.always(TAG, "raw data: deleted by the person");
        return n;
    }

    // ---- the page's side (a worker thread) ----

    /** {on, full, bytes, files, oldest_ms (0 = none)}; also makes the thread read the setting now. */
    public static Map<String, Object> status() {
        final HashMap<String, Object> m = new HashMap<>();
        final state s = CUR.get();
        long bytes = 0, oldest = 0, oldest_seq = Long.MAX_VALUE;
        int n = 0;
        if (s != null) {
            wake(s);
            for (File f : files(s.e.dir)) {
                final raw_format.name x = raw_format.parse_name(f.getName());
                if (x == null || x.tmp)
                    continue;
                bytes += f.length();
                n++;
                if (x.seq < oldest_seq) {
                    oldest_seq = x.seq;
                    oldest = x.start_ms;
                }
            }
        }
        m.put("on", s != null && s.e.keep.getAsBoolean());
        m.put("full", s != null && s.full);
        m.put("bytes", bytes);
        m.put("files", n);
        m.put("oldest_ms", oldest);
        final job j = JOB.get();
        if (j != null) {
            m.put("export_done", j.done.get());
            m.put("export_total", j.total);
        }
        return m;
    }

    /** "Delete now": everything kept, also what is being written. The bytes that went, -1 when the thread gave no answer in time. */
    public static long delete_now() throws InterruptedException {
        final state s = CUR.get();
        if (s == null)
            return -1;
        final cmd c = new cmd(what.DELETE);
        if (!s.ctl.offer(c, ANSWER_MS, TimeUnit.MILLISECONDS) || !c.done.await(ANSWER_MS, TimeUnit.MILLISECONDS))
            return -1;
        return c.bytes;
    }

    /** A copy being made for sharing: one at a time. */
    static final class job {
        final AtomicBoolean cancelled = new AtomicBoolean();
        final AtomicLong done = new AtomicLong(); // bytes read of the kept files
        volatile long total;
    }

    /** The shared copies' names begin so ("Delete now" takes them from the share folder too). */
    public static final String SHARE_PREFIX = "bluetooth_gnss_receiver_data_";
    static final AtomicReference<@Nullable job> JOB = new AtomicReference<>();
    public static final String E_BUSY = "busy", E_EMPTY = "empty", E_FULL = "storage_full", E_CANCELLED = "cancelled", E_IO = "io_failed";

    public static void export_cancel() {
        final job j = JOB.get();
        if (j != null)
            j.cancelled.set(true);
    }

    /**
     * The receiver's bytes alone (kind RX, in order; a DEMO replay is no receiver's) as one .gz in `dir`: {name, bytes, reads} or {error}. Streamed; what
     * is written meanwhile may be in it or not.
     */
    public static Map<String, Object> export(File dir, long floor) {
        final HashMap<String, Object> m = new HashMap<>();
        final job j = new job();
        final state s = CUR.get();
        if (s == null || !JOB.compareAndSet(null, j)) {
            m.put("error", s == null ? E_EMPTY : E_BUSY);
            return m;
        }
        File out = null;
        boolean ok = false;
        try {
            final List<File> l = in_order(s.e.dir);
            long total = 0;
            for (File f : l)
                total += f.length();
            j.total = total;
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory())
                throw new IOException("no folder");
            if (dir.getUsableSpace() - total < floor) {
                m.put("error", E_FULL);
                return m;
            }
            final String at = raw_format.STAMP.format(java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(s.e.wall_ms.getAsLong()), java.time.ZoneOffset.UTC));
            out = new File(dir, SHARE_PREFIX + at + "_UTC.log.gz");
            long bytes = 0;
            try (GZIPOutputStream z = new GZIPOutputStream(new FileOutputStream(out), 64 * 1024)) {
                for (File f : l)
                    bytes += export_one(f, z, j);
            }
            if (j.cancelled.get() || bytes == 0) {
                m.put("error", j.cancelled.get() ? E_CANCELLED : E_EMPTY);
                return m;
            }
            ok = true;
            m.put("name", out.getName());
            m.put("bytes", bytes);
            m.put("file_bytes", out.length());
            Log.always(TAG, "raw data: " + bytes + " bytes of the receiver's data made into a file to share");
        } catch (IOException | RuntimeException ex) {
            Log.repeat(TAG, "raw data: share", "raw data: the file to share could not be made (" + ex.getClass().getSimpleName() + ")");
            m.put("error", dir.getUsableSpace() < floor ? E_FULL : E_IO);
        } finally {
            if (!ok && out != null)
                out.delete();
            JOB.set(null);
        }
        return m;
    }

    /** The kept segments by number, one file each. */
    static List<File> in_order(File dir) {
        final java.util.TreeMap<Long, File> t = new java.util.TreeMap<>();
        for (File f : files(dir)) {
            final raw_format.name n = raw_format.parse_name(f.getName());
            if (n != null && !n.tmp && (n.gz || !t.containsKey(n.seq))) // both exist for a moment: the .gz is whole
                t.put(n.seq, f);
        }
        return new ArrayList<>(t.values());
    }

    static long export_one(File f, GZIPOutputStream z, job j) throws IOException {
        long bytes = 0;
        final long len = f.length();
        try (InputStream in = open_segment(f)) {
            final raw_format.reader r = new raw_format.reader(in);
            for (raw_format.batch b = raw_format.next(r); b != null && !j.cancelled.get(); b = raw_format.next(r)) {
                if (b.header != null && raw_format.is_demo(b.header))
                    break;
                for (raw_format.rec x : b.recs)
                    if (x.kind == raw_format.RX) {
                        z.write(x.bytes);
                        bytes += x.bytes.length;
                    }
            }
        }
        j.done.addAndGet(len);
        return bytes;
    }

    /** A segment to read, plain or .gz; one gzipped or deleted meanwhile is looked for under its other name, else empty. */
    static InputStream open_segment(File f) throws IOException {
        File g = f;
        if (!g.isFile() && g.getName().endsWith(raw_format.PLAIN))
            g = new File(f.getPath() + ".gz");
        if (!g.isFile())
            return new ByteArrayInputStream(new byte[0]);
        final InputStream in = new BufferedInputStream(new FileInputStream(g), 64 * 1024);
        if (!g.getName().endsWith(".gz"))
            return in;
        try {
            return new GZIPInputStream(in, 64 * 1024);
        } catch (IOException ex) {
            in.close();
            return new ByteArrayInputStream(new byte[0]); // a damaged file: the others are still shared
        }
    }
}
