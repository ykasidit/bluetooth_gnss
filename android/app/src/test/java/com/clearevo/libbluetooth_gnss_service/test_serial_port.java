package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.fail;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/** WP16 device serial ports (experimental serial_port): rules, stream lifecycle over a fake, the JNI glue. */
public class test_serial_port {

    interface body {
        void run() throws Exception;
    }

    // JUnit 4.12 has no assertThrows
    @SuppressWarnings("unchecked")
    static <T extends Throwable> T assertThrows(Class<T> c, body b) {
        try {
            b.run();
        } catch (Throwable t) {
            if (c.isInstance(t))
                return (T) t;
            throw new AssertionError("expected " + c.getSimpleName() + ", got " + t, t);
        }
        fail("expected " + c.getSimpleName());
        return null;
    }

    // a port that answers from a queue; reads time out (return 0) when it is empty
    static final class fake implements serial_port.io {
        final ConcurrentLinkedQueue<byte[]> rx = new ConcurrentLinkedQueue<>();
        final List<byte[]> tx = new ArrayList<>();
        final AtomicInteger closes = new AtomicInteger();
        final AtomicInteger reads = new AtomicInteger();
        volatile int open_result = 7, read_error = 0, write_limit = Integer.MAX_VALUE;

        public int open(String path, int baud) {
            return open_result;
        }

        public int read(int fd, byte[] buf, int timeout_ms) {
            reads.incrementAndGet();
            if (read_error != 0)
                return -read_error;
            final byte[] b = rx.poll();
            if (b == null) {
                try {
                    Thread.sleep(Math.min(timeout_ms, 20));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return 0;
            }
            System.arraycopy(b, 0, buf, 0, b.length);
            return b.length;
        }

        public synchronized int write(int fd, byte[] buf, int len, int timeout_ms) {
            final int n = Math.min(len, write_limit);
            final byte[] c = new byte[n];
            System.arraycopy(buf, 0, c, 0, n);
            tx.add(c);
            return n;
        }

        public int close(int fd) {
            closes.incrementAndGet();
            return 0;
        }
    }

    @Test
    public void path_rule() {
        for (String ok : new String[] {"/dev/ttyS1", "/dev/ttyUSB0", "/dev/ttyMT2", "/dev/ttyHS1", "/dev/ttyACM0"})
            assertTrue(ok, serial_port.path_ok(ok));
        for (String bad : new String[] {null, "", "/dev/tty", "/dev/null", "/sdcard/x", "/dev/ttyS1/..", "/dev/../dev/ttyS1",
                "/dev/tty S1", "/dev/ttyS1\n", "/dev/ttyé", "/dev/tty/x", "/dev/ttyS" + "1".repeat(60)})
            assertFalse(String.valueOf(bad), serial_port.path_ok(bad));
        assertEquals("/dev/ttyS1", serial_port.parse_path(" /dev/ttyS1 "));
        assertThrows(IllegalArgumentException.class, () -> serial_port.parse_path("/dev/ttyS1;rm"));
        assertThrows(IllegalArgumentException.class, () -> serial_port.parse_path(null));
    }

    @Test
    public void baud_rule() {
        assertEquals(9600, serial_port.parse_baud(null));
        assertEquals(9600, serial_port.parse_baud(" "));
        assertEquals(115200, serial_port.parse_baud("115200"));
        assertEquals(4800, serial_port.parse_baud(4800));
        assertThrows(IllegalArgumentException.class, () -> serial_port.parse_baud("9601"));
        assertThrows(IllegalArgumentException.class, () -> serial_port.parse_baud("0x2580"));
        assertThrows(IllegalArgumentException.class, () -> serial_port.parse_baud("-9600"));
    }

    @Test
    public void list_skips_consoles_and_says_which_apps_may_open() throws Exception {
        final File dir = java.nio.file.Files.createTempDirectory("dev").toFile();
        try {
            for (String n : new String[] {"ttyS1", "ttyS0", "tty", "tty12", "ttyUSB0", "null", "ttyMT1"})
                assertTrue(new File(dir, n).createNewFile());
            final File locked = new File(dir, "ttyMT1");
            assertTrue(locked.setReadable(false, false));
            final List<HashMap<String, Object>> l = serial_port.list(dir.listFiles());
            final List<String> paths = new ArrayList<>();
            for (HashMap<String, Object> m : l)
                paths.add((String) m.get("path"));
            assertEquals(List.of("/dev/ttyMT1", "/dev/ttyS0", "/dev/ttyS1", "/dev/ttyUSB0"), paths);
            assertEquals(true, l.get(1).get("open_to_apps"));
            if (!"root".equals(System.getProperty("user.name")))
                assertEquals(false, l.get(0).get("open_to_apps"));
            assertTrue(serial_port.list(null).isEmpty());
            final File[] many = new File[200];
            for (int i = 0; i < many.length; i++)
                many[i] = new File(dir, "ttyX" + i);
            assertEquals(serial_port.LIST_MAX, serial_port.list(many).size());
        } finally {
            for (File f : dir.listFiles())
                f.delete();
            dir.delete();
        }
    }

