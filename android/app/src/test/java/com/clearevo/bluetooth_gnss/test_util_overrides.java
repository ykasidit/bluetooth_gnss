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
}
