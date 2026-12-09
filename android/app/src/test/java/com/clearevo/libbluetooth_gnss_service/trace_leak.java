package com.clearevo.libbluetooth_gnss_service;

import java.util.regex.Pattern;

/**
 * "Is this personal value in the trace?" for tests, exact about what it matches (R15-C1).
 * A plain substring search also hit the trace's own numbers: a line's time ("...:39.801:" holds
 * "39.80", "...:48.117:" holds "48.117"), an object or thread number ("start_connecting_thread
 * 875480712" holds "4807"), a test socket's port ("port: 48071") and a stack frame's line number.
 * Here the line's time and stack line numbers are not searched, and a value that starts or ends
 * with a digit must stand as its own number: no digit (or decimal point) before it, and for a
 * whole number no digit after it. A decimal value still matches with more decimals after it
 * ("39.80" finds "39.8011"), and "4807" still finds "4807.038", "N4807" and "=4807,".
 */
final class trace_leak {
    private trace_leak() {
    }

    static final Pattern LINE_TIME = Pattern.compile("(?m)^\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3}:");
    static final Pattern FRAME_LINE = Pattern.compile("\\.java:\\d+\\)");

    /** The trace without what the app numbers itself: each line's time, stack frames' line numbers. */
    static String body(String trace) {
        return FRAME_LINE.matcher(LINE_TIME.matcher(trace).replaceAll("")).replaceAll(".java)");
    }

    static boolean digit(char c) {
        return c >= '0' && c <= '9';
    }

    static boolean holds(String trace, String value) {
        if (trace == null || value == null || value.isEmpty())
            return false;
        final StringBuilder re = new StringBuilder();
        if (digit(value.charAt(0)))
            re.append("(?<![0-9])(?<![0-9]\\.)");
        re.append(Pattern.quote(value));
        if (digit(value.charAt(value.length() - 1)) && value.indexOf('.') < 0)
            re.append("(?![0-9])");
        return Pattern.compile(re.toString()).matcher(body(trace)).find();
    }
}
