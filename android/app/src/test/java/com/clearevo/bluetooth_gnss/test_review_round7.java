package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.json.JSONObject;
import org.junit.Test;

import java.util.HashMap;

// Review round 7 (2026-12): each test failed before its fix.
public class test_review_round7 {

    static HashMap<String, Object> saved(String host) {
        HashMap<String, Object> a = new HashMap<>();
        a.put("ntrip_host", host);
        a.put("ntrip_user", "u");
        a.put("ntrip_pass", "p");
        return a;
    }

    // #1: the host that wins (extra is applied last) decides, not the first one seen
    @Test
    public void host_in_extra_cannot_bypass_the_credential_guard() throws Exception {
        HashMap<String, Object> a = saved("caster.example");
        Util.apply_connect_overrides(a, new JSONObject("{ntrip_host:\"caster.example\", extra:{ntrip_host:\"evil.example\", ntrip_port:\"80\"}}"));
        assertEquals("evil.example", a.get("ntrip_host"));
        assertFalse("p".equals(a.get("ntrip_pass")));
        assertFalse("u".equals(a.get("ntrip_user")));
    }

    // #3: the same caster written differently keeps its credentials
    @Test
    public void same_host_other_case_keeps_credentials() throws Exception {
        HashMap<String, Object> a = saved("rtk.example");
        Util.apply_connect_overrides(a, new JSONObject("{ntrip_host:\" RTK.example \"}"));
        assertEquals("p", a.get("ntrip_pass"));
        assertEquals("u", a.get("ntrip_user"));
    }

    // credentials the intent brings for a new caster are used, only the missing one is dropped
    @Test
    public void supplied_credentials_kept() throws Exception {
        HashMap<String, Object> a = saved("a.example");
        Util.apply_connect_overrides(a, new JSONObject("{extra:{ntrip_host:\"b.example\", ntrip_user:\"u2\"}}"));
        assertEquals("u2", a.get("ntrip_user"));
        assertEquals("", a.get("ntrip_pass"));
    }
}
