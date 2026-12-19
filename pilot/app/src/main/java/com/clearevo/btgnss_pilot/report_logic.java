package com.clearevo.btgnss_pilot;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The pilot report file (pure, A15): {"v":1,"java":{...},"web":<the page's last measure>,"web_earlier":[...]}.
 * One java_side per process (review R1 S2); every read and write of it holds its monitor (S11).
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
        String webview_pkg = "", webview_version = "", device = "", android = "";
        long cold_start_ms = -1; // process start to the first rendered state, once per process
        long offered, sent; // states built / states posted to a ready page
        long dropped_hidden, dropped_visible, dropped_not_ready; // S3: three causes, only "visible" is lag
        long renderer_gone; // onRenderProcessGone
        long blanks_java; // PixelCopy judged blank (A6)
        long blank_checks; // blank + frozen checks done: 0 = never checked, not "fine" (R2 S3)
        long frozen_java; // three PixelCopies of the beat block alike while states were sent (S5)
        long bg_fg_cycles; // onStart after the first
        long starts; // process starts, kept across kills (A9)
        long unknown_msgs; // page messages of no known kind (spec, data path 5)
        long uptime_ms;
        boolean talkback;
        final long[] pss_kb = new long[PSS_MAX]; // app process only (A5): the renderer is measure.sh's
        int pss_n, pss_head; // ring
        final String[] earlier = new String[EARLIER_MAX];
        int earlier_n;
    }

    public static java_side java_side() {
        return new java_side();
    }

    public static void pss_add(java_side j, long kb) {
        synchronized (j) {
            j.pss_kb[j.pss_head] = kb;
            j.pss_head = (j.pss_head + 1) % PSS_MAX;
            if (j.pss_n < PSS_MAX)
                j.pss_n++;
        }
    }

    /** A page's last measure, kept when its renderer died (oldest dropped past EARLIER_MAX). */
    public static void earlier_add(java_side j, String measure) {
        if (measure == null)
            return;
        synchronized (j) {
            if (j.earlier_n == EARLIER_MAX) {
                System.arraycopy(j.earlier, 1, j.earlier, 0, EARLIER_MAX - 1);
                j.earlier_n--;
            }
            j.earlier[j.earlier_n++] = measure;
        }
    }

    /** samples oldest first, MB with one decimal (caller holds j) */
    static JSONArray pss_mb(java_side j) throws JSONException {
        final JSONArray a = new JSONArray();
        final int start = (j.pss_head - j.pss_n + PSS_MAX) % PSS_MAX;
        for (int k = 0; k < j.pss_n; k++)
            a.put(Math.round(j.pss_kb[(start + k) % PSS_MAX] / 102.4) / 10.0);
        return a;
    }

    static void put_json(JSONObject o, String k, String json) {
        if (json == null)
            return;
        try {
            o.put(k, new JSONObject(json));
        } catch (JSONException e) {
            // left out
        }
    }

    /** web = the page's last measure message (null or not JSON: left out). */
    public static String report(java_side j, String web) {
        try {
            final JSONObject r = new JSONObject();
            r.put("v", VERSION);
            final JSONObject a = new JSONObject();
            final JSONArray earlier = new JSONArray();
            synchronized (j) {
                a.put("webview_pkg", j.webview_pkg);
                a.put("webview_version", j.webview_version);
                a.put("device", j.device);
                a.put("android", j.android);
                if (j.cold_start_ms >= 0)
                    a.put("cold_start_ms", j.cold_start_ms);
                a.put("offered", j.offered);
                a.put("sent", j.sent);
                a.put("dropped", j.dropped_hidden + j.dropped_visible + j.dropped_not_ready);
                a.put("dropped_hidden", j.dropped_hidden);
                a.put("dropped_visible", j.dropped_visible);
                a.put("dropped_not_ready", j.dropped_not_ready);
                a.put("renderer_gone", j.renderer_gone);
                a.put("blanks_java", j.blanks_java);
                a.put("frozen_java", j.frozen_java);
                a.put("blank_checks", j.blank_checks);
                a.put("bg_fg_cycles", j.bg_fg_cycles);
                a.put("starts", j.starts);
                a.put("unknown_msgs", j.unknown_msgs);
                a.put("uptime_ms", j.uptime_ms);
                a.put("pss_app_mb", pss_mb(j));
                a.put("talkback", j.talkback);
                for (int k = 0; k < j.earlier_n; k++) {
                    try {
                        earlier.put(new JSONObject(j.earlier[k]));
                    } catch (JSONException e) {
                        // left out
                    }
                }
            }
            r.put("java", a);
            put_json(r, "web", web);
            if (earlier.length() > 0)
                r.put("web_earlier", earlier);
            return r.toString(1);
        } catch (JSONException e) {
            return "{\"v\":1,\"error\":\"report\"}";
        }
    }
}
