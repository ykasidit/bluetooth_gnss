package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.clearevo.libbluetooth_gnss_service.json_value;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * batray_merge phase 4/8, the web bridge (docs/web_bridge.md): the page's calls reach app_calls, the
 * same handler the Flutter screen's MethodChannel uses, with the types Flutter's codec gives.
 */
public class test_web_bridge {

    // ---- JSON in: the codec's types

    @Test
    public void numbers_come_in_as_the_codec_gives_them() {
        assertEquals(Integer.valueOf(0), json_value.parse("0"));
        assertEquals(Integer.valueOf(-5), json_value.parse("-5"));
        assertEquals(Integer.valueOf(Integer.MAX_VALUE), json_value.parse("2147483647"));
        assertEquals(Integer.valueOf(Integer.MIN_VALUE), json_value.parse("-2147483648"));
        assertEquals("one past 32 bits is a Long", Long.valueOf(2147483648L), json_value.parse("2147483648"));
        assertEquals(Long.valueOf(-2147483649L), json_value.parse("-2147483649"));
        assertEquals(Long.valueOf(Long.MAX_VALUE), json_value.parse("9223372036854775807"));
        assertEquals(Long.valueOf(Long.MIN_VALUE), json_value.parse("-9223372036854775808"));
        assertEquals(Double.valueOf(2.5), json_value.parse("2.5"));
        assertEquals("a fraction is a double even when whole", Double.valueOf(3.0), json_value.parse("3.0"));
        assertEquals(Double.valueOf(1e-7), json_value.parse("1e-7"));
        assertEquals(Double.valueOf(-1.5e300), json_value.parse("-1.5E+300"));
        assertEquals(Double.valueOf(-0.0), json_value.parse("-0.0"));
    }

    @Test
    public void containers_strings_and_bytes_come_in_as_the_codec_gives_them() {
        final Object o = json_value.parse(" {\"a\": [1, \"x\", null, true, {\"b\": false}], \"s\": \"\\u00e9\\n\\\"\\\\\\/\\ud83d\\ude00\", \"n\": null} ");
        assertTrue(o instanceof HashMap);
        final HashMap<?, ?> m = (HashMap<?, ?>) o;
        assertTrue(m.get("a") instanceof ArrayList);
        final List<?> a = (List<?>) m.get("a");
        assertEquals(Integer.valueOf(1), a.get(0));
        assertEquals("x", a.get(1));
        assertNull(a.get(2));
        assertEquals(Boolean.TRUE, a.get(3));
        assertEquals(Boolean.FALSE, ((Map<?, ?>) a.get(4)).get("b"));
        assertEquals("\u00e9\n\"\\/\ud83d\ude00", m.get("s"));
        assertTrue("a null value is a key with null", m.containsKey("n") && m.get("n") == null);
        assertArrayEquals(new byte[] {(byte) 0xb5, 0x62, 0x06, 0x01}, (byte[]) json_value.parse("{\"$b64\":\"tWIGAQ==\"}"));
        assertTrue("two keys: a plain map", json_value.parse("{\"$b64\":\"tWIGAQ==\",\"x\":1}") instanceof HashMap);
        assertTrue("a non-text $b64: a plain map", json_value.parse("{\"$b64\":1}") instanceof HashMap);
    }

