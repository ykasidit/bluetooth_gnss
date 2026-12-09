package com.clearevo.libbluetooth_gnss_service;

import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// Corrections from a USB serial radio (WP16, experimental usb_radio): a second USB serial device
// (a radio modem receiving RTCM from a base) read with the same chip drivers as a USB receiver
// (usb_serial_conn / usb_chips) and sent to the receiver like NTRIP data. One corrections source
// per session: with the radio chosen, NTRIP is not started (the settings offer one or the other).
// Pure rules here; the open is the thin shell at the bottom.
public final class usb_radio {
    private usb_radio() {
    }

    public static final String ARG_SRC = "corr_src"; // "ntrip" (default) or "usb_radio"
    public static final String SRC_USB_RADIO = "usb_radio";
    public static final String ARG_NAME = "usb_radio_name";
    public static final String ARG_VID = "usb_radio_vid";
    public static final String ARG_PID = "usb_radio_pid";
    public static final String ARG_BAUD = "usb_radio_baud";
    public static final String ARG_PORT = "usb_radio_port";
    public static final String[] ARGS = {ARG_SRC, ARG_NAME, ARG_VID, ARG_PID, ARG_BAUD, ARG_PORT};
    static final long RETRY_MS = 5000; // a radio unplugged or refusing: tried again this often

    // reasons shown on screen (ntrip_status "reason"); Dart has the same words for Japanese
    public static final String WHY_OFF = "The experimental feature \"Corrections from a USB serial radio\" is turned off.";
    public static final String WHY_NOT_FOUND = "The USB radio is not plugged in.";
    public static final String WHY_NO_PERMISSION = "Android has not allowed this app to use the USB radio. Open the app and choose the radio again.";
    public static final String WHY_SAME = "The USB radio chosen is the receiver itself. Choose the radio's own USB device.";
    public static final String WHY_FAILED = "The USB radio could not be read.";
    public static final String WHY_ENDED = "The USB radio stopped sending.";
    public static final String WHY_BAD_ARGS = "The USB radio settings are not valid.";

    public static final class cfg {
        public final String name;
        public final int vid, pid, baud, port;

        cfg(String name, int vid, int pid, int baud, int port) {
            this.name = name;
            this.vid = vid;
            this.pid = pid;
            this.baud = baud;
            this.port = port;
        }
    }

    /** true when the session's corrections source is the radio (whatever its other args say). */
    public static boolean chosen(Map<String, Object> args) {
        final Object v = args == null ? null : args.get(ARG_SRC);
        return v != null && SRC_USB_RADIO.equals(v.toString().trim());
    }

    /** The radio's settings, or null when not chosen. Throws IllegalArgumentException for bad values. */
    public static cfg from_args(Map<String, Object> args) {
        if (!chosen(args))
            return null;
        final Object n = args.get(ARG_NAME);
        final String name = n == null ? "" : n.toString().trim();
        final int vid = usb_serial_conn.parse_usb_id(args.get(ARG_VID), ARG_VID);
        final int pid = usb_serial_conn.parse_usb_id(args.get(ARG_PID), ARG_PID);
        // a radio is always named: "the only USB device" could be the receiver itself
        if (vid < 0 && name.isEmpty())
            throw new IllegalArgumentException("usb radio: no device chosen");
        return new cfg(name, vid, pid, usb_serial_conn.parse_baud(args.get(ARG_BAUD)), usb_serial_conn.parse_port(args.get(ARG_PORT)));
    }

    /** Which attached device is the radio: never the receiver's own (index or -1). */
    public static int find(List<usb_serial_conn.dev_info> devs, cfg c, String receiver_dev_name) {
        if (c == null || devs == null)
            return -1;
        final List<usb_serial_conn.dev_info> others = new ArrayList<>();
        final List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < devs.size(); i++) {
            final usb_serial_conn.dev_info d = devs.get(i);
            if (receiver_dev_name != null && receiver_dev_name.equals(d.name))
                continue;
            others.add(d);
            idx.add(i);
        }
        final int i = usb_serial_conn.find_device(others, c.name, c.vid, c.pid);
        return i < 0 ? -1 : idx.get(i);
    }

    /** The reason shown for what ended or refused a read of the radio. */
    public static String why(Exception e) {
        if (e instanceof SecurityException)
            return WHY_NO_PERMISSION;
        final String m = e == null || e.getMessage() == null ? "" : e.getMessage();
        if (m.contains(WHY_NOT_FOUND))
            return WHY_NOT_FOUND;
        if (m.contains(WHY_SAME))
            return WHY_SAME;
        if (e instanceof java.io.EOFException)
            return WHY_ENDED;
        return WHY_FAILED;
    }

    // ---- shell ----

    /** Opens the radio (permission was given in the app when it was chosen). */
    public static stream_conn.pair open(Context ctx, cfg c, String receiver_dev_name) throws Exception {
        final UsbManager m = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        final List<UsbDevice> devs = usb_serial_conn.devices(m);
        final int i = find(usb_serial_conn.infos(devs), c, receiver_dev_name);
        if (i < 0) {
            if (receiver_dev_name != null && find(usb_serial_conn.infos(devs), c, null) >= 0)
                throw new IOException(WHY_SAME);
            throw new IOException(WHY_NOT_FOUND);
        }
        return usb_serial_conn.open(ctx, devs.get(i), c.baud, c.port);
    }
}
