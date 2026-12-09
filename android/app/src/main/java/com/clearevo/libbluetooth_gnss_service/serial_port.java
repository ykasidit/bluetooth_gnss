package com.clearevo.libbluetooth_gnss_service;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

// Device serial ports (/dev/tty*), WP16 experimental: car head units whose maker lets apps open
// the GNSS or a spare UART. Opening, termios (raw 8N1, the speed) and bounded reads / writes are
// in Rust (rust/src/serial_port.rs) behind NativeParser; this file is the pure rules (the path
// rule, speeds, the list, the reason shown for an errno) and the streams stream_conn reads.
// Most phones and tablets do not let apps open any /dev/tty* (SELinux, file modes): the reason
// says so, it is not a fault of the app or the receiver.
public final class serial_port {
    private serial_port() {
    }

    public static final String ARG_PATH = "serial_path";
    public static final String ARG_BAUD = "serial_baud";
    public static final int DEFAULT_BAUD = 9600;
    // the speeds rust/src/serial_port.rs BAUDS knows (same list, test_serial_port compares)
    public static final List<Integer> BAUDS = Collections.unmodifiableList(Arrays.asList(1200, 2400, 4800, 9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600));
    static final int READ_TIMEOUT_MS = 500; // how late a close can be noticed by the reader
    static final int WRITE_TIMEOUT_MS = 1000;
    static final long WRITE_GIVE_UP_MS = 5000; // a write that cannot finish in this ends the link
    static final int LIST_MAX = 64;

    static final int EPERM = 1, ENOENT = 2, EIO = 5, EBADF = 9, EACCES = 13, EBUSY = 16, ENODEV = 19, EINVAL = 22, ENOTTY = 25;

    // the native calls; a test gives a fake
    public interface io {
        int open(String path, int baud);

        int read(int fd, byte[] buf, int timeout_ms);

        int write(int fd, byte[] buf, int len, int timeout_ms);

        int close(int fd);
    }

    public static final io NATIVE = new io() {
        public int open(String path, int baud) {
            return NativeParser.serial_open(path, baud);
        }

        public int read(int fd, byte[] buf, int timeout_ms) {
            return NativeParser.serial_read(fd, buf, timeout_ms);
        }

        public int write(int fd, byte[] buf, int len, int timeout_ms) {
            return NativeParser.serial_write(fd, buf, len, timeout_ms);
        }

        public int close(int fd) {
            return NativeParser.serial_close(fd);
        }
    };

    // the same rule as Rust path_ok: /dev/tty<letters, digits, _ - .>, no directory walk
    public static boolean path_ok(String p) {
        if (p == null || p.length() > 64 || !p.startsWith("/dev/tty") || p.length() <= "/dev/tty".length())
            return false;
        if (p.contains(".."))
            return false;
        // after /dev/: letters, digits, _ - . only (no directory, no shell or control characters)
        for (int i = 5; i < p.length(); i++) {
            final char c = p.charAt(i);
            final boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.';
            if (!ok)
                return false;
        }
        return true;
    }

    public static String parse_path(Object v) {
        final String p = v == null ? "" : v.toString().trim();
        if (!path_ok(p))
            throw new IllegalArgumentException("serial port must be a /dev/tty* device");
        return p;
    }

