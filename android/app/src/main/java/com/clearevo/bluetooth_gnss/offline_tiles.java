package com.clearevo.bluetooth_gnss;

import android.webkit.WebResourceResponse;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.NativeParser;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

// Offline maps (batray_merge phase 7): the saved PMTiles files, served to the page as
// https://appassets.androidplatform.net/offline/<id>/<z>/<x>/<y> by the web screen's asset loader (WebView's
// worker threads). One engine reader and one file channel per open file; positional reads, so requests in parallel
// share them. A tile the file lacks answers 204 (MapLibre draws nothing there).
public final class offline_tiles {
    private offline_tiles() {
    }

    static final String TAG = "btgnss_offline";

    static final class open_file {
        final long h;
        final FileChannel ch;
        final RandomAccessFile raf;
        final JSONObject info;
        final int compression;

        open_file(long h, RandomAccessFile raf, JSONObject info) {
            this.h = h;
            this.raf = raf;
            this.ch = raf.getChannel();
            this.info = info;
            this.compression = info.optInt("tile_compression");
        }
    }

    // Guards `open` only: held for a file's open or close, never while a tile is read. Order: open_lock, then the
    // engine's reader mutex (inside NativeParser.pm_ropen / pm_rclose); nothing takes them the other way.
    private static final Object open_lock = new Object();
    private static final Map<String, open_file> open = new HashMap<>(); // keyed by the file's path: a map is its folder and id

    public static File dir(File files_dir) {
        return new File(files_dir, "maps");
    }

    /** The ids of the saved maps (finished files only). */
    public static long[] ids(File dir) {
        final File[] f = dir.listFiles();
        if (f == null)
            return new long[0];
        final ArrayList<Long> l = new ArrayList<>();
        for (File x : f) {
            final long id = offline_map_logic.id_of(x.getName());
            if (id > 0 && x.isFile())
                l.add(id);
        }
        final long[] out = new long[l.size()];
        for (int i = 0; i < out.length; i++)
            out[i] = l.get(i);
        java.util.Arrays.sort(out);
        return out;
    }

    static @Nullable open_file get(File dir, long id) {
        synchronized (open_lock) {
            final String key = new File(dir, offline_map_logic.file_name(id)).getPath();
            final open_file have = open.get(key);
            if (have != null && have.ch.isOpen())
                return have;
            if (have != null) { // its channel was closed (an interrupted reader closes a FileChannel): open it again (R11S-2)
                open.remove(key);
                NativeParser.pm_rclose(have.h);
                try {
                    have.raf.close();
                } catch (IOException ignored) {
                    // it is being replaced
                }
            }
            final File f = new File(dir, offline_map_logic.file_name(id));
            if (!f.isFile())
                return null;
            RandomAccessFile raf = null;
            long h = 0; // the engine reader once pm_ropen opened it: closed again on any failure after (R11-J3)
            try {
                raf = new RandomAccessFile(f, "r");
                final byte[] first = read(raf.getChannel(), 0, (int) Math.min(f.length(), offline_map.FIRST_READ));
                final JSONObject info = new JSONObject(NativeParser.pm_ropen(first));
                if (info.has("error")) {
                    // one line per file, then a count: an unchanged file is asked about at every list (R6-J1)
                    Log.repeat(TAG, "unreadable " + id, "offline map " + id + ": not readable: " + info.optString("error"));
                    raf.close();
                    return null;
                }
                h = info.getLong("h");
                info.put("attribution", attribution_of(raf.getChannel(), info)); // the data's own credit (R10-W1)
                final open_file o = new open_file(info.getLong("h"), raf, info);
                Log.repeat_reset("unreadable " + id); // a later refusal of this id is told again (R7-J2)
                open.put(key, o);
                return o;
            } catch (IOException | JSONException | RuntimeException | StackOverflowError e) {
                Log.repeat(TAG, "unreadable " + id, "offline map " + id + ": not readable: " + e.getClass().getSimpleName());
                if (h != 0)
                    NativeParser.pm_rclose(h);
                if (raf != null) {
                    try {
                        raf.close();
                    } catch (IOException ignored) {
                        // nothing more to release
                    }
                }
                return null;
            }
        }
    }

