package com.clearevo.bluetooth_gnss;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.NativeParser;
import com.clearevo.libbluetooth_gnss_service.track_import;

import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The map file the web screen shows (map_file_open / close_map_file): one at a time, an MBTiles file through
 * Android's SQLite (read only, behind the `db` seam) or a PMTiles file through the engine's reader, served by
 * MainActivity's asset loader at /mapfile/<gen>/<z>/<x>/<y> (204 for a tile the file lacks, 404 for another gen
 * or a failure). Tile requests come on WebView's threads: the open file is one AtomicReference swap; a read that
 * meets a close fails quietly. Never logs the file's name or a tile's address.
 */
final class map_file {
    static final String TAG = "btgnss_mapfile";

    /** An MBTiles file's queries (map_db_sqlite on Android, a fake in the JVM tests). */
    interface db extends Closeable {
        @Nullable String meta(String name);

        /** EXPLAIN QUERY PLAN's detail lines for the tile lookup; throws when the tiles table is not there. */
        List<String> plan();

        @Nullable byte[] tile(int z, long x, long row);

        @Nullable byte[] any_tile();

        /** {min, max} zoom of the tiles, or null. */
        int @Nullable [] zooms();

        @Override
        void close();
    }

    /** What the shell opened, owned by the open file once it is taken. */
    static final class open_file {
        final long gen;
        final String kind, format;
        final @Nullable db mb;
        final long pm; // the engine reader's handle, 0 for MBTiles
        final @Nullable FileChannel ch;
        final int pm_compression;
        final @Nullable Closeable source; // the picked file's descriptor

        open_file(long gen, String kind, String format, @Nullable db mb, long pm, @Nullable FileChannel ch, int pm_compression,
                  @Nullable Closeable source) {
            this.gen = gen;
            this.kind = kind;
            this.format = format;
            this.mb = mb;
            this.pm = pm;
            this.ch = ch;
            this.pm_compression = pm_compression;
            this.source = source;
        }
    }

    static final AtomicReference<@Nullable open_file> current = new AtomicReference<>(null);
    static final AtomicLong gens = new AtomicLong(0);

    private map_file() {
    }

    static HashMap<String, Object> refused(String why) {
        final HashMap<String, Object> m = new HashMap<>();
        m.put("refused", why);
        Log.d(TAG, "map file: refused (" + why + ")");
        return m;
    }

    static void quiet_close(@Nullable Closeable c) {
        if (c == null)
            return;
        try {
            c.close();
        } catch (IOException | RuntimeException e) {
            // already closed
        }
    }

    static void release(@Nullable open_file o) {
        if (o == null)
            return;
        if (o.mb != null)
            o.mb.close();
        if (o.pm != 0)
            NativeParser.pm_rclose(o.pm);
        quiet_close(o.ch);
        quiet_close(o.source);
    }

    /** The next file's number: a close or another open voids the old one's tiles and any open still on its way. */
    static long next_gen() {
        return gens.incrementAndGet();
    }

    static void close() {
        next_gen();
        release(current.getAndSet(null));
    }

    /** The screen (its shell_host) whose page asked for the shown file, or an open on its way (main thread). */
    static final AtomicReference<@Nullable Object> owner = new AtomicReference<>(null);

    /** A screen that goes closes the file only if its own page opened it: a finished screen's onDestroy can come
     *  after the newer screen opened its file (singleTop: a second instance from Recents or a launcher). */
    static boolean close_owned(Object who) {
        if (!owner.compareAndSet(who, null))
            return false;
        close();
        return true;
    }

    /** Takes `o` as the shown file unless a newer open or a close came meanwhile (then it is released). */
    static boolean take(open_file o) {
        if (o.gen != gens.get()) {
            release(o);
            return false;
        }
        release(current.getAndSet(o));
        if (o.gen != gens.get()) { // a close between the test and the swap
            release(current.getAndSet(null));
            return false;
        }
        return true;
    }

    static HashMap<String, Object> answer(open_file o, int min_zoom, int max_zoom, String attribution) {
        final HashMap<String, Object> m = new HashMap<>();
        m.put("url", map_file_logic.url(o.gen));
        m.put("kind", o.kind);
        m.put("format", o.format);
        m.put("min_zoom", min_zoom);
        m.put("max_zoom", max_zoom);
        m.put("attribution", attribution);
        Log.d(TAG, "map file: " + o.kind + " " + o.format + " opened (zoom " + min_zoom + "-" + max_zoom + ")");
        return m;
    }

