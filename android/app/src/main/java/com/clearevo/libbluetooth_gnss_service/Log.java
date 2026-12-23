package com.clearevo.libbluetooth_gnss_service;

//from https://stackoverflow.com/questions/36787449/how-to-mock-method-e-in-log


import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.Date;
import java.util.Locale;


public class Log {

    public static final String TAG = "btgnnss_log";

    public interface LogObserver {
        void onLog(Date d, String livel, String tag, String msg);
    }

    public static LogObserver logObserver = null;
    public static volatile OutputStream m_log_operations_fos;
    public static File traceFile;
    public static final long MAX_TRACE_FILE_SIZE_MB = 100;
    public static final long MAX_TRACE_FILE_SIZE_BYTES = MAX_TRACE_FILE_SIZE_MB*1_000_000;
    static long max_trace_bytes = MAX_TRACE_FILE_SIZE_BYTES; // tests lower it

    // getExternalFilesDir() is null when shared storage is unavailable
    static File logs_dir_or_fallback(File external, File internal) {
        return external != null ? external : internal;
    }

    public static File getLogsDir(Context context)
    {
        File dir = logs_dir_or_fallback(context.getExternalFilesDir(null), context.getFilesDir());
        if (!dir.isDirectory()) {
            dir.mkdirs();
        }
        return dir;
    }

    public static File getTraceLog(Context context)
    {
        return new File(getLogsDir(context), "app_trace.txt");
    }

    //IMPORTANT: DO NOT USE Log.d here - it will be recursive call to self, use android.util.Log.d instead

    public static void initTraceFile(Context context)
    {
        android.util.Log.d(TAG, "initTraceFile");
        if (traceFile == null) {
            traceFile = getTraceLog(context);
            if (traceFile.isFile()) {
                try {
                    if (traceFile.length() > MAX_TRACE_FILE_SIZE_BYTES) {
                        android.util.Log.d(TAG, "WARNING: traceFile.length() " + traceFile.length() + " > MAX_TRACE_FILE_SIZE_BYTES " + MAX_TRACE_FILE_SIZE_BYTES + " delete now");
                        traceFile.delete();
                    }
                } catch (Exception e) {}
            }
        }
        if (m_log_operations_fos == null) {
            try {
                m_log_operations_fos = new FileOutputStream(traceFile, true);
                android.util.Log.d(TAG, "open tracefile success: "+traceFile.getAbsolutePath());
            } catch (Throwable tr) {
                android.util.Log.d(TAG, "WARNING: open tracefile failed: "+Log.getStackTraceString(tr));
            }
        }
    }

    public static synchronized boolean clearTraceFile(Context context)
    {
        android.util.Log.d(TAG, "clearTraceFile start");
        try {
            if (m_log_operations_fos != null) {
                try { m_log_operations_fos.close(); } catch (Exception e) {}
                m_log_operations_fos = new FileOutputStream(traceFile, false);
                m_trace_bytes = 0;
                // the person deleted the steps, not the facts a report needs: the start header again
                for (String h : m_start_lines) {
                    byte[] b = (h + "\n").getBytes();
                    m_log_operations_fos.write(b);
                    m_trace_bytes += b.length;
                }
                m_log_operations_fos.flush();
                return true;
            }
        } catch (Exception e) {
            android.util.Log.d(TAG, "clearTracefileException: "+android.util.Log.getStackTraceString(e));
        } finally {
            android.util.Log.d(TAG, "clearTraceFile done");
        }
        return false;
    }

    public static String getStackTraceString(Throwable ex) {
        StringBuilder retb = new StringBuilder(ex.toString()+": stack_trace:\n");
        for (StackTraceElement t : ex.getStackTrace()) {
            retb.append("\tat "+t.toString()+"\n");
        }
        return retb.toString();
    }

    static final String DATETIME_PATTERN = "yyyy-MM-dd HH:mm:ss";
    static final DateTimeFormatter mDateParser = new DateTimeFormatterBuilder()
            .appendPattern(DATETIME_PATTERN)
            .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
            .toFormatter(Locale.US);
    static final DateTimeFormatter mDateFormatter = new DateTimeFormatterBuilder()
            .appendPattern(DATETIME_PATTERN)
            .appendFraction(ChronoField.NANO_OF_SECOND, 3, 9, true)
            .toFormatter(Locale.US);
    static final ZoneId systemDefaultTz = ZoneId.systemDefault();
    public static Date parse(String s) {
        LocalDateTime ldt = LocalDateTime.parse(s, mDateParser);
        Instant instant = ldt.atZone(systemDefaultTz).toInstant();
        return Date.from(instant);
    }
    public static String format(Date dateTime) {
        return mDateFormatter.format(dateTime.toInstant().atZone(systemDefaultTz));
    }
    public static String format(long dateTime) {
        return mDateFormatter.format(new Date(dateTime).toInstant().atZone(systemDefaultTz));
    }