    @Test
    public void errno_texts_and_the_mark() {
        assertTrue(serial_port.open_error_text("/dev/ttyS1", 13).startsWith("Android does not let apps open /dev/ttyS1"));
        assertEquals(serial_port.open_error_text("/dev/ttyS1", 13), serial_port.open_error_text("/dev/ttyS1", 1));
        assertEquals("/dev/ttyS9 does not exist on this device.", serial_port.open_error_text("/dev/ttyS9", 2));
        assertEquals("/dev/ttyS1 is not a serial port.", serial_port.open_error_text("/dev/ttyS1", 25));
        assertEquals("Could not open /dev/ttyS1 (error 71).", serial_port.open_error_text("/dev/ttyS1", 71));
        assertEquals(13, serial_port.errno_of(serial_port.failure("x", 13)));
        assertEquals(0, serial_port.errno_of(new IOException("other")));
        assertEquals(0, serial_port.errno_of(null));
        assertEquals("serial port /dev/ttys1", serial_port.log_label("/dev/ttyS1"));
    }

    @Test
    public void a_refused_open_carries_its_errno_and_reason() {
        final fake f = new fake();
        f.open_result = -13;
        final IOException e = assertThrows(IOException.class, () -> serial_port.open(f, "/dev/ttyS1", 9600, c -> {
        }));
        assertEquals(13, serial_port.errno_of(e));
        assertTrue(e.getMessage(), e.getMessage().contains("Android does not let apps open /dev/ttyS1"));
        assertEquals("nothing opened, nothing to close", 0, f.closes.get());
    }

    @Test
    public void bytes_both_ways_and_partial_writes() throws Exception {
        final fake f = new fake();
        f.write_limit = 3;
        final stream_conn.pair p = serial_port.open(f, "/dev/ttyS1", 9600, c -> {
        });
        f.rx.add("$GPRMC".getBytes());
        final byte[] buf = new byte[64];
        final int n = p.in.read(buf, 0, buf.length);
        assertEquals("$GPRMC", new String(buf, 0, n));
        p.out.write("ABCDEFGH".getBytes());
        final StringBuilder sent = new StringBuilder();
        for (byte[] b : f.tx)
            sent.append(new String(b));
        assertEquals("ABCDEFGH", sent.toString());
        p.closer.close();
        assertEquals(1, f.closes.get());
    }

    @Test
    public void a_read_error_ends_the_stream_with_its_errno() throws Exception {
        final fake f = new fake();
        f.read_error = 5;
        final stream_conn.pair p = serial_port.open(f, "/dev/ttyUSB0", 9600, c -> {
        });
        final IOException e = assertThrows(IOException.class, () -> p.in.read(new byte[8], 0, 8));
        assertEquals(5, serial_port.errno_of(e));
        p.closer.close();
    }

    @Test(timeout = 5000)
    public void close_during_a_blocked_read_ends_it_and_closes_the_fd_once() throws Exception {
        final fake f = new fake();
        final stream_conn.pair p = serial_port.open(f, "/dev/ttyS1", 9600, c -> {
        });
        final InputStream in = p.in;
        final Thread t = new Thread(() -> {
            try {
                in.read(new byte[16], 0, 16);
            } catch (IOException e) {
                // expected
            }
        });
        t.start();
        while (f.reads.get() < 2)
            Thread.sleep(5);
        p.closer.close();
        p.in.close();
        p.out.close();
        t.join(2000);
        assertFalse("the reader ended within its timeout", t.isAlive());
        assertEquals("one close of the fd", 1, f.closes.get());
        assertThrows(IOException.class, () -> in.read(new byte[1], 0, 1));
        assertThrows(IOException.class, () -> p.out.write(1));
        assertEquals(1, f.closes.get());
    }

    @Test(timeout = 10000)
    public void a_write_that_never_moves_gives_up() {
        final fake f = new fake();
        f.write_limit = 0;
        final serial_port.port p = new serial_port.port(f, 3);
        assertThrows(IOException.class, () -> serial_port.write(p, new byte[] {1, 2}, 0, 2, 50));
    }

    @Test
    public void native_glue_refuses_with_errno() {
        assumeTrue("host librust_lib_bluetooth_gnss.so not on java.library.path (cargo build --release in rust/)", test_longrun.native_loaded());
        assertEquals(-2, NativeParser.serial_open("/dev/ttyDOES_NOT_EXIST", 9600));
        assertEquals("the Rust path rule", -22, NativeParser.serial_open("/dev/null", 9600));
        assertEquals(-9, NativeParser.serial_read(-1, new byte[4], 10));
        assertEquals(-9, NativeParser.serial_write(-1, new byte[4], 4, 10));
        assertEquals(-9, NativeParser.serial_close(-1));
    }

    @Test
    public void the_service_takes_a_serial_source_and_gates_it() {
        assertEquals(experimental.SERIAL_PORT, experimental.feature_of(bluetooth_gnss_service.SOURCE_SERIAL, false));
        boolean in_args = false;
        for (String k : bluetooth_gnss_service.BT_CONNECT_ARGS)
            in_args |= serial_port.ARG_PATH.equals(k);
        assertTrue("saved with the connect args (Tasker / boot)", in_args);
    }
}
