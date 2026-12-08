package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.clearevo.libbluetooth_gnss_service.rx_tap;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

// "Send a file" on the Receiver data page: the picked file is read whole up to rx_tap.SEND_MAX.
public class test_rx_file_pick {

    @Test
    public void reads_up_to_the_cap_and_refuses_more() throws Exception {
        final byte[] max = new byte[rx_tap.SEND_MAX];
        max[7] = 9;
        assertArrayEquals(max, rx_file_pick.read_capped(new ByteArrayInputStream(max), rx_tap.SEND_MAX));
        assertNull(rx_file_pick.read_capped(new ByteArrayInputStream(new byte[rx_tap.SEND_MAX + 1]), rx_tap.SEND_MAX));
        assertEquals(0, rx_file_pick.read_capped(new ByteArrayInputStream(new byte[0]), 10).length);

        final Map<String, Object> ok = rx_file_pick.result("cfg.txt", new ByteArrayInputStream(new byte[]{1, 2}));
        assertEquals("cfg.txt", ok.get("name"));
        assertArrayEquals(new byte[]{1, 2}, (byte[]) ok.get("data"));
        assertEquals("too_big", rx_file_pick.result("x", new ByteArrayInputStream(new byte[rx_tap.SEND_MAX + 1])).get("error"));
        assertEquals("read_failed", rx_file_pick.result("x", null).get("error"));
        final InputStream broken = new InputStream() {
            public int read() throws IOException {
                throw new IOException("gone");
            }
        };
        assertEquals("read_failed", rx_file_pick.result("x", broken).get("error"));
        assertEquals("", rx_file_pick.result(null, new ByteArrayInputStream(new byte[1])).get("name"));
    }
}
