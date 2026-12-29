package com.clearevo.batray;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.mediarouter.media.MediaRouteSelector;
import androidx.mediarouter.media.MediaRouter;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.google.android.gms.cast.CastMediaControlIntent;
import com.google.android.gms.cast.MediaInfo;
import com.google.android.gms.cast.MediaLoadRequestData;
import com.google.android.gms.cast.MediaMetadata;
import com.google.android.gms.cast.MediaStatus;
import com.google.android.gms.cast.framework.CastContext;
import com.google.android.gms.cast.framework.CastSession;
import com.google.android.gms.cast.framework.SessionManagerListener;
import com.google.android.gms.cast.framework.media.RemoteMediaClient;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

// "Cast to TV" in the app: Google's cast library for Android finds the TVs and hands one the link of the page's TV
// stream; the page shows the list, the progress and the result as it does in Chrome (whose cast library does not run
// inside an app). It is loaded at the first tap. Everything runs on the main thread; the page reads `shown`.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
final class tv_cast {
    static final long LOOK_MS = 90_000; // a search nobody watches any more ends by itself
    private static final long WANT_MS = 90_000; // a TV that answers later than this is not sent the stream any more
    private static final Executor LOADER = (r) -> new Thread(r, "cast_load").start(); // Play services loads its part: not on the main thread

    /** What the page asked to play. */
    private static final class media {
        final String url, title;
        final boolean live;
        final long at = SystemClock.elapsedRealtime();

        media(String url, String title, boolean live) {
            this.url = url;
            this.title = title;
            this.live = live;
        }
    }

    private static @Nullable tv_cast one; // main thread
    static final AtomicReference<@Nullable String> shown = new AtomicReference<>(null);

