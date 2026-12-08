package com.clearevo.libbluetooth_gnss_service;

import static com.clearevo.libbluetooth_gnss_service.test_usb_serial_conn.ep;
import static com.clearevo.libbluetooth_gnss_service.test_usb_serial_conn.f;
import static com.clearevo.libbluetooth_gnss_service.usb_serial_conn.DIR_IN;
import static com.clearevo.libbluetooth_gnss_service.usb_serial_conn.DIR_OUT;
import static com.clearevo.libbluetooth_gnss_service.usb_serial_conn.XFER_BULK;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

// USB serial chips (WP8): chip choice, ports, request sequences against the
// usb-serial-for-android (MIT) protocol constants, read framing.
public class test_usb_chips {

    static usb_serial_conn.iface bulk(int id, int cls) {
        return f(id, cls, ep(XFER_BULK, DIR_IN), ep(XFER_BULK, DIR_OUT));
    }

    @Test
    public void chip_of_known_ids_and_cdc_first() {
        final List<usb_serial_conn.iface> one = Collections.singletonList(bulk(0, 0xff));
        assertEquals(usb_chips.FTDI, usb_chips.chip_of(0x0403, 0x6001, one));
        assertEquals(usb_chips.FTDI, usb_chips.chip_of(0x0403, 0x6015, one));
        assertEquals(usb_chips.CP210X, usb_chips.chip_of(0x10c4, 0xea60, one));
        assertEquals(usb_chips.PL2303, usb_chips.chip_of(0x067b, 0x2303, one));
        assertEquals(usb_chips.CH34X, usb_chips.chip_of(0x1a86, 0x7523, one));
        // u-blox: CDC
        final List<usb_serial_conn.iface> cdc = Arrays.asList(
                f(0, usb_serial_conn.USB_CLASS_CDC_COMM, ep(3, DIR_IN)),
                bulk(1, usb_serial_conn.USB_CLASS_CDC_DATA));
        assertEquals(usb_chips.CDC, usb_chips.chip_of(0x1546, 0x01a8, cdc));
        // unknown vendor id, unknown product of a known vendor: generic
        assertEquals(usb_chips.GENERIC, usb_chips.chip_of(0x1234, 0x5678, one));
        assertEquals(usb_chips.GENERIC, usb_chips.chip_of(0x0403, 0x1111, one));
        assertEquals("ftdi", usb_chips.name(usb_chips.FTDI));
    }

    @Test
    public void ports_cdc_pairs_each_data_interface_with_its_control() {
        final List<usb_serial_conn.iface> two = Arrays.asList(
                f(0, usb_serial_conn.USB_CLASS_CDC_COMM, ep(3, DIR_IN)),
                bulk(1, usb_serial_conn.USB_CLASS_CDC_DATA),
                f(2, usb_serial_conn.USB_CLASS_CDC_COMM, ep(3, DIR_IN)),
                bulk(3, usb_serial_conn.USB_CLASS_CDC_DATA));
        final List<usb_chips.port> p = usb_chips.ports(usb_chips.CDC, two);
        assertEquals(2, p.size());
        assertEquals(1, p.get(0).data);
        assertEquals(0, p.get(0).ctrl);
        assertEquals(3, p.get(1).data);
        assertEquals(2, p.get(1).ctrl);
        assertEquals(1, p.get(1).number);
    }

