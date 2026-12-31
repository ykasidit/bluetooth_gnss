package com.clearevo.bluetooth_gnss;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.FrameLayout;
import android.view.Choreographer;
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

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.NativeParser;
import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.flutter_prefs;
import com.clearevo.libbluetooth_gnss_service.ui_text;

import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.util.HashMap;
import java.util.Set;

// The app's one screen (batray_merge phase 8: no Flutter): one WebView over the service's Rust view state.
// A thin shell: the page (assets/web, panels/) draws everything; this sends it the view state at display
// rate (web_logic.send_due, on the Choreographer) and runs its few commands. Every call the page makes
// goes to app_calls ({"k":"call"}, docs/web_bridge.md), with its event streams. The launcher activity and
// the target of Tasker intents, the tile, the widget and the notifications (MAIN_ACTIVITY_CLASSNAME):
// singleTop, so an intent to a running screen comes to onNewIntent. Android's Back asks the page
// ({"k":"back"}); its {"k":"back_done","leave":true} closes the screen.
public class MainActivity extends Activity {
    public static final String APPLICATION_ID = app_calls.APPLICATION_ID;
    public static final String MAIN_ACTIVITY_CLASSNAME = "com.clearevo.bluetooth_gnss.MainActivity";
    static final String TAG = "btgnss_main";
    static final String ORIGIN = "https://appassets.androidplatform.net";
    static final String PAGE = ORIGIN + "/assets/web/index.html";
    /** The WebView version is written once per process (final 2 F3). */
    static final java.util.concurrent.atomic.AtomicBoolean WEBVIEW_TOLD = new java.util.concurrent.atomic.AtomicBoolean(false);

    @Nullable WebView web; // one at a time; rebuilt when its renderer is gone
    @Nullable FrameLayout root; // holds the WebView, padded by the system bars and the keyboard
    /** What is shown instead of the page (web_logic.NO_WEB_*): a WebView that could not be made, a renderer lost too often. */
    int no_web = web_logic.NO_WEB_NONE;
    int chromium = 0; // the version of the WebView that failed, 0 = not known
    String no_web_text = ""; // what failed, for the message's technical lines
    /** When pages were made again after a lost renderer (web_logic.remake_due; main thread only). */
    final long[] remakes_ns = new long[web_logic.REMAKES_MAX];
    @Nullable JavaScriptReplyProxy reply;
    boolean fallback_bridge, page_ready, visible;
    long sent_version = -1, sent_ns;
    String sent_link = "";
    String link_now = "idle";
    long link_ns;
    static final long LINK_ASK_NS = 250_000_000L;
    File maps_dir = new File("");
    /** The app's calls, streams, pickers and service binding. */
    final app_calls app = new app_calls(this);
    /** The newest engine event not yet sent (main thread only; at most one every web_logic.MIN_GAP_NS). */
    @Nullable String event_pending;
    long event_sent_ns;
    long maps_seq; // main thread only
    /** This screen's share of the download's reports (offline_map.listen): whichever screen is live gets them. */
    final java.util.function.Consumer<JSONObject> maps_listener = (job) -> runOnUiThread(() -> {
        final String ph = job.optString("phase");
        if ("done".equals(ph) || "error".equals(ph) || "cancelled".equals(ph))
            send_maps(job);
        else
            send_job(job);
    });

