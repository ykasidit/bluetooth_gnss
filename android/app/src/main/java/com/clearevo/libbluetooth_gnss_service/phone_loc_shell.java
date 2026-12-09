package com.clearevo.libbluetooth_gnss_service;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;

/**
 * Thin shell over LocationManager for "the phone's position" as the caster's GGA (WP14). The
 * callback only offers the fix to phone_fix (which refuses this app's own mock fixes); started
 * for a session whose corrections use the phone's position, stopped with its corrections.
 * Location times are on the elapsed-realtime clock (Location.getElapsedRealtimeNanos).
 */
final class phone_loc_shell implements LocationListener {
    static final String[] PROVIDERS = {LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER};
    static final long EVERY_MS = 5000;
    final phone_fix.state fixes;
    private final LocationManager lm;
    volatile boolean permitted = true;

    private phone_loc_shell(LocationManager lm, phone_fix.state fixes) {
        this.lm = lm;
        this.fixes = fixes;
    }

    static boolean is_mock(Location l) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            return l.isMock();
        return l.isFromMockProvider();
    }

    static void offer(phone_fix.state s, Location l) {
        if (l != null)
            phone_fix.offer(s, l.getLatitude(), l.getLongitude(), is_mock(l), l.getElapsedRealtimeNanos());
    }

    /** Never null: without the permission or LocationManager the shell only says so. */
    static phone_loc_shell start(Context ctx, Looper looper, phone_fix.state fixes) {
        final phone_loc_shell p = new phone_loc_shell((LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE), fixes);
        if (p.lm == null || (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED)) {
            p.permitted = false;
            return p;
        }
        for (String prov : PROVIDERS) {
            try {
                offer(fixes, p.lm.getLastKnownLocation(prov));
                p.lm.requestLocationUpdates(prov, EVERY_MS, 0f, p, looper);
            } catch (SecurityException e) {
                p.permitted = false;
            } catch (Throwable ignored) {
                // a provider this phone lacks (no GPS on some tablets): the other may still give one
            }
        }
        return p;
    }

    void stop() {
        try {
            if (lm != null)
                lm.removeUpdates(this);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onLocationChanged(Location l) {
        offer(fixes, l);
    }

    // API 26-29 call these (default methods only from API 30)
    @Override
    public void onStatusChanged(String provider, int status, Bundle extras) {
    }

    @Override
    public void onProviderEnabled(String provider) {
    }

    @Override
    public void onProviderDisabled(String provider) {
    }
}
