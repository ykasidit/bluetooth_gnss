package com.clearevo.libbluetooth_gnss_service;

import static com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service.log;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.SystemClock;

import androidx.core.content.ContextCompat;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

// USB serial source (BETA, USB OTG) with Android's own UsbManager, no library.
// CDC-ACM (a data interface of class 0x0A with bulk IN + OUT; line coding and DTR/RTS go to the
// CDC communication interface), and the vendor chips in usb_chips (FTDI, CP210x, PL2303, CH34x)
// with their own set-up requests. Also tried, not promised: any other device whose only interface
// has bulk IN + OUT (sent nothing: it must stream at its default rate). A device with several
// serial ports (multi-function CDC, FT2232/FT4232, CP2105/CP2108) opens the port chosen.
public final class usb_serial_conn {

    private usb_serial_conn() {
    }

    static final String TAG = "btgnss_usb";

    public static final int USB_CLASS_CDC_COMM = 0x02;
    public static final int USB_CLASS_CDC_DATA = 0x0A;
    public static final int XFER_BULK = 2; // UsbConstants.USB_ENDPOINT_XFER_BULK
    public static final int DIR_IN = 0x80; // UsbConstants.USB_DIR_IN
    public static final int DIR_OUT = 0x00;

    public static final int DEFAULT_BAUD = 9600;
    static final int[] BAUDS = {1200, 2400, 4800, 9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600};

    static final int READ_TIMEOUT_MS = 1000;
    static final int WRITE_TIMEOUT_MS = 1000;
    static final int CONTROL_TIMEOUT_MS = 1000;
    // a -1 this close to the timeout was the timeout (no data), earlier it was an error
    static final int TIMEOUT_SLACK_MS = 50;
    static final int MAX_SUSPECT_READS = 10;
    static final int MAX_TRANSFER = 16 * 1024; // bulkTransfer's limit before Android 9

    // CDC PSTN requests (class request to the interface)
    static final int REQTYPE_HOST_TO_INTERFACE_CLASS = 0x21;
    static final int SET_LINE_CODING = 0x20;
    static final int SET_CONTROL_LINE_STATE = 0x22;
    static final int CONTROL_DTR = 0x01;
    static final int CONTROL_RTS = 0x02;

    // ---- descriptor model and pure decisions, unit tested in test_usb_serial_conn ----

    public static final class iface {
        final int id;
        final int cls;
        final int[] ep_type;
        final int[] ep_dir;

        public iface(int id, int cls, int[] ep_type, int[] ep_dir) {
            this.id = id;
            this.cls = cls;
            this.ep_type = ep_type;
            this.ep_dir = ep_dir;
        }
    }

    public static final class pick {
        final int data;   // index into the interface list
        final int ep_in;  // endpoint index in that interface
        final int ep_out;
        final int ctrl;   // index of the CDC communication interface, -1 if none
        final boolean cdc;

        pick(int data, int ep_in, int ep_out, int ctrl, boolean cdc) {
            this.data = data;
            this.ep_in = ep_in;
            this.ep_out = ep_out;
            this.ctrl = ctrl;
            this.cdc = cdc;
        }
    }

    static int bulk_ep(iface f, int dir) {
        for (int e = 0; e < f.ep_type.length && e < f.ep_dir.length; e++) {
            if (f.ep_type[e] == XFER_BULK && f.ep_dir[e] == dir)
                return e;
        }
        return -1;
    }

    // CDC data interface first; else a device with one interface that has bulk IN + OUT
    public static pick pick_interface(List<iface> ifaces) {
        if (ifaces == null || ifaces.isEmpty())
            return null;
        int ctrl = -1;
        for (int i = 0; i < ifaces.size(); i++) {
            if (ifaces.get(i).cls == USB_CLASS_CDC_COMM) {
                ctrl = i;
                break;
            }
        }
        for (int i = 0; i < ifaces.size(); i++) {
            iface f = ifaces.get(i);
            if (f.cls != USB_CLASS_CDC_DATA)
                continue;
            int in = bulk_ep(f, DIR_IN);
            int out = bulk_ep(f, DIR_OUT);
            if (in >= 0 && out >= 0)
                return new pick(i, in, out, ctrl, true);
        }
        if (ifaces.size() == 1) {
            iface f = ifaces.get(0);
            int in = bulk_ep(f, DIR_IN);
            int out = bulk_ep(f, DIR_OUT);
            if (in >= 0 && out >= 0)
                return new pick(0, in, out, -1, false);
        }
        return null;
    }

