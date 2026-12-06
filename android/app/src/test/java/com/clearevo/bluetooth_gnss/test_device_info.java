package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Map;

// Dec 2026 UX: the skin properties for the mock-location guide, and errors shown on screen.
public class test_device_info {
    @Test
    public void getprop_keeps_only_the_keys_asked() {
        String out = "[ro.build.version.oneui]: [70000]\n"
                + "[ro.serialno]: [R58N123456]\n"
                + "[ro.mi.os.version.name]: [OS2.0]\r\n"
                + "[ro.miui.ui.version.name]: []\n"
                + "garbage line\n"
                + "[ro.build.version.emui]: [EmotionUI_14.2.0\n"
                + "[]: [x]\n";
        Map<String, String> m = Util.parse_getprop(out, Util.SKIN_PROPS);
        assertEquals("70000", m.get("ro.build.version.oneui"));
        assertEquals("OS2.0", m.get("ro.mi.os.version.name"));
        assertEquals("no serial number or other key leaves the phone", 2, m.size());
    }

    @Test
    public void getprop_junk() {
        assertTrue(Util.parse_getprop(null, Util.SKIN_PROPS).isEmpty());
        assertTrue(Util.parse_getprop("", Util.SKIN_PROPS).isEmpty());
        assertTrue(Util.parse_getprop("[", Util.SKIN_PROPS).isEmpty());
        assertTrue(Util.parse_getprop("]: [", Util.SKIN_PROPS).isEmpty());
        assertTrue(Util.parse_getprop("[ro.build.version.oneui]: [1]", new String[0]).isEmpty());
    }

    @Test
    public void short_error_one_line() {
        assertEquals("", Util.short_error(null));
        assertEquals("NullPointerException", Util.short_error(new NullPointerException()));
        assertEquals("connection refused", Util.short_error(new Exception(" connection refused\nat foo.bar(Baz.java:1)")));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 300; i++)
            b.append('x');
        assertEquals(160, Util.short_error(new Exception(b.toString())).length());
        assertEquals("IOException", Util.short_error(new java.io.IOException("  ")));
    }
}
