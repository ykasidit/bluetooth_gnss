package com.clearevo.bluetooth_gnss;

import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The web screen's shell services (batray_merge phase 4/8, docs/web_pages.md "Shell services"):
 * the rules, pure (no Android, IO or clock). Which folder a page may name, which file names, which
 * addresses an app may be asked to open, the sizes.
 */
public final class shell_logic {
    private shell_logic() {
    }

    // folders a page may name
    public static final String DIR_LOG = "log"; // recordings and the rx log (get_log_dir)
    public static final String DIR_TRACE = "trace"; // the folder of app_trace.txt
    public static final String DIR_CACHE = "cache";
    public static final String DIR_SHARE_TMP = "share_tmp"; // <log>/share_tmp (lib/log_share.dart)
    public static final String DIR_TRACK_LAYERS = "track_layers"; // <cache>/track_layers (track_import.DIR)
    public static final Set<String> DIRS = Set.of(DIR_LOG, DIR_TRACE, DIR_CACHE, DIR_SHARE_TMP, DIR_TRACK_LAYERS);
    /** Only these take a file_write: the page's own scratch space, never the recordings. */
    public static final Set<String> WRITE_DIRS = Set.of(DIR_CACHE, DIR_SHARE_TMP);

    public static final int NAME_BYTES_MAX = 255; // Android's file systems; a 64-letter label of the Flutter build is up to 230
    public static final int READ_MAX = 1024 * 1024; // one file_read
    public static final long WRITE_FILE_MAX = 2048L * 1024 * 1024; // a file the page writes: a day of 10 Hz GPX passes 250 MB (final 6 F1)
    // what a made file or an import leaves free: a running recording stops under 200 MB, else only room for the system
    public static final long WRITE_FREE_MIN = 250L * 1000 * 1000, WRITE_FREE_MIN_IDLE = 20L * 1000 * 1000;

    /** The room to leave free; busy: the names in the log folder that are being written (the trace is always one). */
    public static long free_floor(Set<String> busy) {
        for (String n : busy)
            if (page_name_error(DIR_LOG, n) == null)
                return WRITE_FREE_MIN; // a recording is open
        return WRITE_FREE_MIN_IDLE;
    }

    public static final int LIST_MAX = 10000; // entries of one files_list
    public static final int SHARE_FILES_MAX = 100;
    public static final int URL_CHARS_MAX = 8192;
    public static final int TEXT_CHARS_MAX = 1024 * 1024; // copy_text
    // share_text: a share intent carries its text twice as UTF-16 and Binder takes 1 MB for the whole process
    public static final int SHARE_CHARS_MAX = 100_000;

    // error codes (the answer's "code")
    public static final String E_BAD_ARGS = "bad_args";
    public static final String E_BAD_DIR = "bad_dir";
    public static final String E_BAD_NAME = "bad_name";
    public static final String E_BAD_URL = "bad_url";
    public static final String E_NO_DIR = "no_dir";
    public static final String E_NOT_FOUND = "not_found";
    public static final String E_EXISTS = "exists";
    public static final String E_FILE_OPEN = "file_open";
    public static final String E_TOO_BIG = "too_big";
    public static final String E_IO = "io_failed";
    public static final String E_BUSY = "busy";
    public static final String E_FAILED = "call_failed";

    public static @Nullable String dir_of(@Nullable Object d) {
        return d instanceof String && DIRS.contains(d) ? (String) d : null;
    }