    // CDC line coding: rate (little endian), 1 stop bit, no parity, 8 data bits
    public static byte[] line_coding(int baud) {
        return new byte[] {
                (byte) (baud & 0xff), (byte) ((baud >> 8) & 0xff), (byte) ((baud >> 16) & 0xff), (byte) ((baud >>> 24) & 0xff),
                0, 0, 8};
    }

    // absent = 9600; else one of the standard rates
    // absent = port 0; else 0..MAX_PORTS-1
    public static int parse_port(Object v) {
        if (v == null || (v instanceof String && ((String) v).trim().isEmpty()))
            return 0;
        final long p = tcp_conn.whole_number(v, "usb_port");
        if (p < 0 || p >= usb_chips.MAX_PORTS)
            throw new IllegalArgumentException("usb_port out of range: " + p);
        return (int) p;
    }

    public static int parse_baud(Object v) {
        if (v == null || (v instanceof String && ((String) v).trim().isEmpty()))
            return DEFAULT_BAUD;
        final long b = tcp_conn.whole_number(v, "usb_baud");
        for (int s : BAUDS) {
            if (s == b)
                return s;
        }
        throw new IllegalArgumentException("usb_baud not a standard rate: " + b);
    }

    // absent = -1; else 0..0xffff, decimal or "0x" hex
    public static int parse_usb_id(Object v, String key) {
        if (v == null || (v instanceof String && ((String) v).trim().isEmpty()))
            return -1;
        long id;
        if (v instanceof String && ((String) v).trim().toLowerCase(java.util.Locale.ROOT).startsWith("0x")) {
            try {
                id = Long.parseLong(((String) v).trim().substring(2), 16);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(key + " is not a hex number");
            }
        } else {
            id = tcp_conn.whole_number(v, key);
        }
        if (id < 0 || id > 0xffff)
            throw new IllegalArgumentException(key + " out of range: " + id);
        return (int) id;
    }

    public static final class dev_info {
        final String name;
        final int vid;
        final int pid;

        public dev_info(String name, int vid, int pid) {
            this.name = name;
            this.vid = vid;
            this.pid = pid;
        }
    }

    // The device name changes on every plug-in, so after a replug the ids find it again.
    // Nothing named at all: the only attached device. Index, or -1.
    public static int find_device(List<dev_info> devs, String name, int vid, int pid) {
        if (devs == null || devs.isEmpty())
            return -1;
        final boolean has_name = name != null && !name.trim().isEmpty();
        if (has_name) {
            for (int i = 0; i < devs.size(); i++) {
                if (name.trim().equals(devs.get(i).name))
                    return i;
            }
        }
        if (vid >= 0) {
            for (int i = 0; i < devs.size(); i++) {
                dev_info d = devs.get(i);
                if (d.vid == vid && (pid < 0 || d.pid == pid))
                    return i;
            }
        }
        if (!has_name && vid < 0 && devs.size() == 1)
            return 0;
        return -1;
    }

    public static final int READ_DATA = 1;
    public static final int READ_IDLE = 0;
    public static final int READ_SUSPECT = -1;

    // bulkTransfer gives -1 for a timeout and for an error alike: tell them apart by the time taken
    public static int read_verdict(int n, long elapsed_ms, int timeout_ms) {
        if (n > 0)
            return READ_DATA;
        if (n == 0 || elapsed_ms >= timeout_ms - TIMEOUT_SLACK_MS)
            return READ_IDLE;
        return READ_SUSPECT;
    }

    // ---- Android shell ----

