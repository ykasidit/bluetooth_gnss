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
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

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
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;

/** The screen: one WebView with BatRay's page from the app itself (assets/web), at the address it has on the site, so that
 *  its TV picture can go to the relay. Nothing of the page comes from the internet; only /batray/api/ is let through. */
public final class main_activity extends Activity {
    static final String ORIGIN = "https://www.clearevo.com", PAGE = ORIGIN + "/batray/index.html";
    static final AtomicReference<@Nullable WeakReference<main_activity>> shown = new AtomicReference<>(null);

    private final ExecutorService slow = Executors.newFixedThreadPool(2, (r) -> new Thread(r, "slow_calls")); // a week's chart and a tap
    private @Nullable WebView web;
    private @Nullable finder find;
    private @Nullable ValueCallback<Uri[]> file_wanted; // main thread
    private boolean asked;                              // main thread: this screen asked for the watch
    private int restore_call;                           // main thread
    static final int PICK_FILE = 2, PICK_BACKUP = 3;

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
        final WebView v = new WebView(this);
        web = v;
        v.setBackgroundColor(0xff070f18);
        v.getSettings().setJavaScriptEnabled(true);
        v.getSettings().setDomStorageEnabled(true); // how the page looks: the tab, the chart lines, the text size
        v.getSettings().setMediaPlaybackRequiresUserGesture(false); // the TV picture's preview
        v.getSettings().setAllowFileAccess(false);
        v.getSettings().setAllowContentAccess(false);
        v.addJavascriptInterface(new bridge(), "shell");
        final WebViewAssetLoader.AssetsPathHandler files = new WebViewAssetLoader.AssetsPathHandler(this);
        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder().setDomain("www.clearevo.com").addPathHandler("/batray/", (path) -> path.startsWith("api/") ? null : files.handle("web/" + path)).build();
        v.setWebViewClient(new WebViewClient() {
            @Override
            public @Nullable WebResourceResponse shouldInterceptRequest(WebView w, WebResourceRequest r) {
                final WebResourceResponse a = loader.shouldInterceptRequest(r.getUrl());
                return a != null ? a : r.getUrl().toString().startsWith(ORIGIN + "/batray/api/tv") ? null : new WebResourceResponse("text/plain", "utf-8", 404, "Not here", null, null);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest r) {
                if (r.getUrl().toString().equals(PAGE)) // it loads itself anew after its settings were put back
                    return false;
                if (r.hasGesture() && "https".equals(r.getUrl().getScheme())) // a link: in the browser
                    view(r.getUrl());
                return true; // the page itself goes nowhere
            }

            @Override
            public boolean onRenderProcessGone(WebView w, RenderProcessGoneDetail d) {
                Log.d("screen", "screen: the page's process ended, opened again");
                recreate(); // the watch goes on without the page
                return true;
            }
        });
        v.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams p) {
                final ValueCallback<Uri[]> old = file_wanted;
                if (old != null)
                    old.onReceiveValue(null);
                file_wanted = cb;
                return pick(PICK_FILE);
            }
        });
        // Android 15+ draws an app under its own bars; padding on the WebView itself does not move the page (seen on a phone)
        final FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xff0d1f33); // the page's bar goes on behind the clock
        root.addView(v);
        root.setOnApplyWindowInsetsListener((x, in) -> {
            if (Build.VERSION.SDK_INT < 30)
                return in;
            final android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            x.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(root);
        v.loadUrl(PAGE);
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
    }

    /** Also back from Android's own settings, where a permission may just have been given. */
    @Override
    protected void onResume() {
        super.onResume();
        if (!asked || shell_calls.near(this)) // refused once is told once, not at every look
            watch_service.start(this, "screen opened");
        asked = true;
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
                return shell_calls.state(this);
            case "saved":
                return shell_calls.saved(this).put("crashed", trace_shell.take_crash());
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
                final bms_link l = w == null ? null : w.links.get(shell_calls.pack_of(a));
                if (l != null)
                    bms_link.tell(l, bms_link.CMD_NOW);
                return ok(l != null);
            }
            case "cast_look":
                runOnUiThread(() -> tv_cast.look(this, a.optBoolean("on")));
                return ok(true);
            case "cast_play":
                runOnUiThread(() -> tv_cast.play(a.optString("id"), a.optString("url"), a.optString("title"), a.optBoolean("live"), a.optInt("n")));
                return ok(tv_cast.url_ok(a.optString("url")));
            case "cast_end":
                runOnUiThread(() -> tv_cast.end());
                return ok(true);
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
            case "store": // the page's history store: the same calls as in a browser
                later(a.getInt("n"), () -> {
                    if (!history.open(getFilesDir()))
                        return new JSONObject().put("error", "the store does not open");
                    return new JSONObject(String.valueOf(native_bms.store(a.getJSONObject("q").toString())));
                });
                return ok(true);
            case "space": {
                final File[] l = history.dir(getFilesDir()).listFiles();
                long used = 0;
                for (int i = 0; l != null && i < l.length; i++)
                    used += l[i].length();
                return new JSONObject().put("usage", used).put("quota", used + getFilesDir().getUsableSpace());
            }
            case "backup":
                later(a.getInt("n"), () -> {
                    final File f = send_file("batray-history-" + java.time.LocalDate.now(java.time.ZoneOffset.UTC) + ".tar");
                    history.call(history.op("backup").put("file", f.getPath()).put("now", System.currentTimeMillis()));
                    offer(f, "application/x-tar");
                    return ok(true);
                });
                return ok(true);
            case "restore":
                runOnUiThread(() -> {
                    restore_call = a.optInt("n");
                    if (!pick(PICK_BACKUP))
                        answer(restore_call, "{\"ok\":false}");
                });
                return ok(true);
            case "save": // a small file the page made
                later(a.getInt("n"), () -> {
                    final File f = send_file(a.getString("name").replaceAll("[^0-9A-Za-z._-]", "_"));
                    Files.write(f.toPath(), java.util.Base64.getDecoder().decode(a.getString("b64")));
                    offer(f, "application/octet-stream");
                    return ok(true);
                });
                return ok(true);
            case "log_file":
                later(a.getInt("n"), () -> {
                    final File f = send_file("batray-log-" + java.time.LocalDate.now(java.time.ZoneOffset.UTC) + ".txt.gz");
                    try (GZIPOutputStream o = new GZIPOutputStream(new FileOutputStream(f))) {
                        Files.copy(Log.getTraceLog(this).toPath(), o);
                    }
                    offer(f, "application/gzip");
                    return ok(true);
                });
                return ok(true);
            case "log_text":
                later(a.getInt("n"), () -> new JSONObject().put("text", log_tail()));
                return ok(true);
            case "log_send": {
                final watcher w = watch_service.running.get();
                if (w != null)
                    w.upload.now();
                return ok(w != null);
            }
            case "log": // the page's lines go into the one log
                Log.d("page", a.optString("t"));
                return ok(true);
            case "test_alert": {
                final String lang = watch_service.lang(this);
                watch_service.channels(this, lang);
                watch_service.notify_alert(this, "test", core.say("test_title", lang), core.say("test_body", lang), false);
                return ok(getSystemService(android.app.NotificationManager.class).areNotificationsEnabled());
            }
            case "test_ntfy":
                later(a.getInt("n"), () -> {
                    final String lang = watch_service.lang(this), why = ntfy.now(a.getJSONObject("to"), core.say("test_title", lang), core.say("test_body", lang));
                    return ok(why == null).put("why", why == null ? "" : why);
                });
                return ok(true);
            case "tv": { // what the page tells the viewers about its TV picture
                final watcher w = watch_service.running.get();
                final relay.job j = w == null ? null : w.job.get();
                final String v = a.getJSONObject("v").toString(), to = a.optString("to");
                return ok(j != null && j.answers.offer(to.isEmpty() ? relay_logic.kept("tv", v, System.currentTimeMillis()) : relay_logic.answer("tv", v, System.currentTimeMillis(), to)));
            }
            case "copy":
                runOnUiThread(() -> getSystemService(android.content.ClipboardManager.class).setPrimaryClip(android.content.ClipData.newPlainText("BatRay", a.optString("t"))));
                return ok(true);
            case "awake": // while the page draws a TV picture it must stay on the screen
                runOnUiThread(() -> {
                    if (a.optBoolean("on"))
                        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    else
                        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                });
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
            final String t = r;
            runOnUiThread(() -> answer(n, t));
        });
    }

    private void answer(int n, String json) {
        if (web != null)
            web.evaluateJavascript("window.batrayAnswer(" + n + "," + json.replace("\u2028", " ").replace("\u2029", " ") + ")", null);
    }

    /** Android's own file picker; any type: a .tar has no name of its own on every phone. */
    @SuppressWarnings("deprecation") // the plain Activity way
    private boolean pick(int code) {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), code);
            return true;
        } catch (ActivityNotFoundException e) {
            Log.d("screen", "screen: this phone has no file picker");
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    protected void onActivityResult(int code, int result, @Nullable Intent i) {
        super.onActivityResult(code, result, i);
        final Uri u = result == RESULT_OK && i != null ? i.getData() : null;
        if (code == PICK_FILE && file_wanted != null) {
            file_wanted.onReceiveValue(u == null ? null : new Uri[]{u});
            file_wanted = null;
        }
        if (code != PICK_BACKUP)
            return;
        if (u == null) {
            answer(restore_call, "{\"ok\":false,\"none\":true}");
            return;
        }
        later(restore_call, () -> {
            final File f = send_file("restore.tar");
            try (InputStream in = getContentResolver().openInputStream(u)) {
                if (in == null)
                    throw new IOException("the file is not there");
                Files.copy(in, f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                return ok(true).put("r", history.call(history.op("restore").put("file", f.getPath())));
            } finally {
                Files.deleteIfExists(f.toPath());
            }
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
            default:
                i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, me);
        }
        try {
            startActivity(i);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.d("screen", "screen: no page for " + what + " (" + e.getClass().getSimpleName() + ")");
        }
    }

    private void view(Uri u) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, u));
        } catch (ActivityNotFoundException e) {
            Log.d("screen", "screen: no browser on this phone");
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

    /** A file to hand to another app; the ones before it go. */
    private File send_file(String name) throws IOException {
        final File d = new File(getCacheDir(), "send");
        if (!d.isDirectory() && !d.mkdirs())
            throw new IOException("no folder");
        final File[] old = d.listFiles();
        for (int i = 0; old != null && i < old.length; i++)
            Files.deleteIfExists(old[i].toPath());
        return new File(d, name);
    }

    private void offer(File f, String type) {
        final Uri u = FileProvider.getUriForFile(this, getPackageName() + ".files", f);
        final Intent i = new Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(android.content.ClipData.newRawUri("", u));
        runOnUiThread(() -> startActivity(Intent.createChooser(i, null)));
    }

    /** The newest 200 KB of the log, whole lines. */
    private String log_tail() throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(Log.getTraceLog(this), "r")) {
            final long from = Math.max(0, r.length() - 200_000);
            final byte[] b = new byte[(int) (r.length() - from)];
            r.seek(from);
            r.readFully(b);
            final String t = new String(b, java.nio.charset.StandardCharsets.UTF_8);
            return from == 0 ? t : t.substring(t.indexOf('\n') + 1);
        }
    }
}
