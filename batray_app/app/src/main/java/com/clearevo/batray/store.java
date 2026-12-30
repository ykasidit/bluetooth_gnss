package com.clearevo.batray;

import com.clearevo.libbluetooth_gnss_service.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

// What the app keeps, in one JSON file: the batteries, the share (its token and key are secrets: never in a log, left out
// of backups), the alert settings, and whether it should be watching. Written whole or not at all.
// {watch, next, packs: [{id, slot, name, addr}], share: {on, name, room, pub, key}, off: [rule], sound, ntfy, bt_reset}
public final class store {
    private store() {
    }

    static final String FILE = "batray.json";
    public static final int PACKS_MAX = 7; // three kept messages each and three more: the room keeps 24
    private static final Object store_lock = new Object(); // around the file only; takes no other lock but Log's

    public interface change {
        void on(JSONObject s) throws JSONException;
    }

    /** What is saved; empty when nothing is, or when it cannot be read now (then see read_ok). */
    public static JSONObject load(File dir) {
        final JSONObject s = load_or_null(dir);
        return s == null ? new JSONObject() : s;
    }

    /** null = there is something, and it could not be read: whoever runs on it goes on as before. */
    public static @Nullable JSONObject load_or_null(File dir) {
        synchronized (store_lock) {
            try {
                return read(dir);
            } catch (IOException e) {
                Log.repeat("store", "store read", "store: the settings are not readable (" + e.getClass().getSimpleName() + ")");
                return null;
            }
        }
    }

    /** The person wants the watch; settings that cannot be read now are no "no". */
    public static boolean watching(File dir) {
        final JSONObject s = load_or_null(dir);
        return s == null || s.optBoolean("watch");
    }

    /** After a restart of the phone; on unless switched off. */
    public static boolean auto_start(File dir) {
        final JSONObject s = load_or_null(dir);
        return s == null || s.optBoolean("auto_start", true);
    }

