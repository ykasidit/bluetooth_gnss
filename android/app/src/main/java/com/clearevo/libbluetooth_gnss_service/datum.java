package com.clearevo.libbluetooth_gnss_service;

import java.util.Locale;
import java.util.Map;

/**
 * Datum transformation of the position sent to other apps (WP18, opt-in). Pure maths: geodetic
 * <-> geocentric on an ellipsoid and a 7-parameter Helmert transformation, time-dependent (14
 * parameters) for the ITRF -> ETRF presets. Android documents Location as WGS84, so this is off
 * by default, confirmed by the person and bannered while on; the recording keeps the receiver's
 * position.
 *
 * Formula (IERS Conventions 2010 ch. 4, as EUREF TN1 eq. 1, "position vector" rotations):
 *   X_B = X_A + T + D X_A + R X_A,  R = [[0, -Rz, Ry], [Rz, 0, -Rx], [-Ry, Rx, 0]]
 * each parameter P(t) = P(t0) + Pdot (t - t0). The "coordinate frame" convention (EPSG 9607)
 * is the same with the rotations negated.
 *
 * Sources: EUREF Technical Note 1 (Altamimi, version of 4 March 2024, etrs89.ign.fr), Tables
 * 2-4 rows "ITRF2020" (epoch 2015.0) and Appendix B examples; Ordnance Survey "A guide to
 * coordinate systems in Great Britain", ETRS89 -> OSGB36 Helmert parameters and its Appendix
 * worked example; ellipsoids as the EPSG registry (7019 GRS 1980, 7030 WGS 84, 7001 Airy 1830,
 * 7004 Bessel 1841, 7008 Clarke 1866, 7022 International 1924, 7024 Krassowsky 1940).
 */
public final class datum {
    private datum() {
    }

    public static final String ARG = "mock_datum";
    public static final String ARG_CUSTOM = "mock_datum_custom";

    static final double MAS = Math.PI / 180 / 3600 / 1000; // milliarcseconds -> radians
    static final double ARCSEC = Math.PI / 180 / 3600;

    public static final class ellipsoid {
        public final String id;
        public final double a, f;

        ellipsoid(String id, double a, double inv_f) {
            this.id = id;
            this.a = a;
            this.f = 1 / inv_f;
        }
    }

    public static final ellipsoid WGS84 = new ellipsoid("wgs84", 6378137.0, 298.257223563);
    public static final ellipsoid GRS80 = new ellipsoid("grs80", 6378137.0, 298.257222101);
    // Airy 1830: a 6377563.396, b 6356256.909 (EPSG 7001) -> 1/f 299.3249646
    public static final ellipsoid AIRY = new ellipsoid("airy", 6377563.396, 6377563.396 / (6377563.396 - 6356256.909));
    public static final ellipsoid BESSEL = new ellipsoid("bessel", 6377397.155, 299.1528128);
    // Clarke 1866: a 6378206.4, b 6356583.8 (EPSG 7008)
    public static final ellipsoid CLARKE1866 = new ellipsoid("clarke1866", 6378206.4, 6378206.4 / (6378206.4 - 6356583.8));
    public static final ellipsoid INTL1924 = new ellipsoid("intl1924", 6378388.0, 297.0);
    public static final ellipsoid KRASSOWSKY = new ellipsoid("krassowsky", 6378245.0, 298.3);
    public static final ellipsoid[] ELLIPSOIDS = {GRS80, WGS84, AIRY, BESSEL, CLARKE1866, INTL1924, KRASSOWSKY};

    static ellipsoid ellipsoid_of(String id) {
        for (ellipsoid e : ELLIPSOIDS) {
            if (e.id.equals(id))
                return e;
        }
        return null;
    }

    /** One transformation: values at t0 (m, unitless scale, radians) and their rates per year. */
    public static final class params {
        public final String id;
        public final double tx, ty, tz, d, rx, ry, rz;
        public final double dtx, dty, dtz, dd, drx, dry, drz;
        public final double t0; // decimal year; rates are 0 for a static transformation
        public final ellipsoid target;

        params(String id, double[] p7, double[] rates, double t0, ellipsoid target) {
            this.id = id;
            tx = p7[0];
            ty = p7[1];
            tz = p7[2];
            d = p7[3];
            rx = p7[4];
            ry = p7[5];
            rz = p7[6];
            dtx = rates[0];
            dty = rates[1];
            dtz = rates[2];
            dd = rates[3];
            drx = rates[4];
            dry = rates[5];
            drz = rates[6];
            this.t0 = t0;
            this.target = target;
        }
    }

