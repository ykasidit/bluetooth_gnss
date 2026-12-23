package com.clearevo.bluetooth_gnss;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.view.WindowManager;

import androidx.core.content.FileProvider;
import androidx.core.content.pm.PackageInfoCompat;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.track_import;

import org.jspecify.annotations.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** shell_host on Android: the hosting activity's window, clipboard, share sheet and folders. */
final class shell_android implements shell_host {
    final app_calls app;

    shell_android(app_calls app) {
        this.app = app;
    }

    /** The FileProvider of the files the page shares (share_provider, res/xml/share_paths.xml). */
    static String authority(Context c) {
        return c.getPackageName() + ".files";
    }

    @Override
    public @Nullable File dir(String kind) {
        final Context c = app.act.getApplicationContext();
        switch (kind) {
            case shell_logic.DIR_LOG:
            case shell_logic.DIR_TRACE: // app_trace.txt sits in the log folder (Log.getTraceLog)
                return Log.getLogsDir(c);
            case shell_logic.DIR_SHARE_TMP:
                return new File(Log.getLogsDir(c), shell_logic.DIR_SHARE_TMP);
            case shell_logic.DIR_CACHE:
                return c.getCacheDir();
            case shell_logic.DIR_TRACK_LAYERS:
                return new File(c.getCacheDir(), track_import.DIR);
            default:
                return null;
        }
    }

    @Override
    public Set<String> busy_names(String kind) {
        final Set<String> s = new HashSet<>();
        if (!kind.equals(shell_logic.DIR_LOG) && !kind.equals(shell_logic.DIR_TRACE))
            return s;
        s.add(Log.getTraceLog(app.act.getApplicationContext()).getName());
        final bluetooth_gnss_service svc = Util.state_source(app.mBound, app.m_service, bluetooth_gnss_service.curInstance);
        if (svc != null)
            s.addAll(svc.rec_files_open());
        return s;
    }

    @Override
    public void post(Runnable r) {
        app.m_handler.post(r);
    }

    @Override
    public Map<String, Object> app_info() throws Exception {
        final PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
        final HashMap<String, Object> m = new HashMap<>();
        m.put("version", pi.versionName == null ? "" : pi.versionName);
        m.put("build", PackageInfoCompat.getLongVersionCode(pi));
        return m;
    }

    @Override
    public boolean view(String url) {
        try {
            app.act.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        }
    }

    static boolean chooser(Activity act, Intent send, @Nullable String subject) {
        try {
            act.startActivity(Intent.createChooser(send, subject));
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        }
    }

    @Override
    public boolean share_text(String text, @Nullable String subject) {
        final Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, text);
        if (subject != null)
            i.putExtra(Intent.EXTRA_SUBJECT, subject);
        return chooser(app.act, i, subject);
    }

    @Override
    public boolean share_files(List<File> files, List<String> mimes, @Nullable String subject, @Nullable String text) {
        final Context c = app.act.getApplicationContext();
        final ArrayList<Uri> uris = new ArrayList<>();
        for (File f : files)
            uris.add(FileProvider.getUriForFile(c, authority(c), f));
        final Intent i;
        if (uris.size() == 1) {
            i = new Intent(Intent.ACTION_SEND);
            i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
            i.setType(mimes.get(0));
        } else {
            i = new Intent(Intent.ACTION_SEND_MULTIPLE);
            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
            i.setType(shell_logic.common_mime(mimes));
        }
        // the grant travels with the clip data through the chooser
        final ClipData clip = ClipData.newRawUri("", uris.get(0));
        for (int k = 1; k < uris.size(); k++)
            clip.addItem(new ClipData.Item(uris.get(k)));
        i.setClipData(clip);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (subject != null)
            i.putExtra(Intent.EXTRA_SUBJECT, subject);
        if (text != null)
            i.putExtra(Intent.EXTRA_TEXT, text);
        return chooser(app.act, i, subject);
    }

    @Override
    public void keep_screen_on(boolean on) {
        if (on)
            app.act.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else
            app.act.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override
    public map_file.@Nullable source map_source(String uri) throws Exception {
        final android.os.ParcelFileDescriptor pfd = app.getContentResolver().openFileDescriptor(Uri.parse(uri), "r");
        if (pfd == null)
            return null;
        // the stream owns the descriptor: closing it (or its channel) closes it once
        final android.os.ParcelFileDescriptor.AutoCloseInputStream in = new android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd);
        return new map_file.source(in.getChannel(), "", in, map_copy_dir());
    }

    @Override
    public File map_copy_dir() {
        return new File(app.act.getApplicationContext().getNoBackupFilesDir(), "mapfile");
    }

    @Override
    public map_file.db mbtiles(String path) {
        return new map_db_sqlite(path);
    }

    @Override
    public void copy_text(String text) {
        final ClipboardManager cm = (ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null)
            cm.setPrimaryClip(ClipData.newPlainText("text", text));
    }

    @Override
    public void exit_app() {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> app_exit.run(app.getApplicationContext(), "menu"));
    }

    @Override
    public long @Nullable [] crash_last() {
        return com.clearevo.libbluetooth_gnss_service.trace_shell.crash_last();
    }

    @Override
    public void crash_told() {
        com.clearevo.libbluetooth_gnss_service.trace_shell.crash_told();
    }
}
