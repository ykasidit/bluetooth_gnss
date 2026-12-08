package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Intent;

import org.junit.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;

// Review round 9 (Dec 2026): round 8's changes checked for regressions through the real service
// (the *_guard tests pass on 347ab7c), then one last look at the connect / disconnect /
// reconnect paths (the two UX9-n tests fail on 347ab7c).
public class test_review_ux9 {

    // the real service; startForeground, the notification and the wake lock are recorded
    public static class svc9 extends test_review_ux8.svc8 {
        public List<String> wake;

        @Override
        void link_wake(boolean link_up) {
            wake.add(Thread.currentThread().getName() + ": link_wake(" + link_up + ") closing=" + closing + " link up=" + is_bt_connected()
                    + (link_wake_wanted(link_up, closing) ? " -> hold" : " -> RELEASE"));
        }
    }

    static svc9 svc(String source) throws Exception {
        final svc9 svc = (svc9) test_review_ux8.svc(svc9.class, source);
        svc.fg = Collections.synchronizedList(new ArrayList<>());
        svc.wake = Collections.synchronizedList(new ArrayList<>());
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        return svc;
    }

    static HashMap<String, Object> tcp_args(int port, boolean auto_reconnect) {
        final HashMap<String, Object> args = new HashMap<>();
        args.put(bluetooth_gnss_service.BT_ARG_SOURCE, bluetooth_gnss_service.SOURCE_TCP);
        args.put(bluetooth_gnss_service.BT_ARG_TCP_HOST, "127.0.0.1");
        args.put(bluetooth_gnss_service.BT_ARG_TCP_PORT, port);
        args.put(bluetooth_gnss_service.BT_ARG_RECONNECT, auto_reconnect);
        return args;
    }

    // a local "receiver": counts the links opened to it
    static class receiver implements AutoCloseable {
        final ServerSocket ss = new ServerSocket(0, 4, InetAddress.getLoopbackAddress());
        final List<Socket> peers = Collections.synchronizedList(new ArrayList<>());
        final Thread acc = new Thread(() -> {
            try {
                while (true)
                    peers.add(ss.accept());
            } catch (Exception e) {
                // closed at the end of the test
            }
        });

        receiver() throws Exception {
            acc.start();
        }

        boolean wait_links(int n, long ms) throws Exception {
            return wait_until(() -> peers.size() >= n, ms);
        }

        @Override
        public void close() throws Exception {
            ss.close();
            synchronized (peers) {
                for (Socket s : peers)
                    s.close();
            }
        }
    }

    static boolean wait_until(java.util.function.BooleanSupplier c, long ms) throws Exception {
        final long t0 = System.nanoTime();
        while (!c.getAsBoolean() && System.nanoTime() - t0 < ms * 1_000_000L)
            Thread.sleep(10);
        return c.getAsBoolean();
    }

    // the real onStartCommand with an Intent that carries the args
    static void start(bluetooth_gnss_service svc, HashMap<String, Object> args, int start_id) throws Exception {
        test_review_ux8.intent_args = args;
        try {
            svc.onStartCommand((Intent) test_review_round1.alloc(test_review_ux8.intent_class()), 0, start_id);
        } finally {
            Log.logObserver = null;
        }
    }

    // ---- round 8 regression guards (pass on 347ab7c) ----

    // stop_auto_reconnect_thread now forgets the thread: nothing reads the null badly and
    // auto-reconnect can be started again afterwards
    @Test
    public void auto_reconnect_starts_again_after_a_stop_guard() throws Exception {
        final svc9 svc = svc(bluetooth_gnss_service.SOURCE_TCP);
        try (receiver rx = new receiver()) {
            test_review_ux3.set(svc, "m_auto_reconnect", true);
            svc.closing = true;
            final HashMap<String, Object> args = tcp_args(rx.ss.getLocalPort(), true);
            svc.start_auto_reconnect_thread(args);
            assertTrue("first loop posted its connect", wait_until(() -> !test_review_ux5.posted.isEmpty(), 5000));
            assertTrue(svc.is_auto_reconnecting());
            final Thread first = svc.m_auto_reconnect_thread;
            svc.stop_auto_reconnect_thread();
            assertFalse("not reconnecting after the stop", svc.is_auto_reconnecting());
            svc.stop_auto_reconnect_thread(); // a second stop (onDestroy after Disconnect) is harmless
            first.join(3000);
            assertFalse("the stopped loop ended", first.isAlive());
            test_review_ux5.posted.clear();

            svc.start_auto_reconnect_thread(args);
            assertTrue("the new loop is the current one", svc.is_auto_reconnecting() && svc.m_auto_reconnect_thread != first);
            assertTrue("the new loop posted its connect", wait_until(() -> !test_review_ux5.posted.isEmpty(), 5000));
            test_review_ux5.posted.get(0).run();
            final boolean opened = rx.wait_links(1, 3000);
            svc.stop_auto_reconnect_thread();
            svc.close();
            assertTrue("auto-reconnect connects again after a stop", opened);
        }
    }

