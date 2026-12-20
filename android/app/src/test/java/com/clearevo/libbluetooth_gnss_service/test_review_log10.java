package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

// Review round "log 10" of the trace-log work (commit 1c46d6f), Java side. What round L9
// changed was read and run first (gga_only_reset's FIX_KEEP_NS and restarted clock,
// app_trace's "steady again" by the last byte, a written stop's end): no finding there, see
// the l10_checked_* tests. The findings are in code the nine rounds did not reach:
// l10_j1, l10_j2 and l10_j3 FAIL on 1c46d6f at their last assertion. Production code is
// not changed.
public class test_review_log10 {

    File trace;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l10", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void close_trace() throws Exception {
        Thread.sleep(50);
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
    }

    String text() throws Exception {
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    static int count(String hay, String needle) {
        int n = 0;
        for (int i = hay.indexOf(needle); i >= 0; i = hay.indexOf(needle, i + needle.length()))
            n++;
        return n;
    }

    static final long S = 1_000_000_000L;

    // L10-J1  bluetooth_gnss_service.java:670-675 (fail_key: "numbers masked" is
    // replaceAll("\\d+", "#")) with :644-652 (ntrip_fail -> Log.repeat by that key) and
    // ntrip_conn_mgr.java:109-113 (port 443: an SSLSocket; its handshake runs at the first
    // write, line 140).
    // Round L3 made two failures "the same" when only their numbers differ. A hexadecimal
    // number is not only digits: Android's TLS stack (Conscrypt) puts the native SSL
    // object's address into its messages - "SSL handshake aborted: ssl=0x7e2c1a5f08: I/O
    // error during system call, Connection reset by peer", "... Failure in SSL library,
    // usually a protocol error", "Read error: ssl=0x...". With the digits masked the letters
    // a-f stay ("ssl=#x#e#c#a#f#"), so every try has a key of its own: the count never
    // passes 1, each try writes its failure in full (the text and six frames), and past
    // REPEAT_KEYS_MAX keys Log.repeat forgets every other count too.
    // Scenario: RTK with NTRIP over TLS (port 443; casters behind a TLS front are common).
    // The caster's front resets the handshake (down for maintenance, a mobile network that
    // cuts TLS, port 443 typed for a caster that speaks plain NTRIP there). The receiver
    // keeps sending GGA, so the service retries every 10 s for the whole working day: 8 h =
    // 2880 tries, each written in full instead of one line and counts at 10, 100, 1000.
    // Rule: "a repeating failure is one line per change plus a count"; L3 "what makes two
    // failures the same has its numbers masked".
    // Not run on a phone: the message format is Conscrypt's (the OpenJDK of this test says
    // "Remote host terminated the handshake", without an address), so the exceptions are
    // built here with Android's text and go through the real fail_key, ntrip_fail and
    // Log.repeat exactly as the connect thread's catch calls them (:733-734). An allocator
    // that hands the same address to the next try makes that try count; addresses differ
    // between tries in general.
    @Test
    public void l10_j1_a_tls_failure_with_a_native_address_in_its_text_is_counted_not_written_in_full_every_try() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        // premise: decimal numbers are masked (L3): two tries that differ in a port are one failure
        assertEquals("premise: numbers are masked",
                bluetooth_gnss_service.fail_key(new java.net.ConnectException("failed to connect to /10.1.2.3 (port 2101) from /10.1.2.4 (port 40112) after 10000ms")),
                bluetooth_gnss_service.fail_key(new java.net.ConnectException("failed to connect to /10.1.2.3 (port 2101) from /10.1.2.4 (port 51877) after 10000ms")));
        final Random rnd = new Random(10);
        final int tries = 2880; // 8 h of one try every 10 s
        final java.util.HashSet<String> keys = new java.util.HashSet<>();
        for (int i = 0; i < tries; i++) {
            final String addr = String.format("0x7%09x", rnd.nextLong() & 0xfffffffffL);
            final Exception e = new javax.net.ssl.SSLHandshakeException(
                    "SSL handshake aborted: ssl=" + addr + ": I/O error during system call, Connection reset by peer");
            final String key = bluetooth_gnss_service.fail_key(e);
            keys.add(key);
            // the NTRIP connect thread's catch, as written
            svc.ntrip_fail(key, "m_ntrip_conn_mgr.connect() exception: " + Log.short_stack(e, 6));
        }
        final String t = text();
        final int full = count(t, "m_ntrip_conn_mgr.connect() exception: ");
        final int again = count(t, "again (");
        System.out.println("L10-J1: " + tries + " tries of one TLS failure -> " + keys.size() + " keys, " + full
                + " written in full, " + again + " counted lines, " + test_review_log6.lines(t) + " trace lines");
        assertFalse("premise: no address reaches the trace as an IPv6 literal or otherwise unmasked position", t.contains("Location["));
        assertTrue("one TLS failure repeated for 8 h is one line and its counts (10, 100, 1000), not " + full
                + " full reports with stacks (" + keys.size() + " different keys, " + test_review_log6.lines(t) + " lines)", full <= 3);
    }

    // L10-J2  bluetooth_gnss_service.java:2058-2072 (fused_mock: when a failed Play services
    // mock is due for its retry it writes "Play services fused mock: retrying", every time)
    // with :2099-2105 (three setMockLocation failures in a row, a failed setMockMode or a
    // throw set m_fused_failed_at again) and :2110-2118 (fused_status: the outcome is written
    // on change only - so the retry line is the one that repeats).
    // Scenario: a tablet whose Play services answer "available" and whose mock mode then
    // fails for good (the code's own retry rule exists for this; CLAUDE.md "Mock Location
    // Providers": a de-Googled tablet with a Play services replacement, whose results "were
    // never checked", is one such device). LocationManager's test providers took the fix, so
    // the session works and runs for days as car navigation. Every 30 s the retry is due,
    // fails the same way (no new status line) and "retrying" is written again: 2880 lines a
    // day, for as long as the session lasts, in a steady state.
    // Rule: "a repeating failure is one line per change plus a count"; "A steady state
    // writes no trace line except the watch loop's heartbeat".
    // The real fused_mock, once per due retry for one day; the 30 s are simulated by moving
    // m_fused_failed_at back. On this JVM the Play services client cannot be built, which is
    // the catch (Throwable) at :2103 - on a phone the failure listener at :2082/:2096 sets
    // the same field; the retry branch that writes the line is the same.
    @Test
    public void l10_j2_a_play_services_mock_that_fails_for_good_is_not_a_retrying_line_every_30_s() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        svc.fused_mock(null); // the session's first fix: the first failure
        assertTrue("premise: the failure is written once: " + text(), text().contains("Play services fused mock: failed"));
        assertTrue("premise: a failure waits for its retry", svc.m_fused_failed_at != 0);
        final int retries = (int) (24 * 3600 * 1000L / bluetooth_gnss_service.FUSED_RETRY_MS);
        for (int i = 0; i < retries; i++) {
            svc.m_fused_failed_at = bluetooth_gnss_service.mono_ms() - bluetooth_gnss_service.FUSED_RETRY_MS - 1; // 30 s later
            svc.fused_mock(null);
            svc.fused_mock(null); // the fixes in between: not due, nothing
        }
        final String t = text();
        final int failed = count(t, "Play services fused mock: failed");
        final int retrying = count(t, "Play services fused mock: retrying");
        System.out.println("L10-J2: one day of a failing Play services mock -> " + failed + " failure lines, " + retrying
                + " retrying lines");
        assertTrue("premise: the failure itself is written on change only (this JVM words it two ways): " + failed, failed <= 2);
        assertTrue("a mock that fails the same way all day is one line and counts, not " + retrying
                + " 'retrying' lines (one every 30 s)", retrying <= 5);
    }

    // L10-J3  MainActivity.java:443-446 (handleExternalIntent, bluetooth.CONNECT: "config"
    // is parsed with new org.json.JSONObject(configStr); the catch writes
    // Log.getStackTraceString(e)) and StartConnectionReceiver.java:62-66 (the same, below
    // Android 12), with Log.java:106-112 (getStackTraceString starts with ex.toString()) and
    // Log.java:175-186 (scrub: positions, addresses, hosts in known messages, URIs - no JSON
    // values).
    // Android's org.json puts the WHOLE input into a syntax error: JSONTokener.syntaxError
    // is "message + this", and its toString() is " at character N of <the input>"; a config
    // that is a JSON string instead of an object gives "Value <the input> of type
    // java.lang.String cannot be converted to JSONObject".
    // Scenario: the README's Tasker task. Its example config carries "ntrip_user",
    // "ntrip_host", "ntrip_mountpoint" and "ntrip_pass"; the person types it "without
    // newlines" into Tasker's Extra field and makes one slip (a missing quote or brace, a
    // typographic quote from the keyboard, a password with a quote in it). The override is
    // skipped, the receiver connects with the saved settings, the corrections do not come -
    // and the trace the person then shares for help holds the caster, the account and the
    // password in clear, in the line that says why.
    // Rule: "it never holds personal information ... no credentials or account names ... no
    // host on the person's network"; "A new log line that could carry such a value is masked
    // at the caller, not left to the scrubber."
    // Not run on a phone: this JVM has the reference org.json (build.gradle: "android.jar
    // has only org.json stubs"), whose messages name only a position. The exception is
    // therefore built with Android's text (AOSP libcore JSONTokener.syntaxError / toString,
    // as read in its source) and written the way both callers write it.
    @Test
    public void l10_j3_a_mistyped_tasker_config_does_not_put_the_ntrip_password_in_the_trace() throws Exception {
        final String main = new String(Files.readAllBytes(
                new File("src/main/java/com/clearevo/bluetooth_gnss/app_calls.java").toPath()), StandardCharsets.UTF_8); // handleExternalIntent (phase 4/8)
        final String scr = new String(Files.readAllBytes(
                new File("src/main/java/com/clearevo/bluetooth_gnss/StartConnectionReceiver.java").toPath()), StandardCharsets.UTF_8);
        // fixed: both sites write Log.config_error_text(e), never the exception's own text
        assertTrue("the activity writes the config's parse failure without its text",
                main.contains("new org.json.JSONObject(configStr)")
                        && main.contains("\"handleExternalIntent config override exception: \" + Log.config_error_text(e)"));
        assertTrue("so does the receiver below Android 12",
                scr.contains("new JSONObject(overriddenOptions)")
                        && scr.contains("\"WARNING: overrideconnectionwithoptions exception: \" + Log.config_error_text(e)"));
        // the README's example on one line, the closing quote of "reconnect" forgotten
        final String config = "{\"bdaddr\": \"00:11:22:33:44:55\", \"secure\": false, \"reconnect: true, \"extra\": {"
                + "\"ntrip_user\": \"taskeruser\", \"ntrip_mountpoint\": \"taskermount\", \"ntrip_host\": \"taskerhost\", "
                + "\"ntrip_port\": \"2000\", \"ntrip_pass\": \"taskerpass\"}}";
        boolean refused = false;
        try {
            new org.json.JSONObject(config);
        } catch (org.json.JSONException e) {
            refused = true;
        }
        assertTrue("premise: this config is not valid JSON", refused);
        // what Android's org.json throws for it (JSONTokener.syntaxError: message + " at character N of " + input)
        final org.json.JSONException android_e = new org.json.JSONException(
                "Expected ':' after reconnect: true,  at character 70 of " + config);
        Log.d("btgnss_main", "handleExternalIntent config override exception: " + Log.config_error_text(android_e));
        final String t = text();
        assertTrue("premise: the line is written: " + t, t.contains("handleExternalIntent config override exception"));
        assertFalse("the receiver's address is not written either", t.contains("00:11:22:33:44:55"));
        final List<String> leaked = new ArrayList<>();
        for (String secret : new String[]{"taskerpass", "taskeruser", "taskerhost", "taskermount"})
            if (t.contains(secret))
                leaked.add(secret);
        System.out.println("L10-J3: " + t.trim().split("\n")[0]);
        assertTrue("the trace of a mistyped Tasker config holds the NTRIP " + leaked
                + " (password, account, caster, mountpoint) in clear", leaked.isEmpty());
    }

    // ---- what round L9 changed, read and run: found right ----

    // gga_only_reset (L9-J1/J1b): kept only while m_link_last_fail is set AND the last link
    // came up under FIX_KEEP_NS ago; the kept state's clock restarts; the person's start
    // (m_link_last_fail null) forgets all. Checked on the real method: the four cases, and
    // that a kept state plus the restarted clock cannot write more than one settled line
    // per pass (the flap key is counted, the steady line needs 30 s on the new link).
    @Test
    public void l10_checked_the_kept_fix_state_ages_out_and_its_clock_restarts() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        // a link that came up a minute ago and dropped; "valid fix, sent" was told
        svc.m_link_last_fail = bluetooth_gnss_service.LINK_DROP_KEY;
        svc.m_link_came_ns = System.nanoTime() - 60 * S;
        svc.m_fix_state = 2;
        svc.m_fix_prev = 1;
        svc.m_fix_state_ns = System.nanoTime() - 50 * S;
        svc.gga_only_reset();
        assertEquals("a retry within 10 min keeps the told state", 2, svc.m_fix_state);
        assertTrue("its clock restarts at the retry", System.nanoTime() - svc.m_fix_state_ns < 5 * S);
        // the same state on the next link: nothing; the other state right away: counted, not written in full twice
        for (int pass = 0; pass < 50; pass++) {
            svc.gga_only_reset();
            svc.note_fix_state(false, false);
            svc.note_fix_state(true, true);
        }
        final String t = text();
        assertTrue("50 passes of a fix that comes back within seconds are one flap line and counts: " + t,
                test_review_log6.lines(t) <= 3);
        // after the night: news again
        svc.m_link_came_ns = System.nanoTime() - bluetooth_gnss_service.FIX_KEEP_NS - S;
        svc.gga_only_reset();
        assertEquals("a link that came up over 10 min ago: the state is news", 0, svc.m_fix_state);
        svc.note_fix_state(true, true);
        assertTrue("and is written", text().contains("position: valid fix, sent to Android"));
        // the person's start
        svc.m_fix_state = 2;
        svc.m_link_came_ns = System.nanoTime();
        svc.m_link_last_fail = null;
        svc.gga_only_reset();
        assertEquals("the person's start forgets the state", 0, svc.m_fix_state);
    }

    // app_trace.watch_step (L9-J2/J3) over a month of receivers that stop in different
    // rhythms: a 10 Hz receiver whose data stop for 8 s with 20 s, 50 s and 70 s of data in
    // between, and one whose stops last 90 s. Checked: "steady again" never inside a stop
    // and never without data newer than the last stop's end + 60 s; every written start has
    // its end; an episode (stops under 60 s apart) costs counts, not lines; stops over 60 s
    // apart or over 60 s long are 2 lines each - a real event each, under the round's bar.
    @Test
    public void l10_checked_the_stall_watch_over_a_month_of_stop_patterns() {
        final long[][] patterns = {{20, 8}, {50, 8}, {70, 8}, {30, 90}}; // seconds of data, seconds of silence
        for (long[] p : patterns) {
            final app_trace.watch w = new app_trace.watch(0);
            final long up = S;
            long last_rx = 0;
            int lines = 0, starts = 0, ends = 0, steady = 0, stops = 0;
            boolean in_stop_written = false;
            final long days = 30, period = p[0] + p[1];
            for (long sec = 2; sec < days * 86400; sec++) {
                final long now = sec * S;
                final boolean data = sec % period < p[0];
                if (data)
                    last_rx = now - S / 10;
                if (sec % period == p[0])
                    stops++;
                for (String l : app_trace.watch_step(w, now, up, last_rx, null, null)) {
                    if (l.startsWith("hb:"))
                        continue;
                    lines++;
                    if (l.contains("no data from the receiver for")) {
                        assertFalse("a start inside a written stop: " + l, in_stop_written);
                        in_stop_written = true;
                        starts++;
                    } else if (l.contains("data from the receiver again after")) {
                        assertTrue("an end without its start: " + l, in_stop_written);
                        in_stop_written = false;
                        ends++;
                    } else if (l.contains("steady again")) {
                        assertTrue("'steady again' while no data comes: " + l, data);
                        steady++;
                    }
                }
            }
            System.out.println("L10 checked: " + p[0] + " s data / " + p[1] + " s silent for 30 days: " + stops + " stops, "
                    + lines + " lines (" + starts + " starts, " + ends + " ends, " + steady + " steady)");
            assertTrue("every written stop has its end", starts - ends <= 1);
            if (p[0] <= 60 && p[1] < 60)
                assertTrue("an episode is counted: " + lines + " lines for " + stops + " stops", lines <= 12);
            else
                assertTrue("stops over a minute apart or long: at most 2 lines each", lines <= 2 * stops + 4);
        }
    }
}
