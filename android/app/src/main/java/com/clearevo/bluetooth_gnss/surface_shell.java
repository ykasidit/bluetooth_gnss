package com.clearevo.bluetooth_gnss;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.service.quicksettings.TileService;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.experimental_store;
import com.clearevo.libbluetooth_gnss_service.surface_rules;

import java.util.HashMap;
import java.util.concurrent.atomic.AtomicReference;

// The tile and the widget (WP19), the thin shell: the service offers its state at each
// notification change, and only a change of what is shown redraws (surface_rules.changed).
public final class surface_shell {
    private surface_shell() {
    }

    static final String TAG = "btgnss_surface";
    static final AtomicReference<String> s_shown = new AtomicReference<>(null);

    /** True when s differs from what was last drawn (and is now the drawn one). */
    public static boolean offer(surface_rules.snap s) {
        final String k = (s == null ? surface_rules.NONE : s).key();
        return surface_rules.changed(s_shown.getAndSet(k), s);
    }

    /** From the service (any thread); never throws. */
    public static void publish(Context ctx, surface_rules.snap s) {
        if (ctx == null || !offer(s))
            return;
        try {
            TileService.requestListeningState(ctx, new ComponentName(ctx, quick_tile.class));
        } catch (Throwable tr) {
            Log.repeat(TAG, "tile request " + tr.getClass().getSimpleName(), "surface: tile not told (" + tr.getClass().getSimpleName() + ")");
        }
        status_widget.update_all(ctx);
    }

    /** The running session's state now, or idle without a service. */
    public static surface_rules.snap now() {
        final bluetooth_gnss_service s = bluetooth_gnss_service.curInstance;
        return s == null ? surface_rules.NONE : s.surface_snap();
    }

    /** What the tile or widget shows and does now. */
    public static surface_rules.view view_now(Context ctx) {
        HashMap<String, Object> a = null;
        try {
            if (Util.get_connect_args_file(ctx).isFile())
                a = Util.load_last_connect_args(ctx);
        } catch (Throwable tr) {
            a = null; // unreadable = nothing to connect to: the tap opens the app
        }
        final surface_rules.last l = surface_rules.last_of(a);
        final boolean exp_ok = l.feature == null || experimental_store.allows(ctx, l.feature);
        return surface_rules.view_of(now(), l, exp_ok);
    }

    /** The activity intent for an action: the same paths as Tasker and the notification. */
    public static Intent intent_for(Context ctx, String action) {
        final Intent i = new Intent(ctx, MainActivity.class);
        if (surface_rules.ACT_CONNECT.equals(action))
            i.setAction("bluetooth.CONNECT");
        else if (surface_rules.ACT_DISCONNECT.equals(action))
            i.setAction("bluetooth.DISCONNECT");
        else
            i.setAction(Intent.ACTION_MAIN);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }
}
