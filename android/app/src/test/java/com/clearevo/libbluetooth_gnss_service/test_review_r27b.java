package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Review round R27, reviewer B: the Bluetooth Classic connect sequence as ONE table. The real
 * service (start, auto-reconnect loop, connect thread, close, watchdog give-up, onDestroy) over
 * the real rfcomm_conn_mgr and a fake BluetoothSocket. Each cell = something (the person's
 * Disconnect, onDestroy, the connect watchdog's give-up, the receiver dropping the link, a second
 * start) landing at one step of connect(), on a first connect and on an auto-reconnect try that
 * follows a lost link (recording and caster kept). Every cell is checked for: told connected at
 * most once and its end handled, one end reported, wake lock, the notification's last text, the
 * recording's segment and markers, the kept caster, and no thread left.
 *
 * Cells that failed before their fix:
 * R27-B1 a close() at "out" (and a slow close during a give-up): the writer thread started
 *        after close() had run was never closed (close() runs once).
 * R27-B2 the person's stop / onDestroy at pre_cb, in_cb, post_cb: the service still took the
 *        link as up and posted "Connected" and the chosen app after the stop.
 * R27-B3 the watchdog's give-up at pre_cb, in_cb, post_cb: told connected with no link and no
 *        end to come (wake lock held, "Connected" for good; on a reconnect try the caster and
 *        the recording taken back). Now one of the two wins; both outcomes are judged.
 * R28-B1 the person's Disconnect then Connect at once, at pre_cb, in_cb, post_cb: `closing` was
 *        the new session's by then, so the stopped try was told connected / took the wake lock /
 *        posted "Connected" and the chosen app while the new session was still connecting.
 */
public class test_review_r27b {

    static final String[] STEPS = {"create", "in_connect", "after_connect", "in", "out", "sleep", "slow", "pre_cb", "in_cb", "post_cb", "after"};
    static final String[] EVENTS = {"user", "destroy", "giveup", "drop", "start"};
    // R28-B: "restart" = the person's Disconnect, then Connect at once (the new try is held in its
    // connect while the stopped one runs on); "giveup_start" = the watchdog's give-up, then a start
    // (Tasker CONNECT: not busy, the given-up thread is forgotten); "giveup2" = two give-ups in a
    // row (the next try hangs too) with the first try's thread still at its step
    static final String[] EVENTS_R28 = {"restart", "giveup_start", "giveup2"};
    // R29-B (guards, no cell failed): "connect2" = two connects queued by the auto-reconnect loop
    // run beside the try (a main-thread stall, R5-C1); "start2" = a Tasker CONNECT and a second
    // tap beside the try. Neither may make the live try stale: it must still be told connected,
    // take the wake lock, show "Connected" and take the kept recording and caster back.
    static final String[] EVENTS_R29 = {"connect2", "start2"};
    static final String LABEL = "127.0.0.1:1"; // dev_label() of the test's source

    // one cell runs at a time
    static final class cell {
        String step, ev;
        boolean reconnect;
        svc_t svc;
        volatile boolean armed, away, hold, held;
        volatile String premise = "";
        final CountDownLatch hold_new = new CountDownLatch(1);
        final AtomicBoolean fired = new AtomicBoolean(false);
        volatile Thread try_thread;
        final CountDownLatch done = new CountDownLatch(1), in_close = new CountDownLatch(1), release = new CountDownLatch(1);
        final AtomicInteger told = new AtomicInteger(), ends = new AtomicInteger();
        Runnable event;
    }

    static volatile cell cur;

    public static class svc_t extends test_review_r25b.svc_bt {
        public volatile boolean wake;
        public AtomicInteger opened;

        @Override
        public void on_rfcomm_connected() {
            final cell c = cur;
            final boolean mine = c != null && c.armed && Thread.currentThread() == c.try_thread;
            at("pre_cb");
            final long came = m_link_came_ns;
            super.on_rfcomm_connected();
            if (mine && m_link_came_ns != came)
                c.told.incrementAndGet(); // the service took it as a link that is up
            at("post_cb");
        }

        @Override
        boolean app_in_front() {
            return true;
        }

