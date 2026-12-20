package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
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

// Review round "log 11" of the trace-log work (commit 58bf688), Java side. What round L10
// changed was read and run first (fail_key's hex mask, the counted "retrying" line,
// Log.config_error_text at both Tasker sites): no finding there, see the l11_checked_*
// tests. One finding, in the scrubber the earlier rounds rely on for the NTRIP host:
// l11_j1 and l11_j1b FAIL on 58bf688 at their last assertion. Production code is not
// changed.
public class test_review_log11 {

    File trace;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l11", ".txt");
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

    // the service's own NTRIP try, on its own thread, to its end
    static void ntrip_try(bluetooth_gnss_service svc, String host, int port) throws Exception {
        svc.connect_ntrip(host, port, "MP", "user", "pw");
        final Thread t = svc.m_ntrip_connecting_thread;
        assertNotNull("premise: the try runs on the service's NTRIP thread", t);
        t.join(60000);
        assertFalse("premise: the try ended", t.isAlive());
    }

    // L11-J1  Log.java:150-151 (P_RESOLVE: after "Unable to resolve host ", "UnknownHostException: "
    // or "failed to connect to " it masks  "?[^\s"/:]*"?  - the host ends at the first ':', '/',
    // quote or blank) with ntrip_conn_mgr.java:108-115 (the host goes to InetSocketAddress /
    // createSocket as typed), :240 ("connect() exception: " + short_stack) and
    // bluetooth_gnss_service.java:733-734 (fail_key(e) and the same text through Log.repeat),
    // :744 (the toast text, logged as "toast msg:"). lib/settings_screen.dart:418-427: the
    // "Caster host" field accepts anything that is not empty, and lib/connect.dart:247 sends
    // it untrimmed (the Network receiver's host is checked by tcp_conn.parse_host; this one
    // is not).
    // The mask assumes the failed name is a bare host name. It is whatever the person typed:
    //  - "http://caster..." (a caster's address is published and pasted as a URL): the name
    //    "ends" at the ':' of the scheme, so "http" is masked and "://caster..." is written;
    //  - " caster..." (a blank in front, from a paste): the name "ends" before it starts,
    //    "(host)" is put in front and the whole host is written.
    // Both make the lookup fail, so the failure line is exactly the line that carries it -
    // in the manager's line, in the service's Log.repeat line and in its key ("again (N
    // times): UnknownHostException: (host)://caster..."), and the person who shares the
    // trace to ask why corrections do not come shares their caster's name.
    // Rule (CLAUDE.md): "no host on the person's network"; L1: "NTRIP host and mountpoint are
    // masked like the receiver's host ... a caster can be the person's own box".
    // The real path, nothing imitated: the service's connect_ntrip, its connect thread, the
    // real ntrip_conn_mgr and java.net. Socket.connect() throws UnknownHostException(host as
    // typed) for an unresolved address in OpenJDK and in Android's libcore alike (the port
    // 443 branch words it Android's way: see l11_j1b).
    @Test
    public void l11_j1_a_caster_host_typed_as_a_url_or_after_a_blank_is_not_written_to_the_trace() throws Exception {
        final String name = "base.myfarm-rtk.example"; // .example never resolves (RFC 2606)
        final List<String> leaked = new ArrayList<>();
        for (String typed : new String[]{name, "http://" + name, " " + name}) {
            final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
            final int before = text().length();
            ntrip_try(svc, typed, 2101);
            Thread.sleep(100);
            final String t = text().substring(before);
            assertTrue("premise: the failed lookup is written for [" + typed + "]: " + t, t.contains("UnknownHostException"));
            if (typed.equals(name))
                assertFalse("premise: a bare host name is masked (L1): " + t, t.contains("myfarm"));
            else if (t.contains("myfarm"))
                for (String l : t.split("\n"))
                    if (l.contains("myfarm"))
                        leaked.add("[" + typed + "] -> " + l.trim());
            Log.repeat_clear();
        }
        System.out.println("L11-J1: " + leaked.size() + " trace lines name the caster:");
        for (String l : leaked)
            System.out.println("L11-J1:   " + l);
        assertTrue("the trace names the person's caster in " + leaked.size() + " lines when the host was typed as a URL or after a blank; the first: "
                + (leaked.isEmpty() ? "" : leaked.get(0)), leaked.isEmpty());
    }

    // L11-J1b  the same mask on Android's own wording (port 443: createSocket(host, 443)
    // resolves through InetAddress, whose message on Android is
    //   Unable to resolve host "<as typed>": No address associated with hostname
    // - libcore Inet6AddressImpl.lookupHostByName, as read in its source), and on what else a
    // person pastes into the host field. Not run on a phone: the exception text is built
    // here and goes through the real Log.scrub and fail_key.
    @Test
    public void l11_j1b_androids_resolver_message_for_a_pasted_caster_address_is_masked() {
        final String name = "base.myfarm-rtk.example";
        assertFalse("premise: the bare name is masked", Log.scrub(
                "java.net.UnknownHostException: Unable to resolve host \"" + name + "\": No address associated with hostname").contains("myfarm"));
        final List<String> leaked = new ArrayList<>();
        for (String typed : new String[]{"http://" + name, "https://" + name + "/", "ntrip://" + name + ":2101", " " + name, "user@" + name + "/MOUNT"}) {
            final Exception e = new java.net.UnknownHostException("Unable to resolve host \"" + typed + "\": No address associated with hostname");
            final String line = Log.scrub("m_ntrip_conn_mgr.connect() exception: " + Log.short_stack(e, 6)).split("\n")[0];
            final String key = bluetooth_gnss_service.fail_key(e);
            if (line.contains("myfarm") || key.contains("myfarm"))
                leaked.add("[" + typed + "] -> " + line);
        }
        for (String l : leaked)
            System.out.println("L11-J1b: " + l);
        // "user@host/MOUNT" is masked today (no ':' or '/' before the host ends): 4 of the 5 leak
        assertTrue("Android's \"Unable to resolve host\" line names the caster for " + leaked.size() + " of 5 pasted forms; the first: "
                + (leaked.isEmpty() ? "" : leaked.get(0)), leaked.isEmpty());
    }

