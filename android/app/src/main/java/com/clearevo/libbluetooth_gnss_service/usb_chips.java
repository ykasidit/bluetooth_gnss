package com.clearevo.libbluetooth_gnss_service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

// USB-serial chips besides CDC-ACM: FTDI, Silicon Labs CP210x, Prolific PL2303, WCH CH340/CH341.
// Pure: which chip, which ports, and the control requests that set a port to <baud> 8N1 with
// DTR/RTS on. The shell (usb_serial_conn) sends them through a ctl_port.
// Requests, values and ids as in usb-serial-for-android's drivers (MIT; FtdiSerialDriver,
// Cp21xxSerialDriver, ProlificSerialDriver, Ch34xSerialDriver, UsbId), read 2026-12-08.
public final class usb_chips {

    private usb_chips() {
    }

    public static final int CDC = 0;
    public static final int FTDI = 1;
    public static final int CP210X = 2;
    public static final int PL2303 = 3;
    public static final int CH34X = 4;
    public static final int GENERIC = 5; // one interface with bulk IN + OUT, nothing sent

    public static final int VID_FTDI = 0x0403;
    public static final int VID_SILABS = 0x10c4;
    public static final int VID_PROLIFIC = 0x067b;
    public static final int VID_QINHENG = 0x1a86;

    static final int[] PID_FTDI = {0x6001, 0x6010, 0x6011, 0x6014, 0x6015};
    static final int[] PID_SILABS = {0xea60, 0xea70, 0xea71};
    static final int[] PID_PROLIFIC = {0x2303, 0x23a3, 0x23b3, 0x23c3, 0x23d3, 0x23e3, 0x23f3};
    static final int[] PID_QINHENG = {0x7523, 0x5523};

    public static final int MAX_PORTS = 8; // CP2108 has 4, FT4232H 4

    public static String name(int chip) {
        switch (chip) {
            case CDC:
                return "cdc";
            case FTDI:
                return "ftdi";
            case CP210X:
                return "cp210x";
            case PL2303:
                return "pl2303";
            case CH34X:
                return "ch34x";
            default:
                return "generic";
        }
    }

    static boolean has(int[] a, int v) {
        for (int x : a) {
            if (x == v)
                return true;
        }
        return false;
    }

    // CDC first (a vendor's own CDC chip, e.g. WCH CH9102, is driven as CDC), then the known ids
    public static int chip_of(int vid, int pid, List<usb_serial_conn.iface> ifaces) {
        if (ifaces != null) {
            for (usb_serial_conn.iface f : ifaces) {
                if (f.cls == usb_serial_conn.USB_CLASS_CDC_DATA && usb_serial_conn.bulk_ep(f, usb_serial_conn.DIR_IN) >= 0
                        && usb_serial_conn.bulk_ep(f, usb_serial_conn.DIR_OUT) >= 0)
                    return CDC;
            }
        }
        if (vid == VID_FTDI && has(PID_FTDI, pid))
            return FTDI;
        if (vid == VID_SILABS && has(PID_SILABS, pid))
            return CP210X;
        if (vid == VID_PROLIFIC && has(PID_PROLIFIC, pid))
            return PL2303;
        if (vid == VID_QINHENG && has(PID_QINHENG, pid))
            return CH34X;
        return GENERIC;
    }

    // one serial port: its data interface (index in the list), endpoints, CDC control interface
    public static final class port {
        public final int data;
        public final int ep_in;
        public final int ep_out;
        public final int ctrl; // CDC communication interface index, -1 if none
        public final int number; // 0-based, as the chip numbers its ports

        port(int data, int ep_in, int ep_out, int ctrl, int number) {
            this.data = data;
            this.ep_in = ep_in;
            this.ep_out = ep_out;
            this.ctrl = ctrl;
            this.number = number;
        }
    }

