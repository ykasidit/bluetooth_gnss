package com.clearevo.bluetooth_gnss;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The one writer of the saved connect args (last_connect_dev.json), off the main thread (R16-B1).
 *
 * The app's main thread wrote the file with an fsync at every keystroke of a test-offset field
 * (setLiveArgs) and at every changed setting (settings_args): tens to hundreds of ms on slow
 * flash. Now the main thread only queues a change; one thread applies the queued changes in the
 * order they were made and writes the file once per batch (temp file, fsync, rename), only when
 * its content changes.
 *
 * Order: a Connect tap's whole map (REPLACE) is never overwritten by a change queued before it.
 * Readers in this process (load) get the file with the queued changes applied, so they never
 * read an older state than the screen shows. Bounded: at most PENDING_MAX queued changes per
 * file; a change of the kind queued last is folded into it (newest value wins).
 *
 * A write that fails (storage full) loses nothing while the process lives (R17-B1): what the file
 * should hold is kept as one whole map per file (`kept`), readers go on seeing it, and the
 * writer tries again at the next change or after RETRY_MS (30 s: at most 120 tries an hour);
 * said once, then counted.
 *
 * Lock order: LOCK only, held for list work; no IO, no log line and no callback under it.
 */
public final class saved_args_writer {
    static final String TAG = "btgnss_saved_args";
    static final int REPLACE = 0; // a Connect tap: the whole map
    static final int MERGE = 1; // these keys as given (live "Sent to Android" values, alarms)
    static final int SETTINGS = 2; // Settings' connect args: never the receiver, never a null
    public static final int PENDING_MAX = 16;
    static final int LOAD_TRIES = 5;
    static volatile long retry_ms = 30_000; // RETRY_MS: between tries of a write that failed (tests shorten it)
    static final String WRITE_FAIL_KEY = "saved_args_write";

    static final class op {
        final File file;
        final int kind;
        final HashMap<String, Object> map;
        final ArrayList<Consumer<Boolean>> done = new ArrayList<>(); // told whether it changed the file

        op(File file, int kind, Map<String, Object> map) {
            this.file = file;
            this.kind = kind;
            this.map = new HashMap<>(map);
        }
    }

    static final Object LOCK = new Object();
    static final ArrayList<op> pending = new ArrayList<>();
    static List<op> inflight = new ArrayList<>(); // taken by the writer, not yet on disk
    static final ArrayList<op> kept = new ArrayList<>(); // per file whose write failed: the whole map, older than `pending`
    static long batches; // finished batches: a reader's file read is checked against it
    static Thread thread;

    // test seam: runs on the writer thread before each file write
    static volatile Runnable before_write;
    static final java.util.concurrent.atomic.AtomicInteger writes = new java.util.concurrent.atomic.AtomicInteger(); // files written

    /** A Connect tap's args: replaces the file and every change queued before it. */
    public static void replace(File file, Map<String, Object> doc) {
        if (file == null || doc == null)
            return;
        submit(new op(file, REPLACE, doc), null);
    }

    /** The given keys of `v` into the saved args (none saved yet: nothing is made). */
    public static void merge(File file, Map<String, Object> v, String[] keys) {
        if (file == null || v == null || keys == null)
            return;
        final HashMap<String, Object> m = new HashMap<>();
        for (String k : keys)
            if (v.containsKey(k))
                m.put(k, v.get(k));
        if (!m.isEmpty())
            submit(new op(file, MERGE, m), null);
    }

    /**
     * Settings' connect args into the saved args, `keep` keys and missing values left out.
     * `done` (may be null) is told whether the file changed, always once: on the writer thread,
     * or on the caller's when there is nothing to do or a Connect tap took its place.
     */
    public static void settings(File file, Map<String, Object> args, String[] keep, Consumer<Boolean> done) {
        final HashMap<String, Object> m = new HashMap<>();
        if (file != null && args != null) {
            m.putAll(args);
            for (String k : keep)
                m.remove(k);
            m.values().removeIf(v -> v == null);
        }
        if (m.isEmpty()) {
            if (done != null)
                tell(done, false);
            return;
        }
        submit(new op(file, SETTINGS, m), done);
    }

