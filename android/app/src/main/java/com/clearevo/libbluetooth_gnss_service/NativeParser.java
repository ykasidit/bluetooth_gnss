package com.clearevo.libbluetooth_gnss_service;

public class NativeParser {

    static {
        System.loadLibrary("rust_lib_bluetooth_gnss");
    }

    public static native void reset();

    public static native String feed_bytes(byte[] byteArray, int nread, int protocolHint);

    /** Parser diagnostics since the last call (clearevo_engine diag.rs), versioned JSON. */
    public static native String diag();

    // Live data (clearevo_engine inspect.rs; live_rows.java): the last lines and what each one did, memory only.
    // rows: after >= 0 the ones behind it, else the newest in front of before (0 = the end); share: for a viewer.
    public static native String live_rows(long after, long before, int max);

    public static native String live_share(long after, long floor, int bytes);

    // what 1 corrections in, 2 sent to the receiver, 3 sent to the caster
    public static native void live_bytes(int what, byte[] data);

    public static native void live_event(String id);

    public static native void live_clear();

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

    // The web screen's track (which 1) and samples (2): {gen, first_ms, rows} after after_ms
    // (clearevo_engine view_rows); "{}" for another which. view_clear: 1 track, 2 samples, 3 trip.
    public static native String view_rows(int which, long after_ms);

    public static native void view_clear(int which);

    // Offline map download (phase 7): one PMTiles extract per handle; JSON answers ({"error": ...} on a failure).
    public static native String pm_open(byte[] first, String region_json);

    public static native String pm_leaf(long h, long offset, byte[] stored);

    public static native String pm_ranges(long h);

    public static native byte[] pm_head(long h, byte[] metadata);

    public static native long[] pm_data(long h, int from, int n);

    public static native void pm_close(long h);

    // A downloaded map file on the phone, read tile by tile (pm_rstep: [kind, offset, length]).
    public static native String pm_ropen(byte[] first);

    public static native long[] pm_rstep(long h, int z, int x, int y);

    public static native int pm_rleaf(long h, long offset, byte[] stored);

    public static native void pm_rclose(long h);

    // Sharing (phase 6, clearevo_engine share.rs, BatRay's format): an envelope {k, p: {id, name}, v, t} sealed with
    // AES-128-GCM under the link's key (base64url) and a fresh 12-byte IV, as standard base64; null on bad input.
    public static native String share_seal(String key_b64url, byte[] iv, String kind, String id, String name, String v_json, double t_ms);

    // The envelope JSON of a sealed message, or null when the key does not open it.
    public static native String share_open(String key_b64url, String b64);

    // The viewer link https://www.clearevo.com/btgnss/?view=<room>#k=<key>, or null for an id that is not 22 characters.
    public static native String share_link(String room, String key_b64url);
}