    private final MediaRouter router;
    private final MediaRouteSelector which = new MediaRouteSelector.Builder().addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)).build();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable look_end = this::unlook;
    private @Nullable CastContext cast;
    private @Nullable media want;
    private @Nullable CastSession on;
    private String why = "", player = "", idle = "";
    private long t_s;
    private int asked; // the page's number of the tap this state is about
    private boolean looking;

    private tv_cast(Context app) {
        router = MediaRouter.getInstance(app);
        CastContext.getSharedInstance(app, LOADER).addOnSuccessListener((c) -> main.post(() -> {
            cast = c;
            c.getSessionManager().addSessionManagerListener(sessions, CastSession.class);
            on = c.getSessionManager().getCurrentCastSession();
            publish();
        })).addOnFailureListener((e) -> main.post(() -> {
            fail("no_library", e.getClass().getSimpleName());
            unlook();
            one = null; // the next tap tries again
        }));
    }

    /** Is a stream's link ours to hand to a TV? Only the relay's, or the test picture. */
    static boolean url_ok(String url) {
        return url.matches("https://www\\.clearevo\\.com/batray/(api/tv/[0-9A-Za-z_-]{1,64}/stream\\.mp4|test-tv\\.[0-9a-f]{8}\\.mp4)");
    }

    static void look(Context c, boolean on) {
        final Context app = c.getApplicationContext();
        try {
            if (on && one == null)
                one = new tv_cast(app);
            final tv_cast t = one;
            if (t != null && on)
                t.look();
            else if (t != null)
                t.unlook();
        } catch (RuntimeException e) { // a phone without Google Play services
            Log.repeat("cast", "cast library", "cast: Google's cast library does not run here (" + e.getClass().getSimpleName() + ")");
            shown.set("{\"list\":[],\"why\":\"no_library\"}");
        }
    }

    static void play(String id, String url, String title, boolean live, int n) {
        final tv_cast t = one;
        if (t != null && url_ok(url))
            t.play(id, new media(url, title, live), n);
    }

    /** The TV goes back to what it did before. */
    static void end() {
        final tv_cast t = one;
        if (t != null && t.cast != null)
            t.cast.getSessionManager().endCurrentSession(true);
    }

    private final MediaRouter.Callback routes = new MediaRouter.Callback() {
        @Override
        public void onRouteAdded(MediaRouter r, MediaRouter.RouteInfo i) {
            publish();
        }

        @Override
        public void onRouteRemoved(MediaRouter r, MediaRouter.RouteInfo i) {
            publish();
        }

        @Override
        public void onRouteChanged(MediaRouter r, MediaRouter.RouteInfo i) {
            publish();
        }
    };

    private void look() {
        main.removeCallbacks(look_end);
        main.postDelayed(look_end, LOOK_MS);
        if (!looking)
            router.addCallback(which, routes, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY | MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN);
        looking = true;
        publish();
    }

    private void unlook() {
        main.removeCallbacks(look_end);
        if (looking)
            router.removeCallback(routes);
        looking = false;
    }

    private void play(String id, media m, int n) {
        asked = n;
        want = m;
        why = "";
        player = "";
        idle = "";
        t_s = 0;
        for (final MediaRouter.RouteInfo r : router.getRoutes()) {
            if (!r.getId().equals(id) || !r.matchesSelector(which))
                continue;
            Log.d("cast", "cast: a TV was chosen");
            final CastSession s = on;
            if (s != null && s.isConnected() && r.isSelected()) {
                load(s);
            } else if (s == null || !s.isConnecting() || !r.isSelected()) {
                if (r.isSelected()) // without a session: chosen anew
                    router.unselect(MediaRouter.UNSELECT_REASON_DISCONNECTED);
                r.select(); // the library begins a session with it
            }
            publish();
            return;
        }
        fail("gone", "");
    }

    private void load(CastSession s) {
        final RemoteMediaClient c = s.getRemoteMediaClient();
        final media m = want;
        if (c == null || m == null)
            return;
        want = null;
        if (SystemClock.elapsedRealtime() - m.at > WANT_MS)
            return;
        final MediaMetadata name = new MediaMetadata(MediaMetadata.MEDIA_TYPE_GENERIC);
        name.putString(MediaMetadata.KEY_TITLE, m.title);
        final MediaInfo i = new MediaInfo.Builder(m.url).setContentUrl(Uri.parse(m.url).toString()).setContentType("video/mp4").setStreamType(m.live ? MediaInfo.STREAM_TYPE_LIVE : MediaInfo.STREAM_TYPE_BUFFERED).setMetadata(name).build();
        c.unregisterCallback(news);
        c.registerCallback(news);
        c.removeProgressListener(clock);
        c.addProgressListener(clock, 1000);
        c.load(new MediaLoadRequestData.Builder().setMediaInfo(i).setAutoplay(true).build()).setResultCallback((r) -> {
            Log.d("cast", "cast: the TV " + (r.getStatus().isSuccess() ? "took the stream" : "refused the stream, code " + r.getStatus().getStatusCode()));
            if (!r.getStatus().isSuccess())
                fail("refused", String.valueOf(r.getStatus().getStatusCode()));
        });
    }

    private final RemoteMediaClient.ProgressListener clock = (at, all) -> {
        t_s = at / 1000;
        publish();
    };

    private final RemoteMediaClient.Callback news = new RemoteMediaClient.Callback() {
        @Override
        public void onStatusUpdated() {
            final CastSession s = on;
            final RemoteMediaClient c = s == null ? null : s.getRemoteMediaClient();
            final MediaStatus m = c == null ? null : c.getMediaStatus();
            final String was = player + idle;
            player = m == null ? "" : player_name(m.getPlayerState());
            idle = m != null && m.getPlayerState() == MediaStatus.PLAYER_STATE_IDLE && m.getIdleReason() == MediaStatus.IDLE_REASON_ERROR ? "ERROR" : "";
            if (!was.equals(player + idle))
                Log.d("cast", "cast: the TV's player: " + (player.isEmpty() ? "nothing" : player) + (idle.isEmpty() ? "" : " " + idle));
            publish();
        }
    };

    /** As the page's cast library names them. */
    static String player_name(int s) {
        switch (s) {
            case MediaStatus.PLAYER_STATE_PLAYING:
                return "PLAYING";
            case MediaStatus.PLAYER_STATE_BUFFERING:
            case MediaStatus.PLAYER_STATE_LOADING:
                return "BUFFERING";
            case MediaStatus.PLAYER_STATE_PAUSED:
                return "PAUSED";
            case MediaStatus.PLAYER_STATE_IDLE:
                return "IDLE";
            default:
                return "";
        }
    }

    private final SessionManagerListener<CastSession> sessions = new SessionManagerListener<>() {
        @Override
        public void onSessionStarting(CastSession s) {
        }

        @Override
        public void onSessionStarted(CastSession s, String id) {
            on = s;
            load(s);
            publish();
        }

        @Override
        public void onSessionStartFailed(CastSession s, int error) {
            on = null;
            fail("connect", String.valueOf(error));
        }

        @Override
        public void onSessionEnding(CastSession s) {
        }

        @Override
        public void onSessionEnded(CastSession s, int error) {
            Log.d("cast", "cast: the TV's session ended, code " + error);
            if (s.equals(on))
                on = null;
            player = "";
            idle = "";
            publish();
        }

        @Override
        public void onSessionResuming(CastSession s, String id) {
        }

        @Override
        public void onSessionResumed(CastSession s, boolean was_suspended) {
            on = s;
            if (want != null)
                load(s);
            publish();
        }

        @Override
        public void onSessionResumeFailed(CastSession s, int error) {
        }

        @Override
        public void onSessionSuspended(CastSession s, int reason) {
        }
    };

    private void fail(String what, String code) {
        Log.d("cast", "cast: " + what + (code.isEmpty() ? "" : ", " + code));
        want = null;
        why = what;
        publish();
    }

    private void publish() {
        try {
            final JSONArray l = new JSONArray();
            for (final MediaRouter.RouteInfo r : router.getRoutes())
                if (r.isEnabled() && !r.isDefault() && r.matchesSelector(which))
                    l.put(new JSONObject().put("id", r.getId()).put("name", r.getName()));
            final CastSession s = on;
            final com.google.android.gms.cast.CastDevice d = s == null ? null : s.getCastDevice();
            shown.set(new JSONObject().put("list", l).put("ready", cast != null).put("why", why).put("dev", d == null ? "" : String.valueOf(d.getFriendlyName())).put("player", player).put("idle", idle).put("t", t_s).put("n", asked).toString());
        } catch (JSONException e) {
            Log.repeat("cast", "cast state", "cast: the state could not be told");
        }
    }
}
