package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

// Review round "log 1" of the trace-log work (commit d0c5d61). Each test is one failure case
// where the trace says nothing / the wrong thing, or where personal information still reaches
// it. Every test FAILS on d0c5d61; production code is not changed here.
public class test_review_log1 {

    File trace;

    @Before
    public void open_trace() throws Exception {
        trace = File.createTempFile("app_trace_l1", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
    }

    @After
    public void close_trace() throws Exception {
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.logObserver = null;
        trace.delete();
    }

    String text() throws Exception {
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    static final long S = 1_000_000_000L;

    // L1-J1  app_trace.java:193-211 (watch_step) and :214-239 (diag_add).
    // Scenario: the most common "connected but no position" - the receiver sends bytes the
    // parser cannot use (wrong baud rate on a USB/serial bridge, a receiver left in a binary
    // protocol, RTCM instead of NMEA). Bytes arrive, so there is no "no data" line; the parser
    // counts junk_bytes but has no event for it; the counts are written only in the 15-minute
    // heartbeat. For the first 15 minutes of such a session - longer than most people wait
    // before reporting - the trace has NO line about it.
    @Test
    public void l1_j1_bytes_arrive_but_nothing_parses_is_named_within_a_minute() {
        app_trace.watch w = new app_trace.watch(0);
        final List<String> out = new ArrayList<>();
        final String junk = "{\"v\":1,\"counts\":{\"junk_bytes\":9600},\"events\":[],\"events_dropped\":0}";
        for (long t = 1; t <= 120; t++)
            out.addAll(app_trace.watch_step(w, t * S, S, t * S, () -> junk, () -> "up"));
        String s = String.join("\n", out);
        assertTrue("2 minutes of bytes with nothing parsed (115,200 junk bytes) and the trace says: [" + s + "]",
                s.contains("junk") || s.toLowerCase().contains("nothing parsed") || s.toLowerCase().contains("no sentence"));
    }

    // L1-J2  app_trace.java:193-211 (watch_step: counts leave only in the heartbeat) with
    // bluetooth_gnss_service.java:1264-1291 (one watch per service, across links).
    // Scenario: a 5-minute session on a bad link (500 checksum failures), then the link drops
    // (or the person disconnects and reports). The first-event line says one checksum failed;
    // how many is in the counts, which are still waiting for the heartbeat: the session's end
    // writes nothing, a disconnect within 15 minutes of the last heartbeat loses the numbers
    // when the service stops, and with auto-reconnect they are added to the NEXT link's counts.
    @Test
    public void l1_j2_a_sessions_parser_counts_are_written_when_its_link_ends() {
        app_trace.watch w = new app_trace.watch(0);
        final List<String> out = new ArrayList<>();
        final String[] diag = {""};
        for (long t = 1; t <= 330; t++) {
            final boolean up = t <= 300;
            diag[0] = up && t % 10 == 0 ? "{\"v\":1,\"counts\":{\"nmea_ok\":90,\"nmea_checksum\":" + (t == 300 ? 30 : 16) + "},\"events\":[],\"events_dropped\":0}"
                    : "{\"v\":1,\"counts\":{},\"events\":[],\"events_dropped\":0}";
            out.addAll(app_trace.watch_step(w, t * S, up ? S : 0, up ? t * S : 300 * S, () -> diag[0], () -> "up"));
        }
        String s = String.join("\n", out);
        assertTrue("the link ended 30 s ago after ~500 checksum failures; the trace says: [" + s + "]", s.contains("nmea_checksum="));
    }

    // L1-J3  bluetooth_gnss_service.java:1070 (log "start_connecting_thread exception: " +
    // getStackTraceString(e)), stream_conn.java:92/97, MainActivity.java:150 and Log.java:137-146
    // (scrub has no rule for hosts).
    // Scenario: the network source (TCP) or NTRIP with a receiver / base station on the person's
    // own network. args_for_log masks tcp_host, but the connect failure's exception text names
    // it: java.net.UnknownHostException carries the host name, and Android's ConnectException /
    // SocketTimeoutException read "failed to connect to /192.168.1.50 (port 5000) from
    // /192.168.1.23 (port 41234) after 10000ms" (the phone's own address too). The stack goes
    // to the trace as it is. CLAUDE.md: "no host on the person's network".
    @Test
    public void l1_j3_a_failed_network_connect_does_not_name_the_host() throws Exception {
        final String host = "gnss-base.somchai-farm.invalid";
        Exception caught = null;
        try {
            // the real open the service's connect thread runs for the TCP source
            tcp_conn.open(host, 5000, 3000, 3000, c -> {
            }).closer.close();
        } catch (Exception e) {
            caught = e;
        }
        assertNotNull("premise: an unresolvable host fails", caught);
        Log.d("btgnss", "start_connecting_thread exception: " + Log.getStackTraceString(caught));
        // Android's texts for the same failure with an address (libcore IoBridge.connect)
        Log.d("btgnss", "start_connecting_thread exception: " + Log.getStackTraceString(new java.net.ConnectException(
                "failed to connect to /192.168.1.50 (port 5000) from /192.168.1.23 (port 41234) after 10000ms: isConnected failed: ECONNREFUSED (Connection refused)")));
        Log.d("btgnss", "connect() exception: " + Log.getStackTraceString(new java.net.UnknownHostException(
                "Unable to resolve host \"" + host + "\": No address associated with hostname")));
        String s = text();
        assertTrue("premise: the failure is in the trace: " + s, s.contains("start_connecting_thread exception"));
        for (String leak : new String[]{"somchai-farm", "192.168.1.50", "192.168.1.23"})
            assertFalse("\"" + leak + "\" (a host on the person's network) is in the trace:\n" + s, s.contains(leak));
    }

    // L1-J4  MainActivity.java:505 and :516 (Log.d "Logging callback ok: save to: " + uri_str).
    // Scenario: the person picks a folder for the rx log. The tree URI of the folder they chose
    // goes to the trace in full: storage volume id, folder names (often a person's or a
    // client's name). args_for_log and settingLogText mask this very value ("log_bt_rx_log_uri")
    // one line later; this line does not, and Log.scrub has no rule for it. The Activity result
    // cannot run on the JVM, so the test logs the line the handler builds.
    @Test
    public void l1_j4_the_chosen_log_folder_is_not_in_the_trace() throws Exception {
        final String uri_str = "content://com.android.externalstorage.documents/tree/1A2B-3C4D%3ASurveys%2FSomchai%20Farm%20Chiang%20Mai";
        Log.d("btgnss_main", "Logging callback ok: save to: " + uri_str);
        String s = text();
        assertTrue(s, s.contains("Logging callback ok"));
        for (String leak : new String[]{"Somchai", "Chiang", "1A2B-3C4D", "Surveys"})
            assertFalse("the folder the person chose (" + leak + ") is in the trace: " + s, s.contains(leak));
    }

    // L1-J5  bluetooth_gnss_service.java:1564-1577 (args_for_log masks ntrip_user, ref_lat_lon,
    // tcp_host ... but not ntrip_host / ntrip_mountpoint), logged at :230 and Util.java:228;
    // the same host again in ntrip_conn_mgr.java:106, :135 and the "Host:" header of :139.
    // Scenario: OSM mapping / survey users with their own base station: the caster is a box on
    // their network (192.168.x.x, or a home dyndns name), the mountpoint is their own name for
    // it. Both go to the trace at every connect. A public caster's name is harmless and useful,
    // so the fix is the owner's call (e.g. mask private addresses / names not on a known list);
    // as written the rule "no host on the person's network" does not hold for NTRIP.
    @Test
    public void l1_j5_connect_args_do_not_name_a_private_caster() {
        HashMap<String, Object> a = new HashMap<>();
        a.put(bluetooth_gnss_service.NTRIP_ARG_HOST, "somchai-base.dyndns.example");
        a.put(bluetooth_gnss_service.NTRIP_ARG_PORT, "2101");
        a.put(bluetooth_gnss_service.NTRIP_ARG_MOUNTPOINT, "SOMCHAI_FARM_F9P");
        a.put(bluetooth_gnss_service.NTRIP_ARG_USER, "somchai");
        a.put(bluetooth_gnss_service.BT_ARG_TCP_HOST, "192.168.1.50");
        String s = Log.scrub("onStartCommand args: " + bluetooth_gnss_service.args_for_log(a));
        assertFalse("premise: the receiver's host is masked: " + s, s.contains("192.168.1.50"));
        assertFalse("the person's own caster host is in the trace: " + s, s.contains("somchai-base"));
        assertFalse("the person's own mountpoint name is in the trace: " + s, s.contains("SOMCHAI_FARM"));
    }

    // the real service, with the run record's writes recorded instead of going to a file
    public static class svcL extends test_review_ux9.svc9 {
        public List<Boolean> records;

        @Override
        void run_record(boolean session) {
            records.add(session);
        }
    }

    static svcL svc() throws Exception {
        final svcL svc = (svcL) test_review_ux8.svc(svcL.class, bluetooth_gnss_service.SOURCE_BT);
        svc.fg = Collections.synchronizedList(new ArrayList<>());
        svc.wake = Collections.synchronizedList(new ArrayList<>());
        svc.records = Collections.synchronizedList(new ArrayList<>());
        test_review_ux3.set(svc, "m_bdaddr", "");
        return svc;
    }

    // L1-J6  bluetooth_gnss_service.java:1280-1283 (watch_loop: run_record(link_busy())) with
    // :389-392 (link_busy = connecting or connected) and :399-402 (is_auto_reconnecting).
    // Scenario: the largest user group - a tablet as car navigation with auto-reconnect on. The
    // receiver is off (car parked); the service waits 15 s between tries for hours. link_busy()
    // is false between tries, so the minute record says "no session". Android kills the app in
    // that state (overnight, low memory): the next start does NOT write "previous run ended
    // during a session without a stop". On API 30+ Android's exit record still shows; on older
    // devices (Fire OS 7 = Android 9) the trace has nothing: the person's "it stopped
    // reconnecting by itself" has no line. The service's own notification treats this state as
    // a live session (:1415).
    @Test
    public void l1_j6_waiting_to_reconnect_is_a_session_in_the_run_record() throws Exception {
        final svcL svc = svc();
        final Thread waiting = new Thread(() -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                // test over
            }
        }, "auto_reconnect_wait");
        waiting.setDaemon(true);
        waiting.start();
        try {
            test_review_ux3.set(svc, "m_auto_reconnect", true);
            test_review_ux3.set(svc, "m_auto_reconnect_thread", waiting);
            assertTrue("premise: the service is between two auto-reconnect tries", svc.is_auto_reconnecting() && !svc.link_busy());
            svc.start_watch();
            assertTrue("premise: the watch loop writes the record on its first tick",
                    test_review_ux9.wait_until(() -> !svc.records.isEmpty(), 5000));
            assertEquals("the run record while auto-reconnect waits for the receiver (true = a session is live)",
                    Boolean.TRUE, svc.records.get(0));
        } finally {
            svc.stop_watch();
            waiting.interrupt();
        }
    }

    // L1-J7  bluetooth_gnss_service.java:678-681 (close(): m_link_up_ns = 0 but no record) with
    // :766 (run_record(true) at link-up), :1280-1283 (rewritten once a minute) and :2610
    // (run_record(false) only in onDestroy; MainActivity stays bound, so stopService after the
    // person's Disconnect does not destroy the service while the app is on screen).
    // Scenario: the person taps Disconnect (or the link is lost with auto-reconnect off), then
    // within a minute swipes the app away or Android kills it. The record on disk still says
    // session=1, so the next start writes "previous run ended during a session without a stop"
    // - a claim that is false, on the very log the owner reads to decide whether Android killed
    // a live session.
    @Test
    public void l1_j7_the_run_record_is_closed_when_the_session_closes() throws Exception {
        final svcL svc = svc();
        svc.run_record(true); // as on_rfcomm_connected() does at link-up
        svc.close();          // the person's Disconnect
        assertEquals("records written (true = a session is live): " + svc.records, Boolean.FALSE, svc.records.get(svc.records.size() - 1));
    }
}
