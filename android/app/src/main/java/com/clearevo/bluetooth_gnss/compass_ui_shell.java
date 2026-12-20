package com.clearevo.bluetooth_gnss;

import android.app.Activity;
import android.content.Context;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.SystemClock;
import android.view.Display;
import android.view.Surface;

import com.clearevo.libbluetooth_gnss_service.compass_view;

import java.util.HashMap;
import java.util.Map;

/**
 * The phone's compass for the screen (WP15: compass-oriented sky plot, heading-up map; both off
 * by default). The rotation vector sensor runs only while the app listens and the activity is
 * started (app_calls calls pause at onPause / onStop, resume at onStart / onResume): a page that asks
 * while the screen is stopped gets the sensor at the next start, not before. The callback only decides (compass_view, pure) and
 * posts; nothing is logged per reading.
 */
final class compass_ui_shell implements SensorEventListener {
    private final Activity act;
    private final SensorManager sm;
    private app_sink sink;
    private boolean registered;
    private boolean paused = true; // until the activity starts
    private double last_az = Double.NaN;
    private long last_ns;

    compass_ui_shell(Activity act) {
        this.act = act;
        this.sm = (SensorManager) act.getSystemService(Context.SENSOR_SERVICE);
    }

    void listen(app_sink events) {
        sink = events;
        start();
    }

    void cancel() {
        sink = null;
        stop();
    }

    void pause() {
        paused = true;
        stop();
    }

    void resume() {
        paused = false;
        if (sink != null)
            start();
    }

    private void start() {
        if (registered || sink == null || paused)
            return;
        final Sensor s = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (s == null || !sm.registerListener(this, s, SensorManager.SENSOR_DELAY_UI)) {
            final Map<String, Object> m = new HashMap<>();
            m.put("none", true); // no rotation vector sensor: the app says so, once
            sink.success(m);
            return;
        }
        registered = true;
        last_az = Double.NaN;
    }

    private void stop() {
        if (!registered)
            return;
        registered = false;
        try {
            sm.unregisterListener(this);
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("deprecation") // getDefaultDisplay below API 30
    private int rotation_deg() {
        try {
            final Display d = Build.VERSION.SDK_INT >= 30 ? act.getDisplay() : act.getWindowManager().getDefaultDisplay();
            switch (d == null ? Surface.ROTATION_0 : d.getRotation()) {
                case Surface.ROTATION_90: return 90;
                case Surface.ROTATION_180: return 180;
                case Surface.ROTATION_270: return 270;
                default: return 0;
            }
        } catch (Throwable t) {
            return 0;
        }
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        final app_sink s = sink;
        if (s == null)
            return;
        final double az = compass_view.screen_azimuth(e.values, rotation_deg());
        final long now = SystemClock.elapsedRealtimeNanos();
        if (!compass_view.emit_due(last_az, last_ns, az, now))
            return;
        last_az = az;
        last_ns = now;
        final Map<String, Object> m = new HashMap<>();
        m.put("az_mag", az);
        m.put("acc", e.accuracy);
        s.success(m);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    /** Magnetic declination (east positive) at a position, NaN if not computable. */
    static double declination(double lat, double lon, double alt_m) {
        if (Double.isNaN(lat) || Double.isNaN(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180)
            return Double.NaN;
        try {
            return new GeomagneticField((float) lat, (float) lon, (float) (Double.isNaN(alt_m) ? 0 : alt_m), System.currentTimeMillis()).getDeclination();
        } catch (Throwable t) {
            return Double.NaN;
        }
    }
}
