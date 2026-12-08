package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Review round R2, reviewer C: the Java service over days to months. Each test failed on the
 * base (ef95b62) for the reason its comment gives.
 */
public class test_review_r2c {

    File trace;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_r2c", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        bluetooth_gnss_service.g_mock_location_active = false;
    }

    @After
    public void close_trace() throws Exception {
        bluetooth_gnss_service.g_mock_location_active = false;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
    }

    String text() throws Exception {
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    static final long S = 1_000_000_000L;

    // the main thread's part of a race, run at a chosen point of the fix path (the reader thread)
    public static class svc_race extends test_review_r1.svc_refused {
        public volatile Runnable at_clock, at_cep, at_compass_start;
        public volatile compass_shell next_compass;

        @Override
        long elapsed_realtime_ns() {
            final Runnable r = at_clock;
            at_clock = null;
            if (r != null)
                r.run();
            return super.elapsed_realtime_ns();
        }

        @Override
        public double get_connected_device_CEP() {
            // asked more than once per fix: the race is run at setMock's own question,
            // after it copied the options and activated, before it sets the providers
            final Runnable r = at_cep;
            if (r != null && in_set_mock()) {
                at_cep = null;
                r.run();
            }
            return 5.0;
        }

        static boolean in_set_mock() {
            for (StackTraceElement e : new Throwable().getStackTrace())
                if (e.getMethodName().equals("setMock"))
                    return true;
            return false;
        }

        @Override
        compass_shell compass_start() {
            final Runnable r = at_compass_start;
            at_compass_start = null;
            if (r != null)
                r.run();
            return next_compass;
        }
    }

    static svc_race race_svc() throws Exception {
        final svc_race svc = (svc_race) test_review_round1.alloc(svc_race.class);
        svc.notes = java.util.Collections.synchronizedList(new ArrayList<>());
        svc.loss_calls = new AtomicInteger();
        svc.loss_handled = new AtomicInteger();
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_wake_guard", new Object());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_TCP);
        test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2");
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "registered_test_providers", new java.util.HashSet<String>());
        test_review_ux3.set(svc, "providers_to_mock", new String[]{"fused", "gps", "network"}); // no constructor ran
        svc.appop = 0; // the selected mock location app
        return svc;
    }

    static mock_opts.opts opts(boolean send, boolean compass) {
        final Map<String, Object> a = new HashMap<>();
        a.put(mock_opts.ARG_SEND, send);
        a.put(mock_opts.ARG_COMPASS, compass);
        return mock_opts.from_args(a);
    }

    // R2-C1  bluetooth_gnss_service.setMock: the fix path (the receiver's read thread) read the
    // mock options once at its top and then activated and set the providers on that copy.
    // "Send positions to Android" turned off (main thread: mock_opts_set -> deactivate) while a
    // fix was on its way - at 10 Hz a fix is on its way a few percent of the time - was undone
    // by that fix: it registered the test providers again. Every later fix sees "off" and
    // neither feeds nor removes them, so until Disconnect Android's gps / network / fused are
    // test providers nobody feeds: Google Maps has no position at all, with the switch saying
    // the phone's own location is in use. Failed on the base: the activation ran after the off.
    @Test
    public void r2_c1_a_fix_on_its_way_does_not_activate_the_providers_after_send_was_turned_off() throws Exception {
        final svc_race svc = race_svc();
        svc.mock_opts_set(opts(true, false));
        svc.at_clock = () -> svc.mock_opts_set(opts(false, false)); // the person's tap lands here
        svc.onPositionUpdate(test_review_r1.rmc_params());
        final String t = text();
        assertFalse("the fix path threw:\n" + t, t.contains("onPositionUpdate exception"));
        final int off = t.indexOf("mock options: send off");
        assertTrue("premise: the switch went off during the fix:\n" + t, off >= 0);
        assertFalse("the providers were activated after \"Send positions to Android\" went off:\n" + t.substring(off),
                t.substring(off).contains("activate_mock_location"));
        assertFalse(bluetooth_gnss_service.g_mock_location_active);
    }

    // R2-C1, second window: the switch goes off after the fix activated and before it sets the
    // providers. With Play services (m_gms_ok) the set loop ran on the fix's old copy of the
    // options: on a phone that is fused_mock() -> a new client and setMockMode(true), left on
    // until Disconnect. On the JVM the loop shows as one refused set per provider (the android
    // stub); the test asserts the loop is not entered at all once the switch is off.
    @Test
    public void r2_c1_a_fix_on_its_way_sets_no_provider_after_send_was_turned_off() throws Exception {
        final svc_race svc = race_svc();
        svc.mock_opts_set(opts(true, false));
        bluetooth_gnss_service.g_mock_location_active = true; // active since an earlier fix
        svc.registered_test_providers.add("gps");
        test_review_ux3.set(svc, "m_gms_ok", true);
        svc.at_cep = () -> svc.mock_opts_set(opts(false, false));
        final HashMap<String, Object> p = test_review_r1.rmc_params();
        svc.onPositionUpdate(p);
        final String t = text();
        assertFalse("the fix path threw:\n" + t, t.contains("onPositionUpdate exception"));
        final int off = t.indexOf("mock options: send off");
        assertTrue("premise: the switch went off during the fix:\n" + t, off >= 0);
        assertFalse("a provider was set after \"Send positions to Android\" went off:\n" + t.substring(off),
                t.substring(off).contains("setTestProviderLocation"));
        assertTrue("the fix still reaches the screen and the recording: " + p.keySet(), p.containsKey("alt_type"));
    }

    // negative: with the switch on, the same fix does go to the set loop (the premise of the test above)
    @Test
    public void r2_c1_with_send_on_the_fix_goes_to_the_providers() throws Exception {
        final svc_race svc = race_svc();
        svc.mock_opts_set(opts(true, false));
        bluetooth_gnss_service.g_mock_location_active = true;
        svc.registered_test_providers.add("gps");
        test_review_ux3.set(svc, "m_gms_ok", true);
        svc.onPositionUpdate(test_review_r1.rmc_params());
        assertTrue(text(), text().contains("setTestProviderLocation"));
    }

    static List<?> active(bluetooth_gnss_service svc) {
        return (List<?>) alarm_shell.status(svc).get("active");
    }

    // R2-C2  bluetooth_gnss_service.note_fix_state: the "No position sent for N s" alarm counts
    // from the last fix sent, "or a usable one when nothing may be sent" - written for a DEMO
    // replay that is not mocked, forgotten for "Send positions to Android" off (fix state 4).
    // With that switch off (its text: "the receiver is connected and shown here only") the
    // alarm started N s after link-up and never ended, sounding every 15 s for the whole
    // session with a receiver that has a valid fix. Failed on the base: the alarm was shown.
    @Test
    public void r2_c2_no_position_alarm_stays_off_when_sending_is_turned_off_and_the_fix_is_valid() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(test_review_log3.svc_no_ctx.class);
        test_review_ux3.set(svc, "m_mock_opts", opts(false, false));
        svc.set_alarms(test_alarms.args(alarm_rules.K_NOFIX_S, 5));
        final long t0 = System.nanoTime();
        svc.m_link_up_ns = t0 - 60 * S; // connected a minute ago
        final alarm_shell.loop l = new alarm_shell.loop();
        for (int i = 0; i < 20; i++) {
            svc.note_fix_state(true, false); // a valid fix; nothing is sent: the switch is off
            alarm_shell.tick(svc, l, System.nanoTime());
        }
        assertTrue("the alarm is shown with a valid fix and sending turned off by the person: " + alarm_shell.status(svc),
                active(svc).isEmpty());
    }

    // negative: sending on, a valid fix that no provider took - that is "no position sent"
    @Test
    public void r2_c2_no_position_alarm_still_fires_when_no_provider_takes_the_fix() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(test_review_log3.svc_no_ctx.class);
        test_review_ux3.set(svc, "m_mock_opts", opts(true, false));
        svc.set_alarms(test_alarms.args(alarm_rules.K_NOFIX_S, 5));
        svc.m_link_up_ns = System.nanoTime() - 60 * S;
        final alarm_shell.loop l = new alarm_shell.loop();
        for (int i = 0; i < 3; i++) {
            svc.note_fix_state(true, false);
            alarm_shell.tick(svc, l, System.nanoTime());
        }
        assertEquals(alarm_shell.status(svc).toString(), 1, active(svc).size());
        // and no fix at all with the switch off is still an alarm: the receiver has no position
        final bluetooth_gnss_service off = (bluetooth_gnss_service) test_review_round1.alloc(test_review_log3.svc_no_ctx.class);
        test_review_ux3.set(off, "m_mock_opts", opts(false, false));
        off.set_alarms(test_alarms.args(alarm_rules.K_NOFIX_S, 5));
        off.m_link_up_ns = System.nanoTime() - 60 * S;
        final alarm_shell.loop l2 = new alarm_shell.loop();
        for (int i = 0; i < 3; i++) {
            off.note_fix_state(false, false);
            alarm_shell.tick(off, l2, System.nanoTime());
        }
        assertEquals(alarm_shell.status(off).toString(), 1, active(off).size());
    }

    // R2-C3  bluetooth_gnss_service.compass_get / compass_stop: the fix path starts the rotation
    // vector sensor outside any lock; close() (or the option going off) on the main thread
    // while the sensor was being registered found no shell to stop, and the fix path then
    // stored the started one: the sensor stays registered after the session (until the next
    // session's close, or for the life of the process). Failed on the base (with only the
    // compass_start seam added): m_compass was the running shell after close().
    @Test
    public void r2_c3_a_compass_started_while_the_session_closes_is_stopped() throws Exception {
        final svc_race svc = race_svc();
        svc.mock_opts_set(opts(true, true));
        svc.next_compass = (compass_shell) test_review_round1.alloc(compass_shell.class);
        svc.at_compass_start = () -> {
            svc.closing = true; // close(): the flag, then compass_stop()
            svc.compass_stop();
        };
        final compass_shell got = svc.compass_get();
        assertNull("the sensor started during close() is still held (registered) after it", svc.m_compass);
        assertNull(got);
    }

    @Test
    public void r2_c3_a_compass_started_while_the_option_goes_off_is_stopped() throws Exception {
        final svc_race svc = race_svc();
        svc.mock_opts_set(opts(true, true));
        svc.next_compass = (compass_shell) test_review_round1.alloc(compass_shell.class);
        svc.at_compass_start = () -> svc.mock_opts_set(opts(true, false));
        assertNull(svc.compass_get());
        assertNull(svc.m_compass);
    }

    // negative: no race - the started sensor is kept and reused, and stopped by close's compass_stop
    @Test
    public void r2_c3_a_compass_started_in_a_live_session_is_kept() throws Exception {
        final svc_race svc = race_svc();
        svc.mock_opts_set(opts(true, true));
        final compass_shell c = (compass_shell) test_review_round1.alloc(compass_shell.class);
        svc.next_compass = c;
        assertTrue(svc.compass_get() == c);
        svc.next_compass = null;
        assertTrue("asked once per session", svc.compass_get() == c);
        svc.compass_stop();
        assertNull(svc.m_compass);
        // a phone without the sensor: said once, not asked again per fix
        final svc_race none = race_svc();
        none.mock_opts_set(opts(true, true));
        final AtomicInteger asked = new AtomicInteger();
        for (int i = 0; i < 50; i++) {
            none.at_compass_start = asked::incrementAndGet;
            assertNull(none.compass_get());
        }
        assertEquals(1, asked.get());
    }

    // R2-C4  alarm_shell.tone: a tone generator that fails to start (it throws, or startTone
    // answers false: no audio track, the audio server restarted) was kept for the life of the
    // service, so every later alarm of a months-long run asked the same dead generator: alarms
    // with no sound. Here the generator is one whose every call throws (the android stub).
    // Failed on the base: l.tone was still the failed generator.
    @Test
    public void r2_c4_a_tone_generator_that_failed_is_not_kept() throws Exception {
        final alarm_shell.loop l = new alarm_shell.loop();
        l.tone = (android.media.ToneGenerator) test_review_round1.alloc(android.media.ToneGenerator.class);
        for (int i = 0; i < 200; i++)
            alarm_shell.tone(l); // 200 alerts: 50 min of an alarm repeating every 15 s
        assertNull("the generator that failed is kept and asked again for every later alarm", l.tone);
        final String t = text();
        assertEquals("told once:\n" + t, 1, test_review_r1.count(t, "alarm: the tone could not play"));
        assertNotNull(t);
    }
}
