package com.clearevo.bluetooth_gnss;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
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

    // What was last drawn as a whole (surface_rules.view_key): the session's state is not all of
    // it - idle, the saved receiver and the experimental switches decide the text and the tap.
    // null in a new process: its first refresh redraws what a killed process left on the widget.
    static final AtomicReference<String> s_view = new AtomicReference<>(null);

    /** True when v differs from the last whole drawing (and is now the drawn one). */
    static boolean refresh_due(surface_rules.view v) {
        final String k = surface_rules.view_key(v);
        return !k.equals(s_view.getAndSet(k));
    }

    /**
     * Process start, and whenever something the idle drawing depends on changed (saved connect
     * settings, experimental switches): redraws only when the drawing differs. Never throws.
     */
    public static void refresh(Context ctx) {
        if (ctx == null)
            return;
        try {
            final surface_rules.snap s = now();
            if (!refresh_due(view_now(ctx)))
                return;
            s_shown.set(s.key());
            draw(ctx);
        } catch (Throwable tr) {
            Log.repeat(TAG, "refresh " + tr.getClass().getSimpleName(), "surface: not refreshed (" + tr.getClass().getSimpleName() + ")");
        }
    }

    /** From the service (any thread); never throws. */
    public static void publish(Context ctx, surface_rules.snap s) {
        if (ctx == null || !offer(s))
            return;
        try {
            s_view.set(surface_rules.view_key(view_now(ctx)));
        } catch (Throwable tr) {
            s_view.set(null); // unknown: the next refresh draws
        }
        draw(ctx);
    }

    static void draw(Context ctx) {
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
            // no file test first: a first Connect tap is still queued for the writer (R17-B2)
            a = Util.load_last_connect_args(ctx);
        } catch (Throwable tr) {
            a = null; // unreadable = nothing to connect to: the tap opens the app
        }
        final Object addr = a == null ? null : a.get(bluetooth_gnss_service.BT_ARG_BDADDR);
        final Object[] seen = addr instanceof String ? paired(ctx, (String) addr) : null;
        final String name = seen == null ? null : (String) seen[0];
        final boolean le = seen != null && (Boolean) seen[1];
        final surface_rules.last l = surface_rules.last_of(a, name, le);
        final boolean exp_ok = surface_rules.all_allowed(l, id -> experimental_store.allows(ctx, id));
        return surface_rules.view_of(now(), l, exp_ok);
    }

    /**
     * {name, LE-only} of the saved address as Android knows it, only with the permission to ask;
     * null otherwise (the saved scan name and the bt_le switch then decide).
     */
    static Object[] paired(Context ctx, String addr) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            return null;
        try {
            final BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
            if (ad == null || !BluetoothAdapter.checkBluetoothAddress(addr))
                return null;
            final BluetoothDevice dev = ad.getRemoteDevice(addr);
            return new Object[]{dev.getName(), dev.getType() == BluetoothDevice.DEVICE_TYPE_LE};
        } catch (SecurityException e) {
            return null; // permission taken back between the check and the call
        } catch (RuntimeException e) {
            return null; // no adapter on this device, or a stub on a JVM
        }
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
