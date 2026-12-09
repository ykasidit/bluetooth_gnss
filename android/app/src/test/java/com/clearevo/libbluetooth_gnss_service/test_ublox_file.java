package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

// WP20: a u-center configuration file sent from the u-blox card goes as kind "ublox_file",
// which needs the experimental "ublox" switch like the card's other writes.
public class test_ublox_file {
    @Test
    public void ublox_file_needs_the_ublox_switch() {
        assertEquals(experimental.UBLOX, rx_tap.send_feature(rx_tap.UBLOX_FILE));
        assertEquals("ublox_file", rx_tap.send_kind("ublox_file"));
        assertEquals("receiver data: sent 14 bytes (ublox_file) to the receiver", rx_tap.send_log_text("ublox_file", 14));
        assertTrue("the id is a registered feature", experimental.find(experimental.UBLOX) != null);
    }

    @Test
    public void rx_send_refuses_a_file_message_while_off_and_takes_it_while_on() throws Exception {
        final test_experimental.svc_exp svc = test_experimental.svc();
        final byte[] rate = {(byte) 0xb5, 0x62, 0x06, 0x08, 0x06, 0x00, (byte) 0xe8, 0x03, 0x01, 0x00, 0x01, 0x00, 0x01, 0x39};
        try {
            test_experimental.s_allowed = Collections.emptySet();
            assertEquals(rx_tap.EXP_OFF, svc.rx_send(rate, rx_tap.UBLOX_FILE));
            test_experimental.s_allowed = new java.util.HashSet<>(Collections.singletonList("ublox_base"));
            assertEquals("another feature does not open it", rx_tap.EXP_OFF, svc.rx_send(rate, rx_tap.UBLOX_FILE));
            test_experimental.s_allowed = new java.util.HashSet<>(Arrays.asList("ublox"));
            assertFalse(rx_tap.EXP_OFF.equals(svc.rx_send(rate, rx_tap.UBLOX_FILE)));
        } finally {
            test_experimental.s_allowed = Collections.emptySet();
        }
    }
}