    // what users share must not say where they were or name their receiver's address
    static final java.util.regex.Pattern P_LOCATION = java.util.regex.Pattern.compile("Location\\[[^\\]]*\\]");
    static final java.util.regex.Pattern P_MAC = java.util.regex.Pattern.compile(
            "\\b(?:[0-9A-Fa-f]{2}[:-]){4}([0-9A-Fa-f]{2}[:-][0-9A-Fa-f]{2})\\b");
    static final java.util.regex.Pattern P_NMEA = java.util.regex.Pattern.compile("([$!][A-Z]{4,5}),[^\\s\"'\\\\]*");
    static final java.util.regex.Pattern P_COORD = java.util.regex.Pattern.compile(
            "(?i)\\b(lat|lon|lng|latitude|longitude|alt|altitude)(\"?\\s*[=:]\\s*)-?\\d+(?:\\.\\d+)?");

    // hosts on the person's network: IPv4 literals, resolver and connect messages, chosen files
    static final java.util.regex.Pattern P_IPV4 = java.util.regex.Pattern.compile(
            "(?<![\\w.])(?:\\d{1,3}\\.){3}\\d{1,3}(?![\\w.])");
    static final java.util.regex.Pattern P_RESOLVE = java.util.regex.Pattern.compile(
            "(Unable to resolve host |UnknownHostException: (?!Unable to resolve host )|failed to connect to )\"? *[^\\s\"]*\"?");
    static final java.util.regex.Pattern P_IPV6 = java.util.regex.Pattern.compile(
            "(?<![\\w:.])(?:[0-9A-Fa-f]{0,4}:){2,7}[0-9A-Fa-f]{0,4}(?:%\\w+)?(?![\\w:])");
    static final java.util.regex.Pattern P_URI = java.util.regex.Pattern.compile(
            "(?i)\\b(content|file|https?|ntrip|tcp)://[^\\s\"']*"); // corrections links carry the account and the caster

    // an IPv6 literal has "::" or a group of 3-4 hex digits with a letter: never a time (12:34:56)
    static String mask_ipv6(String s) {
        if (s.indexOf(':') < 0)
            return s;
        final java.util.regex.Matcher m = P_IPV6.matcher(s);
        final StringBuffer b = new StringBuffer();
        boolean any = false;
        while (m.find()) {
            final String v = m.group();
            if (v.contains("::") || v.split(":", -1).length == 8 || v.matches("(?s).*[0-9A-Fa-f]*[A-Fa-f][0-9A-Fa-f]*.*") && v.matches("(?s).*[0-9A-Fa-f]{3,4}.*")) {
                m.appendReplacement(b, "(ip)");
                any = true;
            }
        }
        if (!any)
            return s;
        m.appendTail(b);
        return b.toString();
    }

    /** A log line without positions, NMEA sentence bodies or full Bluetooth addresses. */
    public static String scrub(String msg) {
        if (msg == null)
            return "";
        String s = P_LOCATION.matcher(msg).replaceAll("Location[..]");
        s = P_NMEA.matcher(s).replaceAll("$1,..");
        s = P_COORD.matcher(s).replaceAll("$1$2..");
        s = P_URI.matcher(s).replaceAll("$1://..");
        s = P_RESOLVE.matcher(s).replaceAll("$1(host)");
        s = P_IPV4.matcher(s).replaceAll("(ip)");
        s = P_MAC.matcher(s).replaceAll("..:$1");
        return mask_ipv6(s);
    }

    static volatile boolean m_crash_handler = false;

