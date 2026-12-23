package com.clearevo.libbluetooth_gnss_service;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * What the trace log says about the app's life (Dec 2026, BatRay's log rules): the start report
 * (how the previous run ended), the watch loop's lines (receiver stalls, the Rust parser's
 * diagnostics, a heartbeat) and the crash text. Pure: the service and Log are the shell.
 */
public final class app_trace {
    private app_trace() {
    }

    // ApplicationExitInfo.REASON_* (API 30), copied so this stays testable without Android
    public static final int REASON_UNKNOWN = 0;
    public static final int REASON_EXIT_SELF = 1;
    public static final int REASON_SIGNALED = 2;
    public static final int REASON_LOW_MEMORY = 3;
    public static final int REASON_CRASH = 4;
    public static final int REASON_CRASH_NATIVE = 5;
    public static final int REASON_ANR = 6;
    public static final int REASON_INITIALIZATION_FAILURE = 7;
    public static final int REASON_PERMISSION_CHANGE = 8;
    public static final int REASON_EXCESSIVE_RESOURCE_USAGE = 9;
    public static final int REASON_USER_REQUESTED = 10;
    public static final int REASON_USER_STOPPED = 11;
    public static final int REASON_DEPENDENCY_DIED = 12;
    public static final int REASON_OTHER = 13;
    public static final int REASON_FREEZER = 14;
    public static final int REASON_PACKAGE_STATE_CHANGE = 15;
    public static final int REASON_PACKAGE_UPDATED = 16;

    static final String[] REASON_NAMES = {
            "unknown reason", "the app exited itself", "killed by a signal", "killed by Android for low memory",
            "crashed (Java)", "crashed (native code)", "not responding (ANR)", "failed to start",
            "a permission was changed", "killed for using too much CPU or battery", "stopped by the user (app info / swipe)",
            "stopped by the user (force stop)", "a process it depends on died", "other reason", "frozen by Android",
            "the app's package state changed", "the app was updated",
    };

    public static String reason_name(int reason) {
        return reason >= 0 && reason < REASON_NAMES.length ? REASON_NAMES[reason] : "reason " + reason;
    }

    // ActivityManager.RunningAppProcessInfo.IMPORTANCE_*
    public static String importance_name(int imp) {
        if (imp <= 100)
            return "foreground";
        if (imp <= 125)
            return "foreground service";
        if (imp <= 200)
            return "visible";
        if (imp <= 230)
            return "perceptible";
        if (imp <= 300)
            return "service";
        return "cached";
    }

    /** One ApplicationExitInfo, as the shell read it. */
    public static final class exit_info {
        public final int reason;
        public final long ts_ms;
        public final int importance;
        public final int status;
        public final String description;

        public exit_info(int reason, long ts_ms, int importance, int status, String description) {
            this.reason = reason;
            this.ts_ms = ts_ms;
            this.importance = importance;
            this.status = status;
            this.description = description;
        }
    }

    /**
     * The run record (logs dir, last_run.txt): written by the watch loop each minute and when a
     * session ends, read at the next process start. session = a receiver session was live.
     */
    public static String run_record(long start_ms, long alive_ms, boolean session, String version, long exit_seen_ms) {
        return "start=" + start_ms + "\nalive=" + alive_ms + "\nsession=" + (session ? 1 : 0)
                + "\nversion=" + (version == null ? "" : version.replaceAll("\\s", "")) + "\nexit_seen=" + exit_seen_ms + "\n";
    }

