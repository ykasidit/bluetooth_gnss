package com.clearevo.libbluetooth_gnss_service;

import java.util.Locale;

/**
 * The GGA sent to a caster from a position the person typed (pure). A VRS / nearest-base caster
 * needs a position; a receiver without GGA, or a person who does not want the receiver's
 * position sent, can give a fixed one instead (Lefebure's "Manual Lat-Lon").
 * The sentence is never written to the trace (it holds a position).
 */
public final class ntrip_gga {
    private ntrip_gga() {
    }

    /** "$GPGGA,hhmmss.00,ddmm.mmmmm,N,dddmm.mmmmm,E,1,10,1.0,0.0,M,0.0,M,,*CS\r\n"; null for a bad position. */
    public static String fixed(double lat, double lon, long utc_ms) {
        if (Double.isNaN(lat) || Double.isNaN(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180)
            return null;
        final long day_ms = Math.floorMod(utc_ms, 86_400_000L);
        final int h = (int) (day_ms / 3_600_000), m = (int) (day_ms / 60_000 % 60), s = (int) (day_ms / 1000 % 60);
        final String body = String.format(Locale.ROOT, "GPGGA,%02d%02d%02d.00,%s,%s,%s,%s,1,10,1.0,0.0,M,0.0,M,,",
                h, m, s, dm(Math.abs(lat), 2), lat < 0 ? "S" : "N", dm(Math.abs(lon), 3), lon < 0 ? "W" : "E");
        return "$" + body + "*" + String.format(Locale.ROOT, "%02X", checksum(body)) + "\r\n";
    }

    // degrees and decimal minutes, the integer degrees padded to deg_digits
    static String dm(double v, int deg_digits) {
        int d = (int) Math.floor(v);
        double min = (v - d) * 60;
        // 59.999995 would print as 60.00000
        if (Math.round(min * 100000) >= 6_000_000) {
            d += 1;
            min = 0;
        }
        return String.format(Locale.ROOT, "%0" + deg_digits + "d%08.5f", d, min);
    }

    static int checksum(String body) {
        int c = 0;
        for (int i = 0; i < body.length(); i++)
            c ^= body.charAt(i);
        return c & 0xff;
    }

    /** Due when none was sent yet (0) or every_ms passed; monotonic clock. */
    public static boolean due(long last_ns, long now_ns, long every_ms) {
        return last_ns == 0 || now_ns - last_ns >= every_ms * 1_000_000L;
    }
}
