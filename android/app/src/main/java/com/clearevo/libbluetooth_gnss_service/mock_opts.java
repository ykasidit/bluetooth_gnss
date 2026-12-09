package com.clearevo.libbluetooth_gnss_service;

import java.util.Map;

/**
 * Mock location options (WP7, Dec 2026): send on/off, altitude reference, antenna height,
 * stationary hold, compass bearing when stopped. Pure: values in, decisions out; the service
 * (setMock) and compass_shell (the sensor) are the shells.
 */
public final class mock_opts {
    private mock_opts() {
    }

    public static final String ARG_SEND = "mock_send";
    public static final String ARG_ALT_REF = "mock_alt_ref";
    public static final String ARG_ANTENNA_H = "mock_antenna_height_m";
    public static final String ARG_HOLD_KMH = "mock_hold_kmh";
    public static final String ARG_COMPASS = "mock_compass_bearing";
    public static final String ARG_COURSE_FILTER = "mock_course_filter";

    public static final String ALT_ELLIPSOIDAL = "ellipsoidal"; // WGS84: what Android's Location.getAltitude() means
    public static final String ALT_MSL = "msl"; // mean sea level as the receiver reports it (GGA field 9)
    // WP18: ellipsoidal height minus the imported geoid model (geoid_grid), else the receiver's MSL
    public static final String ALT_MODEL = "geoid_model";

    public static final double ANTENNA_H_MAX_M = 100; // more is a typo, not a pole
    public static final int[] HOLD_KMH = {1, 2, 3, 5}; // 0 = off
    public static final long HOLD_GAP_NS = 5_000_000_000L; // no fix this long: the next one starts fresh
    public static final double HOLD_RELEASE_M = 10; // drifted this far below the speed: re-anchored there
    public static final long COMPASS_FRESH_NS = 1_000_000_000L;

    /** One set of options; immutable. */
    public static final class opts {
        public final boolean send;
        public final String alt_ref;
        public final double antenna_h_m;
        public final int hold_kmh;
        public final boolean compass;
        public final int course_filter; // 0 = off, 1..COURSE_FILTER_MAX = stronger smoothing

        opts(boolean send, String alt_ref, double antenna_h_m, int hold_kmh, boolean compass, int course_filter) {
            this.send = send;
            this.alt_ref = alt_ref;
            this.antenna_h_m = antenna_h_m;
            this.hold_kmh = hold_kmh;
            this.compass = compass;
            this.course_filter = course_filter;
        }
    }

    /** The behaviour before these options existed. */
    public static final opts DEFAULTS = new opts(true, ALT_ELLIPSOIDAL, 0, 0, false, 0);

    public static opts or_default(opts o) {
        return o == null ? DEFAULTS : o;
    }

    /** From connect / live args (Dart: Boolean, Double, String; Tasker: strings). Bad values = default. */
    public static opts from_args(Map<String, Object> a) {
        if (a == null)
            return DEFAULTS;
        return new opts(bool(a.get(ARG_SEND), true), alt_ref(a.get(ARG_ALT_REF)), antenna_h(a.get(ARG_ANTENNA_H)),
                hold_kmh(a.get(ARG_HOLD_KMH)), bool(a.get(ARG_COMPASS), false), course_filter(a.get(ARG_COURSE_FILTER)));
    }

    static boolean bool(Object v, boolean dflt) {
        if (v instanceof Boolean)
            return (Boolean) v;
        if (v instanceof String) {
            final String s = ((String) v).trim();
            if (s.equalsIgnoreCase("true"))
                return true;
            if (s.equalsIgnoreCase("false"))
                return false;
        }
        return dflt;
    }

    static double num(Object v) {
        if (v instanceof Number)
            return ((Number) v).doubleValue();
        if (v instanceof String) {
            try {
                return Double.parseDouble(((String) v).trim());
            } catch (NumberFormatException e) {
                return Double.NaN;
            }
        }
        return Double.NaN;
    }

    public static String alt_ref(Object v) {
        final String s = v instanceof String ? ((String) v).trim() : "";
        return ALT_MSL.equals(s) || ALT_MODEL.equals(s) ? s : ALT_ELLIPSOIDAL;
    }