    static void submit(op o, Consumer<Boolean> done) {
        final ArrayList<Consumer<Boolean>> dropped = new ArrayList<>();
        synchronized (LOCK) {
            if (done != null)
                o.done.add(done);
            op last = null, same = null;
            int n = 0;
            if (o.kind == REPLACE) {
                // everything queued before a Connect tap is older than its whole map
                for (int i = pending.size() - 1; i >= 0; i--) {
                    if (pending.get(i).file.equals(o.file))
                        dropped.addAll(pending.remove(i).done);
                }
                kept.removeIf(k -> k.file.equals(o.file));
            } else {
                for (op p : pending) {
                    if (!p.file.equals(o.file))
                        continue;
                    n++;
                    last = p;
                    if (p.kind == o.kind)
                        same = p;
                }
            }
            // full: into the newest of its kind (MERGE and SETTINGS alternate, so there is one)
            final op into = last != null && last.kind == o.kind ? last : n >= PENDING_MAX ? same : null;
            if (into != null) {
                into.map.putAll(o.map);
                into.done.addAll(o.done);
            } else {
                pending.add(o);
            }
            if (thread == null) {
                thread = new Thread(saved_args_writer::run, "saved_args_writer");
                thread.setDaemon(true);
                thread.start();
            }
            LOCK.notifyAll();
        }
        for (Consumer<Boolean> d : dropped)
            tell(d, false);
    }

    // the one loop: the only writer of the file
    static void run() {
        for (;;) {
            final List<op> batch;
            synchronized (LOCK) {
                if (pending.isEmpty() && !kept.isEmpty()) {
                    try {
                        LOCK.wait(retry_ms); // a failed write: again after this, or at the next change
                    } catch (InterruptedException e) {
                        // nobody stops this thread
                    }
                }
                while (pending.isEmpty() && kept.isEmpty()) {
                    try {
                        LOCK.wait();
                    } catch (InterruptedException e) {
                        // nobody stops this thread: wait on
                    }
                }
                batch = new ArrayList<>(kept); // older than everything queued
                batch.addAll(pending);
                kept.clear();
                pending.clear();
                inflight = batch;
            }
            final HashMap<op, Boolean> changed = new HashMap<>();
            final ArrayList<op> again = new ArrayList<>();
            try {
                write_batch(batch, changed, again);
            } catch (Throwable tr) {
                Log.repeat(TAG, "saved_args_batch", "saved connect settings: write failed: " + tr.getClass().getSimpleName());
            }
            synchronized (LOCK) {
                for (op a : again) {
                    boolean replaced = false; // a Connect tap queued meanwhile is newer and whole
                    for (op p : pending)
                        replaced |= p.kind == REPLACE && p.file.equals(a.file);
                    if (!replaced)
                        kept.add(a);
                }
                inflight = new ArrayList<>();
                batches++;
                LOCK.notifyAll();
            }
            for (op o : batch)
                for (Consumer<Boolean> d : o.done)
                    tell(d, Boolean.TRUE.equals(changed.get(o)));
        }
    }

    static void tell(Consumer<Boolean> d, boolean v) {
        try {
            d.accept(v);
        } catch (Throwable tr) {
            Log.repeat(TAG, "saved_args_done", "saved connect settings: answer failed: " + tr.getClass().getSimpleName());
        }
    }