    private static @Nullable JSONObject parse(File f) throws IOException {
        if (!f.isFile())
            return null;
        try {
            return new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (JSONException e) {
            Log.repeat("store", "store damaged " + f.getName(), "store: " + f.getName() + " is damaged");
            return null;
        }
    }

    /** The saved file, else the copy of the one before it. */
    private static JSONObject read(File dir) throws IOException {
        final JSONObject s = parse(new File(dir, FILE));
        if (s != null)
            return s;
        final JSONObject old = parse(new File(dir, FILE + ".old"));
        return old == null ? new JSONObject() : old;
    }

    /** Applies `c`; false when it could not be kept (the storage is full): nothing changed then. */
    public static boolean update(File dir, change c) {
        synchronized (store_lock) {
            final File f = new File(dir, FILE), t = new File(dir, FILE + ".tmp");
            try {
                final JSONObject s = read(dir);
                c.on(s);
                try (FileOutputStream o = new FileOutputStream(t)) {
                    o.write(s.toString().getBytes(StandardCharsets.UTF_8));
                    o.getFD().sync();
                }
                if (parse(f) != null)
                    Files.copy(f.toPath(), new File(dir, FILE + ".old").toPath(), StandardCopyOption.REPLACE_EXISTING);
                Files.move(t.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                return true;
            } catch (IOException | JSONException e) {
                Log.repeat("store", "store write", "store: the settings could not be saved (" + e.getClass().getSimpleName() + ")");
                if (t.isFile() && !t.delete())
                    t.deleteOnExit();
                return false;
            }
        }
    }

    public static JSONArray packs(JSONObject s) {
        final JSONArray a = s.optJSONArray("packs");
        return a == null ? new JSONArray() : a;
    }

    public static JSONObject share(JSONObject s) {
        final JSONObject o = s.optJSONObject("share");
        return o == null ? new JSONObject() : o;
    }

    /** Adds a battery; false when it is there already or there are too many. Its id is never used again (the page keeps
     *  what it knows of a battery under it); its slot, the lowest free one, is. */
    public static boolean add_pack(JSONObject s, String name, String addr) throws JSONException {
        final JSONArray a = packs(s);
        if (a.length() >= PACKS_MAX || !addr.matches("([0-9A-F]{2}:){5}[0-9A-F]{2}"))
            return false;
        int slots = 0, id = s.optInt("next");
        for (int i = 0; i < a.length(); i++) {
            final JSONObject p = a.getJSONObject(i);
            if (p.getString("addr").equals(addr))
                return false;
            slots |= 1 << p.getInt("slot");
            id = Math.max(id, p.getInt("id") + 1);
        }
        final int slot = Integer.numberOfTrailingZeros(~slots);
        a.put(new JSONObject().put("id", id).put("slot", slot).put("name", free_name(s, name, "Battery " + (slot + 1), addr)).put("addr", addr));
        final JSONObject b = a.getJSONObject(a.length() - 1), keys = s.optJSONObject("keys");
        b.put("key", keys == null ? b.getString("name") : keys.optString(addr, b.getString("name")));
        s.put("packs", a).put("next", id + 1);
        return true;
    }

    /** `name` cut to 32 characters, with a number behind it when another battery has it or had it: readings are kept by
     *  first name, and two JK BMS of one model call themselves the same. */
    static String free_name(JSONObject s, String name, String none, String addr) throws JSONException {
        final String c = name.replaceAll("[,\"\\p{Cntrl}]", " ").trim(), n = c.isEmpty() ? none : c;
        final JSONObject names = taken(s);
        for (int k = 1; ; k++) {
            final String end = k == 1 ? "" : " " + k, t = n.substring(0, Math.min(n.length(), 32 - end.length())) + end;
            if (!names.optString(t, addr).equals(addr))
                continue;
            names.put(t, addr);
            return t;
        }
    }

    /** Every name a battery has or had, and whose it is; those on the list are noted too (0.1.x did not note them). */
    private static JSONObject taken(JSONObject s) throws JSONException {
        final JSONObject names = s.has("names") ? s.getJSONObject("names") : new JSONObject();
        s.put("names", names);
        for (int i = 0; i < packs(s).length(); i++) {
            final JSONObject p = packs(s).getJSONObject(i);
            names.put(p.getString("name"), p.getString("addr")).put(key(p), p.getString("addr"));
        }
        return names;
    }

    /** The name a battery's readings are stored under: the first one it had here, whatever the person calls it later. */
    static String key(JSONObject pack) {
        return pack.optString("key", pack.optString("name"));
    }

    public static void rename_pack(JSONObject s, int id, String name) throws JSONException {
        final JSONArray p = packs(s);
        for (int i = 0; i < p.length(); i++) {
            final JSONObject b = p.getJSONObject(i);
            if (b.getInt("id") == id)
                b.put("key", key(b)).put("name", free_name(s, name, b.getString("name"), b.getString("addr")));
        }
        s.put("packs", p);
    }

    /** What battery `id` taught about the cut-off, as the page worked it out (batray_core cutoff.rs told). */
    static void learned(JSONObject s, int id, @Nullable JSONObject v) throws JSONException {
        final JSONObject l = s.has("learned") ? s.getJSONObject("learned") : new JSONObject();
        l.remove(relay_logic.pack_id(id));
        final JSONArray p = packs(s);
        for (int i = 0; v != null && i < p.length(); i++)
            if (p.getJSONObject(i).getInt("id") == id)
                l.put(relay_logic.pack_id(id), v);
        s.put("learned", l);
    }

    /** The cut-off for the viewers: the person's setting and what each battery taught; null = never set. */
    static @Nullable JSONObject cut(JSONObject s) {
        final JSONObject c = s.optJSONObject("cut"), l = s.optJSONObject("learned");
        if (c == null || l == null)
            return c;
        try {
            return new JSONObject(c.toString()).put("learned", l);
        } catch (JSONException e) {
            return c;
        }
    }

    public static void remove_pack(JSONObject s, int id) throws JSONException {
        learned(s, id, null); // its number may be another battery's one day
        taken(s); // its name stays its own
        final JSONArray a = packs(s), b = new JSONArray();
        for (int i = 0; i < a.length(); i++)
            if (a.getJSONObject(i).getInt("id") != id)
                b.put(a.getJSONObject(i));
            else // added again, it goes on where it was
                s.put("keys", (s.has("keys") ? s.getJSONObject("keys") : new JSONObject()).put(a.getJSONObject(i).getString("addr"), key(a.getJSONObject(i))));
        s.put("packs", b);
    }
}
