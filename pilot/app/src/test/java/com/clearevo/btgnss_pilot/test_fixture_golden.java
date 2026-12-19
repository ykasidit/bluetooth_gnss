// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
package com.clearevo.btgnss_pilot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.clearevo.libbluetooth_gnss_service.NativeParser;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;

/**
 * pilot/web/test/fixtures/states.ndjson: 10 s of demo_10hz through the real parser (JNI, see test_view_logic for
 * the JVM setup) and view_logic, one state a line. browser_check.mjs replays it, so the page is checked on what
 * the Java side really sends. Regenerate only on purpose, then read the diff:
 *   GOLDEN_WRITE=1 android/gradlew -p pilot testDebugUnitTest --tests '*test_fixture_golden*'
 * (or -Dpilot.golden.write=1).
 */
public class test_fixture_golden {
    static final int STATES = 100;

    static List<String> produce() {
        NativeParser.reset();
        view_logic.memo m = new view_logic.memo();
        List<String> out = new ArrayList<>();
        for (long t = 0; t < STATES * 100L; t += 100) {
            byte[] b = demo_10hz.epoch(t);
            String s = view_logic.state(NativeParser.feed_bytes(b, b.length, 0), t, m);
            assertNotNull("t=" + t, s);
            out.add(s);
        }
        return out;
    }

    static File fixture() {
        return new File(nmea_t.pilot_dir(), "web/test/fixtures/states.ndjson");
    }

    @Test
    public void the_committed_fixture_is_what_the_code_produces() throws Exception {
        List<String> now = produce();
        File f = fixture();
        if (System.getenv("GOLDEN_WRITE") != null || System.getProperty("pilot.golden.write") != null) {
            Files.write(f.toPath(), (String.join("\n", now) + "\n").getBytes(StandardCharsets.UTF_8));
            System.out.println("wrote " + f + " (" + now.size() + " states): read the diff before committing");
        }
        assertTrue(f + " is missing: run once with GOLDEN_WRITE=1", f.isFile());
        String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        assertTrue("ends with one newline", text.endsWith("\n") && !text.endsWith("\n\n"));
        String[] lines = text.substring(0, text.length() - 1).split("\n", -1);
        assertEquals("lines", now.size(), lines.length);
        for (int i = 0; i < lines.length; i++)
            assertEquals("state " + (i + 1) + " differs: GOLDEN_WRITE=1 only if the change is meant", now.get(i), lines[i]);
    }

    @Test
    public void the_fixture_is_what_the_browser_check_needs() throws Exception {
        List<String> now = produce();
        assertEquals(STATES, now.size());
        boolean l5 = false, hollow = false;
        for (int i = 0; i < STATES; i++) {
            JSONObject o = new JSONObject(now.get(i));
            assertEquals(i + 1, o.getInt("seq"));
            assertEquals(i * 100L, o.getLong("t"));
            assertTrue(o.getBoolean("demo"));
            if (i == 0)
                continue;
            assertEquals("24 satellites from the second state on", 24, o.getJSONArray("sats").length());
            for (int k = 0; k < 24; k++) {
                JSONObject s = o.getJSONArray("sats").getJSONObject(k);
                l5 |= s.getJSONArray("sigs").length() == 2;
                hollow |= !s.getBoolean("used");
            }
        }
        assertTrue("a two-signal satellite (two bars)", l5);
        assertTrue("a satellite that is not used (a hollow bar)", hollow);
    }

    @Test
    public void two_runs_give_the_same_bytes() {
        assertEquals(produce(), produce());
    }
}
