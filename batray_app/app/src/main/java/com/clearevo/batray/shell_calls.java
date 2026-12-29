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

    static JSONObject setup(Context c) throws JSONException {
        boolean near = true;
        for (final String p : permissions())
            if (!p.endsWith("POST_NOTIFICATIONS"))
                near &= has(c, p);
        final BluetoothManager bm = c.getSystemService(BluetoothManager.class);
        final BluetoothAdapter a = bm == null ? null : bm.getAdapter();
        final PowerManager pm = c.getSystemService(PowerManager.class);
        final LocationManager lm = c.getSystemService(LocationManager.class);
        return new JSONObject().put("near", near).put("notify", c.getSystemService(NotificationManager.class).areNotificationsEnabled())
                .put("bluetooth", a != null && a.isEnabled()).put("battery", pm.isIgnoringBatteryOptimizations(c.getPackageName()))
                .put("location", Build.VERSION.SDK_INT >= 31 || Build.VERSION.SDK_INT < 28 || lm == null || lm.isLocationEnabled())
                .put("old", Build.VERSION.SDK_INT < 31).put("can_reset", Build.VERSION.SDK_INT < 33)
                // Android stops an app nobody opened for months (12+) or takes its permissions (11), however long it watches
                .put("unused_ok", Build.VERSION.SDK_INT < 30 || c.getPackageManager().isAutoRevokeWhitelisted())
                // behind a screen lock an app is started after a restart only once somebody unlocks the phone
                .put("locked", c.getSystemService(KeyguardManager.class).isDeviceSecure());
    }

    static JSONObject state(Context c) throws JSONException {
        final JSONObject cfg = store.load(c.getFilesDir());
        final JSONArray packs = store.packs(cfg), out = new JSONArray();
        final watcher w = watch_service.running.get();
        final long now = watcher.now();
        for (int i = 0; i < packs.length(); i++) {
            final JSONObject p = packs.getJSONObject(i);
            final JSONObject o = new JSONObject().put("id", p.getInt("id")).put("name", p.getString("name")).put("phase", "stopped");
            final bms_link l = w == null ? null : w.links.get(p.getInt("id"));
            if (w != null && l != null)
                live(o, l.shown.get(), now, w.active.get(l.id));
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
        final JSONArray off = cfg.optJSONArray("off");
        return new JSONObject().put("version", trace_shell.version(c)).put("watch", cfg.optBoolean("watch")).put("running", w != null).put("packs", out).put("share", sh)
                .put("off", off == null ? new JSONArray() : off).put("bt_reset", cfg.optBoolean("bt_reset", true)).put("setup", setup(c)).put("auto_start", cfg.optBoolean("auto_start", true)).put("auto_connect", cfg.optBoolean("auto_connect", true))
                .put("log", new JSONObject().put("on", cfg.optBoolean("debug")).put("sent_at", w == null ? 0 : w.upload.sent_wall).put("why", w == null ? "" : w.upload.why)).put("days", day_log.days(c.getFilesDir()).size());
    }

    private static void live(JSONObject o, bms_link.view v, long now, @Nullable String active) throws JSONException {
        o.put("phase", v.phase).put("attempt", v.attempt).put("next_s", v.next_at == link_logic.NONE ? (v.phase.equals("waiting") ? JSONObject.NULL : 0) : Math.max(0, (v.next_at - now + 999) / 1000))
                .put("why", v.why).put("drops", v.drops).put("fails", v.fails);
        if (v.reading != null)
            o.put("reading", new JSONObject(v.reading)).put("age_s", (now - v.reading_at) / 1000);
        if (v.reading != null)
            o.put("faults", now - v.reading_at > alert_logic.FRESH_S * 1000L ? "" : alert_logic.faults(new JSONObject(v.reading).optLong("errors") & ~alert_logic.NOT_FAULTS));
        if (v.info != null)
            o.put("info", new JSONObject(v.info));
        if (active != null)
            o.put("alerts", new JSONArray(active));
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
                c = (s) -> store.remove_pack(s, a.getInt("id"));
                break;
            case "rename":
                c = (s) -> store.rename_pack(s, a.getInt("id"), a.getString("name"));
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
            case "off":
                c = (s) -> s.put("off", a.getJSONArray("list"));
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
