package com.clearevo.batray;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.trace_shell;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

// The watch: one loop that keeps what runs in step with what is saved (a link per battery, the share), looks at the
// readings every 5 s for the alerts, keeps the readings, and tells the notification. The only writer of all that; the
// screen reads snapshots, and says "changed" after it saved something.
final class watcher implements relay.source {
    static final String TAG = "watch";
    static final long TICK_MS = 1000, LOOK_MS = 5000, SHOW_MS = 10_000, HEARTBEAT_MS = 15 * 60_000;

    /** What the loop tells the service; both are called on the loop's thread. */
    interface shell {
        void show(String title, String text);

        void alert(String key, String title, String text, boolean urgent);
    }

    final Context ctx;
    final shell sh;
    final File dir;
    final AtomicBoolean stop = new AtomicBoolean();
    final ArrayBlockingQueue<Boolean> kick = new ArrayBlockingQueue<>(1);
    final ConcurrentHashMap<Integer, bms_link> links = new ConcurrentHashMap<>();
    final AtomicReference<relay.@Nullable job> job = new AtomicReference<>(null);
    final ConcurrentHashMap<Integer, String> active = new ConcurrentHashMap<>(); // battery -> its running alerts (JSON list)
    final ArrayBlockingQueue<String[]> rows = new ArrayBlockingQueue<>(400); // {day row, wall ms}
    final ConcurrentHashMap<Integer, Long> row_at = new ConcurrentHashMap<>();
    final newest<relay_logic.phone> phone = new newest<>(new relay_logic.phone(-1, true, 0, "", "", true));
    final long since = SystemClock.elapsedRealtime();
    final Thread thread = new Thread(this::run, "watch");

    // the loop's own
    private final alert_logic.state alerts = new alert_logic.state();
    private final Map<Integer, Long> known_since = new TreeMap<>();
    private long last_look = -LOOK_MS, last_show = -SHOW_MS, last_beat, last_reset;
    private int resets;
    final log_upload upload;
    private JSONObject last_cfg = new JSONObject();
    private boolean enable_owed, seen_off;
    private long owed_at, off_since;
    static final long OFF_MS = 10 * 60_000;
    static final long OWED_MS = 120_000;
    private String last_shown = "";
    private boolean stop_owed;
    private String share_gen = ""; // changes when the person asks for a new link

    watcher(Context ctx, shell sh) {
        this.ctx = ctx;
        this.sh = sh;
        this.dir = ctx.getFilesDir();
        this.upload = new log_upload(dir, Log.getTraceLog(ctx), () -> trace_shell.head(ctx), this);
    }

    static long now() {
        return SystemClock.elapsedRealtime();
    }

    void changed() {
        kick.offer(Boolean.TRUE);
    }

    void end() {
        stop.set(true);
        thread.interrupt();
    }

    void bluetooth_on() {
        for (final bms_link l : links.values())
            bms_link.tell(l, bms_link.CMD_BT_ON);
    }

    private void run() {
        last_beat = last_reset = now();
        enable_owed = store.load(dir).optBoolean("bt_owed"); // we switched it off, and the process ended before it was on again
        owed_at = now();
        boolean read = true;
        upload.start();
        while (!stop.get()) {
            try {
                final JSONObject cfg = read ? store.load_or_null(dir) : null;
                if (cfg != null)
                    sync(cfg);
                final boolean again = stop_owed; // a share that is still ending is looked at again
                tick();
                read = kick.poll(TICK_MS, TimeUnit.MILLISECONDS) != null || again || (read && cfg == null); // not readable: again at the next look
            } catch (InterruptedException e) {
                break;
            } catch (Throwable e) {
                Log.repeat(TAG, "watch " + e.getClass().getSimpleName(), "watch: a look failed\n" + Log.short_stack(e, 6));
                try {
                    Thread.sleep(TICK_MS);
                } catch (InterruptedException x) {
                    break;
                }
            }
        }
        for (final bms_link l : links.values())
            bms_link.stop(l);
        final relay.job j = job.getAndSet(null);
        if (j != null)
            relay.stop(j);
        relay.stop(upload.j);
        flush();
        Log.d(TAG, "watch: ended");
    }