    // The serial ports of a device, in interface order; empty when it has none we can drive.
    public static List<port> ports(int chip, List<usb_serial_conn.iface> ifaces) {
        final List<port> out = new ArrayList<>();
        if (ifaces == null || ifaces.isEmpty())
            return out;
        if (chip == CDC) {
            int ctrl = -1;
            for (int i = 0; i < ifaces.size() && out.size() < MAX_PORTS; i++) {
                final usb_serial_conn.iface f = ifaces.get(i);
                if (f.cls == usb_serial_conn.USB_CLASS_CDC_COMM) {
                    ctrl = i; // a function's control interface comes before its data interface
                    continue;
                }
                if (f.cls != usb_serial_conn.USB_CLASS_CDC_DATA)
                    continue;
                final int in = usb_serial_conn.bulk_ep(f, usb_serial_conn.DIR_IN);
                final int o = usb_serial_conn.bulk_ep(f, usb_serial_conn.DIR_OUT);
                if (in >= 0 && o >= 0)
                    out.add(new port(i, in, o, ctrl, out.size()));
                ctrl = -1;
            }
            return out;
        }
        // vendor chips: PL2303 and CH34x have one port; FTDI and CP210x one per interface
        final int max = (chip == PL2303 || chip == CH34X || chip == GENERIC) ? 1 : MAX_PORTS;
        if (chip == GENERIC && ifaces.size() != 1)
            return out;
        for (int i = 0; i < ifaces.size() && out.size() < max; i++) {
            final usb_serial_conn.iface f = ifaces.get(i);
            final int in = usb_serial_conn.bulk_ep(f, usb_serial_conn.DIR_IN);
            final int o = usb_serial_conn.bulk_ep(f, usb_serial_conn.DIR_OUT);
            if (in >= 0 && o >= 0)
                out.add(new port(i, in, o, -1, i));
        }
        return out;
    }

    // ---- control requests ----

    // one control transfer; in_len > 0 = a read of that many bytes; must = a failure aborts the open
    public static final class ctl {
        public final int type;
        public final int req;
        public final int value;
        public final int index;
        public final byte[] data;
        public final int in_len;
        public final boolean must;

        ctl(int type, int req, int value, int index, byte[] data, int in_len, boolean must) {
            this.type = type;
            this.req = req;
            this.value = value;
            this.index = index;
            this.data = data;
            this.in_len = in_len;
            this.must = must;
        }

        @Override
        public String toString() {
            return String.format(java.util.Locale.ROOT, "%02x/%02x v=%04x i=%04x%s%s", type, req, value & 0xffff, index & 0xffff,
                    data == null ? "" : " d=" + data.length, in_len > 0 ? " in=" + in_len : "");
        }
    }

    // the seam: the real one is UsbDeviceConnection.controlTransfer, tests use a recorder
    public interface ctl_port {
        int control(int type, int req, int value, int index, byte[] buf, int len, int timeout_ms);
    }

    static final int VENDOR_OUT = 0x40;
    static final int VENDOR_IN = 0xc0;
    static final int CLASS_IFACE_OUT = 0x21;
    static final int CP_OUT = 0x41; // vendor, interface recipient

    static ctl out(int type, int req, int value, int index) {
        return new ctl(type, req, value, index, null, 0, true);
    }

    static ctl in(int req, int value, int index, int len) {
        return new ctl(VENDOR_IN, req, value, index, null, len, true);
    }

    static byte[] le32(int v) {
        return new byte[] {(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >>> 24)};
    }

    // FTDI: {value, index} of SET_BAUD_RATE on the 3 MHz base clock; null if not reachable within 3 %
    public static int[] ftdi_baud(int baud, boolean with_port, int port_number) {
        if (baud <= 0 || baud > 3500000)
            return null;
        int divisor, sub, effective;
        if (baud >= 2500000) {
            divisor = 0;
            sub = 0;
            effective = 3000000;
        } else if (baud >= 1750000) {
            divisor = 1;
            sub = 0;
            effective = 2000000;
        } else {
            divisor = (24000000 << 1) / baud;
            divisor = (divisor + 1) >> 1;
            sub = divisor & 0x07;
            divisor >>= 3;
            if (divisor > 0x3fff)
                return null;
            effective = (24000000 << 1) / ((divisor << 3) + sub);
            effective = (effective + 1) >> 1;
        }
        if (Math.abs(1.0 - effective / (double) baud) >= 0.031)
            return null;
        // eighths of the divisor: bits 14-15 of value and bit 0 of index (FTDI AN232B-05)
        final int[] code = {0, 3, 2, 4, 1, 5, 6, 7};
        int value = divisor | ((code[sub] & 3) << 14);
        int index = code[sub] >> 2;
        if (with_port)
            index = (index << 8) | (port_number + 1);
        return new int[] {value, index};
    }