    // `again`: per file whose write failed, the whole map it should hold, to be tried again
    static void write_batch(List<op> batch, Map<op, Boolean> changed, List<op> again) {
        final ArrayList<File> files = new ArrayList<>();
        for (op o : batch)
            if (!files.contains(o.file))
                files.add(o.file);
        for (File f : files) {
            final HashMap<String, Object> was = read_or_null(f);
            HashMap<String, Object> doc = was;
            final ArrayList<op> wrote = new ArrayList<>();
            for (op o : batch) {
                if (!o.file.equals(f))
                    continue;
                final HashMap<String, Object> next = apply(doc, o);
                if (next != null && differs(doc, next))
                    wrote.add(o);
                doc = next;
            }
            if (doc == null || !differs(was, doc))
                continue;
            try {
                final Runnable hook = before_write;
                if (hook != null)
                    hook.run();
                Util.write_whole(f, new Gson().toJson(doc));
                writes.incrementAndGet();
                for (op o : wrote)
                    changed.put(o, true);
                Log.repeat_reset(WRITE_FAIL_KEY);
            } catch (Throwable tr) {
                Log.repeat(TAG, WRITE_FAIL_KEY, "saved connect settings: write failed: " + tr.getClass().getSimpleName() + " - kept, tried again");
                again.add(new op(f, REPLACE, doc));
            }
        }
    }

    // Gson reads every saved number back as a Double
    static boolean differs(HashMap<String, Object> a, HashMap<String, Object> b) {
        if (a == null || a.size() != b.size())
            return true;
        for (Map.Entry<String, Object> e : b.entrySet()) {
            if (!a.containsKey(e.getKey()))
                return true;
            final Object x = a.get(e.getKey()), y = e.getValue();
            if (y == null ? x != null : !Util.same_arg(x, y))
                return true;
        }
        return false;
    }

    /** `doc` after `o` (pure; `doc` is not changed). Null doc = no usable file: only REPLACE makes one. */
    static HashMap<String, Object> apply(HashMap<String, Object> doc, op o) {
        if (o.kind == REPLACE)
            return new HashMap<>(o.map);
        if (doc == null)
            return null;
        final HashMap<String, Object> out = new HashMap<>(doc);
        out.putAll(o.map);
        return out;
    }

    static HashMap<String, Object> read(File f) throws Exception {
        try (FileReader reader = new FileReader(f)) {
            return new Gson().fromJson(reader, new TypeToken<HashMap<String, Object>>(){}.getType());
        }
    }

    static HashMap<String, Object> read_or_null(File f) {
        try {
            return f.isFile() ? read(f) : null;
        } catch (Throwable tr) {
            return null; // damaged: left for the next Connect tap to rewrite
        }
    }

    /**
     * The saved args as they are with every queued change applied. Throws as a plain file read
     * does (no file, damaged) when no queued Connect tap makes up for it; null for an empty file.
     */
    public static HashMap<String, Object> load(File f) throws Exception {
        for (int i = 0;; i++) {
            final ArrayList<op> ops = new ArrayList<>();
            final long seen;
            synchronized (LOCK) {
                seen = batches;
                for (op o : inflight)
                    if (o.file.equals(f))
                        ops.add(o);
                for (op o : kept)
                    if (o.file.equals(f))
                        ops.add(o);
                for (op o : pending)
                    if (o.file.equals(f))
                        ops.add(new op(o.file, o.kind, o.map)); // a later change may still be folded into it
            }
            HashMap<String, Object> doc = null;
            Exception failed = null;
            try {
                doc = read(f);
            } catch (Exception e) {
                failed = e;
            }
            synchronized (LOCK) {
                // a batch landed between the list and the read: the list may be older than the file
                if (seen != batches && i < LOAD_TRIES)
                    continue;
            }
            boolean replaced = false;
            for (op o : ops) {
                replaced |= o.kind == REPLACE;
                doc = apply(doc, o);
            }
            if (failed != null && !replaced)
                throw failed;
            return doc;
        }
    }

    /** Waits until everything queued so far was tried (a write that failed is retried later); false when `ms` passed first. */
    public static boolean flush(long ms) {
        final long end = System.nanoTime() + ms * 1_000_000L;
        synchronized (LOCK) {
            while (!pending.isEmpty() || !inflight.isEmpty()) {
                final long left = (end - System.nanoTime()) / 1_000_000L;
                if (left <= 0)
                    return false;
                try {
                    LOCK.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return true;
    }

    private saved_args_writer() {
    }
}