        @Override
        void open_app(String pkg, boolean now) {
            opened.incrementAndGet();
        }

        @Override
        void link_wake(boolean link_up) {
            if (link_up)
                at("in_cb");
            if (link_up && link_stale(CONNECT_TRY.get()))
                return; // as the real one: a stopped try takes nothing
            wake = link_wake_wanted(link_up, closing); // as the real one: held or released
        }
    }

    // ---- the main thread: what the service posts, in order; events are put at its head ----

    volatile Thread pump;
    final AtomicBoolean pump_busy = new AtomicBoolean(false);

    void start_pump() {
        final Thread t = new Thread(() -> {
            while (pump == Thread.currentThread()) {
                Runnable r = null;
                synchronized (test_review_ux5.posted) {
                    if (!test_review_ux5.posted.isEmpty()) {
                        r = test_review_ux5.posted.remove(0);
                        pump_busy.set(true);
                    }
                }
                try {
                    if (r != null)
                        run_posted(r);
                    else
                        Thread.sleep(1);
                } catch (Throwable tr) {
                    // a posted runnable that needs a phone
                } finally {
                    pump_busy.set(false);
                }
            }
        }, "r27b_main");
        pump = t;
        t.start();
    }

    // the connect thread's end report calls rfcomm_conn_mgr.is_bluetooth_on() (an android stub on a
    // JVM): run here as the real runnable does, from what it captured
    static void run_posted(Runnable r) throws Exception {
        final Object by_user = test_review_ux3.captured(r, "by_user");
        final cell c = cur;
        if (by_user == null || c == null) {
            r.run();
            return;
        }
        final Exception e = (Exception) test_review_ux3.captured(r, "e");
        final AtomicBoolean connected = (AtomicBoolean) test_review_ux3.captured(r, "connected");
        final String reason = bluetooth_gnss_service.end_reason_for(bluetooth_gnss_service.SOURCE_TCP, (Boolean) by_user, connected.get(), true, LABEL, e);
        if (reason == null) {
            c.svc.updateNotification("Disconnected", LABEL, "");
        } else {
            bluetooth_gnss_service.set_last_end(reason);
            c.svc.updateNotification(connected.get() ? "Disconnected" : "Could not connect", reason, "");
        }
    }

    boolean main_idle() {
        synchronized (test_review_ux5.posted) {
            return test_review_ux5.posted.isEmpty() && !pump_busy.get();
        }
    }

    void on_main(Runnable r) throws Exception {
        final CountDownLatch l = new CountDownLatch(1);
        test_review_ux5.posted.add(() -> {
            try {
                r.run();
            } finally {
                l.countDown();
            }
        });
        assertTrue("the main thread ran it", l.await(15, TimeUnit.SECONDS));
    }

    // waits through an interrupt (close() interrupts the connect thread) and leaves it set, as it
    // would be for the code that runs at that step
    static void await_quiet(CountDownLatch l, long ms) {
        boolean intr = false;
        final long end = System.nanoTime() + ms * 1_000_000L;
        while (true) {
            try {
                final long left = end - System.nanoTime();
                if (left <= 0 || l.await(left, TimeUnit.NANOSECONDS))
                    break;
            } catch (InterruptedException e) {
                intr = true;
            }
        }
        if (intr)
            Thread.currentThread().interrupt();
    }

    // the connect thread sits in connect()'s 100 ms writer check
    static boolean in_sleep(Thread t) {
        boolean sleep = false;
        for (StackTraceElement e : t.getStackTrace()) {
            if (e.getClassName().equals("java.lang.Thread") && e.getMethodName().startsWith("sleep"))
                sleep = true;
            else if (e.getClassName().endsWith(".rfcomm_conn_mgr") && e.getMethodName().equals("connect"))
                return sleep;
            else if (!e.getClassName().startsWith("java.") && !e.getClassName().startsWith("jdk."))
                return false;
        }
        return false;
    }

