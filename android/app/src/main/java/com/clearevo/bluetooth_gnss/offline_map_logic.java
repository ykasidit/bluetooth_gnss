package com.clearevo.bluetooth_gnss;

import org.jspecify.annotations.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Offline maps (batray_merge phase 7): the download's and the tile server's decisions, pure: no Android, IO or clock.
// The PMTiles reading and writing itself is the engine's (clearevo_engine::pmtiles, through NativeParser.pm_*).
public final class offline_map_logic {
    private offline_map_logic() {
    }

    public static final int URL_MAX = 2048;
    /** Bytes of the source file one download may fetch in all. */
    public static final long BYTES_MAX = 2L << 30;
    /** Free space kept after a download: its fetched ranges and its output file both sit on the phone for a moment. */
    public static final long SPARE_BYTES = 200L << 20;
    /** One tile larger than this is refused (a damaged directory, not a map). */
    public static final long TILE_BYTES_MAX = 64L << 20;
    /** Maps kept on the phone. */
    public static final int FILES_MAX = 10;
    /** Highest zoom a download may ask for, and how many zoom levels above the screen's. */
    public static final int ZOOM_MAX = 18, EXTRA_ZOOMS_MAX = 6;
    /** Steps through leaf directories for one tile (the engine stops at 4 levels). */
    public static final int STEPS_MAX = 8;

    /** Why an address is not taken, or null: https only, no user:password, a host, at most URL_MAX characters. */
    public static @Nullable String url_error(@Nullable String url) {
        if (url == null || url.isEmpty())
            return "no_url";
        if (url.length() > URL_MAX)
            return "url_too_long";
        for (int i = 0; i < url.length(); i++) {
            final char c = url.charAt(i);
            if (c <= ' ' || c > '~')
                return "url_bad_char";
        }
        final java.net.URI u;
        try {
            u = new java.net.URI(url);
        } catch (java.net.URISyntaxException e) {
            return "url_bad";
        }
        if (!"https".equalsIgnoreCase(u.getScheme()))
            return "url_not_https";
        if (u.getRawUserInfo() != null)
            return "url_has_password";
        // the host as the download's java.net.URL reads it: URI has none for a name with "_" (R10S-3)
        String host;
        try {
            final java.net.URL parsed = new java.net.URL(url);
            if (parsed.getUserInfo() != null)
                return "url_has_password"; // URI has no user info either for such a host (R11-J1)
            host = parsed.getHost();
            // the port as typed: URL reads ":-1" as "no port" and ":+443" as 443 (R15-1)
            final String auth = parsed.getAuthority() == null ? "" : parsed.getAuthority();
            final int colon = auth.lastIndexOf(':');
            if (colon > auth.lastIndexOf(']') && !auth.substring(colon + 1).matches("[0-9]{0,5}"))
                return "url_bad";
            final int port = parsed.getPort(); // URI has no port either for a host with "_" (R13S-2, R13-1)
            if (port != -1 && (port < 1 || port > 65535))
                return "url_bad";
        } catch (java.net.MalformedURLException e) {
            return "url_bad";
        }
        if (host == null || host.isEmpty())
            return "url_bad";
        return null;
    }

    /** A region the engine is asked for, from the page's numbers; null when one is not a finite number in range. */
    public static double @Nullable [] region(double min_lon, double min_lat, double max_lon, double max_lat, int min_zoom, int max_zoom) {
        final double[] v = {min_lon, min_lat, max_lon, max_lat};
        for (double d : v)
            if (!Double.isFinite(d))
                return null;
        if (min_lon < -180 || max_lon > 180 || min_lat < -90 || max_lat > 90 || min_lon > max_lon || min_lat > max_lat)
            return null;
        if (min_zoom < 0 || max_zoom > ZOOM_MAX || min_zoom > max_zoom || max_zoom - min_zoom > EXTRA_ZOOMS_MAX)
            return null;
        return new double[]{min_lon, min_lat, max_lon, max_lat, min_zoom, max_zoom};
    }

    static final Pattern CONTENT_RANGE = Pattern.compile("bytes (\\d{1,18})-(\\d{1,18})/(\\d{1,18}|\\*)");