    @Test
    public void ports_vendor_chips() {
        final List<usb_serial_conn.iface> four = new ArrayList<>();
        for (int i = 0; i < 4; i++)
            four.add(bulk(i, 0xff));
        assertEquals("CP2108: 4", 4, usb_chips.ports(usb_chips.CP210X, four).size());
        assertEquals("FT4232H: 4", 4, usb_chips.ports(usb_chips.FTDI, four).size());
        assertEquals(1, usb_chips.ports(usb_chips.PL2303, four).size());
        assertEquals(1, usb_chips.ports(usb_chips.CH34X, four).size());
        // generic: only a device with exactly one interface
        assertEquals(0, usb_chips.ports(usb_chips.GENERIC, four).size());
        assertEquals(1, usb_chips.ports(usb_chips.GENERIC, four.subList(0, 1)).size());
        // no bulk pair: no port
        assertEquals(0, usb_chips.ports(usb_chips.FTDI,
                Collections.singletonList(f(0, 0xff, ep(XFER_BULK, DIR_IN)))).size());
        assertEquals(0, usb_chips.ports(usb_chips.FTDI, null).size());
        // bounded
        final List<usb_serial_conn.iface> many = new ArrayList<>();
        for (int i = 0; i < 20; i++)
            many.add(bulk(i, 0xff));
        assertEquals(usb_chips.MAX_PORTS, usb_chips.ports(usb_chips.FTDI, many).size());
    }

    @Test
    public void ftdi_baud_matches_an232b05() {
        // values from FTDI AN232B-05 / the Linux ftdi_sio driver
        assertArrayEquals(new int[] {0x4138, 0}, usb_chips.ftdi_baud(9600, false, 0));
        assertArrayEquals(new int[] {0x001a, 0}, usb_chips.ftdi_baud(115200, false, 0));
        assertArrayEquals(new int[] {0xc04e, 0}, usb_chips.ftdi_baud(38400, false, 0));
        assertArrayEquals(new int[] {0x0271, 0}, usb_chips.ftdi_baud(4800, false, 0));
        assertArrayEquals(new int[] {0x8003, 0}, usb_chips.ftdi_baud(921600, false, 0));
        // with port: index carries port number + 1
        assertArrayEquals(new int[] {0x4138, 2}, usb_chips.ftdi_baud(9600, true, 1));
        // out of reach
        assertNull(usb_chips.ftdi_baud(0, false, 0));
        assertNull(usb_chips.ftdi_baud(-1, false, 0));
        assertNull(usb_chips.ftdi_baud(100, false, 0)); // divisor over 0x3fff
        assertNull(usb_chips.ftdi_baud(5_000_000, false, 0));
        assertTrue(usb_chips.ftdi_baud_with_port(0x0700, 1)); // FT2232H
        assertTrue(usb_chips.ftdi_baud_with_port(0x0600, 2));
        assertTrue(!usb_chips.ftdi_baud_with_port(0x0600, 1)); // FT232R
    }

    @Test
    public void ch34x_baud_matches_linux_ch341() {
        assertArrayEquals(new int[] {0xb282, 0x0c}, usb_chips.ch34x_baud(9600));
        assertArrayEquals(new int[] {0xcc83, 0x08}, usb_chips.ch34x_baud(115200));
        assertArrayEquals(new int[] {0xf387, 0x00}, usb_chips.ch34x_baud(921600));
        assertNull(usb_chips.ch34x_baud(0));
        assertNull(usb_chips.ch34x_baud(1)); // factor too large even at divisor 0
    }

    static byte[] dev_desc(int bcd_usb, int cls, int max0, int bcd_dev) {
        final byte[] d = new byte[18];
        d[2] = (byte) bcd_usb;
        d[3] = (byte) (bcd_usb >> 8);
        d[4] = (byte) cls;
        d[7] = (byte) max0;
        d[12] = (byte) bcd_dev;
        d[13] = (byte) (bcd_dev >> 8);
        return d;
    }

