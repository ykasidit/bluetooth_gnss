package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

/**
 * Experimental features (WP13): the service refuses a session whose source needs a feature
 * that is off, whatever started it (the app, Tasker CONNECT, boot with last_connect_dev.json,
 * auto-reconnect), with the reason on screen and in the notification, and no retry.
 */
public class test_experimental {

    static volatile Set<String> s_allowed = Collections.emptySet();

    public static class svc_exp extends test_review_ux9.svc9 {
        @Override
        boolean exp_allows(String id) {
            return experimental.allowed(id, !s_allowed.isEmpty(), s_allowed);
        }
    }

    @After
    public void tidy() {
        s_allowed = Collections.emptySet();
        bluetooth_gnss_service.g_last_end_reason = "";
        bluetooth_gnss_service.g_last_end_ts = 0;
        Log.logObserver = null;
    }

    static svc_exp svc() throws Exception {
        final svc_exp svc = (svc_exp) test_review_ux8.svc(svc_exp.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.fg = Collections.synchronizedList(new java.util.ArrayList<>());
        svc.wake = Collections.synchronizedList(new java.util.ArrayList<>());
        test_review_ux3.set(svc, "m_bdaddr", "");
        return svc;
    }

    // ---- pure ----

    @Test
    public void allowed_needs_the_master_and_the_feature() {
        final Set<String> usb = new HashSet<>(Arrays.asList("usb"));
        assertTrue(experimental.allowed("usb", true, usb));
        assertFalse("master off", experimental.allowed("usb", false, usb));
        assertFalse("its own switch off", experimental.allowed("tcp", true, usb));
        assertFalse("nothing stored", experimental.allowed("ble", false, null));
        assertTrue("not experimental", experimental.allowed("bt_classic", false, null));
        assertTrue("null id is not a feature", experimental.allowed(null, false, null));
    }

    @Test
    public void feature_of_a_link() {
        assertEquals("usb", experimental.feature_of(bluetooth_gnss_service.SOURCE_USB, false));
        assertEquals("tcp", experimental.feature_of(bluetooth_gnss_service.SOURCE_TCP, false));
        assertEquals("ble", experimental.feature_of(bluetooth_gnss_service.SOURCE_BT, true));
        assertNull("Bluetooth Classic", experimental.feature_of(bluetooth_gnss_service.SOURCE_BT, false));
        assertNull("DEMO", experimental.feature_of(bluetooth_gnss_service.SOURCE_DEMO, false));
        assertNull(experimental.feature_of(null, true));
    }

    @Test
    public void stored_ids_keep_only_known_built_features() {
        assertEquals(new HashSet<>(Arrays.asList("usb", "ble", "racebox")), experimental.parse_ids(" usb,ble,racebox,junk,,"));
        assertTrue(experimental.parse_ids(null).isEmpty());
        assertTrue(experimental.parse_ids("").isEmpty());
        assertEquals("none", experimental.ids_text(Collections.emptySet()));
        assertEquals("usb", experimental.ids_text(experimental.parse_ids("usb")));
        assertEquals("Not connected: this receiver needs an experimental feature that is turned off (Network (TCP) receivers). Turn it on in Settings > Experimental features.",
                experimental.refusal_text("tcp"));
    }

    @Test
    public void an_unreadable_store_is_off_on_a_device() {
        final String was = System.getProperty(experimental_store.JVM_TEST_PROP);
        try {
            System.clearProperty(experimental_store.JVM_TEST_PROP);
            assertFalse(experimental_store.allows(null, "usb"));
            assertTrue("not experimental", experimental_store.allows(null, "bt_classic"));
            System.setProperty(experimental_store.JVM_TEST_PROP, "1");
            assertTrue("JVM tests without a Context", experimental_store.allows(null, "usb"));
        } finally {
            if (was == null)
                System.clearProperty(experimental_store.JVM_TEST_PROP);
            else
                System.setProperty(experimental_store.JVM_TEST_PROP, was);
        }
    }

    @Test
    public void every_refusal_has_japanese_for_the_notification() {
        for (experimental.feature f : experimental.FEATURES) {
            if (!f.built || f.tested)
                continue;
            final String en = experimental.refusal_text(f.id);
            assertFalse(f.id, en.equals(ui_text.t_in(ui_text.JA, en)));
        }
    }

    // ---- the service ----

    // a Tasker CONNECT / boot start carries last_connect_dev.json's args: a Network receiver
    @Test
    public void a_start_whose_source_is_off_opens_no_link_and_says_why() throws Exception {
        try (test_review_ux9.receiver rx = new test_review_ux9.receiver()) {
            final svc_exp svc = svc();
            test_review_ux9.start(svc, test_review_ux9.tcp_args(rx.ss.getLocalPort(), false), 1);
            Thread.sleep(300);
            assertEquals("no link to the receiver", 0, rx.peers.size());
            assertFalse(svc.is_trying_bt_connect());
            final String why = experimental.refusal_text("tcp");
            assertEquals(why, bluetooth_gnss_service.g_last_end_reason);
            assertEquals("Not connected", svc.m_notif_title);
            assertEquals(why, svc.m_notif_text);
            svc.close();
        }
    }

    @Test
    public void with_auto_reconnect_the_refusal_ends_the_retries() throws Exception {
        try (test_review_ux9.receiver rx = new test_review_ux9.receiver()) {
            final svc_exp svc = svc();
            test_review_ux9.start(svc, test_review_ux9.tcp_args(rx.ss.getLocalPort(), true), 1);
            assertTrue("premise: the reconnect loop posted its try",
                    test_review_ux9.wait_until(() -> !test_review_ux5.posted.isEmpty(), 3000));
            test_connect_reach.run_posted();
            Thread.sleep(300);
            assertEquals(0, rx.peers.size());
            assertNull("no retry every 15 s of a feature that is off", svc.m_auto_reconnect_thread);
            assertEquals(experimental.refusal_text("tcp"), bluetooth_gnss_service.g_last_end_reason);
            svc.close();
        }
    }

    @Test
    public void the_same_start_with_the_feature_on_connects() throws Exception {
        s_allowed = new HashSet<>(Arrays.asList("tcp"));
        try (test_review_ux9.receiver rx = new test_review_ux9.receiver()) {
            final svc_exp svc = svc();
            test_review_ux9.start(svc, test_review_ux9.tcp_args(rx.ss.getLocalPort(), false), 1);
            assertTrue("the link opened", rx.wait_links(1, 3000));
            assertEquals("", bluetooth_gnss_service.g_last_end_reason);
            svc.close();
        }
    }

    @Test
    public void another_features_switch_does_not_let_it_through() throws Exception {
        s_allowed = new HashSet<>(Arrays.asList("usb", "ble"));
        try (test_review_ux9.receiver rx = new test_review_ux9.receiver()) {
            final svc_exp svc = svc();
            test_review_ux9.start(svc, test_review_ux9.tcp_args(rx.ss.getLocalPort(), false), 1);
            Thread.sleep(300);
            assertEquals(0, rx.peers.size());
            assertEquals(experimental.refusal_text("tcp"), bluetooth_gnss_service.g_last_end_reason);
            svc.close();
        }
    }

    @Test
    public void the_trace_names_the_feature_only() throws Exception {
        final StringBuilder lines = new StringBuilder();
        Log.logObserver = (d, level, tag, msg) -> lines.append(msg).append('\n');
        try (test_review_ux9.receiver rx = new test_review_ux9.receiver()) {
            final svc_exp svc = svc();
            final HashMap<String, Object> args = test_review_ux9.tcp_args(rx.ss.getLocalPort(), false);
            svc.connect(args);
            assertTrue(lines.toString(), lines.toString().contains("experimental: tcp is turned off - not connecting"));
            svc.close();
        }
    }
}
