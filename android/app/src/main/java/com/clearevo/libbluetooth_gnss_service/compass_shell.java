package com.clearevo.libbluetooth_gnss_service;

import android.content.Context;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;

/**
 * Thin shell over the phone's rotation vector sensor for "bearing from the compass when
 * stopped" (WP7, off by default). The callback only stores the newest reading; the decision is
 * mock_opts.bearing_pick. Started lazily by the fix path while the option is on, stopped by
 * close() and when the option goes off.
 */
final class compass_shell implements SensorEventListener {
    volatile double az_mag = Double.NaN;
    volatile long at_ns = 0;
    volatile int accuracy = 0;
    private final SensorManager sm;

    private compass_shell(SensorManager sm) {
        this.sm = sm;
    }

    /** null when the phone has no rotation vector sensor (the trace says so once). */
    static compass_shell start(Context ctx, Handler h) {
        final SensorManager sm = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        if (sm == null)
            return null;
        final Sensor s = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (s == null)
            return null;
        final compass_shell c = new compass_shell(sm);
        if (!sm.registerListener(c, s, SensorManager.SENSOR_DELAY_UI, h))
            return null;
        return c;
    }

    void stop() {
        try {
            sm.unregisterListener(this);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        az_mag = mock_opts.azimuth_from_rotation_vector(e.values);
        accuracy = e.accuracy;
        at_ns = System.nanoTime();
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int acc) {
        accuracy = acc;
    }

    /** Magnetic declination at the receiver's position (east positive), NaN if not computable. */
    static double declination(double lat, double lon, double alt_m, long time_ms) {
        try {
            return new GeomagneticField((float) lat, (float) lon, (float) (Double.isNaN(alt_m) ? 0 : alt_m), time_ms).getDeclination();
        } catch (Throwable t) {
            return Double.NaN;
        }
    }
}
