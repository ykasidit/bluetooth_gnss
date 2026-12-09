package com.clearevo.bluetooth_gnss;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.surface_rules;
import com.clearevo.libbluetooth_gnss_service.ui_text;

// Quick Settings tile (WP19): connect to the last receiver or disconnect, through MainActivity's
// bluetooth.CONNECT / bluetooth.DISCONNECT (Android 14+ starts a location service only from the
// app in front, so the tap opens it). Shell only: surface_rules decides.
public class quick_tile extends TileService {
    static final String TAG = "btgnss_tile";

    @Override
    public void onStartListening() {
        draw();
    }

    @Override
    public void onClick() {
        final String action;
        try {
            action = surface_shell.view_now(this).action;
        } catch (Throwable tr) {
            Log.repeat(TAG, "tile click " + tr.getClass().getSimpleName(), "tile: click failed (" + tr.getClass().getSimpleName() + ")");
            return;
        }
        Log.d(TAG, "tile: " + action);
        if (isLocked())
            unlockAndRun(() -> open(action));
        else
            open(action);
    }

    // the Intent form is the only one below Android 14; it runs only there (SDK_INT check)
    @SuppressWarnings("deprecation")
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    void open(String action) {
        final Intent i = surface_shell.intent_for(this, action);
        try {
            if (Build.VERSION.SDK_INT >= 34)
                startActivityAndCollapse(PendingIntent.getActivity(this, 7, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            else
                startActivityAndCollapse(i);
        } catch (Throwable tr) {
            Log.repeat(TAG, "tile open " + tr.getClass().getSimpleName(), "tile: could not open the app (" + tr.getClass().getSimpleName() + ")");
        }
    }

    void draw() {
        final Tile t = getQsTile();
        if (t == null)
            return;
        try {
            ui_text.load(this);
            final surface_rules.view v = surface_shell.view_now(this);
            t.setState(v.tile_state);
            t.setLabel(ui_text.t(v.label));
            if (Build.VERSION.SDK_INT >= 29)
                t.setSubtitle(surface_rules.shown(v));
            t.updateTile();
        } catch (Throwable tr) {
            Log.repeat(TAG, "tile draw " + tr.getClass().getSimpleName(), "tile: not drawn (" + tr.getClass().getSimpleName() + ")");
        }
    }
}