    public static int parse_baud(Object v) {
        if (v == null || v.toString().trim().isEmpty())
            return DEFAULT_BAUD;
        final int b;
        try {
            b = Integer.parseInt(v.toString().trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("serial speed must be a number");
        }
        if (!BAUDS.contains(b))
            throw new IllegalArgumentException("serial speed not offered: " + b);
        return b;
    }

    // a virtual console (tty, tty0..tty63) is never a receiver
    static boolean listable(String name) {
        if (name == null || !name.startsWith("tty") || name.length() == 3)
            return false;
        return !name.substring(3).matches("[0-9]+");
    }

    /** The /dev/tty* nodes to offer, sorted, with whether this app may read and write them. */
    public static List<HashMap<String, Object>> list(File[] dev_entries) {
        final List<HashMap<String, Object>> out = new ArrayList<>();
        if (dev_entries == null)
            return out;
        final List<File> f = new ArrayList<>(Arrays.asList(dev_entries));
        f.sort((a, b) -> a.getName().compareTo(b.getName()));
        for (File e : f) {
            if (out.size() >= LIST_MAX)
                break;
            if (e == null || !listable(e.getName()) || !path_ok("/dev/" + e.getName()))
                continue;
            final HashMap<String, Object> m = new HashMap<>();
            m.put("path", "/dev/" + e.getName());
            boolean rw = false;
            try {
                rw = e.canRead() && e.canWrite();
            } catch (SecurityException se) {
                // unreadable: shown as not open to apps
            }
            m.put("open_to_apps", rw);
            out.add(m);
        }
        return out;
    }

    /** The reason shown when opening failed (errno from the native open). */
    public static String open_error_text(String path, int errno) {
        switch (errno) {
            case EACCES:
            case EPERM:
                return "Android does not let apps open " + path + ". Most phones and tablets do not; on some car head units the maker allows it.";
            case ENOENT:
            case ENODEV:
                return path + " does not exist on this device.";
            case ENOTTY:
                return path + " is not a serial port.";
            case EBUSY:
                return path + " is in use by another app or by the system.";
            case EINVAL:
                return "Could not set up " + path + " (the path or the speed was refused).";
            default:
                return "Could not open " + path + " (error " + errno + ").";
        }
    }

    // carries the errno to end_reason_for (no subclass: the message is the contract)
    static final String ERRNO_MARK = "serial errno ";

    static IOException failure(String what, int errno) {
        return new IOException(what + " (" + ERRNO_MARK + errno + ")");
    }

    /** The errno in an exception from this file, or 0. */
    public static int errno_of(Throwable e) {
        final String m = e == null ? null : e.getMessage();
        if (m == null)
            return 0;
        final int i = m.indexOf(ERRNO_MARK);
        if (i < 0)
            return 0;
        int j = i + ERRNO_MARK.length(), n = 0;
        while (j < m.length() && Character.isDigit(m.charAt(j)) && n < 100000)
            n = n * 10 + (m.charAt(j++) - '0');
        return n;
    }

    // one open fd shared by the two streams; closed once, by the last user after close()
    static final class port implements Closeable {
        final io io;
        final int fd;
        final AtomicBoolean closed = new AtomicBoolean(false);
        final AtomicBoolean fd_closed = new AtomicBoolean(false);
        final AtomicInteger users = new AtomicInteger(0);

        port(io io, int fd) {
            this.io = io;
            this.fd = fd;
        }

        // users first, then the flag: a close() between the two waits for this user (see close)
        boolean enter() {
            users.incrementAndGet();
            if (closed.get()) {
                leave();
                return false;
            }
            return true;
        }

        void leave() {
            if (users.decrementAndGet() == 0 && closed.get())
                close_fd();
        }

        void close_fd() {
            if (fd_closed.compareAndSet(false, true))
                io.close(fd);
        }

        @Override
        public void close() {
            closed.set(true);
            if (users.get() == 0)
                close_fd(); // else the user in a read or write closes it within its timeout
        }
    }

    static int read(port p, byte[] b, int off, int len) throws IOException {
        if (len <= 0)
            return 0;
        final byte[] tmp = new byte[Math.min(len, 4096)];
        while (true) {
            if (!p.enter())
                throw new IOException("serial port closed");
            final int n;
            try {
                n = p.io.read(p.fd, tmp, READ_TIMEOUT_MS);
            } finally {
                p.leave();
            }
            if (n > 0) {
                final int k = Math.min(n, tmp.length);
                System.arraycopy(tmp, 0, b, off, k);
                return k;
            }
            if (n < 0)
                throw failure("serial port read failed", -n);
            // 0: a timeout, the loop sees a close
        }
    }

    static void write(port p, byte[] b, int off, int len, long give_up_ms) throws IOException {
        final long end = System.nanoTime() + give_up_ms * 1_000_000L;
        byte[] rest = Arrays.copyOfRange(b, off, off + len);
        while (rest.length > 0) {
            if (!p.enter())
                throw new IOException("serial port closed");
            final int n;
            try {
                n = p.io.write(p.fd, rest, rest.length, WRITE_TIMEOUT_MS);
            } finally {
                p.leave();
            }
            if (n < 0)
                throw failure("serial port write failed", -n);
            if (n > 0)
                rest = Arrays.copyOfRange(rest, Math.min(n, rest.length), rest.length);
            else if (System.nanoTime() - end > 0)
                throw new IOException("serial port write timed out");
        }
    }

    /** Opens the port for stream_conn; on_opening gets nothing to close (open does not block). */
    public static stream_conn.pair open(io io, String path, int baud, Consumer<Closeable> on_opening) throws IOException {
        final int r = io.open(path, baud);
        if (r < 0)
            throw failure(open_error_text(path, -r), -r);
        final port p = new port(io, r);
        final InputStream in = new InputStream() {
            @Override
            public int read() throws IOException {
                final byte[] one = new byte[1];
                return serial_port.read(p, one, 0, 1) == 1 ? (one[0] & 0xff) : -1;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                return serial_port.read(p, b, off, len);
            }

            @Override
            public void close() {
                p.close();
            }
        };
        final OutputStream out = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                serial_port.write(p, new byte[]{(byte) b}, 0, 1, WRITE_GIVE_UP_MS);
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                serial_port.write(p, b, off, len, WRITE_GIVE_UP_MS);
            }

            @Override
            public void close() {
                p.close();
            }
        };
        return new stream_conn.pair(in, out, p);
    }

    /** The trace names the device node (the unit's, not a file the person chose), letters and digits only. */
    public static String log_label(String path) {
        return path == null ? "serial port" : "serial port " + path.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9/]", "");
    }
}
