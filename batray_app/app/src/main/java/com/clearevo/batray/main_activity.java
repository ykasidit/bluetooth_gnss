package com.clearevo.batray;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.core.content.FileProvider;
import androidx.webkit.WebViewAssetLoader;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.trace_shell;

import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** The screen: one WebView with the page from the app itself (assets/web); nothing in it comes from the internet. */
public final class main_activity extends Activity {
    static final String ORIGIN = "https://appassets.androidplatform.net", PAGE = ORIGIN + "/assets/web/index.html";
    static final AtomicReference<@Nullable WeakReference<main_activity>> shown = new AtomicReference<>(null);

    private final ExecutorService slow = Executors.newSingleThreadExecutor((r) -> new Thread(r, "slow_calls"));
    private @Nullable WebView web;
    private @Nullable finder find;

    static void close() {
        final WeakReference<main_activity> r = shown.get();
        final main_activity a = r == null ? null : r.get();
        if (a != null)
            a.runOnUiThread(a::finishAndRemoveTask);
    }

    @SuppressLint("SetJavaScriptEnabled") // our own page only: everything else is refused below
    @Override
    protected void onCreate(@Nullable Bundle b) {
        super.onCreate(b);
        shown.set(new WeakReference<>(this));
        find = new finder(getApplicationContext());
        watch_service.start(this, "screen opened");
        final WebView v = new WebView(this);
        web = v;
        v.setBackgroundColor(0xff070f18);
        v.getSettings().setJavaScriptEnabled(true);
        v.getSettings().setAllowFileAccess(false);
        v.getSettings().setAllowContentAccess(false);
        v.addJavascriptInterface(new bridge(), "shell");
        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder().addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
        v.setWebViewClient(new WebViewClient() {
            @Override
            public @Nullable WebResourceResponse shouldInterceptRequest(WebView w, WebResourceRequest r) {
                final WebResourceResponse a = loader.shouldInterceptRequest(r.getUrl());
                return a != null ? a : new WebResourceResponse("text/plain", "utf-8", 404, "Not here", null, null);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest r) {
                return true; // the page goes nowhere
            }

            @Override
            public boolean onRenderProcessGone(WebView w, RenderProcessGoneDetail d) {
                Log.d("screen", "screen: the page's process ended, opened again");
                recreate(); // the watch goes on without the page
                return true;
            }
        });
        v.setOnApplyWindowInsetsListener((x, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                final android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                x.setPadding(i.left, i.top, i.right, i.bottom);
            }
            return in;
        });
        setContentView(v);
        v.loadUrl(PAGE);
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
    }

    @Override
    protected void onDestroy() {
        final WebView v = web;
        web = null;
        if (find != null)
            find.stop();
        slow.shutdown();
        if (v != null)
            v.destroy();
        super.onDestroy();
    }

    /** The page takes the step back when it has one; else the screen goes to the background, the watch goes on. */
    private void back() {
        final WebView v = web;
        if (v == null)
            return;
        v.evaluateJavascript("window.batrayBack ? window.batrayBack() : false", (r) -> {
            if (!"true".equals(r))
                moveTaskToBack(true);
        });
    }

    @SuppressWarnings("deprecation")
    @SuppressLint("GestureBackNavigation") // below Android 13; newer ones use the callback above
    @Override
    public void onBackPressed() {
        back();
    }

    /** The page's one door: call(name, json) -> json, on the WebView's own thread; slow ones answer by batrayAnswer. */
    final class bridge {
        @JavascriptInterface
        public String call(String name, String args) {
            try {
                final JSONObject a = new JSONObject(args);
                final JSONObject r = shell_calls.change(getFilesDir(), name, a);
                if (r == null)
                    return handle(name, a).toString();
                final watcher w = watch_service.running.get();
                if (w != null)
                    w.changed();
                return r.toString();
            } catch (JSONException | RuntimeException e) {
                Log.repeat("screen", "call " + name, "screen: " + name + " failed: " + Log.short_stack(e, 5));
                return "{\"ok\":false}";
            }
        }
    }

    private static JSONObject ok(boolean ok) throws JSONException {
        return new JSONObject().put("ok", ok);
    }

    private JSONObject handle(String name, JSONObject a) throws JSONException {
        switch (name) {
            case "state":
                return shell_calls.state(this).put("crashed", false);
            case "crashed":
                return ok(trace_shell.take_crash());
            case "find":
                return find == null ? ok(false) : find.ask();
            case "find_stop":
                if (find != null)
                    find.stop();
                return ok(true);
            case "watch":
                store.update(getFilesDir(), (s) -> s.put("watch", true));
                runOnUiThread(() -> watch_service.start(this, "the person"));
                return ok(true);
            case "now": {
                final watcher w = watch_service.running.get();
                final bms_link l = w == null ? null : w.links.get(a.getInt("id"));
                if (l != null)
                    bms_link.tell(l, bms_link.CMD_NOW);
                return ok(l != null);
            }
            case "permissions":
                runOnUiThread(() -> ask_permissions());
                return ok(true);
            case "open":
                runOnUiThread(() -> open(a.optString("what")));
                return ok(true);
            case "share_link":
                runOnUiThread(() -> share_link());
                return ok(true);
            case "exit":
                runOnUiThread(() -> app_receiver.exit(getApplicationContext()));
                return ok(true);
            case "history":
                later(a.getInt("n"), () -> day_log.history(getFilesDir(), a.getString("name"), Math.max(1, Math.min(168, a.getInt("hours"))), System.currentTimeMillis()));
                return ok(true);
            case "send":
                later(a.getInt("n"), () -> ok(send(a.optString("what"), a.optInt("days", 1))));
                return ok(true);
            default:
                return ok(false);
        }
    }

    interface work {
        JSONObject run() throws Exception;
    }

    private void later(int n, work w) {
        slow.execute(() -> {
            String r;
            try {
                r = w.run().toString();
            } catch (Exception e) {
                Log.repeat("screen", "slow", "screen: a slow call failed: " + Log.short_stack(e, 5));
                r = "{\"ok\":false}";
            }
            final String js = "window.batrayAnswer(" + n + "," + r.replace("\u2028", " ").replace("\u2029", " ") + ")";
            runOnUiThread(() -> {
                if (web != null)
                    web.evaluateJavascript(js, null);
            });
        });
    }

    private void ask_permissions() {
        final String[] l = shell_calls.permissions().stream().filter((p) -> !shell_calls.has(this, p)).toArray(String[]::new);
        if (l.length > 0)
            requestPermissions(l, 1);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        boolean blocked = false;
        for (int i = 0; i < p.length; i++)
            blocked |= r[i] != 0 && !p[i].endsWith("POST_NOTIFICATIONS") && !shouldShowRequestPermissionRationale(p[i]);
        if (blocked) // refused for good: only Android's own page can change it
            open("app");
        else
            watch_service.start(this, "allowed");
    }

    @SuppressLint("BatteryLife") // a watcher that Android puts to sleep watches nothing: the app's whole purpose
    private void open(String what) {
        final Uri me = Uri.parse("package:" + getPackageName());
        final Intent i;
        switch (what) {
            case "battery":
                i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, me);
                break;
            case "bluetooth":
                i = new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE);
                break;
            case "location":
                i = new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS);
                break;
            case "notify":
                i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
                break;
            case "unused": // the app's own page below 30, and where a maker left this one out
                i = Build.VERSION.SDK_INT >= 30 ? new Intent(Intent.ACTION_AUTO_REVOKE_PERMISSIONS, me) : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, me);
                break;
            case "lock":
                i = new Intent(Settings.ACTION_SECURITY_SETTINGS);
                break;
            case "view": {
                final String link = link();
                if (link == null)
                    return;
                i = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
                break;
            }
            default:
                i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, me);
        }
        try {
            startActivity(i);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.d("screen", "screen: no page for " + what + " (" + e.getClass().getSimpleName() + ")");
        }
    }

    private @Nullable String link() {
        final JSONObject s = store.share(store.load(getFilesDir()));
        return s.optString("room").isEmpty() ? null : relay_logic.link(s.optString("room"), s.optString("key"));
    }

    private void share_link() {
        final String l = link();
        if (l != null)
            startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, l), null));
    }

    /** Zips the log, or the last `days` day files, and offers them to another app. */
    private boolean send(String what, int days) throws IOException {
        final File d = new File(getCacheDir(), "send");
        if (!d.isDirectory() && !d.mkdirs())
            return false;
        final File[] old = d.listFiles();
        for (int i = 0; old != null && i < old.length; i++)
            Files.deleteIfExists(old[i].toPath());
        final List<File> all = day_log.days(getFilesDir());
        final List<File> l = what.equals("log") ? List.of(Log.getTraceLog(this)) : all.subList(Math.max(0, all.size() - days), all.size());
        if (l.isEmpty())
            return false;
        final File z = new File(d, (what.equals("log") ? "batray_log_" : "batray_readings_") + day_log.day(System.currentTimeMillis()) + ".zip");
        try (ZipOutputStream o = new ZipOutputStream(new FileOutputStream(z))) {
            for (final File f : l) {
                o.putNextEntry(new ZipEntry(f.getName()));
                Files.copy(f.toPath(), o);
                o.closeEntry();
            }
        }
        final Uri u = FileProvider.getUriForFile(this, getPackageName() + ".files", z);
        final Intent i = new Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(android.content.ClipData.newRawUri("", u));
        runOnUiThread(() -> startActivity(Intent.createChooser(i, null)));
        return true;
    }
}