    private void sync(JSONObject cfg) throws JSONException {
        final JSONArray packs = store.packs(cfg);
        final Map<Integer, JSONObject> want = new TreeMap<>();
        for (int i = 0; i < packs.length(); i++)
            want.put(packs.getJSONObject(i).getInt("id"), packs.getJSONObject(i));
        for (final Iterator<bms_link> it = links.values().iterator(); it.hasNext(); ) {
            final bms_link l = it.next();
            final JSONObject w = want.get(l.id);
            if (w != null && w.getString("addr").equals(l.addr) && w.getString("name").equals(l.name))
                continue;
            bms_link.stop(l);
            it.remove();
            alert_logic.forget(alerts, "p" + l.id);
            active.remove(l.id);
            known_since.remove(l.id);
        }
        for (final Map.Entry<Integer, JSONObject> e : want.entrySet()) {
            if (links.containsKey(e.getKey()))
                continue;
            final bms_link l = new bms_link(e.getKey(), e.getValue().getInt("slot"), e.getValue().getString("name"), e.getValue().getString("addr"), new gatt_port(ctx), new link_logic.limits(), SystemClock::elapsedRealtime, this::reading);
            known_since.put(e.getKey(), now());
            links.put(e.getKey(), l);
            bms_link.start(l);
        }
        final boolean auto = cfg.optBoolean("auto_connect", true);
        for (final bms_link l : links.values())
            l.auto = auto;
        final JSONObject s = store.share(cfg);
        final boolean on = s.optBoolean("on");
        final String name = share_name(s);
        final relay.job j = job.get();
        stop_owed = false;
        if (j != null && (!on || !j.name.equals(name) || !s.optString("gen").equals(share_gen))) {
            relay.stop(j);
            if (j.ended.getCount() == 0)
                job.set(null);
            else
                stop_owed = true;
        }
        if (on && job.get() == null)
            job.set(relay.start(dir, name, this));
        if (!stop_owed)
            share_gen = s.optString("gen");
    }

    static String share_name(JSONObject share) {
        final String n = share.optString("name").trim();
        return n.isEmpty() ? "BatRay" : com.clearevo.bluetooth_gnss.share_logic.clean_name(n);
    }

    /** A reading, on its link's thread: a row for the day file every 3 s. */
    private void reading(bms_link l, String json, long wall) {
        final Long at = row_at.get(l.id);
        if (at != null && Math.abs(wall - at) < day_log.ROW_MS)
            return;
        row_at.put(l.id, wall);
        try {
            rows.offer(new String[]{day_log.row(l.name, new JSONObject(json), wall), String.valueOf(wall)});
        } catch (JSONException e) {
            Log.repeat(TAG, "row", "watch: a reading could not be kept");
        }
    }

