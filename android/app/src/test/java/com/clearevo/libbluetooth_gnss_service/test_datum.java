package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

// WP18 datum transformations: Helmert 7 / 14 parameters, against published worked examples.
public class test_datum {

    static void near(String what, double[] want, double[] got, double tol) {
        for (int i = 0; i < 3; i++)
            assertEquals(what + " [" + i + "]", want[i], got[i], tol);
    }

    // EUREF TN1 (Altamimi, "EUREF Technical Note 1: Relationship and Transformation between the
    // International and the European Terrestrial Reference Systems"), worked example: a point
    // in ITRF2020 at epochs 2010.0 and 2020.0, transformed to ETRF2020 / ETRF2014 / ETRF2000.
    static final double[] ITRF2020_2010 = {4027893.6750, 307045.9069, 4919475.1721};
    static final double[] ITRF2020_2020 = {4027893.5389, 307046.0755, 4919475.2745};

    @Test
    public void euref_tn1_worked_example() {
        near("ETRF2020 2010", new double[]{4027893.9585, 307045.5550, 4919474.9619}, datum.helmert(ITRF2020_2010, datum.ETRF2020, 2010.0), 1e-3);
        near("ETRF2014 2010", new double[]{4027893.9620, 307045.5480, 4919474.9553}, datum.helmert(ITRF2020_2010, datum.ETRF2014, 2010.0), 1e-3);
        near("ETRF2000 2010", new double[]{4027894.0053, 307045.5939, 4919474.9083}, datum.helmert(ITRF2020_2010, datum.ETRF2000, 2010.0), 1e-3);
        near("ETRF2020 2020", new double[]{4027893.9574, 307045.5561, 4919474.9643}, datum.helmert(ITRF2020_2020, datum.ETRF2020, 2020.0), 1e-3);
        near("ETRF2014 2020", new double[]{4027893.9639, 307045.5450, 4919474.9573}, datum.helmert(ITRF2020_2020, datum.ETRF2014, 2020.0), 1e-3);
        near("ETRF2000 2020", new double[]{4027894.0033, 307045.5889, 4919474.9047}, datum.helmert(ITRF2020_2020, datum.ETRF2000, 2020.0), 1e-3);
    }

    // Ordnance Survey, "A guide to coordinate systems in Great Britain", annex: ETRS89 X, Y, Z ->
    // OSGB36 by the Helmert transformation, then to latitude, longitude on Airy 1830.
    @Test
    public void ordnance_survey_worked_example() {
        final double[] b = datum.helmert(new double[]{3790644.900, -110149.210, 5111482.970}, datum.OSGB36, 2020.0);
        near("OSGB36 XYZ", new double[]{3790269.549, -110038.064, 5111050.261}, b, 2e-3);
        final double[] g = datum.to_geodetic(b[0], b[1], b[2], datum.AIRY);
        assertEquals(53 + 36 / 60.0 + 42.2972 / 3600, g[0], 1e-7);
        assertEquals(-(1 + 39 / 60.0 + 46.5416 / 3600), g[1], 1e-7);
        assertEquals(249.950, g[2], 2e-3);
    }

    @Test
    public void ecef_round_trip() {
        for (double[] p : new double[][]{{0, 0, 0}, {48.1173, 11.5167, 545.4}, {-33.86, 151.2, -20}, {89.9999, -179.9, 1000}, {-89.9, 0, 0}}) {
            for (datum.ellipsoid e : datum.ELLIPSOIDS) {
                final double[] x = datum.to_ecef(p[0], p[1], p[2], e);
                final double[] g = datum.to_geodetic(x[0], x[1], x[2], e);
                assertEquals(p[0], g[0], 1e-9);
                assertEquals(p[1], g[1], 1e-9);
                assertEquals(p[2], g[2], 1e-4);
            }
        }
    }

