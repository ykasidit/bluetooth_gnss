package com.clearevo.batray;

import org.jspecify.annotations.Nullable;

/** The Rust side (batray_app/rust): the JK BMS decoder and the share crypto, the same code BatRay's page uses. */
public final class native_bms {
    private native_bms() {
    }

    static {
        System.loadLibrary("batray_native");
    }

    /** Battery `id` has a new link: what was kept of the last one is forgotten. */
    public static native void open(int id);

    /** One notification -> JSON list [{"k": "info" | "settings" | "data" | "bad" | "note" | "other", ...}]. */
    public static native @Nullable String feed(int id, byte[] data);

    /** A share envelope sealed for the relay (base64), or null. */
    public static native @Nullable String seal(String key, byte[] iv, String kind, String id, String name, String v_json, double t_ms);
}
