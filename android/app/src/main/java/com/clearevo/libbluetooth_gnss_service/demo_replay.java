package com.clearevo.libbluetooth_gnss_service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

// DEMO source: an NMEA file replayed as if a receiver sent it, one epoch per second, looping.
// It goes through the real link -> parser path; the service never sends it to Android's mock
// providers unless the person turned that on (demo_mock). Pure parts unit tested in test_connect_reach.
public final class demo_replay {

    private demo_replay() {
    }

    public static final long MAX_FILE_BYTES = 20L * 1024 * 1024; // a day at 1 Hz is ~15 MB
    public static final int MAX_EPOCHS = 200_000;
    public static final long EPOCH_MS = 1000;
    public static final String BUNDLED_ASSET = "demo/demo_track.nmea"; // assets/demo, packaged by the copyWeb task

    // the time field of an RMC or GGA line ("" if none): a new value starts a new epoch
    static String epoch_time(String line) {
        if (line.length() < 7 || line.charAt(0) != '$')
            return "";
        final String type = line.substring(3, 6);
        if (!type.equals("RMC") && !type.equals("GGA"))
            return "";
        final int a = line.indexOf(',');
        if (a < 0)
            return "";
        int b = line.indexOf(',', a + 1);
        if (b < 0)
            b = line.length();
        return line.substring(a + 1, b);
    }

    // Splits the file into epochs of whole lines (CR LF kept as in the file). Only lines that look
    // like NMEA ('$' or '!' first) are kept; other bytes (binary, text) are dropped.
    public static List<byte[]> epochs(byte[] data) {
        final List<byte[]> out = new ArrayList<>();
        if (data == null)
            return out;
        final String s = new String(data, StandardCharsets.ISO_8859_1);
        final ByteArrayOutputStream cur = new ByteArrayOutputStream();
        String cur_time = null;
        int start = 0;
        while (start < s.length() && out.size() < MAX_EPOCHS) {
            int nl = s.indexOf('\n', start);
            final int end = nl < 0 ? s.length() : nl + 1;
            String line = s.substring(start, end);
            start = end;
            final String bare = line.trim();
            if (bare.isEmpty() || (bare.charAt(0) != '$' && bare.charAt(0) != '!'))
                continue;
            if (!line.endsWith("\n"))
                line = bare + "\r\n";
            final String t = epoch_time(bare);
            if (!t.isEmpty()) {
                if (cur_time != null && !t.equals(cur_time) && cur.size() > 0) {
                    out.add(cur.toByteArray());
                    cur.reset();
                }
                cur_time = t;
            }
            final byte[] lb = line.getBytes(StandardCharsets.ISO_8859_1);
            cur.write(lb, 0, lb.length);
        }
        if (cur.size() > 0 && out.size() < MAX_EPOCHS)
            out.add(cur.toByteArray());
        return out;
    }

    // reads a whole stream up to MAX_FILE_BYTES; a longer file throws (said plainly to the person)
    public static byte[] read_bounded(InputStream in) throws IOException {
        final ByteArrayOutputStream bo = new ByteArrayOutputStream();
        final byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) {
            if (bo.size() + (long) n > MAX_FILE_BYTES)
                throw new IOException("the demo file is over " + (MAX_FILE_BYTES >> 20) + " MB");
            bo.write(buf, 0, n);
        }
        return bo.toByteArray();
    }

    public interface sleeper {
        void sleep(long ms) throws InterruptedException;
    }

    // The replay as an InputStream: epoch i is due at start + i * epoch_ms (monotonic), it loops at
    // the end. close() ends it: read returns -1. Writes to it (RTCM) are dropped by its OutputStream.
    public static final class stream extends InputStream {
        final List<byte[]> eps;
        final long epoch_ms;
        final LongSupplier now_ms;
        final sleeper sleep;
        final long start_ms;
        volatile boolean closed = false;
        long next = 0; // epochs given so far
        byte[] cur = null;
        int pos = 0;

        public stream(List<byte[]> eps, long epoch_ms, LongSupplier now_ms, sleeper sleep) throws IOException {
            if (eps == null || eps.isEmpty())
                throw new IOException("the demo file holds no NMEA sentences");
            this.eps = eps;
            this.epoch_ms = epoch_ms;
            this.now_ms = now_ms;
            this.sleep = sleep;
            this.start_ms = now_ms.getAsLong();
        }

        @Override
        public int read() throws IOException {
            final byte[] b = new byte[1];
            return read(b, 0, 1) == 1 ? b[0] & 0xff : -1;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len <= 0)
                return 0;
            while (cur == null || pos >= cur.length) {
                if (closed)
                    return -1;
                final long due = start_ms + next * epoch_ms;
                final long wait = due - now_ms.getAsLong();
                if (wait > 0) {
                    try {
                        sleep.sleep(Math.min(wait, 250)); // short turns: close() is seen
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new InterruptedIOException("demo replay stopped");
                    }
                    continue;
                }
                cur = eps.get((int) (next % eps.size()));
                pos = 0;
                next++;
            }
            if (closed)
                return -1;
            final int n = Math.min(len, cur.length - pos);
            System.arraycopy(cur, pos, b, off, n);
            pos += n;
            return n;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    // where corrections and receiver commands go during a replay: nowhere
    public static OutputStream sink() {
        return new OutputStream() {
            @Override
            public void write(int b) {
            }

            @Override
            public void write(byte[] b, int off, int len) {
            }
        };
    }

    public static stream_conn.pair open(InputStream file) throws IOException {
        final List<byte[]> eps;
        try {
            eps = epochs(read_bounded(file));
        } finally {
            stream_conn.close_quietly(file);
        }
        final stream s = new stream(eps, EPOCH_MS, () -> System.nanoTime() / 1_000_000L, Thread::sleep);
        return new stream_conn.pair(s, sink(), s::close);
    }
}
