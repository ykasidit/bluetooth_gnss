package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Service;
import android.content.Context;
import android.content.Intent;

import com.clearevo.bluetooth_gnss.Util;
import com.clearevo.bluetooth_gnss.saved_args_writer;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;

/**
 * Final review round 15 (Fable), "Android is not the JVM", continued: what Android does with the answer
 * START_REDELIVER_INTENT (final 14's restart), and what the mock_app_lost check does once it is true.
 * Each test fails on master 949d8e9 for the reason its message gives.
 *
 * F1 (major)  restart_policy answers START_REDELIVER_INTENT so that "a session Android ended is started again so the
 *     person is told". Android does not start it again soon: ActiveServices.scheduleServiceRestartLocked puts every
 *     delivered start back and sets the restart delay to TWICE the time since that start was delivered
 *         long dur = SystemClock.uptimeMillis() - si.deliveredTime;  dur *= 2;  if (minDuration < dur) minDuration = dur;
 *     (the same lines in android-8.1.0_r81 :1922, 10.0.0_r47 :2367, 12.1.0_r27 :3510, 13.0.0_r84 :3738,
 *     14.0.0_r75 :5077, 15.0.0_r36 :5303, 16.0.0_r4 :5496), posted with Handler.postAtTime on the uptime clock (deep
 *     sleep does not count), and the same function takes the foreground notification away at once
 *     (cancelForegroundNotificationLocked). A session that was up for an hour when Android System WebView was updated
 *     (or the process was killed for memory) therefore loses its notification at once, and the restart - on Android
 *     12+ the refusal notice "open Bluetooth GNSS to connect", on 8-11 the reconnect - comes two hours of awake time
 *     later; after a day's drive, two days later. Until then nothing is said and the test providers stay registered.
 *     Only opening the app brings it forward (bindService unschedules the restart and the kept start is delivered).
 *     A start that is NOT kept (START_STICKY: serviceDoneExecutingLocked removes the delivered start) restarts after
 *     SERVICE_RESTART_DURATION, 1 s, with a null intent - the saved connect settings (last_connect_dev.json) are
 *     what such a start would read, as the boot and Tasker starts do.
 *
 * F2 (minor)  The same mechanism, second effect: the start Android keeps is the Connect tap's. What the person
 *     changed while connected (Settings > Sent to Android: "Send positions to Android" off, Remove offset, antenna
 *     height, hold; all sent live with setLiveArgs and written to last_connect_dev.json by Util.live_args) is not
 *     in it. A session Android ended and started again (by itself on Android 8-11; on every version when the person
 *     opens the app while the restart is pending) runs with the Connect tap's values: positions go to Android again
 *     after the person turned that off, a removed test offset is applied again.
 *
 * F3 (minor)  mock_app_lost (final 14): once another mock location app (or None) is chosen, every 5 s check writes
 *     "setMock: no longer the selected mock location app" again and deactivates again, for as long as the session
 *     lasts. The fix path keeps coming there because m_gms_ok stays true on a phone with Play services (the send
 *     block's "m_gms_ok || a provider registered"). deactivate also drops the Play services client and its failure
 *     stamp, so each 5 s a new client is made and setMockMode(true) / setMockLocation are tried and fail again (their
 *     two "changed" trace lines included: the status is forgotten by the same deactivate). 17,280 lines a day for
 *     the first line alone; CLAUDE.md section 5: "a repeating failure is one line per change plus a count".
 *
 * Run: cd android && ./gradlew :app:testBtgnssDebugUnitTest --tests '*test_review_final15_fable'
 */
