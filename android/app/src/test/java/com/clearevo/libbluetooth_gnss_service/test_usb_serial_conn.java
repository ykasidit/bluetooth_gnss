package com.clearevo.libbluetooth_gnss_service;

import static com.clearevo.libbluetooth_gnss_service.usb_serial_conn.DIR_IN;
import static com.clearevo.libbluetooth_gnss_service.usb_serial_conn.DIR_OUT;
import static com.clearevo.libbluetooth_gnss_service.usb_serial_conn.XFER_BULK;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

// USB serial source (beta): interface choice, line coding, args, device lookup, read verdicts.
public class test_usb_serial_conn {

    static final int XFER_INT = 3;

    static usb_serial_conn.iface f(int id, int cls, int[]... eps) {
        int[] t = new int[eps.length];
        int[] d = new int[eps.length];
        for (int i = 0; i < eps.length; i++) {
            t[i] = eps[i][0];
            d[i] = eps[i][1];
        }
        return new usb_serial_conn.iface(id, cls, t, d);
    }

    static int[] ep(int type, int dir) {
        return new int[] {type, dir};
    }

    @Test
    public void cdc_acm_comm_plus_data() {
        // u-blox style: comm (interrupt IN) + data (bulk OUT, bulk IN)
        List<usb_serial_conn.iface> l = Arrays.asList(
                f(0, 0x02, ep(XFER_INT, DIR_IN)),
                f(1, 0x0A, ep(XFER_BULK, DIR_OUT), ep(XFER_BULK, DIR_IN)));
        usb_serial_conn.pick p = usb_serial_conn.pick_interface(l);
        assertTrue(p.cdc);
        assertEquals(1, p.data);
        assertEquals(1, p.ep_in);
        assertEquals(0, p.ep_out);
        assertEquals(0, p.ctrl);
    }

    @Test
    public void cdc_data_found_behind_other_interfaces() {
        List<usb_serial_conn.iface> l = Arrays.asList(
                f(0, 0x08, ep(XFER_BULK, DIR_IN), ep(XFER_BULK, DIR_OUT)), // mass storage first
                f(1, 0x02, ep(XFER_INT, DIR_IN)),
                f(2, 0x0A, ep(XFER_BULK, DIR_IN), ep(XFER_BULK, DIR_OUT)));
        usb_serial_conn.pick p = usb_serial_conn.pick_interface(l);
        assertTrue(p.cdc);
        assertEquals(2, p.data);
        assertEquals(1, p.ctrl);
    }

    @Test
    public void cdc_data_without_comm_interface() {
        usb_serial_conn.pick p = usb_serial_conn.pick_interface(Collections.singletonList(
                f(0, 0x0A, ep(XFER_BULK, DIR_IN), ep(XFER_BULK, DIR_OUT))));
        assertTrue(p.cdc);
        assertEquals(-1, p.ctrl);
    }

    @Test
    public void single_vendor_interface_is_tried_not_promised() {
        usb_serial_conn.pick p = usb_serial_conn.pick_interface(Collections.singletonList(
                f(0, 0xFF, ep(XFER_INT, DIR_IN), ep(XFER_BULK, DIR_IN), ep(XFER_BULK, DIR_OUT))));
        assertFalse(p.cdc);
        assertEquals(1, p.ep_in);
        assertEquals(2, p.ep_out);
        assertEquals(-1, p.ctrl);
    }

    @Test
    public void no_serial_interface() {
        assertNull(usb_serial_conn.pick_interface(null));
        assertNull(usb_serial_conn.pick_interface(Collections.emptyList()));
        // CDC data with IN only
        assertNull(usb_serial_conn.pick_interface(Arrays.asList(
                f(0, 0x02, ep(XFER_INT, DIR_IN)), f(1, 0x0A, ep(XFER_BULK, DIR_IN)))));
        // two vendor interfaces: not guessed
        assertNull(usb_serial_conn.pick_interface(Arrays.asList(
                f(0, 0xFF, ep(XFER_BULK, DIR_IN), ep(XFER_BULK, DIR_OUT)),
                f(1, 0xFF, ep(XFER_BULK, DIR_IN), ep(XFER_BULK, DIR_OUT)))));
        // interrupt endpoints only (a HID device)
        assertNull(usb_serial_conn.pick_interface(Collections.singletonList(
                f(0, 0x03, ep(XFER_INT, DIR_IN), ep(XFER_INT, DIR_OUT)))));
        // mismatched endpoint arrays do not throw
        assertNull(usb_serial_conn.pick_interface(Collections.singletonList(
                new usb_serial_conn.iface(0, 0x0A, new int[] {XFER_BULK, XFER_BULK}, new int[] {DIR_IN}))));
    }