    static Map<String, String> parse_record(String rec) {
        Map<String, String> m = new TreeMap<>();
        if (rec == null)
            return m;
        for (String line : rec.split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0)
                m.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
        }
        return m;
    }

    static long num(Map<String, String> m, String k) {
        try {
            return Long.parseLong(m.get(k));
        } catch (Exception e) {
            return -1;
        }
    }

    /** exit_seen of a record (0 when none): exits at or before it were reported already. */
    public static long exit_seen(String rec) {
        return Math.max(0, num(parse_record(rec), "exit_seen"));
    }

    /** Newest exit timestamp after exit_seen_ms, else exit_seen_ms. */
    public static long last_exit_ts(List<exit_info> exits, long exit_seen_ms) {
        long m = exit_seen_ms;
        if (exits != null)
            for (exit_info e : exits)
                if (e != null && e.ts_ms > m)
                    m = e.ts_ms;
        return m;
    }

    /** What the trace says at a process start about how the previous run ended. */
    public static List<String> start_report(String prev, List<exit_info> exits, long exit_seen_ms, long now_ms) {
        final List<String> out = new ArrayList<>();
        final Map<String, String> m = parse_record(prev);
        final long alive = num(m, "alive");
        if ("1".equals(m.get("session")) && alive > 0) {
            out.add("previous run ended during a session without a stop: last alive " + Log.format(alive)
                    + " (" + Math.max(0, (now_ms - alive) / 1000) + " s before this start), version "
                    + m.getOrDefault("version", "?") + ". Android's exit record below says why, when it has one.");
        }
        if (exits != null) {
            for (exit_info e : exits) {
                if (e == null || e.ts_ms <= exit_seen_ms)
                    continue;
                String d = e.description == null || e.description.isEmpty() ? "" : ", \"" + e.description + "\"";
                out.add("previous exit " + Log.format(e.ts_ms) + ": " + reason_name(e.reason) + " while "
                        + importance_name(e.importance) + ", status " + e.status + d);
            }
        }
        return out;
    }

    // ---- repeating failures: one line per change plus a count ----

    /** How often each repeating line was seen; bounded (cleared past REPEAT_KEYS_MAX keys). */
    public static final class repeats {
        final java.util.HashMap<String, Long> n = new java.util.HashMap<>();
    }

    static final int REPEAT_KEYS_MAX = 64;

    /**
     * The line to write for the n-th time `key` happens: `text` the first time, a short
     * "(N times) key" at the 10th, 100th, 1000th..., else null.
     */
    public static String repeat_line(repeats r, String key, String text) {
        synchronized (r) {
            if (!r.n.containsKey(key) && r.n.size() >= REPEAT_KEYS_MAX)
                r.n.clear();
            final long c = r.n.merge(key, 1L, Long::sum);
            if (c == 1)
                return text;
            long p = 10;
            while (p < c)
                p *= 10;
            return p == c ? "again (" + c + " times): " + key : null;
        }
    }

    /** The key's count back to 0 (the failure stopped): its next occurrence is written in full. */
    public static void repeat_reset(repeats r, String key) {
        synchronized (r) {
            r.n.remove(key);
        }
    }

    // ---- the watch loop (service): one step a second ----

    static final long STALL_NS = 5_000_000_000L;
    static final long DIAG_EVERY_NS = 10_000_000_000L;
    static final long HB_EVERY_NS = 15L * 60 * 1_000_000_000L;

    /** The watch loop's own state, owned by its thread. */
    public static final class watch {
        long stalled_since_ns = 0;   // 0 = data is flowing (or no link)
        long next_diag_ns;
        long next_hb_ns;
        final TreeMap<String, Long> counts = new TreeMap<>(); // parser counts since the last heartbeat
        long events_dropped = 0;
        boolean link_was_up = false;
        long link_up_ns = 0;         // when the current (or last) link came up
        long now_ns = 0;             // the current tick, for diag_add
        long junk_since_ns = 0;      // first junk with nothing parsed since (0 = none)
        long junk_bytes = 0;
        long ubx_frames = 0;
        long refused = 0;            // well framed sentences none of which was taken
        boolean junk_told = false;
        long prev_rx_ns = 0;         // last_rx_ns at the previous tick that saw new data
        long rhythm_ns = 0;          // the receiver's usual gap between data (a 10 s fix interval is not a stall)
        int data_ticks = 0;          // consecutive ticks that saw new data: 3 = a fast receiver, no slow rhythm
        long stall_end_ns = 0;       // when the last stall ended (0 = none on this link)
        long stalls = 0;             // stalls in this episode (each starting within STALL_EPISODE_NS of the last end)
        boolean stall_told = false;  // the current stall's start was written
        // parser events already written in this outage: a retry resets the parser, which tells
        // them again on every pass (L12-J1); cleared by told_reset() at a new session
        final java.util.HashSet<String> told = new java.util.HashSet<>();
        int told_gen = TOLD_GEN.get();

        public watch(long now_ns) {
            next_diag_ns = now_ns + DIAG_EVERY_NS;
            next_hb_ns = now_ns + HB_EVERY_NS;
        }
    }

    static String secs(long ns) {
        return Long.toString(Math.round(ns / 1e9));
    }

    /** The link is up and the receiver sends nothing (its own rhythm allowed for). */
    public static boolean stalled(watch w) {
        return w.stalled_since_ns != 0;
    }

    /**
     * One tick: link_up_ns 0 = no receiver link; last_rx_ns = when bytes last came (0 none).
     * diag = the Rust parser's diagnostics since the last call (NativeParser.diag), facts = the
     * heartbeat's state text. Returns the lines to log.
     */
    public static List<String> watch_step(watch w, long now_ns, long link_up_ns, long last_rx_ns,
                                          Supplier<String> diag, Supplier<String> facts) {
        final List<String> out = new ArrayList<>();
        w.now_ns = now_ns;
        if (link_up_ns != 0) {
            rhythm_step(w, last_rx_ns);
            final long since = Math.max(link_up_ns, last_rx_ns);
            if (w.stalled_since_ns == 0 && now_ns - since >= stall_after(w)) {
                w.stalled_since_ns = since;
                w.stalls = w.stall_end_ns != 0 && since - w.stall_end_ns <= STALL_EPISODE_NS ? w.stalls + 1 : 1;
                // data that keeps stopping: the first two stops in full, then a count (L7-J2)
                w.stall_told = w.stalls <= 2;
                if (w.stall_told)
                    out.add("link: no data from the receiver for " + secs(now_ns - since) + " s (link still up)");
                else if (repeat_due(w.stalls))
                    out.add("link: the receiver's data keeps stopping: " + w.stalls + " stops in a row, each over "
                            + secs(stall_after(w)) + " s, under " + secs(STALL_EPISODE_NS) + " s apart");
            } else if (w.stalled_since_ns != 0 && !w.stall_told && now_ns - w.stalled_since_ns >= STALL_EPISODE_NS
                    && last_rx_ns <= w.stalled_since_ns) {
                // a counted stop that does not end is a stop like any other (L8-J3)
                w.stall_told = true;
                out.add("link: no data from the receiver for " + secs(now_ns - w.stalled_since_ns) + " s (link still up), after "
                        + (w.stalls - 1) + " shorter stops");
            } else if (w.stalled_since_ns == 0 && w.stalls > 2 && w.stall_end_ns != 0
                    && last_rx_ns - w.stall_end_ns > STALL_EPISODE_NS) {
                // judged by data (the last byte), as the episode test is: a stop not yet called is not "steady" (L9-J2)
                // the episode is over: said with its count (L8-J4)
                out.add("link: data from the receiver steady again for " + secs(now_ns - w.stall_end_ns) + " s, after " + w.stalls
                        + " stops in a row");
                w.stalls = 0;
            } else if (w.stalled_since_ns != 0 && last_rx_ns > w.stalled_since_ns) {
                if (w.stall_told) // a written stop has its end written, also inside an episode (L9-J3)
                    out.add("link: data from the receiver again after " + secs(last_rx_ns - w.stalled_since_ns) + " s");
                w.stalled_since_ns = 0;
                w.stall_end_ns = last_rx_ns;
            }
        } else {
            w.stalled_since_ns = 0;
            w.prev_rx_ns = 0;
            w.rhythm_ns = 0;
            w.data_ticks = 0;
            w.stall_end_ns = 0;
            w.stalls = 0;
        }
        final boolean ended = w.link_was_up && link_up_ns == 0;
        w.link_was_up = link_up_ns != 0;
        if (link_up_ns != 0)
            w.link_up_ns = link_up_ns;
        if (ended || now_ns - w.next_diag_ns >= 0) {
            w.next_diag_ns = now_ns + DIAG_EVERY_NS;
            out.addAll(diag_add(w, diag == null ? null : diag.get()));
            out.addAll(junk_step(w, now_ns));
        }
        if (ended) {
            // a session's numbers belong to it: written at its end, not with the next link's
            // how long it held: a link that keeps dropping is one such line per drop (L23-J1)
            out.add("link: ended | parser: " + counts_text(w) + " | up " + secs(now_ns - w.link_up_ns) + " s");
            w.counts.clear();
            w.events_dropped = 0;
            w.junk_since_ns = 0;
            w.junk_bytes = 0;
            w.ubx_frames = 0;
            w.refused = 0;
            w.junk_told = false;
        }
        if (now_ns - w.next_hb_ns >= 0) {
            w.next_hb_ns = now_ns + HB_EVERY_NS;
            out.add("hb: " + (facts == null ? "" : facts.get()) + " | parser: " + counts_text(w));
            w.counts.clear();
            w.events_dropped = 0;
        }
        return out;
    }

    static final long STALL_EPISODE_NS = 60_000_000_000L;

    static boolean repeat_due(long n) {
        long p = 10;
        while (p < n)
            p *= 10;
        return p == n;
    }

    static final long RHYTHM_MAX_NS = 30_000_000_000L; // a gap up to this long can be a fix interval

    // learns the gap between data bursts (sampled once a tick): rises at once, falls slowly
    static void rhythm_step(watch w, long last_rx_ns) {
        if (last_rx_ns == 0 || last_rx_ns == w.prev_rx_ns) {
            w.data_ticks = 0;
            return;
        }
        // data on 3 ticks in a row: a fast receiver (a slow one's burst spans 2 at most), its gaps are stalls
        if (++w.data_ticks >= 3) {
            w.rhythm_ns = 0;
            w.prev_rx_ns = last_rx_ns;
            return;
        }
        if (w.prev_rx_ns != 0) {
            final long gap = last_rx_ns - w.prev_rx_ns;
            if (gap > 0 && gap <= RHYTHM_MAX_NS)
                w.rhythm_ns = gap >= w.rhythm_ns ? gap : w.rhythm_ns - (w.rhythm_ns - gap) / 8;
        }
        w.prev_rx_ns = last_rx_ns;
    }

    // silent for longer than STALL_NS and than twice the receiver's own rhythm (plus a second)
    static long stall_after(watch w) {
        return Math.max(STALL_NS, 2 * w.rhythm_ns + 1_000_000_000L);
    }

    static final long JUNK_TELL_NS = 60_000_000_000L;

    // bytes keep coming and nothing parses (wrong protocol, baud rate): said once per episode
    static List<String> junk_step(watch w, long now_ns) {
        final List<String> out = new ArrayList<>();
        if (w.junk_since_ns != 0 && !w.junk_told && now_ns - w.junk_since_ns >= JUNK_TELL_NS) {
            if (w.refused > 0 && w.junk_bytes == 0 && w.ubx_frames == 0)
                out.add("parser: " + w.refused + " sentences and none taken for " + secs(now_ns - w.junk_since_ns)
                        + " s (see the parser's first-failure lines for why)");
            else if (w.ubx_frames > 0)
                out.add("parser: " + w.ubx_frames + " UBX frames and no NMEA sentence for " + secs(now_ns - w.junk_since_ns)
                        + " s: nothing can be sent to Android (receiver's NMEA output off?)");
            else
                out.add("parser: " + w.junk_bytes + " junk bytes and nothing parsed for " + secs(now_ns - w.junk_since_ns)
                        + " s (wrong receiver protocol or baud rate?)");
            w.junk_told = true;
        }
        return out;
    }

    // kinds that give a position (UBX frames are read but the service uses NMEA only)
    static final String[] OK_KINDS = {"nmea_ok", "qstarz_ok"};

    static final java.util.concurrent.atomic.AtomicInteger TOLD_GEN = new java.util.concurrent.atomic.AtomicInteger();
    static final int TOLD_MAX = 256;

    /** A new session (or a link that held): the parser's events are news again. */
    public static void told_reset() {
        TOLD_GEN.incrementAndGet();
    }

    /** Folds one diag JSON into the totals; its events become lines now. Bad JSON is one line. */
    static List<String> diag_add(watch w, String json) {
        final List<String> out = new ArrayList<>();
        if (json == null || json.isEmpty())
            return out;
        try {
            JSONObject o = new JSONObject(json);
            JSONObject c = o.optJSONObject("counts");
            if (c != null) {
                for (Iterator<String> it = c.keys(); it.hasNext(); ) {
                    String k = it.next();
                    w.counts.merge(k, c.optLong(k, 0), Long::sum);
                }
                long ok = 0;
                for (String k : OK_KINDS)
                    ok += c.optLong(k, 0);
                final long junk = c.optLong("junk_bytes", 0);
                final long ubx = c.optLong("ubx_ok", 0);
                long bad = 0;
                for (Iterator<String> it = c.keys(); it.hasNext(); ) {
                    final String k = it.next();
                    if (k.startsWith("nmea_") && !k.equals("nmea_ok"))
                        bad += c.optLong(k, 0);
                }
                if (ok > 0) {
                    if (w.junk_told)
                        out.add("parser: data parsed again");
                    w.junk_since_ns = 0;
                    w.junk_bytes = 0;
                    w.ubx_frames = 0;
                    w.refused = 0;
                    w.junk_told = false;
                } else if (junk > 0 || ubx > 0 || bad > 0) {
                    if (w.junk_since_ns == 0)
                        w.junk_since_ns = w.now_ns;
                    w.junk_bytes += junk;
                    w.ubx_frames += ubx;
                    w.refused += bad;
                }
            }
            JSONArray ev = o.optJSONArray("events");
            if (ev != null)
                for (int i = 0; i < ev.length(); i++) {
                    final String e = ev.optString(i);
                    final int gen = TOLD_GEN.get();
                    if (w.told_gen != gen) {
                        w.told.clear();
                        w.told_gen = gen;
                    }
                    if (w.told.contains(e))
                        continue;
                    if (w.told.size() < TOLD_MAX)
                        w.told.add(e);
                    out.add("parser: " + e);
                }
            long dropped = o.optLong("events_dropped", 0);
            if (dropped > 0) {
                w.events_dropped += dropped;
                out.add("parser: " + dropped + " more events not kept");
            }
        } catch (Exception e) {
            out.add("parser: diagnostics unreadable: " + e.getClass().getSimpleName());
        }
        return out;
    }

    static String counts_text(watch w) {
        if (w.counts.isEmpty())
            return "nothing parsed";
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Long> e : w.counts.entrySet()) {
            if (b.length() > 0)
                b.append(' ');
            b.append(e.getKey()).append('=').append(e.getValue());
        }
        return b.toString();
    }

    // ---- a crash to ask the person about at the next start ----

    static final int EXIT_CRASH = 4, EXIT_CRASH_NATIVE = 5, EXIT_ANR = 6; // ApplicationExitInfo.REASON_*
    static final long CRASH_ASK_MS = 7L * 24 * 3600 * 1000;

    /** The newest exit after exit_seen_ms that was a crash or a freeze, at most a week old; null when there is none. */
    public static exit_info crash_exit(List<exit_info> exits, long exit_seen_ms, long now_ms) {
        exit_info out = null;
        if (exits != null)
            for (exit_info e : exits)
                if (e != null && e.reason >= EXIT_CRASH && e.reason <= EXIT_ANR && e.ts_ms > exit_seen_ms
                        && now_ms - e.ts_ms < CRASH_ASK_MS && (out == null || e.ts_ms > out.ts_ms))
                    out = e;
        return out;
    }

    /** The note kept until the person was asked (crash_note.txt). */
    public static String crash_note(long ms, boolean froze) {
        return "ms=" + ms + "\nfroze=" + (froze ? 1 : 0) + "\n";
    }

    /** {when, 1 = it froze} of a note, or null for none, a torn one or one too old to ask about. */
    public static long[] crash_of(String note, long now_ms) {
        final Map<String, String> m = parse_record(note);
        final long ms = num(m, "ms");
        return ms <= 0 || now_ms - ms >= CRASH_ASK_MS ? null : new long[]{ms, Math.max(0, num(m, "froze"))};
    }

    /** The app's own main thread in Android's trace of a freeze: what it was doing (at most 30 lines; "" = not found). */
    public static String freeze_text(String trace) {
        final int at = trace == null ? -1 : trace.indexOf("\n\"main\"");
        if (at < 0)
            return "";
        final StringBuilder b = new StringBuilder("FREEZE: the main thread was at");
        int n = 0;
        for (String l : trace.substring(at + 1).split("\n")) {
            if (l.trim().isEmpty() || n == 30)
                break;
            if (l.trim().startsWith("at ") || l.trim().startsWith("native:") || l.trim().startsWith("- ")) {
                b.append("\n\t").append(l.trim());
                n++;
            }
        }
        return n == 0 ? "" : b.toString();
    }

    // ---- crash text ----

    /** The trace's lines for an exception nobody caught (12 frames, then each cause's first 4). */
    public static String crash_text(String thread, Throwable t) {
        StringBuilder b = new StringBuilder("CRASH: uncaught exception in thread \"" + thread + "\": " + t);
        int frames = 0;
        for (StackTraceElement f : t.getStackTrace()) {
            if (frames++ == 12) {
                b.append("\n\t...");
                break;
            }
            b.append("\n\tat ").append(f);
        }
        Throwable c = t.getCause();
        for (int depth = 0; c != null && c != t && depth < 4; depth++, c = c.getCause()) {
            b.append("\nCaused by: ").append(c);
            int n = 0;
            for (StackTraceElement f : c.getStackTrace()) {
                if (n++ == 4)
                    break;
                b.append("\n\tat ").append(f);
            }
        }
        return b.toString();
    }
}
