package com.clearevo.bluetooth_gnss;

import android.app.Application;

import com.clearevo.libbluetooth_gnss_service.raw_rec;
import com.clearevo.libbluetooth_gnss_service.trace_shell;

// The process, before any screen, service or receiver of it (owner, 2026-12-23): an exception nobody catches is
// written to the app's log with its stack, then Android ends the app as always; the next start's log has it. What Java
// cannot catch (a native crash, an ANR, a kill) is in Android's exit record, which the next start writes too.
public final class gnss_app extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        trace_shell.crash_guard(this);
        raw_rec.init(this); // its own thread: closes what a killed run left, then waits for a link
    }
}