    @Test
    public void line_coding_bytes() {
        assertArrayEquals(new byte[] {(byte) 0x80, 0x25, 0, 0, 0, 0, 8}, usb_serial_conn.line_coding(9600));
        assertArrayEquals(new byte[] {0x00, (byte) 0xC2, 0x01, 0, 0, 0, 8}, usb_serial_conn.line_coding(115200));
        assertArrayEquals(new byte[] {(byte) 0xC0, 0x12, 0, 0, 0, 0, 8}, usb_serial_conn.line_coding(4800));
        assertArrayEquals(new byte[] {0x00, (byte) 0x96, 0, 0, 0, 0, 8}, usb_serial_conn.line_coding(38400));
    }

    @Test
    public void baud_arg() {
        assertEquals(9600, usb_serial_conn.parse_baud(null));
        assertEquals(9600, usb_serial_conn.parse_baud(" "));
        assertEquals(4800, usb_serial_conn.parse_baud("4800"));
        assertEquals(38400, usb_serial_conn.parse_baud(38400));
        assertEquals(115200, usb_serial_conn.parse_baud(115200.0)); // Gson reads numbers as Double
        assertEquals(115200, usb_serial_conn.parse_baud("115200.0"));
        for (Object bad : new Object[] {"1234", 0, -9600, "fast", 9600.5, Double.NaN, Long.MAX_VALUE, true}) {
            try {
                usb_serial_conn.parse_baud(bad);
                fail("baud " + bad);
            } catch (IllegalArgumentException e) {
                // expected
            }
        }
    }

    @Test
    public void usb_id_arg() {
        assertEquals(-1, usb_serial_conn.parse_usb_id(null, "k"));
        assertEquals(-1, usb_serial_conn.parse_usb_id("", "k"));
        assertEquals(0x1546, usb_serial_conn.parse_usb_id("0x1546", "k"));
        assertEquals(0x1546, usb_serial_conn.parse_usb_id("0X1546", "k"));
        assertEquals(5446, usb_serial_conn.parse_usb_id(5446.0, "k"));
        assertEquals(0xffff, usb_serial_conn.parse_usb_id("65535", "k"));
        for (Object bad : new Object[] {"0x", "0xZZ", "0x10000", -1, 65536, "vid"}) {
            try {
                usb_serial_conn.parse_usb_id(bad, "k");
                fail("id " + bad);
            } catch (IllegalArgumentException e) {
                // expected
            }
        }
    }

    @Test
    public void device_lookup() {
        List<usb_serial_conn.dev_info> d = Arrays.asList(
                new usb_serial_conn.dev_info("/dev/bus/usb/001/002", 0x1546, 0x01a8),
                new usb_serial_conn.dev_info("/dev/bus/usb/001/003", 0x0403, 0x6001));
        assertEquals(1, usb_serial_conn.find_device(d, "/dev/bus/usb/001/003", -1, -1));
        // replugged: new name, found again by the ids
        assertEquals(0, usb_serial_conn.find_device(d, "/dev/bus/usb/001/009", 0x1546, 0x01a8));
        assertEquals(0, usb_serial_conn.find_device(d, null, 0x1546, -1));
        assertEquals(-1, usb_serial_conn.find_device(d, "/dev/bus/usb/001/009", -1, -1));
        assertEquals(-1, usb_serial_conn.find_device(d, null, 0x1546, 0x0001));
        assertEquals("two attached, nothing named: no guess", -1, usb_serial_conn.find_device(d, null, -1, -1));
        assertEquals(0, usb_serial_conn.find_device(d.subList(0, 1), "", -1, -1));
        assertEquals(-1, usb_serial_conn.find_device(Collections.emptyList(), null, -1, -1));
        assertEquals(-1, usb_serial_conn.find_device(null, "x", 1, 1));
    }

    @Test
    public void read_verdicts() {
        assertEquals(usb_serial_conn.READ_DATA, usb_serial_conn.read_verdict(64, 3, 1000));
        assertEquals(usb_serial_conn.READ_IDLE, usb_serial_conn.read_verdict(0, 2, 1000));
        assertEquals("a timeout", usb_serial_conn.READ_IDLE, usb_serial_conn.read_verdict(-1, 1001, 1000));
        assertEquals(usb_serial_conn.READ_IDLE, usb_serial_conn.read_verdict(-1, 960, 1000));
        assertEquals("an error", usb_serial_conn.READ_SUSPECT, usb_serial_conn.read_verdict(-1, 2, 1000));
        assertEquals(usb_serial_conn.READ_SUSPECT, usb_serial_conn.read_verdict(-1, 900, 1000));
    }
}
