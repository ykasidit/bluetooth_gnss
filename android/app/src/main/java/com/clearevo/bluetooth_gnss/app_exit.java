package com.clearevo.bluetooth_gnss;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.ui_text;

import org.jspecify.annotations.Nullable;

import java.lang.ref.WeakReference;

/**
 * Exit app (owner, 2026-12-23: "sometimes people want to turn off the whole thing"): the menu's and the notification's.
 * Ends the session like Disconnect, the share and a map download, removes every notification of the app and closes its
 * screen. The process itself is left to Android. Main thread only.
 */
final class app_exit {
    static final String TAG = "btgnss_exit";
    /** The owner's warning: with the mock location app still chosen, other apps may not get the phone's own GPS. */
    static final String TOLD = "Closed. If other apps get no phone GPS, turn off Developer options.";
    static final long LATE_MS = 1500;

    private app_exit() {
    }

    private static WeakReference<Activity> screen = new WeakReference<>(null);

    static void screen_is(Activity a) {
        screen = new WeakReference<>(a);
    }

    static void run(Context ctx, String from) {
        Log.d(TAG, "exit app (" + from + ")");
        bluetooth_gnss_service.g_exiting = true; // nothing below, nor a thread that ends later, posts a notification again
        bluetooth_gnss_service.user_stop(); // a start still on its way is not taken up
        final @Nullable bluetooth_gnss_service s = bluetooth_gnss_service.curInstance;
        if (s != null)
            s.exit_app();
        share_sender.stop("exit app");
        offline_map.cancel();
        try {
            ctx.stopService(new Intent(ctx, bluetooth_gnss_service.class));
        } catch (RuntimeException e) {
            Log.d(TAG, "service not stopped: " + e.getClass().getSimpleName());
        }
        final Activity a = screen.get();
        if (a != null && !a.isDestroyed())
            a.finishAndRemoveTask();
        clear(ctx);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (bluetooth_gnss_service.g_exiting)
                clear(ctx); // one that was on its way
        }, LATE_MS);
        try {
            ui_text.load(ctx);
            Toast.makeText(ctx, ui_text.t(TOLD), Toast.LENGTH_LONG).show();
        } catch (RuntimeException e) {
            Log.d(TAG, "exit toast not shown: " + e.getClass().getSimpleName());
        }
    }

    static void clear(Context ctx) {
        try {
            ctx.getSystemService(NotificationManager.class).cancelAll();
        } catch (RuntimeException e) {
            Log.d(TAG, "notifications not removed: " + e.getClass().getSimpleName());
        }
    }
}
