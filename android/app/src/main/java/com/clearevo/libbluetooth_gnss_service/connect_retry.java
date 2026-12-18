package com.clearevo.libbluetooth_gnss_service;

/**
 * Bluetooth Classic connect tries (R37-1): Android's RFCOMM connect() fails now and then with
 * "read failed, socket might closed or timeout" and takes the next one, so one connect makes up
 * to TRIES socket tries GAP_MS apart before it counts as one failed connect. Pure rules; the
 * loop is in rfcomm_conn_mgr.connect().
 */
public final class connect_retry {
    public static final int TRIES = 3;
    public static final long GAP_MS = 1500;
    // No new try once a connect has taken this long: with one more try (about 10 s) the whole
    // connect stays under the service's 60 s connect watchdog.
    public static final long BUDGET_MS = 30_000;
    static final long JVM_TEST_GAP_MS = 20;

    /** tests: another gap (0 = the default) */
    public static volatile long gap_ms_test;

    private connect_retry() {
    }

    /** after a failed socket try: make another? */
    public static boolean again(int tries_done, boolean closed, long elapsed_ms) {
        return again(tries_done, closed, elapsed_ms, TRIES, BUDGET_MS);
    }

    static boolean again(int tries_done, boolean closed, long elapsed_ms, int tries, long budget_ms) {
        if (closed || tries_done < 1)
            return false;
        return tries_done < tries && elapsed_ms >= 0 && elapsed_ms < budget_ms;
    }

    public static long gap_ms() {
        return gap_ms(gap_ms_test, System.getProperty(experimental_store.JVM_TEST_PROP) != null);
    }

    static long gap_ms(long test_ms, boolean jvm_test) {
        if (test_ms > 0)
            return test_ms;
        return jvm_test ? JVM_TEST_GAP_MS : GAP_MS;
    }

    /** the trace line of a failed try that is followed by another; never the exception's text */
    public static String try_line(int tries_done, int tries, Throwable e, long gap_ms) {
        return "connect: socket try " + tries_done + " of " + tries + " failed ("
                + (e == null ? "unknown" : e.getClass().getSimpleName()) + "), trying again in " + gap_ms + " ms";
    }

    /** the notification's text while a later try runs */
    public static String status_text(int next_try, int tries) {
        return "Try " + next_try + " of " + tries;
    }
}
