package com.clearevo.libbluetooth_gnss_service;

import android.Manifest;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The Android side of the trace's start report (app_trace is the logic): once per process, the
 * first of the activity or the service opens the trace, installs the crash handler, writes the
 * header and how the previous run ended. The watch loop keeps the run record (last_run.txt).
 */
public final class trace_shell {
    private trace_shell() {
    }

    static volatile boolean m_started = false;
    static final long m_process_start_ms = System.currentTimeMillis();
    static volatile String m_version = "?";
    static volatile long m_exit_seen_ms = 0;

    static File record_file(Context ctx) {
        return new File(Log.getLogsDir(ctx), "last_run.txt");
    }

    /** The first thing of the process (gnss_app): the log is open and an uncaught exception goes into it. */
    public static void crash_guard(Context ctx) {
        try {
            Log.initTraceFile(ctx);
        } catch (Throwable tr) {
            Log.w("start", "log not opened: " + tr.getClass().getSimpleName());
        }
        try {
            m_note = new File(Log.getLogsDir(ctx), "crash_note.txt");
        } catch (Throwable ignored) {
            // no folder: the log could not be opened either
        }
        Log.install_crash_handler();
    }

    static volatile File m_note = null;

    /** Kept until the screen has asked the person whether to report it (crash_told). Never throws. */
    static void crash_noted(long ms, boolean froze) {
        final File f = m_note;
        if (f == null)
            return;
        try (FileOutputStream os = new FileOutputStream(f, false)) {
            os.write(app_trace.crash_note(ms, froze).getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            // the log's own CRASH lines stay
        }
    }

    /** {when, 1 = it froze} of a crash the person was not asked about yet, or null. */
    public static long[] crash_last() {
        final File f = m_note;
        if (f == null || !f.isFile())
            return null;
        try {
            return app_trace.crash_of(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8), System.currentTimeMillis());
        } catch (Throwable tr) {
            return null;
        }
    }

    public static void crash_told() {
        final File f = m_note;
        if (f != null && f.isFile() && !f.delete())
            crash_noted(1, false); // too old to ask about
    }

