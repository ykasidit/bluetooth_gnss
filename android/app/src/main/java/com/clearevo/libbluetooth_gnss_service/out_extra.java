package com.clearevo.libbluetooth_gnss_service;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/*
 * The session's experimental outputs (WP17): the NTRIP server / local caster (feature
 * "ntrip_server") and the UDP / Bluetooth NMEA output (feature "out_udp_bt"). Started and
 * stopped where the session's NMEA TCP output is (bluetooth_gnss_service.outputs_*), fed from
 * the same reader-thread call. An output whose experimental feature is off is not started; the
 * status says so ("exp_off") and the trace gets one counted line.
 */
public final class out_extra {
    private out_extra() {
    }

    static final String TAG = "btgnss_out_extra";
    public static final String EXP_NTRIP_SERVER = "ntrip_server";
    public static final String EXP_OUT_UDP_BT = "out_udp_bt";

    public interface exp_check {
        boolean allows(String id);
    }

    static final AtomicReference<ntrip_server.state> NS = new AtomicReference<>();
    static final AtomicReference<out_udp_bt.state> UB = new AtomicReference<>();
    static volatile int ns_exp_off, ub_exp_off; // 1 server / udp, 2 caster / bluetooth: asked for, refused

    /**
     * Pure: what start_shared would start from these args, as {udp/bluetooth NMEA, NTRIP server or
     * caster RTCM}. An output whose experimental switch is off counts for nothing. Dart mirrors it
     * (nmeaOutWanted's udpBt, rtcmOutWanted) for the idle line.
     */
    public static boolean[] wanted(Map<String, Object> a, exp_check exp, boolean demo_blocked) {
        if (demo_blocked)
            return new boolean[] {false, false};
        final boolean rtcm = ntrip_server.any(ntrip_server_rules.from_args(a), ntrip_server_rules.caster_from_args(a))
                && exp.allows(EXP_NTRIP_SERVER);
        final boolean nmea = out_udp_bt_rules.from_args(a).any() && exp.allows(EXP_OUT_UDP_BT);
        return new boolean[] {nmea, rtcm};
    }

    /** The session's outputs from its connect args; the old ones stopped first (ports freed). */
    public static void start_shared(Map<String, Object> a, exp_check exp, boolean demo_blocked) {
        stop_shared("new session");
        final ntrip_server_rules.config sc = ntrip_server_rules.from_args(a);
        final ntrip_server_rules.caster_config cc = ntrip_server_rules.caster_from_args(a);
        final out_udp_bt_rules.config uc = out_udp_bt_rules.from_args(a);
        ns_exp_off = 0;
        ub_exp_off = 0;
        if (demo_blocked && (ntrip_server.any(sc, cc) || uc.any())) {
            Log.d(TAG, "output: ntrip server / caster / udp / bluetooth off for a DEMO replay");
            return;
        }
        if (ntrip_server.any(sc, cc)) {
            if (exp.allows(EXP_NTRIP_SERVER)) {
                Log.d(TAG, ntrip_server_rules.for_log(sc) + "; " + ntrip_server_rules.caster_for_log(cc));
                stop(NS.getAndSet(ntrip_server.start(sc, cc)), "new session");
            } else {
                ns_exp_off = (sc.on ? 1 : 0) | (cc.on ? 2 : 0);
                Log.repeat(TAG, "experimental off: " + EXP_NTRIP_SERVER, "experimental: " + EXP_NTRIP_SERVER + " is turned off - output not started");
            }
        }
        if (uc.any()) {
            if (exp.allows(EXP_OUT_UDP_BT)) {
                Log.d(TAG, out_udp_bt_rules.for_log(uc));
                stop(UB.getAndSet(out_udp_bt.start(uc)), "new session");
            } else {
                ub_exp_off = (uc.udp ? 1 : 0) | (uc.bt ? 2 : 0);
                Log.repeat(TAG, "experimental off: " + EXP_OUT_UDP_BT, "experimental: " + EXP_OUT_UDP_BT + " is turned off - output not started");
            }
        }
    }

    /** A switch changed mid-session (R12-D2): a running output whose feature is now off stops. */
    public static void exp_changed(exp_check exp) {
        if (!exp.allows(EXP_NTRIP_SERVER)) {
            final ntrip_server.state ns = NS.getAndSet(null);
            if (ns != null) {
                ns_exp_off = (ns.cfg.on ? 1 : 0) | (ns.ccfg.on ? 2 : 0);
                Log.d(TAG, "experimental: " + EXP_NTRIP_SERVER + " was turned off - output stopped");
                ntrip_server.stop(ns, "experimental feature off");
            }
        }
        if (!exp.allows(EXP_OUT_UDP_BT)) {
            final out_udp_bt.state ub = UB.getAndSet(null);
            if (ub != null) {
                ub_exp_off = (ub.cfg.udp ? 1 : 0) | (ub.cfg.bt ? 2 : 0);
                Log.d(TAG, "experimental: " + EXP_OUT_UDP_BT + " was turned off - output stopped");
                out_udp_bt.stop(ub, "experimental feature off");
            }
        }
    }

    static void stop(Object st, String why) {
        if (st instanceof ntrip_server.state)
            ntrip_server.stop((ntrip_server.state) st, why);
        else if (st instanceof out_udp_bt.state)
            out_udp_bt.stop((out_udp_bt.state) st, why);
    }

    public static void stop_shared(String why) {
        ntrip_server.stop(NS.getAndSet(null), why);
        out_udp_bt.stop(UB.getAndSet(null), why);
    }

    /** One read from the receiver (reader thread). Never blocks. */
    public static void offer(byte[] buf, int n) {
        ntrip_server.offer(NS.get(), buf, n);
        out_udp_bt.offer(UB.get(), buf, n);
    }

    public static void link_up() {
        ntrip_server.link_up(NS.get());
        out_udp_bt.link_up(UB.get());
    }

    /** For Output status: both outputs' states and counts; "exp_off" when refused. */
    public static Map<String, Object> status() {
        final HashMap<String, Object> m = new HashMap<>();
        m.putAll(ntrip_server.status(NS.get()));
        m.putAll(out_udp_bt.status(UB.get()));
        final int n = ns_exp_off, u = ub_exp_off;
        if ((n & 1) != 0)
            m.put("server", "exp_off");
        if ((n & 2) != 0)
            m.put("caster", "exp_off");
        if ((u & 1) != 0)
            m.put("udp", "exp_off");
        if ((u & 2) != 0)
            m.put("bt", "exp_off");
        return m;
    }
}
