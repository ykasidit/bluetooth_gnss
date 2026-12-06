package com.clearevo.libbluetooth_gnss_service;

import java.io.Closeable;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.function.Consumer;

// TCP client source (BETA): a receiver or a Wi-Fi bridge that serves NMEA/UBX on host:port.
public final class tcp_conn {

    private tcp_conn() {
    }

    public static final int CONNECT_TIMEOUT_MS = 10_000;
    // receivers send at least once a second: this long without a byte = the link is gone
    public static final int READ_TIMEOUT_MS = 15_000;
    static final int HOST_MAX_LEN = 253;

    // the socket goes to on_opening before connect(), so close() can end a connect in progress
    public static stream_conn.pair open(String host, int port, int connect_ms, int read_ms, Consumer<Closeable> on_opening) throws Exception {
        final Socket s = new Socket();
        on_opening.accept(s);
        try {
            s.connect(new InetSocketAddress(host, port), connect_ms);
            s.setSoTimeout(read_ms);
            s.setTcpNoDelay(true);
            return new stream_conn.pair(s.getInputStream(), s.getOutputStream(), s);
        } catch (Exception e) {
            stream_conn.close_quietly(s);
            throw e;
        }
    }

    // ---- pure arg checks, unit tested in test_tcp_conn ----

    // host name or IP literal: no scheme, path, spaces or port
    public static String parse_host(Object v) {
        if (!(v instanceof String))
            throw new IllegalArgumentException("tcp_host missing");
        final String h = ((String) v).trim();
        if (h.isEmpty() || h.length() > HOST_MAX_LEN)
            throw new IllegalArgumentException("tcp_host empty or too long");
        for (int i = 0; i < h.length(); i++) {
            char c = h.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '-' || c == '_' || c == ':';
            if (!ok)
                throw new IllegalArgumentException("tcp_host has an invalid character");
        }
        // two or more colons: an IPv6 literal; one: "host:port" typed into the host field
        if (h.indexOf(':') >= 0 && h.indexOf(':') == h.lastIndexOf(':'))
            throw new IllegalArgumentException("tcp_host must not carry a port");
        if (h.startsWith(".") || h.startsWith("-") || h.endsWith("-"))
            throw new IllegalArgumentException("tcp_host is not a host name");
        return h;
    }

    // 1..65535 from a Number (Dart, Gson Double) or a String (Tasker)
    public static int parse_port(Object v) {
        final long p = whole_number(v, "tcp_port");
        if (p < 1 || p > 65535)
            throw new IllegalArgumentException("tcp_port out of range: " + p);
        return (int) p;
    }

    static long whole_number(Object v, String key) {
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d) || d != Math.rint(d))
                throw new IllegalArgumentException(key + " is not a whole number");
            return (long) d;
        }
        if (v instanceof String) {
            String s = ((String) v).trim();
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException e) {
                // Gson writes ints it read back as "9600.0"
                try {
                    double d = Double.parseDouble(s);
                    if (!Double.isNaN(d) && !Double.isInfinite(d) && d == Math.rint(d))
                        return (long) d;
                } catch (NumberFormatException e2) {
                    // fall through
                }
            }
        }
        throw new IllegalArgumentException(key + " missing or not a number");
    }
}
