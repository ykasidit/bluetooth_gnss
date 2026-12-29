package com.clearevo.batray;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// What goes to the relay and when, pure: the messages BatRay's viewer page reads (clearevo_online_tools public/batray:
// app.js sendSnapshots, status-logic.js statusSnapshot, share-logic.js dataPublishDue).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
public final class relay_logic {
    private relay_logic() {
    }

    static final long HELLO_MS = 10_000, STATUS_MS = 60_000, DATA_MS = 1000, DATA_IDLE_MS = 3000, DATA_FRESH_MS = 8000;

    /** One battery as the sender sees it. */
    public static final class pack {
        final int id, slot;
        final String name;
        final boolean on;
        final @Nullable String reading, info, settings;
        final long at_ms; // wall clock of the reading, 0 = none
        final int drops, fails;

        pack(int id, int slot, String name, boolean on, @Nullable String reading, @Nullable String info, @Nullable String settings, long at_ms, int drops, int fails) {
            this.id = id;
            this.slot = slot;
            this.name = name;
            this.on = on;
            this.reading = reading;
            this.info = info;
            this.settings = settings;
            this.at_ms = at_ms;
            this.drops = drops;
            this.fails = fails;
        }
    }

    public static final class phone {
        final int pct; // -1 = unknown
        final boolean charging;
        final long up_s;
        final String version, android;
        final boolean unrestricted; // battery optimisation is off for the app

        phone(int pct, boolean charging, long up_s, String version, String android, boolean unrestricted) {
            this.pct = pct;
            this.charging = charging;
            this.up_s = up_s;
            this.version = version;
            this.android = android;
            this.unrestricted = unrestricted;
        }
    }

    /** A message to seal: the envelope's kind, pack and value, and the slot the relay keeps it in. */
    public static final class out {
        final String kind, id, name, value, slot;
        final String to; // one viewer, "" = all

        out(String kind, String id, String name, String value, String slot) {
            this(kind, id, name, value, slot, "");
        }

        out(String kind, String id, String name, String value, String slot, String to) {
            this.to = to;
            this.kind = kind;
            this.id = id;
            this.name = name;
            this.value = value;
            this.slot = slot;
        }
    }

    /** What this socket has sent; new for every socket. */
    public static final class sent {
        long hello = -1, status = -1;
        String status_key = "";
        final Map<String, String> last = new HashMap<>();
        final Map<Integer, Long> data_at = new HashMap<>(), data_of = new HashMap<>();
    }

    static String pack_id(int id) {
        return "android-" + id;
    }

    /** All that is due now (now = monotonic ms, wall = the clock). */
    public static List<out> due(sent s, List<pack> packs, phone ph, String name, int viewers, long now, long wall) throws JSONException {
        final List<out> o = new ArrayList<>();
        final StringBuilder key = new StringBuilder(packs.size() + "|" + ph.charging + "|" + ph.pct / 10);
        final JSONArray list = new JSONArray(), ps = new JSONArray();
        for (final pack p : packs) {
            key.append('|').append(p.name).append(p.on);
            list.put(new JSONObject().put("id", pack_id(p.id)).put("name", p.name).put("demo", false).put("connected", p.on));
            ps.put(status_pack(p));
        }
        final boolean changed = !key.toString().equals(s.status_key);
        s.status_key = key.toString();
        if (s.hello < 0 || changed || now - s.hello >= HELLO_MS) {
            s.hello = now;
            o.add(new out("hello", "*", "*", new JSONObject().put("channel", name).put("version", ph.version).put("cut", JSONObject.NULL).toString(), "hello"));
            o.add(new out("packs", "*", "*", list.toString(), "packs"));
        }
        if (s.status < 0 || changed || now - s.status >= STATUS_MS) {
            o.add(new out("status", "*", "*", status(ph, ps, s.status < 0 ? "online" : "tick", wall).toString(), "status"));
            s.status = now;
        }
        for (final pack p : packs) {
            if (!p.on)
                continue; // the page takes anything fresh of a battery as "it is there": the list above says it is not
            once(o, s, "info", p, p.info);
            once(o, s, "settings", p, p.settings);
            final Long at = s.data_at.get(p.id), of = s.data_of.get(p.id);
            // the relay counts a kept message's age from its arrival: an old reading sent on a new socket would look new
            if (p.reading == null || wall - p.at_ms > DATA_FRESH_MS || (of != null && of == p.at_ms) || (at != null && now - at < (viewers > 0 ? DATA_MS : DATA_IDLE_MS)))
                continue;
            s.data_at.put(p.id, now);
            s.data_of.put(p.id, p.at_ms);
            // t is when it was read: a viewer never takes an old reading for a new one
            o.add(new out("data", pack_id(p.id), p.name, p.reading, "data" + p.slot));
        }
        return o;
    }

