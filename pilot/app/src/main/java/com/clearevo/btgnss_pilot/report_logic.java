package com.clearevo.btgnss_pilot;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The pilot report file (pure, A15): {"v":1,"java":{...},"web":<the page's last measure>}. The Java side's
 * fields are the spec's, plus device and android so a shared report names its phone.
 */
public final class report_logic {
    private report_logic() {
    }

    public static final int VERSION = 1;
    /** a day of one-minute samples */
    public static final int PSS_MAX = 1440;

    public static final class java_side {
        String webview_pkg = "", webview_version = "", device = "", android = "";
        long cold_start_ms = -1; // process start to the first rendered state
        long dropped; // states replaced in the slot, or offered while no page was ready
        long renderer_gone; // onRenderProcessGone
        long blanks_java; // PixelCopy judged blank (A6)
        long bg_fg_cycles; // onStart after the first
        long starts; // process starts, kept across kills (A9)
        long uptime_ms;
        boolean talkback;
        final long[] pss_kb = new long[PSS_MAX]; // app process only (A5): the renderer is measure.sh's
        int pss_n, pss_head; // ring
    }

    public static java_side java_side() {
        return new java_side();
    }

    public static void pss_add(java_side j, long kb) {
        j.pss_kb[j.pss_head] = kb;
        j.pss_head = (j.pss_head + 1) % PSS_MAX;
        if (j.pss_n < PSS_MAX)
            j.pss_n++;
    }

    /** samples oldest first, MB with one decimal */
    static JSONArray pss_mb(java_side j) throws JSONException {
        final JSONArray a = new JSONArray();
        final int start = (j.pss_head - j.pss_n + PSS_MAX) % PSS_MAX;
        for (int k = 0; k < j.pss_n; k++)
            a.put(Math.round(j.pss_kb[(start + k) % PSS_MAX] / 102.4) / 10.0);
        return a;
    }

    /** web = the page's last measure message (null or not JSON: left out). */
    public static String report(java_side j, String web) {
        try {
            final JSONObject r = new JSONObject();
            r.put("v", VERSION);
            final JSONObject a = new JSONObject();
            a.put("webview_pkg", j.webview_pkg);
            a.put("webview_version", j.webview_version);
            a.put("device", j.device);
            a.put("android", j.android);
            if (j.cold_start_ms >= 0)
                a.put("cold_start_ms", j.cold_start_ms);
            a.put("dropped", j.dropped);
            a.put("renderer_gone", j.renderer_gone);
            a.put("blanks_java", j.blanks_java);
            a.put("bg_fg_cycles", j.bg_fg_cycles);
            a.put("starts", j.starts);
            a.put("uptime_ms", j.uptime_ms);
            a.put("pss_app_mb", pss_mb(j));
            a.put("talkback", j.talkback);
            r.put("java", a);
            if (web != null) {
                try {
                    r.put("web", new JSONObject(web));
                } catch (JSONException e) {
                    // left out
                }
            }
            return r.toString(1);
        } catch (JSONException e) {
            return "{\"v\":1,\"error\":\"report\"}";
        }
    }
}