    // FTDI: H chips (bcdDevice high byte 7, 8, 9) and multi-interface chips put the port in SET_BAUD_RATE's index
    public static boolean ftdi_baud_with_port(int bcd_device, int iface_count) {
        final int t = (bcd_device >> 8) & 0xff;
        return t == 7 || t == 8 || t == 9 || iface_count > 1;
    }

    // CH34x: the two register values of the baud rate; null if out of range
    public static int[] ch34x_baud(int baud) {
        if (baud <= 0)
            return null;
        long factor;
        long divisor;
        if (baud == 921600) {
            divisor = 7;
            factor = 0xf300;
        } else if (baud == 307200) {
            divisor = 7;
            factor = 0xd900;
        } else {
            factor = 1532620800L / baud;
            divisor = 3;
            while (factor > 0xfff0 && divisor > 0) {
                factor >>= 3;
                divisor--;
            }
            if (factor > 0xfff0)
                return null;
            factor = 0x10000 - factor;
        }
        divisor |= 0x0080; // else the CH341A waits until its buffer is full
        return new int[] {(int) ((factor & 0xff00) | divisor), (int) (factor & 0xff)};
    }

    public static final int PL_01 = 0;
    public static final int PL_HX = 1;
    public static final int PL_T = 2;
    public static final int PL_HXN = 3;
    public static final int PL_PROBE = -1; // HX or T: ask the chip (hx status read)

    // PL2303 type from the raw device descriptor (bytes: 2-3 bcdUSB, 4 class, 7 maxPacketSize0, 12-13 bcdDevice)
    public static int pl2303_type(byte[] raw) {
        if (raw == null || raw.length < 14)
            return PL_HX;
        final int usb = (raw[2] & 0xff) | ((raw[3] & 0xff) << 8);
        final int dev = (raw[12] & 0xff) | ((raw[13] & 0xff) << 8);
        if ((raw[4] & 0xff) == 0x02 || (raw[7] & 0xff) != 64)
            return PL_01;
        if (usb == 0x200) {
            if (dev == 0x300 || dev == 0x500)
                return PL_PROBE;
            return PL_HXN;
        }
        return PL_HX;
    }

    static ctl[] cdc_line(int baud, int iface, boolean must) {
        final byte[] lc = usb_serial_conn.line_coding(baud);
        return new ctl[] {
                new ctl(CLASS_IFACE_OUT, usb_serial_conn.SET_LINE_CODING, 0, iface, lc, 0, must),
                new ctl(CLASS_IFACE_OUT, usb_serial_conn.SET_CONTROL_LINE_STATE,
                        usb_serial_conn.CONTROL_DTR | usb_serial_conn.CONTROL_RTS, iface, null, 0, must)};
    }

