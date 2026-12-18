package com.clearevo.libbluetooth_gnss_service;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothProfile;

/**
 * What a trace needs to tell why a Bluetooth Classic connect failed (R39-2): how long ago this
 * receiver's previous link ended in this process and how long it was up, whether the phone has
 * a Bluetooth audio device connected (A2DP, headset: yes / no only, never a name or address),
 * and the adapter's state. Kinds and numbers only. The lines are pure; `probe` is the shell.
 */
public final class connect_evidence {
    public static final int UNKNOWN = -1, NO = 0, YES = 1;

    /** the phone's Bluetooth state as the lines need it */
    public static final class bt {
        public final int a2dp, headset; // UNKNOWN / NO / YES
        public final String adapter; // on / off / turning on / turning off / unknown

        public bt(int a2dp, int headset, String adapter) {
            this.a2dp = a2dp;
            this.headset = headset;
            this.adapter = adapter;
        }
    }

    public interface probe {
        bt now();
    }

    /** tests: instead of the phone's adapter */
    public static volatile probe probe_test;

    private connect_evidence() {
    }

    public static bt now() {
        try {
            final probe p = probe_test;
            if (p != null)
                return p.now();
            return new bt(profile(BluetoothProfile.A2DP), profile(BluetoothProfile.HEADSET), adapter());
        } catch (Throwable tr) { // evidence never fails a connect
            return new bt(UNKNOWN, UNKNOWN, "unknown");
        }
    }

    public static boolean audio_connected(bt b) {
        return b != null && (b.a2dp == YES || b.headset == YES);
    }

    @SuppressLint("MissingPermission") // the app holds BLUETOOTH_CONNECT to connect to the receiver at all; a refusal is "unknown"
    static int profile(int profile) {
        try {
            return BluetoothAdapter.getDefaultAdapter().getProfileConnectionState(profile) == BluetoothAdapter.STATE_CONNECTED ? YES : NO;
        } catch (Throwable tr) { // SecurityException, no adapter
            return UNKNOWN;
        }
    }

    static String adapter() {
        try {
            return adapter_text(BluetoothAdapter.getDefaultAdapter().getState());
        } catch (Throwable tr) {
            return "unknown";
        }
    }

    static String adapter_text(int state) {
        switch (state) {
        case BluetoothAdapter.STATE_ON:
            return "on";
        case BluetoothAdapter.STATE_OFF:
            return "off";
        case BluetoothAdapter.STATE_TURNING_ON:
            return "turning on";
        case BluetoothAdapter.STATE_TURNING_OFF:
            return "turning off";
        default:
            return "unknown";
        }
    }

    // ---- this process's previous link per receiver: one entry (the app connects one receiver) ----

    private static final Object PREV = new Object(); // guards the three fields; nothing is called under it
    private static String prev_key;
    private static long prev_end_ns, prev_up_ms;

    /** a link that was up has ended; key = the receiver (compared only, never logged) */
    public static void link_ended(String key, long up_ms, long now_ns) {
        synchronized (PREV) {
            prev_key = key == null ? "" : key;
            prev_end_ns = now_ns;
            prev_up_ms = Math.max(0, up_ms);
        }
    }

    /** {ms since the previous link of this receiver ended, ms it was up}, null = none in this process */
    public static long[] prev(String key, long now_ns) {
        synchronized (PREV) {
            if (prev_key == null || !prev_key.equals(key == null ? "" : key))
                return null;
            return new long[]{Math.max(0, (now_ns - prev_end_ns) / 1_000_000L), prev_up_ms};
        }
    }

    public static void prev_clear() {
        synchronized (PREV) {
            prev_key = null;
        }
    }

    static String yn(int v) {
        return v == YES ? "yes" : v == NO ? "no" : "unknown";
    }

    static String audio_text(bt b) {
        if (b == null)
            return "bt audio: a2dp unknown, headset unknown";
        return "bt audio: a2dp " + yn(b.a2dp) + ", headset " + yn(b.headset);
    }

    /** the one line of a Classic connect whose tries are all spent */
    public static String fail_line(int tries, long elapsed_ms, long[] prev, bt b) {
        return "connect: failed after " + tries + " socket " + (tries == 1 ? "try" : "tries") + " in " + elapsed_ms + " ms | previous link: "
                + (prev == null ? "none" : "ended " + prev[0] / 1000 + " s ago, was up " + prev[1] / 1000 + " s")
                + " | " + audio_text(b) + " | adapter " + (b == null || b.adapter == null ? "unknown" : b.adapter);
    }

    /** the line of the socket try that connected */
    public static String up_line(int tries, long elapsed_ms, bt b) {
        return "connect: socket connected on try " + tries + " after " + elapsed_ms + " ms | " + audio_text(b);
    }
}