    /** The bytes a 206 answer holds for a request of [start, start + len): its length, or -1 when it is not that part.
     *  A shorter part is taken only when it ends at the file's end (the first read of a file under 16 KB). */
    public static long part_len(int status, @Nullable String content_range, long start, long len) {
        if (status != 206 || content_range == null)
            return -1;
        final Matcher m = CONTENT_RANGE.matcher(content_range.trim());
        if (!m.matches())
            return -1;
        final long a, b;
        try {
            a = Long.parseLong(m.group(1));
            b = Long.parseLong(m.group(2));
        } catch (NumberFormatException e) {
            return -1;
        }
        if (a != start || b < a)
            return -1;
        final long got = b - a + 1;
        if (got == len)
            return got;
        if (got < len && !"*".equals(m.group(3))) {
            try {
                if (Long.parseLong(m.group(3)) == b + 1)
                    return got;
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        return -1;
    }

    /** Sum of the ranges' lengths, or -1 when one is negative or the sum passes BYTES_MAX. */
    public static long ranges_bytes(long[][] ranges) {
        long n = 0;
        for (long[] r : ranges) {
            if (r.length != 2 || r[0] < 0 || r[1] < 0)
                return -1;
            n += r[1];
            if (n > BYTES_MAX)
                return -1;
        }
        return n;
    }

    /** Enough room for the fetched ranges plus the output (about as large) and SPARE_BYTES. */
    public static boolean room_for(long ranges_bytes, long free_bytes) {
        return ranges_bytes >= 0 && free_bytes - SPARE_BYTES >= 2 * ranges_bytes;
    }

    /** Start of each range in the temp file (prefix sums), for locate. */
    public static long[] starts(long[][] ranges) {
        final long[] s = new long[ranges.length];
        long pos = 0;
        for (int i = 0; i < ranges.length; i++) {
            s[i] = pos;
            pos += ranges[i][1];
        }
        return s;
    }

    /** Where source bytes [off, off + len) sit in the temp file holding the ranges back to back (ranges sorted by
     *  offset, as the engine gives them; starts from starts()), or -1 when no range holds them all. */
    public static long locate(long[][] ranges, long[] starts, long off, long len) {
        int lo = 0, hi = ranges.length - 1, at = -1;
        while (lo <= hi) {
            final int mid = (lo + hi) >>> 1;
            if (ranges[mid][0] <= off) {
                at = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        if (at < 0 || len < 0 || off + len > ranges[at][0] + ranges[at][1])
            return -1;
        return starts[at] + (off - ranges[at][0]);
    }

    /** The served tile's type by the PMTiles header's tile_type; null for one the page cannot draw. */
    public static @Nullable String mime_of(int tile_type) {
        switch (tile_type) {
            case 1:
                return "application/x-protobuf";
            case 2:
                return "image/png";
            case 3:
                return "image/jpeg";
            case 4:
                return "image/webp";
            default:
                return null;
        }
    }

    /** A map file's id from a served path "<id>/<z>/<x>/<y>" (after "/offline/"), with z, x, y in range; null otherwise. */
    public static @Nullable long[] tile_path(@Nullable String path) {
        if (path == null)
            return null;
        final Matcher m = Pattern.compile("(\\d{1,9})/(\\d{1,2})/(\\d{1,9})/(\\d{1,9})").matcher(path);
        if (!m.matches())
            return null;
        final long id = Long.parseLong(m.group(1));
        final int z = Integer.parseInt(m.group(2));
        final long x = Long.parseLong(m.group(3)), y = Long.parseLong(m.group(4));
        if (z > 30 || x >= (1L << z) || y >= (1L << z))
            return null;
        return new long[]{id, z, x, y};
    }

    /** The file name of map id n, and back. */
    public static String file_name(long id) {
        return "map_" + id + ".pmtiles";
    }

    public static long id_of(@Nullable String name) {
        if (name == null)
            return -1;
        final Matcher m = Pattern.compile("map_(\\d{1,9})\\.pmtiles").matcher(name);
        return m.matches() ? Long.parseLong(m.group(1)) : -1;
    }

    /** A free id: one above the highest kept (ids are never reused while their file is there). */
    public static long next_id(long[] ids) {
        long hi = 0;
        for (long i : ids)
            hi = Math.max(hi, i);
        return hi + 1;
    }

    /** Tile compression the tile server can hand to the page: none (1) or gzip (2, inflated when served). */
    public static boolean served_compression(int c) {
        return c == 1 || c == 2;
    }

    /** The page's reason for an engine refusal: its own code where one fits, else the engine's words (format only). */
    public static String engine_reason(String e) {
        if (e.contains("tiles: a smaller area"))
            return "too_large";
        if (e.contains("holds no tile"))
            return "no_tiles";
        return "file: " + e;
    }

    /** A tile served to the page, stored or inflated: map tiles are well under 1 MB; a larger one is a damaged file. */
    public static final long SERVE_TILE_MAX = 8L << 20;

    /** A leaf directory larger than this is not fetched (the engine's DIR_MAX: R4-P1). */
    public static final long DIR_BYTES_MAX = 16L << 20;

    /** The total size a Content-Range names, or -1 ("*" or not one). */
    public static long range_total(@Nullable String content_range) {
        if (content_range == null)
            return -1;
        final Matcher m = CONTENT_RANGE.matcher(content_range.trim());
        if (!m.matches() || "*".equals(m.group(3)))
            return -1;
        try {
            return Long.parseLong(m.group(3));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** The first answer sets what names the file; a later one must match it (R4-J3). Updates the job's fields. */
    static boolean same_file(offline_map.job j, @Nullable String etag, @Nullable String modified, long total) {
        if (j.total < 0 && j.etag == null && j.modified == null) {
            j.total = total;
            j.etag = etag;
            j.modified = modified;
            return true;
        }
        if (j.total >= 0 && total >= 0 && total != j.total)
            return false;
        if (j.etag != null && etag != null)
            return j.etag.equals(etag);
        return j.modified == null || modified == null || j.modified.equals(modified);
    }

    /** Bytes of leaf directories one download may fetch in all (R5S-J4). */
    public static final long LEAF_BYTES_TOTAL_MAX = 256L << 20;
    /** The longest wait a server's Retry-After may ask for. */
    public static final long RETRY_AFTER_MAX_MS = 30_000;

    /** An answer that means "busy, try again": server errors, too many requests, request timeout. */
    public static boolean retryable(int status) {
        return status >= 500 && status <= 599 || status == 429 || status == 408;
    }

    /** Retry-After in seconds (the HTTP-date form is taken as no wait), capped at RETRY_AFTER_MAX_MS. */
    public static long retry_after_ms(@Nullable String v) {
        if (v == null)
            return 0;
        try {
            final long sec = Long.parseLong(v.trim());
            return sec <= 0 ? 0 : Math.min(RETRY_AFTER_MAX_MS, sec * 1000);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Text from a file shown on the page: tags dropped, control characters and runs of blanks as one blank, cut at max. */
    public static String plain_text(@Nullable String s, int max) {
        if (s == null)
            return "";
        // tags dropped, character references decoded (a file's "&copy; OpenStreetMap" is the sign: R11-J2), then
        // control characters and blank runs as one blank, cut last so a reference is never split
        final String t = decode_refs(drop_tags(s)).replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        if (t.length() <= max)
            return t;
        // never half a character: a cut after a high surrogate keeps one unit less (R12-2)
        return t.substring(0, Character.isHighSurrogate(t.charAt(max - 1)) ? max - 1 : max);
    }

    /** Tags as one blank each, in one pass: the regex was quadratic on a server's run of unclosed "<" (R13S-1);
     *  an unclosed tag drops the rest, a '<' that starts no tag is text. The text kept is bounded to TAGS_TEXT_MAX before any regex runs. */
    static String drop_tags(String s) {
        final StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < s.length() && out.length() < TAGS_TEXT_MAX) {
            final char c = s.charAt(i);
            // a '<' starts a tag only before a letter, '/', '!' or '?', as an HTML parser reads it (R14-1, R14-2)
            final char nx = i + 1 < s.length() ? s.charAt(i + 1) : ' ';
            final boolean tag = c == '<' && ((nx >= 'a' && nx <= 'z') || (nx >= 'A' && nx <= 'Z') || nx == '/' || nx == '!' || nx == '?');
            if (!tag) {
                out.append(c);
                i++;
                continue;
            }
            final int e = tag_end(s, i);
            if (e < 0)
                break;
            out.append(' ');
            i = e + 1;
        }
        return out.toString();
    }

    /** Where the tag at i ends, as an HTML parser reads it: a comment at "-->", else the first '>' outside a quoted
     *  attribute value (R16-1); -1 when it never ends. Each character is read once. */
    static int tag_end(String s, int i) {
        if (s.startsWith("<!--", i)) {
            final int e = s.indexOf("-->", i + 4);
            return e < 0 ? -1 : e + 2;
        }
        char quote = 0;
        for (int j = i + 1; j < s.length(); j++) {
            final char ch = s.charAt(j);
            if (quote != 0) {
                if (ch == quote)
                    quote = 0;
            } else if (ch == '"' || ch == '\'') {
                quote = ch;
            } else if (ch == '>') {
                return j;
            }
        }
        return -1;
    }

    static final int TAGS_TEXT_MAX = 16384;

    static final java.util.Map<String, String> NAMED_REFS = java.util.Map.of("copy", "\u00a9", "amp", "&", "lt", "<", "gt", ">",
            "quot", "\"", "apos", "'", "nbsp", " ", "reg", "\u00ae", "trade", "\u2122");

    /** HTML character references: the few named ones a credit uses, and numeric ones; anything else is left as written. */
    static String decode_refs(String s) {
        final java.util.regex.Matcher m = Pattern.compile("&(#[xX][0-9a-fA-F]{1,6}|#[0-9]{1,7}|[a-zA-Z]{2,8});").matcher(s);
        final StringBuffer out = new StringBuffer(); // appendReplacement(StringBuilder) is API 34; minSdk is 26
        while (m.find()) {
            final String r = m.group(1);
            String rep = null;
            if (r.charAt(0) == '#') {
                try {
                    final int cp = r.length() > 1 && (r.charAt(1) == 'x' || r.charAt(1) == 'X')
                            ? Integer.parseInt(r.substring(2), 16) : Integer.parseInt(r.substring(1));
                    if (Character.isValidCodePoint(cp) && cp != 0 && (cp < 0xD800 || cp > 0xDFFF))
                        rep = new String(Character.toChars(cp));
                } catch (NumberFormatException e) {
                    rep = null;
                }
            } else {
                rep = NAMED_REFS.get(r);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(rep != null ? rep : m.group()));
        }
        m.appendTail(out);
        return out.toString();
    }
}
