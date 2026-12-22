package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Service;
import android.content.Intent;

import com.clearevo.bluetooth_gnss.Util;
import com.clearevo.bluetooth_gnss.saved_args_writer;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;

/**
 * Final review round 16 (Fable): what Android's own restart (START_STICKY, onStartCommand(null), final 15) starts.
 * Each test fails on master e5fc92c for the reason its message gives.
 *
 * F1 (minor)  A session that ended on its own is started again. "A started service with no session stops itself"
 *     (idle_watch, R37-2) has one exception: "not while an alarm shows". The "Receiver link lost" alarm of a session
 *     that ended by a lost link (auto-reconnect off) or by the give-up count holds for good (alarm_rules.cond LINK:
 *     had_link && !link_up && ended_by_loss), so with that alarm switched on (every alarm preset has it) the service
 *     stays started for hours or days after the session ended, until the person's Disconnect. onStartCommand answered
 *     START_STICKY, so when Android ends that process (an update of Android System WebView, low memory) it calls
 *     onStartCommand(null) in a new process (ActiveServices.realStartServiceLocked: startRequested && callStart, no
 *     pending start), and args_of_start takes that as "a session Android ended": it connects with the saved settings.
 *     With auto-reconnect off the app connects by itself although the person's setting says a lost link is not tried
 *     again; after "Gave up after N tries ... Tap Connect to try again" it starts N tries again; the alarm that told
 *     the loss is gone without a word (a new process has no alarm state). Where it runs: Android 8-11 (Fire OS 7/8)
 *     always; 12-13 when the app is not battery-optimised or is in front; else the refusal notice "open Bluetooth
 *     GNSS to connect" replaces the reason the session ended with.
 *
 * F2 (minor)  A Tasker start's `config` is lost. README: `config: {bdaddr: "00:11:22:33:44:55", disable_ntrip: true}`
 *     chooses the receiver of that start; app_calls.handleExternalIntent applies it to a copy of the saved settings
 *     and never saves it. Until final 15 the restart got the start's own intent (START_REDELIVER_INTENT); now it
 *     reads the saved settings: the session Tasker started for receiver B is started again by Android for the saved
 *     receiver A (another receiver is connected, or "Could not connect"), and corrections Tasker switched off are on.
 *
 * Run: cd android && ./gradlew :app:testBtgnssDebugUnitTest --tests '*test_review_final16_fable'
 */