    private void flush() {
        final List<String[]> l = new ArrayList<>();
        rows.drainTo(l);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size(); i++) {
            b.append(l.get(i)[0]);
            final long t = Long.parseLong(l.get(i)[1]);
            if (i + 1 == l.size() || !day_log.day(Long.parseLong(l.get(i + 1)[1])).equals(day_log.day(t))) {
                day_log.append(dir, b.toString(), t);
                b = new StringBuilder();
            }
        }
    }

    private void tick() throws JSONException {
        final long now = now();
        if (now - last_look >= LOOK_MS) {
            last_look = now;
            look(now);
        }
        if (now - last_show >= SHOW_MS) {
            last_show = now;
            flush();
            show();
        }
        if (now - last_beat >= HEARTBEAT_MS) {
            last_beat = now;
            beat(now);
        }
    }

    private void look(long now) throws JSONException {
        final JSONObject now_cfg = store.load_or_null(dir), cfg = now_cfg == null ? last_cfg : now_cfg;
        last_cfg = cfg;
        upload.on = cfg.optBoolean("debug");
        final List<String> off = new ArrayList<>();
        final JSONArray o = cfg.optJSONArray("off");
        for (int i = 0; o != null && i < o.length(); i++)
            off.add(o.optString(i));
        long newest = since;
        final double hour = LocalTime.now(java.time.ZoneId.systemDefault()).toSecondOfDay() / 3600.0;
        for (final bms_link l : links.values()) {
            final bms_link.view v = l.shown.get();
            final long at = v.reading_at == link_logic.NONE ? known_since.getOrDefault(l.id, since) : v.reading_at;
            newest = Math.max(newest, at);
            final alert_logic.sample s = alert_logic.sample_of(v.reading == null ? null : new JSONObject(v.reading), (now - at) / 1000);
            for (final alert_logic.event e : alert_logic.tick(alerts, "p" + l.id, l.name, s, now / 1000, hour, off)) {
                Log.d("alert", "alert: " + e.rule + (e.over ? " over" : "") + " on " + l.name);
                sh.alert(e.rule + l.id, e.pack, e.text, e.urgent);
            }
            active.put(l.id, alert_logic.active(alerts, "p" + l.id).toString());
        }
        final relay_logic.phone was = phone.get(), is = phone_now(now);
        phone.set(is);
        if (is.pct >= 0) {
            final String t = was.pct < 0 ? null : alert_logic.phone(was.pct, was.charging, is.pct, is.charging);
            if (t != null && !off.contains("phone")) {
                Log.d("alert", "alert: phone " + is.pct + " %, " + (is.charging ? "charging" : "not charging"));
                sh.alert("phone", "BatRay phone", t, !is.charging);
            }
        }
        bluetooth(now, newest, cfg.optBoolean("bt_reset", true));
    }

    private relay_logic.phone phone_now(long now) {
        final Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        final int level = b == null ? -1 : b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b == null ? 0 : b.getIntExtra(BatteryManager.EXTRA_SCALE, 0);
        final PowerManager pm = ctx.getSystemService(PowerManager.class);
        return new relay_logic.phone(level < 0 || scale <= 0 ? -1 : level * 100 / scale, b == null || b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
                (now - since) / 1000, trace_shell.version(ctx), "Android " + Build.VERSION.RELEASE, pm == null || pm.isIgnoringBatteryOptimizations(ctx.getPackageName()));
    }

    /** Bluetooth that answers nobody for 10 min is switched off and on (Android 12 and older; newer ones refuse apps
     *  that). One the person switched off stays off. */
    @SuppressLint("MissingPermission") // refused: told
    @SuppressWarnings("deprecation")
    private void bluetooth(long now, long newest, boolean allowed) {
        if (Build.VERSION.SDK_INT >= 33 || (links.isEmpty() && !enable_owed))
            return;
        final BluetoothManager bm = ctx.getSystemService(BluetoothManager.class);
        final BluetoothAdapter a = bm == null ? null : bm.getAdapter();
        if (a == null)
            return;
        try {
            if (enable_owed && a.getState() == BluetoothAdapter.STATE_OFF) {
                seen_off = true;
                final boolean ok = a.enable(); // asked again at every look until it is on
                Log.repeat(TAG, "bt enable", "watch: Bluetooth on again: " + (ok ? "asked" : "refused"));
                return;
            }
            if (enable_owed) {
                // a slow phone may still go off: the promise ends when it was off and is on, or never went off at all
                if (!a.isEnabled() || (!seen_off && now - owed_at < OWED_MS))
                    return;
                enable_owed = false;
                store.update(dir, (s) -> s.remove("bt_owed"));
                Log.repeat_reset("bt enable");
            }
            off_since = a.isEnabled() ? 0 : off_since == 0 ? now : off_since;
            if (allowed && off_since != 0 && now - off_since > OFF_MS) { // by hand, or Android gave its own Bluetooth up: nobody is here to see it
                off_since = now;
                final boolean ok = a.enable();
                Log.repeat(TAG, "bt off", "watch: Bluetooth was off for " + OFF_MS / 60_000 + " min, switched on: " + (ok ? "asked" : "refused"));
                return;
            }
            if (newest > last_reset)
                resets = 0;
            if (!allowed || !a.isEnabled() || !link_logic.reset_due(now, newest, last_reset, resets))
                return;
            last_reset = now;
            resets++;
            Log.d(TAG, "watch: no reading from any battery for " + (now - newest) / 60_000 + " min, Bluetooth off and on (" + resets + ")");
            if (!store.update(dir, (s) -> s.put("bt_owed", true))) // a promise that cannot be kept is not made
                return;
            enable_owed = true;
            seen_off = false;
            owed_at = now;
            if (!a.disable())
                Log.d(TAG, "watch: Android refused to switch Bluetooth off");
        } catch (SecurityException e) {
            Log.repeat(TAG, "bt reset", "watch: Android did not allow switching Bluetooth off and on");
        }
    }

    static String summary(bms_link l) throws JSONException {
        final bms_link.view v = l.shown.get();
        if (v.reading == null || now() - v.reading_at > alert_logic.FRESH_S * 1000L)
            return l.name + ": no reading";
        final JSONObject r = new JSONObject(v.reading);
        return l.name + ": " + alert_logic.num(r.optDouble("soc"), 0) + " %, " + alert_logic.num(r.optDouble("packV"), 1) + " V, " + alert_logic.num(r.optDouble("current"), 1) + " A";
    }

    private void show() throws JSONException {
        final StringBuilder b = new StringBuilder();
        for (final bms_link l : links.values())
            b.append(b.length() == 0 ? "" : "\n").append(summary(l));
        final relay.job j = job.get();
        final String title = "Watching " + links.size() + (links.size() == 1 ? " battery" : " batteries") + (j == null ? "" : j.shown.get().state.equals("live") ? ", sharing" : j.shown.get().state.equals("retry") ? ", sharing waits for the internet" : ", sharing starts");
        if (last_shown.equals(title + b))
            return;
        last_shown = title + b;
        sh.show(title, b.toString());
    }

    private void beat(long now) throws JSONException {
        final StringBuilder b = new StringBuilder("hb: up " + (now - since) / 60_000 + " min");
        for (final bms_link l : links.values()) {
            final bms_link.view v = l.shown.get();
            b.append(" | ").append(summary(l)).append(", ").append(v.phase).append(", ").append(v.drops).append(" drops and ").append(v.fails).append(" failed tries in the last hour");
        }
        final relay_logic.phone p = phone.get();
        final relay.job j = job.get();
        final Runtime r = Runtime.getRuntime();
        Log.d(TAG, b + " | phone " + p.pct + " %" + (p.charging ? " charging" : "") + " | share " + (j == null ? "off" : j.shown.get().state) + " | memory " + (r.totalMemory() - r.freeMemory()) / 1_000_000 + " MB");
    }

    @Override
    public List<relay_logic.pack> packs() {
        final List<relay_logic.pack> o = new ArrayList<>();
        for (final bms_link l : links.values()) {
            final bms_link.view v = l.shown.get();
            o.add(new relay_logic.pack(l.id, l.slot, l.name, v.phase.equals("reading"), v.reading, v.info, v.settings, Math.max(0, v.reading_wall_ms), v.drops, v.fails));
        }
        return o;
    }

    @Override
    public void log_asked(relay.job j, String nonce, String from) {
        upload.asked(j, nonce, from);
    }

    @Override
    public relay_logic.phone phone() {
        return phone.get();
    }
}