    /** 0..ANTENNA_H_MAX_M; anything else (negative, NaN, a typo) is 0 = none. */
    public static double antenna_h(Object v) {
        final double d = num(v);
        return Double.isNaN(d) || Double.isInfinite(d) || d < 0 || d > ANTENNA_H_MAX_M ? 0 : d;
    }

    /** One of HOLD_KMH, else 0 (off). */
    public static int hold_kmh(Object v) {
        final double d = num(v);
        for (int k : HOLD_KMH) {
            if (d == k)
                return k;
        }
        return 0;
    }

    /** For the trace: no typed number (the antenna height is only "set"). */
    public static String for_log(opts o) {
        return "send " + (o.send ? "on" : "off") + ", altitude " + o.alt_ref + ", antenna height " + (o.antenna_h_m > 0 ? "set" : "none")
                + ", hold " + (o.hold_kmh > 0 ? "below " + o.hold_kmh + " km/h" : "off") + ", compass bearing " + (o.compass ? "on" : "off")
                + ", course filter " + (o.course_filter > 0 ? Integer.toString(o.course_filter) : "off");
    }

    // ---- course low-pass filter (WP14, as Drogger's "COG low pass filter" 1-5; off by default) ----

    public static final int COURSE_FILTER_MAX = 5;
    public static final long COURSE_GAP_NS = 5_000_000_000L; // no moving fix this long: start again

    /** 0..COURSE_FILTER_MAX; anything else is 0 (off). */
    public static int course_filter(Object v) {
        final double d = num(v);
        return Double.isNaN(d) || d != Math.floor(d) || d < 0 || d > COURSE_FILTER_MAX ? 0 : (int) d;
    }

    /** Weight of a new course: level 1 = 1/2 ... level 5 = 1/6 (an exponential moving average). */
    public static double course_alpha(int level) {
        return level <= 0 ? 1 : 1.0 / (level + 1);
    }

    /** Filter state for one session; mutated only by course_step (one writer: the fix path). */
    public static final class course {
        double x, y; // the mean direction as a unit vector (east, north)
        long t_ns;
        boolean on;
    }

    /**
     * One fix: the course sent. Averaged as a direction vector, so 359 and 1 give 0, never 180.
     * A course that is not sent (NaN: stopped or slower than the bearing gate), the option off,
     * or a gap over COURSE_GAP_NS restarts the mean at the next course.
     */
    public static double course_step(course s, double c, int level, long now_ns) {
        if (level <= 0 || Double.isNaN(c) || Double.isInfinite(c)) {
            s.on = false;
            return c;
        }
        final double r = Math.toRadians(c);
        final double ex = Math.sin(r), ny = Math.cos(r);
        if (!s.on || now_ns - s.t_ns > COURSE_GAP_NS || now_ns < s.t_ns) {
            s.x = ex;
            s.y = ny;
        } else {
            final double a = course_alpha(level);
            s.x += a * (ex - s.x);
            s.y += a * (ny - s.y);
            if (Math.hypot(s.x, s.y) < 1e-9) { // exactly opposite: take the new one
                s.x = ex;
                s.y = ny;
            }
        }
        s.on = true;
        s.t_ns = now_ns;
        return norm360(Math.toDegrees(Math.atan2(s.x, s.y)));
    }

    // ---- altitude ----

    /** True when the ellipsoidal height is sent: chosen and the receiver gave its geoid separation. */
    public static boolean alt_is_ellipsoidal(Map<String, Object> p, String ref) {
        return (ALT_ELLIPSOIDAL.equals(ref) || ALT_MODEL.equals(ref)) && p.get("ellipsoidal_height") instanceof Number;
    }

    /** Altitude sent: minus the antenna height; unknown stays unknown. */
    public static double alt_sent(double alt, double antenna_h_m, double test_offset_m) {
        if (Double.isNaN(alt) || Double.isInfinite(alt))
            return Double.NaN;
        return alt - antenna_h_m + test_offset_m;
    }

    // ---- stationary hold ----

