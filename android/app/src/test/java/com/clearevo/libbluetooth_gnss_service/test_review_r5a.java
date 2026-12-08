package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// Review round R5-A: what a driver sees (alarms, notification texts).
public class test_review_r5a {
    static final long S = 1_000_000_000L;

    static final alarm_rules.cfg ALL = new alarm_rules.cfg(true, 10, true, 60, 30, 10, 1.0, 4, 6, true, true, true, true);

    // R5-A1: the alarm notification's title in Japanese: every alarm's words are translated, not
    // only the ones without a number
    @Test
    public void r5a1_notification_title_in_japanese_for_every_alarm() {
        for (String id : alarm_rules.IDS) {
            final String text = alarm_rules.text(ALL, id);
            final String title = ui_text.t_in("ja", "Alarm: " + text);
            assertEquals(id, "アラーム: " + ui_text.t_in("ja", text), title);
            assertFalse(id + ": " + title, title.contains(text));
        }
    }

    // R5-A1: "Alarm cleared" text: the ended alarm's own words stay whole
    @Test
    public void r5a1_cleared_text_in_japanese_for_every_alarm() {
        for (String id : alarm_rules.IDS) {
            final String text = alarm_rules.text(ALL, id);
            final String en = alarm_rules.end_words(id, text, 42 * S);
            final String ja = ui_text.t_in("ja", en);
            if (alarm_rules.LINK.equals(id)) {
                assertEquals("受信機の接続が 42 秒後に復帰", ja);
                continue;
            }
            assertEquals(id, ui_text.t_in("ja", text) + ": 42 秒後に解消", ja);
            final String flap = ui_text.t_in("ja", text + ": clear for 60 s after 3 changes");
            assertEquals(id, ui_text.t_in("ja", text) + ": 3 回の変化の後、60 秒間解消", flap);
        }
    }

    // every outcome of a run, so a one-tick "ended" is not missed
    static java.util.List<String> ended(test_alarms.sim s, int secs) {
        final java.util.List<String> e = new java.util.ArrayList<>();
        for (int i = 0; i < secs; i++) {
            final alarm_rules.outcome o = s.tick();
            if (o.ended != null)
                e.add(o.ended);
        }
        return e;
    }

    // R5-A2: an alarm that ends because its value is no longer known (the fix is gone, the link
    // is down) is not "cleared": no "Alarm cleared" notification says the trouble is over
    @Test
    public void r5a2_accuracy_alarm_when_the_fix_is_lost_is_not_cleared() {
        final test_alarms.sim s = new test_alarms.sim(test_alarms.cfg(alarm_rules.K_ACC_M, 1.0, alarm_rules.K_NOTIFY, true));
        s.acc = 5;
        s.run(5);
        assertEquals("premise", java.util.List.of("accuracy"), s.shown());
        // a tunnel: events go on (void RMC) but carry no accuracy
        s.acc = Double.NaN;
        s.pdop = Double.NaN;
        s.sats = -1;
        final java.util.List<String> e = ended(s, 10);
        assertTrue("premise: the alarm ends", s.shown().isEmpty());
        assertTrue("the accuracy did not get better, it is unknown: " + e, e.isEmpty());
        assertEquals(s.lines.toString(), 0, test_alarms.count(s.lines, "cleared"));
        assertEquals(s.lines.toString(), 1, test_alarms.count(s.lines, "Accuracy worse than 1 m - ended"));
        // the fix back and good: nothing; bad again: the alarm, then a real clearing is said
        s.acc = 5;
        s.run(5);
        assertEquals(java.util.List.of("accuracy"), s.shown());
        s.acc = 0.5;
        final java.util.List<String> e2 = ended(s, 70);
        assertEquals(e2.toString(), 1, e2.size());
        assertTrue(e2.get(0), e2.get(0).startsWith("Accuracy worse than 1 m: clear"));
    }