    @Test
    public void pl2303_type_from_descriptor() {
        assertEquals(usb_chips.PL_01, usb_chips.pl2303_type(dev_desc(0x110, 0x02, 64, 0x300)));
        assertEquals(usb_chips.PL_01, usb_chips.pl2303_type(dev_desc(0x110, 0, 8, 0x300)));
        assertEquals(usb_chips.PL_HX, usb_chips.pl2303_type(dev_desc(0x110, 0, 64, 0x300)));
        assertEquals(usb_chips.PL_PROBE, usb_chips.pl2303_type(dev_desc(0x200, 0, 64, 0x300)));
        assertEquals(usb_chips.PL_PROBE, usb_chips.pl2303_type(dev_desc(0x200, 0, 64, 0x500)));
        assertEquals(usb_chips.PL_HXN, usb_chips.pl2303_type(dev_desc(0x200, 0, 64, 0x100)));
        // truncated or missing descriptor: the common HX path
        assertEquals(usb_chips.PL_HX, usb_chips.pl2303_type(null));
        assertEquals(usb_chips.PL_HX, usb_chips.pl2303_type(new byte[5]));
    }

    static final class recorder implements usb_chips.ctl_port {
        final List<String> calls = new ArrayList<>();
        int fail_at = -1;

        @Override
        public int control(int type, int req, int value, int index, byte[] buf, int len, int timeout_ms) {
            calls.add(String.format("%02x/%02x v=%04x i=%04x len=%d", type, req, value & 0xffff, index & 0xffff, len));
            return calls.size() - 1 == fail_at ? -1 : len;
        }
    }

    static usb_chips.port port0() {
        return usb_chips.ports(usb_chips.FTDI, Collections.singletonList(bulk(0, 0xff))).get(0);
    }

    @Test
    public void ftdi_open_sequence() throws IOException {
        final recorder r = new recorder();
        final List<usb_chips.ctl> s = usb_chips.open_steps(usb_chips.FTDI, 9600, port0(), -1, 0x0600, 1, 0);
        assertEquals(0, usb_chips.run_steps(r, s, "FTDI"));
        assertEquals(Arrays.asList(
                "40/00 v=0000 i=0001 len=0",
                "40/01 v=0303 i=0001 len=0",
                "40/02 v=0000 i=0001 len=0",
                "40/03 v=4138 i=0000 len=0",
                "40/04 v=0008 i=0001 len=0"), r.calls);
    }

    @Test
    public void cp210x_open_sequence_sends_baud_le32() throws IOException {
        final List<usb_chips.ctl> s = usb_chips.open_steps(usb_chips.CP210X, 115200, port0(), -1, 0, 1, 0);
        assertEquals(4, s.size());
        assertEquals(0x41, s.get(0).type);
        assertEquals(0x1e, s.get(2).req);
        assertArrayEquals(new byte[] {0x00, (byte) 0xc2, 0x01, 0x00}, s.get(2).data);
        assertEquals(0x0800, s.get(3).value);
    }

    @Test
    public void pl2303_hxn_and_hx_sequences_end_with_cdc_line_coding() throws IOException {
        final List<usb_chips.ctl> hxn = usb_chips.open_steps(usb_chips.PL2303, 4800, port0(), -1, 0, 1, usb_chips.PL_HXN);
        assertEquals(0x80, hxn.get(0).req);
        assertEquals(3, hxn.size());
        final List<usb_chips.ctl> hx = usb_chips.open_steps(usb_chips.PL2303, 4800, port0(), -1, 0, 1, usb_chips.PL_HX);
        assertEquals(0x44, hx.get(hx.size() - 3).index);
        final List<usb_chips.ctl> v01 = usb_chips.open_steps(usb_chips.PL2303, 4800, port0(), -1, 0, 1, usb_chips.PL_01);
        assertEquals(0x24, v01.get(v01.size() - 3).index);
        final usb_chips.ctl lc = hx.get(hx.size() - 2);
        assertEquals(0x21, lc.type);
        assertEquals(0x20, lc.req);
        assertEquals(7, lc.data.length);
        assertTrue(lc.must);
    }

