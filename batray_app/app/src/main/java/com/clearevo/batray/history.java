package com.clearevo.batray;

import com.clearevo.libbluetooth_gnss_service.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;

/** The stored readings (Rust, batray_store): a SQLite file a UTC day under files/db, the same tables as the page keeps in a
 *  browser. Every call may read files: never on the main thread. */
public final class history {
    private history() {
    }

    static final long FREE_MIN = 300_000_000L;

    public static File dir(File files) {
        return new File(files, "db");
    }

    /** Again = nothing to do. False: the readings cannot be kept now. */
    public static boolean open(File files) {
        final String why = native_bms.store_open(dir(files).getPath(), (double) System.currentTimeMillis());
        if (why == null)
            return true;
        Log.repeat("days", "store open", "days: the store does not open: " + why);
        return false;
    }

    /** One of the store's calls; the answer, or an IOException with its reason. */
    public static Object call(JSONObject q) throws IOException {
        return answer(native_bms.store(q.toString()), q.optString("op"));
    }

    private static Object answer(@org.jspecify.annotations.Nullable String s, String op) throws IOException {
        try {
            final JSONObject r = new JSONObject(String.valueOf(s));
            if (r.has("ok"))
                return r.get("ok");
            throw new IOException(op + ": " + r.optString("error"));
        } catch (JSONException e) {
            throw new IOException(op, e);
        }
    }

    public static JSONObject op(String name) {
        try {
            return new JSONObject().put("op", name);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A reading (the decoder's JSON as it is): its stored row as JSON, or "" when none is due. */
    public static String reading(String name, String json, long wall_ms) {
        try {
            final Object r = answer(native_bms.store("{\"op\":\"reading\",\"name\":" + JSONObject.quote(name) + ",\"d\":" + json + ",\"t\":" + wall_ms + "}"), "reading");
            Log.repeat_reset("row");
            return r instanceof JSONObject ? r.toString() : "";
        } catch (IOException e) {
            Log.repeat("days", "row", "days: a reading was not kept (" + e.getMessage() + ")");
            return "";
        }
    }

    /** A battery has another name: its readings go with it, those of now at once, the stored days in renames(). */
    static void rename(File files, String from, String to) {
        try {
            if (!from.equals(to) && open(files))
                call(op("rename").put("from", from).put("to", to));
        } catch (IOException | JSONException e) {
            Log.repeat("days", "rename", "days: a battery's new name was not noted (" + e.getMessage() + ")");
        }
    }

    /** The stored days take the new names; may take a while. */
    static void renames() {
        try {
            final int n = ((JSONObject) call(op("renames"))).optInt("days");
            if (n > 0)
                Log.d("days", "days: a battery's new name is in " + n + " days");
        } catch (IOException e) {
            Log.repeat("days", "renames", "days: the new name is not in every day yet (" + e.getMessage() + ")");
        }
    }

    /** What waits goes into the files. False when it could not. */
    public static boolean flush() {
        try {
            final JSONObject r = (JSONObject) call(op("flush"));
            Log.repeat_reset("flush");
            if (r.optJSONArray("renewed") != null && r.getJSONArray("renewed").length() > 0)
                Log.d("days", "days: damaged, started over: " + r.getJSONArray("renewed"));
            if (r.optJSONArray("freed") != null && r.getJSONArray("freed").length() > 0)
                Log.d("days", "days: the storage is full, deleted: " + r.getJSONArray("freed"));
            return true;
        } catch (IOException | JSONException e) {
            Log.repeat("days", "flush", "days: not written (" + e.getMessage() + ")");
            return false;
        }
    }

    /** Makes room when the phone is nearly full; the newest two weeks stay. */
    public static void tidy(File files) {
        final long all = files.getTotalSpace(), free = files.getUsableSpace();
        try {
            final JSONObject r = (JSONObject) call(op("tidy").put("usage", all - free).put("quota", all).put("headroom", FREE_MIN));
            if (r.getJSONArray("gone").length() > 0)
                Log.d("days", "days: deleted to make room: " + r.getJSONArray("gone"));
        } catch (IOException | JSONException e) {
            Log.repeat("days", "tidy", "days: no room made (" + e.getMessage() + ")");
        }
    }

    /** The CSV files of 0.1.x into the store, a day a call: 1 = one went in, 0 = none is left, -1 = not now. */
    static int import_csv() {
        try {
            final Object r = call(op("import_csv"));
            if (!(r instanceof JSONObject o))
                return 0;
            Log.d("days", "days: " + o.optString("day") + " taken over from the older version, " + o.optInt("rows") + " rows");
            return 1;
        } catch (IOException e) {
            Log.repeat("days", "import", "days: an older file was not taken over (" + e.getMessage() + ")");
            return -1;
        }
    }
}