    /** Android's own trace of a freeze (its end is not needed: at most 1 MB is read). */
    static String freeze_of(Context ctx, long ts_ms) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
            return "";
        try {
            final ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            for (ApplicationExitInfo e : am.getHistoricalProcessExitReasons(ctx.getPackageName(), 0, 5)) {
                if (e.getTimestamp() != ts_ms)
                    continue;
                try (java.io.InputStream in = e.getTraceInputStream()) {
                    if (in == null)
                        return "";
                    final byte[] b = new byte[1 << 20];
                    int n = 0;
                    for (int r; n < b.length && (r = in.read(b, n, b.length - n)) > 0; )
                        n += r;
                    return app_trace.freeze_text(new String(b, 0, n, StandardCharsets.UTF_8));
                }
            }
        } catch (Throwable tr) {
            Log.w("start", "the freeze's trace is unreadable: " + tr.getClass().getSimpleName());
        }
        return "";
    }

    public static void start(Context ctx, String who) {
        synchronized (trace_shell.class) {
            if (m_started)
                return;
            m_started = true;
        }
        crash_guard(ctx);
        try {
            for (String line : header(ctx, who))
                Log.i("start", line);
            String prev = null;
            try {
                prev = new String(Files.readAllBytes(record_file(ctx).toPath()), StandardCharsets.UTF_8);
            } catch (Exception ignored) {
                // first run, or the file was cleared: nothing to report
            }
            final long seen = app_trace.exit_seen(prev);
            final List<app_trace.exit_info> exits = exits(ctx);
            for (String line : app_trace.start_report(prev, exits, seen, System.currentTimeMillis()))
                Log.i("start", line);
            final app_trace.exit_info crash = app_trace.crash_exit(exits, seen, System.currentTimeMillis());
            if (crash != null) {
                crash_noted(crash.ts_ms, crash.reason == app_trace.EXIT_ANR);
                final String at = crash.reason == app_trace.EXIT_ANR ? freeze_of(ctx, crash.ts_ms) : "";
                if (!at.isEmpty())
                    Log.i("start", at);
            }
            m_exit_seen_ms = app_trace.last_exit_ts(exits, seen);
            record(ctx, false);
        } catch (Throwable tr) {
            Log.w("start", "start report failed: " + tr);
        }
    }

    /** Run record: alive now; session = a receiver session is live. Never throws. */
    public static void record(Context ctx, boolean session) {
        if (ctx == null)
            return;
        try (FileOutputStream os = new FileOutputStream(record_file(ctx), false)) {
            os.write(app_trace.run_record(m_process_start_ms, System.currentTimeMillis(), session, m_version, m_exit_seen_ms)
                    .getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            // a full disk must not stop the service; the next record tries again
        }
    }

    static List<app_trace.exit_info> exits(Context ctx) {
        final List<app_trace.exit_info> out = new ArrayList<>();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
            return out;
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            for (ApplicationExitInfo e : am.getHistoricalProcessExitReasons(ctx.getPackageName(), 0, 5))
                out.add(new app_trace.exit_info(e.getReason(), e.getTimestamp(), e.getImportance(), e.getStatus(),
                        e.getDescription()));
        } catch (Throwable tr) {
            Log.w("start", "exit records unreadable: " + tr);
        }
        return out;
    }

    static String yn(boolean b) {
        return b ? "yes" : "no";
    }

    static String perm(Context ctx, String p) {
        try {
            return ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED ? "yes" : "no";
        } catch (Throwable tr) {
            return "?";
        }
    }

    /** Facts a bug report needs and nothing personal: no account, no position, no address. */
    static List<String> header(Context ctx, String who) {
        final List<String> out = new ArrayList<>();
        String ver = "?";
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            long code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? pi.getLongVersionCode() : pi.versionCode;
            ver = pi.versionName + " (" + code + ")";
            m_version = pi.versionName;
        } catch (Throwable ignored) {
        }
        out.add("=== " + ctx.getPackageName() + " " + ver + " process start (" + who + "), tz "
                + TimeZone.getDefault().getID() + ", locale " + Locale.getDefault() + " ===");
        out.add("device: " + Build.MANUFACTURER + " " + Build.MODEL + " (" + Build.BRAND + "), Android "
                + Build.VERSION.RELEASE + " API " + Build.VERSION.SDK_INT + ", patch " + Build.VERSION.SECURITY_PATCH
                + ", ABI " + String.join(",", Build.SUPPORTED_ABIS));
        StringBuilder power = new StringBuilder("power:");
        try {
            Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b != null) {
                int lvl = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int plug = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                power.append(" battery ").append(scale > 0 && lvl >= 0 ? lvl * 100 / scale : -1).append("% plugged ").append(yn(plug != 0));
            }
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            power.append(", battery saver ").append(yn(pm.isPowerSaveMode()))
                    .append(", battery optimisation ").append(pm.isIgnoringBatteryOptimizations(ctx.getPackageName()) ? "off for this app" : "on for this app");
        } catch (Throwable tr) {
            power.append(" ?");
        }
        out.add(power.toString());
        StringBuilder p = new StringBuilder("permissions: fine ").append(perm(ctx, Manifest.permission.ACCESS_FINE_LOCATION))
                .append(" coarse ").append(perm(ctx, Manifest.permission.ACCESS_COARSE_LOCATION));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            p.append(" background ").append(perm(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            p.append(" nearby ").append(perm(ctx, Manifest.permission.BLUETOOTH_CONNECT));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            p.append(" notifications ").append(perm(ctx, Manifest.permission.POST_NOTIFICATIONS));
        out.add(p.toString());
        StringBuilder loc = new StringBuilder("location:");
        try {
            LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
            loc.append(" gps provider on ").append(yn(lm.isProviderEnabled(LocationManager.GPS_PROVIDER)));
            loc.append(", mock location app is this app ").append(yn(bluetooth_gnss_service.is_mock_location_enabled(
                    ctx, android.os.Process.myUid(), ctx.getPackageName())));
            loc.append(", developer options on ").append(yn(android.provider.Settings.Global.getInt(ctx.getContentResolver(),
                    android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0));
        } catch (Throwable tr) {
            loc.append(" ?");
        }
        out.add(loc.toString());
        return out;
    }
}