    @Test
    public void transform_moves_by_the_expected_amount() {
        // ETRF2020 in 2026 is a few decimetres from ITRF2020 in Europe (about 2.5 cm/yr since 1989)
        final double t = datum.decimal_year(1796000000000L); // 2026-11-30
        assertEquals(2026.91, t, 0.01);
        final double[] r = datum.transform(52.0, 5.0, 50.0, datum.ETRF2020, t);
        final double dn = (r[0] - 52.0) * 111_000, de = (r[1] - 5.0) * 111_000 * Math.cos(Math.toRadians(52));
        final double moved = Math.hypot(dn, de);
        assertTrue("moved " + moved, moved > 0.5 && moved < 1.2);
        // unknown height: horizontal only, the height stays unknown
        final double[] u = datum.transform(52.0, 5.0, Double.NaN, datum.ETRF2020, t);
        assertTrue(Double.isNaN(u[2]));
        assertEquals(r[0], u[0], 1e-8);
        // OSGB36: about 100 m off WGS84 in Britain
        final double[] o = datum.transform(53.6, -1.66, 300, datum.OSGB36, t);
        assertTrue(Math.abs(o[1] - -1.66) * 66_000 > 50);
        // off and unknown stay as they are
        assertTrue(Double.isNaN(datum.transform(Double.NaN, 5, 1, datum.ETRF2020, t)[0]));
        assertEquals(52.0, datum.transform(52.0, 5.0, 50.0, null, t)[0], 0);
        assertEquals(2026.0, datum.decimal_year(java.time.Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()), 0);
    }

    @Test
    public void custom_parameters() {
        final datum.params pv = datum.custom("-446.448,125.157,-542.060,-0.1502,-0.2470,-0.8421,20.4894,pv,airy");
        assertNotNull(pv);
        final double[] x = {3790644.900, -110149.210, 5111482.970};
        near("custom as OS", datum.helmert(x, datum.OSGB36, 0), datum.helmert(x, pv, 0), 1e-6);
        // the coordinate frame convention is the same with the rotation signs turned
        final datum.params cf = datum.custom(" -446.448, 125.157, -542.060, 0.1502, 0.2470, 0.8421, 20.4894, cf, airy ");
        assertNotNull(cf);
        near("cf", datum.helmert(x, pv, 0), datum.helmert(x, cf, 0), 1e-6);
        assertSame(datum.AIRY, pv.target);
        for (String bad : new String[]{null, "", "1,2,3,4,5,6,7,pv", "1,2,3,4,5,6,7,pv,airy,x", "a,2,3,4,5,6,7,pv,airy",
                "1,2,3,4,5,6,NaN,pv,airy", "1,2,3,4,5,6,Infinity,pv,airy", "1,2,3,4,5,6,7,xx,airy", "1,2,3,4,5,6,7,pv,mars",
                "10001,0,0,0,0,0,0,pv,wgs84", "0,0,0,101,0,0,0,pv,wgs84", "0,0,0,0,0,0,1001,pv,wgs84", "0x10,0,0,0,0,0,0,pv,wgs84"})
            assertNull(bad, datum.custom(bad));
    }

    @Test
    public void from_args_and_the_trace() {
        final Map<String, Object> a = new HashMap<>();
        assertNull(datum.from_args(null));
        assertNull(datum.from_args(a));
        a.put(datum.ARG, "off");
        assertNull(datum.from_args(a));
        a.put(datum.ARG, "etrf2014");
        assertSame(datum.ETRF2014, datum.from_args(a));
        a.put(datum.ARG, "osgb36");
        assertSame(datum.OSGB36, datum.from_args(a));
        a.put(datum.ARG, "custom");
        assertNull("custom without parameters is off", datum.from_args(a));
        a.put(datum.ARG_CUSTOM, "1,2,3,0,0,0,0,pv,wgs84");
        assertEquals("custom", datum.from_args(a).id);
        a.put(datum.ARG, 7);
        assertNull(datum.from_args(a));
        assertEquals("datum: off (WGS84 as received)", datum.for_log(null, ""));
        assertEquals("datum: etrf2020", datum.for_log(datum.ETRF2020, ""));
        assertEquals("datum: custom (1,2,3,0,0,0,0,pv,wgs84)", datum.for_log(datum.custom("1,2,3,0,0,0,0,pv,wgs84"), datum.custom_for_log("1,2,3,0,0,0,0,pv,wgs84")));
        assertEquals("invalid", datum.custom_for_log("48.1,11.5"));
        assertEquals("invalid", datum.custom_for_log(null));
    }

    // ---- the fix path: only what goes to other apps is transformed ----

