package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;

// Dec 2026 UX: what the screen and the notification say about the receiver and a session's end.
public class test_ux_texts {
    @Test
    public void label_is_the_name_never_the_address() {
        assertEquals("Garmin GLO 2", bluetooth_gnss_service.label_for(" Garmin GLO 2 ", "00:11:22:33:44:55"));
        assertEquals("your receiver", bluetooth_gnss_service.label_for(null, "00:11:22:33:44:55"));
        assertEquals("your receiver", bluetooth_gnss_service.label_for("  ", "00:11:22:33:44:55"));
        assertEquals("your receiver", bluetooth_gnss_service.label_for("", null));
    }

    @Test
    public void end_reasons() {
        assertNull("the user stopped it", bluetooth_gnss_service.end_reason(false, true, true, "X", new InterruptedException()));
        assertEquals("Bluetooth was turned off", bluetooth_gnss_service.end_reason(false, true, false, "X", new IOException("socket closed")));
        assertEquals("Lost the connection to X. Is it still switched on and in range?",
                bluetooth_gnss_service.end_reason(false, true, true, "X", new IOException("read failed")));
        assertEquals("Could not reach X. Is it switched on and near this device?",
                bluetooth_gnss_service.end_reason(false, false, true, "X", new IOException("read failed, socket might closed or timeout, read ret: -1")));
        assertEquals("Could not reach X. Is it switched on and near this device?", bluetooth_gnss_service.end_reason(false, false, true, "X", null));
    }

    @Test
    public void cancel_while_connecting_is_not_a_failure() {
        // close() closes the socket first: the blocked connect() ends with an IOException
        assertNull(bluetooth_gnss_service.end_reason(true, false, true, "X", new IOException("socket closed")));
        assertNull(bluetooth_gnss_service.end_reason(true, true, true, "X", new IOException("read failed")));
    }

    @Test
    public void end_reason_has_no_address_or_exception_text() {
        String r = bluetooth_gnss_service.end_reason(false, true, true, bluetooth_gnss_service.label_for(null, "00:11:22:33:44:55"),
                new IOException("bt socket closed, read return: -1 00:11:22:33:44:55"));
        assertFalse(r, r.contains("00:11"));
        assertFalse(r, r.contains("socket"));
    }

    @Test
    public void last_end_is_kept_and_cleared() {
        bluetooth_gnss_service.set_last_end("Bluetooth was turned off");
        assertEquals("Bluetooth was turned off", bluetooth_gnss_service.g_last_end_reason);
        assertTrue(bluetooth_gnss_service.g_last_end_ts > 0);
        bluetooth_gnss_service.set_last_end(null);
        assertEquals("", bluetooth_gnss_service.g_last_end_reason);
    }

    @Test
    public void connecting_notification_names_the_label() {
        String[] t = bluetooth_gnss_service.start_text(null, "Garmin GLO 2");
        assertEquals("Connecting...", t[0]);
        assertEquals("Garmin GLO 2", t[1]);
    }
}