    /** An MBTiles file: the checks, then the shown file. `mb` is closed on any refusal. */
    static HashMap<String, Object> open_mbtiles(long gen, db mb, @Nullable Closeable source) {
        try {
            String fmt = map_file_logic.mb_format(mb.meta("format"));
            if (fmt.equals(map_file_logic.VECTOR) || fmt.equals(map_file_logic.UNSUPPORTED)) {
                mb.close();
                quiet_close(source);
                return refused(fmt);
            }
            final String why;
            try {
                why = map_file_logic.plan_refusal(mb.plan());
            } catch (RuntimeException e) {
                mb.close();
                quiet_close(source);
                return refused(map_file_logic.UNSUPPORTED); // no tiles table or view, or not its columns
            }
            if (why != null) {
                mb.close();
                quiet_close(source);
                return refused(why);
            }
            if (fmt.isEmpty()) { // the metadata names none: one tile tells (a vector tile is no image)
                final String f = map_file_logic.image_format(mb.any_tile());
                if (f == null) {
                    mb.close();
                    quiet_close(source);
                    return refused(map_file_logic.VECTOR);
                }
                fmt = f;
            }
            int lo = map_file_logic.zoom_of(mb.meta("minzoom")), hi = map_file_logic.zoom_of(mb.meta("maxzoom"));
            if (lo < 0 || hi < 0 || lo > hi) {
                final int[] z = mb.zooms();
                lo = z == null ? 0 : z[0];
                hi = z == null ? 0 : z[1];
            }
            final String attribution = offline_map_logic.plain_text(mb.meta("attribution"), 200);
            final open_file o = new open_file(gen, map_file_logic.MBTILES, fmt, mb, 0, null, 0, source);
            if (!take(o))
                return refused_gone();
            return answer(o, lo, hi, attribution);
        } catch (RuntimeException e) {
            mb.close();
            quiet_close(source);
            return refused(map_file_logic.CORRUPT);
        }
    }

    // no worker to be had (main_work's count): the page may ask again
    static HashMap<String, Object> refused_busy() {
        final HashMap<String, Object> m = new HashMap<>();
        m.put("refused", "busy");
        return m;
    }

    // an open overtaken by a newer open or a close: nothing is shown, the page asked for something else since
    static HashMap<String, Object> refused_gone() {
        final HashMap<String, Object> m = new HashMap<>();
        m.put("refused", "closed");
        return m;
    }

    /** A PMTiles file on `ch`: the engine reader's checks, then the shown file. `ch` is closed on any refusal. */
    static HashMap<String, Object> open_pmtiles(long gen, FileChannel ch, @Nullable Closeable source) {
        long h = 0;
        try {
            final int n = (int) Math.min(ch.size(), offline_map.FIRST_READ);
            final JSONObject info = new JSONObject(NativeParser.pm_ropen(offline_tiles.read(ch, 0, n)));
            h = info.optLong("h", 0);
            final String f = map_file_logic.pm_format(info);
            if (f.startsWith("!")) {
                if (h != 0)
                    NativeParser.pm_rclose(h);
                quiet_close(ch);
                quiet_close(source);
                return refused(f.substring(1));
            }
            final String attribution = offline_tiles.attribution_of(ch, info);
            final open_file o = new open_file(gen, map_file_logic.PMTILES, f, null, h, ch, info.optInt("tile_compression"), source);
            if (!take(o))
                return refused_gone();
            return answer(o, info.optInt("min_zoom"), info.optInt("max_zoom"), attribution);
        } catch (IOException | JSONException | RuntimeException | StackOverflowError e) {
            if (h != 0)
                NativeParser.pm_rclose(h);
            quiet_close(ch);
            quiet_close(source);
            return refused(map_file_logic.CORRUPT);
        }
    }

    /** A picked file as the host opened it: its channel, what closes it, and either a path SQLite can open or the
     *  folder an MBTiles file is copied to first (mbtiles_copy). */
    static final class source {
        final FileChannel ch;
        final String path; // "" with a copy_dir
        final Closeable closer;
        final @Nullable File copy_dir;

        source(FileChannel ch, String path, Closeable closer) {
            this(ch, path, closer, null);
        }

        source(FileChannel ch, String path, Closeable closer, @Nullable File copy_dir) {
            this.ch = ch;
            this.path = path;
            this.closer = closer;
            this.copy_dir = copy_dir;
        }
    }

    /** The app's copy of a picked MBTiles file goes: the file cannot be opened any more, or the person chose another
     *  base map (nothing on screen would tell of the room it takes). Not when a newer open came. */
    static void forget_copy(shell_host h, long gen) {
        final File d = h.map_copy_dir();
        if (d != null && gen == gens.get())
            mbtiles_copy.prune(d, null);
    }