    // the connect try an auto-reconnect loop posted to the main thread (it captures its loop), or null
    static Runnable try_of(Thread loop) {
        synchronized (test_review_ux5.posted) {
            for (Runnable r : test_review_ux5.posted) {
                try {
                    if (test_review_ux3.captured(r, "me") == loop)
                        return r;
                } catch (Exception e) {
                    // not that runnable
                }
            }
        }
        return null;
    }

    static String posted_names() {
        final StringBuilder b = new StringBuilder();
        synchronized (test_review_ux5.posted) {
            for (Runnable r : test_review_ux5.posted)
                b.append(r.getClass().getName()).append(' ');
        }
        return b.toString();
    }

    // link lost with auto-reconnect on, between two tries: a new start (Tasker CONNECT, the
    // app) is not "busy"; it opens exactly one link, and the old loop's queued connect does nothing
    @Test
    public void start_between_two_reconnect_tries_is_not_refused_guard() throws Exception {
        final svc9 svc = svc(bluetooth_gnss_service.SOURCE_TCP);
        try (receiver rx = new receiver()) {
            test_review_ux3.set(svc, "m_auto_reconnect", true);
            svc.closing = true; // close() ran for the lost link
            svc.start_auto_reconnect_thread(tcp_args(rx.ss.getLocalPort(), true));
            final Thread first = svc.m_auto_reconnect_thread;
            assertTrue(wait_until(() -> try_of(first) != null, 5000));
            final Runnable old_try = try_of(first);
            test_review_ux5.posted.clear();

            start(svc, tcp_args(rx.ss.getLocalPort(), true), 2);
            assertFalse("the start was taken (closing reset)", svc.closing);
            assertFalse("the start went foreground", svc.fg.isEmpty());
            // the start posts its own runnables (the stop's log line, the live settings) before the
            // new loop's thread posts its try: wait for that try itself, not for a count (R6-C)
            final Thread loop = svc.m_auto_reconnect_thread;
            assertTrue("a new loop runs", loop != null && loop != first);
            assertTrue("the new loop posted its connect: " + posted_names(), wait_until(() -> try_of(loop) != null, 5000));
            final List<Runnable> queued;
            synchronized (test_review_ux5.posted) {
                queued = new ArrayList<>(test_review_ux5.posted);
            }
            queued.add(0, old_try); // the main thread reaches the old loop's try first
            for (Runnable r : queued) {
                try {
                    r.run();
                } catch (RuntimeException ex) {
                    // under load a connect thread's end report is queued too; it reads the
                    // Bluetooth adapter, which the JVM has no stub for, and is not what this checks
                    if (!String.valueOf(ex.getMessage()).contains("not mocked"))
                        throw ex;
                }
            }
            final boolean one = rx.wait_links(1, 3000);
            Thread.sleep(300);
            final int links = rx.peers.size();
            svc.stop_auto_reconnect_thread();
            svc.close();
            assertTrue("the start after a lost link connected", one);
            assertTrue("exactly one link, got " + links, links == 1);
        }
    }

    // a busy start still answers startForegroundService, whatever the intent carries
    @Test
    public void busy_start_with_null_intent_goes_foreground_guard() throws Exception {
        final svc9 svc = svc(bluetooth_gnss_service.SOURCE_BT);
        final test_review_ux8.up_link link = new test_review_ux8.up_link();
        svc.g_rfcomm_mgr = link;
        svc.closing = false;
        svc.updateNotification("Sending location to your apps", "From Garmin GLO 2", "");
        try {
            svc.onStartCommand(null, 0, 2);
        } finally {
            Log.logObserver = null;
        }
        assertTrue("link left alone", link.is_connected() && !svc.closing);
        assertTrue("foreground answered with the notification as shown: " + svc.fg, svc.fg.size() == 1 && svc.fg.get(0).startsWith("Sending location to your apps"));
    }

