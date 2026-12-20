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
        try {
            k = web_logic.command_of(new JSONObject(raw == null ? "" : raw).optString("k"));
        } catch (JSONException e) {
            k = "";
        }
        switch (k) {
            case "ready":
                if (proxy != null)
                    reply = proxy;
                page_ready = true;
                sent_version = -1;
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
        new Thread(() -> {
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
        }, "web_connect").start();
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
}
