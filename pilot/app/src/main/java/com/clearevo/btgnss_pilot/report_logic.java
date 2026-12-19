package com.clearevo.btgnss_pilot;

import org.jspecify.annotations.Nullable;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicLong;

/**
 * The pilot report file (pure, A15): {"v":1,"java":{...},"web":<the page's last measure>,"web_earlier":[...]}.
 * One java_side per process (review R1 S2). Counters are atomics (no lock); the PSS ring and the earlier-measure
 * list each have their own private lock around a few lines that call nothing (house rule: no synchronized on a
 * method or a shared object).
 */
public final class report_logic {
    private report_logic() {
    }

    public static final int VERSION = 1;
    /** a day of one-minute samples */
    public static final int PSS_MAX = 1440;
    /** measures of pages a renderer death replaced (S7) */
    public static final int EARLIER_MAX = 16;

    public static final class java_side {
        volatile String webview_pkg = "", webview_version = "", device = "", android = "";
        final AtomicLong cold_start_ms = new AtomicLong(-1); // process start to the first rendered state, once
        final AtomicLong offered = new AtomicLong(), sent = new AtomicLong(); // built / posted to a ready page
        // S3: three causes, only "visible" is the page not keeping up
        final AtomicLong dropped_hidden = new AtomicLong(), dropped_visible = new AtomicLong(), dropped_not_ready = new AtomicLong();
        final AtomicLong renderer_gone = new AtomicLong();
        final AtomicLong blank_checks = new AtomicLong(); // blank + frozen checks done: 0 = never checked (R2 S3)
        final AtomicLong blanks_java = new AtomicLong(); // PixelCopy judged blank (A6)
        final AtomicLong frozen_java = new AtomicLong(); // beat block alike in three captures while states were sent (S5)
        final AtomicLong bg_fg_cycles = new AtomicLong(), starts = new AtomicLong(), unknown_msgs = new AtomicLong();
        final AtomicLong loop_errors = new AtomicLong(); // page loops restarted by their supervisor
        volatile long uptime_ms;
        volatile boolean talkback;
        private final Object pss_lock = new Object(); // guards the ring below, takes no other lock
        private final long[] pss_kb = new long[PSS_MAX]; // app process only (A5): the renderer is measure.sh's
        private int pss_n, pss_head;
        private final Object earlier_lock = new Object(); // guards the list below, takes no other lock
        private final String[] earlier = new String[EARLIER_MAX];
        private int earlier_n;
    }

    public static java_side java_side() {
        return new java_side();
    }

    public static void pss_add(java_side j, long kb) {
        synchronized (j.pss_lock) {
            j.pss_kb[j.pss_head] = kb;
            j.pss_head = (j.pss_head + 1) % PSS_MAX;
            if (j.pss_n < PSS_MAX)
                j.pss_n++;
        }
    }

    /** A page's last measure, kept when its renderer died (oldest dropped past EARLIER_MAX). */
    public static void earlier_add(java_side j, @Nullable String measure) {
        if (measure == null)
            return;
        synchronized (j.earlier_lock) {
            if (j.earlier_n == EARLIER_MAX) {
                System.arraycopy(j.earlier, 1, j.earlier, 0, EARLIER_MAX - 1);
                j.earlier_n--;
            }
            j.earlier[j.earlier_n++] = measure;
        }
    }

    /** PSS samples oldest first, in kB (a copy). */
    static long[] pss_samples(java_side j) {
        synchronized (j.pss_lock) {
            final long[] a = new long[j.pss_n];
            final int start = (j.pss_head - j.pss_n + PSS_MAX) % PSS_MAX;
            for (int k = 0; k < j.pss_n; k++)
                a[k] = j.pss_kb[(start + k) % PSS_MAX];
            return a;
        }
    }

    static String[] earlier(java_side j) {
        synchronized (j.earlier_lock) {
            final String[] a = new String[j.earlier_n];
            System.arraycopy(j.earlier, 0, a, 0, j.earlier_n);
            return a;
        }
    }

    static void put_json(JSONObject o, String k, @Nullable String json) {
        if (json == null)
            return;
        try {
            o.put(k, new JSONObject(json));
        } catch (JSONException e) {
            // left out
        }
    }

    /** web = the page's last measure message (null or not JSON: left out). */
    public static String report(java_side j, @Nullable String web) {
        try {
            final JSONObject r = new JSONObject();
            r.put("v", VERSION);
            final JSONObject a = new JSONObject();
            a.put("webview_pkg", j.webview_pkg);
            a.put("webview_version", j.webview_version);
            a.put("device", j.device);
            a.put("android", j.android);
            final long cold = j.cold_start_ms.get();
            if (cold >= 0)
                a.put("cold_start_ms", cold);
            a.put("offered", j.offered.get());
            a.put("sent", j.sent.get());
            final long dh = j.dropped_hidden.get(), dv = j.dropped_visible.get(), dn = j.dropped_not_ready.get();
            a.put("dropped", dh + dv + dn);
            a.put("dropped_hidden", dh);
            a.put("dropped_visible", dv);
            a.put("dropped_not_ready", dn);
            a.put("renderer_gone", j.renderer_gone.get());
            a.put("blanks_java", j.blanks_java.get());
            a.put("frozen_java", j.frozen_java.get());
            a.put("blank_checks", j.blank_checks.get());
            a.put("bg_fg_cycles", j.bg_fg_cycles.get());
            a.put("starts", j.starts.get());
            a.put("unknown_msgs", j.unknown_msgs.get());
            a.put("loop_errors", j.loop_errors.get());
            a.put("uptime_ms", j.uptime_ms);
            final JSONArray mb = new JSONArray();
            for (final long kb : pss_samples(j))
                mb.put(Math.round(kb / 102.4) / 10.0);
            a.put("pss_app_mb", mb);
            a.put("talkback", j.talkback);
            r.put("java", a);
            put_json(r, "web", web);
            final JSONArray earlier = new JSONArray();
            for (final String e : earlier(j)) {
                try {
                    earlier.put(new JSONObject(e));
                } catch (JSONException x) {
                    // left out
                }
            }
            if (earlier.length() > 0)
                r.put("web_earlier", earlier);
            return r.toString(1);
        } catch (JSONException e) {
            return "{\"v\":1,\"error\":\"report\"}";
        }
    }
}
