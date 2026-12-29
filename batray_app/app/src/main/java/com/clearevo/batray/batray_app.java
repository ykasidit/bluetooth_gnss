package com.clearevo.batray;

import android.app.Application;

import com.clearevo.libbluetooth_gnss_service.trace_shell;

/** The process: the log and the crash handler are up before anything else runs. */
public final class batray_app extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        trace_shell.start(this);
    }
}
