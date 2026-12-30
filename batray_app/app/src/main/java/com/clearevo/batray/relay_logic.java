package com.clearevo.batray;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// What goes to the relay, pure: the messages BatRay's viewer page reads. When each is due is the core's (share.rs due).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
public final class relay_logic {
    private relay_logic() {
    }

    /** One battery as the sender sees it. */
    public static final class pack {
        final int id, slot;
        final String name, key; // key = its readings' name in the store and in the viewers' copies
        final boolean on;
        final @Nullable String reading, info, settings;
        final long at_ms; // wall clock of the reading, 0 = none
        final int drops, fails;
        final String row; // the newest stored row, "" = none

        pack(int id, int slot, String name, boolean on, @Nullable String reading, @Nullable String info, @Nullable String settings, long at_ms, int drops, int fails, String row) {
            this(id, slot, name, name, on, reading, info, settings, at_ms, drops, fails, row);
        }

        pack(int id, int slot, String name, String key, boolean on, @Nullable String reading, @Nullable String info, @Nullable String settings, long at_ms, int drops, int fails, String row) {
            this.id = id;
            this.slot = slot;
            this.name = name;
            this.key = key;
            this.on = on;
            this.reading = reading;
            this.info = info;
            this.settings = settings;
            this.at_ms = at_ms;
            this.drops = drops;
            this.fails = fails;
            this.row = row;
        }
    }

    /** A message to seal: its envelope, and the slot the relay keeps it in, or the one viewer it is for. */
    public static final class out {
        final String kind, text, slot, to;

        out(String kind, String text, String slot, String to) {
            this.kind = kind;
            this.text = text;
            this.slot = slot;
            this.to = to;
        }
    }

    /** What this socket has sent; new for every socket. */
    public static final class sent {
        private Object state = JSONObject.NULL;
        private final Map<Integer, String> rows = new HashMap<>();
    }

    static String pack_id(int id) {
        return "android-" + id;
    }

    /** A message as the viewers read it (share.rs message); v is JSON text, row the stored row or "". */
    private static String envelope(String kind, @Nullable pack p, String v, long t, String row) {
        try {
            final JSONObject m = core.object("message", kind, p == null ? null : new JSONObject().put("id", pack_id(p.id)).put("name", p.name).put("key", p.key), null, t);
            m.put("v", new JSONTokener(v).nextValue());
            if (!row.isEmpty())
                m.put("r", new JSONObject(row));
            return m.toString();
        } catch (JSONException e) {
            throw new IllegalStateException(kind, e);
        }
    }

    private static String slot(String kind, @Nullable pack p) {
        return (String) core.ask("slot", kind, p == null ? null : p.slot);
    }

    /** About no single battery, kept by the relay for whoever comes. */
    static out kept(String kind, String v, long t) {
        return new out(kind, envelope(kind, null, v, t, ""), slot(kind, null), "");
    }

    /** For one viewer. */
    static out answer(String kind, String v, long t, String to) {
        return new out(kind, envelope(kind, null, v, t, ""), "", to);
    }

