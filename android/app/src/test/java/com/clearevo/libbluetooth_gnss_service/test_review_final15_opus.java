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
import java.util.HashMap;

/*
 * Final review round 15, reviewer Opus.
 * F1 bluetooth_gnss_service.java setMock / mock_app_lost (round 14's fix): the send block is entered while "m_gms_ok ||
 *    !registered_test_providers.isEmpty()". m_gms_ok stays true after mock_app_lost deactivated, on every phone with
 *    Google Play services. So for as long as another mock location app (or None) is chosen, every 5 s:
 *    mock_app_lost finds it "lost" again, writes its line again and deactivates again (which clears the 30 s pause of
 *    a failed Play services mock mode), and the next fix asks Play services for mock mode again, whose refusal is
 *    written again too (that part is read, not run: a JVM's
 *    TextUtils.equals answers false, so fused_mock is not reached here). The trace is to hold one line per change ("Log every state change, nothing per fix").
 */
public class test_review_final15_opus {
    File trace;
    private boolean was_active;

    @Before
    public void open_trace() throws Exception {
        was_active = bluetooth_gnss_service.g_mock_location_active;
        trace = File.createTempFile("app_trace_f15", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void close_trace() {
        bluetooth_gnss_service.g_mock_location_active = was_active;
        Log.repeat_clear();
        trace.delete();
    }

    int lines(String what) throws Exception {
        int n = 0;
        for (String l : Files.readAllLines(trace.toPath(), StandardCharsets.UTF_8))
            if (l.contains(what))
                n++;
        return n;
    }

    // five seconds of a 1 Hz receiver: the 5 s waits are over, then the fixes
    static java.util.Map<String, Object> five_seconds(test_review_r3c.svc_sent svc) {
        svc.m_next_appop_check_ms = Math.min(svc.m_next_appop_check_ms, bluetooth_gnss_service.mono_ms());
        svc.m_next_mock_activation_ms = Math.min(svc.m_next_mock_activation_ms, bluetooth_gnss_service.mono_ms());
        HashMap<String, Object> p = null;
        for (int i = 0; i < 5; i++) {
            p = test_review_r1.rmc_params();
            svc.onPositionUpdate(p);
        }
        return p;
    }

    @Test
    public void f1_another_mock_app_chosen_is_written_once_not_every_5_s() throws Exception {
        final test_review_r3c.svc_sent svc = test_review_r3c.sent_svc(); // m_gms_ok: a phone with Google Play services
        assertTrue("premise: sent while we are the selected app", bluetooth_gnss_service.mock_taken(five_seconds(svc)));
        assertEquals(0, lines("no longer the selected mock location app"));
        svc.appop = test_review_ux7.svc7.APPOP_ERRORED; // another app chosen
        assertFalse("premise: seen within 5 s", bluetooth_gnss_service.mock_taken(five_seconds(svc)));
        assertEquals("premise: and written", 1, lines("no longer the selected mock location app"));
        for (int i = 0; i < 59; i++) // five minutes in all
            five_seconds(svc);
        final int told = lines("no longer the selected mock location app");
        assertTrue("5 min with another mock location app chosen: the one change is written " + told + " times (one per 5 s)", told <= 2);
    }
}
