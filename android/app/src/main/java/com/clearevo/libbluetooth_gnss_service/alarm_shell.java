package com.clearevo.libbluetooth_gnss_service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.VibrationEffect;
import android.os.Vibrator;

import androidx.core.app.NotificationCompat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static android.app.PendingIntent.FLAG_IMMUTABLE;

/**
 * Alarms, the Android side: reads the service's facts into alarm_rules.inputs once a second (from
 * the watch loop, never a UI timer), then writes the lines, plays the tone, vibrates and posts the
 * alarm notification on its own channel. Never throws (tests build the service without a context).
 */
public final class alarm_shell {
    private alarm_shell() {
    }

    static final String TAG = "btgnss_alarm";
    public static final String CHANNEL_ID = "BLUETOOTH_GNSS_ALARMS";
    static final int NOTIF_ID = 4; // 1 = the session, 3 = "open the app"
    static final int TONE_MS = 1000;
    static final long[] VIBRATION = {0, 400, 200, 400};
    static final long CLEARED_SHOWN_MS = 10 * 60 * 1000L; // a "cleared" notification goes after 10 min

    /** The watch loop's alarm state and the tone generator it owns. */
    public static final class loop {
        final alarm_rules.state st = new alarm_rules.state();
        ToneGenerator tone;
        boolean tone_failed, vibrate_failed, notify_failed;
    }

    /** The facts of this tick, read from the service. */
    static alarm_rules.inputs inputs(bluetooth_gnss_service s, long now_ns) {
        final long up = s.m_link_up_ns;
        boolean live = false;
        try {
            live = s.session_live();
        } catch (Throwable ignored) {
        }
        boolean ntrip_up = false;
        double last_data = Double.NaN;
        try {
            ntrip_up = s.is_ntrip_connected();
            final ntrip_stats st = s.m_ntrip_stats;
            if (st != null) {
                final Object v = ntrip_stats.snapshot(st, now_ns).get("last_data_s");
                if (v instanceof Number)
                    last_data = ((Number) v).doubleValue();
            }
        } catch (Throwable ignored) {
        }
        return new alarm_rules.inputs(now_ns, s.m_alarm_session, s.m_alarm_stop, s.m_alarm_silence, up != 0, up, live,
                s.m_link_lost && !live && up == 0, s.m_alarm_pos_ns, s.m_all_ntrip_params_specified && !s.m_disable_ntrip, ntrip_up,
                last_data, s.m_alarm_vals);
    }

    /** One tick: decide, then act. */
    public static void tick(bluetooth_gnss_service s, loop l, long now_ns) {
        final alarm_rules.cfg c = s.m_alarm_cfg;
        final alarm_rules.outcome o = alarm_rules.step(l.st, c, inputs(s, now_ns));
        for (String line : o.lines)
            bluetooth_gnss_service.log(TAG, line);
        s.m_alarm_view = o.view;
        s.m_alarm_silenced = alarm_rules.silenced(l.st);
        if (c == null)
            return;
        Context ctx = null;
        try {
            ctx = s.getApplicationContext();
        } catch (Throwable ignored) {
        }
        if (ctx == null)
            return;
        if (o.alert && c.sound)
            tone(l);
        if (o.alert && c.vibrate)
            vibrate(l, ctx);
        if (o.changed)
            notice(l, s, ctx, c, o, now_ns);
    }

