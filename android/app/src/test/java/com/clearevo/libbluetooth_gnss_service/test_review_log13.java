package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;

import com.clearevo.bluetooth_gnss.Autostart;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;

// Review round "log 13" of the trace-log work (commit 5524747), Java side. Read for this round:
// the USB and network sources (stream_conn, tcp_conn, usb_serial_conn, stream_link), the Tasker
// and boot paths (MainActivity.handleExternalIntent, Autostart, StartConnectionReceiver,
// Util.connect), the caster list / Test path, the start header and run record (trace_shell,
// app_trace), the mock provider lifecycle. l13_j1 and l13_j2 FAIL on 5524747 at their last
// assertion; l13_checked PASSES and records what was found right. Production code is not
// changed here.
public class test_review_log13 {

    File trace;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l13", ".txt");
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
        if (Log.m_log_operations_fos != null)
            Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        bluetooth_gnss_service.g_last_end_reason = "";
        bluetooth_gnss_service.g_last_end_ts = 0;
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

    // L13-J1  bluetooth_gnss_service.connect(args, bdaddr, secure, ctx): its catch
    // ("connect() exception: " + the whole stack) neither sets m_link_last_fail nor goes
    // through Log.repeat, unlike the connect thread's catch (L6). So a connect that fails on
    // the service's main thread, before any connect thread exists, is told in full on every
    // auto-reconnect pass, 15 s apart, for as long as the service lives.
    // Scenario: a car tablet, Bluetooth receiver, auto-reconnect on, the service started by
    // boot autostart (or a Tasker CONNECT). On Android 12+ the "Nearby devices" permission is
    // not granted to the app (switched off in Settings, or reset by Android): BluetoothDevice
    // .getType() throws SecurityException in connect(), and MainActivity.get_bd_map(...,
    // activity null) writes its own "CRITICAL WARNING" stack before it. The same catch takes
    // a Tasker `config` whose bdaddr is not an address (getRemoteDevice: IllegalArgument).
    // On the JVM that branch cannot run (it loads MainActivity, whose FlutterActivity needs a
    // phone), so the throw is put at the one seam the same try block has, stream_link(): the
    // catch, and what it does and does not do, is the real one. On a phone each pass also
    // writes get_bd_map's stack. Nobody is at the screen; when the person shares the log, the
    // capped trace holds only this.
    public static class svc_l13 extends test_review_log7.svc_l7 {
        @Override
        gnss_link stream_link(String source, java.util.Map<String, Object> args, Context ctx) {
            throw new SecurityException("Need android.permission.BLUETOOTH_CONNECT permission for android.content.AttributionSource@7c1e2f3: AdapterService getRemoteType");
        }
    }

    @Test
    public void l13_j1_a_connect_that_fails_before_its_thread_starts_is_not_told_in_full_every_15_s() throws Exception {
        final svc_l13 svc = (svc_l13) test_review_round1.alloc(svc_l13.class);
        svc.notes = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        svc.loss_calls = new java.util.concurrent.atomic.AtomicInteger();
        svc.loss_handled = new java.util.concurrent.atomic.AtomicInteger();
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_wake_guard", new Object());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_TCP); // the branch that reaches the seam
        test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2");
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        test_review_ux3.set(svc, "m_auto_reconnect", true);
        final HashMap<String, Object> args = test_review_log7.tcp_args(4000);
        args.put(bluetooth_gnss_service.BT_ARG_RECONNECT, true);

        svc.connect(args); // the start's own try
        final String first = text();
        assertTrue("premise: the try failed in connect()'s own catch:\n" + first, first.contains("connect() exception:"));
        assertFalse("premise: no connect thread was started", svc.is_trying_bt_connect());
        final int first_lines = test_review_log7.lines(first);

        final int passes = 10; // 2.5 minutes of the auto-reconnect loop (what its posted runnable runs)
        for (int i = 0; i < passes; i++)
            svc.connect(args);
        final String all = text();
        final int later = test_review_log7.lines(all) - first_lines;
        final int told = count(all, "connect() exception:");
        assertTrue("the same failure was written in full " + told + " times in " + (passes + 1) + " tries; the " + passes
                        + " retries wrote " + later + " lines (" + later / passes + " per pass, about "
                        + later / passes * test_review_log7.TRIES_A_DAY + " lines a day at one pass per 15 s). m_link_last_fail="
                        + svc.m_link_last_fail,
                told <= 2 && later <= passes * 3);
    }

