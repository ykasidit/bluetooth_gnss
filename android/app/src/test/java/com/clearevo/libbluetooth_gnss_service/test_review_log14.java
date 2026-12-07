package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.bluetooth.BluetoothDevice;
import android.content.Context;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

// Review round "log 14" of the trace-log work (commit b5e6a09), Java side. Read for this round:
// the L13 fixes (bluetooth_gnss_service.connect's catch, MainActivity.get_bd_map's catch,
// trace_shell.start in Autostart / StartConnectionReceiver), the state calls the app's 2 s
// check makes on the service (is_bt_connected, is_ntrip_connected, is_conn_thread_alive,
// is_auto_reconnecting), rfcomm_conn_mgr's BLE path, stream_conn, usb_serial_conn, the mock
// section. l14_j1 FAILS on b5e6a09 at its last assertion (it takes the 15 s of a BLE connect
// timeout); l14_checked PASSES and records what was found right. Production code is not
// changed here.
public class test_review_log14 {

    File trace;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l14", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void close_trace() throws Exception {
        test_review_ux7.gatt_state_now = 2;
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

    static final String BLE_LINE = "ble !connected connectionState";

    static rfcomm_conn_mgr ble_mgr(rfcomm_conn_callbacks cb) throws Exception {
        test_review_ux7.fakes();
        final rfcomm_conn_mgr m = test_review_ux7.mgr((BluetoothDevice) test_review_round1.alloc(test_review_ux7.ble_dev_class), true, cb);
        test_review_ux7.bt_manager_obj = test_review_round1.alloc(test_review_ux7.btm_class);
        m.m_context = (Context) test_review_round1.alloc(test_review_ux7.ctx_class);
        return m;
    }

    // L14-J1  rfcomm_conn_mgr.is_bt_connected() (BLE branch): every call that finds the GATT
    // link not connected writes "ble !connected connectionState: N". The call is a state
    // QUESTION, and it is asked on a timer: the app's 2 s check (lib/home.dart Timer.periodic
    // -> checkConnectState -> channel "is_bt_connected" -> MainActivity -> service
    // .is_bt_connected() -> g_rfcomm_mgr.is_connected()) on the main thread, which no quiet
    // switch covers, and the auto-reconnect loop's own check. While a BLE connect try waits
    // for its GATT answer (connect_ble, 15 s) the manager is open and not connected, so each
    // check writes the line: 7 per try from the app alone.
    // Scenario: a BLE receiver, auto-reconnect on, the receiver switched off or out of range
    // (left in the car overnight, battery empty) while the app is still in the recent apps
    // (its Dart timer runs as long as the process, which the foreground service keeps). A try
    // every 15 s, each 15 s long: about 14 lines a minute, 20,000 a day, for a state that did
    // not change; L6 made exactly this outage one line per change plus a count. This is not
    // the accepted GATT-callback case (L7): those are the callbacks' own lines on a binder
    // thread; this one is written by whoever asks.
    // The real service, its real connect thread and the real manager in BLE mode run here;
    // the BluetoothDevice's connectGatt() returns and no callback follows. The test thread
    // asks as the app does: service.is_bt_connected() every 2 s.
    @Test
    public void l14_j1_asking_whether_a_ble_link_is_up_writes_nothing_per_question() throws Exception {
        final test_review_ux7.svc7 svc = test_review_ux7.svc(bluetooth_gnss_service.SOURCE_BT);
        final rfcomm_conn_mgr m = ble_mgr(svc);
        test_review_ux7.gatt_state_now = 0; // BluetoothProfile.STATE_DISCONNECTED: the receiver is off
        svc.g_rfcomm_mgr = m;
        svc.closing = false;
        svc.m_link_lost = false;
        // a retry after a failed try, as connect(args) starts it: quiet, shared with its thread
        test_review_ux3.set(svc, "m_link_last_fail", "java.io.IOException: BLE connect timed out");
        svc.m_link_quiet = Log.set_quiet(true);
        svc.start_connecting_thread(m);
        Log.set_quiet(false);
        final Thread ct = svc.m_connect_thread;
        int asked = 0;
        final long t0 = System.nanoTime();
        while (ct.isAlive() && System.nanoTime() - t0 < 25_000_000_000L) {
            Thread.sleep(2000); // the app's check
            if (!ct.isAlive())
                break;
            assertTrue("premise: the link is not up", !svc.is_bt_connected());
            asked++;
        }
        ct.join(10_000);
        assertTrue("premise: the connect thread ended after the GATT connect timeout", !ct.isAlive());
        assertTrue("premise: the app asked several times during the try (" + asked + ")", asked >= 5);
        Thread.sleep(100);
        final String t = text();
        final int n = test_review_log13.count(t, BLE_LINE);
        assertTrue("one quiet 15 s BLE retry, the app asking every 2 s whether the link is up (" + asked + " times): the trace got "
                + n + " \"" + BLE_LINE + "\" lines, one per question. A try every 30 s = " + (n * 2 * 60 * 24)
                + " lines a day while the receiver is off. Trace:\n" + t, n <= 1);
    }

    // Checked and found right (PASSES): the same question writes nothing when the answer is
    // "connected", and nothing between tries (a closed manager answers false before it asks
    // Android); so only the open-and-not-connected window of J1 writes.
    @Test
    public void l14_checked_a_connected_or_closed_ble_link_answers_without_a_line() throws Exception {
        final test_review_ux7.svc7 svc = test_review_ux7.svc(bluetooth_gnss_service.SOURCE_BT);
        final rfcomm_conn_mgr m = ble_mgr(svc);
        svc.g_rfcomm_mgr = m;
        test_review_ux7.gatt_state_now = 2;
        for (int i = 0; i < 20; i++)
            assertTrue(svc.is_bt_connected());
        m.closed = true;
        test_review_ux7.gatt_state_now = 0;
        for (int i = 0; i < 20; i++)
            assertTrue(!svc.is_bt_connected());
        test_review_ux7.gatt_state_now = 2;
        for (int i = 0; i < 20; i++)
            assertTrue("a closed manager is never connected", !svc.is_bt_connected());
        Thread.sleep(50);
        assertEquals("lines written by 60 questions: " + text(), 0, test_review_log13.count(text(), BLE_LINE));
    }
}
