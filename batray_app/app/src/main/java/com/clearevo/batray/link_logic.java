package com.clearevo.batray;

// What to do on the link to one JK BMS, as pure tables (BatRay's page, conn-logic.js and jkbms.js linkStep, whose rules
// come from the owner's logs of these packs). All times are one monotonic clock in ms; NONE = it has not happened.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
public final class link_logic {
    private link_logic() {
    }

    public static final long NONE = -1;
    public static final int CMD_DEVICE_INFO = 0x97, CMD_CELL_INFO = 0x96;

    /** The clock of a link; tests run it faster. */
    public static final class limits {
        long stale_ms = 12_000;      // a BMS streams 2-3 times a second: this much silence = the link is gone
        long startup_ms = 20_000;    // a link that never gave a reading
        long handshake_ms = 1500;    // 0x96 waits for the device info at most this long
        long nudge_ms = 3000;
        long quick_ms = 1000;        // a first ask the BMS did not serve is repeated sooner
        int quick_asks = 3;
        long tick_ms = 250;
        int tries = 3;
        long gap_ms = 1500;          // Android refuses a first connect and takes the next
        // the page's waits (conn-logic.js): by rounds in a row without a reading
        long[] backoff_ms = {10_000, 10_000, 20_000, 40_000, 60_000};
        long[] quiet_ms = {3000, 3000, 6000, 12_000, 24_000, 48_000, 60_000}; // the link went quiet: the BMS is there
        long turn_ms = 60_000;       // one connect at a time, but none waits longer than this for another's
    }

    /** The marks of one link, written by its loop alone. */
    public static final class marks {
        long up = NONE, asked = NONE, first_cell = NONE, settings = NONE, rx = NONE, reading = NONE;
        int asks;
        boolean info;
    }

    public static final int NOTHING = 0, STALL = 1, HANDSHAKE = 2, ASK = 3, NUDGE = 4;

    /** The next thing to do on a link that is up. Never a periodic command: the BMS beeps at each one. */
    public static int step(marks m, long now, limits l) {
        if (m.reading == NONE ? now - m.up > l.startup_ms : now - m.reading > l.stale_ms)
            return STALL;
        if (m.asked == NONE)
            return m.info || now - m.up >= l.handshake_ms ? HANDSHAKE : NOTHING;
        if (m.first_cell == NONE) {
            // the clock runs from the last ask: this BMS chats for seconds without streaming
            final boolean served = m.settings != NONE && m.settings >= m.asked;
            return now - m.asked >= (!served && m.asks < l.quick_asks ? l.quick_ms : l.nudge_ms) ? ASK : NOTHING;
        }
        return now - Math.max(m.rx, m.asked) >= l.nudge_ms ? NUDGE : NOTHING;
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