    public static class boot_intent extends Intent {
        @Override
        public String getAction() {
            return "android.intent.action.BOOT_COMPLETED";
        }
    }

    public static class dirs_context extends ContextWrapper {
        public File files, ext;

        public dirs_context(Context base) {
            super(base);
        }

        @Override
        public File getFilesDir() {
            return files;
        }

        @Override
        public File getExternalFilesDir(String type) {
            return ext;
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }

        @Override
        public String getPackageName() {
            return "com.clearevo.bluetooth_gnss";
        }
    }

    // L13-J2  Autostart.onReceive (and StartConnectionReceiver below Android 12): its Log.d
    // lines are written before anything opened the trace. trace_shell.start is called only
    // from MainActivity.onCreate and the service's onCreate; in the cold process a boot
    // broadcast starts, Log.m_log_operations_fos is null and Log.append_logfile drops the
    // line (logcat only).
    // Scenario: "autostart at boot does nothing" on a car tablet. The saved settings have
    // autostart off (the file is written at Connect: ticked after the last connect), or
    // last_connect_dev.json is missing / unreadable, or startForegroundService threw. In each
    // case the receiver's lines ("pref autostart: false", "autostart got exception: ...") are
    // the only evidence and the service never starts, so the trace the person shares has
    // nothing from the boot: the developer cannot tell these from the maker never delivering
    // BOOT_COMPLETED.
    @Test
    public void l13_j2_what_the_boot_receiver_decided_reaches_the_trace() throws Exception {
        // a cold process: nothing opened the trace yet
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        final boolean started_before = trace_shell.m_started;
        trace_shell.m_started = false;
        final File dir = Files.createTempDirectory("l13_boot").toFile();
        final dirs_context ctx = (dirs_context) test_review_round1.alloc(dirs_context.class);
        ctx.files = new File(dir, "files");
        ctx.ext = new File(dir, "ext");
        ctx.files.mkdirs();
        ctx.ext.mkdirs();
        Files.write(new File(ctx.files, "last_connect_dev.json").toPath(),
                "{\"autostart\":false,\"bdaddr\":\"00:1B:C1:07:AA:01\",\"reconnect\":true}".getBytes(StandardCharsets.UTF_8));
        final Intent boot = (Intent) test_review_round1.alloc(boot_intent.class);
        final java.io.PrintStream out = System.out;
        final java.io.ByteArrayOutputStream console = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(console, true, StandardCharsets.UTF_8));
        Throwable thrown = null;
        try {
            ((Autostart) test_review_round1.alloc(Autostart.class)).onReceive(ctx, boot);
        } catch (Throwable tr) {
            thrown = tr; // a fix that opens the trace meets android.jar stubs here; judged below
        } finally {
            System.setOut(out);
        }
        final boolean opened = trace_shell.m_started || Log.m_log_operations_fos != null;
        final File f = Log.traceFile != null ? Log.traceFile : new File(ctx.ext, "app_trace.txt");
        final String in_file = f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : "";
        // put the shared state back before judging
        if (Log.m_log_operations_fos != null)
            Log.m_log_operations_fos.close();
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, true);
        trace_shell.m_started = started_before;
        final String said = console.toString(StandardCharsets.UTF_8);
        assertTrue("premise: the receiver ran and decided (console, where logcat is on a phone): " + said + " thrown=" + thrown,
                said.contains("onReceive start action: android.intent.action.BOOT_COMPLETED") && said.contains("pref autostart: false"));
        assertTrue("the boot receiver decided not to start (autostart off in the saved settings) and nothing of it is in the trace:"
                        + " the receiver did not open it (trace_shell started: " + opened + "), trace file " + f.getName() + " holds ["
                        + in_file.trim() + "]",
                opened || in_file.contains("pref autostart: false"));
    }

    // Checked and found right (PASSES): what the less-travelled starts write about the person.
    // A Tasker / boot start's args line, with a network receiver on the home network, a USB
    // receiver, a caster with an account, a reference position and a log folder the person
    // chose: none of the values is in the trace; the failures of the network opener (as
    // java.net words them) carry no host after Log.scrub; the run record and the start report
    // of an earlier run carry no receiver, host or position.
    @Test
    public void l13_checked_tasker_boot_usb_and_network_lines_name_nothing_personal() throws Exception {
        final HashMap<String, Object> args = new HashMap<>();
        args.put(bluetooth_gnss_service.BT_ARG_SOURCE, bluetooth_gnss_service.SOURCE_TCP);
        args.put(bluetooth_gnss_service.BT_ARG_TCP_HOST, "rtkbase.fritz.box");
        args.put(bluetooth_gnss_service.BT_ARG_TCP_PORT, 5015);
        args.put(bluetooth_gnss_service.BT_ARG_USB_DEVICE_NAME, "/dev/bus/usb/001/004");
        args.put(bluetooth_gnss_service.BT_ARG_BDADDR, "00:1B:C1:07:AA:01");
        args.put(bluetooth_gnss_service.BT_ARG_LOG_BT_RX_URI, "content://com.android.externalstorage.documents/tree/primary%3ASurveyKasama");
        args.put(bluetooth_gnss_service.NTRIP_ARG_HOST, "caster.kasama-farm.example");
        args.put(bluetooth_gnss_service.NTRIP_ARG_MOUNTPOINT, "KASAMA_BASE");
        args.put(bluetooth_gnss_service.NTRIP_ARG_USER, "tanaka.h");
        args.put(bluetooth_gnss_service.NTRIP_ARG_PASS, "hunter2secret");
        args.put("ref_lat_lon", "36.3456789,140.4567891");
        Log.d("btgnss_util", "connect(): args: " + bluetooth_gnss_service.args_for_log(args));
        Log.d("btgnss", "onStartCommand args: " + bluetooth_gnss_service.args_for_log(args));
        Log.d("btgnss", "connect failed: " + new java.net.UnknownHostException("Unable to resolve host \"rtkbase.fritz.box\": No address associated with hostname"));
        Log.d("btgnss", "connect failed: " + new java.net.ConnectException("failed to connect to rtkbase.fritz.box/192.168.178.41 (port 5015) from /192.168.178.20 (port 40112) after 10000ms"));
        Log.d("btgnss", bluetooth_gnss_service.fail_key(new java.net.ConnectException("failed to connect to /192.168.178.41 (port 5015)")));
        final String rec = app_trace.run_record(1_700_000_000_000L, 1_700_000_600_000L, true, "2026.12.061", 0);
        Log.i("start", rec);
        for (String line : app_trace.start_report(rec, new java.util.ArrayList<>(), 0, 1_700_000_900_000L))
            Log.i("start", line);
        final String t = text();
        assertTrue("premise: the lines were written", t.contains("onStartCommand args:") && test_review_log7.lines(t) >= 6);
        for (String secret : new String[]{"fritz.box", "rtkbase", "192.168.178", "/dev/bus/usb", "SurveyKasama", "kasama-farm", "KASAMA_BASE",
                "tanaka", "hunter2", "36.3456", "140.4567", "00:1B:C1:07"})
            assertFalse("the trace names " + secret + ":\n" + t, t.contains(secret));
    }
}
