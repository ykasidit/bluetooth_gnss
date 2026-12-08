package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.After;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Review round R4, reviewer C: the Java service over days to months. Each test failed on the
 * base (5269678) for the reason its comment gives; the *_guard tests pass on it.
 */
public class test_review_r4c {

    static final int UNTIL_CLOSED = 0, WEDGED = 1, OK = 2;

    // a receiver link whose connect() behaves as chosen
    static final class fake_link implements gnss_link {
        final rfcomm_conn_callbacks cb;
        final int mode;
        final CountDownLatch closed = new CountDownLatch(1), release = new CountDownLatch(1);
        final AtomicInteger closes = new AtomicInteger();
        volatile boolean up, returned;

        fake_link(rfcomm_conn_callbacks cb, int mode) {
            this.cb = cb;
            this.mode = mode;
        }

        static void await(CountDownLatch l) {
            while (true) {
                try {
                    l.await();
                    return;
                } catch (InterruptedException e) {
                    // a blocked BluetoothSocket.connect() does not see an interrupt
                }
            }
        }

        @Override
        public void connect() throws Exception {
            try {
                if (mode == UNTIL_CLOSED) {
                    await(closed); // Android: only closing the socket ends a blocked connect()
                    throw new IOException("read failed, socket might closed or timeout, read ret: -1");
                }
                if (mode == WEDGED) {
                    await(release); // not even close() ends it; much later it returns
                    return;
                }
                up = true;
                cb.on_rfcomm_connected();
            } finally {
                returned = true;
            }
        }

        @Override
        public boolean is_connected() {
            return up && closed.getCount() > 0;
        }

        @Override
        public boolean is_conn_state_watcher_alive() {
            return is_connected();
        }

        @Override
        public void add_send_buffer(byte[] buffer) {
        }

        @Override
        public void close() {
            closes.incrementAndGet();
            closed.countDown();
        }
    }

    // the real service; each link it opens is a fake_link: the first as chosen, the rest connect
    public static class svc_hang extends test_review_ux9.svc9 {
        public List<fake_link> links;
        public volatile int first_mode;

        @Override
        gnss_link stream_link(String source, Map<String, Object> args, Context ctx) {
            final fake_link l = new fake_link(this, links.isEmpty() ? first_mode : OK);
            links.add(l);
            return l;
        }
    }

    volatile Thread pump;

