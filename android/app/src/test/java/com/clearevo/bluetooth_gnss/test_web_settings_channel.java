package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * batray_merge phase 4/8: the settings stream reaches the web page with the Flutter screen's callback maps
 * unchanged: get_mountpoint_list's {callback_src, callback_payload, callback_error} (stream rows, or the
 * reason), the same for set_log_uri.
 */
public class test_web_settings_channel {

    static String src(String name) throws Exception {
        File f = new File("src/main/java/com/clearevo/bluetooth_gnss/" + name);
        if (!f.isFile())
            f = new File("app/src/main/java/com/clearevo/bluetooth_gnss/" + name);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void the_mountpoint_list_callback_reaches_the_page_unchanged() throws Exception {
        final ConcurrentHashMap<String, Object> cbmap = new ConcurrentHashMap<>();
        cbmap.put("callback_error", "");
        cbmap.put("callback_src", "get_mountpoint_list");
        cbmap.put("callback_payload", new ArrayList<>(Arrays.asList("STR;MP1;Bangkok;RTCM 3.2;;2;GPS+GLO;SNIP;THA;13.70;100.50;1;0;sNTRIP;none;B;N;0;",
                "STR;\u5317;x;\"q\";\\;")));
        final JSONObject o = new JSONObject(web_logic.event("settings", cbmap));
        assertEquals("event", o.getString("k"));
        assertEquals("settings", o.getString("channel"));
        final JSONObject d = o.getJSONObject("data");
        assertEquals(3, d.length());
        assertEquals("", d.getString("callback_error"));
        assertEquals("get_mountpoint_list", d.getString("callback_src"));
        final JSONArray rows = d.getJSONArray("callback_payload");
        assertEquals(2, rows.length());
        assertEquals("STR;MP1;Bangkok;RTCM 3.2;;2;GPS+GLO;SNIP;THA;13.70;100.50;1;0;sNTRIP;none;B;N;0;", rows.getString(0));
        assertEquals("STR;\u5317;x;\"q\";\\;", rows.getString(1));
        // a failure: empty list and the reason
        cbmap.put("callback_payload", new ArrayList<String>());
        cbmap.put("callback_error", "The caster refused the user name or password");
        final JSONObject e = new JSONObject(web_logic.event("settings", cbmap)).getJSONObject("data");
        assertEquals(0, e.getJSONArray("callback_payload").length());
        assertEquals("The caster refused the user name or password", e.getString("callback_error"));
    }

    @Test
    public void the_handler_passes_the_map_itself_to_whichever_screen_listens() throws Exception {
        final String c = src("app_calls.java");
        final int at = c.indexOf("call.method.equals(\"get_mountpoint_list\")");
        final String gm = c.substring(at, c.indexOf("return_success_val = 0;", at));
        assertTrue(gm.contains("cbmap.put(\"callback_error\", err);") && gm.contains("cbmap.put(\"callback_src\", \"get_mountpoint_list\");")
                && gm.contains("cbmap.put(\"callback_payload\", ret);") && gm.contains("m_handler.obtainMessage(MESSAGE_SETTINGS_MAP, cbmap)"));
        final int h = c.indexOf("inputMessage.what == MESSAGE_SETTINGS_MAP");
        final String hb = c.substring(h, c.indexOf("} catch", h));
        assertTrue(hb, hb.contains("Object params_map = inputMessage.obj;\n                            m_settings_events_sink.success(params_map);"));
        final String w = src("web_activity.java");
        assertTrue(w.contains("app.settings_listen(on ? (ev) -> send_event(\"settings\", ev) : null);"));
        assertTrue(w.contains("send(web_logic.event(channel, data));"));
        final String m = src("MainActivity.java");
        assertTrue("the Flutter screen is unchanged", m.contains("app.settings_listen("));
    }
}
