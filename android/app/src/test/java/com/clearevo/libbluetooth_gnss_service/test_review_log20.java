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

/*
 * Trace review round L20 (Dec 2026, on c40cf34). Priority 1: the L19 change in Log.P_URI
 * (http and https masked like content:// and file://). Read for it: every Log call of both Java
 * packages for a web address, a file name or a host that a developer needs or that names the
 * person's place or network (MainActivity's intents and folder choice, the service's toasts and
 * notification texts, connect / NTRIP / TCP / USB failures, the start report).
 *
 * No finding met the round's bar on the Java side. l20_checked_*: pass - verified and pinned,
 * through Log.d and the trace file. Android's texts are reconstructions of its message forms.
 *
 * Read, not a finding (no real trigger found): the TCP source's label is "host:port"
 * (stream_label) and connect()'s catch toasts "Could not connect to " + dev_label(), which is
 * logged as "toast msg: ..."; for a TCP source that catch is only reached if stream_link throws,
 * and its arguments were already checked by the same parsers in onStartCommand.
 */
public class test_review_log20 {

    File trace;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l20", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void close_trace() throws Exception {
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
    }

    String written(String line) throws Exception {
        Log.d("l20", line);
        Log.m_log_operations_fos.flush();
        final String all = new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
        final int at = all.lastIndexOf("l20");
        assertTrue("premise: the line was written: " + all, at >= 0);
        return all.substring(at).trim();
    }

    // What a developer needs from lines that sit next to a web address is still there: the
    // caster's status line (no "://" in it), the intent's action and flags, the failure's class.
    @Test
    public void l20_checked_http_mask_keeps_what_a_developer_needs() throws Exception {
        String s = written("caster answered: HTTP/1.1 401 Unauthorized");
        assertTrue(s, s.endsWith("caster answered: HTTP/1.1 401 Unauthorized"));
        s = written("caster answered: ICY 200 OK");
        assertTrue(s, s.endsWith("caster answered: ICY 200 OK"));
        s = written("start_settings android.intent.action.VIEW failed: android.content.ActivityNotFoundException: "
                + "No Activity found to handle Intent { act=android.intent.action.VIEW "
                + "dat=https://www.google.com/maps/search/?api=1&query=35.6586,139.7454 flg=0x10000000 }");
        assertTrue(s, s.contains("ActivityNotFoundException"));
        assertTrue(s, s.contains("act=android.intent.action.VIEW"));
        assertTrue(s, s.contains("flg=0x10000000"));
        assertFalse(s, s.contains("35.6586"));
        assertFalse(s, s.contains("139.7454"));
        assertFalse(s, s.contains("google.com"));
        // a time and a version are not addresses
        s = written("hb: up 12:34:56, version 2026.12.031");
        assertTrue(s, s.endsWith("hb: up 12:34:56, version 2026.12.031"));
    }

    // A caster or a receiver typed as a web address, with an account in it, in any message form:
    // nothing of it is left, in either letter case of the scheme Android keeps.
    @Test
    public void l20_checked_typed_web_address_leaves_nothing() throws Exception {
        final String[] lines = {
                "java.net.MalformedURLException: no protocol handler for http://jsmith:secret@base.smithfarm.example:2101/FARM1",
                "request to https://base.smithfarm.example/FARM1?user=jsmith failed",
                "redirected (http://192.168.1.50:8080/FARM1), giving up",
        };
        for (String l : lines) {
            final String s = written(l);
            for (String bad : new String[]{"jsmith", "secret", "smithfarm", "FARM1", "192.168"})
                assertFalse(bad + " left in: " + s, s.contains(bad));
        }
    }

    // The Dart lines L19 added pass the Java scrubber as written: the setup line keeps its step
    // ids and marks, and Dart's "(url)" is not taken for anything else.
    @Test
    public void l20_checked_dart_setup_and_url_lines_pass_unchanged() throws Exception {
        final String setup = "setup: permissions done, bluetooth todo, receiver notYet, mock notYet";
        assertEquals(setup, Log.scrub(setup));
        final String blocked = "setup: permissions todo (blocked), bluetooth notYet, receiver notYet, mock notYet";
        assertEquals(blocked, Log.scrub(blocked));
        final String err = "FLUTTER ERROR: Exception: HTTP request failed, statusCode: 403, (url) (image resource service)";
        assertEquals(err, Log.scrub(err));
    }
}