    /** All that is due now. now = monotonic ms, wall = the clock, facts = what the status says (batray_core status.rs), cut =
     *  the person's inverter cut-off or null. */
    public static List<out> due(sent s, List<pack> packs, JSONObject facts, String name, @Nullable JSONObject cut, int viewers, long now, long wall) throws JSONException {
        final JSONArray ps = new JSONArray(), ls = new JSONArray();
        for (final pack p : packs) {
            ls.put(status_pack(p));
            ps.put(new JSONObject().put("id", pack_id(p.id)).put("on", p.on).put("at", p.at_ms).put("info", mark(p.info)).put("settings", mark(p.settings)).put("row", row_id(p.row)));
        }
        final Object hello_cut = cut == null ? JSONObject.NULL : cut;
        final JSONObject status = core.object("status", new JSONObject(facts.toString()).put("now", wall).put("packs", ls).put("why", JSONObject.NULL.equals(s.state) ? "online" : "tick"));
        final JSONArray names = new JSONArray();
        for (final pack p : packs)
            names.put(p.name);
        final JSONObject r = core.object("due", s.state, new JSONObject().put("now", now).put("wall", wall).put("viewers", viewers).put("head", new JSONArray().put(name).put(hello_cut).put(names)).put("status", status).put("packs", ps));
        s.state = r.get("st");
        final List<out> o = new ArrayList<>();
        final JSONArray send = r.getJSONArray("send");
        for (int i = 0; i < send.length(); i++) {
            final String k = send.getJSONObject(i).getString("k"), id = send.getJSONObject(i).optString("id");
            switch (k) {
                case "hello":
                    o.add(kept(k, core.object("hello", name, facts.optString("ver"), hello_cut).toString(), wall));
                    break;
                case "packs":
                    o.add(kept(k, list(packs), wall));
                    break;
                case "status":
                    o.add(kept(k, status.toString(), wall));
                    break;
                default:
                    for (final pack p : packs)
                        if (pack_id(p.id).equals(id))
                            o.add(of_pack(s, k, p, wall));
            }
        }
        return o;
    }

    /** The number of a stored row: they are one count over all batteries, and the viewers need them in order. */
    private static Object row_id(String row) throws JSONException {
        return row.isEmpty() ? JSONObject.NULL : new JSONObject(row).opt("id");
    }

    private static Object mark(@Nullable String t) {
        return t == null ? JSONObject.NULL : t.hashCode();
    }

    private static String list(List<pack> packs) throws JSONException {
        final JSONArray l = new JSONArray();
        for (final pack p : packs)
            l.put(new JSONObject().put("id", pack_id(p.id)).put("name", p.name).put("key", p.key).put("connected", p.on));
        return core.ask("packs", l).toString();
    }

    private static out of_pack(sent s, String k, pack p, long wall) {
        final String v = k.equals("info") ? p.info : k.equals("settings") ? p.settings : p.reading;
        String row = "";
        if (k.equals("data") && !p.row.isEmpty() && !p.row.equals(s.rows.put(p.id, p.row)))
            row = p.row; // the stored row goes once, so a viewer's copy stays complete
        // t is when it was read: a viewer never takes an old reading for a new one
        return new out(k, envelope(k, p, String.valueOf(v), k.equals("data") ? p.at_ms : wall, row), slot(k, p), "");
    }

    private static JSONObject status_pack(pack p) throws JSONException {
        return core.object("status_pack", new JSONObject().put("name", p.name).put("connected", p.on).put("at", p.at_ms).put("d", p.reading == null ? JSONObject.NULL : new JSONObject(p.reading)).put("drops", p.drops).put("fails", p.fails));
    }

    /** A viewer's request {type: log-req | hist-req | req, from, ..}; req = sealed, see open_tv, else null. */
    static @Nullable JSONObject request(String text) {
        if (!text.contains("req\""))
            return null;
        try {
            final JSONObject o = new JSONObject(text);
            return (Boolean) core.ask("request_ok", o) ? o : null;
        } catch (JSONException e) {
            return null;
        }
    }

    /** A TV request comes sealed with the share key: its {act, nonce, ..} goes into "v"; false when it was not. */
    static boolean open_tv(JSONObject m, String key) {
        final String t = native_bms.unseal(key, m.optString("b"));
        try {
            final JSONObject e = t == null ? null : new JSONObject(t), v = e == null || !e.optString("k").equals("tv-req") ? null : e.optJSONObject("v");
            if (v == null)
                return false;
            m.remove("b");
            m.put("type", "tv-req");
            m.put("v", v);
            return true;
        } catch (JSONException e) {
            return false;
        }
    }

    /** The relay itself says that it does not know this room. Anything else, a 403 of something in front of it too, keeps
     *  the room: nobody is at this phone to send people a new link. */
    static boolean room_gone(int status, String body) {
        return (Boolean) core.ask("room_gone", status, body);
    }

    static String link(String room, String key) {
        return (String) core.ask("share_link", "https://www.clearevo.com", room, key);
    }
}