    // EUREF TN1 tables: T in mm, D in 1e-9, R in mas
    static params tn1(String id, double t1, double t2, double t3, double dppb, double r1, double r2, double r3,
                      double dt1, double dt2, double dt3, double ddppb, double dr1, double dr2, double dr3) {
        return new params(id, new double[]{t1 / 1000, t2 / 1000, t3 / 1000, dppb * 1e-9, r1 * MAS, r2 * MAS, r3 * MAS},
                new double[]{dt1 / 1000, dt2 / 1000, dt3 / 1000, ddppb * 1e-9, dr1 * MAS, dr2 * MAS, dr3 * MAS}, 2015.0, GRS80);
    }

    static final double[] NO_RATES = new double[7];

    // the receiver's position is taken as ITRF2020 (current WGS 84 realizations are aligned with it)
    public static final params ETRF2020 = tn1("etrf2020", 0, 0, 0, 0, 2.236, 13.494, -19.578, 0, 0, 0, 0, 0.086, 0.519, -0.753);
    public static final params ETRF2014 = tn1("etrf2014", -1.4, -0.9, 1.4, -0.42, 2.210, 13.806, -20.020, 0, -0.1, 0.2, 0, 0.085, 0.531, -0.770);
    public static final params ETRF2000 = tn1("etrf2000", 53.8, 51.8, -82.2, 2.25, 2.106, 12.740, -20.592, 0.1, 0.0, -1.7, 0.11, 0.081, 0.490, -0.792);
    // OS guide: ETRS89 -> OSGB36, tx -446.448 ty +125.157 tz -542.060 m, s +20.4894 ppm,
    // rx -0.1502" ry -0.2470" rz -0.8421"; up to about 3.5 m off (OS: OSTN15 is the standard)
    public static final params OSGB36 = new params("osgb36",
            new double[]{-446.448, 125.157, -542.060, 20.4894e-6, -0.1502 * ARCSEC, -0.2470 * ARCSEC, -0.8421 * ARCSEC}, NO_RATES, 2015.0, AIRY);
    public static final params[] PRESETS = {ETRF2000, ETRF2014, ETRF2020, OSGB36};

    public static final double MAX_T_M = 10_000; // more is a typo, not a datum shift
    public static final double MAX_R_ARCSEC = 100;
    public static final double MAX_S_PPM = 1000;

    /**
     * Custom parameters "tx,ty,tz,rx,ry,rz,s,conv,ellipsoid": metres, arcseconds, ppm, "pv"
     * (position vector) or "cf" (coordinate frame), an ELLIPSOIDS id. null when anything is
     * missing, not a number or out of range: the transformation is then off.
     */
    public static params custom(String s) {
        if (s == null)
            return null;
        final String[] f = s.split(",", -1);
        if (f.length != 9)
            return null;
        final double[] v = new double[7];
        for (int i = 0; i < 7; i++) {
            try {
                v[i] = Double.parseDouble(f[i].trim());
            } catch (NumberFormatException e) {
                return null;
            }
            if (Double.isNaN(v[i]) || Double.isInfinite(v[i]))
                return null;
        }
        for (int i = 0; i < 3; i++) {
            if (Math.abs(v[i]) > MAX_T_M || Math.abs(v[3 + i]) > MAX_R_ARCSEC)
                return null;
        }
        if (Math.abs(v[6]) > MAX_S_PPM)
            return null;
        final String conv = f[7].trim();
        if (!conv.equals("pv") && !conv.equals("cf"))
            return null;
        final ellipsoid e = ellipsoid_of(f[8].trim());
        if (e == null)
            return null;
        final double k = conv.equals("cf") ? -ARCSEC : ARCSEC;
        return new params("custom", new double[]{v[0], v[1], v[2], v[6] * 1e-6, v[3] * k, v[4] * k, v[5] * k}, NO_RATES, 2015.0, e);
    }

    /** From connect / live args; null = off. */
    public static params from_args(Map<String, Object> a) {
        if (a == null)
            return null;
        final Object id = a.get(ARG);
        if (!(id instanceof String))
            return null;
        final String s = ((String) id).trim();
        for (params p : PRESETS) {
            if (p.id.equals(s))
                return p;
        }
        if (s.equals("custom")) {
            final Object c = a.get(ARG_CUSTOM);
            return custom(c instanceof String ? (String) c : null);
        }
        return null;
    }

