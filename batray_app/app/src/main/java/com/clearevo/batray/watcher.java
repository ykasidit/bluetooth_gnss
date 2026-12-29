package com.clearevo.batray;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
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
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

// The watch: one loop that keeps what runs in step with what is saved (a link per battery, the share), looks at the
// readings every 5 s for the alerts, keeps the readings, and tells the notification. The only writer of all that; the
// screen reads snapshots, and says "changed" after it saved something.
final class watcher implements relay.source {
    static final String TAG = "watch";
    static final int IMPORT_AGAIN_S = 600;
    static final long TICK_MS = 1000, LOOK_MS = 5000, SHOW_MS = 10_000, HEARTBEAT_MS = 15 * 60_000;

    /** What the loop tells the service; both are called on the loop's thread. */
    interface shell {
        void show(String title, String text);

        void alert(String key, String title, String text, boolean urgent);

        /** The person's language changed. */
        void language(String lang);
    }

    final Context ctx;
    final shell sh;
    final File dir;
    final AtomicBoolean stop = new AtomicBoolean();
    final ArrayBlockingQueue<Boolean> kick = new ArrayBlockingQueue<>(1);
    final ConcurrentHashMap<Integer, bms_link> links = new ConcurrentHashMap<>();
    final AtomicReference<relay.@Nullable job> job = new AtomicReference<>(null);
    final ConcurrentHashMap<Integer, String> rows = new ConcurrentHashMap<>(); // battery -> its newest stored row (JSON)
    final newest<JSONObject> facts = new newest<>(new JSONObject()); // of the phone and the app, for the viewers' status
    final newest<JSONObject> cfg_now = new newest<>(new JSONObject()); // the settings the loop runs on
    final ArrayBlockingQueue<String> tv_asks = new ArrayBlockingQueue<>(16); // viewers' TV requests, for the page while it is open
    final AtomicLong page_seen = new AtomicLong(-PAGE_MS); // when the screen last asked for the state
    static final long PAGE_MS = 5000;
    final long since = SystemClock.elapsedRealtime();
    final Thread thread = new Thread(this::run, "watch");

    // the loop's own
    private final alerts rules = new alerts();
    private final ntfy far = new ntfy();
    private Object phone_was = JSONObject.NULL;
    private JSONObject set = new JSONObject();
    private String lang = "en";
    private long last_tidy = -TIDY_MS, last_run = -RUN_MS;
    private int viewers = -1;
    private long net_gone;
    private boolean net_told, full_told;
    private @Nullable JSONObject prev;
    static final long TIDY_MS = 3600_000, RUN_MS = 60_000, NET_MS = 60_000;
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

    static java.util.function.LongSupplier clock = SystemClock::elapsedRealtime; // a test puts its own

    static long now() {
        return clock.getAsLong();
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
        prev = run_record.take(dir);
        upload.start();
        far.start();
        history.open(dir);
        final Thread old = new Thread(this::take_over, "import");
        old.setDaemon(true);
        old.start();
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
        far.end();
        history.flush();
        run_record.write(dir, true);
        Log.d(TAG, "watch: ended");
    }

    /** The day files of 0.1.x, one a call; what does not go in now (a full phone) is tried again. */
    private void take_over() {
        history.renames(); // what a process that was ended left
        int r = 1;
        while (r != 0 && !stop.get()) {
            r = history.import_csv();
            for (int i = 0; i < IMPORT_AGAIN_S && r < 0 && !stop.get(); i++)
                SystemClock.sleep(1000);
        }
    }

