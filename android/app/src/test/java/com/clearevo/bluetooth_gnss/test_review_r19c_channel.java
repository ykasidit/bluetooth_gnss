package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Review round R19, reviewer C: MainActivity's method-channel handler.
 *
 * R19-C1: a handler that sets no value (null) ended in
 *     log(TAG, "WARNING: return_success_val not set in mainactivity handler: " + method)
 * and null is the everyday answer of "take_ntrip_import" and "take_track_import" (nothing was
 * opened with the app), which the app asks in its 2 s check: two trace lines every 2 s for as
 * long as the app's process lives, about 86000 a day ("session_info" without a service and
 * "geoid_info" without a model wrote it too).
 *
 * Also: an unknown method was answered twice (notImplemented, then success(false) below it);
 * Flutter throws "Reply already submitted" on the second.
 *
 * The handler is a lambda in configureFlutterEngine and cannot run on a JVM (as the other
 * MainActivity tests): its end is read from the source.
 */
public class test_review_r19c_channel {
    static String tail() throws Exception {
        final String main = test_review_r14c_surface.src("app_calls.java");
        final int from = main.indexOf("result.notImplemented();");
        final int to = main.indexOf("// the end of handle()", from);
        assertTrue("the handler's end", from > 0 && to > from);
        return main.substring(from, to);
    }

    @Test
    public void r19_c1_a_handler_without_a_value_writes_no_line_per_call() throws Exception {
        final String t = tail();
        final int at = t.indexOf("return_success_val != null");
        assertTrue(at > 0);
        final String unset = t.substring(at);
        assertFalse("the answer \"nothing\" is asked for every 2 s: never a plain trace line per call:\n" + unset,
                unset.contains("log(TAG,") || unset.contains("Log.d(TAG,"));
        assertTrue("a method that should have set one is told once, then counted:\n" + unset, unset.contains("Log.repeat(TAG,"));
    }

    @Test
    public void r19_c1_the_methods_asked_every_2_s_may_answer_nothing() throws Exception {
        final String main = test_review_r14c_surface.src("app_calls.java");
        for (String m : new String[] {"take_ntrip_import", "take_track_import", "session_info", "geoid_info"}) {
            assertTrue("premise: " + m + " is a handler", main.contains("call.method.equals(\"" + m + "\")"));
            assertTrue(m + " answers nothing as a matter of course", main.contains("NULL_IS_AN_ANSWER") && null_ok_list(main).contains("\"" + m + "\""));
        }
    }

    static String null_ok_list(String main) {
        final int i = main.indexOf("NULL_IS_AN_ANSWER =");
        return i < 0 ? "" : main.substring(i, main.indexOf(";", i));
    }

    @Test
    public void an_unknown_method_is_answered_once() throws Exception {
        final String t = tail();
        final String after = t.substring("result.notImplemented();".length()).trim();
        assertTrue("nothing answers it a second time:\n" + t, after.startsWith("return;"));
    }
}