    @Test
    public void r5a2_no_position_alarm_when_the_link_drops_is_not_cleared() {
        final test_alarms.sim s = new test_alarms.sim(test_alarms.cfg(alarm_rules.K_NOFIX_S, 10, alarm_rules.K_NOTIFY, true));
        s.run(5);
        s.fixes = false;
        s.run(12);
        assertEquals("premise", java.util.List.of("nofix"), s.shown());
        s.link(false); // auto-reconnect is trying: still no position is sent
        final java.util.List<String> e = ended(s, 10);
        assertTrue("no position is sent with the link down either: " + e, e.isEmpty());
        assertEquals(s.lines.toString(), 0, test_alarms.count(s.lines, "cleared"));
        // old values (a silent receiver) are unknown too
        final test_alarms.sim o = new test_alarms.sim(test_alarms.cfg(alarm_rules.K_PDOP, 4, alarm_rules.K_NOTIFY, true));
        o.pdop = 9;
        o.run(5);
        assertEquals("premise", java.util.List.of("pdop"), o.shown());
        o.fixes = false;
        final java.util.List<String> e3 = ended(o, 40);
        assertTrue("premise: ended", o.shown().isEmpty());
        assertTrue(e3.toString(), e3.isEmpty());
    }

    // positive: a value that really got better is still said as cleared
    @Test
    public void r5a2_a_real_clearing_is_still_said() {
        final test_alarms.sim s = new test_alarms.sim(test_alarms.cfg(alarm_rules.K_NOFIX_S, 10, alarm_rules.K_SATS_MIN, 6));
        s.sats = 4;
        s.run(5);
        s.sats = 9;
        final java.util.List<String> e = ended(s, 8);
        assertEquals(java.util.List.of("Fewer than 6 satellites used: cleared after 3 s"), e);
        s.fixes = false;
        s.run(12);
        s.fixes = true;
        final java.util.List<String> e2 = ended(s, 8);
        assertEquals(e2.toString(), 1, e2.size());
        assertTrue(e2.get(0), e2.get(0).startsWith("No position sent for 10 s: cleared after"));
    }

    // R5-A3: "repeat every 15 s" is every 15 s, also with two alarms that started apart
    @Test
    public void r5a3_two_alarms_repeat_together_every_15_s() {
        final test_alarms.sim s = new test_alarms.sim(test_alarms.cfg(alarm_rules.K_ACC_M, 1.0, alarm_rules.K_SATS_MIN, 6, alarm_rules.K_REPEAT, true));
        s.acc = 3;
        s.run(3);
        assertEquals("premise: the first alarm", 1, s.alerts);
        s.run(6);
        s.sats = 4;
        s.run(3);
        assertEquals("premise: the second alarm is heard when it starts", 2, s.alerts);
        assertEquals(java.util.List.of("accuracy", "sats"), s.shown());
        long last = -1;
        int n = 0;
        for (int i = 0; i < 120; i++) {
            if (s.tick().alert) {
                if (last >= 0)
                    assertEquals("the gap between two sounds", 15, i - last);
                last = i;
                n++;
            }
        }
        assertEquals("120 s: 8 sounds", 8, n);
    }

