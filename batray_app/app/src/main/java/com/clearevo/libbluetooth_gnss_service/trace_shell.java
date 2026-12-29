package com.clearevo.libbluetooth_gnss_service;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** BatRay's stand-in for Bluetooth GNSS's trace_shell, which Log.java calls at a crash; and the log's start header. */
public final class trace_shell {
    private trace_shell() {
    }

    static final long TRACE_MAX = 20_000_000;
    private static volatile @Nullable File crash_file = null;

    static void crash_noted(long ms, boolean froze) {
        final File f = crash_file;
        if (f == null)
            return;
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(String.valueOf(ms).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // the log has the crash; only the question at the next start is lost
        }
    }

    /** Opens the log, installs the crash handler and says what runs where and how the last run ended. Once a process. */
    public static void start(Context c) {
        Log.max_trace_bytes = TRACE_MAX;
        crash_file = new File(c.getFilesDir(), "crash_note.txt");
        Log.initTraceFile(c);
        Log.install_crash_handler();
        Log.d("start", "BatRay Android " + version(c) + " | " + Build.MANUFACTURER + " " + Build.MODEL + " | Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        if (Build.VERSION.SDK_INT < 30)
            return;
        final ActivityManager am = c.getSystemService(ActivityManager.class);
        final List<ApplicationExitInfo> l = am == null ? List.of() : am.getHistoricalProcessExitReasons(null, 0, 3);
        for (final ApplicationExitInfo x : l)
            Log.d("start", "an earlier run ended " + Log.format(x.getTimestamp()) + ": " + app_trace.reason_name(x.getReason()) + ", " + app_trace.importance_name(x.getImportance()) + ", " + x.getDescription());
    }

    /** The first line of a log that goes to clearevo.com, as its server wants it. */
    public static String head(Context c) {
        return "BatRay v" + version(c) + " Android | " + Build.MANUFACTURER + " " + Build.MODEL + " | Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")";
    }

    public static String version(Context c) {
        try {
            final String v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            return v == null ? "?" : v;
        } catch (PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    /** True once after a crash. */
    public static boolean take_crash() {
        final File f = crash_file;
        return f != null && f.isFile() && f.delete();
    }
}
