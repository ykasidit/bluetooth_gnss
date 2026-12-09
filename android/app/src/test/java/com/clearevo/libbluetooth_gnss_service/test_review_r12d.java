package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;

/**
 * Review round R12, reviewer D: with an experimental switch off its feature does not run.
 * R12-D2: a switch turned off while a session runs stops what that session does with it (the
 * link, the outputs, the USB radio), not only the next connection.
 * R12-D3: the u-blox card's own writes are refused by the service while "ublox" is off.
 */
public class test_review_r12d {

    @After
    public void tidy() {
        test_experimental.s_allowed = Collections.emptySet();
        bluetooth_gnss_service.g_last_end_reason = "";
        bluetooth_gnss_service.g_last_end_ts = 0;
        out_extra.stop_shared("test");
        out_udp_bt.factory = null;
    }

    @Test(timeout = 20000)
    public void r12_d2_turning_the_links_feature_off_closes_the_running_link_and_says_why() throws Exception {
        test_experimental.s_allowed = new HashSet<>(Arrays.asList("tcp"));
        try (test_review_ux9.receiver rx = new test_review_ux9.receiver()) {
            final test_experimental.svc_exp svc = test_experimental.svc();
            test_review_ux9.start(svc, test_review_ux9.tcp_args(rx.ss.getLocalPort(), true), 1);
            assertTrue("premise: the reconnect loop posted its try",
                    test_review_ux9.wait_until(() -> !test_review_ux5.posted.isEmpty(), 3000));
            test_connect_reach.run_posted();
            assertTrue("premise: the link opened", rx.wait_links(1, 3000));
            assertTrue("premise: connected", test_review_ux9.wait_until(svc::is_bt_connected, 3000));

            // another feature's switch changes: this session is not touched
            test_experimental.s_allowed = new HashSet<>(Arrays.asList("tcp", "usb"));
            svc.exp_changed();
            assertTrue(svc.is_bt_connected());
            assertEquals("", bluetooth_gnss_service.g_last_end_reason);

            // "Turn off all experimental features" while connected
            assertNotNull("premise: auto-reconnect is on", svc.m_auto_reconnect_thread);
            test_experimental.s_allowed = Collections.emptySet();
            svc.exp_changed();
            assertFalse("the link is closed", svc.is_bt_connected());
            assertFalse(svc.is_trying_bt_connect());
            assertNull("no auto-reconnect of a feature that is off", svc.m_auto_reconnect_thread);
            final String why = experimental.refusal_text("tcp");
            assertEquals(why, bluetooth_gnss_service.g_last_end_reason);
            assertEquals("Not connected", svc.m_notif_title);
            assertEquals(why, svc.m_notif_text);
            svc.close();
        }
    }

    @Test(timeout = 20000)
    public void r12_d2_without_a_session_a_switch_change_does_nothing() throws Exception {
        final test_experimental.svc_exp svc = test_experimental.svc();
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_TCP);
        svc.exp_changed();
        assertEquals("", bluetooth_gnss_service.g_last_end_reason);
    }

    @Test(timeout = 20000)
    public void r12_d2_running_outputs_stop_when_their_feature_goes_off() throws Exception {
        out_udp_bt.factory = name -> new test_wp17_outputs.fake_bt();
        final int port = test_wp17_outputs.free_caster_port();
        out_extra.start_shared(test_wp17_outputs.all_outputs(port), id -> true, false);
        final ntrip_server.state ns = out_extra.NS.get();
        assertNotNull("premise: server / caster running", ns);
        assertNotNull("premise: udp / bluetooth running", out_extra.UB.get());
        test_wp17_outputs.wait_for("caster", () -> "listening".equals(ns.caster_state), 5000);

        out_extra.exp_changed(id -> true); // nothing turned off
        assertNotNull(out_extra.NS.get());
        assertNotNull(out_extra.UB.get());

        out_extra.exp_changed(id -> !id.equals(out_extra.EXP_NTRIP_SERVER));
        assertNull(out_extra.NS.get());
        assertNotNull("the other feature's output goes on", out_extra.UB.get());
        assertTrue(ntrip_server.await_end(ns, 3000));
        new ServerSocket(port, 1, InetAddress.getLoopbackAddress()).close(); // the caster's port is free
        Map<String, Object> st = out_extra.status();
        assertEquals("exp_off", st.get("server"));
        assertEquals("exp_off", st.get("caster"));
        assertFalse("exp_off".equals(st.get("udp")));

        out_extra.exp_changed(id -> false);
        assertNull(out_extra.UB.get());
        st = out_extra.status();
        assertEquals("exp_off", st.get("udp"));
        assertEquals("exp_off", st.get("bt"));
    }

    @Test(timeout = 20000)
    public void r12_d2_the_usb_radio_stops_when_its_feature_goes_off() throws Exception {
        final test_usb_radio.svc_radio s = test_usb_radio.svc(true);
        s.g_rfcomm_mgr = new test_ntrip_parity.send_link();
        s.ntrip_session(test_usb_radio.RADIO);
        s.radio_start();
        assertTrue("premise: the radio is read", test_ntrip_parity.wait_for(() -> s.m_radio_up, 3000));
        s.exp_changed();
        assertTrue("still on: still read", corr_feed.alive(s.m_radio));
        s.allow = false;
        s.exp_changed();
        assertFalse(corr_feed.alive(s.m_radio));
        assertFalse(s.m_radio_up);
        assertEquals(usb_radio.WHY_OFF, s.m_radio_why);
        assertEquals("the radio's source was closed", 1, s.src.closes.get());
    }

    @Test
    public void r12_d3_the_u_blox_cards_writes_are_refused_while_ublox_is_off() throws Exception {
        assertEquals(experimental.UBLOX, rx_tap.send_feature("ublox"));
        assertEquals("ublox", rx_tap.send_kind("ublox"));
        assertNull("the Receiver data page's own presets are not the card", rx_tap.send_feature("preset"));
        final test_experimental.svc_exp svc = test_experimental.svc();
        final byte[] cfg_rate = {(byte) 0xb5, 0x62, 0x06, 0x08, 0x06, 0x00, (byte) 0xe8, 0x03, 0x01, 0x00, 0x01, 0x00, 0x01, 0x39};
        assertEquals(rx_tap.EXP_OFF, svc.rx_send(cfg_rate, "ublox"));
        test_experimental.s_allowed = new HashSet<>(Arrays.asList("ublox"));
        assertFalse(rx_tap.EXP_OFF.equals(svc.rx_send(cfg_rate, "ublox")));
    }
}
