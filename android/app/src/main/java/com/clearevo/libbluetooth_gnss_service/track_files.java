package com.clearevo.libbluetooth_gnss_service;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;

// Live track files (Dec 2026, WP12), the shell over track_writers: one open file per format
// chosen, each point and its new trailer written in ONE positioned write over the old trailer
// (a killed process never leaves half of it), the receiver's own NMEA sentences in a .nmea file,
// and the repair of a previous recording's torn end (power loss mid-write). Which files a
// recording has: recording_set() from the connect args. Names never reach the trace.
public final class track_files {

    private track_files() {
    }

    public static final String ARG_CSV = "rec_csv";
    public static final String ARG_RAW = "rec_raw";
    public static final String ARG_NMEA = "rec_nmea";
    public static final String ARG_SPEED = "track_speed";
    public static final String ARG_ACCURACY = "track_accuracy";
    public static final String NMEA_SUFFIX = "_receiver.nmea";

    /** The files of one recording. CSV and raw default on (Tasker starts before WP12), the rest off. */
    public static final class formats {
        public final boolean csv, raw, nmea, speed, accuracy;
        public final boolean[] track = new boolean[track_writers.N];

        formats(boolean csv, boolean raw, boolean nmea, boolean speed, boolean accuracy) {
            this.csv = csv;
            this.raw = raw;
            this.nmea = nmea;
            this.speed = speed;
            this.accuracy = accuracy;
        }
    }