    /**
     * Writes an exception nobody caught to the trace, then lets Android's handler run (the app
     * still dies, as it must). Once per process.
     */
    public static synchronized void install_crash_handler() {
        if (m_crash_handler)
            return;
        m_crash_handler = true;
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                _write("E", "app", app_trace.crash_text(t.getName(), e)); // a quiet thread too (L5-J4)
            } catch (Throwable ignored) {
            }
            trace_shell.crash_noted(System.currentTimeMillis(), false); // the next start asks whether to report it
            if (prev != null)
                prev.uncaughtException(t, e);
        });
    }

    static final app_trace.repeats m_repeats = new app_trace.repeats();

    /** A failure that can repeat (per read, per fix, per retry): see app_trace.repeat_line. */
    public static void repeat(String tag, String key, String text) {
        final String line = app_trace.repeat_line(m_repeats, key, text);
        if (line != null)
            _write("D", tag, line); // written on a quiet thread too: it is counted, so it is never lost (L4-J2)
    }

    /** The throwable and its first `frames` frames (and its cause's first line): for failures that repeat. */
    public static String short_stack(Throwable t, int frames) {
        if (t == null)
            return "";
        final StringBuilder b = new StringBuilder(String.valueOf(t));
        final StackTraceElement[] st = t.getStackTrace();
        for (int i = 0; i < Math.min(frames, st.length); i++)
            b.append("\n\tat ").append(st[i]);
        if (st.length > frames)
            b.append("\n\t... ").append(st.length - frames).append(" more");
        if (t.getCause() != null && t.getCause() != t)
            b.append("\nCaused by: ").append(t.getCause());
        return b.toString();
    }

    /** A new session: every repeating failure is written in full again. */
    public static void repeat_clear() {
        synchronized (m_repeats) {
            m_repeats.n.clear();
        }
    }

    public static void repeat_reset(String key) {
        app_trace.repeat_reset(m_repeats, key);
    }

    /** How often `key` was seen since its last reset. */
    public static long repeat_count(String key) {
        synchronized (m_repeats) {
            final Long n = m_repeats.n.get(key);
            return n == null ? 0 : n;
        }
    }

    // a retry that failed the same way before writes only its outcome (see the NTRIP thread).
    // The flag is a shared switch: the threads a quiet retry starts (the stream's watcher and
    // reader) inherit the same one, so lift_quiet() un-quiets all of them at once (L4-J1).
    static final InheritableThreadLocal<java.util.concurrent.atomic.AtomicBoolean> m_quiet = new InheritableThreadLocal<java.util.concurrent.atomic.AtomicBoolean>() {
        @Override
        protected java.util.concurrent.atomic.AtomicBoolean initialValue() {
            return new java.util.concurrent.atomic.AtomicBoolean(false);
        }
    };

    /** This thread gets its own switch (threads it starts from now on share it); returns it. */
    public static java.util.concurrent.atomic.AtomicBoolean set_quiet(boolean q) {
        final java.util.concurrent.atomic.AtomicBoolean t = new java.util.concurrent.atomic.AtomicBoolean(q);
        m_quiet.set(t);
        return t;
    }

    /** The switch this thread writes under (shared with the thread that started it). */
    public static java.util.concurrent.atomic.AtomicBoolean quiet_switch() {
        return m_quiet.get();
    }

    /** A config text (Tasker "config" extra) that did not parse: its class only. The parse message
     *  quotes the whole input, which holds the NTRIP password, account and caster (L10-J3). */
    public static String config_error_text(Throwable e) {
        return (e == null ? "null" : e.getClass().getSimpleName()) + " (the config text is not shown: it may hold credentials)";
    }

    /** A once-per-change line (fix state, GGA-only): written on a quiet thread too, it never repeats. */
    public static void always(String tag, String msg) {
        _write("D", tag, msg);
    }

    /** Put back a switch saved with quiet_switch() (a caller that went quiet for a while). */
    public static void restore_quiet(java.util.concurrent.atomic.AtomicBoolean q) {
        m_quiet.set(q);
    }

    static boolean quiet() {
        return m_quiet.get().get();
    }

    static void _log(String level, String tag, String msg) {
        if (quiet())
            return;
        _write(level, tag, msg);
    }

    static void _write(String level, String tag, String msg) {
        Date d = new Date();
        msg = scrub(msg);
        String s = format(d)+":"+level+":" + tag + ": " + msg.trim();
        if (logObserver != null) {
            try {
                logObserver.onLog(d, level, tag, msg);
            } catch (Exception e) {
                System.out.println("WARNING: logObserver.onLog exception: "+ e.toString() +" stack: "+getStackTraceString(e));
            }
        }
        System.out.println(s);
        append_logfile(tag, s);
    }

    static long m_trace_bytes = -1;
    // this process's start header, written again when the file restarts at its cap: a report
    // from a long session still names the version, device and Android
    static final java.util.ArrayList<String> m_start_lines = new java.util.ArrayList<>();
    static final int START_LINES_MAX = 16;

    public static synchronized void append_logfile(String tag, String msg)
    {
        if (m_log_operations_fos != null) {
            try {
                if ("start".equals(tag) && m_start_lines.size() < START_LINES_MAX)
                    m_start_lines.add(msg);
                byte[] line = (msg+"\n").getBytes();
                if (m_trace_bytes < 0)
                    m_trace_bytes = traceFile != null ? traceFile.length() : 0;
                if (m_trace_bytes + line.length > max_trace_bytes && traceFile != null) {
                    // cap while the process lives (it may run for days): start the file again
                    m_log_operations_fos.close();
                    m_log_operations_fos = new FileOutputStream(traceFile, false);
                    m_trace_bytes = 0;
                    byte[] note = (format(new Date()) + ": trace file reached " + max_trace_bytes + " bytes, started again\n").getBytes();
                    m_log_operations_fos.write(note);
                    m_trace_bytes += note.length;
                    for (String h : m_start_lines) {
                        byte[] b = (h + "\n").getBytes();
                        m_log_operations_fos.write(b);
                        m_trace_bytes += b.length;
                    }
                }
                m_log_operations_fos.write(line);
                m_trace_bytes += line.length;
                m_log_operations_fos.flush();
            } catch (Throwable tr) {
                android.util.Log.d(tag, "WARNING: append_logfile failed exception: "+Log.getStackTraceString(tr));
            }
        }
    }


    public static int d(String tag, String msg) {
        _log("D", tag, msg);
        return 0;
    }

    public static int i(String tag, String msg) {
        _log("I", tag, msg);
        return 0;
    }

    public static int w(String tag, String msg) {
        _log("W", tag, msg);
        return 0;
    }

    public static int e(String tag, String msg) {
        _log("E", tag, msg);
        return 0;
    }

    // add other methods if required...
}
