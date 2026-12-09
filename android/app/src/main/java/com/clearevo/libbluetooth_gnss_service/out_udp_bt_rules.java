package com.clearevo.libbluetooth_gnss_service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/*
 * NMEA output over UDP and over a Bluetooth serial (SPP) server (WP17), pure: the options from
 * the connect args and how the receiver's lines (nmea_out_rules.cut, the same sentence switches
 * as the TCP output) are packed into datagrams. out_udp_bt.java is the shell.
 */
public final class out_udp_bt_rules {
    private out_udp_bt_rules() {
    }

    public static final String ARG_UDP_ON = "udp_out_on";
    public static final String ARG_UDP_HOST = "udp_out_host";
    public static final String ARG_UDP_PORT = "udp_out_port";
    public static final String ARG_BT_ON = "bt_out_on";

    public static final String DEFAULT_HOST = "127.0.0.1";
    // a datagram that fits one Ethernet frame (1500 - IPv4 20 - UDP 8): never fragmented
    public static final int DATAGRAM_MAX = 1472;

    public static final class config {
        public final boolean udp, bt;
        public final String host; // the UDP host: never logged
        public final int port, mask;

        config(boolean udp, String host, int port, boolean bt, int mask) {
            this.udp = udp;
            this.host = host;
            this.port = port;
            this.bt = bt;
            this.mask = mask;
        }

        public boolean any() {
            return (udp || bt) && mask != 0;
        }
    }

    public static config from_args(Map<String, Object> a) {
        final Object hv = a.get(ARG_UDP_HOST);
        final String h = nmea_out_rules.host(hv == null || hv.toString().trim().isEmpty() ? DEFAULT_HOST : hv);
        final int port = nmea_out_rules.port(a.get(ARG_UDP_PORT) == null ? nmea_out_rules.DEFAULT_PORT : a.get(ARG_UDP_PORT));
        final boolean udp = nmea_out_rules.flag(a.get(ARG_UDP_ON)) && port > 0 && !h.isEmpty();
        return new config(udp, h, port, nmea_out_rules.flag(a.get(ARG_BT_ON)), nmea_out_rules.mask(a.get(nmea_out_rules.ARG_SENTENCES)));
    }

    /** This device only: a loopback name or address. */
    public static boolean loopback(String host) {
        final String h = host == null ? "" : host.trim().toLowerCase(Locale.ROOT);
        return h.equals("localhost") || h.startsWith("127.") || h.equals("::1") || h.equals("[::1]");
    }

    /** A broadcast to the local network: 255.255.255.255 or an IPv4 address ending in .255. */
    public static boolean broadcast(String host) {
        final String h = host == null ? "" : host.trim();
        if (!h.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))
            return false;
        return h.endsWith(".255");
    }

    /** For the trace: switches, port and where (this device / network / broadcast), never the host. */
    public static String for_log(config c) {
        final String where = loopback(c.host) ? "this device" : broadcast(c.host) ? "network broadcast" : "a host on the network";
        return "output: udp " + (c.udp ? "on, " + where + ", port " + c.port : "off") + "; bluetooth " + (c.bt ? "on" : "off")
                + "; sentences " + nmea_out_rules.mask_text(c.mask);
    }

    /**
     * The whole lines of one read (each "...\r\n") as datagrams of at most max bytes, cut only
     * between lines. A line longer than max (cannot happen: lines are at most LINE_MAX) is sent alone.
     */
    public static List<byte[]> datagrams(byte[] b, int n, int max) {
        final List<byte[]> out = new ArrayList<>();
        int start = 0, last_end = 0;
        for (int i = 0; i < n; i++) {
            if (b[i] != '\n')
                continue;
            final int end = i + 1;
            if (end - start > max && last_end > start) {
                out.add(slice(b, start, last_end));
                start = last_end;
            }
            last_end = end;
        }
        if (last_end > start)
            out.add(slice(b, start, last_end));
        return out;
    }

    static byte[] slice(byte[] b, int from, int to) {
        final byte[] r = new byte[to - from];
        System.arraycopy(b, from, r, 0, r.length);
        return r;
    }
}