    final Choreographer.FrameCallback pump = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frame_ns) {
            if (!visible)
                return;
            pump_once();
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    /** When the page was asked about a Back it has not answered yet (0 = none); a second Back after BACK_WAIT_NS leaves. */
    long back_asked_ns;
    static final long BACK_WAIT_NS = 1_000_000_000L;
    @Nullable Object back_callback; // OnBackInvokedCallback on API 33+ (an Object: the class is not on older phones)

    static final String PAGE_KEY = "page";
    String page_at = ""; // "#/guide": the page a screen made again opens at
    final android.content.res.Configuration config_was = new android.content.res.Configuration();

    @Override
    protected void onCreate(@Nullable Bundle b) {
        super.onCreate(b);
        config_was.setTo(getResources().getConfiguration());
        com.clearevo.libbluetooth_gnss_service.trace_shell.start(getApplicationContext(), "app");
        surface_shell.refresh(getApplicationContext()); // a killed process left its last drawing on the widget
        com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service.g_exiting = false; // opened again after Exit app
        app_exit.screen_is(this);
        page_at = b == null ? "" : web_logic.page_kept(b.getString(PAGE_KEY));
        if (b != null)
            Log.d(TAG, "web screen: made again by Android, at " + (page_at.isEmpty() ? "the main screen" : page_at));
        final File cache = getCacheDir();
        new Thread(() -> old_caches.remove(cache), "old_caches").start();
        maps_dir = offline_tiles.dir(getFilesDir());
        offline_map.listen(maps_listener);
        app.create();
        root = make_root();
        back_register();
        // Tasker / tile / widget / notification: bluetooth.CONNECT, bluetooth.DISCONNECT or tasker.MOCK at launch;
        // never again when Android makes the activity anew from Recents after killing the process: the task's base
        // intent would connect a session the person had stopped (FR1-O1). Before the WebView: an intent is handled
        // also when no WebView can be made (FR3-O1)
        if (web_logic.fresh_launch(b != null, getIntent().getFlags()))
            app.handleExternalIntent(getIntent());
        make_web();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        app.handleExternalIntent(intent);
    }

    // ---- Android's Back: the page decides (nav.js: closes a menu or dialog, goes back a page, or leaves)

    void back_register() {
        if (android.os.Build.VERSION.SDK_INT < 33)
            return; // onBackPressed below
        final android.window.OnBackInvokedCallback cb = this::on_back;
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
        back_callback = cb;
    }

    // Android 8-12 only: the Back key (13+ takes the OnBackInvokedCallback above, gestures included); super would
    // finish at once
    @Override
    @SuppressWarnings({"deprecation", "MissingSuperCall"})
    @SuppressLint("GestureBackNavigation")
    public void onBackPressed() {
        on_back();
    }

    void on_back() {
        final long now = SystemClock.elapsedRealtimeNanos();
        if (web_logic.back_leaves(page_ready, back_asked_ns, now, BACK_WAIT_NS) || !send("{\"k\":\"back\"}")) {
            back_asked_ns = 0;
            finish();
            return;
        }
        if (back_asked_ns == 0)
            back_asked_ns = now;
    }

    /** A supervised page loop threw (app.js map, pages/map.js fullmap): one counted line per loop (P46-O2). */
    void on_loop_error(String loop, String error) {
        final String name = web_logic.loop_name(loop);
        Log.repeat(TAG, "loop_error " + name, "web screen: the " + name + " loop failed: " + Log.scrub(web_logic.loop_error_text(error)));
        final WebView w = web;
        if ("webview".equals(loop) && w != null)
            w.post(() -> too_old(w, web_logic.loop_error_text(error))); // not inside the WebView's own call
    }

    /** The page's start check found this WebView too old: the native message with the way to update instead. */
    void too_old(WebView w, String missing) {
        if (!same(w, web))
            return;
        final int v = webview_help.chromium_of(w.getSettings().getUserAgentString());
        web = null;
        if (w.getParent() instanceof android.view.ViewGroup)
            ((android.view.ViewGroup) w.getParent()).removeView(w);
        w.destroy();
        chromium = v;
        no_web_text = missing;
        no_web_show(web_logic.NO_WEB_OLD);
    }

    void on_back_done(boolean leave) {
        back_asked_ns = 0;
        if (leave)
            finish();
    }

    @SuppressLint("SetJavaScriptEnabled")
    void make_web() {
        page_ready = false;
        reply = null;
        sent_version = -1;
        listen_none(); // a new page asks again for what it wants
        back_asked_ns = 0; // the dead page's unanswered Back is not this page's (final 4 FR4-O2)
        final WebView w;
        try {
            w = new WebView(this);
        } catch (RuntimeException | LinkageError e) {
            // WebViewFactory throws (AndroidRuntimeException) when Android System WebView is missing, disabled or being
            // updated: a plain message instead, tried again at the next onStart (FR3-O1); the class name only
            Log.repeat(TAG, "no_webview", "web screen: no WebView could be made (" + e.getClass().getSimpleName()
                    + "), a message is shown; tried again at the next start");
            chromium = 0;
            no_web_text = e.getClass().getSimpleName();
            no_web_show(web_logic.NO_WEB_MISSING);
            return;
        }
        if (no_web == web_logic.NO_WEB_MISSING) {
            Log.d(TAG, "web screen: a WebView was made after failing");
            Log.repeat_reset("no_webview");
        }
        no_web = web_logic.NO_WEB_NONE;
        if (WEBVIEW_TOLD.compareAndSet(false, true)) {
            // once per process: the web screen needs Chromium 83 or later (docs/web_pages.md, final 2 F3)
            final android.content.pm.PackageInfo pi = WebViewCompat.getCurrentWebViewPackage(this);
            Log.d(TAG, "web screen: WebView " + (pi == null ? "unknown" : web_logic.webview_version_text(pi.versionName)));
        }
        w.getSettings().setJavaScriptEnabled(true);
        w.getSettings().setDomStorageEnabled(true);
        w.getSettings().setAllowFileAccess(false);
        w.getSettings().setAllowContentAccess(false);
        // Android's stretch at the end also on a page that fits the screen: without it a drag there gets no answer at all
        // and the app looks hung (owner, 2026-12-23; Chromium OverScrollGlow.pullGlow: maxY > 0 || OVER_SCROLL_ALWAYS)
        w.setOverScrollMode(android.view.View.OVER_SCROLL_ALWAYS);
        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .addPathHandler("/offline/", path -> offline_tiles.serve(maps_dir, path))
                .addPathHandler("/mapfile/", MainActivity::map_tile)
                .build();
        w.setWebViewClient(new WebViewClientCompat() {
            @Override
            public @Nullable WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                final WebResourceResponse a = loader.shouldInterceptRequest(r.getUrl());
                // nothing on the page's own host goes to the network: what no handler serves is a 404 (R10S-1)
                if (a == null && "appassets.androidplatform.net".equals(r.getUrl().getHost()))
                    return offline_tiles.not_found();
                return a;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                // no navigation away: the page's own scheme and host exactly, never a string prefix (a host that
                // only starts with ours, or user@host, is another site: R11S-1)
                return !("https".equals(r.getUrl().getScheme()) && "appassets.androidplatform.net".equals(r.getUrl().getHost()));
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                // one line per kind plus a count (a renderer lost at every load), bounded remakes (FR3-O2)
                final String kind = web_logic.render_gone_kind(d.didCrash());
                final long now = SystemClock.elapsedRealtimeNanos();
                final boolean again = web_logic.remake_due(remakes_ns, now);
                Log.repeat(TAG, "renderer_gone " + kind, "web screen: renderer " + kind + (again ? ", the page is made again"
                        : ", " + web_logic.REMAKES_MAX + " pages made again in 60 s: a message with Try again is shown"));
                if (same(v, web)) {
                    web = null;
                    if (v.getParent() instanceof android.view.ViewGroup)
                        ((android.view.ViewGroup) v.getParent()).removeView(v);
                    v.destroy();
                    if (!again) {
                        chromium = webview_help.chromium_of(android.webkit.WebSettings.getDefaultUserAgent(MainActivity.this));
                        no_web_text = kind;
                        no_web_show(web_logic.NO_WEB_RENDERER);
                    } else {
                        web_logic.remake_note(remakes_ns, now);
                        if (visible)
                            make_web(); // else at onStart
                    }
                }
                return true; // without it the app dies with the renderer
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
                    w.post(() -> {
                        if (same(web, w))
                            on_msg(m, null);
                    });
                }
            }, "btgnss");
        }
        web = w;
        final FrameLayout r = root;
        if (r != null) {
            r.removeAllViews();
            r.addView(w);
        } else {
            setContentView(w);
        }
        if (!visible)
            w.onPause(); // made while hidden (a renderer gone at onStop): paused until onStart
        w.loadUrl(PAGE + page_at);
        page_at = ""; // once: a page made again after a lost renderer starts at the main screen
    }

    /** The native message instead of the page (FR3-O1, FR3-O2): why, the way to update, and Try again. */
    void no_web_show(int why) {
        no_web = why;
        page_ready = false;
        reply = null;
        final String lang = webview_help.lang_of(ui_text.choice(getApplicationContext()), ui_text.phone_tags());
        final android.content.pm.PackageInfo pi = WebViewCompat.getCurrentWebViewPackage(this);
        final String store = webview_help.store_package(pi == null ? null : pi.packageName, play_opens(), android.os.Build.VERSION.SDK_INT);
        Log.repeat(TAG, "no_web " + why, "web screen: message " + why + " shown, Chromium " + chromium + ", update through "
                + (store.isEmpty() ? "the phone's settings" : "the Play Store"));
        final android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        final int pad = (int) (16 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        final android.widget.TextView t = new android.widget.TextView(this);
        t.setText(String.join("\n", webview_help.lines(lang, why, chromium, store)));
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16);
        t.setPadding(0, 0, 0, pad / 2);
        t.setLineSpacing(0, 1.1f);
        t.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        box.addView(t);
        box.addView(no_web_button(webview_help.update_label(lang, store), pad * 3, () -> open_update(store)));
        box.addView(no_web_button(webview_help.retry_label(lang), pad * 3, this::no_web_retry));
        final String details = webview_help.technical(why, no_web_text, chromium, pi == null ? "" : pi.packageName,
                pi == null ? "" : web_logic.webview_version_text(pi.versionName), store,
                android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")",
                android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL, android.os.Build.SUPPORTED_ABIS[0],
                app_version());
        final android.widget.TextView note = new android.widget.TextView(this);
        note.setText(webview_help.report_note(lang));
        note.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
        note.setPadding(0, pad / 2, 0, 0);
        box.addView(note);
        box.addView(no_web_button(webview_help.report_label(lang), pad * 3, () -> report_no_web(details)));
        final android.widget.TextView tech = new android.widget.TextView(this);
        tech.setText(details);
        tech.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
        tech.setTypeface(android.graphics.Typeface.MONOSPACE);
        tech.setTextLocale(java.util.Locale.ENGLISH);
        tech.setTextIsSelectable(true);
        tech.setPadding(0, pad / 2, 0, 0);
        box.addView(tech);
        final android.widget.ScrollView all = new android.widget.ScrollView(this); // large letters on a small phone
        all.addView(box);
        final FrameLayout r = root;
        if (r != null) {
            r.removeAllViews();
            r.addView(all);
        } else {
            setContentView(all);
        }
    }

    android.widget.Button no_web_button(String words, int min_height, Runnable tapped) {
        final android.widget.Button b = new android.widget.Button(this);
        b.setText(words);
        b.setAllCaps(false);
        b.setMinHeight(min_height); // 48 dp
        b.setOnClickListener((x) -> tapped.run());
        return b;
    }

    /** An email to the developer the person sends themselves; without an email app, a GitHub issue in the browser. */
    void report_no_web(String details) {
        for (final boolean mail : new boolean[]{true, false}) {
            try {
                startActivity(new Intent(mail ? Intent.ACTION_SENDTO : Intent.ACTION_VIEW,
                        android.net.Uri.parse(webview_help.report_uri(mail, details, android.net.Uri::encode))));
                return;
            } catch (android.content.ActivityNotFoundException | SecurityException e) {
                Log.d(TAG, "web screen: report by " + (mail ? "email" : "browser") + " did not open (" + e.getClass().getSimpleName() + ")");
            }
        }
        // neither: the technical lines on the clipboard, to send in any way
        final android.content.ClipboardManager c = getSystemService(android.content.ClipboardManager.class);
        if (c != null)
            c.setPrimaryClip(android.content.ClipData.newPlainText("Bluetooth GNSS", details));
        android.widget.Toast.makeText(this, "Copied - support@clearevo.com", android.widget.Toast.LENGTH_LONG).show();
    }

    String app_version() {
        try {
            return String.valueOf(getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "unknown";
        }
    }

    static Intent play_page(String pkg) {
        return new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=" + pkg)).setPackage("com.android.vending");
    }

    /** A Play Store that opens an app's page: a phone without Google may hold a stand-in of its name that does not. */
    boolean play_opens() {
        return play_page(webview_help.GOOGLE_WEBVIEW).resolveActivity(getPackageManager()) != null;
    }

    /** The app's page in the Play Store, else the phone's update page, its About page or its settings: the first there is. */
    void open_update(String store) {
        final java.util.ArrayList<Intent> ways = new java.util.ArrayList<>();
        if (!store.isEmpty())
            ways.add(play_page(store));
        ways.add(new Intent("android.settings.SYSTEM_UPDATE_SETTINGS")); // most phones have it; not in Android's public list
        ways.add(new Intent(android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS));
        ways.add(new Intent(android.provider.Settings.ACTION_SETTINGS));
        for (final Intent i : ways) {
            try {
                startActivity(i);
                return;
            } catch (android.content.ActivityNotFoundException | SecurityException e) {
                Log.d(TAG, "web screen: " + i.getAction() + " did not open (" + e.getClass().getSimpleName() + ")");
            }
        }
    }

    /** The person's Try again: a new count of remakes, then the page. */
    void no_web_retry() {
        if (web != null)
            return;
        java.util.Arrays.fill(remakes_ns, 0);
        make_web();
    }

    /** The screen's root: targetSdk 36 is edge-to-edge on Android 15+, so the page is kept out of the system bars and
     *  the cutout, and above the keyboard (adjustResize does nothing edge-to-edge) by padding (as pilot_activity).
     *  The calls are API 30; below 35 the window already fits the bars and adjustResize moves the page. */
    FrameLayout make_root() {
        final FrameLayout r = new FrameLayout(this);
        if (android.os.Build.VERSION.SDK_INT >= 30)
            r.setOnApplyWindowInsetsListener((v, ins) -> {
                final android.graphics.Insets bars = ins.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                final android.graphics.Insets ime = ins.getInsets(android.view.WindowInsets.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, web_logic.bottom_inset(bars.bottom, ime.bottom));
                return android.view.WindowInsets.CONSUMED;
            });
        setContentView(r);
        return r;
    }

    @SuppressWarnings("ReferenceEquality") // the ownership re-check is by identity
    static boolean same(@Nullable WebView a, @Nullable WebView b) {
        return a == b;
    }

    @Override
    protected void onStart() {
        super.onStart();
        offline_map.listen(maps_listener); // the live screen gets the reports (another may have taken them)
        visible = true;
        sent_version = -1; // the page may have missed states while hidden
        app.on_start(); // bound first: whatever the WebView does, onStop unbinds a connection that was bound (FR3-O1)
        final WebView w = web;
        if (w != null)
            w.onResume(); // the page's timers and polls run again (paused at onStop)
        else if (web_logic.start_makes(false, no_web))
            make_web(); // its renderer went while hidden, or no WebView could be made last time
        Choreographer.getInstance().removeFrameCallback(pump);
        Choreographer.getInstance().postFrameCallback(pump);
    }

    @Override
    protected void onStop() {
        visible = false;
        Choreographer.getInstance().removeFrameCallback(pump);
        final WebView w = web;
        if (w != null)
            w.onPause(); // a hidden screen: the page is hidden, its 2 s polls throttled
        app.on_stop();
        super.onStop();
    }

    @Override
    protected void onPause() {
        app.on_pause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        app.on_resume();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        app.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        app.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    /** The page the person was on, when Android closes the screen to make it anew (a changed system setting). */
    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        final WebView w = web;
        out.putString(PAGE_KEY, w == null ? "" : web_logic.page_kept(w.getUrl()));
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        final int diff = c.diff(config_was);
        config_was.setTo(c);
        Log.repeat(TAG, "config " + diff, "web screen: a system setting changed (0x" + Integer.toHexString(diff) + "), the screen stays");
    }

    @Override
    protected void onDestroy() {
        // finishing no = Android closes it to make it anew: a system setting (config yes), or it needed the memory
        Log.d(TAG, "web screen: closed (finishing " + (isFinishing() ? "yes" : "no") + ", config " + (isChangingConfigurations()
                ? "0x" + Integer.toHexString(getChangingConfigurations()) : "no") + ")");
        if (android.os.Build.VERSION.SDK_INT >= 33 && back_callback instanceof android.window.OnBackInvokedCallback)
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) back_callback);
        app.on_destroy(); // every pick in flight is answered, the map file closed
        map_file.close_owned(app.m_shell); // the file this screen showed (map_file_open), never a newer screen's
        listen_none();
        offline_map.unlisten(maps_listener);
        final WebView w = web;
        web = null;
        if (w != null) {
            if (w.getParent() instanceof android.view.ViewGroup)
                ((android.view.ViewGroup) w.getParent()).removeView(w); // destroy() wants it detached first
            w.destroy();
        }
        super.onDestroy();
    }

    /** A tile of the picked map file (map_file): 200, 204 for one the file lacks, 404 otherwise (never the network). */
    static WebResourceResponse map_tile(String path) {
        final byte[] b = map_file.tile(path);
        final String mime = map_file.mime();
        if (b == null || mime == null)
            return offline_tiles.not_found();
        final java.util.Map<String, String> head = new java.util.HashMap<>();
        head.put("Access-Control-Allow-Origin", "*");
        head.put("Cache-Control", "no-cache");
        if (b.length == 0)
            return new WebResourceResponse(mime, null, 204, "No Content", head, new java.io.ByteArrayInputStream(b));
        return new WebResourceResponse(mime, null, 200, "OK", head, new java.io.ByteArrayInputStream(b));
    }

    static bluetooth_gnss_service service() {
        return bluetooth_gnss_service.curInstance;
    }

    /** What a live share tells its viewers of the phone's look (share_logic.LOOK_KEYS): units, theme, region. */
    static java.util.Map<String, String> share_look(android.content.Context app) {
        final java.util.HashMap<String, String> m = new java.util.HashMap<>();
        final android.content.SharedPreferences sp = app.getSharedPreferences(flutter_prefs.FILE, MODE_PRIVATE);
        for (String k : share_logic.LOOK_KEYS) {
            try {
                final String v = sp.getString(flutter_prefs.store_key(k), null);
                if (v != null)
                    m.put(k, v);
            } catch (ClassCastException e) {
                // stored as something else: the page takes its default too
            }
        }
        m.put("speed_unit", share_logic.speed_unit_of(m.get("speed_unit"), java.util.Locale.getDefault().getCountry()));
        return m;
    }

    String link() {
        final bluetooth_gnss_service s = service();
        if (s == null)
            return web_logic.link_state(false, false, false, false);
        try {
            return web_logic.link_state(true, s.is_bt_connected(), s.is_trying_bt_connect(), s.is_auto_reconnecting());
        } catch (Throwable t) {
            return "idle";
        }
    }

    void pump_once() {
        flush_event(SystemClock.elapsedRealtimeNanos());
        final long v;
        try {
            v = NativeParser.view_version();
        } catch (Throwable t) {
            return;
        }
        final long now = SystemClock.elapsedRealtimeNanos();
        if (now - link_ns >= LINK_ASK_NS) { // a binder call for a BLE link: not every frame
            link_ns = now;
            link_now = link();
        }
        final String l = link_now;
        if (!l.equals(sent_link))
            sent_version = -1; // the link changed: send now
        if (!web_logic.send_due(v, sent_version, now, sent_ns, page_ready, visible))
            return;
        final String view = NativeParser.view_json();
        if (view == null || !send("{\"k\":\"view\",\"link\":\"" + l + "\",\"view\":" + view + "}"))
            return;
        sent_version = v;
        sent_ns = now;
        sent_link = l;
    }

    boolean send(String s) {
        final WebView w = web;
        if (w == null)
            return false;
        if (fallback_bridge) {
            w.evaluateJavascript("window.btgnssReceive&&window.btgnssReceive(" + JSONObject.quote(s) + ")", null);
            return true;
        }
        final JavaScriptReplyProxy p = reply;
        if (p == null || !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
            return false; // a reply proxy is only made with the feature; lint wants it checked at the call
        p.postMessage(s);
        return true;
    }

    void say(String text) {
        try {
            send(new JSONObject().put("k", "note").put("text", text).toString());
        } catch (JSONException e) {
            // a plain string always goes into a JSONObject
        }
    }

    void on_msg(@Nullable String raw, @Nullable JavaScriptReplyProxy proxy) {
        String k;
        JSONObject o;
        try {
            o = new JSONObject(raw == null ? "" : raw);
            k = web_logic.command_of(o.optString("k"));
        } catch (JSONException e) {
            o = new JSONObject();
            k = "";
        }
        final JSONObject m = o;
        // every message of the current page carries its reply proxy: a call posted before "ready" (nav.js asks
        // prefs_all first) is answered through it; "ready" only turns on the view states (FR1-F1)
        if (proxy != null)
            reply = proxy;
        switch (k) {
            case "ready" -> {
                page_ready = true;
                sent_version = -1;
                send_maps(null);
            }
            case "offline_get" -> offline_get(m);
            case "offline_cancel" -> offline_map.cancel();
            case "offline_delete" -> offline_delete(m.optLong("id", -1));
            case "connect" -> connect_saved();
            case "disconnect" -> disconnect();
            case "back_done" -> on_back_done(m.optBoolean("leave", false));
            case "loop_error" -> on_loop_error(m.optString("loop"), m.optString("error"));
            case "call" -> on_call(raw == null ? "" : raw);
            case "listen" -> on_listen(web_logic.channel_of(m.opt("channel")), m.optBoolean("on", false));
            default -> {
                // an unknown command: dropped quietly (docs/web_bridge.md)
            }
        }
    }

    // ---- the bridge to app_calls (docs/web_bridge.md)

    /** A call from the page, answered once by id; an answer can come later and from any thread. */
    void on_call(String raw) {
        final web_logic.call_msg c = web_logic.call_of(raw);
        if (!c.error.isEmpty()) {
            Log.repeat(TAG, "call refused " + c.error, "web screen: a call refused: " + c.error); // never its text
            if (c.id != web_logic.NO_ID)
                send(web_logic.answer_error(c.id, c.error, null));
            return;
        }
        final int id = c.id;
        final java.util.concurrent.atomic.AtomicBoolean answered = new java.util.concurrent.atomic.AtomicBoolean(false);
        final WebView page = web;
        final app_result r = new app_result() {
            void answer(String json) {
                if (!answered.compareAndSet(false, true)) {
                    Log.repeat(TAG, "answered twice " + c.method, "web screen: " + c.method + " answered twice, the second dropped");
                    return;
                }
                runOnUiThread(() -> {
                    if (same(page, web)) // a page made again never had this call
                        send(json);
                });
            }

            @Override
            public void success(@Nullable Object value) {
                answer(web_logic.answer_ok(id, value));
            }

            @Override
            public void error(String code, @Nullable String message, @Nullable Object details) {
                answer(web_logic.answer_error(id, code, message));
            }

            @Override
            public void notImplemented() {
                answer(web_logic.answer_error(id, web_logic.NOT_IMPLEMENTED, null));
            }
        };
        if (share_calls.handles(c.method)) { // the share methods (phase 6): their own answers, off the main thread
            JSONObject args;
            try {
                args = new JSONObject(raw).optJSONObject("args");
            } catch (JSONException e) {
                args = null;
            }
            final JSONObject a0 = args;
            final File dir = getFilesDir();
            final String method = c.method;
            final android.content.Context app = getApplicationContext();
            share_sender.look = () -> share_look(app);
            main_work.run(share_live, method, () -> share_calls.answer(dir, method, a0), share_calls.fail("busy"),
                    (a) -> runOnUiThread(() -> {
                        if (same(page, web) && answered.compareAndSet(false, true))
                            send_answer(id, a);
                    }));
            return;
        }
        try {
            app.handle_web(new app_call(c.method, c.args), r);
        } catch (Throwable t) {
            // the handler catches its own; a throw here is an argument of the wrong shape (argument() on a list)
            Log.repeat(TAG, "call threw " + c.method + " " + t.getClass().getSimpleName(), "web screen: " + c.method + " failed: " + t.getClass().getSimpleName());
            r.error("call_failed", t.getClass().getSimpleName(), null);
        }
    }

    /** Starts or stops forwarding one event stream to the page. */
    void on_listen(String channel, boolean on) {
        switch (channel) {
            case "engine" -> {
                event_pending = null;
                app.engine_listen(on ? (ev) -> engine_event(ev) : null);
            }
            case "settings" -> app.settings_listen(on ? (ev) -> send_event("settings", ev) : null);
            case "compass" -> app.compass_listen(on ? (ev) -> send_event("compass", ev) : null);
            default -> {
                // an unknown stream: nothing to start
            }
        }
    }

    void listen_none() {
        event_pending = null;
        app.engine_listen(null);
        app.settings_listen(null);
        app.compass_listen(null);
    }

    void send_event(String channel, @Nullable Object data) {
        try {
            send(web_logic.event(channel, data));
        } catch (IllegalArgumentException e) {
            bluetooth_gnss_service.event_fail(TAG, "web " + channel + " event", e);
        }
    }

    /** Main thread (app_calls' handler): device messages go at once, positions newest-wins at the display rate. */
    void engine_event(@Nullable Object ev) {
        final String json;
        try {
            json = web_logic.event("engine", ev);
        } catch (RuntimeException e) { // no JSON form, or the map changed under the walk
            bluetooth_gnss_service.event_fail(TAG, "web engine event", e);
            return;
        }
        if (ev instanceof java.util.Map<?, ?> map && Boolean.TRUE.equals(map.get("is_dev_msg_map"))) {
            send(json);
            return;
        }
        event_pending = json;
        flush_event(SystemClock.elapsedRealtimeNanos());
    }

    void flush_event(long now) {
        final String p = event_pending;
        if (p == null || !page_ready || !web_logic.event_due(now, event_sent_ns))
            return; // the frame pump sends it once the gap has passed
        if (!send(p))
            return;
        event_pending = null;
        event_sent_ns = now;
    }

    /** The receiver and settings of the last Connect from the app (the tile and Tasker use the same). */
    void connect_saved() {
        // the Disconnect count at the tap, on the tapping thread as MainActivity marks it (P4-5)
        final HashMap<String, Object> mark = new HashMap<>();
        bluetooth_gnss_service.start_mark(mark);
        final Context ctx = getApplicationContext();
        final Thread worker = new Thread(() -> {
            try {
                HashMap<String, Object> args;
                try {
                    args = Util.load_last_connect_args(ctx);
                } catch (Exception e) {
                    args = null; // no file yet (a first install) or not readable: nothing saved (P4-7)
                }
                if (args == null || args.isEmpty()) {
                    runOnUiThread(() -> say("no_saved_receiver"));
                    return;
                }
                args.putAll(mark);
                Log.d(TAG, "web screen: connect with the saved settings");
                Util.connect(ctx, args);
            } catch (Throwable t) {
                Log.d(TAG, "web screen: connect failed: " + t.getClass().getSimpleName());
                runOnUiThread(() -> say("connect_failed"));
            }
        }, "web_connect");
        try {
            worker.start();
        } catch (Throwable e) { // no thread to be had: say so, never throw on the main thread (R10-J2)
            say("connect_failed");
        }
    }

    /** As the app's Disconnect (app_calls "disconnect"). */
    void disconnect() {
        Log.d(TAG, "web screen: disconnect");
        bluetooth_gnss_service.user_stop();
        final bluetooth_gnss_service s = service();
        if (s != null) {
            try {
                s.alarm_user_stop();
                s.stop_auto_reconnect_thread();
            } catch (Throwable t) {
                // as MainActivity: the stop goes on
            }
            try {
                s.close();
            } catch (Throwable t) {
                // as MainActivity
            }
        }
        stopService(new Intent(getApplicationContext(), bluetooth_gnss_service.class));
    }

    /** The saved maps and, while one runs or just ended, the download's progress. File IO: off the main thread. */
    void send_maps(@Nullable JSONObject job) {
        final File dir = maps_dir;
        final long seq = ++maps_seq; // the page keeps the newest list only: two lists can finish out of order
        main_work.run(maps_live, "map_list", () -> {
            if (job == null)
                offline_map.sweep_idle(dir);
            return new org.json.JSONArray[]{offline_tiles.list(dir), offline_tiles.unreadable(dir)};
        }, new org.json.JSONArray[0], (lists) -> {
            if (lists.length < 2) { // busy or failed: the page keeps its list ("no maps" would be untrue)
                if (job != null)
                    runOnUiThread(() -> send_job(job)); // the download's end is told all the same (R6S-3)
                return;
            }
            runOnUiThread(() -> {
                try {
                    final boolean run = offline_map.running();
                    final JSONObject m = new JSONObject().put("k", "offline").put("files", lists[0]).put("broken", lists[1])
                            .put("running", run).put("seq", seq);
                    final JSONObject last = job != null ? job : run ? offline_map.last() : null; // a screen opened mid-download (R3-W1)
                    if (last != null)
                        m.put("job", last);
                    send(m.toString());
                } catch (JSONException e) {
                    // a list and numbers always go into a JSONObject
                }
            });
        });
    }

    void offline_get(JSONObject o) {
        final String url = o.optString("url");
        final String bad = offline_map_logic.url_error(url);
        final JSONObject r = o.optJSONObject("region");
        final double @Nullable [] region = r == null ? null : offline_map_logic.region(r.optDouble("min_lon"), r.optDouble("min_lat"),
                r.optDouble("max_lon"), r.optDouble("max_lat"), r.optInt("min_zoom", -1), r.optInt("max_zoom", -1));
        if (bad != null || region == null) {
            send_job("error", bad != null ? bad : "bad_area");
            return;
        }
        Log.d(TAG, "offline map: download asked for, zoom " + (int) region[4] + " to " + (int) region[5]);
        final String why = offline_map.start_why(maps_dir, url, region); // decided at the slot (R10-J1)
        if (offline_map.BUSY.equals(why))
            send_job("error", "already_running");
        else if (offline_map.NO_THREAD.equals(why))
            send_job("error", "cannot_start");
    }

    void send_job(String phase, String error) {
        try {
            send_job(new JSONObject().put("phase", phase).put("error", error));
        } catch (JSONException e) {
            // plain strings always go into a JSONObject
        }
    }

    void send_job(JSONObject job) {
        try {
            send(new JSONObject().put("k", "offline_job").put("job", job).toString());
        } catch (JSONException e) {
            // an object always goes into a JSONObject
        }
    }

    void offline_delete(long id) {
        if (id <= 0)
            return;
        final File dir = maps_dir;
        main_work.run(maps_live, "map_delete", () -> offline_tiles.delete(dir, id), false, (ok) -> runOnUiThread(() -> send_maps(null)));
    }

    /** The map files' IO jobs alive (list, delete), at most main_work.LIVE_MAX. */
    static final java.util.concurrent.atomic.AtomicInteger maps_live = new java.util.concurrent.atomic.AtomicInteger(0);
    void send_answer(@Nullable Object id, JSONObject a) {
        try {
            send(a.put("k", "answer").put("id", id == null ? JSONObject.NULL : id).toString());
        } catch (JSONException e) {
            // an answer always goes into a JSONObject
        }
    }

    /** The share calls' jobs alive, at most main_work.LIVE_MAX. */
    static final java.util.concurrent.atomic.AtomicInteger share_live = new java.util.concurrent.atomic.AtomicInteger(0);
}
