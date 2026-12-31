package com.clearevo.bluetooth_gnss;

import org.jspecify.annotations.Nullable;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the shell services need of Android (shell_calls): the real one is shell_android, the JVM
 * tests have a fake. Every method is called on the main thread.
 */
interface shell_host {
    /** The folder of a shell_logic.DIRS kind, or null when there is none (no storage). */
    @Nullable File dir(String kind);

    /** Names in that folder that must not be deleted or renamed now (the open recording, the trace). */
    Set<String> busy_names(String kind);

    /** Runs `r` on the main thread. */
    void post(Runnable r);

    /** {version, build}. */
    Map<String, Object> app_info() throws Exception;

    /** True when an app took the address (ACTION_VIEW). */
    boolean view(String url);

    /** True when the share sheet was shown. */
    boolean share_text(String text, @Nullable String subject);

    /** True when the share sheet was shown; one file = ACTION_SEND, more = ACTION_SEND_MULTIPLE. */
    boolean share_files(List<File> files, List<String> mimes, @Nullable String subject, @Nullable String text);

    /** The file copied into the phone's Downloads: its name there, or null when this app may not. Called on a worker. */
    @Nullable String save_download(File f, String mime) throws java.io.IOException;

    void keep_screen_on(boolean on);

    void copy_text(String text);

    /** Exit app, after this call was answered. */
    void exit_app();

    /** {when, 1 = it froze} of a crash the person was not asked about yet, or null. */
    long @Nullable [] crash_last();

    /** The person was asked. */
    void crash_told();

    /** The picked map file (a content URI) opened for reading, or null. Called on a worker. */
    map_file.@Nullable source map_source(String uri) throws Exception;

    /** The folder a picked MBTiles file is copied into (mbtiles_copy), or null: read in place. */
    default @Nullable File map_copy_dir() {
        return null;
    }

    /** An MBTiles file opened read only (Android's SQLite). Called on a worker. */
    map_file.db mbtiles(String path) throws Exception;
}