    private static void once(List<out> o, sent s, String kind, pack p, @Nullable String v) {
        if (v == null || v.equals(s.last.get(kind + p.id)))
            return;
        s.last.put(kind + p.id, v);
        o.add(new out(kind, pack_id(p.id), p.name, v, kind + p.slot));
    }

    private static JSONObject status_pack(pack p) throws JSONException {
        final JSONObject r = p.reading == null ? new JSONObject() : new JSONObject(p.reading);
        return new JSONObject().put("name", p.name).put("conn", p.on).put("at", p.at_ms == 0 ? JSONObject.NULL : p.at_ms)
                .put("soc", or_null(r, "soc")).put("v", cents(r, "packV")).put("a", cents(r, "current")).put("drops", p.drops).put("fails", p.fails);
    }

    /** As the page rounds them. */
    private static Object cents(JSONObject r, String k) {
        final double v = r.optDouble(k);
        return Double.isNaN(v) ? JSONObject.NULL : Math.floor(v * 100 + 0.5) / 100;
    }

    /** {nonce, from} when a viewer asks for this phone's log, else null. */
    static String @Nullable [] log_asked(String text) {
        if (!text.contains("log-req"))
            return null;
        try {
            final JSONObject o = new JSONObject(text);
            final String n = o.optString("nonce"), f = o.optString("from");
            return o.optString("type").equals("log-req") && n.matches("[0-9A-Za-z]{1,32}") && f.matches("[0-9A-Za-z_-]{1,40}") ? new String[]{n, f} : null;
        } catch (JSONException e) {
            return null;
        }
    }

    private static Object or_null(JSONObject r, String k) {
        final double v = r.optDouble(k);
        return Double.isNaN(v) ? JSONObject.NULL : Math.round(v * 1000) / 1000.0;
    }

    static JSONObject status(phone ph, JSONArray packs, String why, long wall) throws JSONException {
        return new JSONObject().put("why", why).put("t", wall).put("up", ph.up_s).put("ver", ph.version).put("sid", "android").put("vis", true)
                .put("bat", ph.pct < 0 ? JSONObject.NULL : new JSONObject().put("pct", ph.pct).put("chg", ph.charging))
                .put("mem", JSONObject.NULL).put("sto", new JSONObject().put("used", JSONObject.NULL).put("quota", JSONObject.NULL))
                .put("hist", JSONObject.NULL).put("log", JSONObject.NULL).put("br", "BatRay Android app").put("os", ph.android)
                .put("miss", new JSONArray()).put("wake", true).put("sharing", true).put("tone", "").put("net", new JSONObject().put("on", true).put("type", ""))
                .put("packs", packs).put("prev", JSONObject.NULL)
                .put("setup", new JSONObject().put("ready", ph.unrestricted ? 1 : 0).put("total", 1).put("missing", new JSONArray()).put("todo", ph.unrestricted ? new JSONArray() : new JSONArray().put("battery")).put("off", new JSONArray()));
    }

    /** The relay itself says that it does not know this room. Anything else, a 403 of something in front of it too, keeps
     *  the room: nobody is at this phone to send people a new link. */
    static boolean room_gone(int status, String body) {
        return status == 404 && body.contains("no such room");
    }

    static String link(String room, String key) {
        return "https://www.clearevo.com/batray/?view=" + room + "#k=" + key;
    }
}
