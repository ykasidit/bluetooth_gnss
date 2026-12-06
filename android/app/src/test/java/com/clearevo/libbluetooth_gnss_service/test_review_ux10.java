package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CountDownLatch;

// Review round 10 (Dec 2026): round 9's two changes (m_link_gen, DISCONNECT through
// curInstance) checked for regressions. No regression found; one gap left in UX9-1's fix.
public class test_review_ux10 {

    // the real service; a hook runs inside the real onStartCommand, at its "args" log line
    // (after the start reset `closing` / `m_link_lost`, before connect() makes the new link)
    public static class svc10 extends test_review_ux9.svc9 {
        public volatile Runnable at_args_line;

        @Override
        public void onLog(Date d, String level, String tag, String msg) {
            final Runnable r = at_args_line;
            if (r != null && msg != null && msg.startsWith("onStartCommand args:")) {
                at_args_line = null;
                r.run();
            }
        }
    }

    // ---- UX10-1 ----
    // bluetooth_gnss_service.java:196-198 (onStartCommand: closing = false; m_link_lost = false)
    // and :289-290 (connect(): the same reset) run BEFORE :1022 (start_connecting_thread:
    // ++m_link_gen), with the args parse, prepare_log_output_streams() (:250, creates the rx/csv
    // log files) and get_bd_map() / stream_link() in between; :1040 (the old thread's
    // `gen != m_link_gen` check) then :1045-1046 (it reads `closing` / `m_link_lost`).
    // Round 9's generation is bumped later than the flags it protects are reset. An old connect
    // thread (the hung name lookup of UX9-1, after the person's Disconnect) that ends while the
    // new start is between those lines still sees its own generation, reads closing == false
    // and reports "not by the person" on the new session: link_wake(false), a stored end reason
    // and a "Could not connect" notification for the session that is just starting.
    // Narrow (the lookup must return inside that window: milliseconds, more with rx logging
    // on), and the next link-up clears it; not a regression, the remainder of UX9-1.
    // The real service and the real onStartCommand; the old lookup returns at the start's own
    // "onStartCommand args:" log line.
    @Test
    public void old_connect_thread_ending_while_the_new_start_runs_does_not_report() throws Exception {
        final svc10 svc = (svc10) test_review_ux8.svc(svc10.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.fg = Collections.synchronizedList(new ArrayList<>());
        svc.wake = Collections.synchronizedList(new ArrayList<>());
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        final CountDownLatch lookup = new CountDownLatch(1);
        try (test_review_ux9.receiver rx = new test_review_ux9.receiver()) {
            final int port = rx.ss.getLocalPort();
            final stream_conn old_link = new stream_conn(bluetooth_gnss_service.SOURCE_TCP, on -> {
                final Socket s = new Socket();
                on.accept(s);
                boolean done = false;
                while (!done) { // InetAddress.getByName: not interruptible, not closable
                    try {
                        lookup.await();
                        done = true;
                    } catch (InterruptedException e) {
                        // as the lookup: goes on
                    }
                }
                s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1000); // "Socket is closed"
                return new stream_conn.pair(s.getInputStream(), s.getOutputStream(), s);
            }, svc, (buf, n, hint) -> "");
            svc.g_rfcomm_mgr = old_link;
            svc.closing = false;
            svc.start_connecting_thread(old_link);
            final Thread old_thread = svc.m_connect_thread;
            old_thread.setName("old connect thread");
            Thread.sleep(200);

            // the person's Disconnect
            svc.stop_auto_reconnect_thread();
            svc.close();
            assertTrue("the old connect thread is still in its lookup", old_thread.isAlive());
            bluetooth_gnss_service.g_last_end_reason = "";
            test_review_ux5.posted.clear();
            svc.notes.clear();
            svc.wake.clear();

            // the person's Connect; the old lookup returns while this start is being read
            final boolean[] hook_ran = {false};
            final int[] gen_at_hook = {-1};
            svc.at_args_line = () -> {
                hook_ran[0] = true;
                gen_at_hook[0] = svc.m_link_gen;
                lookup.countDown();
                try {
                    old_thread.join(5000);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            };
            final int gen_before = svc.m_link_gen;
            test_review_ux9.start(svc, test_review_ux9.tcp_args(port, false), 2);
            assertTrue("the hook ran inside onStartCommand", hook_ran[0]);
            assertFalse("old connect thread ended", old_thread.isAlive());
            assertTrue("the new start opened its link", rx.wait_links(1, 3000));
            assertTrue("the new session is connected", test_review_ux9.wait_until(svc::is_bt_connected, 3000));

            String end_report = null;
            for (Runnable r : new ArrayList<>(test_review_ux5.posted)) {
                final Object by_user = test_review_ux3.captured(r, "by_user");
                if (by_user != null)
                    end_report = "by_user=" + by_user + " -> set_last_end + updateNotification(\"Could not connect\", \""
                            + test_review_ux7.reason_of(r, bluetooth_gnss_service.SOURCE_TCP) + "\")";
            }
            final List<String> old_wake = new ArrayList<>();
            for (String w : new ArrayList<>(svc.wake))
                if (w.startsWith("old connect thread"))
                    old_wake.add(w);
            final int gen_after = svc.m_link_gen;
            bluetooth_gnss_service.g_last_end_reason = "";
            bluetooth_gnss_service.g_last_end_ts = 0;
            svc.close();
            assertTrue("the person's Disconnect then Connect: the old connect thread ended while the new start was running (m_link_gen " + gen_before
                    + " before the start, " + gen_at_hook[0] + " when the old thread ended, " + gen_after + " after: closing was already reset, the generation not yet bumped)"
                    + " and it reported on the new session: end-of-session runnable " + end_report + ", wake lock calls " + old_wake,
                    end_report == null && old_wake.isEmpty());
        }
    }
}
