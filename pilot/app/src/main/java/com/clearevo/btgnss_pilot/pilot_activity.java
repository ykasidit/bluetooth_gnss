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

import org.jspecify.annotations.Nullable;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Pilot shell (thin, docs/pilot_spec.md). Logic lives in demo_10hz / view_logic / coalesce / blank_logic /
 * report_logic. House rule: each lifecycle is ONE loop on its own thread; callbacks only count, set a flag or wake
 * a queue. The loops: reader (an epoch every 100 ms -> the coalescing slot), reporter (the only writer of the report file:
 * every minute or when woken), checker (blank and frozen checks: waits for a start, then PixelCopies through
 * CountDownLatches). The main thread renders (the Choreographer pump) and answers the page. No synchronized
 * methods; counters are atomics (report_logic).
 */
public class pilot_activity extends Activity {
    static final String TAG = "btgnss_pilot";
    static final String ORIGIN = "https://appassets.androidplatform.net";
    static final String PAGE = ORIGIN + "/assets/web/index.html";
    static final long PUMP_NS = 50_000_000L; // at most 20 states a second to the page
    static final long REPORT_MS = 60_000;
    static final long CHECK_FIRST_MS = 2_000, CHECK_RETRY_MS = 1_000, CHECK_EVERY_MS = 240_000; // not the soak's 10 min
    static final int CHECK_RETRIES = 60; // the page rendered within a minute of a start, or this start is skipped
    static final long BEAT_GAP_MS = 700; // three captures of the beat block this far apart
    static final long BEAT_PERIOD_MS = 28 * demo_10hz.EPOCH_MS; // the page's beat: 28 levels, one per state (app.js)
    static final long CAPTURE_WAIT_MS = 2_000;
    static final int BLANK_PX = 32, BLANK_TOL = 8, BEAT_DP = 12, BEAT_PX = 4;
    static final String MEASURE_ASK = "{\"k\":\"measure?\"}";
    static final String REPORT = "pilot_report.json";

    /** one per process (review R1 S2): an activity recreated in a live process goes on counting */
    static final report_logic.java_side REP = report_logic.java_side();
    static final AtomicBoolean PROCESS_STARTED = new AtomicBoolean(false);

    final coalesce.slot states = new coalesce.slot();
    final Handler ui = new Handler(Looper.getMainLooper());
    final AtomicBoolean stop = new AtomicBoolean(false);
    final AtomicLong slot_dropped_seen = new AtomicLong();
    final LinkedBlockingQueue<Boolean> report_kick = new LinkedBlockingQueue<>(1);
    final LinkedBlockingQueue<Boolean> check_kick = new LinkedBlockingQueue<>(1);
    @Nullable FrameLayout root;
    @Nullable WebView web; // main thread only
    @Nullable JavaScriptReplyProxy reply; // set by the page's ready
    boolean fallback_bridge, started_once; // main thread only
    volatile boolean visible, page_ready, rendered_once; // also read by the checker thread
    long last_pump_ns; // main thread only
    volatile @Nullable String last_measure;
    @Nullable Thread reader, reporter, checker;

    @Override
    protected void onCreate(@Nullable Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (PROCESS_STARTED.compareAndSet(false, true)) {
            keep_prev(); // S6
            final SharedPreferences sp = getSharedPreferences("pilot", MODE_PRIVATE);
            final long starts = sp.getLong("starts", 0) + 1;
            sp.edit().putLong("starts", starts).apply();
            REP.starts.set(starts);
            final PackageInfo wv = WebViewCompat.getCurrentWebViewPackage(this);
            if (wv != null) {
                REP.webview_pkg = wv.packageName;
                REP.webview_version = String.valueOf(wv.versionName);
            }
            REP.device = Build.MANUFACTURER + " " + Build.MODEL;
            REP.android = Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")";
        }
        final FrameLayout r = new FrameLayout(this);
        // targetSdk 36 is edge-to-edge on Android 15+: keep the page out of the bars. The calls are API 30;
        // below 35 the window already fits the bars (review R2 S1: minSdk 26 crashed here).
        if (Build.VERSION.SDK_INT >= 30)
            r.setOnApplyWindowInsetsListener((v, ins) -> {
                final Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            });
        root = r;
        setContentView(r);
        make_web(r);
        reader = start("pilot reader", this::reader_run);
        reporter = start("pilot reporter", this::reporter_run);
        checker = start("pilot checker", this::checker_run);
    }