public class test_review_final15_fable {
    File trace;
    private boolean was_active;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_f15", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        was_active = bluetooth_gnss_service.g_mock_location_active;
    }

    @After
    public void close_trace() {
        bluetooth_gnss_service.g_mock_location_active = was_active;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
    }

    String text() throws Exception {
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    static int count(String all, String what) {
        int n = 0;
        for (int at = all.indexOf(what); at >= 0; at = all.indexOf(what, at + 1))
            n++;
        return n;
    }

    // ---- F1

    static final long SERVICE_RESTART_DURATION_MS = 1000; // ActivityManagerConstants.DEFAULT_SERVICE_RESTART_DURATION

    /**
     * ActiveServices.scheduleServiceRestartLocked, first restart of a service whose one start was delivered
     * delivered_ago_ms ago: a kept start (START_REDELIVER_INTENT) doubles its age into the delay; START_STICKY keeps
     * no start (serviceDoneExecutingLocked: findDeliveredStart(startId, false, true) removes it).
     */
    static long aosp_restart_delay_ms(int policy, long delivered_ago_ms) {
        long min = SERVICE_RESTART_DURATION_MS;
        if (policy == Service.START_REDELIVER_INTENT) {
            final long dur = delivered_ago_ms * 2;
            if (min < dur)
                min = dur;
        }
        return min;
    }

    @Test
    public void f1_a_session_android_ended_is_started_again_soon_not_after_twice_its_age() {
        final long hour = 3_600_000L;
        for (int sdk : new int[] {26, 30, 31, 33, 34, 36}) {
            final int policy = bluetooth_gnss_service.restart_policy(sdk);
            assertTrue("premise: a restart is asked for (final 14 F1), Android " + sdk, policy != Service.START_NOT_STICKY);
            final long delay = aosp_restart_delay_ms(policy, hour);
            assertTrue("Android " + sdk + ": a session connected for 1 h whose process Android ends (an update of Android System"
                    + " WebView, low memory) is started again " + delay / 60000 + " min of awake time later (a day's session: "
                    + aosp_restart_delay_ms(policy, 24 * hour) / hour + " h). onStartCommand answers START_REDELIVER_INTENT, and"
                    + " ActiveServices.scheduleServiceRestartLocked delays a kept start by twice its age (dur *= 2; minDuration ="
                    + " dur) and removes the foreground notification at once: until then the person is told nothing, on Android"
                    + " 12+ the notice \"open Bluetooth GNSS to connect\" comes that late, on 8-11 the receiver is connected"
                    + " again that late.",
                    delay <= 60_000);
        }
    }

    // ---- F2

    /** The real service with a files dir: what a start reads when it asks for the saved connect settings. */
    public static class svc_files extends test_review_ux9.svc9 {
        public Context ctx;

        @Override
        public Context getApplicationContext() {
            return ctx;
        }
    }

    @Test
    public void f2_a_session_android_started_again_keeps_what_the_person_changed_while_connected() throws Exception {
        final test_review_log13.dirs_context c = (test_review_log13.dirs_context) test_review_round1.alloc(test_review_log13.dirs_context.class);
        c.files = Files.createTempDirectory("f15_saved").toFile();
        try (test_review_ux9.receiver rx = new test_review_ux9.receiver()) {
            // the Connect tap: positions are sent to Android, with a test offset of 25 m
            final HashMap<String, Object> tap = test_review_ux9.tcp_args(rx.ss.getLocalPort(), false);
            tap.put(mock_opts.ARG_SEND, true);
            tap.put(bluetooth_gnss_service.BT_ARG_MOCK_LAT_OFFSET_METERS, 25.0);
            Util.save_connect_args(c, tap);
            // while connected: "Send positions to Android" off and Remove offset (MainActivity setLiveArgs ->
            // Util.live_args: the running service, and the saved connect settings)
            final HashMap<String, Object> live = new HashMap<>();
            live.put(mock_opts.ARG_SEND, false);
            live.put(bluetooth_gnss_service.BT_ARG_MOCK_LAT_OFFSET_METERS, 0.0);
            Util.live_args(c, false, null, null, live);
            assertTrue("premise: the saved settings were written", saved_args_writer.flush(10000));
            assertEquals("premise: the saved connect settings hold the person's choice", Boolean.FALSE, Util.load_last_connect_args(c).get(mock_opts.ARG_SEND));

            // Android ends the process and starts the service again: a new process, a new service object
            final svc_files svc = (svc_files) test_review_ux8.svc(svc_files.class, bluetooth_gnss_service.SOURCE_TCP);
            svc.fg = Collections.synchronizedList(new ArrayList<>());
            svc.wake = Collections.synchronizedList(new ArrayList<>());
            svc.ctx = c;
            test_review_ux3.set(svc, "m_bdaddr", "");
            final int policy = bluetooth_gnss_service.restart_policy(30);
            try {
                if (policy == Service.START_REDELIVER_INTENT) {
                    test_review_ux8.intent_args = tap; // the start Android kept: the Connect tap's
                    svc.onStartCommand((Intent) test_review_round1.alloc(test_review_ux8.intent_class()), Service.START_FLAG_REDELIVERY, 1);
                } else {
                    assertEquals("premise: a restart is asked for", Service.START_STICKY, policy);
                    svc.onStartCommand(null, 0, 1); // no start kept: Android gives none
                }
                assertFalse("premise: the restarted session went foreground", svc.fg.isEmpty());
                final boolean sends = mock_opts.or_default(svc.m_mock_opts).send;
                final double offset = svc.mock_lat_offset_meters;
                assertTrue("The person turned \"Send positions to Android\" off and removed the 25 m test offset while connected"
                        + " (the saved connect settings say so). Android ended the process and started the service again with"
                        + " the start it kept, the Connect tap's: the session now runs with send=" + sends + ", test offset "
                        + offset + " m. Positions go to other apps again, 25 m off.",
                        !sends && offset == 0.0);
            } finally {
                Log.logObserver = null;
                svc.stop_auto_reconnect_thread();
                svc.close();
            }
        }
    }

    // ---- F3

    @Test
    public void f3_another_mock_app_chosen_is_told_once_not_every_5_s() throws Exception {
        // m_gms_ok is true in this service, as on a phone with Play services after activate_mock_location
        final test_review_r3c.svc_sent svc = test_review_r3c.sent_svc();
        HashMap<String, Object> p = test_review_r1.rmc_params();
        svc.onPositionUpdate(p);
        assertTrue("premise: the selected mock app's fix is reported as sent", bluetooth_gnss_service.mock_taken(p));
        svc.appop = test_review_ux7.svc7.APPOP_ERRORED; // Developer options > Select mock location app > None
        final String line = "no longer the selected mock location app";
        final int minutes = 10;
        for (int s = 0; s < minutes * 60; s++) { // 1 Hz
            if (s % 5 == 0)
                svc.m_next_appop_check_ms = 0; // MOCK_APPOP_CHECK_MS have passed
            p = test_review_r1.rmc_params();
            svc.onPositionUpdate(p);
            assertFalse("premise: nothing is said to be sent any more (second " + s + ")", bluetooth_gnss_service.mock_taken(p));
        }
        final String all = text();
        final int told = count(all, line);
        assertTrue("premise: the change was seen and told", told >= 1);
        assertTrue("None chosen as the mock location app, the session left connected for " + minutes + " min: \"" + line + "\" was"
                + " written " + told + " times (" + told * 6 * 24 + " lines a day), one per 5 s check (each check also"
                + " deactivates again, which on a phone drops the Play services client and its failure stamp: fused_mock then"
                + " makes a new client and asks for mock mode again; the JVM's Location stub stops before that call)."
                + " The trace has " + test_review_log7.lines(all) + " lines for these " + minutes + " min.",
                told <= 2);
    }
}
