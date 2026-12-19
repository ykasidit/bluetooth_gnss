package com.clearevo.btgnss_pilot;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.graphics.Insets;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Debug;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.PixelCopy;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.widget.FrameLayout;

import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewClientCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.clearevo.libbluetooth_gnss_service.NativeParser;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pilot shell (thin, docs/pilot_spec.md): one WebView, the DEMO reader loop, the frame pump, the blank and
 * frozen checks, the report file. Logic lives in demo_10hz / view_logic / coalesce / blank_logic / report_logic.
 * Threads: the reader (offers), the reporter (PSS + file), the main thread (everything else). REP is one per
 * process and every access holds its monitor; REPORT_LOCK serialises the file (takes no other lock).
 */
public class pilot_activity extends Activity {
    static final String TAG = "btgnss_pilot";
    static final String ORIGIN = "https://appassets.androidplatform.net";
    static final String PAGE = ORIGIN + "/assets/web/index.html";
    static final long PUMP_NS = 50_000_000L; // at most 20 states a second to the page
    static final long REPORT_MS = 60_000;
    static final long BLANK_FIRST_MS = 2_000, BLANK_RETRY_MS = 1_000, BLANK_EVERY_MS = 240_000; // not the soak's 10 min
    static final long BEAT_GAP_MS = 700; // three captures of the beat block this far apart
    static final int BLANK_PX = 32, BLANK_TOL = 8, BEAT_DP = 12, BEAT_PX = 4;
    static final String MEASURE_ASK = "{\"k\":\"measure?\"}";
    static final String REPORT = "pilot_report.json";

    /** one per process (review R1 S2): an activity recreated in a live process goes on counting */
    static final report_logic.java_side REP = report_logic.java_side();
    static final Object REPORT_LOCK = new Object();
    static boolean process_started; // main thread

