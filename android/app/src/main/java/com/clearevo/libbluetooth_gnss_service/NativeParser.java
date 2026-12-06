package com.clearevo.libbluetooth_gnss_service;

public class NativeParser {

    static {
        System.loadLibrary("rust_lib_bluetooth_gnss");
    }

    public static native void reset();

    public static native String feed_bytes(byte[] byteArray, int nread, int protocolHint);

    /** Parser diagnostics since the last call (rust/src/diag.rs), versioned JSON. */
    public static native String diag();
}
