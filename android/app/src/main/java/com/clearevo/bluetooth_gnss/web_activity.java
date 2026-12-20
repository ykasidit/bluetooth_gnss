package com.clearevo.bluetooth_gnss;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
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

import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.util.HashMap;
import java.util.Set;

// The new screen (batray_merge phase 4, beta): one WebView over the service's Rust view state.
// A thin shell: the page (assets/web) draws everything; this sends it the view state at display
// rate (web_logic.send_due, on the Choreographer) and runs its few commands. The Flutter screen
// stays the app's main screen until the web panels reach it.
public class web_activity extends Activity {
    static final String TAG = "btgnss_web";
    static final String ORIGIN = "https://appassets.androidplatform.net";
    static final String PAGE = ORIGIN + "/assets/web/index.html";

    WebView web; // one at a time; rebuilt when its renderer is gone
    JavaScriptReplyProxy reply;
    boolean fallback_bridge, page_ready, visible;
    long sent_version = -1, sent_ns;
    String sent_link = "";
    String link_now = "idle";
    long link_ns;
    static final long LINK_ASK_NS = 250_000_000L;
    File maps_dir = new File("");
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

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        maps_dir = offline_tiles.dir(getFilesDir());
        offline_map.listen(maps_listener);
        make_web();
    }

    @SuppressLint("SetJavaScriptEnabled")
    void make_web() {
        page_ready = false;
        reply = null;
        sent_version = -1;
        final WebView w = new WebView(this);
        w.getSettings().setJavaScriptEnabled(true);
        w.getSettings().setDomStorageEnabled(true);
        w.getSettings().setAllowFileAccess(false);
        w.getSettings().setAllowContentAccess(false);
        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .addPathHandler("/offline/", path -> offline_tiles.serve(maps_dir, path))
                .build();
        w.setWebViewClient(new WebViewClientCompat() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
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
                Log.d(TAG, "web screen: renderer gone, the page is made again");
                if (same(v, web)) {
                    web = null;
                    if (v.getParent() instanceof android.view.ViewGroup)
                        ((android.view.ViewGroup) v.getParent()).removeView(v);
                    v.destroy();
                    if (visible)
                        make_web(); // else at onStart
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
        setContentView(w);
        w.loadUrl(PAGE);
    }

    @SuppressWarnings("ReferenceEquality") // the ownership re-check is by identity
    static boolean same(WebView a, WebView b) {
        return a == b;
    }

    @Override
    protected void onStart() {
        super.onStart();
        offline_map.listen(maps_listener); // the live screen gets the reports (another may have taken them)
        visible = true;
        sent_version = -1; // the page may have missed states while hidden
        if (web == null)
            make_web(); // its renderer went while hidden
        Choreographer.getInstance().removeFrameCallback(pump);
        Choreographer.getInstance().postFrameCallback(pump);
    }

    @Override
    protected void onStop() {
        visible = false;
        Choreographer.getInstance().removeFrameCallback(pump);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        offline_map.unlisten(maps_listener);
        final WebView w = web;
        web = null;
        if (w != null)
            w.destroy();
        super.onDestroy();
    }

    static bluetooth_gnss_service service() {
        return bluetooth_gnss_service.curInstance;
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
        if (p == null)
            return false;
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

    void on_msg(String raw, JavaScriptReplyProxy proxy) {
        String k;
        JSONObject o;
        try {
            o = new JSONObject(raw == null ? "" : raw);
            k = web_logic.command_of(o.optString("k"));
        } catch (JSONException e) {
            o = new JSONObject();
            k = "";
        }
        switch (k) {
            case "ready":
                if (proxy != null)
                    reply = proxy;
                page_ready = true;
                sent_version = -1;
                send_maps(null);
                break;
            case "offline_get":
                offline_get(o);
                break;
            case "offline_cancel":
                offline_map.cancel();
                break;
            case "offline_delete":
                offline_delete(o.optLong("id", -1));
                break;
            case "connect":
                connect_saved();
                break;
            case "disconnect":
                disconnect();
                break;
            case "classic":
                finish();
                break;
            case "call":
                call(o);
                break;
            default:
                break;
        }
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

    /** As the app's Disconnect (MainActivity "disconnect"). */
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
        final double[] region = r == null ? null : offline_map_logic.region(r.optDouble("min_lon"), r.optDouble("min_lat"),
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
    /** A page's call (bridge.js call()): the share methods here (share_calls, phase 6); every other method is
     *  answered not_implemented until the shell services join (docs/web_pages.md). Answered on the main thread. */
    void call(JSONObject o) {
        final Object id = o.opt("id");
        final String method = o.optString("method", "");
        if (!share_calls.handles(method)) {
            send_answer(id, share_calls.fail("not_implemented"));
            return;
        }
        final File dir = getFilesDir();
        final JSONObject args = o.optJSONObject("args");
        final JSONObject busy = share_calls.fail("busy");
        main_work.run(share_live, method, () -> share_calls.answer(dir, method, args), busy, (a) -> runOnUiThread(() -> send_answer(id, a)));
    }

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