    final coalesce.slot slot = new coalesce.slot();
    final Handler ui = new Handler(Looper.getMainLooper());
    final AtomicBoolean stop = new AtomicBoolean(false);
    FrameLayout root;
    WebView web; // main thread only, like the fields below
    JavaScriptReplyProxy reply; // set by the page's ready
    boolean fallback_bridge, page_ready, rendered_once, started_once;
    volatile boolean visible; // read by the reporter thread
    long last_pump_ns, slot_dropped_seen;
    volatile String last_measure;
    Thread reader, reporter;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (!process_started) {
            process_started = true;
            keep_prev(); // S6
            final SharedPreferences sp = getSharedPreferences("pilot", MODE_PRIVATE);
            final long starts = sp.getLong("starts", 0) + 1;
            sp.edit().putLong("starts", starts).apply();
            final PackageInfo wv = WebViewCompat.getCurrentWebViewPackage(this);
            synchronized (REP) {
                REP.starts = starts;
                if (wv != null) {
                    REP.webview_pkg = wv.packageName;
                    REP.webview_version = String.valueOf(wv.versionName);
                }
                REP.device = Build.MANUFACTURER + " " + Build.MODEL;
                REP.android = Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")";
            }
        }
        root = new FrameLayout(this);
        // targetSdk 36 is edge-to-edge on Android 15+: keep the page out of the bars. The calls are API 30;
        // below 35 the window already fits the bars (review R2 S1: minSdk 26 crashed here).
        if (Build.VERSION.SDK_INT >= 30)
            root.setOnApplyWindowInsetsListener((v, ins) -> {
                final Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            });
        setContentView(root);
        make_web();
        start_reader();
        start_reporter();
    }

    /** The run before is kept only when it lasted a minute: measure.sh's own force-stops would leave 2 s reports. */
    void keep_prev() {
        final File f = new File(getFilesDir(), REPORT);
        long up = 0;
        try {
            final String t = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            up = new JSONObject(t).getJSONObject("java").optLong("uptime_ms", 0);
        } catch (IOException | JSONException | RuntimeException e) {
            return;
        }
        if (up >= 60_000 && !f.renameTo(new File(getFilesDir(), "pilot_report.prev.json")))
            Log.w(TAG, "previous report not kept");
    }

    @SuppressLint("SetJavaScriptEnabled")
    void make_web() {
        page_ready = false;
        rendered_once = false;
        reply = null;
        final WebView w = new WebView(this);
        w.getSettings().setJavaScriptEnabled(true);
        w.getSettings().setDomStorageEnabled(true);
        w.getSettings().setAllowFileAccess(false);
        w.getSettings().setAllowContentAccess(false);
        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();
        w.setWebViewClient(new WebViewClientCompat() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return loader.shouldInterceptRequest(r.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !r.getUrl().toString().startsWith(ORIGIN); // no navigation away
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                // without true the app dies with the renderer (A8); a new WebView takes its place
                synchronized (REP) {
                    REP.renderer_gone++;
                }
                Log.w(TAG, "renderer gone (crash=" + d.didCrash() + "), rebuilding the WebView");
                if (v == web) {
                    report_logic.earlier_add(REP, last_measure); // the dead page's numbers stay
                    last_measure = null;
                    web = null;
                    page_ready = false;
                    drop_web(v);
                    if (visible) // a renderer reclaimed in the background is rebuilt at onStart (R2 S7)
                        make_web();
                }
                return true;
            }
        });
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            fallback_bridge = false;
            WebViewCompat.addWebMessageListener(w, "btgnss", Set.of(ORIGIN), (view, msg, origin, main, proxy) -> {
                if (view == web)
                    on_msg(msg.getData(), proxy);
            });
        } else {
            fallback_bridge = true;
            w.addJavascriptInterface(new Object() {
                @JavascriptInterface
                public void postMessage(String m) {
                    ui.post(() -> {
                        if (web == w)
                            on_msg(m, null);
                    });
                }
            }, "btgnss");
        }
        web = w;
        root.addView(w, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        w.loadUrl(PAGE);
    }

    /** S12: out of its parent before destroy() */
    static void drop_web(WebView w) {
        if (w.getParent() instanceof ViewGroup)
            ((ViewGroup) w.getParent()).removeView(w);
        w.destroy();
    }

    /** One loop: an epoch every 100 ms by deadline, parsed, built, offered. */
    void start_reader() {
        reader = new Thread(() -> {
            final view_logic.memo m = new view_logic.memo();
            NativeParser.reset();
            long t = 0;
            long next = SystemClock.elapsedRealtime();
            while (!stop.get()) {
                final byte[] e = demo_10hz.epoch(t);
                final String out = NativeParser.feed_bytes(e, e.length, 0);
                final String st = view_logic.state(out, t, m);
                if (st != null) {
                    synchronized (REP) {
                        REP.offered++;
                    }
                    coalesce.offer(slot, st);
                }
                t += demo_10hz.EPOCH_MS;
                next += demo_10hz.EPOCH_MS;
                long wait = next - SystemClock.elapsedRealtime();
                if (wait < -1000) { // slept (Doze): no catch-up burst
                    next = SystemClock.elapsedRealtime();
                    wait = 0;
                }
                try {
                    if (wait > 0)
                        Thread.sleep(wait);
                } catch (InterruptedException x) {
                    return;
                }
            }
        }, "pilot reader");
        reader.setDaemon(true);
        reader.start();
    }

    void start_reporter() {
        reporter = new Thread(() -> {
            while (!stop.get()) {
                report_logic.pss_add(REP, Debug.getPss());
                write_report();
                try {
                    Thread.sleep(REPORT_MS);
                } catch (InterruptedException x) {
                    return;
                }
            }
        }, "pilot reporter");
        reporter.setDaemon(true);
        reporter.start();
    }

    /** Slot drops since the last look go to the cause of the moment (S3): hidden, or the page not keeping up. */
    void account_drops(boolean while_visible) {
        synchronized (REP) { // also from the reporter thread (R2 S4); takes the slot's lock inside, never the reverse
            final long d = coalesce.dropped(slot);
            final long delta = d - slot_dropped_seen;
            slot_dropped_seen = d;
            if (delta <= 0)
                return;
            if (while_visible)
                REP.dropped_visible += delta;
            else
                REP.dropped_hidden += delta;
        }
    }

    /** The frame pump (A4): at most every PUMP_NS, only while visible. */
    final Choreographer.FrameCallback pump = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long now_ns) {
            if (!visible)
                return;
            if (now_ns - last_pump_ns >= PUMP_NS) {
                last_pump_ns = now_ns;
                account_drops(true);
                final String s = coalesce.take(slot);
                if (s != null) {
                    if (page_ready && send(s)) {
                        synchronized (REP) {
                            REP.sent++;
                        }
                    } else {
                        synchronized (REP) {
                            REP.dropped_not_ready++;
                        }
                    }
                }
            }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    boolean send(String s) {
        if (web == null)
            return false;
        if (fallback_bridge) {
            web.evaluateJavascript("window.btgnssReceive&&window.btgnssReceive(" + JSONObject.quote(s) + ")", null);
            return true;
        }
        if (reply == null)
            return false;
        reply.postMessage(s);
        return true;
    }

    /** JS -> Java, main thread. */
    void on_msg(String raw, JavaScriptReplyProxy proxy) {
        JSONObject m;
        try {
            m = new JSONObject(raw == null ? "" : raw);
        } catch (JSONException e) {
            m = null;
        }
        switch (m == null ? "" : m.optString("k")) {
        case "ready":
            if (proxy != null)
                reply = proxy;
            page_ready = true;
            final JSONObject info = new JSONObject();
            try {
                info.put("k", "info");
                info.put("webview", REP.webview_pkg + " " + REP.webview_version);
                info.put("bridge", fallback_bridge ? "javascript-interface" : "web-message-listener");
            } catch (JSONException e) {
                // left out
            }
            send(info.toString());
            break;
        case "rendered":
            rendered_once = true;
            synchronized (REP) {
                if (REP.cold_start_ms < 0) // once per process (S2)
                    REP.cold_start_ms = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime();
            }
            break;
        case "measure":
            last_measure = raw;
            if (!visible) // the answer to onPause's ask lands after onStop's write (R2 S2)
                new Thread(this::write_report, "pilot report write").start();
            break;
        case "share":
            share_report();
            break;
        case "ctxlost":
        case "ctxrestored":
        case "blank":
            break; // counted by the page's own measure
        default:
            synchronized (REP) {
                REP.unknown_msgs++; // S13
            }
        }
    }

    interface pixels_cb {
        void got(int[] px);
    }

    /** PixelCopy of a window rect into w x h pixels; null on any failure. Main thread. */
    void capture(Rect r, int w, int h, pixels_cb cb) {
        final Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            PixelCopy.request(getWindow(), r, bm, result -> {
                int[] px = null;
                if (result == PixelCopy.SUCCESS) {
                    px = new int[w * h];
                    bm.getPixels(px, 0, w, 0, 0, w, h);
                }
                bm.recycle();
                cb.got(px);
            }, ui);
        } catch (IllegalArgumentException e) {
            bm.recycle(); // no surface yet
            cb.got(null);
        }
    }

    /**
     * A6 + S5: blank = the whole WebView one colour; frozen = the beat block (top-left, changed by every
     * rendered state) alike in three captures BEAT_GAP_MS apart while states are being sent. Only after the
     * page rendered (S4), and each result counts only if the same WebView is still shown.
     */
    final Runnable blank_check = new Runnable() {
        @Override
        public void run() {
            final WebView w = web;
            if (!visible)
                return;
            if (w == null || !page_ready || !rendered_once || w.getWidth() == 0 || w.getHeight() == 0) {
                ui.postDelayed(this, BLANK_RETRY_MS); // not checked yet: soon, not in 4 min (R2 S3)
                return;
            }
            ui.postDelayed(this, BLANK_EVERY_MS);
            synchronized (REP) {
                REP.blank_checks++;
            }
            final int[] at = new int[2];
            w.getLocationInWindow(at);
            capture(new Rect(at[0], at[1], at[0] + w.getWidth(), at[1] + w.getHeight()), BLANK_PX, BLANK_PX, px -> {
                if (visible && web == w && blank_logic.is_blank(px, BLANK_TOL)) {
                    synchronized (REP) {
                        REP.blanks_java++;
                    }
                    Log.w(TAG, "the WebView looks blank");
                }
            });
            final int beat = Math.max(1, Math.round(BEAT_DP * getResources().getDisplayMetrics().density));
            final Rect br = new Rect(at[0], at[1], at[0] + beat, at[1] + beat);
            final int[][] caps = new int[3][];
            final long sent0;
            synchronized (REP) {
                sent0 = REP.sent;
            }
            for (int k = 0; k < caps.length; k++) {
                final int idx = k;
                ui.postDelayed(() -> {
                    if (!visible || web != w)
                        return;
                    capture(br, BEAT_PX, BEAT_PX, px -> {
                        caps[idx] = px;
                        if (idx != caps.length - 1 || !visible || web != w)
                            return;
                        final long sent;
                        synchronized (REP) {
                            sent = REP.sent;
                        }
                        // states went out meanwhile but the block never changed: the surface is not drawn
                        if (sent - sent0 >= 3 && blank_logic.all_alike(caps, BLANK_TOL)) {
                            synchronized (REP) {
                                REP.frozen_java++;
                            }
                            Log.w(TAG, "the WebView surface looks frozen");
                        }
                    });
                }, k * BEAT_GAP_MS);
            }
        }
    };

    String report_text() {
        if (!visible)
            account_drops(false); // a report written while hidden adds up (R2 S4)
        final AccessibilityManager am = getSystemService(AccessibilityManager.class);
        synchronized (REP) {
            REP.talkback = am != null && am.isTouchExplorationEnabled(); // S8: as it is now
            REP.uptime_ms = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime();
        }
        return report_logic.report(REP, last_measure);
    }

    /** S10: one writer at a time. */
    void write_report() {
        synchronized (REPORT_LOCK) { // the text too: an older text never lands after a newer one
            final String text = report_text();
            final File f = new File(getFilesDir(), REPORT);
            final File tmp = new File(getFilesDir(), REPORT + ".tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) {
                o.write(text.getBytes(StandardCharsets.UTF_8));
                o.getFD().sync();
            } catch (IOException e) {
                Log.w(TAG, "report not written: " + e.getClass().getSimpleName());
                return;
            }
            if (!tmp.renameTo(f))
                Log.w(TAG, "report not renamed");
        }
    }

    void share_report() {
        final Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "BTGNSS pilot report");
        i.putExtra(Intent.EXTRA_TEXT, report_text());
        startActivity(Intent.createChooser(i, "Share report"));
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (started_once) {
            synchronized (REP) {
                REP.bg_fg_cycles++;
            }
        }
        started_once = true;
        account_drops(false); // what was replaced while hidden
        visible = true;
        if (web == null)
            make_web();
        Choreographer.getInstance().removeFrameCallback(pump);
        Choreographer.getInstance().postFrameCallback(pump);
        ui.removeCallbacks(blank_check);
        ui.postDelayed(blank_check, BLANK_FIRST_MS);
    }

    @Override
    protected void onPause() {
        if (page_ready)
            send(MEASURE_ASK); // JS may not run after onStop
        super.onPause();
    }

    @Override
    protected void onStop() {
        account_drops(true);
        visible = false;
        Choreographer.getInstance().removeFrameCallback(pump);
        ui.removeCallbacks(blank_check);
        new Thread(this::write_report, "pilot report write").start();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        stop.set(true);
        if (reader != null)
            reader.interrupt();
        if (reporter != null)
            reporter.interrupt();
        ui.removeCallbacksAndMessages(null);
        if (web != null) {
            drop_web(web);
            web = null;
        }
        super.onDestroy();
    }
}
