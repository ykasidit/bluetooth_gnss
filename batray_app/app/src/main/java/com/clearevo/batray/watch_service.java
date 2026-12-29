package com.clearevo.batray;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import com.clearevo.libbluetooth_gnss_service.Log;

import org.jspecify.annotations.Nullable;

import java.util.concurrent.atomic.AtomicReference;

/** The foreground service that keeps the watch running with the screen off: the notification, the locks, the start. */
public final class watch_service extends Service implements watcher.shell {
    static final String CH_WATCH = "watch", CH_ALERT = "alert", CH_URGENT = "urgent";
    static final int ID_WATCH = 1, ID_REFUSED = 2, ID_ALERT = 10;
    static final AtomicReference<@Nullable watcher> running = new AtomicReference<>(null);

    private volatile String lang = "en";
    private @Nullable watcher w;                   // main thread only
    private PowerManager.@Nullable WakeLock cpu;
    private WifiManager.@Nullable WifiLock wifi;

    private final BroadcastReceiver bluetooth = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            final watcher x = w;
            if (x != null && i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_ON)
                x.bluetooth_on();
        }
    };

    /** Starts the watch when it is wanted; says so when Android refuses (from the background, on newer phones). */
    static boolean start(Context c, String why) {
        if (!store.watching(c.getFilesDir()) || running.get() != null)
            return true;
        Log.d("watch", "watch: start (" + why + ")");
        try {
            ContextCompat.startForegroundService(c, new Intent(c, watch_service.class));
            return true;
        } catch (RuntimeException e) { // ForegroundServiceStartNotAllowedException and its kin
            Log.repeat("watch", "start refused", "watch: Android refused the start (" + e.getClass().getSimpleName() + ")");
            refused(c);
            return false;
        }
    }

    /** The app's own settings' language; the settings are read, so not in a loop. */
    static String lang(Context c) {
        return watcher.language(store.load(c.getFilesDir()));
    }

    static void channels(Context c, String lang) {
        final NotificationManager m = c.getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel(CH_WATCH, core.say("ch_watch", lang), NotificationManager.IMPORTANCE_LOW)); // again = the new name
        m.createNotificationChannel(new NotificationChannel(CH_ALERT, core.say("ch_alert", lang), NotificationManager.IMPORTANCE_DEFAULT));
        m.createNotificationChannel(new NotificationChannel(CH_URGENT, core.say("ch_urgent", lang), NotificationManager.IMPORTANCE_HIGH));
    }

    static PendingIntent open_app(Context c) {
        return PendingIntent.getActivity(c, 0, new Intent(c, main_activity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
    }

    static void refused(Context c) {
        final String lang = lang(c);
        channels(c, lang);
        post(c, ID_REFUSED, new NotificationCompat.Builder(c, CH_URGENT).setSmallIcon(R.drawable.ic_ray).setContentTitle(core.say("refused_title", lang))
                .setContentText(core.say("refused", lang)).setContentIntent(open_app(c)).setAutoCancel(true).build());
    }

    static void post(Context c, int id, Notification n) {
        try {
            c.getSystemService(NotificationManager.class).notify(id, n);
        } catch (RuntimeException e) {
            Log.repeat("watch", "notify", "watch: a notification was refused (" + e.getClass().getSimpleName() + ")");
        }
    }

    private Notification note(String title, String text) {
        final PendingIntent exit = PendingIntent.getBroadcast(this, 1, new Intent(this, app_receiver.class).setAction(app_receiver.EXIT), PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CH_WATCH).setSmallIcon(R.drawable.ic_ray).setContentTitle(title).setContentText(text.replace('\n', ';'))
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open_app(this)).setOngoing(true).setOnlyAlertOnce(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).addAction(0, core.say("exit", lang), exit).build();
    }

    @Override
    public @Nullable IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(@Nullable Intent i, int flags, int id) {
        lang = lang(this);
        channels(this, lang);
        try {
            ServiceCompat.startForeground(this, ID_WATCH, note("BatRay", core.say("starting", lang)), Build.VERSION.SDK_INT >= 29 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE : 0);
        } catch (RuntimeException e) { // no Nearby devices permission, or not from the background
            Log.repeat("watch", "foreground refused", "watch: Android refused to keep it running (" + e.getClass().getSimpleName() + ")");
            refused(this);
            if (w == null)
                stopSelf();
            return START_NOT_STICKY;
        }
        if (!store.watching(getFilesDir())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (w == null)
            begin();
        return START_STICKY;
    }

    @SuppressLint("WakelockTimeout") // for as long as the person has it watch: that is the app's whole job
    private void begin() {
        getSystemService(NotificationManager.class).cancel(ID_REFUSED);
        final PowerManager pm = getSystemService(PowerManager.class);
        final PowerManager.WakeLock c = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "batray:watch");
        c.setReferenceCounted(false);
        c.acquire();
        cpu = c;
        final WifiManager wm = getApplicationContext().getSystemService(WifiManager.class);
        if (wm != null) {
            @SuppressWarnings("deprecation") // the one mode that holds with the screen off
            final WifiManager.WifiLock l = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "batray:share");
            l.setReferenceCounted(false);
            l.acquire();
            wifi = l;
        }
        ContextCompat.registerReceiver(this, bluetooth, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED);
        relay.chip = phone_proof::make;
        final watcher x = new watcher(getApplicationContext(), this);
        w = x;
        running.set(x);
        x.thread.start();
        app_receiver.keep(this);
        Log.d("watch", "watch: running");
    }

    @Override
    public void onDestroy() {
        final watcher x = w;
        w = null;
        if (x != null) {
            running.compareAndSet(x, null);
            x.end();
            unregisterReceiver(bluetooth);
        }
        if (cpu != null)
            cpu.release();
        if (wifi != null)
            wifi.release();
        Log.d("watch", "watch: the service ended");
        super.onDestroy();
    }

    @Override
    public void show(String title, String text) {
        if (running.get() != null)
            post(this, ID_WATCH, note(title, text));
    }

    @Override
    public void language(String l) {
        lang = l;
        channels(this, l);
    }

    @Override
    public void alert(String key, String title, String text, boolean urgent) {
        notify_alert(this, key, title, text, urgent);
    }

    static void notify_alert(Context c, String key, String title, String text, boolean urgent) {
        final int id = ID_ALERT + Math.floorMod(key.hashCode(), 100_000);
        post(c, id, new NotificationCompat.Builder(c, urgent ? CH_URGENT : CH_ALERT).setSmallIcon(R.drawable.ic_ray).setContentTitle(title).setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open_app(c)).setAutoCancel(true).setWhen(System.currentTimeMillis()).setShowWhen(true).build());
    }
}