public class test_review_final16_fable {
    File trace;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_f16", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void close_trace() {
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
    }

    static test_review_log13.dirs_context dirs(String name) throws Exception {
        final test_review_log13.dirs_context c = (test_review_log13.dirs_context) test_review_round1.alloc(test_review_log13.dirs_context.class);
        c.files = Files.createTempDirectory(name).toFile();
        c.ext = c.files;
        return c;
    }

    static test_review_final15_fable.svc_files svc(test_review_log13.dirs_context c) throws Exception {
        final test_review_final15_fable.svc_files svc = (test_review_final15_fable.svc_files) test_review_ux8.svc(test_review_final15_fable.svc_files.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.fg = Collections.synchronizedList(new ArrayList<>());
        svc.wake = Collections.synchronizedList(new ArrayList<>());
        svc.ctx = c;
        test_review_ux3.set(svc, "m_bdaddr", "");
        return svc;
    }

    static void start(bluetooth_gnss_service svc, int id) throws Exception {
        svc.onStartCommand((Intent) test_review_round1.alloc(test_review_ux8.intent_class()), 0, id);
    }

    static void end(bluetooth_gnss_service svc) {
        Log.logObserver = null;
        svc.stop_auto_reconnect_thread();
        svc.close();
    }

    // ---- F1

    /** The alarm list an hour after a link that was up ended by a loss with no retry left (alarm_shell.inputs). */
    static int link_alarm_shown_after_an_hour() {
        final HashMap<String, Object> a = new HashMap<>();
        a.put(alarm_rules.K_LINK, true);
        final alarm_rules.cfg cf = alarm_rules.from_args(a);
        final alarm_rules.state st = new alarm_rules.state();
        final long s = 1_000_000_000L, t0 = 100 * s;
        alarm_rules.step(st, cf, new alarm_rules.inputs(t0, 1, 0, 0, true, t0, true, false, 0, false, false, Double.NaN, null));
        alarm_rules.outcome o = null;
        for (long t = t0 + s; t <= t0 + 3600 * s; t += 60 * s)
            o = alarm_rules.step(st, cf, new alarm_rules.inputs(t, 1, 0, 0, false, 0, false, true, 0, false, false, Double.NaN, null));
        return o.view.size();
    }

    @Test
    public void f1_a_session_that_ended_by_a_lost_link_is_not_started_again_by_android() throws Exception {
        final test_review_log13.dirs_context c = dirs("f16_f1");
        try (test_review_ux9.receiver rx = new test_review_ux9.receiver()) {
            final HashMap<String, Object> tap = test_review_ux9.tcp_args(rx.ss.getLocalPort(), false); // auto-reconnect off
            tap.put(alarm_rules.K_LINK, true);
            Util.save_connect_args(c, tap);
            // the session: connected, then the receiver is switched off; no retry (as on_rfcomm_disconnected ends it)
            final test_review_final15_fable.svc_files a = svc(c);
            try {
                test_review_ux8.intent_args = tap;
                start(a, 1);
                assertTrue("premise: the session's link came up", rx.wait_links(1, 10000));
                assertTrue("premise: connected", test_review_ux9.wait_until(a::is_bt_connected, 10000));
                a.m_link_lost = true;
                a.close();
                assertFalse("premise: the session is over", a.session_live());
            } finally {
                end(a);
            }
            assertTrue("premise: the saved settings are on disk", saved_args_writer.flush(10000));
            // its "Receiver link lost" alarm holds, and while an alarm shows the service is never stopped
            final boolean alarm = link_alarm_shown_after_an_hour() > 0;
            final long hour = 3_600_000_000_000L;
            final boolean stays_started = alarm && bluetooth_gnss_service.idle_step(true, false, true, 1, hour)[1] == 0;
            final boolean android_restarts = bluetooth_gnss_service.restart_policy(30) == Service.START_STICKY;
            if (!stays_started || !android_restarts)
                return; // an ended session no longer stays started: Android has nothing to start again
            // Android ends the process an hour later and starts the service again: a new service object, no intent
            final int links = rx.peers.size();
            final test_review_final15_fable.svc_files b = svc(c);
            try {
                b.onStartCommand(null, 0, 2);
                final boolean again = b.session_live() || rx.wait_links(links + 1, 3000);
                assertFalse("Auto-reconnect is off and the receiver link was lost an hour ago: the session ended (\"Receiver link"
                        + " lost\" alarm on, so the service stays started: idle_watch does not stop it while an alarm shows)."
                        + " Android then ended the process and called onStartCommand(null): the service connected to the"
                        + " receiver again by itself (notification: " + b.fg + "), a session that was over and that the"
                        + " person's settings say is not tried again. The same after \"Gave up after N tries\".",
                        again);
            } finally {
                end(b);
            }
        }
    }

    // ---- F2

    @Test
    public void f2_a_session_tasker_started_for_another_receiver_is_started_again_for_that_receiver() throws Exception {
        final test_review_log13.dirs_context c = dirs("f16_f2");
        try (test_review_ux9.receiver saved = new test_review_ux9.receiver(); test_review_ux9.receiver chosen = new test_review_ux9.receiver()) {
            // the last Connect tap in the app: receiver A
            Util.save_connect_args(c, test_review_ux9.tcp_args(saved.ss.getLocalPort(), false));
            // Tasker: bluetooth.CONNECT with config {receiver B, corrections off}, as app_calls.handleExternalIntent
            // builds the start: the saved settings with the overrides applied
            final HashMap<String, Object> tasker = Util.load_last_connect_args(c);
            tasker.put(bluetooth_gnss_service.BT_ARG_TCP_PORT, chosen.ss.getLocalPort());
            tasker.put(bluetooth_gnss_service.NTRIP_ARG_DISABLE, true);
            final test_review_final15_fable.svc_files a = svc(c);
            try {
                test_review_ux8.intent_args = tasker;
                start(a, 1);
                assertTrue("premise: Tasker's session connected to the receiver it named", chosen.wait_links(1, 10000));
                assertEquals("premise: not to the saved one", 0, saved.peers.size());
            } finally {
                end(a); // Android ends the process
            }
            assertTrue("premise: nothing waits to be written", saved_args_writer.flush(10000));
            assertEquals("premise: a restart is asked for", Service.START_STICKY, bluetooth_gnss_service.restart_policy(30));
            final test_review_final15_fable.svc_files b = svc(c);
            try {
                b.onStartCommand(null, 0, 2);
                final boolean same = chosen.wait_links(2, 5000);
                assertTrue("Tasker started the session with config {receiver B, disable_ntrip: true} (README, Tasker). Android"
                        + " ended the process and started the service again: it connected to "
                        + (saved.peers.isEmpty() ? "nothing" : "the receiver of the last Connect tap in the app (A)")
                        + ", corrections " + (b.m_disable_ntrip ? "off" : "ON") + ". The restart reads the saved connect"
                        + " settings, and a Tasker start's config is never in them.",
                        same && saved.peers.isEmpty() && b.m_disable_ntrip);
            } finally {
                end(b);
            }
        }
    }
}
