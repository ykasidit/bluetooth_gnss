package com.clearevo.libbluetooth_gnss_service;

import com.clearevo.bluetooth_gnss.share_logic;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Live data: hands the engine what the parser does not see (the corrections, what is sent to the receiver and the caster,
 * the link's events), so the Live data page shows all of it in one list, in order. The rows hold positions: they live in
 * the engine's memory only (clearevo_engine inspect.rs, bounded) and never reach the trace. Never throws, never blocks.
 */
public final class live_rows {
    static final int CORR = 1, TX = 2, UP = 3;

    // the page translates these (live-data-logic.js EVENTS)
    static final String LINK_UP = "receiver connected", LINK_DOWN = "receiver disconnected", LINK_LOST = "receiver link lost";
    static final String CORR_UP = "corrections connected", CORR_DOWN = "corrections disconnected";

    private static volatile boolean native_ok = true; // false: a JVM test without the library

    private live_rows() {
    }

    private static final AtomicLong g_private_to = new AtomicLong(); // no viewer gets a line up to this one
    private static volatile boolean g_private; // the session (or the last one) is a DEMO shown on this phone only

    /** A link is being opened. The lines of a DEMO shown here only stay here, also when no relay was there to see it. */
    static void session(boolean shown_here_only) {
        if (g_private)
            g_private_to.set(last());
        g_private = shown_here_only;
    }

    /** The newest line that is never for a viewer. */
    public static long private_to() {
        return g_private ? last() : g_private_to.get();
    }

    /** The number of the newest line. */
    public static long last() {
        if (!native_ok)
            return 0;
        try {
            return share_logic.live_last_of(NativeParser.live_rows(-1, 0, 0));
        } catch (UnsatisfiedLinkError | NoClassDefFoundError | ExceptionInInitializerError t) {
            native_ok = false;
            return 0;
        }
    }

    static void corr(byte[] b) {
        bytes(CORR, b);
    }

    static void tx(byte[] b) {
        bytes(TX, b);
    }

    /** Positions sent to the caster; never the request (it carries the password). */
    static void up(byte[] b) {
        bytes(UP, b);
    }

    private static void bytes(int what, byte[] b) {
        if (!native_ok || b == null || b.length == 0)
            return;
        try {
            NativeParser.live_bytes(what, b);
        } catch (UnsatisfiedLinkError | NoClassDefFoundError | ExceptionInInitializerError t) {
            native_ok = false;
        }
    }

    static void event(String id) {
        if (!native_ok)
            return;
        try {
            NativeParser.live_event(id);
        } catch (UnsatisfiedLinkError | NoClassDefFoundError | ExceptionInInitializerError t) {
            native_ok = false;
        }
    }
}
