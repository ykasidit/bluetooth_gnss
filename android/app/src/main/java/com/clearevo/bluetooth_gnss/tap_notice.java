package com.clearevo.bluetooth_gnss;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import androidx.core.app.NotificationCompat;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.connect_reach;
import com.clearevo.libbluetooth_gnss_service.ui_text;

/**
 * Tasker's intent sent to a broadcast receiver on Android 12+: the receiver asks for the screen, which Android blocks
 * without a word while the app has no window. A notification then does it by a tap; the screen, when it did open,
 * takes it away again (app_calls.handleExternalIntent).
 */
final class tap_notice {
    static final String TAG = "btgnss_tap";
    static final int NOTIF_ID = 5; // 1 = the session, 3 = "open the app", 4 = alarms
    static final String CHANNEL_ID = "BLUETOOTH_GNSS_CHANNEL_ID"; // the session's channel

    private tap_notice() {
    }

    /** go: the intent the receiver forwards to MainActivity. Never throws. */
    static void post(Context ctx, Intent go) {
        try {
            final bluetooth_gnss_service s = bluetooth_gnss_service.curInstance;
            if (s != null && s.session_live())
                return; // connected already: there is nothing to tap for
            final NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL_ID, "BLUETOOTH_GNSS", NotificationManager.IMPORTANCE_DEFAULT));
            final String[] n = connect_reach.broadcast_notice();
            final PendingIntent pi = PendingIntent.getActivity(ctx, 9, go, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            nm.notify(NOTIF_ID, new NotificationCompat.Builder(ctx, CHANNEL_ID).setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(ui_text.t(n[0])).setContentText(ui_text.t(n[1]))
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(ui_text.t(n[1])))
                    .setSilent(true).setAutoCancel(true).setContentIntent(pi).build());
        } catch (RuntimeException e) {
            Log.d(TAG, "tap notice not shown: " + e.getClass().getSimpleName());
        }
    }

    static void cancel(Context ctx) {
        try {
            ((NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(NOTIF_ID);
        } catch (RuntimeException e) {
            Log.d(TAG, "tap notice not removed: " + e.getClass().getSimpleName());
        }
    }
}