    static boolean flag(Object v, boolean dflt) {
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

    public static formats from_args(Map<String, Object> a) {
        final formats f = new formats(flag(a.get(ARG_CSV), true), flag(a.get(ARG_RAW), true), flag(a.get(ARG_NMEA), false),
                flag(a.get(ARG_SPEED), true), flag(a.get(ARG_ACCURACY), true));
        for (int i = 0; i < track_writers.N; i++)
            f.track[i] = flag(a.get(track_writers.ARG[i]), false);
        return f;
    }

    public static final formats DEFAULT = from_args(new java.util.HashMap<>());

    public static int count(formats f) {
        int n = (f.csv ? 1 : 0) + (f.raw ? 1 : 0) + (f.nmea ? 1 : 0);
        for (boolean b : f.track)
            n += b ? 1 : 0;
        return n;
    }

    public static String for_log(formats f) {
        final StringBuilder b = new StringBuilder("recording files:");
        if (f.csv)
            b.append(" csv");
        if (f.raw)
            b.append(" raw");
        for (int i = 0; i < track_writers.N; i++) {
            if (f.track[i])
                b.append(' ').append(track_writers.LABEL[i].toLowerCase(java.util.Locale.US));
        }
        if (f.nmea)
            b.append(" nmea");
        if (count(f) == 0)
            b.append(" none (nothing is recorded)");
        return b.toString();
    }

    /** A file switched off while the recording is open: takes the bytes and keeps nothing. */
    public static OutputStream off_sink() {
        return new off();
    }

    /** Whether [os] is a file switched off (nothing written, no bytes counted). */
    public static boolean is_off(OutputStream os) {
        return os instanceof off;
    }

    static final class off extends OutputStream {
        volatile boolean closed;

        @Override
        public void write(int b) throws IOException {
            if (closed)
                throw new IOException("closed");
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            if (closed)
                throw new IOException("closed");
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    // ---- one track file ----

    public static final class track {
        public final File file;
        final FileChannel ch;
        final track_writers.state st;
        long body; // the bytes before the trailer
        public volatile long bytes; // the file's length

        track(File file, FileChannel ch, track_writers.state st) {
            this.file = file;
            this.ch = ch;
            this.st = st;
        }
    }

    static void write_at(FileChannel ch, byte[] b, long pos) throws IOException {
        final ByteBuffer bb = ByteBuffer.wrap(b);
        long p = pos;
        while (bb.hasRemaining())
            p += ch.write(bb, p);
    }

    /** A new file: header and trailer, a whole (empty) document. */
    public static track open(File file, int fmt, String name, boolean speed, boolean accuracy) throws IOException {
        final track_writers.state st = track_writers.start(fmt, speed, accuracy);
        @SuppressWarnings("resource") // closed by close(), with the channel
        final FileChannel ch = new RandomAccessFile(file, "rw").getChannel();
        try {
            ch.truncate(0);
            final byte[] h = track_writers.header(st, name).getBytes(StandardCharsets.UTF_8);
            final byte[] t = track_writers.trailer(st).getBytes(StandardCharsets.UTF_8);
            final byte[] all = new byte[h.length + t.length];
            System.arraycopy(h, 0, all, 0, h.length);
            System.arraycopy(t, 0, all, h.length, t.length);
            write_at(ch, all, 0);
            final track tr = new track(file, ch, st);
            tr.body = h.length;
            tr.bytes = all.length;
            return tr;
        } catch (IOException e) {
            ch.close();
            throw e;
        }
    }

    /** One point: point and new trailer in one write at the old trailer. Returns the bytes added. */
    public static long point(track t, track_writers.pt p) throws IOException {
        synchronized (t) { // a roll on the reader thread closes it (one owner otherwise: the fix path)
            if (!t.ch.isOpen())
                return 0;
            final String chunk = track_writers.point(t.st, p);
            if (chunk.isEmpty())
                return 0;
            final byte[] c = chunk.getBytes(StandardCharsets.UTF_8);
            final byte[] tr = track_writers.trailer(t.st).getBytes(StandardCharsets.UTF_8);
            final byte[] all = new byte[c.length + tr.length];
            System.arraycopy(c, 0, all, 0, c.length);
            System.arraycopy(tr, 0, all, c.length, tr.length);
            write_at(t.ch, all, t.body);
            final long before = t.bytes;
            t.body += c.length;
            t.bytes = t.body + tr.length;
            if (t.ch.size() > t.bytes)
                t.ch.truncate(t.bytes); // never: the new end is always longer than the old trailer
            return t.bytes - before;
        }
    }

    public static void close(track t) {
        if (t == null)
            return;
        synchronized (t) {
            try {
                t.ch.close();
            } catch (IOException e) {
                // the document is whole after every point: nothing is lost
            }
        }
    }

    // ---- the NMEA file: the receiver's own checksum-valid sentences ----

    public static final class nmea {
        public final File file;
        final OutputStream os;
        final nmea_out_rules.cutter cut = new nmea_out_rules.cutter();
        final ByteArrayOutputStream buf = new ByteArrayOutputStream(1024);
        volatile String marker; // written before the next sentences (reader thread)
        public volatile long bytes;

        nmea(File file, OutputStream os) {
            this.file = file;
            this.os = os;
        }
    }

    public static nmea open_nmea(File file, OutputStream os) {
        return new nmea(file, os);
    }

    /** One read of the receiver (reader thread): its whole sentences, after any waiting marker. */
    public static long nmea_feed(nmea n, byte[] b, int len) throws IOException {
        synchronized (n) {
            n.buf.reset();
            final String m = n.marker;
            if (m != null) {
                n.marker = null;
                n.buf.write(m.getBytes(StandardCharsets.US_ASCII), 0, m.length());
            }
            nmea_out_rules.cut(n.cut, b, len, nmea_out_rules.ALL, n.buf);
            if (n.buf.size() == 0)
                return 0;
            n.buf.writeTo(n.os);
            n.os.flush();
            n.bytes += n.buf.size();
            return n.buf.size();
        }
    }

    public static void nmea_mark(nmea n, String marker) {
        if (n != null)
            n.marker = track_rules.markers_add(n.marker, marker);
    }

    /** The link is back: the half sentence the old link ended in is not this link's. */
    public static void nmea_link(nmea n) {
        if (n == null)
            return;
        synchronized (n) {
            nmea_out_rules.reset(n.cut);
        }
    }

    /** The marker for a lost link, now (the reader is gone). */
    public static void nmea_write_now(nmea n, String marker) throws IOException {
        if (n == null)
            return;
        synchronized (n) {
            final byte[] b = marker.getBytes(StandardCharsets.US_ASCII);
            n.os.write(b);
            n.os.flush();
            n.bytes += b.length;
        }
    }

    public static void close_nmea(nmea n) {
        if (n == null)
            return;
        synchronized (n) {
            try {
                n.os.close();
            } catch (IOException e) {
                // every sentence was flushed when written
            }
        }
    }

    // ---- repair after a power loss ----

    /**
     * The newest closed file of each track format in [dir]: a torn end (a write cut by a power
     * loss) is cut back to its last whole point and closed. Returns how many were repaired.
     * Bounded: one file per format, the last REPAIR_WINDOW bytes of it.
     */
    public static int repair_newest(File dir, Set<String> open) {
        final File[] fs = dir == null ? null : dir.listFiles();
        if (fs == null)
            return 0;
        int n = 0;
        for (int fmt = 0; fmt < track_writers.N; fmt++) {
            File newest = null;
            for (File f : fs) {
                final String name = f.getName();
                if (!f.isFile() || !name.endsWith(track_writers.SUFFIX[fmt]) || !track_rules.is_recorded_name(name) || open.contains(name))
                    continue;
                // recording order, not name order: "<stamp>_2_track.gpx" (a roll in the stamp's second) sorts before "<stamp>_track.gpx"
                if (newest == null || track_rules.recorded_later(name, newest.getName()))
                    newest = f;
            }
            if (newest != null && repair_file(newest, fmt))
                n++;
        }
        return n;
    }

    static String stamp_of(String file_name, int fmt) {
        return file_name.substring(0, file_name.length() - track_writers.SUFFIX[fmt].length());
    }

    public static boolean repair_file(File f, int fmt) {
        if (!f.isFile())
            return false;
        try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) {
            final long len = raf.length();
            final long start = Math.max(0, len - track_writers.REPAIR_WINDOW);
            final byte[] tail = new byte[(int) (len - start)];
            raf.seek(start);
            raf.readFully(tail);
            final track_writers.repair_plan p = track_writers.repair(fmt, stamp_of(f.getName(), fmt), tail, start);
            if (p == null)
                return false;
            raf.setLength(p.cut);
            raf.seek(p.cut);
            raf.write(p.add);
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }
}
