package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/*
 * Trace review round L21 (Dec 2026, on e7cb20a). L20 changed no Java code. Read for this round:
 * what the Dart side now sends through dlog for a failed map tile (the stock tile provider is
 * back) and how Log.scrub treats it; every write to logcat that does not pass Log.scrub
 * (android.util.Log.d and System.out in both packages: only Log.java's own, with the app's own
 * trace path and no value from the person); again MainActivity's and the service's Log calls
 * for a web address, a host, a position or a chosen file.
 *
 * No finding met the round's bar on the Java side (the round's finding, L21-D1, is in Dart:
 * flutter_map prints failed tiles to logcat itself, past both scrubbers).
 * l21_checked_*: pass - verified and pinned, through Log.d, the trace file and System.out
 * (logcat's stand-in on the JVM: Log._write prints the scrubbed line there).
 */
public class test_review_log21 {

    File trace;
    PrintStream out0;
    ByteArrayOutputStream out;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l21", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        out0 = System.out;
        out = new ByteArrayOutputStream();
        System.setOut(new PrintStream(out, true, "UTF-8"));
    }

    @After
    public void close_trace() throws Exception {
        System.setOut(out0);
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        trace.delete();
    }

    /** What Log.d left of `line`: {trace file, logcat stand-in}, from the tag on. */
    String[] written(String line) throws Exception {
        out.reset();
        Log.d("btgnss_ui", "l21mark " + line);
        Log.m_log_operations_fos.flush();
        System.out.flush();
        final String all = new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
        final int at = all.lastIndexOf("l21mark");
        assertTrue("premise: the line was written: " + all, at >= 0);
        final String cat = out.toString("UTF-8");
        final int cat_at = cat.lastIndexOf("l21mark");
        assertTrue("premise: the line was printed: " + cat, cat_at >= 0);
        return new String[]{all.substring(at).trim(), cat.substring(cat_at).trim()};
    }

    // The lines the Dart side writes for a failed map tile with the stock tile provider (taken
    // from this round's run of the real map without a network; Dart has already put "(url)"
    // where the tile's address was): in the trace and in logcat they keep what a developer
    // needs (the exception, the OS error, the stack frames, the count) and the tile server's
    // address is masked like any other; a stack frame's line:column is not taken for an IPv6
    // address or a web address.
    @Test
    public void l21_checked_dart_tile_failure_lines_keep_the_failure_and_no_address() throws Exception {
        final String lookup = "FLUTTER ERROR: ClientException with SocketException: Failed host lookup: 'tile.openstreetmap.org' "
                + "(OS Error: No address associated with hostname, errno = 7), uri=(url) (image resource service, resolving an image codec)\n"
                + "#0      IOClient.send (package:http/src/io_client.dart:227:7)\n"
                + "<asynchronous suspension>\n"
                + "#1      RetryClient.send (package:http/retry.dart:129:20)\n"
                + "<asynchronous suspension>\n"
                + "#2      NetworkTileImageProvider._loadImage.get (package:flutter_map/src/layer/tile_layer/tile_provider/network/image_provider/image_provider.dart:159:24)";
        for (String s : written(lookup)) {
            assertTrue(s, s.endsWith(lookup));
        }
        final String[] timeout = written("FLUTTER ERROR: ClientException with SocketException: Connection timed out "
                + "(OS Error: Connection timed out, errno = 110), address = 151.101.83.8, port = 34091, uri=(url) "
                + "(image resource service, resolving an image codec) (seen 1000 times)");
        for (String s : timeout) {
            assertTrue(s, s.contains("Connection timed out, errno = 110"));
            assertTrue(s, s.contains("port = 34091"));
            assertTrue(s, s.endsWith("(seen 1000 times)"));
            assertFalse(s, s.contains("151.101"));
        }
        final String[] v6 = written("FLUTTER ERROR: ClientException with SocketException: Connection reset by peer "
                + "(OS Error: Connection reset by peer, errno = 104), address = 2a04:4e42:400::347, port = 44388, uri=(url)");
        for (String s : v6) {
            assertTrue(s, s.contains("Connection reset by peer, errno = 104"));
            assertFalse(s, s.contains("4e42"));
        }
    }

    // Logcat gets the same scrubbed text as the trace file: a line with a tile's address, a
    // position link and a receiver's address leaves none of them in either (the Java half of
    // "the trace, the Log page and logcat lines are one thing").
    @Test
    public void l21_checked_logcat_gets_the_scrubbed_line_like_the_trace() throws Exception {
        final String[] lines = {
                "tile failed: https://tile.openstreetmap.org/17/71494/45446.png",
                "share: https://www.google.com/maps/search/?api=1&query=48.2082,16.3738",
                "connecting to: 00:11:22:AA:BB:CC lat=48.2082 lon=16.3738",
        };
        for (String l : lines) {
            final String[] w = written(l);
            assertEquals("the trace and logcat differ", w[0].substring(w[0].indexOf("l21mark")), w[1].substring(w[1].indexOf("l21mark")));
            for (String s : w) {
                for (String bad : new String[]{"71494", "45446", "48.2082", "16.3738", "00:11:22:AA", "openstreetmap", "google.com"})
                    assertFalse(bad + " left in: " + s, s.contains(bad));
            }
        }
        assertTrue(written("connecting to: 00:11:22:AA:BB:CC")[1].endsWith("connecting to: ..:BB:CC"));
    }
}
