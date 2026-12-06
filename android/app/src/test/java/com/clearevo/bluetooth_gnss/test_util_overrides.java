package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;

import org.json.JSONObject;
import org.junit.Test;

import java.util.HashMap;

// Review round 1 #2: the README's Tasker JSON must reach the service with the right types.
public class test_util_overrides {
    @Test
    public void readme_config_keeps_types() throws Exception {
        HashMap<String, Object> args = new HashMap<>();
        args.put("bdaddr", "00:11:22:33:44:55");
        args.put("secure", Boolean.TRUE);
        args.put("reconnect", Boolean.FALSE);
        args.put("disable_ntrip", Boolean.FALSE);
        args.put("ntrip_host", "old");
        Util.apply_connect_overrides(args, new JSONObject(
                "{bdaddr:\"AA:BB:CC:DD:EE:FF\", secure:false, reconnect:true, disable_ntrip:\"true\","
                + " extra:{ntrip_host:\"taskerhost\", ntrip_port:\"2000\"}}"));
        assertEquals("AA:BB:CC:DD:EE:FF", args.get("bdaddr"));
        assertEquals(Boolean.FALSE, args.get("secure"));
        assertEquals(Boolean.TRUE, args.get("reconnect"));
        assertEquals(Boolean.TRUE, args.get("disable_ntrip"));
        assertEquals("taskerhost", args.get("ntrip_host"));
        assertEquals("2000", args.get("ntrip_port"));
    }

    // USB / TCP sources (beta) come in the same way and parse from strings
    @Test
    public void source_args_from_tasker() throws Exception {
        HashMap<String, Object> args = new HashMap<>();
        args.put("bdaddr", "00:11:22:33:44:55");
        Util.apply_connect_overrides(args, new JSONObject(
                "{source:\"tcp\", tcp_host:\"192.168.4.1\", tcp_port:10110, usb_baud:115200, usb_vendor_id:\"0x1546\"}"));
        assertEquals("tcp", args.get("source"));
        assertEquals("192.168.4.1", args.get("tcp_host"));
        assertEquals(10110, com.clearevo.libbluetooth_gnss_service.tcp_conn.parse_port(args.get("tcp_port")));
        assertEquals(115200, com.clearevo.libbluetooth_gnss_service.usb_serial_conn.parse_baud(args.get("usb_baud")));
        assertEquals(0x1546, com.clearevo.libbluetooth_gnss_service.usb_serial_conn.parse_usb_id(args.get("usb_vendor_id"), "usb_vendor_id"));
    }
}