    /** map_file_open on a worker: the file by its first bytes, then its checks. `gen` from next_gen() at the call. */
    static HashMap<String, Object> open(shell_host h, long gen, String uri) {
        return open(h, gen, uri, shell_logic.WRITE_FREE_MIN);
    }

    /** free_min: the room a copy of an MBTiles file leaves free (shell_logic.free_floor). */
    static HashMap<String, Object> open(shell_host h, long gen, String uri, long free_min) {
        final source src;
        try {
            src = h.map_source(uri);
        } catch (Exception e) {
            forget_copy(h, gen);
            return refused(NOT_OPENED);
        }
        if (src == null) {
            forget_copy(h, gen);
            return refused(NOT_OPENED);
        }
        final String kind;
        try {
            final long size = src.ch.size();
            kind = map_file_logic.kind_of(offline_tiles.read(src.ch, 0, (int) Math.min(size, 16)));
        } catch (IOException | RuntimeException e) {
            quiet_close(src.closer);
            return refused(map_file_logic.CORRUPT);
        }
        if (kind == null) {
            quiet_close(src.closer);
            return refused(map_file_logic.NOT_MAP_FILE);
        }
        if (kind.equals(map_file_logic.PMTILES)) {
            if (src.copy_dir != null)
                mbtiles_copy.prune(src.copy_dir, null); // read in place: the last MBTiles copy has had its use
            return open_pmtiles(gen, src.ch, src.closer);
        }
        final HashMap<String, Object> a = open_copy(h, gen, uri, src, free_min);
        if (src.copy_dir != null && a.containsKey("refused") && gen == gens.get())
            mbtiles_copy.prune(src.copy_dir, null); // a refused file's copy is of no use
        return a;
    }

    static HashMap<String, Object> open_copy(shell_host h, long gen, String uri, source src, long free_min) {
        final db mb;
        try {
            mb = h.mbtiles(src.copy_dir == null ? src.path
                    : mbtiles_copy.file(src.copy_dir, uri, src.ch, free_min, () -> gen == gens.get()).getPath());
        } catch (track_import.no_space_exception e) {
            quiet_close(src.closer);
            return refused(NO_SPACE);
        } catch (Exception e) {
            quiet_close(src.closer);
            return gen == gens.get() ? refused(map_file_logic.CORRUPT) : refused_gone();
        }
        return open_mbtiles(gen, mb, src.closer);
    }

    /** The picked file could not be opened (gone, permission lost): the page asks the person to choose it again. */
    static final String NOT_OPENED = "notOpened";

    /** No room for the app's copy of an MBTiles file. */
    static final String NO_SPACE = "noSpace";

    static final byte[] NONE = new byte[0];

    /**
     * One tile for "<gen>/<z>/<x>/<y>" (after "/mapfile/"): its bytes, NONE when the file lacks it (204), null when
     * there is nothing to serve (another gen, a bad path, a failure: 404). Runs on WebView's threads.
     */
    static byte @Nullable [] tile(@Nullable String path) {
        final long[] p = offline_map_logic.tile_path(path);
        final open_file o = current.get();
        if (p == null || o == null || p[0] != o.gen)
            return null;
        final int z = (int) p[1];
        try {
            if (o.mb != null) {
                final byte[] b = o.mb.tile(z, p[2], map_file_logic.tms_row(z, p[3]));
                return b == null ? NONE : b.length > map_file_logic.TILE_MAX ? null : b;
            }
            final FileChannel ch = o.ch;
            if (ch == null)
                return null;
            for (int s = 0; s < offline_map_logic.STEPS_MAX; s++) {
                final long[] st = NativeParser.pm_rstep(o.pm, z, (int) p[2], (int) p[3]);
                if (st == null || st.length != 3 || st[0] == 0)
                    return NONE;
                if (st[1] < 0 || st[2] < 0 || st[2] > (st[0] == 2 ? offline_map_logic.DIR_BYTES_MAX : offline_map_logic.SERVE_TILE_MAX))
                    return null;
                final byte[] b = offline_tiles.read(ch, st[1], (int) st[2]);
                if (st[0] == 2) {
                    if (NativeParser.pm_rleaf(o.pm, st[1], b) != 0)
                        return null;
                    continue;
                }
                return o.pm_compression == 2 ? offline_tiles.gunzip(b) : b;
            }
            return null;
        } catch (IOException | RuntimeException | OutOfMemoryError | StackOverflowError e) {
            return null; // a read that met a close, a damaged file: never out of WebView's request handling
        }
    }

    /** The served tile's type, or null when no file is shown. */
    static @Nullable String mime() {
        final open_file o = current.get();
        return o == null ? null : map_file_logic.mime_of_format(o.format);
    }
}
