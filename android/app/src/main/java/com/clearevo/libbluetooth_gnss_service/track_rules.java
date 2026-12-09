package com.clearevo.libbluetooth_gnss_service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

// Track recording (Dec 2026, WP5): which fixes become location CSV rows (interval, minimum speed),
// when a file is rolled over (maximum size), which old recordings go under a space cap (oldest
// first, never an open file), the marker lines written into the raw log, and whether a lost link
// keeps the session's files open. Pure decisions; the service is the shell.
public final class track_rules {

    private track_rules() {
    }

    public static final String ARG_INTERVAL_S = "rec_interval_s";
    public static final String ARG_MIN_SPEED_KMH = "rec_min_speed_kmh";
    public static final String ARG_MAX_FILE_MB = "rec_max_file_mb";
    public static final String ARG_SPACE_MB = "rec_space_mb";

    // offered in Settings; anything else (absent, a Tasker typo) = the default
    public static final int[] INTERVALS_S = {0, 1, 2, 5, 10, 30, 60}; // 0 = every fix
    public static final int MAX_MIN_SPEED_KMH = 1000;
    public static final int MAX_FILE_MB = 4096; // 0 = no limit
    public static final int MAX_SPACE_MB = 1_000_000; // 0 = no cap
    public static final long MB = 1_000_000L;

    public static int interval_s(Object v) {
        final long n = connect_reach.whole(v, 0);
        for (int s : INTERVALS_S) {
            if (s == n)
                return s;
        }
        return 0;
    }

    // 0..max; absent or bad = 0 (off)
    public static int bounded(Object v, int max) {
        final long n = connect_reach.whole(v, 0);
        return n < 0 || n > max ? 0 : (int) n;
    }

    /**
     * A fix becomes a CSV row: every fix (interval 0), the first one, one that is interval_ms after
     * the last kept row, or one whose time went backwards (a receiver reset: start again).
     */
    public static boolean row_due(long last_kept_ms, long gnss_ms, long interval_ms) {
        if (interval_ms <= 0 || last_kept_ms <= 0)
            return true;
        return gnss_ms < last_kept_ms || gnss_ms - last_kept_ms >= interval_ms;
    }

    // below the minimum speed: not recorded; an unknown speed (no RMC/VTG speed) is kept
    public static boolean speed_ok(double speed_m_s, int min_kmh) {
        if (min_kmh <= 0 || Double.isNaN(speed_m_s))
            return true;
        return speed_m_s * 3.6 >= min_kmh;
    }

    // With a space cap the session's files must roll, or the cap (closed files only) never
    // frees anything in one long session: the person's size when it fits the cap twice, else
    // a quarter of the cap (raw log + CSV open = at most half of it). 0 = no limit.
    public static int roll_mb(int max_file_mb, int space_mb) {
        return roll_mb(max_file_mb, space_mb, 2);
    }

    // the same for a recording of n_files files (WP12: CSV, raw, GPX, GeoJSON, KML, NMEA): the
    // person's size when all of them at it fit the cap, else the open files take at most half of it
    public static int roll_mb(int max_file_mb, int space_mb, int n_files) {
        final int n = Math.max(1, n_files);
        if (space_mb <= 0 || max_file_mb > 0 && (long) n * max_file_mb <= space_mb)
            return max_file_mb;
        return Math.max(1, space_mb / (2 * n));
    }

    public static boolean roll_due(long bytes, int max_mb) {
        return max_mb > 0 && bytes >= max_mb * MB;
    }

    // the files this app records: <yyyy-MM-dd_HH-mm-ss>_rx.txt, _location.csv, (WP12)
    // _track.gpx, _track.geojson, _track.kml, _receiver.nmea, and (WP14) _rtcm.bin
    static final Pattern RECORDED = Pattern.compile("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}(_\\d+)?_(rx\\.txt|location\\.csv|track\\.gpx|track\\.geojson|track\\.kml|receiver\\.nmea|rtcm\\.bin)");

    // the corrections data file (WP14): opened at a recording's first corrections bytes
    public static final String RTCM_SUFFIX = "_rtcm.bin";

    // every file name a recording of [stamp] can have
    public static final String[] SUFFIXES = {"_rx.txt", "_location.csv", "_track.gpx", "_track.geojson", "_track.kml", "_receiver.nmea", RTCM_SUFFIX};

