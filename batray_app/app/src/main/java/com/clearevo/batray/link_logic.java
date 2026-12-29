package com.clearevo.batray;

import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

// What to do on the link to one JK BMS: the core's rules (link.rs, which come from the owner's logs of these packs), asked
// with this app's clock. All times are one monotonic clock in ms; NONE = it has not happened.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
public final class link_logic {
    private link_logic() {
    }

    public static final long NONE = -1;
    public static final int CMD_DEVICE_INFO = 0x97, CMD_CELL_INFO = 0x96;

    private static final JSONObject K = core.object("constants").optJSONObject("link");

    private static long[] waits(int base_s, int n) {
        final long[] t = new long[n];
        for (int i = 0; i < n; i++)
            t[i] = Math.round(((Number) core.ask("backoff_s", base_s, i)).doubleValue() * 1000);
        return t;
    }

    /** The clock of a link; tests run it faster. */
    public static final class limits {
        long stale_ms = K.optLong("STALE_MS");
        long startup_ms = K.optLong("STARTUP_MS");
        long handshake_ms = K.optLong("HANDSHAKE_WAIT_MS");
        long nudge_ms = K.optLong("NUDGE_MS");
        long quick_ms = K.optLong("STARTUP_QUICK_MS");
        long tick_ms = 250;
        int tries = K.optInt("CONNECT_TRIES");
        long gap_ms = K.optLong("CONNECT_GAP_MS");
        // by rounds in a row without a reading; a link that went quiet is there, only its stream stopped
        long[] backoff_ms = waits(10, 6), quiet_ms = waits(3, 8);
        long turn_ms = 60_000;       // one connect at a time; a single try lasts at most 45 s
    }

    /** The marks of one link, written by its loop alone. */
    public static final class marks {
        long up = NONE, asked = NONE, first_cell = NONE, settings = NONE, rx = NONE, reading = NONE;
        int asks;
        boolean info;
    }

    public static final int NOTHING = 0, STALL = 1, HANDSHAKE = 2, ASK = 3, NUDGE = 4;

    private static @Nullable Object at(long t) {
        return t == NONE ? null : t + 1; // 0 is "never" to the rule, and this clock may start there
    }

    /** The next thing to do on a link that is up (the core's link_step). Never a periodic command: the BMS beeps at each. */
    public static int step(marks m, long now, limits l) {
        try {
            final JSONObject o = new JSONObject().put("now", now + 1).put("connectedAt", at(m.up)).put("lastDataAt", at(m.reading)).put("lastRxAt", at(m.rx)).put("firstCellAt", at(m.first_cell))
                    .put("askedAt", at(m.asked)).put("settingsAt", at(m.settings)).put("info", m.info).put("asks", m.asks);
            final JSONObject lim = new JSONObject().put("staleMs", l.stale_ms).put("startupMs", l.startup_ms).put("handshakeMs", l.handshake_ms).put("nudgeMs", l.nudge_ms).put("quickMs", l.quick_ms);
            switch (core.object("link_step", o, lim).optString("act")) {
                case "stall":
                    return STALL;
                case "handshake":
                    return HANDSHAKE;
                case "ask":
                    return ASK;
                case "nudge":
                    return NUDGE;
                default:
                    return NOTHING;
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The wait after `fails` rounds in a row without a reading (0 = the last link gave some). */
    public static long backoff(int fails, limits l) {
        return backoff(fails, false, l);
    }

    public static long backoff(int fails, boolean quiet, limits l) {
        final long[] t = quiet ? l.quiet_ms : l.backoff_ms;
        return t[Math.max(0, Math.min(fails, t.length - 1))];
    }

    /** The 20-byte request frame. */
    public static byte[] command(int cmd) {
        final byte[] f = new byte[20];
        f[0] = (byte) 0xaa;
        f[1] = 0x55;
        f[2] = (byte) 0x90;
        f[3] = (byte) 0xeb;
        f[4] = (byte) cmd;
        int sum = 0;
        for (int i = 0; i < 19; i++)
            sum += f[i] & 0xff;
        f[19] = (byte) sum;
        return f;
    }

    // ---- a Bluetooth stack that answers nobody any more: off and on again (Android 12 and older only) ----
    public static final long RESET_AFTER_MS = 10 * 60_000, RESET_MAX_WAIT_MS = 2 * 3600_000;

    /** No battery gave a reading for a long time although every one was tried: true = switch Bluetooth off and on.
     *  resets = how often that was done since the last reading: 10 min, 20, 40 ... at most every 2 h. */
    public static boolean reset_due(long now, long last_reading, long last_reset, int resets) {
        final long wait = Math.min(RESET_MAX_WAIT_MS, RESET_AFTER_MS << Math.min(resets, 8));
        return now - Math.max(last_reading, last_reset) >= wait;
    }
}
