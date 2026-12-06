package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Intent;

import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

// Review round 3 (2026-12): each test failed before its fix.
public class test_review_round3 {

    @After
    public void reset_log() {
        Log.logObserver = null;
    }

    // #1: a caster answering a mountpoint request with its sourcetable is not a correction stream
    @Test
    public void sourcetable_reply_is_not_a_stream() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            Thread caster = new Thread(() -> {
                try (Socket c = server.accept()) {
                    InputStream in = c.getInputStream();
                    byte[] b = new byte[4096];
                    in.read(b);
                    OutputStream out = c.getOutputStream();
                    out.write(("SOURCETABLE 200 OK\r\nContent-Type: text/plain\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    for (int i = 0; i < 200; i++)
                        out.write(("STR;MP" + i + ";x;RTCM 3.2;;2;GPS;NET;THA;13;100;0;0;x;none;B;N;0;\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write("ENDSOURCETABLE\r\n".getBytes(StandardCharsets.US_ASCII));
                    Thread.sleep(300);
                } catch (Exception e) {
                }
            });
            caster.start();
            final AtomicInteger bytes = new AtomicInteger();
            ntrip_conn_mgr m = new ntrip_conn_mgr("127.0.0.1", server.getLocalPort(), "OFFLINE", "u", "p", new ntrip_conn_callbacks() {
                public void on_read(byte[] b) { bytes.addAndGet(b.length); }
                public void on_target_tcp_connected() {}
                public void on_target_tcp_disconnected() {}
            });
            boolean threw = false;
            try {
                m.connect();
                Thread.sleep(300);
            } catch (Exception e) {
                threw = true;
            } finally {
                m.close();
            }
            caster.join(2000);
            assertTrue("sourcetable accepted as a stream", threw);
            assertEquals(0, bytes.get());
        }
    }

    // #2: after startForegroundService, every onStartCommand path must call startForeground
    @Test
    public void bad_start_still_goes_foreground() throws Exception {
        bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        Intent unreadable = (Intent) test_review_round1.alloc(Intent.class); // getSerializableExtra throws
        PrintStream old = System.out;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        System.setOut(new PrintStream(out, true));
        try {
            svc.onStartCommand(unreadable, 0, 1);
        } catch (Throwable t) {
            // stubs may throw later; what matters is the attempt below
        } finally {
            System.setOut(old);
        }
        assertTrue("no startForeground attempt:\n" + out, out.toString().contains("start_forgroud 0"));
    }

    // #5: onUnbind must ask for onRebind, or toasts stop after the first time the app is backgrounded
    @Test
    public void unbind_asks_for_rebind() throws Exception {
        bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        boolean rebind;
        try {
            rebind = svc.onUnbind(null);
        } catch (RuntimeException stub) {
            rebind = false; // the stub super.onUnbind() was reached
        }
        assertTrue(rebind);
    }

    // #6: the trace file must stay bounded while the process lives
    @Test
    public void trace_file_is_bounded() throws Exception {
        File f = File.createTempFile("trace", ".txt");
        f.deleteOnExit();
        long old_cap = Log.max_trace_bytes;
        File old_file = Log.traceFile;
        OutputStream old_fos = Log.m_log_operations_fos;
        try {
            Log.max_trace_bytes = 10_000;
            Log.traceFile = f;
            Log.m_log_operations_fos = new FileOutputStream(f, true);
            Log.m_trace_bytes = -1;
            Log.m_start_lines.clear();
            Log.append_logfile("start", "x:I:start: === pkg 1 (1) process start (app) ===");
            for (int i = 0; i < 1000; i++)
                Log.append_logfile("t", "a line of about fifty bytes in the trace file....");
            Log.m_log_operations_fos.close();
            assertTrue("trace grew to " + f.length(), f.length() <= 10_000 + 200);
            assertTrue("trace emptied entirely", f.length() > 0);
            String text = new String(java.nio.file.Files.readAllBytes(f.toPath()));
            assertTrue("the start header is written again after a restart: " + text.substring(0, 200),
                    text.contains("started again\nx:I:start: === pkg 1 (1) process start"));
        } finally {
            Log.max_trace_bytes = old_cap;
            Log.traceFile = old_file;
            Log.m_log_operations_fos = old_fos;
            Log.m_trace_bytes = -1;
            Log.m_start_lines.clear();
        }
    }

    // #4: when no test provider was accepted (not the mock location app), the UI must not say "sent"
    @Test
    public void nothing_registered_reports_not_sent() {
        Set<String> none = new HashSet<>();
        assertEquals(0L, bluetooth_gnss_service.reported_mock_ts(none, 123L));
        Set<String> gps = new HashSet<>();
        gps.add("gps");
        assertEquals(123L, bluetooth_gnss_service.reported_mock_ts(gps, 123L));
    }
}
