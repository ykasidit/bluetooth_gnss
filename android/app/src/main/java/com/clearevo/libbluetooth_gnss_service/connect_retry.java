package com.clearevo.libbluetooth_gnss_service;

/**
 * Bluetooth Classic connect tries (R37-1, R39-1): Android's RFCOMM connect() fails now and then
 * with "read failed, socket might closed or timeout" and takes a later one, so one connect makes
 * up to TRIES socket tries GAP_MS apart before it counts as one failed connect. While the phone
 * has a Bluetooth audio device connected (A2DP or headset; on the owner's phone every try failed
 * for minutes then) it tries longer: AUDIO_GAP_MS apart until one connects, no new try can start
 * inside AUDIO_BUDGET_MS, or AUDIO_TRIES_MAX were made. The audio state is asked before each
 * further try, so the mode can change mid-connect; unknown counts as no audio. Pure rules; the
 * loop is in rfcomm_conn_mgr.connect().
 */
public final class connect_retry {
    public static final int TRIES = 3;
    public static final long GAP_MS = 1500;
    // No new try once a connect has taken this long: with one more try (about 10 s) the whole
    // connect stays under the service's 60 s connect watchdog.
    public static final long BUDGET_MS = 30_000;

    // hard cap: tries that fail at once end after 9 gaps, not after the budget
    public static final int AUDIO_TRIES_MAX = 10;
    public static final long AUDIO_GAP_MS = 2000;
    // No try STARTS at or after this point of a connect. The service's connect watchdog gives a
    // connect up at 60 s, so the last try has 15 s to end by itself; the tries seen in traces
    // took 0.6 to 9.2 s.
    public static final long AUDIO_BUDGET_MS = 45_000;
    static final long JVM_TEST_GAP_MS = 20;

    /** tests: another gap (0 = the default) */
    public static volatile long gap_ms_test;
    /** tests: another audio-mode budget (0 = the default) */
    public static volatile long audio_budget_ms_test;

    private connect_retry() {
    }

    /** after a failed socket try: make another after gap_ms? `audio` = Bluetooth audio is connected now */
    public static boolean again(int tries_done, boolean closed, long elapsed_ms, long gap_ms, boolean audio) {
        if (closed || tries_done < 1 || elapsed_ms < 0 || gap_ms < 0)
            return false;
        if (!audio)
            return tries_done < TRIES && elapsed_ms < BUDGET_MS;
        final long budget = audio_budget_ms_test > 0 ? audio_budget_ms_test : AUDIO_BUDGET_MS;
        return tries_done < AUDIO_TRIES_MAX && elapsed_ms < budget - gap_ms; // the next try would start in the budget
    }

    public static long gap_ms(boolean audio) {
        return gap_ms(gap_ms_test, System.getProperty(experimental_store.JVM_TEST_PROP) != null, audio);
    }

    static long gap_ms(long test_ms, boolean jvm_test, boolean audio) {
        if (test_ms > 0)
            return test_ms;
        if (jvm_test)
            return JVM_TEST_GAP_MS;
        return audio ? AUDIO_GAP_MS : GAP_MS;
    }

    /** the trace line of a failed try that is followed by another; never the exception's text */
    public static String try_line(int tries_done, Throwable e, long gap_ms, boolean audio) {
        return "connect: socket try " + tries_done + (audio ? "" : " of " + TRIES) + " failed ("
                + (e == null ? "unknown" : e.getClass().getSimpleName()) + "), trying again in " + gap_ms + " ms"
                + (audio ? " (bt audio connected: trying longer)" : "");
    }

    /** the notification's text while a later try runs; in the longer mode how many follow is not known */
    public static String status_text(int next_try, boolean audio) {
        return audio ? "Try " + next_try + AUDIO_TRY_HINT : "Try " + next_try + " of " + TRIES;
    }

    // hedged ("can"): seen on one phone with one receiver while the phone was connected to car audio
    static final String AUDIO_TRY_HINT = " - Bluetooth audio is connected, trying longer: it can make connecting slow";
    static final String AUDIO_FAIL_HINT = " This device is also connected to Bluetooth audio, which can make a receiver take several tries to connect.";

    /** a Classic connect's "Could not reach ..." reason, with the audio note when it applies */
    public static String fail_reason(String reason, boolean bt_audio) {
        if (reason == null || !bt_audio || !reason.startsWith("Could not reach "))
            return reason;
        return reason + AUDIO_FAIL_HINT;
    }
}
