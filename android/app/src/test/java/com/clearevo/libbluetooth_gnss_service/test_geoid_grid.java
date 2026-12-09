package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;

// WP18 geoid model: GTX grids (NOAA VDatum / PROJ: 40-byte big-endian header lat0, lon0, dlat,
// dlon as doubles, rows, cols as int32, then float32 rows from south to north, -88.8888 = no
// value), bilinear interpolation, import.
public class test_geoid_grid {

    File dir;

    @Before
    public void mk() throws Exception {
        dir = Files.createTempDirectory("geoid_wp18").toFile();
    }

    @After
    public void rm() {
        for (File f : dir.listFiles())
            f.delete();
        dir.delete();
    }

    static byte[] gtx(double lat0, double lon0, double dlat, double dlon, int rows, int cols, float[] v) {
        final ByteBuffer b = ByteBuffer.allocate(40 + 4 * v.length).order(ByteOrder.BIG_ENDIAN);
        b.putDouble(lat0).putDouble(lon0).putDouble(dlat).putDouble(dlon).putInt(rows).putInt(cols);
        for (float f : v)
            b.putFloat(f);
        return b.array();
    }

    File write(String name, byte[] b) throws Exception {
        final File f = new File(dir, name);
        Files.write(f.toPath(), b);
        return f;
    }

    // Each row: lat, lon (0..360 east as NGA lists it), the NGA reference undulation, our full-grid
    // bilinear value, then the 2x2 cell of egm96_15.gtx around it (PROJ proj-datumgrid-1.8, NGA public
    // domain EGM96 15' grid): its SW corner lat/lon and the SW, SE, NW, NE values. The reference
    // values are NGA's EGM96 test points (INTPT.DAT / OUTINTPT.DAT, "WW15MGH" 15' interpolation).
    static final double[][] REF = {
            {38.628155, 269.779155, -31.628, -31.608983, 38.5, -90.25},
            {-14.621217, 305.021114, -2.969, -2.965771, -14.75, -55.0},
            {46.874319, 102.448729, -43.575, -43.616627, 46.75, 102.25},
            {-23.617446, 133.874712, 15.871, 15.926871, -23.75, 133.75},
            {38.625473, 359.9995, 50.066, 50.035957, 38.5, -0.25},
            {-0.466744, 0.0023, 17.329, 17.336138, -0.5, 0.0},
    };
    static final float[][] CORNERS = {
            {-31.40382f, -31.3333454f, -31.824419f, -31.716711f},
            {-2.59092641f, -3.01432133f, -3.25615692f, -3.59691358f},
            {-43.4098244f, -43.517025f, -43.7913513f, -43.726181f},
            {14.1404057f, 14.8157129f, 16.9513702f, 17.4723129f},
            {50.3802032f, 50.0386543f, 50.4804459f, 50.0317039f},
            {17.3581638f, 17.3636379f, 17.1926727f, 17.1475372f},
    };

    @Test
    public void egm96_reference_points() throws Exception {
        for (int i = 0; i < REF.length; i++) {
            final double[] r = REF[i];
            final float[] c = CORNERS[i];
            final File f = write("p" + i + ".gtx", gtx(r[4], r[5], 0.25, 0.25, 2, 2, c));
            final String[] why = new String[1];
            final geoid_grid.reader rd = geoid_grid.open(f, why);
            assertNotNull(why[0], rd);
            final double n = geoid_grid.undulation(rd, r[0], r[1]);
            assertEquals("point " + i + " our bilinear", r[3], n, 1e-4);
            assertEquals("point " + i + " against NGA", r[2], n, 0.1);
            geoid_grid.close(rd);
            assertTrue(Double.isNaN(geoid_grid.undulation(rd, r[0], r[1]))); // closed
        }
    }

    @Test
    public void corners_and_the_middle() {
        assertEquals(1, geoid_grid.bilinear(1, 2, 3, 4, 0, 0), 0);
        assertEquals(2, geoid_grid.bilinear(1, 2, 3, 4, 0, 1), 0);
        assertEquals(3, geoid_grid.bilinear(1, 2, 3, 4, 1, 0), 0);
        assertEquals(4, geoid_grid.bilinear(1, 2, 3, 4, 1, 1), 0);
        assertEquals(2.5, geoid_grid.bilinear(1, 2, 3, 4, 0.5, 0.5), 1e-12);
        assertTrue(Double.isNaN(geoid_grid.bilinear(1, geoid_grid.NULL_VALUE, 3, 4, 0.5, 0.5)));
        assertTrue(Double.isNaN(geoid_grid.bilinear(Float.NaN, 2, 3, 4, 0.5, 0.5)));
        assertEquals(100 - 30, geoid_grid.orthometric(100, 30), 0);
        assertTrue(Double.isNaN(geoid_grid.orthometric(Double.NaN, 30)));
        assertTrue(Double.isNaN(geoid_grid.orthometric(100, Double.NaN)));
    }

    // a global grid: 36 columns of 10 deg from 180 W, value = column index; rows -90..90 every 10 deg
    @Test
    public void global_grid_wraps_at_the_date_line() throws Exception {
        final float[] v = new float[19 * 36];
        for (int r = 0; r < 19; r++)
            for (int c = 0; c < 36; c++)
                v[r * 36 + c] = c;
        final geoid_grid.reader rd = geoid_grid.open(write("g.gtx", gtx(-90, -180, 10, 10, 19, 36, v)), null);
        assertNotNull(rd);
        assertTrue(rd.h.global);
        assertEquals(13.5, geoid_grid.undulation(rd, 12, -45), 1e-9);
        // east of the last column (170 E = col 35) wraps to col 0 (180 W): 35 -> 0 at 175 E is 17.5
        assertEquals(17.5, geoid_grid.undulation(rd, 12, 175), 1e-9);
        assertEquals(17.5, geoid_grid.undulation(rd, 12, 175 - 360), 1e-9); // same place
        assertEquals(17.5, geoid_grid.undulation(rd, 12, 175 + 360), 1e-9);
        assertEquals(0, geoid_grid.undulation(rd, 90, -180), 1e-9); // the north edge
        assertTrue(Double.isNaN(geoid_grid.undulation(rd, Double.NaN, 0)));
        assertTrue(Double.isNaN(geoid_grid.undulation(rd, 90.5, 0)));
        geoid_grid.close(rd);
    }

