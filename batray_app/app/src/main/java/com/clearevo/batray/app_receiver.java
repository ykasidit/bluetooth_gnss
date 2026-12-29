package com.clearevo.batray;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import com.clearevo.libbluetooth_gnss_service.Log;

/** Starts the watch again after a restart of the phone, an update of the app, and every 15 min when something ended it;
 *  and "Exit app" of the notification. */
public final class app_receiver extends BroadcastReceiver {
    static final String EXIT = "com.clearevo.batray.EXIT", KEEP = "com.clearevo.batray.KEEP";

    @Override
    public void onReceive(Context c, Intent i) {
        final String a = String.valueOf(i.getAction());
        if (a.equals(EXIT))
            exit(c);
        else if (a.equals(Intent.ACTION_BOOT_COMPLETED) && !store.auto_start(c.getFilesDir()))
            Log.d("watch", "watch: the phone restarted; starting by itself is switched off");
        else if (a.equals(KEEP) || a.equals(Intent.ACTION_BOOT_COMPLETED) || a.equals(Intent.ACTION_MY_PACKAGE_REPLACED))
            watch_service.start(c, a.substring(a.lastIndexOf('.') + 1));
    }

    private static PendingIntent keeper(Context c) {
        return PendingIntent.getBroadcast(c, 2, new Intent(c, app_receiver.class).setAction(KEEP), PendingIntent.FLAG_IMMUTABLE);
    }

    static void keep(Context c) {
        final AlarmManager m = c.getSystemService(AlarmManager.class);
        if (m != null)
            m.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_FIFTEEN_MINUTES, AlarmManager.INTERVAL_FIFTEEN_MINUTES, keeper(c));
    }

    /** The person ends it: nothing starts it again until they do. */
    static void exit(Context c) {
        Log.d("watch", "watch: ended by the person");
        store.update(c.getFilesDir(), (s) -> s.put("watch", false));
        final AlarmManager m = c.getSystemService(AlarmManager.class);
        if (m != null)
            m.cancel(keeper(c));
        c.stopService(new Intent(c, watch_service.class));
        c.getSystemService(NotificationManager.class).cancelAll();
        main_activity.close();
    }
}
