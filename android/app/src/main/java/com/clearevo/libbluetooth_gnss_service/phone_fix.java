package com.clearevo.libbluetooth_gnss_service;

/**
 * The phone's own position for the GGA sent to a caster (WP14, as Lefebure's "use phone
 * location"). Pure: fixes in, the one to use out; phone_loc_shell feeds it from LocationManager.
 *
 * While this app sends positions to Android, Android's gps / network / fused providers ARE this
 * app's test providers: their fixes are the receiver's own, marked mock. Those are refused (a
 * receiver position sent back as "the phone's" would hide that the phone has none), so with
 * sending on only a real fix from before the session started is used, while it is younger than
 * MAX_AGE_NS. The position is never written to the trace.
 * Lock: `s` itself, held for these few lines only; nothing is called out while it is held.
 */
public final class phone_fix {
    private phone_fix() {
    }

    public static final long MAX_AGE_NS = 600_000_000_000L; // 10 min

    public static final class state {
        double lat = Double.NaN, lon = Double.NaN;
        long at_ns; // elapsed-realtime clock of the accepted fix; 0 = none
        long refused_mock;
        long refused_bad;
        long accepted;
    }

    /** One fix from Android; true when taken. at_ns on the elapsed-realtime clock. */
    public static boolean offer(state s, double lat, double lon, boolean mock, long at_ns) {
        synchronized (s) {
            if (mock) {
                s.refused_mock++;
                return false;
            }
            if (Double.isNaN(lat) || Double.isNaN(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180 || (lat == 0 && lon == 0)
                    || at_ns <= 0) {
                s.refused_bad++;
                return false;
            }
            if (s.at_ns != 0 && at_ns < s.at_ns)
                return false; // an older fix (getLastKnownLocation after a live one)
            s.lat = lat;
            s.lon = lon;
            s.at_ns = at_ns;
            s.accepted++;
            return true;
        }
    }

    /** {lat, lon} of the newest real fix younger than MAX_AGE_NS, else null. */
    public static double[] pick(state s, long now_ns) {
        if (s == null)
            return null;
        synchronized (s) {
            if (s.at_ns == 0 || now_ns - s.at_ns > MAX_AGE_NS || now_ns - s.at_ns < -60_000_000_000L)
                return null;
            return new double[]{s.lat, s.lon};
        }
    }

    public static final String NO_FIX = "Waiting for the phone's own position to send to the caster";
    public static final String ONLY_MOCK = "No phone position for the caster: while this app sends positions to Android, the phone's location is the receiver's";
    public static final String NO_PERMISSION = "No phone position for the caster: this app may not use the phone's location";

    /** Why no phone GGA goes out now (the screen's words), or null when one can. */
    public static String reason(state s, long now_ns, boolean permitted) {
        if (!permitted)
            return NO_PERMISSION;
        if (pick(s, now_ns) != null)
            return null;
        if (s == null)
            return NO_FIX;
        synchronized (s) {
            return s.refused_mock > 0 ? ONLY_MOCK : NO_FIX;
        }
    }

    /** For the trace: counts only, never a position. */
    public static String for_log(state s) {
        if (s == null)
            return "phone position: none";
        synchronized (s) {
            return "phone position: " + s.accepted + " taken, " + s.refused_mock + " refused (this app's own mock), " + s.refused_bad + " refused (bad)";
        }
    }
}