    static void tone(loop l) {
        try {
            if (l.tone == null)
                l.tone = new ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME);
            if (l.tone.startTone(ToneGenerator.TONE_CDMA_HIGH_L, TONE_MS)) {
                if (l.tone_failed)
                    bluetooth_gnss_service.log(TAG, "alarm: the tone plays again");
                l.tone_failed = false;
                return;
            }
            tone_drop(l, "not started");
        } catch (Throwable tr) {
            tone_drop(l, tr.getClass().getSimpleName());
        }
    }

    // a generator that did not start is not kept for the service's life: the next alert builds
    // a new one (R2-C4); told once per change
    static void tone_drop(loop l, String why) {
        try {
            if (l.tone != null)
                l.tone.release();
        } catch (Throwable ignored) {
        }
        l.tone = null;
        if (!l.tone_failed)
            bluetooth_gnss_service.log(TAG, "alarm: the tone could not play: " + why + " (tried again at each alert)");
        l.tone_failed = true;
    }

    static void vibrate(loop l, Context ctx) {
        try {
            final Vibrator v = ctx.getSystemService(Vibrator.class);
            if (v != null && v.hasVibrator())
                v.vibrate(VibrationEffect.createWaveform(VIBRATION, -1));
        } catch (Throwable tr) {
            if (!l.vibrate_failed)
                bluetooth_gnss_service.log(TAG, "alarm: could not vibrate: " + tr.getClass().getSimpleName());
            l.vibrate_failed = true;
        }
    }

    static NotificationManager channel(Context ctx) {
        final NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        final NotificationChannel ch = new NotificationChannel(CHANNEL_ID, ui_text.t("Alarms"), NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription(ui_text.t("Alarms set in Settings > Alarms. Sound and vibration are played by the app as set there."));
        ch.setSound(null, null); // the app plays its own tone, so "repeat while it lasts" works
        ch.enableVibration(false);
        nm.createNotificationChannel(ch);
        return nm;
    }

    static void notice(loop l, bluetooth_gnss_service s, Context ctx, alarm_rules.cfg c, alarm_rules.outcome o, long now_ns) {
        try {
            final NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            final String[] n = alarm_rules.notice(o.view, now_ns, System.currentTimeMillis(), java.time.ZoneId.systemDefault(),
                    alarm_rules.silenced(l.st));
            if (!c.notify || n == null && (o.ended == null || o.quiet_end)) {
                nm.cancel(NOTIF_ID);
                return;
            }
            final Intent tap = new Intent(ctx, s.m_target_activity_class);
            final PendingIntent pi = PendingIntent.getActivity(ctx, 4, tap, FLAG_IMMUTABLE);
            final NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL_ID)
                    .setSmallIcon(s.m_icon_id)
                    .setContentIntent(pi)
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true);
            if (n != null) {
                b.setContentTitle(ui_text.t(n[0])).setContentText(ui_text.alarm_text(n[1])).setOnlyAlertOnce(!o.alert);
            } else {
                b.setContentTitle(ui_text.t("Alarm cleared")).setContentText(ui_text.t(o.ended)).setOnlyAlertOnce(true).setTimeoutAfter(CLEARED_SHOWN_MS);
            }
            channel(ctx).notify(NOTIF_ID, b.build());
        } catch (Throwable tr) {
            if (!l.notify_failed)
                bluetooth_gnss_service.log(TAG, "alarm: notification failed: " + tr.getClass().getSimpleName());
            l.notify_failed = true;
        }
    }

    /** The watch loop ends (service destroyed): no tone left playing, no alarm notification left. */
    public static void end(bluetooth_gnss_service s, loop l) {
        try {
            if (l.tone != null)
                l.tone.release();
        } catch (Throwable ignored) {
        }
        l.tone = null;
        s.m_alarm_view = null;
        try {
            ((NotificationManager) s.getApplicationContext().getSystemService(Context.NOTIFICATION_SERVICE)).cancel(NOTIF_ID);
        } catch (Throwable ignored) {
        }
    }

    /** For the app every 2 s: the alarms shown now (writes nothing to the trace). */
    public static HashMap<String, Object> status(bluetooth_gnss_service s) {
        final HashMap<String, Object> m = new HashMap<>();
        final List<alarm_rules.item> v = s == null ? null : s.m_alarm_view;
        final ArrayList<Object> list = new ArrayList<>();
        if (v != null) {
            final long now_ns = System.nanoTime(), now_ms = System.currentTimeMillis();
            for (alarm_rules.item i : v)
                list.add(item_map(i, now_ns, now_ms));
        }
        m.put("active", list);
        m.put("silenced", s != null && s.m_alarm_silenced);
        return m;
    }

    static Map<String, Object> item_map(alarm_rules.item i, long now_ns, long now_ms) {
        final HashMap<String, Object> m = new HashMap<>();
        m.put("id", i.id);
        m.put("text", i.text);
        m.put("since_ms", alarm_rules.wall_ms(i.since_ns, now_ns, now_ms));
        m.put("flaps", i.flaps);
        m.put("flapping", i.flapping);
        return m;
    }
}