    /** Metadata larger than this is not read for its attribution. */
    static final int META_MAX = 1 << 20;

    /** The metadata's "attribution" as plain text (tags dropped, one line, at most 200 characters), "" when none. */
    static String attribution_of(FileChannel ch, JSONObject info) {
        try {
            final JSONArray m = info.optJSONArray("meta");
            if (m == null || m.length() != 2)
                return "";
            final long off = m.getLong(0), len = m.getLong(1);
            if (off < 0 || len <= 0 || len > META_MAX)
                return "";
            byte[] b = read(ch, off, (int) len);
            if (info.optInt("internal_compression") == 2)
                b = gunzip(b);
            final String a = new JSONObject(new String(b, java.nio.charset.StandardCharsets.UTF_8)).optString("attribution", "");
            return offline_map_logic.plain_text(a, 200);
        } catch (Throwable e) {
            // no credit is read: the page names the map "Offline map". Throwable: Android's org.json recurses without a
            // depth limit, and a deeply nested metadata (the server's bytes) is a StackOverflowError (R11-J3)
            return "";
        }
    }

    // an interrupted caller would close the shared channel for every reader (and itself for good): the flag is
    // lifted for the read and set again after it (R12-1)
    static byte[] read(FileChannel ch, long pos, int len) throws IOException {
        final boolean was = Thread.interrupted();
        try {
            final ByteBuffer b = ByteBuffer.allocate(len);
            while (b.hasRemaining()) {
                if (ch.read(b, pos + b.position()) < 0)
                    throw new IOException("the file ends early");
            }
            return b.array();
        } finally {
            if (was)
                Thread.currentThread().interrupt();
        }
    }

    /** Saved files the reader refuses (damaged, or written by an engine a later one refuses): listed apart, each with
     *  a Delete on the page, and not counted among the ten (R5-J2). */
    public static JSONArray unreadable(File dir) {
        final JSONArray a = new JSONArray();
        for (long id : ids(dir)) {
            if (get(dir, id) != null)
                continue;
            try {
                a.put(new JSONObject().put("id", id).put("bytes", new File(dir, offline_map_logic.file_name(id)).length()));
            } catch (JSONException e) {
                // numbers always go into a JSONObject
            }
        }
        return a;
    }

    /** The saved maps the reader can open (the ten places count these). */
    public static int readable_count(File dir) {
        int n = 0;
        for (long id : ids(dir))
            if (get(dir, id) != null)
                n++;
        return n;
    }

    /** Removes what a download that died left (a temp file of ranges, a part file). Only while no download runs. */
    public static void sweep(File dir) {
        final File[] f = dir.listFiles();
        if (f == null)
            return;
        int n = 0;
        for (File x : f) {
            final String name = x.getName();
            if ((name.startsWith("tmp_") && name.endsWith(".ranges") || name.endsWith(".pmtiles.part")) && x.delete())
                n++;
        }
        if (n > 0)
            Log.d(TAG, "offline map: " + n + " files of an unfinished download removed");
    }

    /** The page's list: [{id, bytes, tile_type, min_zoom, max_zoom, bounds}], newest first. */
    public static JSONArray list(File dir) {
        final JSONArray a = new JSONArray(); // no sweep here: only a download, holding the job slot, sweeps (R4-J1)
        final long[] ids = ids(dir);
        for (int i = ids.length - 1; i >= 0; i--) {
            final open_file o = get(dir, ids[i]);
            if (o == null)
                continue;
            try {
                a.put(new JSONObject().put("id", ids[i]).put("bytes", new File(dir, offline_map_logic.file_name(ids[i])).length())
                        .put("tile_type", o.info.optInt("tile_type")).put("min_zoom", o.info.optInt("min_zoom"))
                        .put("max_zoom", o.info.optInt("max_zoom")).put("bounds", o.info.optJSONArray("bounds"))
                        .put("attribution", o.info.optString("attribution", "")));
            } catch (JSONException e) {
                // numbers always go into a JSONObject
            }
        }
        return a;
    }