    /** Hold state for one session; mutated only by hold_step (one writer: the fix path). */
    public static final class hold {
        double lat = Double.NaN, lon = Double.NaN;
        long t_ns = 0;
        boolean on = false;
    }

    static double dist_m(double lat1, double lon1, double lat2, double lon2) {
        final double k = 111_320.0;
        final double dy = (lat2 - lat1) * k;
        final double dx = (lon2 - lon1) * k * Math.cos(Math.toRadians((lat1 + lat2) / 2));
        return Math.sqrt(dx * dx + dy * dy);
    }

    /**
     * One fix: true = send the anchor (s.lat, s.lon) instead of the live position. Below the
     * speed the first position is the anchor; above it, unknown speed, a fix gap over
     * HOLD_GAP_NS or the option off: released. A drift over HOLD_RELEASE_M moves the anchor
     * to the live position (a slow walk is not frozen for ever).
     */
    public static boolean hold_step(hold s, double lat, double lon, double speed_m_s, int below_kmh, long now_ns) {
        final boolean gap = s.on && now_ns - s.t_ns > HOLD_GAP_NS;
        s.t_ns = now_ns;
        if (below_kmh <= 0 || Double.isNaN(speed_m_s) || Double.isInfinite(speed_m_s) || speed_m_s < 0
                || speed_m_s * 3.6 >= below_kmh || Double.isNaN(lat) || Double.isNaN(lon)) {
            s.on = false;
            return false;
        }
        if (!s.on || gap || dist_m(s.lat, s.lon, lat, lon) > HOLD_RELEASE_M) {
            s.lat = lat;
            s.lon = lon;
            s.on = true;
        }
        return true;
    }

    // ---- compass bearing ----

    /**
     * Rotation vector (TYPE_ROTATION_VECTOR values: x, y, z[, w]) -> the azimuth in degrees from
     * magnetic north of the direction the phone faces: its back when it stands up (a car mount),
     * its top when it lies flat. NaN for a bad vector or a phone on its side.
     */
    public static double azimuth_from_rotation_vector(float[] v) {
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
        final double r01 = 2 * x * y - 2 * z * w, r11 = 1 - 2 * x * x - 2 * z * z;
        final double r02 = 2 * x * z + 2 * y * w, r12 = 2 * y * z - 2 * x * w;
        final double hy = Math.hypot(r01, r11), hb = Math.hypot(r02, r12);
        if (Math.max(hy, hb) < 0.5)
            return Double.NaN;
        final double az = hb >= hy ? Math.atan2(-r02, -r12) : Math.atan2(r01, r11);
        return norm360(Math.toDegrees(az));
    }

    static double norm360(double d) {
        final double r = d % 360;
        return r < 0 ? r + 360 : r;
    }

    /** A compass reading usable now: fresh, not marked unreliable by the sensor. */
    public static boolean compass_fresh(double az, long at_ns, int accuracy, long now_ns) {
        return !Double.isNaN(az) && at_ns != 0 && now_ns - at_ns >= 0 && now_ns - at_ns <= COMPASS_FRESH_NS && accuracy > 0;
    }

    public static final String BEARING_COURSE = "course";
    public static final String BEARING_COMPASS = "compass";

    /**
     * Bearing sent: the receiver's course while moving (bluetooth_gnss_service.mock_bearing_for),
     * else the compass (true north: magnetic + declination) when on and fresh, else none (NaN).
     * Returns {bearing, 0 = none / 1 = course / 2 = compass}.
     */
    public static double[] bearing_pick(double moving_course, boolean compass_on, boolean fresh, double az_mag, double declination) {
        if (!Double.isNaN(moving_course))
            return new double[]{moving_course, 1};
        if (!compass_on || !fresh || Double.isNaN(az_mag) || Double.isNaN(declination) || Double.isInfinite(declination))
            return new double[]{Double.NaN, 0};
        return new double[]{norm360(az_mag + declination), 2};
    }

    public static String bearing_src(double kind) {
        return kind == 1 ? BEARING_COURSE : kind == 2 ? BEARING_COMPASS : null;
    }
}