    // R5-A4: the accuracy alarm's words in the person's length unit
    @Test
    public void r5a4_accuracy_alarm_in_feet() {
        final alarm_rules.cfg m = test_alarms.cfg(alarm_rules.K_ACC_M, 1.0);
        assertEquals("Accuracy worse than 1 m", alarm_rules.text(m, alarm_rules.ACC));
        final alarm_rules.cfg f = test_alarms.cfg(alarm_rules.K_ACC_M, 1.0, "alarm_feet", true);
        assertEquals("Accuracy worse than 3.3 ft", alarm_rules.text(f, alarm_rules.ACC));
        assertEquals("Accuracy worse than 0.16 ft", alarm_rules.text(test_alarms.cfg(alarm_rules.K_ACC_M, 0.05, "alarm_feet", "true"), alarm_rules.ACC));
        assertEquals("Accuracy worse than 32.8 ft", alarm_rules.text(test_alarms.cfg(alarm_rules.K_ACC_M, 10, "alarm_feet", true), alarm_rules.ACC));
        // garbage = metres; the threshold itself is the same
        final alarm_rules.cfg g = test_alarms.cfg(alarm_rules.K_ACC_M, 1.0, "alarm_feet", "ft?");
        assertEquals("Accuracy worse than 1 m", alarm_rules.text(g, alarm_rules.ACC));
        assertEquals(1.0, f.acc_m, 0);
        // shown and judged: 0.5 m is fine, 1.4 m alarms, with the feet words in the notification
        final test_alarms.sim s = new test_alarms.sim(f);
        s.acc = 0.5;
        s.run(5);
        assertTrue(s.shown().isEmpty());
        s.acc = 1.4;
        s.run(3);
        assertEquals("Accuracy worse than 3.3 ft", s.last.view.get(0).text);
        assertEquals("Alarm: Accuracy worse than 3.3 ft",
                alarm_rules.notice(s.last.view, s.now, 0, java.time.ZoneOffset.UTC, false)[0]);
        // the saved connect args keep the unit for boot / Tasker starts
        assertTrue(java.util.Arrays.asList(alarm_rules.ARGS).contains("alarm_feet"));
        // Japanese
        assertEquals("アラーム: 精度が 3.3 ft より悪い", ui_text.t_in("ja", "Alarm: Accuracy worse than 3.3 ft"));
    }

    // R5-A4: the unit chosen while the alarm is shown: its row and notification follow, no new sound
    @Test
    public void r5a4_a_shown_alarm_follows_the_unit() {
        final test_alarms.sim s = new test_alarms.sim(test_alarms.cfg(alarm_rules.K_ACC_M, 1.0));
        s.acc = 1.4;
        s.run(3);
        assertEquals("premise", "Accuracy worse than 1 m", s.last.view.get(0).text);
        final int alerts = s.alerts;
        s.c = test_alarms.cfg(alarm_rules.K_ACC_M, 1.0, "alarm_feet", true);
        final alarm_rules.outcome o = s.tick();
        assertEquals("Accuracy worse than 3.3 ft", o.view.get(0).text);
        assertTrue("the notification is written again", o.changed);
        assertEquals("the same alarm: no new sound", alerts, s.alerts);
        final alarm_rules.outcome o2 = s.tick();
        assertFalse("once", o2.changed);
        s.acc = 0.5;
        final java.util.List<String> e = ended(s, 8);
        assertEquals(1, e.size());
        assertTrue(e.get(0), e.get(0).startsWith("Accuracy worse than 3.3 ft: cleared after"));
    }

    // ---- R5-A6: a receiver that stays connected but stops sending ----