    private void sync(JSONObject cfg) throws JSONException {
        final JSONArray packs = store.packs(cfg);
        final Map<Integer, JSONObject> want = new TreeMap<>();
        for (int i = 0; i < packs.length(); i++)
            if (!packs.getJSONObject(i).optBoolean("off")) // the person left this one for another app
                want.put(packs.getJSONObject(i).getInt("id"), packs.getJSONObject(i));
        for (final Iterator<bms_link> it = links.values().iterator(); it.hasNext(); ) {
            final bms_link l = it.next();
            final JSONObject w = want.get(l.id);
            if (w != null && w.getString("addr").equals(l.addr)) {
                l.name = w.getString("name");
                continue;
            }
            bms_link.stop(l);
            it.remove();
            rules.forget("p" + l.id);
            rows.remove(l.id);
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

    /** A reading, on its link's thread: the store keeps one a battery every 3 s. */
    private void reading(bms_link l, String json, long wall) {
        final String r = history.reading(l.name, json, wall);
        if (!r.isEmpty())
            rows.put(l.id, r);
    }

    private void tick() throws JSONException {
        final long now = now();
        if (now - last_look >= LOOK_MS) {
            last_look = now;
            look(now);
        }
        if (now - last_show >= SHOW_MS) {
            last_show = now;
            final boolean kept = history.flush() || (history.open(dir) && history.flush()); // a store that did not open is tried again
            if (!kept && !full_told && dir.getUsableSpace() < FULL_BYTES) {
                full_told = true;
                tell("days", say("days_full"), say("days_full_body"), true, 5, "floppy_disk");
            }
            full_told &= !kept;
            show();
        }
        if (now - last_tidy >= TIDY_MS) {
            last_tidy = now;
            history.tidy(dir);
        }
        if (now - last_run >= RUN_MS) {
            last_run = now;
            run_record.write(dir, false);
        }
        if (now - last_beat >= HEARTBEAT_MS) {
            last_beat = now;
            beat(now);
        }
    }

    private void look(long now) throws JSONException {
        final JSONObject now_cfg = store.load_or_null(dir), cfg = now_cfg == null ? last_cfg : now_cfg;
        last_cfg = cfg;
        cfg_now.set(cfg);
        upload.on = cfg.optBoolean("debug");
        set = alerts.settings(cfg);
        final String l_now = language(cfg);
        if (!l_now.equals(lang)) {
            lang = l_now;
            sh.language(lang);
            last_shown = "";
        }
        long newest = since;
        final double hour = LocalTime.now(java.time.ZoneId.systemDefault()).toSecondOfDay() / 3600.0;
        for (final bms_link l : links.values()) {
            final bms_link.view v = l.shown.get();
            final long at = v.reading_at == link_logic.NONE ? known_since.getOrDefault(l.id, since) : v.reading_at;
            newest = Math.max(newest, at);
            final JSONArray ev = rules.look(set, "p" + l.id, l.name, alerts.sample(v.reading == null ? null : new JSONObject(v.reading), (now - at) / 1000.0), now, hour, lang);
            for (int i = 0; i < ev.length(); i++) {
                final JSONObject e = ev.getJSONObject(i);
                Log.d("alert", "alert: " + e.optString("rule") + " " + e.optString("event") + " on " + l.name);
                tell(e.optString("rule") + l.id, e.getString("title"), e.getString("body"), e.optInt("priority") >= 4, e.optInt("priority"), e.optString("tag"));
            }
        }
        final JSONObject f = facts_now();
        facts.set(f);
        final JSONObject p = core.object("phone_power", phone_was, core.object("status", f).get("bat"));
        phone_was = p.get("ps");
        if (!p.isNull("ev")) {
            final JSONObject b = f.getJSONObject("batt");
            Log.d("alert", "alert: phone " + p.getString("ev"));
            if (event("phone"))
                tell("phone", say("phone_title"), core.say("phone_" + p.getString("ev"), lang, "pct", Math.round(b.getDouble("level") * 100)), !p.getString("ev").equals("plugged"), p.getString("ev").equals("plugged") ? 2 : 4, "battery");
        }
        share_events(now);
        bluetooth(now, newest, cfg.optBoolean("bt_reset", true));
    }

    static final long FULL_BYTES = 50_000_000;

    static String language(JSONObject cfg) {
        final String l = cfg.optString("lang");
        return l.isEmpty() ? java.util.Locale.getDefault().getLanguage().equals("th") ? "th" : "en" : l.equals("th") ? "th" : "en";
    }

    private String say(String key) {
        return core.say(key, lang);
    }

    private boolean event(String name) {
        final JSONObject e = set.optJSONObject("events");
        return e == null || e.optBoolean(name, true);
    }

    /** To everywhere the person wants it: this phone's notifications, and ntfy. */
    private void tell(String key, String title, String text, boolean urgent, int priority, String tag) {
        final JSONObject ch = set.optJSONObject("channels"), to = set.optJSONObject("ntfy");
        if (ch == null || ch.optBoolean("chrome"))
            sh.alert(key, title, text, urgent);
        if (ch != null && to != null && ch.optBoolean("ntfy"))
            far.send(to, title, text, priority, tag);
    }

    /** Viewers who come and go, and a share that cannot reach the relay for a minute. */
    private void share_events(long now) {
        final relay.job j = job.get();
        final relay.shown v = j == null ? null : j.shown.get();
        if (v == null) {
            viewers = -1;
            net_gone = 0;
            net_told = false;
            return;
        }
        if (v.state.equals("live")) {
            if (viewers >= 0 && v.viewers != viewers && event("viewers"))
                tell("viewers", say(v.viewers > viewers ? "viewer_joined" : "viewer_left"), v.viewers == 1 ? say("viewers_1") : core.say("viewers_n", lang, "n", v.viewers), false, 3, "eyes");
            viewers = v.viewers;
            if (net_told)
                tell("net", say("net_back"), say("net_back_body"), false, 3, "globe_with_meridians");
            net_gone = 0;
            net_told = false;
            return;
        }
        if (net_gone == 0)
            net_gone = now;
        if (!net_told && now - net_gone >= NET_MS && event("net")) {
            net_told = true;
            tell("net", say("net_lost"), say("net_lost_body"), false, 3, "globe_with_meridians");
        }
    }

    private JSONObject facts_now() throws JSONException {
        final Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        final int level = b == null ? -1 : b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b == null ? 0 : b.getIntExtra(BatteryManager.EXTRA_SCALE, 0);
        final Runtime r = Runtime.getRuntime();
        final long used = r.totalMemory() - r.freeMemory(), all = dir.getTotalSpace();
        final JSONObject f = new JSONObject().put("ver", trace_shell.version(ctx)).put("sid", "android").put("visible", now() - page_seen.get() < PAGE_MS).put("wake", true).put("sharing", job.get() != null)
                .put("startedAt", System.currentTimeMillis() - (now() - since)).put("browser", new JSONObject().put("name", "BatRay app").put("version", trace_shell.version(ctx)).put("os", "Android " + Build.VERSION.RELEASE))
                .put("mem", new JSONObject().put("used", used).put("limit", r.maxMemory()).put("pct", used * 100 / Math.max(1, r.maxMemory())))
                .put("usage", all - dir.getUsableSpace()).put("quota", all).put("missing", new JSONArray())
                .put("log", new JSONObject().put("on", upload.on).put("files", 1).put("bytes", upload.log.length())).put("setup", core.object("checklist", shell_calls.setup(ctx, cfg_now.get())));
        if (level >= 0 && scale > 0)
            f.put("batt", new JSONObject().put("level", level / (double) scale).put("charging", b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0));
        if (prev != null)
            f.put("prev", prev);
        final ConnectivityManager cm = ctx.getSystemService(ConnectivityManager.class);
        final NetworkCapabilities n = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
        f.put("net", new JSONObject().put("online", n != null).put("type", n == null ? "" : n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "wifi" : n.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? "cellular" : "other"));
        try {
            final JSONObject h = (JSONObject) history.call(history.op("facts"));
            f.put("hist", new JSONObject().put("backend", "sqlite").put("days", h.optInt("days")).put("rows", h.optInt("rows")).put("pend", h.optInt("pend")).put("fails", Log.repeat_count("flush")));
        } catch (java.io.IOException e) {
            f.put("hist", new JSONObject().put("backend", "none"));
        }
        return f;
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

    static final long SHOWN_MS = 120_000; // an older reading is not told as the battery's state

    static String summary(bms_link l, String lang) throws JSONException {
        final bms_link.view v = l.shown.get();
        if (v.reading == null || now() - v.reading_at > SHOWN_MS)
            return l.name + ": " + core.say("no_reading", lang);
        final JSONObject r = new JSONObject(v.reading);
        return l.name + ": " + num(r.optDouble("soc"), 0) + " %, " + num(r.optDouble("packV"), 1) + " V, " + num(r.optDouble("current"), 1) + " A";
    }

    static String num(double v, int digits) {
        return Double.isNaN(v) ? "-" : String.format(java.util.Locale.US, "%." + digits + "f", v);
    }

    private void show() throws JSONException {
        final StringBuilder b = new StringBuilder();
        for (final bms_link l : links.values())
            b.append(b.length() == 0 ? "" : "\n").append(summary(l, lang));
        final relay.job j = job.get();
        final String st = j == null ? "" : j.shown.get().state;
        final String title = (links.size() == 1 ? say("watching_1") : core.say("watching_n", lang, "n", links.size())) + (j == null ? "" : ", " + say(st.equals("live") ? "sharing" : st.equals("retry") ? "sharing_waits" : "sharing_starts"));
        if (last_shown.equals(title + b))
            return;
        last_shown = title + b;
        sh.show(title, b.toString());
    }

    private void beat(long now) throws JSONException {
        final StringBuilder b = new StringBuilder("hb: up " + (now - since) / 60_000 + " min");
        for (final bms_link l : links.values()) {
            final bms_link.view v = l.shown.get();
            b.append(" | ").append(summary(l, "en")).append(", ").append(v.phase).append(", ").append(v.drops).append(" drops and ").append(v.fails).append(" failed tries in the last hour");
        }
        final JSONObject p = facts.get().optJSONObject("batt");
        final relay.job j = job.get();
        final Runtime r = Runtime.getRuntime();
        Log.d(TAG, b + " | phone " + (p == null ? "-" : Math.round(p.optDouble("level") * 100) + " %" + (p.optBoolean("charging") ? " charging" : "")) + " | share " + (j == null ? "off" : j.shown.get().state) + " | memory " + (r.totalMemory() - r.freeMemory()) / 1_000_000 + " MB");
    }

    @Override
    public List<relay_logic.pack> packs() {
        final List<relay_logic.pack> o = new ArrayList<>();
        for (final bms_link l : links.values()) {
            final bms_link.view v = l.shown.get();
            o.add(new relay_logic.pack(l.id, l.slot, l.name, v.live(), v.reading, v.info, v.settings, Math.max(0, v.reading_wall_ms), v.drops, v.fails, rows.getOrDefault(l.id, "")));
        }
        return o;
    }

    @Override
    public JSONObject facts() {
        return facts.get();
    }

    @Override
    public @Nullable JSONObject cut() {
        return cfg_now.get().optJSONObject("cut");
    }

    @Override
    public void asked(relay.job j, JSONObject m) {
        if (m.optString("type").equals("log-req"))
            upload.asked(j, m.optString("nonce"), m.optString("from"));
        else if (now() - page_seen.get() >= PAGE_MS || !tv_asks.offer(m.toString())) { // the picture is drawn by the page: closed = none
            final JSONObject v = m.optJSONObject("v");
            final String nonce = v == null ? "" : v.optString("nonce");
            j.answers.offer(relay_logic.answer("tv", "{\"on\":false,\"nonce\":" + JSONObject.quote(nonce.length() > 64 ? "" : nonce) + ",\"why\":\"nocodec\"}", System.currentTimeMillis(), m.optString("from")));
        }
    }

    @Override
    public void history_asked(@Nullable JSONObject m) {
        try {
            history.call(m == null ? history.op("ask_stop") : history.op("ask").put("from", m.optString("from")).put("have", m.opt("have")));
        } catch (java.io.IOException | JSONException e) {
            Log.repeat(TAG, "hist ask", "watch: a viewer's request for the history was not taken (" + e.getMessage() + ")");
        }
    }

    @Override
    public @Nullable JSONObject history(long now_ms, int viewers) {
        try {
            final Object r = history.call(history.op("ask_next").put("now", now_ms).put("viewers", viewers));
            return r instanceof JSONObject o ? o : null;
        } catch (java.io.IOException | JSONException e) {
            Log.repeat(TAG, "hist next", "watch: the history a viewer asked for was not read (" + e.getMessage() + ")");
            return null;
        }
    }
}
