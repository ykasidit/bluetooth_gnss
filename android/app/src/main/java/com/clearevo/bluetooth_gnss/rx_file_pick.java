package com.clearevo.bluetooth_gnss;

import com.clearevo.libbluetooth_gnss_service.rx_tap;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/*
 * "Send a file" on the Receiver data page: the file the person picked, read whole up to
 * rx_tap.SEND_MAX. Its name and contents go to the page only, never to the trace (a name or a
 * command can carry a place).
 */
public final class rx_file_pick {

    /** All of in, or null when it holds more than max bytes. */
    public static byte[] read_capped(InputStream in, int max) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) {
            if (out.size() + n > max)
                return null;
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    /** The answer to the page: {name, data}, or {error: too_big | read_failed}; null = cancelled. */
    public static Map<String, Object> result(String name, InputStream in) {
        final Map<String, Object> r = new HashMap<>();
        if (in == null) {
            r.put("error", "read_failed");
            return r;
        }
        try (InputStream s = in) {
            final byte[] data = read_capped(s, rx_tap.SEND_MAX);
            if (data == null) {
                r.put("error", "too_big");
                return r;
            }
            r.put("name", name == null ? "" : name);
            r.put("data", data);
        } catch (Exception e) {
            r.put("error", "read_failed");
        }
        return r;
    }
}
