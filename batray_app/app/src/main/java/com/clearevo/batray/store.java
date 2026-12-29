package com.clearevo.batray;

import com.clearevo.libbluetooth_gnss_service.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

// What the app keeps, in one JSON file: the batteries, the share (its token and key are secrets: never in a log, left out
// of backups), the alert settings, and whether it should be watching. Written whole or not at all.
// {watch, packs: [{id, name, addr}], share: {on, name, room, pub, key}, off: [rule], sound, ntfy, bt_reset}
public final class store {
    private store() {
    }

    static final String FILE = "batray.json";
    public static final int PACKS_MAX = 8;
    private static final Object store_lock = new Object(); // around the file only; takes no other lock but Log's

    public interface change {
        void on(JSONObject s) throws JSONException;
    }

    public static JSONObject load(File dir) {
        synchronized (store_lock) {
            return read(dir);
        }
    }

    private static JSONObject read(File dir) {
        final File f = new File(dir, FILE);
        try {
            if (f.isFile())
                return new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            Log.repeat("store", "store read", "store: the settings are not readable (" + e.getClass().getSimpleName() + ")");
        }
        return new JSONObject();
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

    /** Adds a battery under the lowest free number; false when it is there already or there are too many. */
    public static boolean add_pack(JSONObject s, String name, String addr) throws JSONException {
        final JSONArray a = packs(s);
        if (a.length() >= PACKS_MAX || !addr.matches("([0-9A-F]{2}:){5}[0-9A-F]{2}"))
            return false;
        int id = 0;
        boolean free = false;
        while (!free) {
            free = true;
            for (int i = 0; i < a.length(); i++) {
                if (a.getJSONObject(i).getString("addr").equals(addr))
                    return false;
                if (a.getJSONObject(i).getInt("id") == id) {
                    id++;
                    free = false;
                    break;
                }
            }
        }
        final String n = name.trim();
        a.put(new JSONObject().put("id", id).put("name", n.isEmpty() ? "Battery " + (id + 1) : n.substring(0, Math.min(n.length(), 32))).put("addr", addr));
        s.put("packs", a);
        return true;
    }

    public static void remove_pack(JSONObject s, int id) throws JSONException {
        final JSONArray a = packs(s), b = new JSONArray();
        for (int i = 0; i < a.length(); i++)
            if (a.getJSONObject(i).getInt("id") != id)
                b.put(a.getJSONObject(i));
        s.put("packs", b);
    }
}