    // ---- UX9-1 ----
    // bluetooth_gnss_service.java:1034-1056 (start_connecting_thread's catch: reads the
    // service's `closing` / `m_link_lost`, calls link_wake(false), posts set_last_end +
    // updateNotification) with :713-714 (close(): interrupts the connect thread and forgets it)
    // and tcp_conn.java:24 (new InetSocketAddress(host, port): the name lookup, which neither
    // close() nor an interrupt can end).
    // The connect thread's end report is not tied to the session it was started for. Network
    // source with a host NAME while the name lookup hangs (hotspot without internet, slow
    // resolver): "Connecting..." stays, the person taps Disconnect (close() cannot end the
    // lookup; the old thread lives on, forgotten), then Connect - round 8's busy check rightly
    // lets that start through and the new session connects (the network came back, or the host
    // was corrected). Seconds later the old lookup returns: its thread fails on its closed socket
    // and reports as if it were the current session. `closing` is false again (the new start
    // reset it), so the end is not "by the person": the live session's notification becomes
    // "Could not connect | Could not reach ...", that reason is stored for the idle screen's
    // banner, and link_wake(false) releases the live session's wake lock (screen off: Doze
    // delays reading and mocking; nothing takes the lock again until the next link-up).
    // House rule: "A result that arrives after its attempt was stopped or replaced reports
    // nothing."
    // The real service, real onStartCommand, real connect threads and real stream_conn links;
    // the old link's opener blocks the way the name lookup does until the test lets it return.
    @Test
    public void old_connect_thread_ending_late_does_not_report_on_the_new_session() throws Exception {
        final svc9 svc = svc(bluetooth_gnss_service.SOURCE_TCP);
        final CountDownLatch lookup = new CountDownLatch(1);
        try (receiver rx = new receiver()) {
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

            // the person's Disconnect (MainActivity "disconnect")
            svc.stop_auto_reconnect_thread();
            svc.close();
            assertTrue("the old connect thread is still in its lookup", old_thread.isAlive());
            assertFalse("round 8: not busy after Disconnect", svc.link_busy());

            // the person's Connect
            start(svc, tcp_args(port, false), 2);
            assertTrue("the new start was not refused: link opened", rx.wait_links(1, 3000));
            assertTrue("the new session is connected", wait_until(svc::is_bt_connected, 3000));
            Thread.sleep(200);
            bluetooth_gnss_service.g_last_end_reason = "";
            svc.updateNotification("Sending location to your apps", "From Garmin GLO 2", "");
            test_review_ux5.posted.clear();
            svc.notes.clear();
            svc.wake.clear();

            lookup.countDown(); // the old lookup returns
            old_thread.join(5000);
            assertFalse("old connect thread ended", old_thread.isAlive());
            final List<Runnable> queued = new ArrayList<>(test_review_ux5.posted);
            String end_report = null;
            for (Runnable r : queued) {
                try {
                    r.run(); // the main thread runs what the old thread posted
                } catch (RuntimeException e) {
                    // the end-of-session runnable got as far as is_bluetooth_on() (an android.jar
                    // stub); what it goes on to store and show, from the values it captured:
                    if (test_review_ux3.captured(r, "by_user") == null)
                        throw e;
                    end_report = "by_user=" + test_review_ux3.captured(r, "by_user") + " -> set_last_end + updateNotification(\"Could not connect\", \""
                            + test_review_ux7.reason_of(r, bluetooth_gnss_service.SOURCE_TCP) + "\")";
                }
            }
            final boolean still_up = svc.is_bt_connected();
            final List<String> notes = new ArrayList<>(svc.notes), wake = new ArrayList<>(svc.wake);
            final String stored = bluetooth_gnss_service.g_last_end_reason;
            bluetooth_gnss_service.g_last_end_reason = "";
            bluetooth_gnss_service.g_last_end_ts = 0;
            svc.close();
            assertTrue("the new session stayed up", still_up);
            assertTrue("the new session is connected and sending, and the old connect thread's late end reported on it: end-of-session runnable "
                    + end_report + ", notifications " + notes + ", stored end reason \"" + stored + "\", wake lock calls " + wake,
                    end_report == null && notes.isEmpty() && stored.isEmpty() && wake.stream().noneMatch(w -> w.contains("RELEASE")));
        }
    }

