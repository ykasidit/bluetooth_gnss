package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** WP19: a picked settings file is read with a cap; a device manager's values reach Dart plain. */
public class test_settings_io {

    static InputStream bytes(int n) {
        return new ByteArrayInputStream(new byte[n]);
    }

    // a stream that hands out one byte per read: the cap holds whatever the chunking
    static InputStream trickle(int n) {
        return new InputStream() {
            int left = n;

            @Override
            public int read() {
                return left-- > 0 ? 'a' : -1;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                if (left <= 0)
                    return -1;
                b[off] = 'a';
                left--;
                return 1;
            }
        };
    }

    @Test
    public void read_capped_takes_up_to_the_cap_and_refuses_more() throws Exception {
        assertEquals(0, settings_io.read_capped(bytes(0), 10).length);
        assertEquals(10, settings_io.read_capped(bytes(10), 10).length);
        assertNull(settings_io.read_capped(bytes(11), 10));
        assertNull(settings_io.read_capped(bytes(3 * 1024 * 1024), 1024 * 1024));
        assertEquals(1024 * 1024, settings_io.read_capped(bytes(1024 * 1024), 1024 * 1024).length);
        assertEquals(10, settings_io.read_capped(trickle(10), 10).length);
        assertNull(settings_io.read_capped(trickle(11), 10));
        assertArrayEquals("abc".getBytes(), settings_io.read_capped(new ByteArrayInputStream("abc".getBytes()), 3));
    }

    @Test
    public void plain_passes_bool_int_string_and_marks_other_types() {
        final Map<String, Object> m = new HashMap<>();
        m.put("reconnect", true);
        m.put("reconnect_interval_secs", 15);
        m.put("ntrip_host", "fleet.example");
        m.put("odd_long", 5L);
        m.put("odd_array", new String[] {"a"});
        m.put("odd_null", null);
        final HashMap<String, Object> p = settings_io.plain(m);
        assertEquals(true, p.get("reconnect"));
        assertEquals(15, p.get("reconnect_interval_secs"));
        assertEquals("fleet.example", p.get("ntrip_host"));
        // anything else becomes a list, which every setting refuses (lib/settings_file.dart)
        assertEquals(Collections.singletonList("Long"), p.get("odd_long"));
        assertTrue(p.get("odd_array") instanceof List);
        assertEquals(Collections.singletonList("null"), p.get("odd_null"));
        assertEquals(6, p.size());
        assertEquals(0, settings_io.plain(null).size());
    }
}