    // a step of connect() on the try under test
    static void at(String where) {
        final cell c = cur;
        if (c == null || !c.armed)
            return;
        if (where.equals("create") && c.try_thread == null)
            c.try_thread = Thread.currentThread();
        if (Thread.currentThread() != c.try_thread)
            return;
        if (where.equals("out") && c.step.equals("sleep")) {
            if (!c.fired.compareAndSet(false, true))
                return;
            final Thread me = c.try_thread;
            test_review_ux5.posted.add(0, () -> {
                try {
                    final long t0 = System.nanoTime();
                    while (!in_sleep(me) && me.isAlive() && System.nanoTime() - t0 < 2_000_000_000L)
                        Thread.onSpinWait();
                    c.event.run();
                } finally {
                    c.done.countDown();
                }
            });
            return;
        }
        if (where.equals("out") && c.step.equals("slow")) {
            if (!c.fired.compareAndSet(false, true))
                return;
            // a Bluetooth stack that takes its time to close: still inside when connect() goes on (R26-B1)
            test_review_ux6.close_hook = () -> {
                c.in_close.countDown();
                try {
                    c.release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    // released
                }
            };
            test_review_ux5.posted.add(0, () -> {
                try {
                    c.event.run();
                } finally {
                    c.done.countDown();
                }
            });
            await_quiet(c.in_close, 5000);
            return;
        }
        if (!where.equals(c.step) || !c.fired.compareAndSet(false, true))
            return;
        test_review_ux5.posted.add(0, () -> {
            try {
                c.event.run();
            } finally {
                c.done.countDown();
            }
        });
        await_quiet(c.done, 10_000);
    }

    File dir;
    PrintStream out0;

    @Before
    public void open() throws Exception {
        dir = Files.createTempDirectory("r27b").toFile();
        out0 = System.out;
        System.setOut(new PrintStream(new ByteArrayOutputStream(), true, "UTF-8"));
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        reset_hooks();
    }

    static void reset_hooks() {
        cur = null;
        test_review_ux6.out_hook = null;
        test_review_ux6.on_connect = null;
        test_review_ux6.close_hook = null;
        test_review_ux6.step_hook = null;
    }

    @After
    public void close() throws Exception {
        final Thread t = pump;
        pump = null;
        if (t != null)
            t.join(3000);
        reset_hooks();
        System.setOut(out0);
        Log.logObserver = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        wipe(dir);
    }

    static void wipe(File d) {
        final File[] fs = d.listFiles();
        if (fs != null) {
            for (File f : fs) {
                if (f.isDirectory())
                    wipe(f);
                else
                    f.delete();
            }
        }
        d.delete();
    }

    static Object get(Object o, String field) throws Exception {
        final Field f = bluetooth_gnss_service.class.getDeclaredField(field);
        f.setAccessible(true);
        return f.get(o);
    }

    svc_t svc(File d) throws Exception {
        final svc_t svc = (svc_t) test_review_ux8.svc(svc_t.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.links = new AtomicInteger();
        svc.ntrip_closed = new AtomicInteger();
        svc.opened = new AtomicInteger();
        svc.logfile_folder = d;
        svc.logfile_trace = new File(d, "app_trace.txt");
        svc.log_name_sdf = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US);
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        test_review_ux3.set(svc, "m_reconnect_ms_test", 50L);
        test_review_ux3.set(svc, "m_created_ns", System.nanoTime());
        return svc;
    }

    static HashMap<String, Object> args(boolean reconnect) {
        final HashMap<String, Object> a = test_review_ux9.tcp_args(1, reconnect);
        a.put(bluetooth_gnss_service.BT_ARG_LOG_BT_RX_URI, "x");
        a.put(track_writers.ARG[0], true);
        a.put(track_files.ARG_NMEA, true);
        a.put(connect_reach.ARG_OPEN_APP, "com.example.maps");
        return a;
    }

