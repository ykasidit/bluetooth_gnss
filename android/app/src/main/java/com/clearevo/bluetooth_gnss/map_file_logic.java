package com.clearevo.bluetooth_gnss;

import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * A map file the person picked (MBTiles or PMTiles, raster), shown by the web screen through
 * https://appassets.androidplatform.net/mapfile/<gen>/<z>/<x>/<y> (map_file): the decisions, pure. The
 * refusals are lib/map_files.dart's MapFileRefusal names.
 */
public final class map_file_logic {
    private map_file_logic() {
    }

    public static final String NOT_MAP_FILE = "notMapFile";
    public static final String VECTOR = "vector";
    public static final String UNSUPPORTED = "unsupported";
    public static final String NO_INDEX = "noIndex";
    public static final String CORRUPT = "corrupt";

    public static final String MBTILES = "mbtiles";
    public static final String PMTILES = "pmtiles";

    public static final String URL_BASE = "https://appassets.androidplatform.net/mapfile/";

    /** A tile larger than this is not served (as map_files.dart tileBytesMax). */
    public static final int TILE_MAX = 8 * 1024 * 1024;

    static final byte[] SQLITE = "SQLite format 3\u0000".getBytes(StandardCharsets.US_ASCII);
    static final byte[] PM = "PMTiles".getBytes(StandardCharsets.US_ASCII);

    static boolean starts(byte[] b, byte[] p) {
        if (b.length < p.length)
            return false;
        for (int i = 0; i < p.length; i++)
            if (b[i] != p[i])
                return false;
        return true;
    }

    /** "mbtiles", "pmtiles" or null, by the file's first bytes. */
    public static @Nullable String kind_of(byte[] head) {
        if (starts(head, SQLITE))
            return MBTILES;
        if (starts(head, PM) && head.length > 7)
            return PMTILES;
        return null;
    }

    /** The tile format an MBTiles metadata names: png / jpg / webp, "" when it names none (the tiles tell), or a refusal. */
    public static String mb_format(@Nullable String fmt) {
        final String f = fmt == null ? "" : fmt.trim().toLowerCase(Locale.ROOT);
        switch (f) {
            case "":
                return "";
            case "png":
                return "png";
            case "jpg":
            case "jpeg":
                return "jpg";
            case "webp":
                return "webp";
            case "pbf":
            case "mvt":
                return VECTOR;
            default:
                return UNSUPPORTED;
        }
    }

    /** The image a tile's bytes are: png / jpg / webp, or null (vector or other data). */
    public static @Nullable String image_format(@Nullable byte[] b) {
        if (b == null)
            return null;
        if (b.length > 8 && (b[0] & 0xff) == 0x89 && b[1] == 0x50 && b[2] == 0x4e && b[3] == 0x47)
            return "png";
        if (b.length > 3 && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8)
            return "jpg";
        if (b.length > 12 && b[8] == 0x57 && b[9] == 0x45 && b[10] == 0x42 && b[11] == 0x50)
            return "webp";
        return null;
    }

    public static String mime_of_format(String f) {
        switch (f) {
            case "png":
                return "image/png";
            case "jpg":
                return "image/jpeg";
            default:
                return "image/webp";
        }
    }

    /**
     * SQLite's own plan for a tile lookup (EXPLAIN QUERY PLAN's detail lines): null when every table is searched
     * by an index, NO_INDEX when one is scanned whole (each tile would read the whole file), UNSUPPORTED for no plan.
     */
    public static @Nullable String plan_refusal(List<String> details) {
        if (details.isEmpty())
            return UNSUPPORTED;
        for (String d : details) {
            final String s = d.trim().toUpperCase(Locale.ROOT);
            if (s.startsWith("SCAN ") && !s.startsWith("SCAN CONSTANT ROW"))
                return NO_INDEX;
        }
        return null;
    }

    /** A zoom level from metadata text: 0..30, else -1. */
    public static int zoom_of(@Nullable String s) {
        if (s == null)
            return -1;
        try {
            final int z = Integer.parseInt(s.trim());
            return z >= 0 && z <= 30 ? z : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** MBTiles rows count from the bottom (TMS). */
    public static long tms_row(int z, long y) {
        return (1L << z) - 1 - y;
    }

    /** PMTiles: the engine reader's open answer (pm_ropen) -> the tile format, or a refusal (prefixed "!"). */
    public static String pm_format(JSONObject info) {
        final String err = info.optString("error", "");
        if (!err.isEmpty())
            return "!" + (err.toLowerCase(Locale.ROOT).contains("version") ? UNSUPPORTED : CORRUPT);
        final int tt = info.optInt("tile_type", -1), tc = info.optInt("tile_compression", -1);
        if (tt == 1)
            return "!" + VECTOR;
        if (tc > 2 || tc < 0)
            return "!" + UNSUPPORTED;
        switch (tt) {
            case 2:
                return "png";
            case 3:
                return "jpg";
            case 4:
                return "webp";
            default:
                return "!" + UNSUPPORTED;
        }
    }

    public static String url(long gen) {
        return URL_BASE + gen + "/{z}/{x}/{y}";
    }
}
