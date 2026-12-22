package com.clearevo.libbluetooth_gnss_service;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * A geoid model the person imported (WP18): undulation N from a GTX grid, so "Altitude sent"
 * can be the ellipsoidal height minus N (orthometric height in that model).
 *
 * GTX (NOAA NGS VDatum format, as read by PROJ's gtx reader): a 40-byte big-endian header -
 * lower-left latitude, lower-left longitude, latitude spacing, longitude spacing (IEEE doubles,
 * degrees), rows, columns (int32) - then rows x columns big-endian float32 metres, row 0 the
 * southernmost, each row west to east; -88.8888 marks "no value". PROJ's datum grids
 * (proj-datumgrid 1.8: egm96_15.gtx, 15' EGM96, 721 x 1440, 4153000 bytes) use it.
 *
 * Pure: header(), cell(), bilinear(). The reader is the file shell (two short reads per new
 * cell, the last cell kept).
 */
public final class geoid_grid {
    private geoid_grid() {
    }

    public static final int HEADER_BYTES = 40;
    public static final long MAX_BYTES = 1L << 30; // EGM2008 at 1' is about 933 MB
    public static final float NULL_VALUE = -88.8888f;

    public static final class header {
        public final double lat0, lon0, dlat, dlon;
        public final int rows, cols;
        public final boolean global; // columns wrap around the date line

        header(double lat0, double lon0, double dlat, double dlon, int rows, int cols) {
            this.lat0 = lat0;
            this.lon0 = lon0;
            this.dlat = dlat;
            this.dlon = dlon;
            this.rows = rows;
            this.cols = cols;
            global = Math.abs(cols * dlon - 360) < dlon * 1e-6;
        }
    }

    /** The header if b (>= 40 bytes) starts a GTX of exactly file_len bytes, else null with why in why[0]. */
    public static header header(byte[] b, long file_len, String[] why) {
        if (b == null || b.length < HEADER_BYTES)
            return fail(why, "shorter than a GTX header");
        final ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.BIG_ENDIAN);
        final double lat0 = bb.getDouble(0), lon0 = bb.getDouble(8), dlat = bb.getDouble(16), dlon = bb.getDouble(24);
        final int rows = bb.getInt(32), cols = bb.getInt(36);
        for (double d : new double[]{lat0, lon0, dlat, dlon}) {
            if (Double.isNaN(d) || Double.isInfinite(d))
                return fail(why, "not a GTX header");
        }
        if (dlat <= 0 || dlon <= 0 || dlat > 10 || dlon > 10 || rows < 2 || cols < 2)
            return fail(why, "not a GTX header");
        if (lat0 < -90 - 1e-9 || lat0 + (rows - 1) * dlat > 90 + 1e-9 || lon0 < -360 || lon0 > 360 || (cols - 1) * dlon > 360 + 1e-9)
            return fail(why, "grid outside the Earth");
        final long want = HEADER_BYTES + 4L * rows * cols;
        if (want > MAX_BYTES)
            return fail(why, "larger than 1 GB");
        if (file_len != want)
            return fail(why, "size does not match the header");
        return new header(lat0, lon0, dlat, dlon, rows, cols);
    }

    static header fail(String[] why, String s) {
        if (why != null && why.length > 0)
            why[0] = s;
        return null;
    }

    static reader no(String[] why, String s) {
        fail(why, s);
        return null;
    }

    /** {row, col, col to the east, fraction north, fraction east}; null outside the grid. */
    public static double[] cell(header h, double lat, double lon) {
        if (h == null || Double.isNaN(lat) || Double.isNaN(lon) || Double.isInfinite(lat) || Double.isInfinite(lon))
            return null;
        double x = lon - h.lon0;
        x = ((x % 360) + 360) % 360; // longitude east of the grid's west edge
        double fc = x / h.dlon;
        final double fr = (lat - h.lat0) / h.dlat;
        if (fr < -1e-9 || fr > h.rows - 1 + 1e-9)
            return null;
        final int r = Math.max(0, Math.min((int) Math.floor(fr), h.rows - 2));
        final double te;
        int c = (int) Math.floor(fc);
        int c1;
        if (h.global) {
            te = fc - c;
            c %= h.cols;
            c1 = (c + 1) % h.cols;
        } else {
            if (fc > h.cols - 1 + 1e-9)
                return null;
            c = Math.min(c, h.cols - 2);
            c1 = c + 1;
            te = fc - c;
        }
        return new double[]{r, c, c1, fr - r, te};
    }

    static boolean is_null(float v) {
        return Float.isNaN(v) || Float.isInfinite(v) || Math.abs(v - NULL_VALUE) < 1e-3;
    }

    /** Bilinear between the four corners (south-west, south-east, north-west, north-east); NaN if any is "no value". */
    public static double bilinear(float sw, float se, float nw, float ne, double tn, double te) {
        if (is_null(sw) || is_null(se) || is_null(nw) || is_null(ne))
            return Double.NaN;
        return sw * (1 - tn) * (1 - te) + se * (1 - tn) * te + nw * tn * (1 - te) + ne * tn * te;
    }

    /** Orthometric height H = h - N; unknown stays unknown. */
    public static double orthometric(double h_ellipsoidal, double n) {
        if (Double.isNaN(h_ellipsoidal) || Double.isNaN(n) || Double.isInfinite(h_ellipsoidal) || Double.isInfinite(n))
            return Double.NaN;
        return h_ellipsoidal - n;
    }

    // ---- the file shell ----

    // where the service keeps the imported model (one at a time), under getFilesDir()
    public static final String DIR = "geoid";
    public static final String FILE = "model.gtx";
    // mock_alt_src: which altitude was sent with "geoid model" chosen
    public static final String SRC_MODEL = "geoid_model";
    public static final String SRC_MSL = "msl";

    // the fix thread reads, a settings change closes: both under the reader's own lock, which
    // takes no other lock and calls nothing out
    public static final class reader {
        public final header h;
        final RandomAccessFile f;
        long cached_r = -1, cached_c = -1;
        boolean closed;
        final float[] cached = new float[4];
        final byte[] buf = new byte[8];

        reader(header h, RandomAccessFile f) {
            this.h = h;
            this.f = f;
        }
    }

    public static void close(reader rd) {
        synchronized (rd) {
            rd.closed = true;
            try {
                rd.f.close();
            } catch (IOException e) {
                // nothing to do
            }
        }
    }

    /** Opens and checks a GTX file; null with why[0] if it is not one. */
    public static reader open(File file, String[] why) {
        if (file == null || !file.isFile())
            return no(why, "no model file");
        RandomAccessFile f = null;
        try {
            f = new RandomAccessFile(file, "r");
            final byte[] b = new byte[HEADER_BYTES];
            if (f.length() < HEADER_BYTES) {
                f.close();
                return no(why, "shorter than a GTX header");
            }
            f.readFully(b);
            final header h = header(b, f.length(), why);
            if (h == null) {
                f.close();
                return null;
            }
            return new reader(h, f);
        } catch (IOException e) {
            try {
                if (f != null)
                    f.close();
            } catch (IOException e2) {
                // nothing to do
            }
            return no(why, "unreadable");
        }
    }

    static float read_at(reader rd, long r, long c) throws IOException {
        rd.f.seek(HEADER_BYTES + 4L * (r * rd.h.cols + c));
        rd.f.readFully(rd.buf, 0, 4);
        return ByteBuffer.wrap(rd.buf, 0, 4).order(ByteOrder.BIG_ENDIAN).getFloat();
    }

    /** N at lat, lon; NaN outside the grid, at "no value" or when the file cannot be read. */
    public static double undulation(reader rd, double lat, double lon) {
        if (rd == null)
            return Double.NaN;
        final double[] k = cell(rd.h, lat, lon);
        if (k == null)
            return Double.NaN;
        final long r = (long) k[0], c = (long) k[1], c1 = (long) k[2];
        synchronized (rd) {
            if (rd.closed)
                return Double.NaN;
            try {
                if (r != rd.cached_r || c != rd.cached_c) {
                    rd.cached[0] = read_at(rd, r, c);
                    rd.cached[1] = read_at(rd, r, c1);
                    rd.cached[2] = read_at(rd, r + 1, c);
                    rd.cached[3] = read_at(rd, r + 1, c1);
                    rd.cached_r = r;
                    rd.cached_c = c;
                }
            } catch (IOException e) {
                rd.cached_r = -1;
                return Double.NaN;
            }
            return bilinear(rd.cached[0], rd.cached[1], rd.cached[2], rd.cached[3], k[3], k[4]);
        }
    }

    /**
     * Copies a picked file into dir as the model: written beside it first and checked as a GTX,
     * so a wrong or too-large file never replaces a good model. The header, or null with why[0].
     */
    public static header install(java.io.InputStream in, File dir, String[] why) {
        return install(in, dir, why, FREE_MIN);
    }

    static final long FREE_MIN = 250L * 1000 * 1000; // as beside a running recording, which stops under 200 MB

    /** free_min: the room the copy leaves free on the disk. */
    public static header install(java.io.InputStream in, File dir, String[] why, long free_min) {
        if (in == null || dir == null)
            return fail(why, "unreadable");
        if (!dir.isDirectory() && !dir.mkdirs())
            return fail(why, "no folder");
        final File tmp = new File(dir, FILE + ".new");
        boolean done = false;
        try {
            if (!track_import.copy_bounded(in, tmp, MAX_BYTES, dir, free_min))
                return fail(why, "larger than 1 GB");
            final reader r = open(tmp, why);
            if (r == null)
                return null;
            close(r);
            final File dst = new File(dir, FILE);
            // one rename over the old model: it is the old file or the new one at every moment
            // (deleting first lost the model when the rename failed or the process died between)
            try {
                java.nio.file.Files.move(tmp.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException | RuntimeException e) {
                return fail(why, "unreadable");
            }
            done = true;
            return r.h;
        } catch (track_import.no_space_exception e) {
            return fail(why, "no_space");
        } catch (IOException e) {
            return fail(why, "unreadable");
        } finally {
            if (!done && tmp.exists() && !tmp.delete())
                tmp.deleteOnExit();
        }
    }

    /** The installed model's header, or null. */
    public static header installed(File dir) {
        final reader r = open(dir == null ? null : new File(dir, FILE), null);
        if (r == null)
            return null;
        close(r);
        return r.h;
    }

    /** For the trace: the grid's extent and spacing, never the file's name. */
    public static String for_log(header h) {
        if (h == null)
            return "geoid model: none";
        return String.format(java.util.Locale.US, "geoid model: %d x %d, spacing %.4f x %.4f deg%s", h.rows, h.cols, h.dlat, h.dlon,
                h.global ? ", global" : "");
    }
}
