package com.clearevo.btgnss_pilot;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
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
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;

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
import java.util.concurrent.atomic.AtomicLong;

/**
 * Pilot shell (thin, docs/pilot_spec.md): one WebView, the DEMO reader loop, the frame pump, the blank check,
 * the report file. Logic lives in demo_10hz / view_logic / coalesce / blank_logic / report_logic.
 * Threads: the reader (offers), the reporter (PSS + file), the main thread (everything else).
 */
public class pilot_activity extends Activity {
    static final String TAG = "btgnss_pilot";
    static final String ORIGIN = "https://appassets.androidplatform.net";
    static final String PAGE = ORIGIN + "/assets/web/index.html";
    static final long PUMP_NS = 50_000_000L; // at most 20 states a second to the page
    static final long REPORT_MS = 60_000;
    static final long BLANK_FIRST_MS = 2_000, BLANK_EVERY_MS = 600_000;
    static final int BLANK_PX = 32, BLANK_TOL = 8;
    static final String MEASURE_ASK = "{\"k\":\"measure?\"}";
    static boolean start_counted; // once per process (A9)

    final coalesce.slot slot = new coalesce.slot();
    final report_logic.java_side rep = report_logic.java_side();
    final Handler ui = new Handler(Looper.getMainLooper());
    final AtomicBoolean stop = new AtomicBoolean(false);
    final AtomicLong not_ready_drops = new AtomicLong();
    WebView web; // main thread only, like the fields below
    JavaScriptReplyProxy reply; // set by the page's ready
    boolean fallback_bridge, page_ready, visible, started_once;
    long last_pump_ns;
    volatile String last_measure;
    Thread reader, reporter;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        final PackageInfo wv = WebViewCompat.getCurrentWebViewPackage(this);
        if (wv != null) {
            rep.webview_pkg = wv.packageName;
            rep.webview_version = String.valueOf(wv.versionName);
        }
        rep.device = Build.MANUFACTURER + " " + Build.MODEL;
        rep.android = Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")";
        final AccessibilityManager am = getSystemService(AccessibilityManager.class);
        rep.talkback = am != null && am.isTouchExplorationEnabled();
        final SharedPreferences sp = getSharedPreferences("pilot", MODE_PRIVATE);
        if (!start_counted) {
            start_counted = true;
            sp.edit().putLong("starts", sp.getLong("starts", 0) + 1).apply();
        }
        rep.starts = sp.getLong("starts", 1);
        make_web();
        start_reader();
        start_reporter();
    }

    @SuppressLint("SetJavaScriptEnabled")
    void make_web() {
        page_ready = false;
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
                rep.renderer_gone++;
                Log.w(TAG, "renderer gone (crash=" + d.didCrash() + "), rebuilding the WebView");
                if (v == web) {
                    web = null;
                    v.destroy();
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
        setContentView(w);
        w.loadUrl(PAGE);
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
                coalesce.offer(slot, view_logic.state(out, t, m));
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
                report_logic.pss_add(rep, Debug.getPss());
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

    /** The frame pump (A4): at most every PUMP_NS, only while visible. */
    final Choreographer.FrameCallback pump = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long now_ns) {
            if (!visible)
                return;
            if (now_ns - last_pump_ns >= PUMP_NS) {
                last_pump_ns = now_ns;
                final String s = coalesce.take(slot);
                if (s != null) {
                    if (page_ready)
                        send(s);
                    else
                        not_ready_drops.incrementAndGet();
                }
            }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    void send(String s) {
        if (web == null)
            return;
        if (fallback_bridge)
            web.evaluateJavascript("window.btgnssReceive&&window.btgnssReceive(" + JSONObject.quote(s) + ")", null);
        else if (reply != null)
            reply.postMessage(s);
    }

    /** JS -> Java, main thread. */
    void on_msg(String raw, JavaScriptReplyProxy proxy) {
        final JSONObject m;
        try {
            m = new JSONObject(raw == null ? "" : raw);
        } catch (JSONException e) {
            return;
        }
        switch (m.optString("k")) {
        case "ready":
            if (proxy != null)
                reply = proxy;
            page_ready = true;
            final JSONObject info = new JSONObject();
            try {
                info.put("k", "info");
                info.put("webview", rep.webview_pkg + " " + rep.webview_version);
                info.put("bridge", fallback_bridge ? "javascript-interface" : "web-message-listener");
            } catch (JSONException e) {
                // left out
            }
            send(info.toString());
            break;
        case "rendered":
            if (rep.cold_start_ms < 0)
                rep.cold_start_ms = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime();
            break;
        case "measure":
            last_measure = raw;
            break;
        case "share":
            share_report();
            break;
        default:
            break; // ctxlost / ctxrestored / blank are counted by the page's measure
        }
    }

    /** A6: a PixelCopy of the WebView's window area, 32 x 32, judged by blank_logic. */
    final Runnable blank_check = new Runnable() {
        @Override
        public void run() {
            if (!visible || web == null || web.getWidth() == 0 || web.getHeight() == 0)
                return;
            final int[] at = new int[2];
            web.getLocationInWindow(at);
            final Rect r = new Rect(at[0], at[1], at[0] + web.getWidth(), at[1] + web.getHeight());
            final Bitmap bm = Bitmap.createBitmap(BLANK_PX, BLANK_PX, Bitmap.Config.ARGB_8888);
            try {
                PixelCopy.request(getWindow(), r, bm, result -> {
                    if (result == PixelCopy.SUCCESS) {
                        final int[] px = new int[BLANK_PX * BLANK_PX];
                        bm.getPixels(px, 0, BLANK_PX, 0, 0, BLANK_PX, BLANK_PX);
                        if (blank_logic.is_blank(px, BLANK_TOL)) {
                            rep.blanks_java++;
                            Log.w(TAG, "the WebView looks blank");
                        }
                    }
                    bm.recycle();
                }, ui);
            } catch (IllegalArgumentException e) {
                bm.recycle(); // no surface yet
            }
            ui.postDelayed(this, BLANK_EVERY_MS);
        }
    };

    String report_text() {
        rep.dropped = coalesce.dropped(slot) + not_ready_drops.get();
        rep.uptime_ms = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime();
        return report_logic.report(rep, last_measure);
    }

    void write_report() {
        final File f = new File(getFilesDir(), "pilot_report.json");
        final File tmp = new File(getFilesDir(), "pilot_report.json.tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(report_text().getBytes(StandardCharsets.UTF_8));
            o.getFD().sync();
        } catch (IOException e) {
            Log.w(TAG, "report not written: " + e.getClass().getSimpleName());
            return;
        }
        if (!tmp.renameTo(f))
            Log.w(TAG, "report not renamed");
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
        if (started_once)
            rep.bg_fg_cycles++;
        started_once = true;
        visible = true;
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
        ui.removeCallbacks(blank_check);
        if (web != null)
            web.destroy();
        super.onDestroy();
    }
}