    public static boolean delete(File dir, long id) {
        final boolean ok;
        synchronized (open_lock) { // the file goes inside the lock: a tile request cannot open it again between (R3-T2)
            final open_file o = open.remove(new File(dir, offline_map_logic.file_name(id)).getPath());
            if (o != null) {
                NativeParser.pm_rclose(o.h);
                try {
                    o.raf.close(); // a read in flight fails and answers 404
                } catch (IOException ignored) {
                    // the file goes anyway
                }
            }
            ok = new File(dir, offline_map_logic.file_name(id)).delete();
        }
        Log.repeat_reset("unreadable " + id); // a new file with this id gets its own line (R7-J2)
        Log.d(TAG, "offline map " + id + (ok ? ": deleted" : ": could not be deleted"));
        return ok;
    }

    /** One tile for the asset loader; path is the part after "/offline/". Never null: a null answer makes the asset
     *  loader pass the request on, and WebView would load it from the network with its z/x/y, a position (R10S-1). */
    public static WebResourceResponse serve(File dir, String path) {
        final WebResourceResponse r = serve_tile(dir, path);
        return r != null ? r : not_found();
    }

    /** The answer for anything on the page's own host that nothing serves. */
    public static WebResourceResponse not_found() {
        final Map<String, String> head = new HashMap<>();
        head.put("Cache-Control", "no-cache");
        return new WebResourceResponse("application/octet-stream", null, 404, "Not Found", head, new ByteArrayInputStream(new byte[0]));
    }

    static @Nullable WebResourceResponse serve_tile(File dir, String path) {
        final long[] p = offline_map_logic.tile_path(path);
        if (p == null)
            return null;
        final open_file o = get(dir, p[0]);
        if (o == null)
            return null;
        final String mime = offline_map_logic.mime_of(o.info.optInt("tile_type"));
        if (mime == null)
            return null;
        final Map<String, String> head = new HashMap<>();
        head.put("Access-Control-Allow-Origin", "*");
        head.put("Cache-Control", "no-cache");
        try {
            for (int s = 0; s < offline_map_logic.STEPS_MAX; s++) {
                final long[] st = NativeParser.pm_rstep(o.h, (int) p[1], (int) p[2], (int) p[3]);
                if (st == null || st.length != 3 || st[0] == 0)
                    return new WebResourceResponse(mime, null, 204, "No Content", head, new ByteArrayInputStream(new byte[0]));
                if (st[1] < 0 || st[2] < 0 || st[2] > (st[0] == 2 ? offline_map_logic.DIR_BYTES_MAX : offline_map_logic.SERVE_TILE_MAX))
                    return null; // an offset past 2^63 (a damaged file: R3-T3)
                final byte[] b = read(o.ch, st[1], (int) st[2]);
                if (st[0] == 2) {
                    if (NativeParser.pm_rleaf(o.h, st[1], b) != 0)
                        return null;
                    continue;
                }
                return new WebResourceResponse(mime, null, 200, "OK", head, new ByteArrayInputStream(o.compression == 2 ? gunzip(b) : b));
            }
        } catch (IOException | RuntimeException | OutOfMemoryError | StackOverflowError e) {
            return null; // this runs under WebView's request handling: nothing may leave it (R3-T3)
        }
        return null;
    }

    static byte[] gunzip(byte[] b) throws IOException {
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(b))) {
            final ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(b.length * 3, 1 << 20));
            final byte[] buf = new byte[16384];
            for (int k; (k = in.read(buf)) > 0; ) {
                out.write(buf, 0, k);
                if (out.size() > offline_map_logic.SERVE_TILE_MAX)
                    throw new IOException("tile too large");
            }
            return out.toByteArray();
        }
    }
}
