package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;

import com.clearevo.bluetooth_gnss.Autostart;
import com.clearevo.bluetooth_gnss.StartConnectionReceiver;
import com.clearevo.bluetooth_gnss.Util;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/*
 * batray_merge phase 0, review gap: the two exported receivers, executed (test_bm_contract only reads the
 * manifest and MainActivity's source). On the JVM Build.VERSION.SDK_INT is 0, so both take their
 * "before Android 12" branch: load last_connect_dev.json, decide, Util.connect. Util.connect's first line
 * ("connect(): args: ...") is the evidence of a start: the Intent it builds next is an android.jar stub.
 * Not executable here: the Android 12+ forward to MainActivity and MainActivity.handleExternalIntent
 * (FlutterActivity); their pure steps run in test_bm_connect_args bm_a6.
 */
public class test_bm_intents {

    public static class act_intent extends Intent {
        public String action;

        @Override
        public String getAction() {
            return action;
        }

        @Override
        public Bundle getExtras() {
            return null;
        }
    }

    static Intent intent(String action) throws Exception {
        final act_intent i = (act_intent) test_review_round1.alloc(act_intent.class);
        i.action = action;
        return i;
    }

    /** Runs a receiver over a saved file (null = none); returns the "connect(): args:" lines it wrote. */
    static List<String> starts(boolean boot_receiver, String action, String saved_json) throws Exception {
        final test_review_log13.dirs_context c = test_bm_connect_args.ctx("bm_intents");
        c.ext = c.files;
        if (saved_json != null)
            Files.write(new File(c.files, Util.LAST_CONN_FILE_NAME).toPath(), saved_json.getBytes(StandardCharsets.UTF_8));
        final List<String> lines = Collections.synchronizedList(new ArrayList<>());
        final boolean started = trace_shell.m_started;
        final Log.LogObserver was = Log.logObserver;
        trace_shell.m_started = true; // the receivers open the trace: not this JVM's
        Log.set_quiet(false);
        Log.logObserver = (d, level, tag, msg) -> lines.add(msg);
        try {
            if (boot_receiver)
                ((Autostart) test_review_round1.alloc(Autostart.class)).onReceive(c, intent(action));
            else
                ((StartConnectionReceiver) test_review_round1.alloc(StartConnectionReceiver.class)).onReceive(c, intent(action));
        } finally {
            Log.logObserver = was;
            trace_shell.m_started = started;
        }
        final List<String> out = new ArrayList<>();
        for (String l : lines)
            if (l.startsWith("connect(): args: "))
                out.add(l);
        return out;
    }

    static final String SAVED_ON = "{\"autostart\":true,\"bdaddr\":\"00:1B:C1:07:AA:01\",\"reconnect\":true,\"secure\":false}";
    static final String SAVED_OFF = "{\"autostart\":false,\"bdaddr\":\"00:1B:C1:07:AA:01\",\"reconnect\":true,\"secure\":false}";
    static final String BOOT = "android.intent.action.BOOT_COMPLETED";

    @Test
    public void bm_i1_boot_starts_the_saved_connection_only_with_start_at_boot_on() throws Exception {
        final List<String> on = starts(true, BOOT, SAVED_ON);
        assertEquals("one start: " + on, 1, on.size());
        assertTrue("with the saved args: " + on, on.get(0).contains("autostart=true") && on.get(0).contains("reconnect=true") && on.get(0).contains("secure=false"));
        assertTrue("told apart as a boot start (Android 14+ refusal notice): " + on,
                on.get(0).contains(connect_reach.ARG_STARTED_BY + "=" + connect_reach.STARTED_BY_BOOT));
        assertTrue("Start at boot off: no start", starts(true, BOOT, SAVED_OFF).isEmpty());
    }

    @Test
    public void bm_i2_boot_without_usable_saved_settings_starts_nothing_and_does_not_throw() throws Exception {
        assertTrue("never connected: no file", starts(true, BOOT, null).isEmpty());
        assertTrue("a file without the autostart key", starts(true, BOOT, "{\"bdaddr\":\"00:1B:C1:07:AA:01\"}").isEmpty());
        assertTrue("a cut file", starts(true, BOOT, "{\"autostart\":tr").isEmpty());
        assertTrue("an empty file", starts(true, BOOT, "").isEmpty());
    }

    /** tasker.MOCK sent to the receiver (Android 8-11): as boot, it needs Start at boot on; not a boot start. */
    @Test
    public void bm_i3_tasker_mock_broadcast_before_android_12() throws Exception {
        assertTrue("premise: the JVM runs the pre-Android 12 branch", Build.VERSION.SDK_INT < 31);
        final List<String> on = starts(true, "tasker.MOCK", SAVED_ON);
        assertEquals("" + on, 1, on.size());
        assertTrue("" + on, on.get(0).contains(connect_reach.ARG_STARTED_BY + "=intent"));
        assertTrue("as today: the broadcast form starts nothing with Start at boot off", starts(true, "tasker.MOCK", SAVED_OFF).isEmpty());
        assertTrue("another action is not for us", starts(true, "bluetooth.CONNECT", SAVED_ON).isEmpty());
    }

    /** bluetooth.CONNECT sent to the receiver (Android 8-11): the saved connection, whatever Start at boot says. */
    @Test
    public void bm_i4_bluetooth_connect_broadcast_before_android_12() throws Exception {
        for (String saved : new String[]{SAVED_ON, SAVED_OFF}) {
            final List<String> s = starts(false, "bluetooth.CONNECT", saved);
            assertEquals("" + s, 1, s.size());
            assertTrue("the saved args: " + s, s.get(0).contains("reconnect=true") && s.get(0).contains("secure=false"));
            assertFalse("not a boot start: " + s, s.get(0).contains(connect_reach.ARG_STARTED_BY + "="));
        }
        assertTrue("no saved connection: nothing to start", starts(false, "bluetooth.CONNECT", null).isEmpty());
        assertTrue("another action is not for us", starts(false, "tasker.MOCK", SAVED_ON).isEmpty());
        assertTrue(starts(false, BOOT, SAVED_ON).isEmpty());
    }
}