    // ---- UX9-2 ----
    // MainActivity.java:466-475 (handleExternalIntent, "bluetooth.DISCONNECT": stop + close()
    // only `if (m_service != null && mBound)`, then stopService) with :777-786 (onStop:
    // unbindService, mBound = false), :767-773 (onStart: bindService, BIND_AUTO_CREATE; mBound
    // becomes true only in onServiceConnected, a later main-thread message) and
    // bluetooth_gnss_service.java:1302-1306 (the notification's "Disconnect" action is a
    // PendingIntent to MainActivity with this action - "the same path Tasker uses").
    // The app in the background with its activity alive is the normal state while navigating:
    // Maps in front, Bluetooth GNSS behind. The person pulls the shade and taps "Disconnect" on
    // our notification (or Tasker sends bluetooth.DISCONNECT). On Android 10+ a stopped activity
    // gets onRestart, onStart, onNewIntent, onResume in one main-thread message (AOSP
    // TransactionExecutorHelper: a NewIntentItem that resumes is preceded by ON_START), so
    // handleExternalIntent runs after bindService() was called and before onServiceConnected:
    // mBound is false. The handler therefore skips stop_auto_reconnect_thread() and close(), and
    // its stopService() cannot destroy a service that the activity's own BIND_AUTO_CREATE
    // binding keeps alive. Nothing was disconnected: the app comes to the front showing
    // "Connected", the receiver link is up and location is still mocked. The session then ends
    // without a word when the person leaves the app again (the service is no longer "started":
    // the unbind in onStop destroys it). The Android ordering is read from AOSP, not run on a
    // phone; with the activity in front (bound) or not alive (no binding yet) the path works.
    // MainActivity cannot be made on the JVM (FlutterActivity's static init), so the test reads
    // what the handler does to the service in that state from its source and applies it to the
    // real service: a live session, the activity restarted and not yet bound.
    @Test
    public void notification_disconnect_with_the_app_in_the_background_disconnects() throws Exception {
        final String src = new String(Files.readAllBytes(Paths.get("src/main/java/com/clearevo/bluetooth_gnss/MainActivity.java")), StandardCharsets.UTF_8);
        final int at = src.indexOf("\"bluetooth.DISCONNECT\".equals(action)");
        assertTrue("the DISCONNECT branch of handleExternalIntent", at > 0);
        final String branch = src.substring(at, src.indexOf("intent.setAction(null)", at));
        assertTrue("the branch closes the service", branch.contains(".close()"));
        // the service is reached while unbound only through the running instance
        final boolean reaches_unbound = branch.contains("curInstance") || branch.contains("state_source");

        final svc9 svc = svc(bluetooth_gnss_service.SOURCE_BT);
        final test_review_ux8.up_link link = new test_review_ux8.up_link();
        svc.g_rfcomm_mgr = link;
        svc.closing = false;
        bluetooth_gnss_service.curInstance = svc;
        try {
            final boolean mBound = false; // onStop cleared it; onServiceConnected has not run yet
            final bluetooth_gnss_service m_service = svc; // the activity still holds it from before
            final bluetooth_gnss_service target = mBound ? m_service : (reaches_unbound ? bluetooth_gnss_service.curInstance : null);
            if (target != null) {
                target.stop_auto_reconnect_thread();
                target.close();
            }
            // stopService(): the activity's binding (onStart) keeps this instance, no onDestroy
            assertFalse("Disconnect tapped on the notification with the app in the background (activity restarted, not yet bound): the handler did not touch the service - "
                    + "receiver link up=" + link.is_connected() + ", is_bt_connected=" + svc.is_bt_connected() + ", closing=" + svc.closing
                    + "; MainActivity's DISCONNECT branch closes only `if (m_service != null && mBound)` and stopService() cannot destroy a service the activity has just bound",
                    svc.is_bt_connected() || !svc.closing);
        } finally {
            bluetooth_gnss_service.curInstance = null;
            svc.close();
        }
    }
}
