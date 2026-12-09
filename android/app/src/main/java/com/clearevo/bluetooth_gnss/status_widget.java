package com.clearevo.bluetooth_gnss;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.widget.RemoteViews;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.surface_rules;
import com.clearevo.libbluetooth_gnss_service.ui_text;

// Home-screen widget (WP19): connection state and fix type, redrawn only when they change
// (surface_shell.publish); no periodic update. A tap does what the tile does.
public class status_widget extends AppWidgetProvider {
    static final String TAG = "btgnss_widget";

    @Override
    public void onUpdate(Context ctx, AppWidgetManager m, int[] ids) {
        draw(ctx, m, ids);
    }

    /** Every placed widget; nothing at all when none is placed. Never throws. */
    static void update_all(Context ctx) {
        try {
            final AppWidgetManager m = AppWidgetManager.getInstance(ctx);
            if (m == null)
                return;
            final int[] ids = m.getAppWidgetIds(new ComponentName(ctx, status_widget.class));
            if (ids != null && ids.length > 0)
                draw(ctx, m, ids);
        } catch (Throwable tr) {
            Log.repeat(TAG, "widget update " + tr.getClass().getSimpleName(), "widget: not updated (" + tr.getClass().getSimpleName() + ")");
        }
    }

    static void draw(Context ctx, AppWidgetManager m, int[] ids) {
        try {
            ui_text.load(ctx);
            final surface_rules.view v = surface_shell.view_now(ctx);
            final RemoteViews r = new RemoteViews(ctx.getPackageName(), R.layout.status_widget);
            r.setTextViewText(R.id.widget_title, ui_text.t(v.label));
            r.setTextViewText(R.id.widget_text, surface_rules.shown(v));
            r.setImageViewResource(R.id.widget_dot, v.tile_state == surface_rules.TILE_ACTIVE ? R.drawable.widget_dot_on : R.drawable.widget_dot_off);
            final PendingIntent pi = PendingIntent.getActivity(ctx, 8, surface_shell.intent_for(ctx, v.action),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            r.setOnClickPendingIntent(R.id.widget_root, pi);
            m.updateAppWidget(ids, r);
        } catch (Throwable tr) {
            Log.repeat(TAG, "widget draw " + tr.getClass().getSimpleName(), "widget: not drawn (" + tr.getClass().getSimpleName() + ")");
        }
    }
}
