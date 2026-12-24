package com.clearevo.bluetooth_gnss;

import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

// What sharing keeps on the phone (batray_merge phase 6), in its own file in the app's private files, never in the
// settings the settings file, a link or a device manager can write: the person's consent (set only by their tick in
// the share warning, used up by the start that follows, as the experimental switches, R12-D), the share name, and the last room with its publisher
// token and key (BatRay's "use the last share link": the same link keeps working for its viewers). Read and written
// whole (Util.write_whole). Nothing of it reaches the trace.
public final class share_store {
    private share_store() {
    }

    public static final String FILE = "share.json";
    /** The warning a consent was given to (2: the path and the receiver's name; 3: Live data). It is for one start only
     *  (owner, 2026-12-24): share_sender.start uses it up. */
    static final int CONSENT_V = 3;

    /** The stored values; a missing or unreadable file is "nothing stored, no consent". */
    public static final class saved {
        public final boolean consent;
        public final String name;
        public final @Nullable String room, pub, key;

        saved(boolean consent, String name, @Nullable String room, @Nullable String pub, @Nullable String key) {
            this.consent = consent;
            this.name = name;
            this.room = room;
            this.pub = pub;
            this.key = key;
        }

        public boolean has_room() {
            return room != null && pub != null && key != null;
        }
    }

    static final saved NONE = new saved(false, share_logic.NAME_DEFAULT, null, null, null);

    /** Pure: the stored text to values; anything not well formed counts as not stored. */
    public static saved parse(@Nullable String text) {
        if (text == null)
            return NONE;
        try {
            final JSONObject o = new JSONObject(text);
            final String room = o.optString("room", ""), pub = o.optString("pub", ""), key = o.optString("key", "");
            final boolean ok = share_logic.valid_id(room) && share_logic.valid_id(pub) && share_logic.valid_id(key);
            return new saved(o.optBoolean("consent", false) && o.opt("consent") instanceof Boolean && o.optInt("consent_v", 1) == CONSENT_V,
                    share_logic.clean_name(o.optString("name", "")), ok ? room : null, ok ? pub : null, ok ? key : null);
        } catch (JSONException e) {
            return NONE;
        }
    }

    /** Pure: values to the stored text. */
    public static String text_of(saved s) {
        final JSONObject o = new JSONObject();
        try {
            o.put("consent", s.consent).put("consent_v", CONSENT_V).put("name", s.name);
            if (s.has_room())
                o.put("room", s.room).put("pub", s.pub).put("key", s.key);
        } catch (JSONException e) {
            // plain values always go into a JSONObject
        }
        return o.toString();
    }

    public static saved with_consent(saved s, boolean on) {
        return new saved(on, s.name, s.room, s.pub, s.key);
    }

    public static saved with_name(saved s, String name) {
        return new saved(s.consent, share_logic.clean_name(name), s.room, s.pub, s.key);
    }

    public static saved with_room(saved s, @Nullable String room, @Nullable String pub, @Nullable String key) {
        return new saved(s.consent, s.name, room, pub, key);
    }

    // ---- the shell: one small file; the lock keeps a read-modify-write whole (nothing is called under it but the
    // file IO; it takes no other lock) ----
    private static final Object store_lock = new Object();

    public static saved load(File dir) {
        synchronized (store_lock) {
            return parse(read(new File(dir, FILE)));
        }
    }

    /** Apply f to the stored values and write the result; the result, or the old values when the write failed. */
    public static saved update(File dir, java.util.function.UnaryOperator<saved> f) {
        synchronized (store_lock) {
            final File file = new File(dir, FILE);
            final saved old = parse(read(file));
            final saved now = f.apply(old);
            try {
                Util.write_whole(file, text_of(now));
                return now;
            } catch (Exception e) {
                return old;
            }
        }
    }

    static @Nullable String read(File f) {
        try {
            return f.isFile() && f.length() < 64 * 1024 ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : null;
        } catch (Exception e) {
            return null;
        }
    }
}