    static svc_hang svc(int first_mode) throws Exception {
        final svc_hang svc = (svc_hang) test_review_ux8.svc(svc_hang.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.fg = Collections.synchronizedList(new ArrayList<>());
        svc.wake = Collections.synchronizedList(new ArrayList<>());
        svc.links = Collections.synchronizedList(new ArrayList<>());
        svc.first_mode = first_mode;
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        test_review_ux3.set(svc, "m_reconnect_ms_test", 100L);
        try {
            test_review_ux3.set(svc, "m_connect_give_up_ms_test", 400L);
        } catch (Throwable tr) {
            // the base has no bound to shorten: the tests then fail on what they assert
        }
        return svc;
    }

    // the main thread: runs what the service posts, in order
    void start_pump() {
        final Thread t = new Thread(() -> {
            while (pump == Thread.currentThread()) {
                Runnable r = null;
                synchronized (test_review_ux5.posted) {
                    if (!test_review_ux5.posted.isEmpty())
                        r = test_review_ux5.posted.remove(0);
                }
                try {
                    if (r != null)
                        r.run();
                    else
                        Thread.sleep(5);
                } catch (Throwable tr) {
                    // a posted runnable that needs a phone
                }
            }
        }, "r4c_main");
        pump = t;
        t.start();
    }

    @After
    public void stop_pump() throws Exception {
        final Thread t = pump;
        pump = null;
        if (t != null)
            t.join(3000);
        test_review_ux6.on_connect = null;
        Log.logObserver = null;
    }

    static HashMap<String, Object> args(boolean auto) {
        return test_review_ux9.tcp_args(1, auto);
    }

    // ---- R4-C1 ----
    // rfcomm_conn_mgr.java:263 (m_bluetooth_socket.connect(), no bound of ours) with
    // bluetooth_gnss_service.java:751-753 (is_trying_bt_connect: the connect thread is alive) and
    // :935 (auto-reconnect: "if (!is_bt_connected() && !is_trying_bt_connect())").
    // A connect() that does not return (receiver switched off at the edge of range while the
    // RFCOMM connect is in flight, a wedged Bluetooth stack) keeps its connect thread alive, so
    // every later auto-reconnect pass sees "trying" and posts nothing: reconnects stop for good,
    // the notification stays on "Connecting..." and no position reaches the apps until the
    // person notices. Nothing closes the socket, which is the one thing that ends such a call.
    // The real service, its real auto-reconnect loop and connect thread; the link is a fake.
    @Test
    public void a_connect_that_never_returns_does_not_end_auto_reconnect() throws Exception {
        final svc_hang svc = svc(UNTIL_CLOSED);
        test_review_ux3.set(svc, "m_auto_reconnect", true);
        start_pump();
        svc.start_auto_reconnect_thread(args(true));
        try {
            assertTrue("the first try started", test_review_ux9.wait_until(() -> svc.links.size() >= 1, 5000));
            final fake_link first = svc.links.get(0);
            final boolean again = test_review_ux9.wait_until(() -> svc.links.size() >= 2 && svc.links.get(1).is_connected(), 5000);
            assertTrue("the first connect() never returned and 5 s (50 reconnect passes, 12 bounds) later the service made "
                    + svc.links.size() + " tries in all; the hung try's link was closed " + first.closes.get() + " times", again);
            assertTrue("the hung socket was closed, which ended its connect()", first.closes.get() >= 1
                    && test_review_ux9.wait_until(() -> first.returned, 3000));
            assertTrue("the service is connected through the second link", svc.is_bt_connected());
            assertEquals("the new link was left alone", 0, svc.links.get(1).closes.get());
            assertTrue("the failed try was shown as one: " + svc.notes, svc.notes.toString().contains("Could not connect"));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    // As above with a stack so wedged that closing does not end the call either: the try is
    // forgotten, a new one connects, and when the old connect() returns much later (as a
    // success) it must not touch the session that is running: no "connected" of its own, no
    // end reason, no notification, the live link not closed.
    @Test
    public void a_wedged_connect_that_returns_late_reports_nothing() throws Exception {
        final svc_hang svc = svc(WEDGED);
        test_review_ux3.set(svc, "m_auto_reconnect", true);
        start_pump();
        svc.start_auto_reconnect_thread(args(true));
        try {
            final boolean again = test_review_ux9.wait_until(() -> svc.links.size() >= 2 && svc.links.get(1).is_connected(), 5000);
            assertTrue("the first connect() is wedged and 5 s later the service made " + svc.links.size() + " tries in all", again);
            final fake_link first = svc.links.get(0), second = svc.links.get(1);
            Thread.sleep(300); // what the new link posted has run
            final int notes = svc.notes.size();
            final long up = svc.m_link_up_ns;
            assertTrue("link up", up != 0);

            first.release.countDown(); // the old connect() returns at last
            assertTrue(test_review_ux9.wait_until(() -> first.returned, 3000));
            Thread.sleep(500);
            assertTrue("the running session's link is still up", second.is_connected() && svc.is_bt_connected());
            assertEquals("no notification from the forgotten try: " + svc.notes, notes, svc.notes.size());
            assertEquals("the running link's clock was not restarted", up, svc.m_link_up_ns);
            assertEquals(0, second.closes.get());
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    // Without auto-reconnect the same connect() left the app on "Connecting..." until the
    // person tapped Disconnect: every wait is bounded. The service's own 1 s watch loop ends
    // the try as a failed connect.
    @Test
    public void a_connect_that_never_returns_ends_as_could_not_connect() throws Exception {
        final svc_hang svc = svc(UNTIL_CLOSED);
        start_pump();
        svc.start_watch();
        try {
            svc.connect(args(false));
            assertTrue("the try started", test_review_ux9.wait_until(() -> svc.links.size() == 1 && svc.is_trying_bt_connect(), 3000));
            final boolean ended = test_review_ux9.wait_until(() -> !svc.is_trying_bt_connect(), 6000);
            assertTrue("6 s (15 bounds) after a connect() that never returns the service is still connecting; notifications: " + svc.notes, ended);
            // connect_give_up forgets the thread first and posts the notification after: wait for it (R8-C3)
            assertTrue("shown as a failed connect: " + svc.notes, test_review_ux9.wait_until(() -> {
                synchronized (svc.notes) {
                    return !svc.notes.isEmpty() && svc.notes.get(svc.notes.size() - 1).startsWith("Could not connect");
                }
            }, 3000));
            assertTrue("its socket was closed", test_review_ux9.wait_until(() -> svc.links.get(0).closes.get() >= 1, 3000));
            assertEquals("no second try without auto-reconnect", 1, svc.links.size());
        } finally {
            svc.stop_watch();
            svc.close();
        }
    }

    // a try that ends by itself inside the bound is never given up (guard: passes on the base)
    @Test
    public void a_connect_inside_the_bound_is_left_alone_guard() throws Exception {
        final svc_hang svc = svc(OK);
        test_review_ux3.set(svc, "m_auto_reconnect", true);
        start_pump();
        svc.start_auto_reconnect_thread(args(true));
        try {
            assertTrue(test_review_ux9.wait_until(() -> svc.links.size() >= 1 && svc.links.get(0).is_connected(), 5000));
            Thread.sleep(1500); // several bounds and passes
            assertEquals("one link, kept", 1, svc.links.size());
            assertEquals(0, svc.links.get(0).closes.get());
            assertFalse(svc.notes.toString(), svc.notes.toString().contains("Could not connect"));
        } finally {
            svc.stop_auto_reconnect_thread();
            svc.close();
        }
    }

    // ---- R4-C2 ----
    // Util.java:209-217 (save_connect_args: new FileWriter(file) truncates last_connect_dev.json,
    // then writes it, no sync). Boot autostart (Autostart.java:44), Tasker CONNECT / tasker.MOCK
    // (MainActivity.java:552, StartConnectionReceiver.java:51) and update_saved_args read that
    // file. A kill or a power cut between the truncate and the write reaching the disk (a car
    // tablet at ignition off, within the file system's write-back delay of a Connect tap or an
    // alarm setting change) leaves it empty or cut: load returns null or throws, so every later
    // boot and Tasker start does nothing until the person connects from the app again.
    // A reader stands for that instant: whenever it looks, the file must be a whole map.
    @Test
    public void saved_connect_args_are_whole_at_every_instant() throws Exception {
        final test_review_log13.dirs_context ctx = (test_review_log13.dirs_context) test_review_round1.alloc(test_review_log13.dirs_context.class);
        ctx.files = java.nio.file.Files.createTempDirectory("r4c_args").toFile();
        final HashMap<String, Object> a = new HashMap<>();
        final StringBuilder big = new StringBuilder();
        for (int i = 0; i < 2000; i++)
            big.append("0123456789");
        for (int i = 0; i < 40; i++)
            a.put("key" + i, big.toString()); // 800 KB: many write calls per save
        a.put("autostart", true);
        com.clearevo.bluetooth_gnss.Util.save_connect_args(ctx, a);
        final AtomicInteger looks = new AtomicInteger(), bad = new AtomicInteger();
        final String[] first_bad = {null};
        final java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean(false);
        final Thread reader = new Thread(() -> {
            while (!stop.get()) {
                String why = null;
                try {
                    final HashMap<String, Object> got = com.clearevo.bluetooth_gnss.Util.load_last_connect_args(ctx);
                    if (got == null)
                        why = "empty file (load returned null)";
                    else if (got.size() != a.size())
                        why = got.size() + " of " + a.size() + " keys";
                } catch (Throwable tr) {
                    why = tr.getClass().getSimpleName();
                }
                looks.incrementAndGet();
                if (why != null && bad.getAndIncrement() == 0)
                    first_bad[0] = why;
            }
        });
        reader.start();
        int left;
        try {
            for (int i = 0; i < 200; i++)
                com.clearevo.bluetooth_gnss.Util.save_connect_args(ctx, a);
        } finally {
            stop.set(true);
            reader.join(10000);
            final java.io.File[] fs = ctx.files.listFiles();
            left = fs == null ? 0 : fs.length;
            if (fs != null)
                for (java.io.File f : fs)
                    f.delete();
            ctx.files.delete();
        }
        assertEquals("during 200 saves the file was looked at " + looks.get() + " times and was not a whole args map " + bad.get()
                + " times (first: " + first_bad[0] + ")", 0, bad.get());
        assertEquals("only the args file is left in the folder", 1, left);
    }

    // rfcomm_conn_mgr.java:263-266: the real manager over a fake BluetoothSocket whose connect()
    // returns only after close() ran (Disconnect, or the watchdog, while the stack was slow) and
    // then reports success: the manager told the service "connected" for a link it had closed
    // (the session clock, wake lock and "Connected" notification of a newer session).
    @Test
    public void a_classic_connect_that_returns_after_close_is_not_a_link() throws Exception {
        final test_review_ux6.counting_cb cb = new test_review_ux6.counting_cb();
        final rfcomm_conn_mgr m = test_review_ux7.classic(cb);
        final CountDownLatch in_connect = new CountDownLatch(1), go = new CountDownLatch(1);
        test_review_ux6.on_connect = () -> {
            in_connect.countDown();
            fake_link.await(go);
        };
        final Throwable[] thrown = {null};
        final Thread t = new Thread(() -> {
            try {
                m.connect();
            } catch (Throwable tr) {
                thrown[0] = tr;
            }
        });
        t.start();
        assertTrue(in_connect.await(3, java.util.concurrent.TimeUnit.SECONDS));
        m.close();
        go.countDown();
        t.join(5000);
        assertFalse("connect() returned", t.isAlive());
        assertEquals("a manager closed while connecting reported a link " + cb.connected.get() + " times", 0, cb.connected.get());
        assertTrue("and connect() failed: " + thrown[0], thrown[0] != null);
    }
}
