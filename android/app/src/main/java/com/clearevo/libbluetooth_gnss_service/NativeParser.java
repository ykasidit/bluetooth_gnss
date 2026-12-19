package com.clearevo.libbluetooth_gnss_service;

public class NativeParser {

    static {
        System.loadLibrary("rust_lib_bluetooth_gnss");
    }

    public static native void reset();

    public static native String feed_bytes(byte[] byteArray, int nread, int protocolHint);

    /** Parser diagnostics since the last call (clearevo_engine diag.rs), versioned JSON. */
    public static native String diag();

    // Device serial ports (rust/src/serial_port.rs): open = fd or -errno (path must be /dev/tty*);
    // read/write = bytes, 0 on timeout, or -errno; close = 0 or -errno. Raw 8N1, no flow control.
    public static native int serial_open(String path, int baud);

    public static native int serial_read(int fd, byte[] buf, int timeout_ms);

    public static native int serial_write(int fd, byte[] buf, int len, int timeout_ms);

    public static native int serial_close(int fd);

    // The view state (clearevo_engine view.rs, one per process; view_feed.java feeds it):
    // view_event = 0 taken, -1 not a JSON object; reset what = 1 status, 2 plot, 3 both.
    public static native int view_event(String json, long now_ms);

    public static native void view_tick(long now_ms);

    public static native void view_reset(int what);

    public static native String view_json();

    public static native long view_version();
}