    /**
     * The requests that open one port at <baud> 8N1, DTR and RTS on.
     * ctrl_iface_id: the CDC control interface's id (-1 none); bcd_device / iface_count: FTDI;
     * pl_type: PL2303 (pl2303_type, PL_PROBE resolved by the shell). Throws for a baud the chip cannot do.
     */
    public static List<ctl> open_steps(int chip, int baud, port p, int ctrl_iface_id, int bcd_device, int iface_count, int pl_type) throws IOException {
        final List<ctl> s = new ArrayList<>();
        switch (chip) {
            case CDC:
                // some CDC devices refuse these and stream anyway: not a failure
                if (ctrl_iface_id >= 0)
                    java.util.Collections.addAll(s, cdc_line(baud, ctrl_iface_id, false));
                break;
            case FTDI: {
                final int idx = p.number + 1;
                final int[] b = ftdi_baud(baud, ftdi_baud_with_port(bcd_device, iface_count), p.number);
                if (b == null)
                    throw new IOException("FTDI cannot run at " + baud + " baud");
                s.add(out(VENDOR_OUT, 0x00, 0, idx));          // reset
                s.add(out(VENDOR_OUT, 0x01, 0x0303, idx));     // DTR + RTS on
                s.add(out(VENDOR_OUT, 0x02, 0, idx));          // no flow control
                s.add(out(VENDOR_OUT, 0x03, b[0], b[1]));      // baud rate
                s.add(out(VENDOR_OUT, 0x04, 0x0008, idx));     // 8 data bits, no parity, 1 stop bit
                break;
            }
            case CP210X: {
                final int idx = p.number;
                s.add(out(CP_OUT, 0x00, 0x0001, idx));         // UART enable
                s.add(out(CP_OUT, 0x07, 0x0303, idx));         // DTR + RTS on
                s.add(new ctl(CP_OUT, 0x1e, 0, idx, le32(baud), 0, true)); // baud rate
                s.add(out(CP_OUT, 0x03, 0x0800, idx));         // 8N1
                break;
            }
            case PL2303: {
                if (pl_type == PL_HXN) {
                    s.add(out(VENDOR_OUT, 0x80, 0x07, 0x03));  // reset both pipes
                } else {
                    s.add(out(VENDOR_OUT, 0x01, 0x08, 0));      // flush rx
                    s.add(out(VENDOR_OUT, 0x01, 0x09, 0));      // flush tx
                    s.add(in(0x01, 0x8484, 0, 1));
                    s.add(out(VENDOR_OUT, 0x01, 0x0404, 0));
                    s.add(in(0x01, 0x8484, 0, 1));
                    s.add(in(0x01, 0x8383, 0, 1));
                    s.add(in(0x01, 0x8484, 0, 1));
                    s.add(out(VENDOR_OUT, 0x01, 0x0404, 1));
                    s.add(in(0x01, 0x8484, 0, 1));
                    s.add(in(0x01, 0x8383, 0, 1));
                    s.add(out(VENDOR_OUT, 0x01, 0, 1));
                    s.add(out(VENDOR_OUT, 0x01, 1, 0));
                    s.add(out(VENDOR_OUT, 0x01, 2, pl_type == PL_01 ? 0x24 : 0x44));
                }
                java.util.Collections.addAll(s, cdc_line(baud, 0, true));
                break;
            }
            case CH34X: {
                final int[] b = ch34x_baud(baud);
                if (b == null)
                    throw new IOException("CH34x cannot run at " + baud + " baud");
                s.add(in(0x5f, 0, 0, 2));                      // version
                s.add(out(VENDOR_OUT, 0xa1, 0, 0));            // init
                s.add(out(VENDOR_OUT, 0x9a, 0x1312, b[0]));    // baud rate
                s.add(out(VENDOR_OUT, 0x9a, 0x0f2c, b[1]));
                s.add(in(0x95, 0x2518, 0, 2));
                s.add(out(VENDOR_OUT, 0x9a, 0x2518, 0xc3));    // rx + tx on, 8 data bits, no parity, 1 stop bit
                s.add(in(0x95, 0x0706, 0, 2));
                s.add(out(VENDOR_OUT, 0xa1, 0x501f, 0xd90a));
                s.add(out(VENDOR_OUT, 0x9a, 0x1312, b[0]));
                s.add(out(VENDOR_OUT, 0x9a, 0x0f2c, b[1]));
                s.add(out(VENDOR_OUT, 0xa4, ~(0x20 | 0x40) & 0xffff, 0)); // DTR + RTS on (active low)
                s.add(in(0x95, 0x0706, 0, 2));
                break;
            }
            default:
                break; // generic: nothing is known about it
        }
        return s;
    }

    static final int CONTROL_TIMEOUT_MS = 1000;

    // Sends the steps in order; a failed "must" step throws, others are counted. Returns failures.
    public static int run_steps(ctl_port c, List<ctl> steps, String chip_name) throws IOException {
        int failed = 0;
        for (int i = 0; i < steps.size(); i++) {
            final ctl s = steps.get(i);
            final byte[] buf = s.in_len > 0 ? new byte[s.in_len] : s.data;
            final int len = s.in_len > 0 ? s.in_len : (s.data == null ? 0 : s.data.length);
            final int r = c.control(s.type, s.req, s.value, s.index, buf, len, CONTROL_TIMEOUT_MS);
            if (r >= 0)
                continue;
            if (s.must)
                throw new IOException("USB " + chip_name + " setup step " + (i + 1) + " of " + steps.size() + " failed");
            failed++;
        }
        return failed;
    }

    // FTDI puts 2 modem status bytes at the start of every max-packet-size chunk of a read:
    // drops them. Returns the data length left in buf. A chunk under 2 bytes throws.
    public static int ftdi_strip(byte[] buf, int n, int packet) throws IOException {
        if (packet <= 2)
            throw new IOException("FTDI packet size " + packet);
        int dst = 0;
        for (int src = 0; src < n; src += packet) {
            final int len = Math.min(src + packet, n) - (src + 2);
            if (len < 0)
                throw new IOException("FTDI read shorter than its status header");
            System.arraycopy(buf, src + 2, buf, dst, len);
            dst += len;
        }
        return dst;
    }
}