    @Test
    public void regional_grid_answers_nothing_outside() throws Exception {
        final geoid_grid.reader full = geoid_grid.open(write("f.gtx", gtx(10, 20, 1, 1, 2, 2, new float[]{1, 2, 3, 4})), null);
        assertEquals(1, geoid_grid.undulation(full, 10, 20), 1e-9);
        assertEquals(4, geoid_grid.undulation(full, 11, 21), 1e-9);
        assertTrue(Double.isNaN(geoid_grid.undulation(full, 11.01, 21)));
        geoid_grid.close(full);
        final geoid_grid.reader rd = geoid_grid.open(write("r.gtx", gtx(10, 20, 1, 1, 2, 2, new float[]{1, 2, 3, geoid_grid.NULL_VALUE})), null);
        assertNotNull(rd);
        assertFalse(rd.h.global);
        assertTrue(Double.isNaN(geoid_grid.undulation(rd, 9.9, 20.5)));
        assertTrue(Double.isNaN(geoid_grid.undulation(rd, 10.5, 21.5)));
        assertTrue(Double.isNaN(geoid_grid.undulation(rd, 10.5, 19.5)));
        assertTrue("a no-value corner is no value", Double.isNaN(geoid_grid.undulation(rd, 10.5, 20.5)));
        geoid_grid.close(rd);
    }

    @Test
    public void headers_that_are_refused() throws Exception {
        final String[] why = new String[1];
        final byte[] ok = gtx(0, 0, 1, 1, 2, 2, new float[4]);
        assertNotNull(geoid_grid.header(ok, ok.length, why));
        assertNull(geoid_grid.header(ok, ok.length + 1, why));
        assertEquals("size does not match the header", why[0]);
        assertNull(geoid_grid.header(new byte[10], 10, why));
        assertEquals("shorter than a GTX header", why[0]);
        assertNull(geoid_grid.header(gtx(Double.NaN, 0, 1, 1, 2, 2, new float[4]), 56, why));
        assertEquals("not a GTX header", why[0]);
        assertNull(geoid_grid.header(gtx(0, 0, 0, 1, 2, 2, new float[4]), 56, why));
        assertNull(geoid_grid.header(gtx(0, 0, -1, 1, 2, 2, new float[4]), 56, why));
        assertNull(geoid_grid.header(gtx(0, 0, 1, 1, 1, 2, new float[2]), 48, why));
        assertNull(geoid_grid.header(gtx(88, 0, 5, 1, 2, 2, new float[4]), 56, why));
        assertEquals("grid outside the Earth", why[0]);
        // 1 GB and more is refused from the header alone (nothing is read)
        final byte[] big = new byte[40];
        ByteBuffer.wrap(big).order(ByteOrder.BIG_ENDIAN).putDouble(-90).putDouble(-180).putDouble(0.01).putDouble(0.01).putInt(18001).putInt(36000);
        assertNull(geoid_grid.header(big, 40 + 4L * 18001 * 36000, why));
        assertEquals("larger than 1 GB", why[0]);
        // little-endian bytes are not a GTX
        final byte[] le = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN).putDouble(0).putDouble(0).putDouble(1).putDouble(1).putInt(2).putInt(2).array();
        assertNull(geoid_grid.header(le, 56, why));
        // a truncated file
        assertNull(geoid_grid.open(write("t.gtx", java.util.Arrays.copyOf(ok, 50)), why));
        assertEquals("size does not match the header", why[0]);
        assertNull(geoid_grid.open(write("s.gtx", new byte[3]), why));
        assertNull(geoid_grid.open(new File(dir, "none.gtx"), why));
        assertEquals("no model file", why[0]);
    }

    @Test
    public void install_keeps_a_good_model_over_a_bad_file() throws Exception {
        final String[] why = new String[1];
        final byte[] ok = gtx(10, 20, 1, 1, 2, 2, new float[]{1, 2, 3, 4});
        assertNotNull(geoid_grid.install(new ByteArrayInputStream(ok), dir, why));
        assertNotNull(geoid_grid.installed(dir));
        assertEquals("geoid model: 2 x 2, spacing 1.0000 x 1.0000 deg", geoid_grid.for_log(geoid_grid.installed(dir)));
        assertNull(geoid_grid.install(new ByteArrayInputStream("not a grid at all, just some text that is long".getBytes()), dir, why));
        assertNotNull(why[0]);
        assertEquals("the good model stays", 10, geoid_grid.installed(dir).lat0, 0);
        assertFalse("no temp file left", new File(dir, geoid_grid.FILE + ".new").exists());
        final byte[] ok2 = gtx(30, 40, 0.5, 0.5, 2, 2, new float[]{5, 6, 7, 8});
        assertNotNull(geoid_grid.install(new ByteArrayInputStream(ok2), dir, why));
        assertEquals("replaced", 30, geoid_grid.installed(dir).lat0, 0);
        assertNull(geoid_grid.install(null, dir, why));
        assertEquals("geoid model: none", geoid_grid.for_log(null));
    }
}