    @Test
    public void bad_json_is_refused_never_guessed() {
        for (String bad : new String[] {"", " ", "NaN", "-NaN", "Infinity", "[NaN]", "1e999", "-1e999", "9223372036854775808",
                "-9223372036854775809", "123456789012345678901234567890", "01", "1.", ".5", "+1", "-", "1e", "0x10",
                "{", "[1,]", "{\"a\":1,}", "{a:1}", "{'a':1}", "[1 2]", "\"abc", "\"a\u0001\"", "\"\\x\"", "\"\\u12\"",
                "tru", "nul", "[1]x", "{} {}", "// c\n1", "{\"$b64\":\"not base64!\"}", "\"\\u00zz\""}) {
            try {
                final Object v = json_value.parse(bad);
                fail("taken: " + bad + " -> " + v);
            } catch (IllegalArgumentException expected) {
            }
        }
        // nesting is bounded (a page cannot blow the stack)
        final StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 10000; i++)
            deep.append('[');
        try {
            json_value.parse(deep.toString());
            fail("10000 levels taken");
        } catch (IllegalArgumentException expected) {
        }
        final StringBuilder ok = new StringBuilder();
        for (int i = 0; i < json_value.DEPTH_MAX; i++)
            ok.append('[');
        for (int i = 0; i < json_value.DEPTH_MAX; i++)
            ok.append(']');
        json_value.parse(ok.toString());
    }

    // ---- JSON out: answers and events

    @Test
    public void answers_go_out_as_json_the_page_reads_back() throws Exception {
        final LinkedHashMap<String, Object> m = new LinkedHashMap<>();
        m.put("i", 7);
        m.put("l", 1765000000000L);
        m.put("d", 2.5);
        m.put("f", 1.5f);
        m.put("nan", Double.NaN);
        m.put("inf", Double.NEGATIVE_INFINITY);
        m.put("s", "a\"b\\c\n\u2028\ud83d\ude00");
        m.put("lone", "x\ud800y");
        m.put("b", true);
        m.put("n", null);
        m.put("bytes", new byte[] {1, 2, 3});
        m.put("ints", new int[] {1, 2});
        m.put("doubles", new double[] {0.5});
        m.put("objs", new Object[] {"a", 1});
        m.put("list", Arrays.asList("x", null));
        m.put("set", new TreeSet<>(Arrays.asList("p", "q")));
        final HashMap<Integer, String> intkeys = new HashMap<>();
        intkeys.put(3, "three");
        m.put("intkeys", intkeys);
        m.put("ch", 'c');
        m.put("conc", new java.util.concurrent.ConcurrentHashMap<>(java.util.Collections.singletonMap("k", "v")));
        final String json = web_logic.answer_ok(12, m);
        final JSONObject o = new JSONObject(json); // the reference parser, as the page's JSON.parse
        assertEquals("answer", o.getString("k"));
        assertEquals(12, o.getInt("id"));
        assertTrue(o.getBoolean("ok"));
        final JSONObject v = o.getJSONObject("value");
        assertEquals(7, v.getInt("i"));
        assertEquals(1765000000000L, v.getLong("l"));
        assertEquals(2.5, v.getDouble("d"), 0);
        assertEquals(1.5, v.getDouble("f"), 0);
        assertEquals("NaN", v.getJSONObject("nan").getString("$num"));
        assertEquals("-Infinity", v.getJSONObject("inf").getString("$num"));
        assertEquals("a\"b\\c\n\u2028\ud83d\ude00", v.getString("s"));
        assertTrue("a lone surrogate is escaped: " + json, json.contains("x\\ud800y"));
        assertTrue(json, json.contains("\\u2028"));
        assertTrue(v.isNull("n"));
        assertEquals("AQID", v.getJSONObject("bytes").getString("$b64"));
        assertEquals(2, v.getJSONArray("ints").getInt(1));
        assertEquals(0.5, v.getJSONArray("doubles").getDouble(0), 0);
        assertEquals("a", v.getJSONArray("objs").getString(0));
        assertTrue(v.getJSONArray("list").isNull(1));
        assertEquals("q", v.getJSONArray("set").getString(1));
        assertEquals("three", v.getJSONObject("intkeys").getString("3"));
        assertEquals("c", v.getString("ch"));
        assertEquals("v", v.getJSONObject("conc").getString("k"));
        // and our own parser reads back what we wrote (bytes stay bytes)
        final Map<?, ?> back = (Map<?, ?>) ((Map<?, ?>) json_value.parse(json)).get("value");
        assertArrayEquals(new byte[] {1, 2, 3}, (byte[]) back.get("bytes"));
        assertEquals(Long.valueOf(1765000000000L), back.get("l"));
    }

    @Test
    public void a_value_with_no_json_form_is_an_error_answer() throws Exception {
        final HashMap<String, Object> m = new HashMap<>();
        m.put("x", new Object());
        final JSONObject o = new JSONObject(web_logic.answer_ok(3, m));
        assertFalse(o.getBoolean("ok"));
        assertEquals("encode_failed", o.getString("code"));
        // a map that holds itself is bounded, not a stack overflow
        final HashMap<String, Object> self = new HashMap<>();
        self.put("me", self);
        assertEquals("encode_failed", new JSONObject(web_logic.answer_ok(4, self)).getString("code"));
        final JSONObject e = new JSONObject(web_logic.answer_error(5, web_logic.NOT_IMPLEMENTED, null));
        assertEquals(5, e.getInt("id"));
        assertFalse(e.getBoolean("ok"));
        assertEquals("not_implemented", e.getString("code"));
        assertEquals("", e.getString("message"));
        assertEquals("q\"", new JSONObject(web_logic.answer_error(5, "c", "q\"")).getString("message"));
        assertEquals("null answer", JSONObject.NULL, new JSONObject(web_logic.answer_ok(6, null)).get("value"));
    }

    @Test
    public void events_carry_their_channel() throws Exception {
        final HashMap<String, Object> ev = new HashMap<>();
        ev.put("lat", 1.5);
        final JSONObject o = new JSONObject(web_logic.event("engine", ev));
        assertEquals("event", o.getString("k"));
        assertEquals("engine", o.getString("channel"));
        assertEquals(1.5, o.getJSONObject("data").getDouble("lat"), 0);
        try {
            web_logic.event("engine", new Object());
            fail("an event with no JSON form was sent");
        } catch (IllegalArgumentException expected) {
        }
    }

    // ---- the routing (pure part)

    @Test
    public void a_call_message_is_read_or_refused_with_a_reason() {
        web_logic.call_msg c = web_logic.call_of("{\"k\":\"call\",\"id\":4,\"method\":\"connect\",\"args\":{\"bdaddr\":\"00:11\",\"secure\":true,\"n\":3}}");
        assertEquals("", c.error);
        assertEquals(4, c.id);
        assertEquals("connect", c.method);
        assertTrue("connect's handler takes a HashMap", c.args instanceof HashMap);
        final app_call call = new app_call(c.method, c.args);
        final HashMap<String, Object> args = call.arguments();
        assertEquals(Integer.valueOf(3), args.get("n"));
        assertEquals(Boolean.TRUE, call.argument("secure"));
        final String s = call.argument("bdaddr");
        assertEquals("00:11", s);
        assertNull(call.argument("absent"));
        c = web_logic.call_of("{\"k\":\"call\",\"id\":5,\"method\":\"is_bt_connected\"}");
        assertEquals("", c.error);
        assertNull("no args = null, as a Flutter call without arguments", c.args);
        assertNull(new app_call(c.method, c.args).argument("x"));
        try {
            new app_call("m", new ArrayList<>()).argument("x");
            fail("argument() on a list: Flutter throws ClassCastException");
        } catch (ClassCastException expected) {
        }

        assertEquals("bad_json", web_logic.call_of("{nope").error);
        assertEquals("bad_json", web_logic.call_of("[1]").error);
        assertEquals("bad_json", web_logic.call_of("{\"id\":1,\"method\":\"x\",\"args\":NaN}").error);
        assertEquals("bad_id", web_logic.call_of("{\"method\":\"x\"}").error);
        assertEquals("bad_id", web_logic.call_of("{\"id\":\"1\",\"method\":\"x\"}").error);
        assertEquals("bad_id", web_logic.call_of("{\"id\":1.5,\"method\":\"x\"}").error);
        assertEquals("bad_id", web_logic.call_of("{\"id\":4294967296,\"method\":\"x\"}").error);
        c = web_logic.call_of("{\"id\":9,\"method\":\"a b\"}");
        assertEquals("bad_method", c.error);
        assertEquals("a bad method still names its call, so it is answered", 9, c.id);
        assertEquals("bad_method", web_logic.call_of("{\"id\":9}").error);
        assertEquals("bad_method", web_logic.call_of("{\"id\":9,\"method\":\"\"}").error);
        assertEquals("bad_method", web_logic.call_of("{\"id\":9,\"method\":7}").error);
        final StringBuilder big = new StringBuilder("{\"id\":1,\"method\":\"x\",\"args\":\"");
        while (big.length() <= web_logic.CALL_MAX_CHARS)
            big.append("aaaaaaaaaaaaaaaa");
        assertEquals("too_big", web_logic.call_of(big.append("\"}").toString()).error);
    }

    @Test
    public void only_known_commands_and_channels_are_taken() {
        assertEquals("call", web_logic.command_of("call"));
        assertEquals("listen", web_logic.command_of("listen"));
        assertEquals("", web_logic.command_of("eval"));
        assertEquals("", web_logic.command_of(null));
        assertEquals("engine", web_logic.channel_of("engine"));
        assertEquals("settings", web_logic.channel_of("settings"));
        assertEquals("compass", web_logic.channel_of("compass"));
        assertEquals("", web_logic.channel_of("Engine"));
        assertEquals("", web_logic.channel_of(1));
        assertEquals("", web_logic.channel_of(null));
    }

    @Test
    public void engine_events_go_out_at_most_20_a_second() {
        assertTrue("the first at once", web_logic.event_due(5, 0));
        assertFalse(web_logic.event_due(1_000_000L + 49_999_999L, 1_000_000L));
        assertTrue(web_logic.event_due(1_000_000L + 50_000_000L, 1_000_000L));
        long sent = 0;
        int n = 0;
        for (long t = 1; t <= 1_000_000_000L; t += 1_000_000L) { // an event every ms for a second
            if (web_logic.event_due(t, sent)) {
                sent = t;
                n++;
            }
        }
        assertEquals(20, n);
    }

    // ---- the handler: every method the Flutter screen had is still answered

    static String src(String name) throws Exception {
        return test_review_r14c_surface.src(name);
    }

    static TreeSet<String> methods(String s) {
        final TreeSet<String> out = new TreeSet<>();
        final Matcher m = Pattern.compile("call\\.method\\.equals\\(\"([a-zA-Z0-9_]+)\"\\)").matcher(s);
        while (m.find())
            out.add(m.group(1));
        return out;
    }

    @Test
    public void every_method_mainactivity_answered_is_answered_by_app_calls() throws Exception {
        // the list from master's MainActivity.java before the move (phase 0's golden is exactly that list)
        File g = new File("src/test/resources/bm_golden/method_channel.txt");
        if (!g.isFile())
            g = new File("app/src/test/resources/bm_golden/method_channel.txt");
        final TreeSet<String> before = new TreeSet<>(Files.readAllLines(g.toPath(), StandardCharsets.UTF_8));
        before.remove("");
        // master's 74 methods; phase 8 dropped open_web_ui (it opened the web screen beside Flutter's)
        assertEquals("premise: master's 74 methods less open_web_ui", 73, before.size());
        assertFalse(before.contains("open_web_ui"));
        final String calls = src("app_calls.java");
        final int from = calls.indexOf("public void handle(final app_call call");
        final int to = calls.indexOf("// the end of handle()", from);
        assertTrue("the handler", from > 0 && to > from);
        assertEquals("app_calls.handle answers exactly those", before, methods(calls.substring(from, to)));
        // phase 8: no Flutter channel; MainActivity (the WebView host) answers none itself either, it hands every call on
        assertTrue("MainActivity answers none itself: it hands every call to app_calls",
                methods(src("MainActivity.java")).isEmpty() && src("MainActivity.java").contains("app.handle_web(new app_call(c.method, c.args), r);"));
        // the web screen's own methods are its settings and the shell services (test_shell_calls), then the rest falls through to handle()
        final String web = calls.substring(calls.indexOf("public void handle_web("));
        final String body = web.substring(0, web.indexOf("\n    }\n"));
        assertTrue(body, body.contains("case web_logic.PREFS_ALL:") && body.contains("case web_logic.PREFS_SET:")
                && body.contains("                else\n                    handle(call, result);"));
        for (String m : shell_calls.METHODS) // close_map_file: the web screen's goes to its own file (map_file)
            assertFalse("a shell method is not Flutter's: " + m, before.contains(m) && !m.equals(shell_calls.CLOSE_MAP_FILE));
        assertFalse("prefs methods are not Flutter's", before.contains(web_logic.PREFS_ALL) || before.contains(web_logic.PREFS_SET));
    }

    @Test
    public void the_web_screen_routes_calls_and_listens_through_app_calls() throws Exception {
        final String w = src("MainActivity.java"); // the WebView host (MainActivity until phase 8)
        assertTrue(w.contains("case \"call\" -> on_call(raw == null ? \"\" : raw);"));
        assertTrue(w.contains("app.handle_web(new app_call(c.method, c.args), r);"));
        assertTrue("answers come back on the main thread", w.contains("runOnUiThread(() -> {\n                    if (same(page, web))"));
        for (String hook : new String[] {"app.create();", "app.on_start();", "app.on_stop();", "app.on_pause();", "app.on_resume();",
                "app.on_destroy();", "app.onActivityResult(requestCode, resultCode, data);",
                "app.onRequestPermissionsResult(requestCode, permissions, grantResults);"})
            assertTrue("MainActivity hands on " + hook, w.contains(hook));
        for (String hook : new String[] {"app.handleExternalIntent(getIntent());",
                "app.handleExternalIntent(intent);", "app.engine_listen(", "app.settings_listen(", "app.compass_listen("})
            assertTrue("MainActivity hands on " + hook, w.contains(hook));
        // privacy: a call is logged by its method name or a reason, never its arguments
        for (String l : w.split("\n"))
            if (l.contains("Log.") && !l.trim().startsWith("//"))
                assertFalse("MainActivity logs a call's arguments: " + l.trim(), l.contains("c.args") || l.contains("raw"));
        // a host leaving takes only its own callback from the service
        final String c = src("app_calls.java");
        assertTrue(c.contains("m_service.drop_callback(this);"));
        assertFalse("never clears another host's callback", c.contains("set_callback(null)"));
    }
}