    /**
     * Why `n` cannot name a file in one of our folders, or null when it can: text, not empty, not
     * "." or "..", no "/", "\\", NUL or other control character, no half of a surrogate pair, at most
     * NAME_BYTES_MAX bytes of UTF-8. Any script is fine (a recording's label, track_import.safe_name).
     */
    public static @Nullable String name_error(@Nullable Object n) {
        if (!(n instanceof String))
            return "not_text";
        final String s = (String) n;
        if (s.isEmpty())
            return "empty";
        if (s.equals(".") || s.equals(".."))
            return "dots";
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c == '/' || c == '\\')
                return "separator";
            if (Character.isISOControl(c))
                return "control";
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1)))
                    return "surrogate";
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return "surrogate";
            }
        }
        if (s.getBytes(StandardCharsets.UTF_8).length > NAME_BYTES_MAX)
            return "too_long";
        return null;
    }

    /** The trace's file names (app_trace.txt and its siblings Log writes). */
    public static final String TRACE_PREFIX = "app_trace";

    /**
     * Why `name` (a name_error-clean one) is not a file a page may reach in folder `kind`, or null: the log
     * folder can be the app's private files folder (getLogsDir without external storage), beside
     * share.json, last_connect_dev.json and the rest, so "log" takes only recording names (a name ending in
     * one of track_rules.SUFFIXES, what Recorded files and Receiver data use) and "trace" only app_trace*.
     * The other folders are the page's own.
     */
    public static @Nullable String page_name_error(String kind, String name) {
        if (kind.equals(DIR_LOG)) {
            for (String suf : com.clearevo.libbluetooth_gnss_service.track_rules.SUFFIXES)
                if (name.length() > suf.length() && name.endsWith(suf))
                    return null;
            return "not_recording";
        }
        if (kind.equals(DIR_TRACE))
            return name.startsWith(TRACE_PREFIX) ? null : "not_trace";
        return null;
    }

    static final Pattern SCHEME = Pattern.compile("([A-Za-z][A-Za-z0-9+.-]*):.+", Pattern.DOTALL);
    public static final Set<String> URL_SCHEMES = Set.of("https", "http", "mailto", "tel", "geo");

    /** The scheme of an address an app may open (lower case), or null: https, http, mailto, tel, geo only. */
    public static @Nullable String url_scheme(@Nullable Object u) {
        if (!(u instanceof String))
            return null;
        final String s = (String) u;
        if (s.length() > URL_CHARS_MAX)
            return null;
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c <= 0x20 || c == 0x7f || Character.isISOControl(c) || Character.isWhitespace(c))
                return null; // a page encodes blanks; a raw one could split the address
        }
        final java.util.regex.Matcher m = SCHEME.matcher(s);
        if (!m.matches())
            return null;
        final String sch = m.group(1).toLowerCase(Locale.ROOT);
        if (!URL_SCHEMES.contains(sch))
            return null;
        if ((sch.equals("http") || sch.equals("https")) && !s.substring(sch.length() + 1).matches("//[^/?#]+([/?#].*)?"))
            return null; // a web address names its host
        return sch;
    }

    static final Pattern MIME = Pattern.compile("[a-z0-9][a-z0-9!#$&^_.+-]{0,63}/[a-z0-9*][a-z0-9!#$&^_.+-]{0,63}");

    /** A file's type for the share sheet: `type/subtype` (lower case), else application/octet-stream. */
    public static String mime_of(@Nullable Object m) {
        if (m instanceof String && MIME.matcher((String) m).matches())
            return (String) m;
        return "application/octet-stream";
    }

    /** The type of several files shared at once: theirs when all agree, `type/*` when the types agree, else `*` + `/*`. */
    public static String common_mime(List<String> mimes) {
        if (mimes.isEmpty())
            return "*/*";
        final String first = mimes.get(0);
        boolean same = true, same_type = true;
        final String type = first.substring(0, first.indexOf('/'));
        for (String m : mimes) {
            same &= m.equals(first);
            same_type &= m.substring(0, m.indexOf('/')).equals(type);
        }
        return same ? first : same_type ? type + "/*" : "*/*";
    }

    /** A whole number argument >= 0, or -1 (a fraction, a negative, not a number). */
    public static long count_of(@Nullable Object v) {
        if (v instanceof Integer || v instanceof Long) {
            final long n = ((Number) v).longValue();
            return n >= 0 ? n : -1;
        }
        if (v instanceof Double) {
            final double d = (Double) v;
            if (d >= 0 && d <= 9.007199254740992E15 && d == Math.rint(d))
                return (long) d;
        }
        return -1;
    }

    /** How many bytes a read of `len` at `offset` gives from a file of `total` bytes (0 past the end). */
    public static int read_len(long offset, long len, long total) {
        if (offset >= total)
            return 0;
        return (int) Math.min(Math.min(len, READ_MAX), total - offset);
    }

    /** The file's size after a write of `n` bytes (appended or from 0), or -1 when that is over the cap. */
    public static long size_after(long existing, long n, boolean append) {
        final long after = (append ? existing : 0) + n;
        return after > WRITE_FILE_MAX ? -1 : after;
    }
}
