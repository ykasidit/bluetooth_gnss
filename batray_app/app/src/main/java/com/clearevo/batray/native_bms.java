package com.clearevo.batray;

import org.jspecify.annotations.Nullable;

/** The Rust side (batray_app/rust): the JK BMS decoder, the share crypto, the rules and the stored history, the same code BatRay's page uses. */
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

    /** A share message sealed for the relay (base64), or null. */
    public static native @Nullable String seal(String key, byte[] iv, String text);

    /** One of BatRay's rules: {f, a} -> {r} or {e}; see core. */
    public static native @Nullable String core(String call);

    /** A sealed message opened with the share key, or null. */
    public static native @Nullable String unseal(String key, String b64);

    /** Opens the stored history in `dir`; null when it is open. */
    public static native @Nullable String store_open(String dir, double now);

    /** One of the store's calls: {op, ..} -> {ok} or {error}; see history. */
    public static native @Nullable String store(String call);

    /** Smart plugs, Shelly and Sonoff: {f, a} -> {r} or {e}; see plugs. */
    public static native @Nullable String home(String call);

    /** A Tuya plug's link begins anew; null, or why not. */
    public static native @Nullable String tuya_open(int id, String cfg);

    /** One step of a Tuya plug's loop -> {r} or {e}. */
    public static native @Nullable String tuya_step(int id, String step);

    public static native void tuya_close(int id);
}
