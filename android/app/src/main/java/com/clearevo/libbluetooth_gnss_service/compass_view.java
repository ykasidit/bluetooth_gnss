package com.clearevo.libbluetooth_gnss_service;

/**
 * Where the top of the screen points, for the compass-oriented sky plot and the heading-up map
 * (WP15, both off by default). Pure: the rotation vector sensor's values and the display rotation
 * in, a magnetic azimuth out; the app adds the declination (Dart compass_logic.dart).
 * compass_ui_shell (MainActivity's event channel) is the shell.
 */
public final class compass_view {
    private compass_view() {
    }

    /** At most this often to the app, and only on a change of at least COMPASS_STEP_DEG. */
    public static final long COMPASS_EVERY_NS = 100_000_000L;
    public static final double COMPASS_STEP_DEG = 0.5;
    /** A change is sent at least this often anyway, so the app sees the sensor is alive. */
    public static final long COMPASS_ALIVE_NS = 2_000_000_000L;

    /**
     * Magnetic azimuth (degrees 0..360) of the screen's top edge when the phone lies flat, or of
     * the back camera's direction when it is held up (what the person faces); NaN when the
     * reading is not usable. [rotation_deg] is Display.getRotation() in degrees (0, 90, 180,
     * 270); the screen-up axis in device coordinates is SensorManager.remapCoordinateSystem's
     * table: 0 +Y, 90 -X, 180 -Y, 270 +X.
     */
    public static double screen_azimuth(float[] v, int rotation_deg) {
        if (v == null || v.length < 3)
            return Double.NaN;
        final double x = v[0], y = v[1], z = v[2];
        double w;
        if (v.length >= 4) {
            w = v[3];
        } else {
            final double ww = 1 - x * x - y * y - z * z;
            w = ww > 0 ? Math.sqrt(ww) : 0;
        }
        final double n = Math.sqrt(x * x + y * y + z * z + w * w);
        if (Double.isNaN(n) || n < 0.5 || n > 1.5)
            return Double.NaN;
        // as SensorManager.getRotationMatrixFromVector: device axes -> world (east, north, up)
        final double r00 = 1 - 2 * y * y - 2 * z * z, r01 = 2 * x * y - 2 * z * w;
        final double r10 = 2 * x * y + 2 * z * w, r11 = 1 - 2 * x * x - 2 * z * z;
        final double r02 = 2 * x * z + 2 * y * w, r12 = 2 * y * z - 2 * x * w;
        double ux, uy;
        switch (((rotation_deg % 360) + 360) % 360) {
            case 90: ux = -1; uy = 0; break;
            case 180: ux = 0; uy = -1; break;
            case 270: ux = 1; uy = 0; break;
            default: ux = 0; uy = 1;
        }
        final double ue = r00 * ux + r01 * uy, un = r10 * ux + r11 * uy; // screen-up, horizontal part
        final double be = -r02, bn = -r12; // the back of the phone, horizontal part
        final double hu = Math.hypot(ue, un), hb = Math.hypot(be, bn);
        if (Math.max(hu, hb) < 0.5)
            return Double.NaN;
        final double az = hb > hu ? Math.atan2(be, bn) : Math.atan2(ue, un);
        double d = Math.toDegrees(az) % 360;
        if (d < 0)
            d += 360;
        return d;
    }

    /** Smallest turn from a to b, degrees in -180..180. */
    public static double turn(double a, double b) {
        double d = (b - a) % 360;
        if (d > 180)
            d -= 360;
        if (d < -180)
            d += 360;
        return d;
    }

    /** Send this reading? NaN never; the first always; else after the interval, on a change. */
    public static boolean emit_due(double last_az, long last_ns, double az, long now_ns) {
        if (Double.isNaN(az))
            return false;
        if (Double.isNaN(last_az))
            return true;
        final long dt = now_ns - last_ns;
        if (dt < COMPASS_EVERY_NS && dt >= 0)
            return false;
        return Math.abs(turn(last_az, az)) >= COMPASS_STEP_DEG || dt >= COMPASS_ALIVE_NS || dt < 0;
    }
}