    static int count(File d, String what) throws Exception {
        int n = 0;
        final File[] fs = d.listFiles();
        if (fs == null)
            return 0;
        for (File f : fs) {
            if (!f.isFile() || !f.getName().endsWith("_rx.txt"))
                continue;
            final String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.ISO_8859_1);
            for (int i = s.indexOf(what); i >= 0; i = s.indexOf(what, i + 1))
                n++;
        }
        return n;
    }

    static String last(List<String> l) {
        synchronized (l) {
            return l.isEmpty() ? "" : l.get(l.size() - 1);
        }
    }

    static int ends(List<String> l, int from) {
        int n = 0;
        synchronized (l) {
            for (int i = from; i < l.size(); i++) {
                final String s = l.get(i);
                if (s.startsWith("Disconnected") || s.startsWith("Could not connect") || s.startsWith("Not connected"))
                    n++;
            }
        }
        return n;
    }

    static Set<Thread> live() {
        final Set<Thread> s = new HashSet<>();
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.isAlive())
                s.add(t);
        }
        return s;
    }

    static boolean named_alive(String name) {
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.isAlive() && name.equals(t.getName()))
                return true;
        }
        return false;
    }

    // one cell; returns what is wrong with it ("" = nothing)
    String run_cell(boolean reconnect, String step, String ev) throws Exception {
        final File d = new File(dir, (reconnect ? "b_" : "a_") + step + "_" + ev);
        d.mkdirs();
        final StringBuilder bad = new StringBuilder();
        final Set<Thread> before = live();
        Log.repeat_clear();
        bluetooth_gnss_service.set_last_end(null);
        final cell c = new cell();
        c.step = step;
        c.ev = ev;
        c.reconnect = reconnect;
        c.svc = svc(d);
        final svc_t svc = c.svc;
        final HashMap<String, Object> a = args(reconnect);
        final int[] notes0 = {0}, opened0 = {0};
        final String[] reason0 = {""};
        final Runnable body;
        switch (ev) {
        case "user":
            body = () -> test_review_r25b.disconnect(svc);
            break;
        case "destroy":
            body = svc::onDestroy;
            break;
        case "giveup":
            body = () -> {
                final bluetooth_gnss_service.connect_try ct = svc.m_connect_try;
                svc.connect_give_up(ct);
                if (!step.equals("slow")) {
                    try {
                        test_review_ux9.wait_until(() -> !named_alive("connect_give_up"), 3000);
                    } catch (Exception e) {
                        // judged below
                    }
                }
                c.away = true;
            };
            break;
        case "drop":
            body = () -> {
                c.away = true;
                test_review_ux6.link_dead.countDown();
            };
            break;
        case "connect2":
            body = () -> {
                svc.connect(a);
                svc.connect(a);
            };
            break;
        case "start2":
            body = () -> {
                try {
                    test_review_ux9.start(svc, args(reconnect), 2);
                    test_review_ux9.start(svc, args(reconnect), 3);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            };
            break;
        case "restart":
            c.hold = true;
            body = () -> {
                test_review_r25b.disconnect(svc);
                try {
                    test_review_ux9.start(svc, args(reconnect), 2);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            };
            break;
        case "giveup_start":
            body = () -> {
                svc.connect_give_up(svc.m_connect_try);
                try {
                    test_review_ux9.wait_until(() -> !named_alive("connect_give_up"), 3000);
                    if (svc.is_trying_bt_connect())
                        c.premise = "premise: the try was not given up";
                    test_review_ux9.start(svc, args(reconnect), 2);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            };
            break;
        case "giveup2":
            c.hold = true;
            body = () -> {
                try {
                    final bluetooth_gnss_service.connect_try ct = svc.m_connect_try;
                    svc.connect_give_up(ct);
                    test_review_ux9.wait_until(() -> !named_alive("connect_give_up"), 3000);
                    // the next try: the auto-reconnect loop's connect, or the person's start
                    if (reconnect)
                        svc.connect(a);
                    else
                        test_review_ux9.start(svc, args(false), 2);
                    final bluetooth_gnss_service.connect_try ct2 = svc.m_connect_try;
                    if (ct2 == ct || !test_review_ux9.wait_until(() -> c.held, 3000))
                        c.premise = "premise: no second try hung in its connect";
                    svc.connect_give_up(ct2);
                    test_review_ux9.wait_until(() -> !named_alive("connect_give_up"), 3000);
                    if (svc.is_trying_bt_connect())
                        c.premise = "premise: the second try was not given up";
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
                c.away = true;
                c.hold_new.countDown();
            };
            break;
        default:
            body = () -> {
                try {
                    test_review_ux9.start(svc, args(reconnect), 2);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            };
        }
        c.event = () -> {
            notes0[0] = svc.notes.size();
            opened0[0] = svc.opened.get();
            reason0[0] = bluetooth_gnss_service.g_last_end_reason;
            body.run();
        };
        cur = c;
        test_review_ux6.step_hook = test_review_r27b::at;
        test_review_ux6.on_connect = () -> {
            at("in_connect");
            if (c.hold && c.try_thread != null && Thread.currentThread() != c.try_thread && c.hold_new.getCount() > 0) {
                c.held = true; // the try that follows the one under test hangs in its connect
                await_quiet(c.hold_new, 10_000);
            }
            if (c.away || test_review_ux6.sock_closed.get() || test_review_ux6.link_dead.getCount() == 0)
                throw new IOException("read failed, socket might closed or timeout, read ret: -1");
            at("after_connect");
        };
        int seg0 = 0, lost0 = 0, back0 = 0;
        try {
            if (!reconnect) {
                c.armed = true;
                on_main(() -> {
                    try {
                        test_review_ux9.start(svc, a, 1);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
            } else {
                on_main(() -> {
                    try {
                        test_review_ux9.start(svc, a, 1);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
                if (!test_review_ux9.wait_until(() -> svc.is_bt_connected() && svc.g_rfcomm_mgr.is_conn_state_watcher_alive(), 5000))
                    return "premise: the first link did not come up";
                Thread.sleep(150); // the watcher sits in the socket read
                svc.caster_up = true;
                seg0 = svc.m_rec_seg;
                final int links0 = svc.links.get();
                c.armed = true;
                test_review_ux6.link_dead.countDown(); // the receiver goes away: the try under test is the reconnect
                if (!test_review_ux9.wait_until(() -> svc.links.get() > links0, 5000))
                    return "premise: no reconnect try";
            }
            if (step.equals("after")) {
                if (!test_review_ux9.wait_until(() -> c.try_thread != null && svc.is_bt_connected() && svc.g_rfcomm_mgr.is_conn_state_watcher_alive()
                        && c.told.get() == 1, 5000))
                    return "premise: the link under test did not come up";
                Thread.sleep(150);
                c.fired.set(true);
                on_main(c.event);
                c.done.countDown();
            }
            if (!c.done.await(15, TimeUnit.SECONDS))
                return "premise: nothing landed at this step (fired=" + c.fired.get() + ")";
            final Thread tt = c.try_thread;
            final boolean early = !step.equals("in_cb") && !step.equals("post_cb") && !step.equals("after");
            if (!c.premise.isEmpty())
                return c.premise;
            if (ev.equals("restart")) {
                // the new session's try hangs in its connect: nothing of the stopped one may show
                if (!test_review_ux9.wait_until(() -> c.held, 5000))
                    return "premise: the new session's try did not start";
                if (!test_review_ux9.wait_until(() -> !tt.isAlive(), 5000))
                    bad.append("the stopped session's connect thread did not end; ");
                test_review_ux9.wait_until(this::main_idle, 3000);
                Thread.sleep(50);
                test_review_ux9.wait_until(this::main_idle, 3000);
                final List<String> since = new ArrayList<>(svc.notes.subList(notes0[0], svc.notes.size()));
                if (since.toString().contains("Connected | "))
                    bad.append("'Connected' shown while the new session is still connecting " + since + "; ");
                if (svc.opened.get() != opened0[0])
                    bad.append("the chosen app was opened while the new session is still connecting; ");
                if (svc.wake)
                    bad.append("wake lock held while the new session is still connecting; ");
                if ((Long) get(svc, "m_link_up_ns") != 0)
                    bad.append("link-up time set while the new session is still connecting; ");
                if (early && c.told.get() != 0)
                    bad.append("the stopped try was told connected; ");
                c.hold_new.countDown();
            }
            if (ev.equals("restart") || ev.equals("giveup_start")) {
                if (!test_review_ux9.wait_until(() -> svc.is_bt_connected() && svc.g_rfcomm_mgr.is_conn_state_watcher_alive(), 5000))
                    bad.append("the new session's link did not come up; ");
                if (!test_review_ux9.wait_until(() -> !tt.isAlive(), 5000))
                    bad.append("the earlier try's connect thread did not end; ");
                test_review_ux9.wait_until(this::main_idle, 3000);
                Thread.sleep(300); // late reports of the earlier try
                test_review_ux9.wait_until(this::main_idle, 3000);
                int shown = 0;
                for (String s : new ArrayList<>(svc.notes.subList(notes0[0], svc.notes.size()))) {
                    if (s.startsWith("Connected | "))
                        shown++;
                }
                if (shown != 1)
                    bad.append("'Connected' shown " + shown + " times for one link " + svc.notes.subList(notes0[0], svc.notes.size()) + "; ");
                if (ev.equals("giveup_start") && c.told.get() != 0)
                    bad.append("the given-up try was told connected; ");
                if (!svc.is_bt_connected() || !svc.g_rfcomm_mgr.is_conn_state_watcher_alive())
                    bad.append("the new session's link did not stay up; ");
                if (!svc.wake)
                    bad.append("link up without the wake lock; ");
                if (!last(svc.notes).equals("Connected | " + LABEL))
                    bad.append("link up, notification [" + last(svc.notes) + "]; ");
                if ((Long) get(svc, "m_link_up_ns") == 0)
                    bad.append("link up, no link-up time; ");
                if (svc.opened.get() - opened0[0] > 1)
                    bad.append("the chosen app was opened " + (svc.opened.get() - opened0[0]) + " times; ");
                return bad.toString();
            }
            final boolean session_goes_on = ev.equals("start") || ev.equals("connect2") || ev.equals("start2");
            if (step.equals("slow")) {
                test_review_ux9.wait_until(() -> !tt.isAlive() || svc.is_bt_connected(), 5000);
                c.release.countDown();
            }
            if (session_goes_on) {
                if (!test_review_ux9.wait_until(() -> svc.is_bt_connected() && svc.g_rfcomm_mgr.is_conn_state_watcher_alive(), 5000))
                    bad.append("a second start beside the try: the link did not come up; ");
            } else if (ev.equals("giveup") && test_review_ux9.wait_until(() -> c.told.get() == 1 && svc.is_bt_connected()
                    && svc.g_rfcomm_mgr.is_conn_state_watcher_alive(), 1000)) {
                // the link came up before the give-up landed: one of the two wins (R27-B3), judged below as up
                Thread.sleep(300);
                if (!tt.isAlive() || !svc.is_bt_connected())
                    bad.append("the give-up lost to the link, and the link did not stay up; ");
            } else if (!test_review_ux9.wait_until(() -> !tt.isAlive(), 5000)) {
                bad.append("the connect thread did not end; ");
            }
            Thread.sleep(reconnect ? 300 : 150); // retries (their connect is refused) and late reports
            test_review_ux9.wait_until(this::main_idle, 3000);
            Thread.sleep(50);
            test_review_ux9.wait_until(this::main_idle, 3000);

            final int told = c.told.get();
            final String note = last(svc.notes);
            final int n_end = ends(svc.notes, notes0[0]);
            final long up_ns = (Long) get(svc, "m_link_up_ns");
            final String pending = svc.m_rec_marker == null ? "" : svc.m_rec_marker; // written before the reader's next bytes
            final int lost = count(d, track_rules.LINK_LOST) - lost0;
            final int back = count(d, track_rules.LINK_BACK) + (pending.length() - pending.replace(track_rules.LINK_BACK, "").length()) / track_rules.LINK_BACK.length() - back0;
            final boolean gave_up_late = ev.equals("giveup") && svc.is_bt_connected() && told == 1; // the link won the race: it is up
            if (told > 1)
                bad.append("told connected " + told + " times; ");
            if (ev.equals("giveup2") && told != 0)
                bad.append("a given-up try was told connected; ");
            if (session_goes_on || gave_up_late) {
                if (told != 1)
                    bad.append("told connected " + told + " times for a link that is up; ");
                if (!svc.wake)
                    bad.append("link up without the wake lock; ");
                if (!note.equals("Connected | " + LABEL))
                    bad.append("link up, notification [" + note + "]; ");
                if (reconnect) {
                    if (svc.m_ntrip_away_ns != 0)
                        bad.append("link up, the kept caster still marked away; ");
                    if (svc.m_rec_kept || svc.m_rec_seg != seg0 + 1)
                        bad.append("link up, recording kept=" + svc.m_rec_kept + " segment " + svc.m_rec_seg + " (was " + seg0 + "); ");
                    if (lost != back)
                        bad.append("link up, markers lost=" + lost + " back=" + back + "; ");
                }
            } else {
                final boolean person = ev.equals("user") || ev.equals("destroy");
                if (svc.is_bt_connected())
                    bad.append("still connected; ");
                if (svc.wake)
                    bad.append("wake lock held with no link; ");
                if (up_ns != 0)
                    bad.append("link-up time set with no link; ");
                if (note.startsWith("Connected"))
                    bad.append("notification says [" + note + "] with no link; ");
                if (person) {
                    final List<String> since = svc.notes.subList(notes0[0], svc.notes.size());
                    if (since.toString().contains("Connected | "))
                        bad.append("'Connected' shown after the person's stop " + since + "; ");
                    if (svc.opened.get() != opened0[0])
                        bad.append("the chosen app was opened after the person's stop; ");
                    if (!note.equals("Disconnected | " + LABEL))
                        bad.append("the person's stop, notification [" + note + "]; ");
                    if (n_end != 1)
                        bad.append(n_end + " ends reported for the person's stop " + svc.notes.subList(notes0[0], svc.notes.size()) + "; ");
                    final String reason = bluetooth_gnss_service.g_last_end_reason;
                    if (!reason.isEmpty() && !reason.equals(reason0[0]))
                        bad.append("the person's stop left an end reason [" + reason + "]; ");
                    if (svc.session_live())
                        bad.append("session still live after the person's stop; ");
                    if (svc.m_log_bt_rx_fos != null)
                        bad.append("recording left open after the person's stop; ");
                    if (reconnect && (svc.caster_up || svc.m_ntrip_away_ns != 0))
                        bad.append("caster left up after the person's stop; ");
                    if (reconnect && (back > told || lost - back < 0 || lost - back > 1))
                        bad.append("markers lost=" + lost + " back=" + back + " told=" + told + "; ");
                } else if (!reconnect) {
                    final String want = ev.equals("drop") && told == 1 ? "Disconnected | " : "Could not connect | ";
                    if (!note.startsWith(want) || note.equals(want + LABEL))
                        bad.append("notification [" + note + "], wanted [" + want + "<reason>]; ");
                    // a lost link is told twice by design: at the loss, then with its reason
                    if (n_end < 1 || n_end > ((ev.equals("drop") && told == 1) || ev.equals("giveup2") ? 2 : 1))
                        bad.append(n_end + " ends reported " + svc.notes.subList(notes0[0], svc.notes.size()) + "; ");
                    if (svc.session_live())
                        bad.append("session still live; ");
                } else {
                    // the receiver stays away, auto-reconnect goes on
                    if (!svc.is_auto_reconnecting())
                        bad.append("auto-reconnect ended; ");
                    if (!svc.caster_up || svc.m_ntrip_away_ns == 0)
                        bad.append("the kept caster is not marked away (up=" + svc.caster_up + " told=" + told + "); ");
                    if (!svc.m_rec_kept || svc.m_log_bt_rx_fos == null)
                        bad.append("the recording is not kept for the next link (kept=" + svc.m_rec_kept + " told=" + told + "); ");
                    if (lost != back + 1)
                        bad.append("markers lost=" + lost + " back=" + back + " told=" + told + "; ");
                    if (svc.m_rec_seg != seg0 + back)
                        bad.append("segment " + svc.m_rec_seg + " (was " + seg0 + ") with " + back + " link-back markers; ");
                }
            }
        } finally {
            c.release.countDown();
            c.hold_new.countDown();
            c.away = true;
            try {
                on_main(() -> {
                    test_review_r25b.disconnect(svc);
                    svc.stop_watch();
                });
            } catch (Throwable tr) {
                bad.append("clean-up: " + tr + "; ");
            }
            test_review_ux9.wait_until(this::main_idle, 3000);
            if (svc.wake)
                bad.append("wake lock held after the final Disconnect; ");
            final Set<Thread> left = new HashSet<>();
            test_review_ux9.wait_until(() -> {
                left.clear();
                for (Thread t : live()) {
                    if (!before.contains(t) && t != pump)
                        left.add(t);
                }
                return left.isEmpty();
            }, 4000);
            if (!left.isEmpty()) {
                final List<String> names = new ArrayList<>();
                for (Thread t : left)
                    names.add(t.getName() + "/" + t.getClass().getSimpleName());
                Collections.sort(names);
                bad.append("threads left: " + names + "; ");
            }
            cur = null;
            test_review_ux6.close_hook = null;
            synchronized (test_review_ux5.posted) {
                test_review_ux5.posted.clear();
            }
        }
        return bad.toString();
    }

    static boolean applies(String step, String ev) {
        if (ev.equals("restart"))
            return !step.equals("slow");
        if (ev.equals("giveup_start") || ev.equals("giveup2")) // while the try is in flight and not yet told
            return !step.equals("slow") && !step.equals("in_cb") && !step.equals("post_cb") && !step.equals("after");
        if (ev.equals("giveup") && step.equals("after"))
            return false; // the try is done: the watchdog has nothing to give up
        if (step.equals("slow") && (ev.equals("drop") || ev.equals("start") || ev.equals("connect2") || ev.equals("start2")))
            return false; // nothing closes the socket
        return true;
    }

    String table(boolean reconnect) throws Exception {
        return table(reconnect, EVENTS);
    }

    String table(boolean reconnect, String[] events) throws Exception {
        final String only = System.getProperty("r27b.only", ""); // e.g. "sleep/user"
        final StringBuilder out = new StringBuilder();
        start_pump();
        for (String step : STEPS) {
            for (String ev : events) {
                if (!applies(step, ev) || (!only.isEmpty() && !only.equals(step + "/" + ev)))
                    continue;
                String r;
                try {
                    r = run_cell(reconnect, step, ev);
                } catch (Throwable tr) {
                    r = "threw " + tr;
                }
                if (!r.isEmpty())
                    out.append("\n  [").append(reconnect ? "reconnect try" : "first connect").append("] ").append(ev).append(" at ").append(step).append(": ").append(r);
            }
        }
        return out.toString();
    }

    @Test
    public void classic_connect_table_first_connect() throws Exception {
        final String bad = table(false);
        assertTrue("cells that fail:" + bad, bad.isEmpty());
    }

    @Test
    public void classic_connect_table_reconnect_try_after_a_lost_link() throws Exception {
        final String bad = table(true);
        assertTrue("cells that fail:" + bad, bad.isEmpty());
    }

    // R28-B: the cells the R27-B table lacked (EVENTS_R28)
    @Test
    public void classic_connect_table_r28_first_connect() throws Exception {
        final String bad = table(false, EVENTS_R28);
        assertTrue("cells that fail:" + bad, bad.isEmpty());
    }

    @Test
    public void classic_connect_table_r28_reconnect_try_after_a_lost_link() throws Exception {
        final String bad = table(true, EVENTS_R28);
        assertTrue("cells that fail:" + bad, bad.isEmpty());
    }

    // R29-B: starts and connects that land beside a live try leave it its own (EVENTS_R29)
    @Test
    public void classic_connect_table_r29_first_connect() throws Exception {
        final String bad = table(false, EVENTS_R29);
        assertTrue("cells that fail:" + bad, bad.isEmpty());
    }

    @Test
    public void classic_connect_table_r29_reconnect_try_after_a_lost_link() throws Exception {
        final String bad = table(true, EVENTS_R29);
        assertTrue("cells that fail:" + bad, bad.isEmpty());
    }
}