    /** The corrections data file of a raw log's file set: <stamp>_rtcm.bin; null for another name. */
    public static String rtcm_name(String rx_name) {
        if (rx_name == null || !rx_name.endsWith("_rx.txt") || !is_recorded_name(rx_name))
            return null;
        return rx_name.substring(0, rx_name.length() - "_rx.txt".length()) + RTCM_SUFFIX;
    }

    /** The corrections data file of the recording [stamp] (the raw log may be off); null for a stamp that is not one. */
    public static String rtcm_name_for(String stamp) {
        if (stamp == null || !is_recorded_name(stamp + RTCM_SUFFIX))
            return null;
        return stamp + RTCM_SUFFIX;
    }

    public static boolean is_recorded_name(String name) {
        return name != null && RECORDED.matcher(name).matches();
    }

    public static final class file_info {
        public final String name;
        public final long bytes, mtime_ms;

        public file_info(String name, long bytes, long mtime_ms) {
            this.name = name;
            this.bytes = bytes;
            this.mtime_ms = mtime_ms;
        }
    }

    /**
     * The recordings to delete, oldest first (by time, then name), until the recordings' total is
     * at most cap_mb; open files are never deleted, other files of the folder (the trace) are not
     * counted. cap 0 = nothing.
     */
    public static List<String> over_cap(List<file_info> files, int cap_mb, Set<String> open) {
        final List<String> out = new ArrayList<>();
        if (cap_mb <= 0)
            return out;
        final List<file_info> rec = new ArrayList<>();
        long total = 0;
        for (file_info f : files) {
            if (!is_recorded_name(f.name))
                continue;
            rec.add(f);
            total += Math.max(0, f.bytes);
        }
        final long cap = cap_mb * MB;
        Collections.sort(rec, (a, b) -> a.mtime_ms != b.mtime_ms ? Long.compare(a.mtime_ms, b.mtime_ms) : a.name.compareTo(b.name));
        for (file_info f : rec) {
            if (total <= cap)
                break;
            if (open.contains(f.name))
                continue;
            out.add(f.name);
            total -= Math.max(0, f.bytes);
        }
        return out;
    }

    static final DateTimeFormatter MARK_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).withZone(ZoneOffset.UTC);

    public static final String LINK_LOST = "link lost";
    public static final String LINK_BACK = "link back";
    public static final String PAUSED = "recording paused";
    public static final String RESUMED = "recording resumed";

    // a line of its own in the raw log; NMEA readers skip a line that does not start with '$'
    public static String marker(String what, long wall_ms) {
        return "\r\n# Bluetooth GNSS: " + what + " " + MARK_TIME.format(Instant.ofEpochMilli(wall_ms)) + "\r\n";
    }

    // a lost link with auto-reconnect keeps the session's files (one file per session, a new
    // segment when the link is back); anything else closes them
    public static final int MARKERS_MAX = 16; // marker lines waiting for the reader, newest kept
    static final String MARKER_HEAD = "\r\n# Bluetooth GNSS: ";

    // the markers waiting for the reader's next bytes plus one more; no bytes may come for days
    public static String markers_add(String old, String add) {
        String s = (old == null ? "" : old) + add;
        int n = 0;
        for (int i = s.indexOf(MARKER_HEAD); i >= 0; i = s.indexOf(MARKER_HEAD, i + 1))
            n++;
        for (; n > MARKERS_MAX; n--)
            s = s.substring(s.indexOf(MARKER_HEAD, 1));
        return s;
    }

    public static boolean keep_files_on_close(boolean link_lost, boolean auto_reconnecting) {
        return link_lost && auto_reconnecting;
    }

    public static String options_text(int interval_s, int min_kmh, int max_file_mb, int space_mb) {
        return "recording: " + (interval_s == 0 ? "every fix" : "every " + interval_s + " s")
                + (min_kmh > 0 ? ", from " + min_kmh + " km/h" : "")
                + (max_file_mb > 0 ? ", files up to " + max_file_mb + " MB" : "")
                + (space_mb > 0 ? ", space cap " + space_mb + " MB" : "");
    }

    // a roll in the same second must not overwrite the file just closed: <stamp>_2, _3 ...
    public static String stamp_free(String stamp, int n) {
        return n <= 1 ? stamp : stamp + "_" + n;
    }
}