    /** For the trace: the preset's id, or the custom parameters (not personal). */
    public static String for_log(params p, String custom_text) {
        if (p == null)
            return "datum: off (WGS84 as received)";
        return "datum: " + p.id + (p.id.equals("custom") ? " (" + custom_text + ")" : "");
    }

    public static double[] to_ecef(double lat_deg, double lon_deg, double h, ellipsoid e) {
        final double lat = Math.toRadians(lat_deg), lon = Math.toRadians(lon_deg);
        final double e2 = e.f * (2 - e.f);
        final double sl = Math.sin(lat), cl = Math.cos(lat);
        final double n = e.a / Math.sqrt(1 - e2 * sl * sl);
        return new double[]{(n + h) * cl * Math.cos(lon), (n + h) * cl * Math.sin(lon), (n * (1 - e2) + h) * sl};
    }

    /** {lat deg, lon deg, h m}; iterated to well below a millimetre. */
    public static double[] to_geodetic(double x, double y, double z, ellipsoid e) {
        final double e2 = e.f * (2 - e.f);
        final double p = Math.hypot(x, y);
        final double lon = Math.atan2(y, x);
        double lat = Math.atan2(z, p * (1 - e2));
        double h = 0;
        for (int i = 0; i < 10; i++) {
            final double sl = Math.sin(lat);
            final double n = e.a / Math.sqrt(1 - e2 * sl * sl);
            h = p > 1 ? p / Math.cos(lat) - n : Math.abs(z) - e.a * (1 - e.f);
            final double nl = Math.atan2(z, p * (1 - e2 * n / (n + h)));
            if (Math.abs(nl - lat) < 1e-13) {
                lat = nl;
                break;
            }
            lat = nl;
        }
        final double sl = Math.sin(lat);
        final double n = e.a / Math.sqrt(1 - e2 * sl * sl);
        h = Math.abs(Math.cos(lat)) > 1e-9 ? p / Math.cos(lat) - n : Math.abs(z) - n * (1 - e2);
        return new double[]{Math.toDegrees(lat), Math.toDegrees(lon), h};
    }

    /** Geocentric X_A -> X_B at epoch t (decimal year). */
    public static double[] helmert(double[] xa, params p, double t) {
        final double dt = t - p.t0;
        final double tx = p.tx + p.dtx * dt, ty = p.ty + p.dty * dt, tz = p.tz + p.dtz * dt;
        final double d = p.d + p.dd * dt;
        final double rx = p.rx + p.drx * dt, ry = p.ry + p.dry * dt, rz = p.rz + p.drz * dt;
        final double x = xa[0], y = xa[1], z = xa[2];
        return new double[]{x + tx + d * x - rz * y + ry * z, y + ty + d * y + rz * x - rx * z, z + tz + d * z - ry * x + rx * y};
    }

    /** Decimal year of a UTC time in ms (for the time-dependent parameters). */
    public static double decimal_year(long utc_ms) {
        final java.time.ZonedDateTime z = java.time.Instant.ofEpochMilli(utc_ms).atZone(java.time.ZoneOffset.UTC);
        final int y = z.getYear();
        final long start = java.time.ZonedDateTime.of(y, 1, 1, 0, 0, 0, 0, java.time.ZoneOffset.UTC).toInstant().toEpochMilli();
        final long end = java.time.ZonedDateTime.of(y + 1, 1, 1, 0, 0, 0, 0, java.time.ZoneOffset.UTC).toInstant().toEpochMilli();
        return y + (double) (utc_ms - start) / (end - start);
    }

    /**
     * WGS84 (taken as ITRF2020) lat, lon, ellipsoidal h -> {lat, lon, h} in the target datum at
     * epoch t. h NaN (unknown): 0 is used for the horizontal result, and h stays NaN.
     */
    public static double[] transform(double lat, double lon, double h, params p, double t) {
        if (p == null || Double.isNaN(lat) || Double.isNaN(lon))
            return new double[]{lat, lon, h};
        final double[] b = helmert(to_ecef(lat, lon, Double.isNaN(h) ? 0 : h, WGS84), p, t);
        final double[] g = to_geodetic(b[0], b[1], b[2], p.target);
        if (Double.isNaN(h))
            g[2] = Double.NaN;
        return g;
    }

    /** The custom text as stored, for the trace (numbers only, never a position). */
    public static String custom_for_log(Object v) {
        final params p = v instanceof String ? custom((String) v) : null;
        return p == null ? "invalid" : String.format(Locale.US, "%s", ((String) v).trim());
    }
}