    static test_review_r3a.svc_clock sending_svc() throws Exception {
        final test_review_r3a.svc_clock svc = (test_review_r3a.svc_clock) test_review_round1.alloc(test_review_r3a.svc_clock.class);
        svc.notes = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_BT);
        test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2");
        svc.now_ns = 1_000_000_000_000L;
        return svc;
    }

    // the watch loop's trace step, as watch_loop() runs it once a second (absent on the base commit:
    // nothing in the loop looked at the notification)
    static void watch(bluetooth_gnss_service svc, app_trace.watch w, long now) throws Exception {
        try {
            final java.lang.reflect.Method m = bluetooth_gnss_service.class.getDeclaredMethod("watch_trace", app_trace.watch.class, long.class);
            m.setAccessible(true);
            m.invoke(svc, w, now);
        } catch (NoSuchMethodException e) {
            app_trace.watch_step(w, now, svc.m_link_up_ns, svc.m_last_rx_ns, () -> null, () -> "");
        }
    }

    // The notification is all a driver sees with the map app in front. The receiver's battery
    // dies slowly or its GNSS side hangs: the link stays up, no byte comes, nothing is sent to
    // the apps, and the title went on saying "Sending location to your apps".
    @Test
    public void r5a6_notification_does_not_say_sending_while_the_receiver_is_silent() throws Exception {
        final test_review_r3a.svc_clock svc = sending_svc();
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            bluetooth_gnss_service.g_mock_location_active = true;
            long now = 5000 * S;
            final app_trace.watch w = new app_trace.watch(now);
            svc.m_link_up_ns = now;
            svc.updateNotification("Sending location to your apps", "From Garmin GLO 2", "");
            // 3 s of fixes at 1 Hz
            for (int i = 0; i < 3; i++) {
                now += S;
                svc.now_ns += S;
                svc.m_last_rx_ns = now;
                svc.onPositionUpdate(test_review_r3a.epoch(true));
                watch(svc, w, now);
            }
            assertTrue("premise: " + test_review_r3a.shown(svc), svc.m_notif_title.startsWith("Sending location"));
            // silence: the link is up, no byte arrives
            for (int i = 0; i < 4; i++) {
                now += S;
                svc.now_ns += S;
                watch(svc, w, now);
            }
            assertTrue("4 s is not yet a stop: " + test_review_r3a.shown(svc), svc.m_notif_title.startsWith("Sending location"));
            for (int i = 0; i < 4; i++) {
                now += S;
                svc.now_ns += S;
                watch(svc, w, now);
            }
            assertTrue("premise: the watch loop calls this a stop", w.stalled_since_ns != 0);
            final String silent = test_review_r3a.shown(svc);
            assertFalse("8 s without a byte and the notification still reads \"" + silent + "\"", svc.m_notif_title.startsWith("Sending location"));
            assertEquals("No data from the receiver - no location sent to your apps", svc.m_notif_title);
            assertEquals("From Garmin GLO 2", svc.m_notif_text);
            assertFalse("Japanese", svc.m_notif_title.equals(ui_text.t_in("ja", svc.m_notif_title)));
            final int n = svc.notes.size();
            for (int i = 0; i < 30; i++) {
                now += S;
                svc.now_ns += S;
                watch(svc, w, now);
            }
            test_review_r3a.shown(svc);
            assertEquals("once per change, not per second", n, svc.notes.size());
            // data again
            now += S;
            svc.now_ns += S;
            svc.m_last_rx_ns = now;
            svc.onPositionUpdate(test_review_r3a.epoch(true));
            watch(svc, w, now);
            assertTrue("data again: " + test_review_r3a.shown(svc), svc.m_notif_title.startsWith("Sending location"));
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }

    // not sending (mock not active), or a receiver that answers every 10 s: the title is left alone
    @Test
    public void r5a6_no_change_while_nothing_is_sent_or_for_a_slow_receiver() throws Exception {
        final boolean was = bluetooth_gnss_service.g_mock_location_active;
        try {
            final test_review_r3a.svc_clock svc = sending_svc();
            bluetooth_gnss_service.g_mock_location_active = false;
            long now = 9000 * S;
            app_trace.watch w = new app_trace.watch(now);
            svc.m_link_up_ns = now;
            svc.updateNotification("Connected", "Garmin GLO 2", "");
            for (int i = 0; i < 12; i++) {
                now += S;
                watch(svc, w, now);
            }
            assertEquals("Connected | Garmin GLO 2", test_review_r3a.shown(svc));

            final test_review_r3a.svc_clock slow = sending_svc();
            bluetooth_gnss_service.g_mock_location_active = true;
            w = new app_trace.watch(now);
            slow.m_link_up_ns = now;
            slow.updateNotification("Sending location to your apps", "From Garmin GLO 2", "");
            slow.onPositionUpdate(test_review_r3a.epoch(true));
            // the watch loop needs the first gaps to learn the rhythm (as its trace lines do)
            int n0 = 0;
            for (int i = 1; i <= 300; i++) {
                now += S;
                slow.now_ns += S;
                if (i % 10 == 0) {
                    slow.m_last_rx_ns = now;
                    slow.onPositionUpdate(test_review_r3a.epoch(true));
                }
                watch(slow, w, now);
                if (i == 40) {
                    test_review_r3a.shown(slow);
                    n0 = slow.notes.size();
                }
            }
            test_review_r3a.shown(slow);
            assertTrue(slow.m_notif_title, slow.m_notif_title.startsWith("Sending location"));
            assertEquals("a fix every 10 s is the receiver's rhythm, not a change per fix", n0, slow.notes.size());
        } finally {
            bluetooth_gnss_service.g_mock_location_active = was;
        }
    }
}