    @Test
    public void set_mock_sends_the_datum_and_keeps_wgs84_for_the_screen() throws Exception {
        final Map<String, Object> o = new HashMap<>();
        o.put(mock_opts.ARG_SEND, false); // the JVM has no LocationManager; the values are computed the same
        o.put(datum.ARG, "osgb36");
        final test_connect_reach.svc_reach s = test_mock_opts.svc(o);
        s.datum_set(o);
        final HashMap<String, Object> out = new HashMap<>();
        test_mock_opts.set_mock().invoke(s, 53.6, -1.66, 5f, 5f, 300.0, Double.NaN, 0.1f, true, 8, 0.9, "", 1796000000000L, out);
        assertEquals("osgb36", out.get("mock_datum"));
        assertEquals("the screen keeps WGS84", 53.6, (double) out.get("lat"), 0);
        final double[] want = datum.transform(53.6, -1.66, 300.0, datum.OSGB36, datum.decimal_year(1796000000000L));
        assertEquals(want[0], (double) out.get("mock_location_set_lat"), 1e-12);
        assertEquals(want[1], (double) out.get("mock_location_set_lon"), 1e-12);
        assertEquals(want[2], (double) out.get("mock_location_set_alt"), 1e-6);
        // MSL is sent as it is (a datum moves the ellipsoid, not the sea)
        o.put(mock_opts.ARG_ALT_REF, mock_opts.ALT_MSL);
        s.m_mock_opts = mock_opts.from_args(o);
        final HashMap<String, Object> out2 = new HashMap<>();
        out2.put("alt", 250.0);
        test_mock_opts.set_mock().invoke(s, 53.6, -1.66, 5f, 5f, 300.0, Double.NaN, 0.1f, true, 8, 0.9, "", 1796000000000L, out2);
        assertEquals(want[0], (double) out2.get("mock_location_set_lat"), 1e-7); // horizontal only: within a centimetre
        // off: no key, no change
        o.put(datum.ARG, "off");
        s.datum_set(o);
        final HashMap<String, Object> out3 = new HashMap<>();
        test_mock_opts.set_mock().invoke(s, 53.6, -1.66, 5f, 5f, 300.0, Double.NaN, 0.1f, true, 8, 0.9, "", 1796000000000L, out3);
        assertNull(out3.get("mock_datum"));
        assertEquals(53.6, (double) out3.get("mock_location_set_lat"), 0);
    }

    @Test
    public void set_mock_sends_the_geoid_model_height() throws Exception {
        final java.io.File f = java.io.File.createTempFile("model", ".gtx");
        try {
            java.nio.file.Files.write(f.toPath(), test_geoid_grid.gtx(53, -2, 1, 1, 2, 2, new float[]{50, 50, 50, 50}));
            final Map<String, Object> o = new HashMap<>();
            o.put(mock_opts.ARG_SEND, false);
            o.put(mock_opts.ARG_ALT_REF, mock_opts.ALT_MODEL);
            final test_connect_reach.svc_reach s = test_mock_opts.svc(o);
            s.m_geoid = geoid_grid.open(f, null);
            final HashMap<String, Object> out = new HashMap<>();
            out.put("alt", 250.0); // the receiver's own MSL
            test_mock_opts.set_mock().invoke(s, 53.6, -1.66, 5f, 5f, 300.0, Double.NaN, 0.1f, true, 8, 0.9, "", 1L, out);
            assertEquals(geoid_grid.SRC_MODEL, out.get("mock_alt_src"));
            assertEquals(250.0, (double) out.get("mock_location_set_alt"), 1e-6); // 300 - 50
            final HashMap<String, Object> outside = new HashMap<>();
            outside.put("alt", 249.0);
            test_mock_opts.set_mock().invoke(s, 10.0, 10.0, 5f, 5f, 300.0, Double.NaN, 0.1f, true, 8, 0.9, "", 2L, outside);
            assertEquals("outside the model: the receiver's MSL", geoid_grid.SRC_MSL, outside.get("mock_alt_src"));
            assertEquals(249.0, (double) outside.get("mock_location_set_alt"), 1e-6);
            s.geoid_drop();
            assertNull(s.m_geoid);
        } finally {
            f.delete();
        }
    }
}
