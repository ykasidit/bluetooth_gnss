package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

// DEMO replay (WP8): epochs, pacing on a fake clock, loop, close, interrupt, the size cap, and the
// bundled file through the real parser.
public class test_demo_replay {

    static final String E1 = "$GPRMC,120000.00,A,5128.0,N,00000.1,W,1.0,90.0,010126,,,A*00\r\n"
            + "$GPGGA,120000.00,5128.0,N,00000.1,W,1,08,0.9,45.0,M,45.4,M,,*00\r\n";
    static final String E2 = "$GPRMC,120001.00,A,5128.0,N,00000.1,W,1.0,90.0,010126,,,A*00\r\n"
            + "$GPGSA,A,3,05,,,,,,,,,,,,1.6,0.9,1.3*00\r\n";

    static byte[] b(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    @Test
    public void epochs_split_at_time_change_and_drop_non_nmea() {
        final List<byte[]> e = demo_replay.epochs(b("# comment\r\ngarbage\n\u0001\u0002\n" + E1 + E2));
        assertEquals(2, e.size());
        assertArrayEquals(b(E1), e.get(0));
        assertArrayEquals(b(E2), e.get(1));
    }

    @Test
    public void epochs_of_nothing_or_garbage_are_empty_and_stream_refuses_them() {
        assertEquals(0, demo_replay.epochs(null).size());
        assertEquals(0, demo_replay.epochs(new byte[0]).size());
        assertEquals(0, demo_replay.epochs(b("hello\nworld\nÿþ")).size());
        try {
            new demo_replay.stream(new ArrayList<>(), 1000, () -> 0, ms -> {
            });
            fail();
        } catch (IOException e) {
            assertEquals("the demo file holds no NMEA sentences", e.getMessage());
        }
    }

    @Test
    public void last_line_without_newline_gets_one() {
        final List<byte[]> e = demo_replay.epochs(b("$GPGSA,A,3*00"));
        assertEquals(1, e.size());
        assertArrayEquals(b("$GPGSA,A,3*00\r\n"), e.get(0));
    }

    static String read_all(InputStream in, int len) throws IOException {
        final byte[] buf = new byte[len];
        int got = 0;
        while (got < len) {
            final int n = in.read(buf, got, len - got);
            if (n < 0)
                break;
            got += n;
        }
        return new String(buf, 0, got, StandardCharsets.ISO_8859_1);
    }

    @Test
    public void paced_one_epoch_per_period_and_loops() throws IOException {
        final AtomicLong now = new AtomicLong(1000);
        final List<Long> slept = new ArrayList<>();
        final demo_replay.stream s = new demo_replay.stream(demo_replay.epochs(b(E1 + E2)), 1000, now::get, ms -> {
            slept.add(ms);
            now.addAndGet(ms);
        });
        assertEquals("first epoch at once", E1, read_all(s, E1.length()));
        assertTrue(slept.isEmpty());
        assertEquals(E2, read_all(s, E2.length()));
        long total = 0;
        for (long ms : slept) {
            assertTrue("sleeps in short turns", ms <= 250);
            total += ms;
        }
        assertEquals(1000, total);
        assertEquals("loops to the first epoch", E1, read_all(s, E1.length()));
        assertEquals(2000, now.get() - 1000);
    }

    @Test
    public void close_ends_the_stream() throws IOException {
        final AtomicLong now = new AtomicLong(0);
        final demo_replay.stream[] ref = new demo_replay.stream[1];
        ref[0] = new demo_replay.stream(demo_replay.epochs(b(E1 + E2)), 1000, now::get, ms -> {
            now.addAndGet(ms);
            ref[0].close(); // close() from another thread while it waits
        });
        assertEquals(E1, read_all(ref[0], E1.length()));
        assertEquals(-1, ref[0].read(new byte[10], 0, 10));
        assertEquals(-1, ref[0].read());
    }

    @Test
    public void interrupt_ends_the_wait() throws IOException {
        final demo_replay.stream s = new demo_replay.stream(demo_replay.epochs(b(E1 + E2)), 1000, () -> 0, ms -> {
            throw new InterruptedException();
        });
        read_all(s, E1.length());
        try {
            s.read(new byte[10], 0, 10);
            fail();
        } catch (InterruptedIOException expected) {
        }
        assertTrue(Thread.interrupted()); // flag kept for the caller, cleared here
    }

    @Test
    public void real_clock_stream_and_sink() throws IOException, InterruptedException {
        final stream_conn.pair p = demo_replay.open(new ByteArrayInputStream(b(E1 + E2)));
        assertEquals(E1, read_all(p.in, E1.length()));
        p.out.write(b("RTCM"), 0, 4); // dropped, never throws
        final Thread t = new Thread(() -> {
            try {
                Thread.sleep(100);
            } catch (InterruptedException ignored) {
            }
            stream_conn.close_quietly(p.in);
        });
        t.start();
        final long t0 = System.nanoTime();
        assertEquals(-1, p.in.read(new byte[10], 0, 10));
        assertTrue("close seen within a turn", System.nanoTime() - t0 < 900_000_000L);
        t.join(2000);
    }

    @Test
    public void file_size_cap() throws IOException {
        final InputStream huge = new InputStream() {
            long left = demo_replay.MAX_FILE_BYTES + 1;

            @Override
            public int read() {
                return left-- > 0 ? '$' : -1;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                if (left <= 0)
                    return -1;
                final int n = (int) Math.min(len, left);
                Arrays.fill(b, off, off + n, (byte) '$');
                left -= n;
                return n;
            }
        };
        try {
            demo_replay.read_bounded(huge);
            fail();
        } catch (IOException e) {
            assertTrue(e.getMessage().contains("over 20 MB"));
        }
        assertEquals(3, demo_replay.read_bounded(new ByteArrayInputStream(b("abc"))).length);
    }

    static File bundled() {
        // gradle runs unit tests in android/app
        for (String p : new String[] {"../../assets/demo/demo_track.nmea", "assets/demo/demo_track.nmea"}) {
            final File f = new File(p);
            if (f.isFile())
                return f;
        }
        throw new AssertionError("bundled demo file not found from " + new File(".").getAbsolutePath());
    }

    static boolean checksum_ok(String line) {
        final int star = line.lastIndexOf('*');
        if (!line.startsWith("$") || star < 0 || star + 3 > line.length())
            return false;
        int x = 0;
        for (int i = 1; i < star; i++)
            x ^= line.charAt(i);
        return Integer.parseInt(line.substring(star + 1, star + 3), 16) == x;
    }

    @Test
    public void bundled_file_is_valid_nmea_600_epochs() throws IOException {
        final byte[] data = Files.readAllBytes(bundled().toPath());
        assertTrue(data.length < demo_replay.MAX_FILE_BYTES);
        final List<byte[]> eps = demo_replay.epochs(data);
        assertEquals(600, eps.size());
        int lines = 0;
        for (byte[] e : eps) {
            for (String l : new String(e, StandardCharsets.ISO_8859_1).split("\r\n")) {
                assertTrue("checksum: " + l, checksum_ok(l));
                lines++;
            }
        }
        assertEquals(600 * 5, lines);
    }

    @Test
    public void bundled_file_gives_a_fix_per_epoch_through_the_parser() throws IOException {
        assumeTrue("host librust_lib_bluetooth_gnss.so not on java.library.path", test_longrun.native_loaded());
        final List<byte[]> eps = demo_replay.epochs(Files.readAllBytes(bundled().toPath()));
        NativeParser.reset();
        int rmc = 0;
        for (byte[] e : eps) {
            final String out = NativeParser.feed_bytes(e, e.length, 0);
            if (out != null && out.contains("\"RMC\""))
                rmc++;
        }
        assertTrue("an RMC per epoch, got " + rmc, rmc >= 599);
    }
}