    static Thread start(String name, Runnable run) {
        final Thread t = new Thread(run, name);
        t.setDaemon(true);
        t.start();
        return t;
    }

    /** The run before is kept only when it lasted a minute: measure.sh's own force-stops would leave 2 s reports. */
    void keep_prev() {
        // a process killed between a tmp write and its rename leaves a tmp of another thread id: none is ours now
        final File[] stale = getFilesDir().listFiles((d, n) -> n.startsWith(REPORT + ".") && n.endsWith(".tmp"));
        if (stale != null)
            for (final File t : stale)
                if (!t.delete())
                    Log.w(TAG, "stale report tmp not deleted");
        final File f = new File(getFilesDir(), REPORT);
        final long up;
        try {
            final String t = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            up = new JSONObject(t).getJSONObject("java").optLong("uptime_ms", 0);
        } catch (IOException | JSONException | RuntimeException e) {
            return;
        }
        if (up >= 60_000 && !f.renameTo(new File(getFilesDir(), "pilot_report.prev.json")))
            Log.w(TAG, "previous report not kept");
    }

    @SuppressLint("SetJavaScriptEnabled")
    void make_web(FrameLayout parent) {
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
            public @Nullable WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return loader.shouldInterceptRequest(r.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !r.getUrl().toString().startsWith(ORIGIN); // no navigation away
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                // without true the app dies with the renderer (A8); a new WebView takes its place
                REP.renderer_gone.incrementAndGet();
                Log.w(TAG, "renderer gone (crash=" + d.didCrash() + "), rebuilding the WebView");
                if (same(v, web)) {
                    report_logic.earlier_add(REP, last_measure); // the dead page's numbers stay
                    last_measure = null;
                    web = null;
                    page_ready = false;
                    drop_web(v);
                    if (visible && root != null) // a renderer reclaimed in the background is rebuilt at onStart (R2 S7)
                        make_web(root);
                }
                return true;
            }
        });
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            fallback_bridge = false;
            WebViewCompat.addWebMessageListener(w, "btgnss", Set.of(ORIGIN), (view, msg, origin, main, proxy) -> {
                if (same(view, web))
                    on_msg(msg.getData(), proxy);
            });
        } else {
            fallback_bridge = true;
            w.addJavascriptInterface(new Object() {
                @JavascriptInterface
                public void postMessage(String m) {
                    ui.post(() -> {
                        if (same(web, w))
                            on_msg(m, null);
                    });
                }
            }, "btgnss");
        }
        web = w;
        parent.addView(w, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        w.loadUrl(PAGE);
    }

    /**
     * The ownership re-check: is this still the WebView we made? Identity, never a value comparison - the only place
     * ReferenceEquality is suppressed (review R5-G3: a class-wide suppression let == on the page's strings through).
     */
    @SuppressWarnings("ReferenceEquality")
    static boolean same(@Nullable WebView a, @Nullable WebView b) {
        return a == b;
    }

    /** S12: out of its parent before destroy() */
    static void drop_web(WebView w) {
        if (w.getParent() instanceof ViewGroup)
            ((ViewGroup) w.getParent()).removeView(w);
        w.destroy();
    }

    /** One loop: an epoch every 100 ms by deadline, parsed, built, offered. */
    void reader_run() {
        final view_logic.memo m = new view_logic.memo();
        NativeParser.reset();
        long t = 0;
        long next = SystemClock.elapsedRealtime();
        while (!stop.get()) {
            final byte[] e = demo_10hz.epoch(t);
            final String st = view_logic.state(NativeParser.feed_bytes(e, e.length, 0), t, m);
            if (st != null) {
                REP.offered.incrementAndGet();
                coalesce.offer(states, st);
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
    }

    /** The only writer of the report file (S10 without a lock): every REPORT_MS, or at once when woken. */
    void reporter_run() {
        try {
            reporter_loop();
        } finally {
            write_report(); // the kick that answers onPause's ask may have been cut off by onDestroy's interrupt
        }
    }

    void reporter_loop() {
        long next_pss = 0;
        while (!stop.get()) {
            final long now = SystemClock.elapsedRealtime();
            if (now >= next_pss) {
                report_logic.pss_add(REP, Debug.getPss());
                next_pss = now + REPORT_MS;
            }
            write_report();
            try {
                report_kick.poll(Math.max(1, next_pss - SystemClock.elapsedRealtime()), TimeUnit.MILLISECONDS);
            } catch (InterruptedException x) {
                return;
            }
        }
    }

    void wake_reporter() {
        report_kick.offer(Boolean.TRUE); // a second wake while one waits is the same wake
    }

    /** Slot drops since the last look go to the cause of the moment (S3): hidden, or the page not keeping up. */
    void account_drops(boolean while_visible) {
        // main thread and the reporter (a hidden report) both call this: only the call that moves `seen` forward
        // counts the step, so two calls never count one drop twice (R4-S1)
        final long d = coalesce.dropped(states);
        for (;;) {
            final long prev = slot_dropped_seen.get();
            if (d <= prev)
                return;
            if (slot_dropped_seen.compareAndSet(prev, d)) {
                (while_visible ? REP.dropped_visible : REP.dropped_hidden).addAndGet(d - prev);
                return;
            }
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
                final String s = coalesce.take(states);
                if (s != null)
                    (page_ready && send(s) ? REP.sent : REP.dropped_not_ready).incrementAndGet();
            }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    boolean send(String s) {
        final WebView w = web;
        if (w == null)
            return false;
        if (fallback_bridge) {
            w.evaluateJavascript("window.btgnssReceive&&window.btgnssReceive(" + JSONObject.quote(s) + ")", null);
            return true;
        }
        final JavaScriptReplyProxy p = reply;
        if (p == null)
            return false;
        p.postMessage(s);
        return true;
    }

    /** JS -> Java, main thread. */
    void on_msg(@Nullable String raw, @Nullable JavaScriptReplyProxy proxy) {
        JSONObject m;
        try {
            m = new JSONObject(raw == null ? "" : raw);
        } catch (JSONException e) {
            m = null;
        }
        switch (m == null ? "" : m.optString("k")) {
        case "ready" -> {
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
        }
        case "rendered" -> {
            rendered_once = true;
            REP.cold_start_ms.compareAndSet(-1, SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()); // once per process (S2)
        }
        case "measure" -> {
            last_measure = raw;
            if (!visible) // the answer to onPause's ask lands after onStop's write (R2 S2)
                wake_reporter();
        }
        case "share" -> share_report();
        case "loop_error" -> REP.loop_errors.incrementAndGet(); // the page's supervisor restarted a loop
        case "ctxlost", "ctxrestored", "blank" -> {
            // counted by the page's own measure
        }
        default -> REP.unknown_msgs.incrementAndGet(); // S13
        }
    }

    /** What a capture gave: the pixels and the WebView they are of; both null when nothing could be read. */
    static final class shot {
        int @Nullable [] px;
        @Nullable WebView w;
    }

    /**
     * A PixelCopy of the WebView (beat = only its top-left beat block), asked on the main thread and waited for
     * here through a latch with a timeout. Checker thread only.
     */
    shot capture(boolean beat) throws InterruptedException {
        final shot r = new shot();
        final CountDownLatch done = new CountDownLatch(1);
        ui.post(() -> {
            final WebView w = web;
            if (!visible || w == null || w.getWidth() == 0 || w.getHeight() == 0) {
                done.countDown();
                return;
            }
            final int[] at = new int[2];
            w.getLocationInWindow(at);
            final int side = Math.max(1, Math.round(BEAT_DP * getResources().getDisplayMetrics().density));
            final Rect rect = beat ? new Rect(at[0], at[1], at[0] + side, at[1] + side)
                    : new Rect(at[0], at[1], at[0] + w.getWidth(), at[1] + w.getHeight());
            final int n = beat ? BEAT_PX : BLANK_PX;
            final Bitmap bm = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
            try {
                PixelCopy.request(getWindow(), rect, bm, result -> {
                    if (result == PixelCopy.SUCCESS && visible && same(web, w)) {
                        final int[] px = new int[n * n];
                        bm.getPixels(px, 0, n, 0, 0, n, n);
                        r.px = px;
                        r.w = w;
                    }
                    bm.recycle();
                    done.countDown();
                }, ui);
            } catch (IllegalArgumentException e) {
                bm.recycle(); // no surface yet
                done.countDown();
            }
        });
        if (!done.await(CAPTURE_WAIT_MS, TimeUnit.MILLISECONDS))
            return new shot(); // a late answer writes into r, which nobody reads: no data race on what is judged
        return r;
    }

    /**
     * One loop (A6 + S5): wait for a start (or CHECK_EVERY_MS), wait for the page's first render, then judge one
     * capture of the whole WebView (blank = one colour) and three of the beat block BEAT_GAP_MS apart (frozen = all
     * alike while states were sent). A capture of another WebView, or none, ends this round.
     */
    void checker_run() {
        try {
            while (!stop.get()) {
                check_kick.poll(CHECK_EVERY_MS, TimeUnit.MILLISECONDS);
                Thread.sleep(CHECK_FIRST_MS);
                int tries = 0;
                while (visible && !(page_ready && rendered_once) && tries++ < CHECK_RETRIES)
                    Thread.sleep(CHECK_RETRY_MS);
                if (!visible || !(page_ready && rendered_once))
                    continue;
                final shot whole = capture(false);
                if (whole.px == null)
                    continue;
                REP.blank_checks.incrementAndGet();
                if (blank_logic.is_blank(whole.px, BLANK_TOL)) {
                    REP.blanks_java.incrementAndGet();
                    Log.w(TAG, "the WebView looks blank");
                }
                final long sent0 = REP.sent.get();
                final int[][] caps = new int[3][];
                boolean alike = true;
                long prev_at = 0, widest = 0;
                for (int k = 0; k < caps.length && alike; k++) {
                    if (k > 0)
                        Thread.sleep(BEAT_GAP_MS);
                    final long at = SystemClock.elapsedRealtime();
                    if (k > 0)
                        widest = Math.max(widest, at - prev_at);
                    prev_at = at;
                    final shot s = capture(true);
                    final int[] px = s.px;
                    alike = px != null && same(s.w, whole.w);
                    if (px != null)
                        caps[k] = px;
                }
                // states went out meanwhile but the block never changed: the surface is not drawn. Two captures a
                // whole beat period apart look alike on a live page too: no verdict then (R5-S1)
                if (alike && widest < BEAT_PERIOD_MS - demo_10hz.EPOCH_MS && REP.sent.get() - sent0 >= 3
                        && blank_logic.all_alike(caps, BLANK_TOL)) {
                    REP.frozen_java.incrementAndGet();
                    Log.w(TAG, "the WebView surface looks frozen");
                }
            }
        } catch (InterruptedException e) {
            // onDestroy
        }
    }

    String report_text() {
        if (!visible)
            account_drops(false); // a report written while hidden adds up (R2 S4)
        final AccessibilityManager am = getSystemService(AccessibilityManager.class);
        REP.talkback = am != null && am.isTouchExplorationEnabled(); // S8: as it is now
        REP.uptime_ms = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime();
        return report_logic.report(REP, last_measure);
    }

    /** Reporter thread only. */
    void write_report() {
        final String text = report_text();
        final File f = new File(getFilesDir(), REPORT);
        // a tmp file per thread: an old activity's reporter still finishing beside a new one never shares it
        final File tmp = new File(getFilesDir(), REPORT + "." + Process.myTid() + ".tmp");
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
            REP.bg_fg_cycles.incrementAndGet();
        started_once = true;
        account_drops(false); // what was replaced while hidden
        visible = true;
        if (web == null && root != null)
            make_web(root);
        Choreographer.getInstance().removeFrameCallback(pump);
        Choreographer.getInstance().postFrameCallback(pump);
        check_kick.offer(Boolean.TRUE);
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
        wake_reporter();
        super.onStop();
    }

    static void interrupt(@Nullable Thread t) {
        if (t != null)
            t.interrupt();
    }

    @Override
    protected void onDestroy() {
        stop.set(true);
        interrupt(reader);
        interrupt(reporter);
        interrupt(checker);
        ui.removeCallbacksAndMessages(null);
        final WebView w = web;
        if (w != null) {
            drop_web(w);
            web = null;
        }
        super.onDestroy();
    }
}