    static List<iface> model_of(UsbDevice d) {
        List<iface> out = new ArrayList<>();
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface ui = d.getInterface(i);
            int n = ui.getEndpointCount();
            int[] t = new int[n];
            int[] dir = new int[n];
            for (int e = 0; e < n; e++) {
                UsbEndpoint ep = ui.getEndpoint(e);
                t[e] = ep.getType();
                dir[e] = ep.getDirection();
            }
            out.add(new iface(ui.getId(), ui.getInterfaceClass(), t, dir));
        }
        return out;
    }

    static List<UsbDevice> devices(UsbManager m) {
        if (m == null)
            return new ArrayList<>();
        return new ArrayList<>(m.getDeviceList().values());
    }

    static List<dev_info> infos(List<UsbDevice> devs) {
        List<dev_info> out = new ArrayList<>();
        for (UsbDevice d : devs)
            out.add(new dev_info(d.getDeviceName(), d.getVendorId(), d.getProductId()));
        return out;
    }

    public static UsbDevice find(UsbManager m, String name, int vid, int pid) {
        List<UsbDevice> devs = devices(m);
        int i = find_device(infos(devs), name, vid, pid);
        return i < 0 ? null : devs.get(i);
    }

    static String product_name(UsbDevice d) {
        try {
            return d.getProductName();
        } catch (Throwable tr) {
            return null;
        }
    }

    // for the "list_usb_devices" method: no serial numbers
    public static List<HashMap<String, Object>> list_devices(Context context) {
        UsbManager m = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        List<HashMap<String, Object>> out = new ArrayList<>();
        for (UsbDevice d : devices(m)) {
            HashMap<String, Object> e = new HashMap<>();
            e.put("name", d.getDeviceName());
            e.put("vendor_id", d.getVendorId());
            e.put("product_id", d.getProductId());
            e.put("product_name", product_name(d));
            e.put("has_permission", m.hasPermission(d));
            final List<iface> model = model_of(d);
            final int chip = usb_chips.chip_of(d.getVendorId(), d.getProductId(), model);
            e.put("cdc", chip == usb_chips.CDC);
            e.put("chip", usb_chips.name(chip));
            e.put("ports", usb_chips.ports(chip, model).size());
            out.add(e);
        }
        return out;
    }

    // label on screen and in notifications
    public static String label(UsbDevice d) {
        String n = d == null ? null : product_name(d);
        return n == null || n.trim().isEmpty() ? "USB receiver" : n.trim();
    }

    // Opens a device this app already has permission for (the activity asks; the service
    // cannot show the dialog). Throws SecurityException without permission.
    public static stream_conn.pair open(Context context, UsbDevice dev, int baud, int port_index) throws Exception {
        final UsbManager m = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (dev == null)
            throw new IOException("USB receiver not found");
        if (!m.hasPermission(dev))
            throw new SecurityException("no USB permission for this device");
        final List<iface> model = model_of(dev);
        final int chip = usb_chips.chip_of(dev.getVendorId(), dev.getProductId(), model);
        final List<usb_chips.port> ports = usb_chips.ports(chip, model);
        if (ports.isEmpty())
            throw new IOException("USB device has no serial interface (bulk IN + OUT)");
        if (port_index >= ports.size())
            throw new IOException("USB port " + (port_index + 1) + " is not on this device (" + ports.size() + " ports)");
        final usb_chips.port p = ports.get(port_index);
        final UsbDeviceConnection conn = m.openDevice(dev);
        if (conn == null)
            throw new IOException("USB openDevice failed");
        final AtomicBoolean gone = new AtomicBoolean(false);
        final AtomicBoolean closed = new AtomicBoolean(false);
        final UsbInterface data = dev.getInterface(p.data);
        final UsbInterface ctrl = p.ctrl >= 0 ? dev.getInterface(p.ctrl) : null;
        final String dev_name = dev.getDeviceName();
        final BroadcastReceiver detach = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                @SuppressWarnings("deprecation")
                UsbDevice d = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (d == null || !dev_name.equals(d.getDeviceName()))
                    return;
                if (!gone.getAndSet(true))
                    log(TAG, "usb: device detached");
                conn.close(); // wakes the reader
            }
        };
        final Closeable closer = () -> {
            if (closed.getAndSet(true))
                return;
            try {
                context.unregisterReceiver(detach);
            } catch (Throwable tr) {
                // not registered yet
            }
            try {
                conn.releaseInterface(data);
                if (ctrl != null)
                    conn.releaseInterface(ctrl);
            } catch (Throwable tr) {
                // device already gone
            }
            conn.close();
        };
        try {
            ContextCompat.registerReceiver(context, detach, new IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED), ContextCompat.RECEIVER_NOT_EXPORTED);
            if (ctrl != null && !conn.claimInterface(ctrl, true))
                throw new IOException("USB claim of the control interface failed");
            if (!conn.claimInterface(data, true))
                throw new IOException("USB claim of the data interface failed");
            final byte[] raw = conn.getRawDescriptors();
            final int bcd = raw != null && raw.length >= 14 ? (raw[12] & 0xff) | ((raw[13] & 0xff) << 8) : 0;
            int pl = usb_chips.pl2303_type(raw);
            if (chip == usb_chips.PL2303 && pl == usb_chips.PL_PROBE) {
                // HX status read: a T chip answers it, an HXN does not
                byte[] st = new byte[1];
                pl = conn.controlTransfer(usb_chips.VENDOR_IN, 0x01, 0x8080, 0, st, 1, CONTROL_TIMEOUT_MS) >= 0 ? usb_chips.PL_T : usb_chips.PL_HXN;
            }
            final List<usb_chips.ctl> steps = usb_chips.open_steps(chip, baud, p, ctrl == null ? -1 : ctrl.getId(), bcd, dev.getInterfaceCount(), pl);
            final int soft_fails = usb_chips.run_steps(conn::controlTransfer, steps, usb_chips.name(chip));
            final UsbEndpoint ep_in = data.getEndpoint(p.ep_in);
            final UsbEndpoint ep_out = data.getEndpoint(p.ep_out);
            final int strip = chip == usb_chips.FTDI ? ep_in.getMaxPacketSize() : 0;
            log(TAG, String.format(java.util.Locale.ROOT, "usb: opened %04x:%04x %s port %d of %d, %d baud 8N1, %d set-up requests%s",
                    dev.getVendorId(), dev.getProductId(), usb_chips.name(chip), port_index + 1, ports.size(), baud, steps.size(),
                    soft_fails > 0 ? " (" + soft_fails + " refused, streaming anyway)" : ""));
            return new stream_conn.pair(new usb_in(conn, ep_in, gone, closed, strip), new usb_out(conn, ep_out, closed), closer);
        } catch (Exception e) {
            stream_conn.close_quietly(closer);
            throw e;
        }
    }

    // Thin InputStream over bulk IN (stream_conn reads streams). Returns data, or throws
    // when the device is gone; a quiet device just keeps it waiting (1 s turns, so close() is seen).
    static final class usb_in extends InputStream {
        final UsbDeviceConnection conn;
        final UsbEndpoint ep;
        final AtomicBoolean gone;
        final AtomicBoolean closed;
        final byte[] tmp = new byte[MAX_TRANSFER];
        final int strip; // FTDI: max packet size (status header per packet), 0 = none

        usb_in(UsbDeviceConnection conn, UsbEndpoint ep, AtomicBoolean gone, AtomicBoolean closed, int strip) {
            this.conn = conn;
            this.ep = ep;
            this.gone = gone;
            this.closed = closed;
            this.strip = strip;
        }

        @Override
        public int read() throws IOException {
            byte[] b = new byte[1];
            return read(b, 0, 1) == 1 ? b[0] & 0xff : -1;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int suspects = 0;
            while (true) {
                if (gone.get())
                    throw new IOException("USB device detached");
                if (closed.get())
                    return -1;
                final long t0 = SystemClock.elapsedRealtime();
                final int ask = strip > 0 ? Math.min(tmp.length, Math.max(strip, len / strip * strip)) : Math.min(len, tmp.length);
                final int n = conn.bulkTransfer(ep, tmp, ask, READ_TIMEOUT_MS);
                final int v = read_verdict(n, SystemClock.elapsedRealtime() - t0, READ_TIMEOUT_MS);
                if (v == READ_DATA) {
                    // FTDI sends a status-only packet every few ms when idle: nothing to return yet
                    final int got = strip > 0 ? usb_chips.ftdi_strip(tmp, n, strip) : n;
                    if (got == 0)
                        continue;
                    final int give = Math.min(got, len);
                    System.arraycopy(tmp, 0, b, off, give);
                    return give;
                }
                if (v == READ_IDLE) {
                    suspects = 0;
                    continue;
                }
                if (gone.get() || closed.get())
                    continue;
                // GET_STATUS to the device: fails once it is unplugged or dead
                byte[] st = new byte[2];
                if (conn.controlTransfer(0x80, 0x00, 0, 0, st, st.length, 200) < 0)
                    throw new IOException("USB read failed, device not answering");
                if (++suspects >= MAX_SUSPECT_READS)
                    throw new IOException("USB read failed " + suspects + " times in a row");
            }
        }
        // close() stays the InputStream no-op: the pair's closer owns the connection
    }

    static final class usb_out extends OutputStream {
        final UsbDeviceConnection conn;
        final UsbEndpoint ep;
        final AtomicBoolean closed;

        usb_out(UsbDeviceConnection conn, UsbEndpoint ep, AtomicBoolean closed) {
            this.conn = conn;
            this.ep = ep;
            this.closed = closed;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            while (len > 0) {
                if (closed.get())
                    throw new IOException("USB closed");
                int n = Math.min(len, MAX_TRANSFER);
                byte[] chunk = java.util.Arrays.copyOfRange(b, off, off + n);
                int w = conn.bulkTransfer(ep, chunk, n, WRITE_TIMEOUT_MS);
                if (w <= 0)
                    throw new IOException("USB write failed: " + w);
                off += w;
                len -= w;
            }
        }
    }
}