    @Test
    public void ch34x_sequence_and_bad_baud() throws IOException {
        final List<usb_chips.ctl> s = usb_chips.open_steps(usb_chips.CH34X, 9600, port0(), -1, 0, 1, 0);
        assertEquals(0x5f, s.get(0).req);
        assertEquals(0xb282, s.get(2).index);
        try {
            usb_chips.open_steps(usb_chips.CH34X, 1, port0(), -1, 0, 1, 0);
            fail("a baud the chip cannot do must be refused");
        } catch (IOException e) {
            assertTrue(e.getMessage().contains("CH34x"));
        }
        try {
            usb_chips.open_steps(usb_chips.FTDI, 100, port0(), -1, 0, 1, 0);
            fail("a baud the chip cannot do must be refused");
        } catch (IOException e) {
            assertTrue(e.getMessage().contains("FTDI"));
        }
    }

    @Test
    public void cdc_steps_are_soft_and_generic_has_none() throws IOException {
        final List<usb_chips.ctl> cdc = usb_chips.open_steps(usb_chips.CDC, 9600, port0(), 0, 0, 2, 0);
        assertEquals(2, cdc.size());
        final recorder r = new recorder();
        r.fail_at = 0;
        assertEquals("a CDC refusal is counted, not fatal", 1, usb_chips.run_steps(r, cdc, "CDC"));
        assertEquals(0, usb_chips.open_steps(usb_chips.CDC, 9600, port0(), -1, 0, 1, 0).size());
        assertEquals(0, usb_chips.open_steps(usb_chips.GENERIC, 9600, port0(), -1, 0, 1, 0).size());
    }

    @Test
    public void a_failed_vendor_step_aborts_and_names_it() throws IOException {
        final recorder r = new recorder();
        r.fail_at = 3;
        final List<usb_chips.ctl> s = usb_chips.open_steps(usb_chips.FTDI, 9600, port0(), -1, 0, 1, 0);
        try {
            usb_chips.run_steps(r, s, "FTDI");
            fail();
        } catch (IOException e) {
            assertEquals("USB FTDI setup step 4 of 5 failed", e.getMessage());
        }
        assertEquals("nothing sent after the failure", 4, r.calls.size());
    }

    @Test
    public void ftdi_strip_drops_status_per_packet() throws IOException {
        // two 64-byte packets + a 10-byte tail, each opening with 2 status bytes
        final byte[] buf = new byte[138];
        int v = 0;
        for (int p = 0; p < buf.length; p += 64) {
            buf[p] = 0x01;
            buf[p + 1] = 0x60;
            for (int i = p + 2; i < Math.min(p + 64, buf.length); i++)
                buf[i] = (byte) (v++);
        }
        final int n = usb_chips.ftdi_strip(buf, buf.length, 64);
        assertEquals(138 - 6, n);
        for (int i = 0; i < n; i++)
            assertEquals((byte) i, buf[i]);
        // status only: nothing left
        assertEquals(0, usb_chips.ftdi_strip(new byte[] {1, 0x60}, 2, 64));
        assertEquals(0, usb_chips.ftdi_strip(new byte[0], 0, 64));
    }

    @Test
    public void ftdi_strip_refuses_bad_framing() {
        try {
            usb_chips.ftdi_strip(new byte[] {1}, 1, 64);
            fail();
        } catch (IOException expected) {
        }
        try {
            usb_chips.ftdi_strip(new byte[] {1, 2, 3}, 3, 2);
            fail();
        } catch (IOException expected) {
        }
        // a tail chunk under 2 bytes
        try {
            usb_chips.ftdi_strip(new byte[65], 65, 64);
            fail();
        } catch (IOException expected) {
        }
    }

    @Test
    public void usb_port_arg() {
        assertEquals(0, usb_serial_conn.parse_port(null));
        assertEquals(0, usb_serial_conn.parse_port(""));
        assertEquals(3, usb_serial_conn.parse_port("3"));
        assertEquals(2, usb_serial_conn.parse_port(2));
        for (Object bad : new Object[] {-1, 8, "x", "1.5"}) {
            try {
                usb_serial_conn.parse_port(bad);
                fail("bad port " + bad);
            } catch (IllegalArgumentException expected) {
            }
        }
    }
}