    // ---- what round L10 changed, read and run: found right ----

    // fail_key's hex mask (L10-J1): pointers differ, the failure is one; two different
    // failures stay two; the mask runs after the scrubber, so it uncovers nothing; a key is
    // still cut at 160.
    @Test
    public void l11_checked_fail_key_hex_mask() {
        final String a = bluetooth_gnss_service.fail_key(new javax.net.ssl.SSLException("Read error: ssl=0x7e2c1a5f08: I/O error during system call, Connection reset by peer"));
        final String b = bluetooth_gnss_service.fail_key(new javax.net.ssl.SSLException("Read error: ssl=0xb400007a1c33de90: I/O error during system call, Connection reset by peer"));
        assertEquals("one failure, two addresses", a, b);
        assertNotEquals("another failure is another key", a,
                bluetooth_gnss_service.fail_key(new javax.net.ssl.SSLException("Read error: ssl=0x7e2c1a5f08: I/O error during system call, Software caused connection abort")));
        final String k = bluetooth_gnss_service.fail_key(new java.net.ConnectException(
                "failed to connect to caster.example/203.0.113.7 (port 2101) from /192.168.1.20 (port 40112) after 10000ms: isConnected failed: ECONNREFUSED (Connection refused)"));
        assertFalse("no host or address in a key: " + k, k.contains("caster.example") || k.contains("203.") || k.contains("192."));
        assertFalse("a receiver address keeps only its last two bytes: ",
                bluetooth_gnss_service.fail_key(new java.io.IOException("read failed for 00:11:22:AA:BB:CC, ret: -1")).contains("00:11:22"));
        final StringBuilder longmsg = new StringBuilder();
        for (int i = 0; i < 50; i++)
            longmsg.append("word ");
        assertTrue("cut at 160", bluetooth_gnss_service.fail_key(new Exception(longmsg.toString())).length() <= 160);
        assertEquals("a null message is the class", "NullPointerException: ", bluetooth_gnss_service.fail_key(new NullPointerException()));
    }

    // Log.config_error_text (L10-J3): the class only, whatever the exception holds - also
    // through a cause, and for null.
    @Test
    public void l11_checked_config_error_text_never_quotes() throws Exception {
        final String secret = "{\"ntrip_pass\": \"hunter2secret\", \"ntrip_host\": \"base.myfarm-rtk.example\"";
        final Exception e = new org.json.JSONException("Unterminated object at character 71 of " + secret);
        e.initCause(new RuntimeException(secret));
        Log.d("btgnss_main", "handleExternalIntent config override exception: " + Log.config_error_text(e));
        Log.d("btgnss_main", "WARNING: overrideconnectionwithoptions exception: " + Log.config_error_text(null));
        final String t = text();
        assertTrue("the line says what failed: " + t, t.contains("JSONException (the config text is not shown"));
        assertFalse("and nothing of the input: " + t, t.contains("hunter2") || t.contains("myfarm"));
        // no other site writes the config text: every Log call that names configStr / overriddenOptions
        for (String f : new String[]{"src/main/java/com/clearevo/bluetooth_gnss/MainActivity.java",
                "src/main/java/com/clearevo/bluetooth_gnss/app_calls.java",
                "src/main/java/com/clearevo/bluetooth_gnss/StartConnectionReceiver.java",
                "src/main/java/com/clearevo/bluetooth_gnss/Autostart.java"}) {
            final String src = new String(Files.readAllBytes(new File(f).toPath()), StandardCharsets.UTF_8);
            for (String l : src.split("\n"))
                if (l.contains("Log.") && !l.trim().startsWith("//"))
                    assertFalse(f + " writes the config text: " + l.trim(), l.contains("configStr") || l.contains("overriddenOptions"));
        }
    }

    // The counted "retrying" line (L10-J2) with the rest of a failing Play services mock for
    // a week of 30 s retries on the real fused_mock: the failure on change, the retry counted.
    // (On this JVM the client cannot be built: the catch branch; a phone's failure listeners
    // set the same field.)
    @Test
    public void l11_checked_a_failing_play_services_mock_for_a_week() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        svc.fused_mock(null);
        final int retries = (int) (7 * 24 * 3600 * 1000L / bluetooth_gnss_service.FUSED_RETRY_MS);
        for (int i = 0; i < retries; i++) {
            svc.m_fused_failed_at = bluetooth_gnss_service.mono_ms() - bluetooth_gnss_service.FUSED_RETRY_MS - 1;
            svc.fused_mock(null);
        }
        final int lines = test_review_log6.lines(text());
        System.out.println("L11 checked: a week of a failing Play services mock (" + retries + " retries) -> " + lines + " lines");
        assertTrue("a week of retries is a handful of lines: " + lines, lines <= 10);
    }
}
