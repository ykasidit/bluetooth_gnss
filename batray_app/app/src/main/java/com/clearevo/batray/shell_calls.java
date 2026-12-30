package com.clearevo.batray;

import android.Manifest;
import android.app.KeyguardManager;
import android.app.NotificationManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.os.Build;
import android.os.PowerManager;

import com.clearevo.bluetooth_gnss.share_logic;
import com.clearevo.libbluetooth_gnss_service.trace_shell;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** What the page asks that needs no screen of Android's: the state, and the changes of what is saved. */
final class shell_calls {
    private shell_calls() {
    }

    static List<String> permissions() {
        final List<String> l = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            l.add(Manifest.permission.BLUETOOTH_SCAN);
            l.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            l.add(Manifest.permission.ACCESS_FINE_LOCATION); // Android 11 and older search for Bluetooth LE only with it
        }
        if (Build.VERSION.SDK_INT >= 33)
            l.add(Manifest.permission.POST_NOTIFICATIONS);
        return l;
    }

    static boolean has(Context c, String p) {
        return c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    /** "Nearby devices" (location on Android 11 and older): without it there is no Bluetooth. */
    static boolean near(Context c) {
        boolean near = true;
        for (final String p : permissions())
            if (!p.endsWith("POST_NOTIFICATIONS"))
                near &= has(c, p);
        return near;
    }

    /** What the watch needs of the phone: [{id, state: ok | missing | off}]; the page and the viewers name them. */
    static JSONArray setup(Context c, JSONObject cfg) throws JSONException {
        final boolean near = near(c);
        final BluetoothManager bm = c.getSystemService(BluetoothManager.class);
        final BluetoothAdapter a = bm == null ? null : bm.getAdapter();
        final PowerManager pm = c.getSystemService(PowerManager.class);
        final LocationManager lm = c.getSystemService(LocationManager.class);
        final JSONArray l = new JSONArray();
        item(l, "app_near", near);
        item(l, "app_bluetooth", a != null && a.isEnabled());
        if (Build.VERSION.SDK_INT < 31 && Build.VERSION.SDK_INT >= 28)
            item(l, "app_location", lm == null || lm.isLocationEnabled());
        item(l, "app_notify", c.getSystemService(NotificationManager.class).areNotificationsEnabled());
        item(l, "app_battery", pm.isIgnoringBatteryOptimizations(c.getPackageName()));
        // Android stops an app nobody opened for months (12+) or takes its permissions (11), however long it watches
        item(l, "app_unused", Build.VERSION.SDK_INT < 30 || c.getPackageManager().isAutoRevokeWhitelisted());
        // behind a screen lock an app is started after a restart only once somebody unlocks the phone
        item(l, "app_lock", !c.getSystemService(KeyguardManager.class).isDeviceSecure());
        l.put(new JSONObject().put("id", "app_start").put("state", cfg.optBoolean("auto_start", true) ? "ok" : "off"));
        return l;
    }

    private static void item(JSONArray l, String id, boolean ok) throws JSONException {
        l.put(new JSONObject().put("id", id).put("state", ok ? "ok" : "missing"));
    }

    /** Everything the page shows, asked by it twice a second while it is open. */
    static JSONObject state(Context c) throws JSONException {
        final JSONObject cfg = store.load(c.getFilesDir());
        final JSONArray packs = store.packs(cfg), out = new JSONArray(), tv = new JSONArray();
        final watcher w = watch_service.running.get();
        final long now = watcher.now();
        for (int i = 0; i < packs.length(); i++) {
            final JSONObject p = packs.getJSONObject(i);
            final JSONObject o = new JSONObject().put("id", relay_logic.pack_id(p.getInt("id"))).put("name", p.getString("name")).put("key", store.key(p)).put("phase", "stopped").put("off", p.optBoolean("off")).put("live", false);
            final bms_link l = w == null ? null : w.links.get(p.getInt("id"));
            if (l != null)
                live(o, l.shown.get(), now);
            out.put(o);
        }
        final JSONObject s = store.share(cfg);
        final relay.job j = w == null ? null : w.job.get();
        final String room = s.optString("room"), key = s.optString("key");
        final JSONObject sh = new JSONObject().put("on", s.optBoolean("on")).put("name", watcher.share_name(s)).put("link", room.isEmpty() || key.isEmpty() ? JSONObject.NULL : relay_logic.link(room, key))
                .put("proven", s.optBoolean("proven")).put("unproven", s.optString("unproven"));
        if (j != null) {
            final relay.shown v = j.shown.get();
            sh.put("state", v.state).put("viewers", v.viewers).put("why", v.why);
        }
        if (w != null) {
            w.page_seen.set(now);
            for (String m = w.tv_asks.poll(); m != null; m = w.tv_asks.poll())
                tv.put(new JSONObject(m));
        }
        final String cast = tv_cast.shown.get();
        final JSONObject log = new JSONObject().put("on", cfg.optBoolean("debug"));
        if (w != null)
            log.put("sent_at", w.upload.sent_wall).put("why", w.upload.why).put("id", w.upload.last_id).put("bytes", w.upload.log.length());
        return new JSONObject().put("version", trace_shell.version(c)).put("watch", cfg.optBoolean("watch")).put("running", w != null).put("packs", out).put("share", sh).put("tv", tv).put("cast", cast == null ? JSONObject.NULL : new JSONObject(cast)).put("log", log)
                .put("setup", setup(c, cfg)).put("can_reset", Build.VERSION.SDK_INT < 33).put("bt_reset", cfg.optBoolean("bt_reset", true)).put("auto_start", cfg.optBoolean("auto_start", true)).put("auto_connect", cfg.optBoolean("auto_connect", true));
    }

    /** What the page reads once when it opens. */
    static JSONObject saved(Context c) throws JSONException {
        final JSONObject cfg = store.load(c.getFilesDir());
        return new JSONObject().put("version", trace_shell.version(c)).put("alerts", alerts.settings(cfg)).put("cut", cfg.has("cut") ? cfg.get("cut") : JSONObject.NULL).put("lang", watcher.language(cfg))
                .put("android", Build.VERSION.SDK_INT).put("brand", Build.BRAND == null ? "" : Build.BRAND).put("packs_max", store.PACKS_MAX);
    }

    private static void live(JSONObject o, bms_link.view v, long now) throws JSONException {
        o.put("phase", v.phase).put("live", v.live()).put("attempt", v.attempt).put("next_s", v.next_at == link_logic.NONE ? (v.phase.equals("waiting") ? JSONObject.NULL : 0) : Math.max(0, (v.next_at - now + 999) / 1000))
                .put("why", v.why).put("drops", v.drops).put("fails", v.fails);
        if (v.reading != null)
            o.put("reading", new JSONObject(v.reading)).put("at", v.reading_wall_ms).put("age_ms", now - v.reading_at);
        if (v.info != null)
            o.put("info", new JSONObject(v.info));
        if (v.settings != null)
            o.put("settings", new JSONObject(v.settings));
    }

    /** "android-3" -> 3 */
    static int pack_of(JSONObject a) throws JSONException {
        return Integer.parseInt(a.getString("id").substring("android-".length()));
    }

    /** A change of what is saved; null when `name` is not one, else {ok}. */
    static @Nullable JSONObject change(File dir, String name, JSONObject a) throws JSONException {
        final boolean[] ok = {true};
        final store.change c;
        switch (name) {
            case "add":
                c = (s) -> ok[0] = store.add_pack(s, a.getString("name"), a.getString("addr"));
                break;
            case "remove":
                c = (s) -> store.remove_pack(s, pack_of(a));
                break;
            case "rename":
                c = (s) -> store.rename_pack(s, pack_of(a), a.getString("name"));
                break;
            case "share":
                c = (s) -> s.put("share", store.share(s).put("on", a.getBoolean("on")).put("name", share_logic.clean_name(a.optString("name"))));
                break;
            case "debug": // from now on, and a little of what went before
                c = (s) -> {
                    s.put("debug", a.getBoolean("on"));
                    s.remove("log_at");
                };
                break;
            case "share_new": // the old link shows nothing new any more
                c = (s) -> {
                    final JSONObject o = store.share(s);
                    o.remove("room");
                    o.remove("pub");
                    o.remove("key");
                    o.remove("proven");
                    o.remove("unproven");
                    s.put("share", o.put("gen", String.valueOf(System.currentTimeMillis())));
                };
                break;
            case "pack_on": // off: the battery is left alone, so another app can use its one connection
                c = (s) -> {
                    final JSONArray l = store.packs(s);
                    for (int i = 0; i < l.length(); i++)
                        if (l.getJSONObject(i).getInt("id") == pack_of(a))
                            l.getJSONObject(i).put("off", !a.getBoolean("on"));
                };
                break;
            case "alerts": // the page's settings as they are; what is missing or wrong is filled in when they are used
                c = (s) -> s.put("alerts", a.getJSONObject("v"));
                break;
            case "cut":
                c = (s) -> s.put("cut", a.get("v"));
                break;
            case "learned": // what a battery taught the page about the cut-off, for the viewers; null = nothing
                c = (s) -> store.learned(s, pack_of(a), a.optJSONObject("v"));
                break;
            case "lang":
                c = (s) -> s.put("lang", a.getString("v").equals("th") ? "th" : "en");
                break;
            case "bt_reset":
            case "auto_start":
            case "auto_connect":
                c = (s) -> s.put(name, a.getBoolean("on"));
                break;
            default:
                return null;
        }
        final boolean kept = store.update(dir, c);
        return new JSONObject().put("ok", kept && ok[0]);
    }
}
