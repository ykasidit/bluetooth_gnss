package com.clearevo.libbluetooth_gnss_service;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Why corrections are not flowing, in the words the screen shows (pure). Built from the failure
 * itself, never from its text as a whole: the text can carry the caster's host or answer lines.
 */
public final class ntrip_reason {
    private ntrip_reason() {
    }

    public static final String TIMED_OUT = "No data from the caster for 20 s: the base station may be offline";
    public static final String DROPPED = "The caster closed the stream";
    public static final String WAITING_GGA = "Waiting for the receiver's position (GGA) to send to the caster";

    static final Pattern STATUS = Pattern.compile("(?:ICY|HTTP/\\d(?:\\.\\d)?|RTSP/\\d\\.\\d)\\s+([1-5]\\d\\d)");

    /** The status code of a caster's first answer line in an exception message, or -1. */
    static int status_code(String msg) {
        if (msg == null)
            return -1;
        final Matcher m = STATUS.matcher(msg);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    public static String of(Throwable e) {
        if (e == null)
            return "Could not connect to the caster";
        final String msg = String.valueOf(e.getMessage());
        final String low = msg.toLowerCase(Locale.ROOT);
        for (Throwable c = e; c != null; c = c.getCause()) {
            if (c instanceof java.net.UnknownHostException)
                return "Cannot find the caster: no internet, or a wrong host name";
            if (c instanceof javax.net.ssl.SSLException)
                return "Secure connection (TLS) failed: check the TLS switch and the port";
            if (c instanceof java.net.ConnectException)
                return "The caster refused the connection: check the host and port";
            if (c instanceof java.net.SocketTimeoutException)
                return "The caster did not answer in time";
            if (c instanceof java.net.NoRouteToHostException)
                return "No route to the caster: check the internet connection";
        }
        final int code = status_code(msg);
        if (code == 401 || code == 403)
            return "The caster refused the user name or password";
        if (low.contains("mountpoint not available"))
            return "The caster does not offer this stream now";
        if (code == 404)
            return "The caster does not know this stream";
        if (code > 0 && code != 200)
            return "The caster answered with an error (" + code + ")";
        if (low.contains("invalid port"))
            return "The port must be a number from 1 to 65535";
        if (low.contains("failed to read http response header") || low.contains("ended inside its header"))
            return "The caster closed the connection without an answer";
        if (low.contains("header has more than"))
            return "The caster's answer was not NTRIP";
        if (low.contains("chunk"))
            return "The caster's data could not be read (bad chunked data)";
        return "Could not connect to the caster";
    }
}
