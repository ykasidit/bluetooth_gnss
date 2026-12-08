package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.location.Location;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.android.gms.tasks.Task;

import org.junit.After;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

/**
 * Review round R8, reviewer C: the Java service over days to months. Each R8-Cn test failed on
 * the base (136254b) for the reason its comment gives; the *_guard tests pass on it.
 */
public class test_review_r8c {

    @After
    public void tidy() {
        test_review_ux6.on_connect = null;
        Log.logObserver = null;
        bluetooth_gnss_service.g_last_end_reason = "";
        bluetooth_gnss_service.g_last_end_ts = 0;
    }

    // the real service and onStartCommand; links are fakes that connect, the end of a start is recorded
    public static class svc_start extends test_review_r4c.svc_hang {
        public List<Integer> ended;

        @Override
        void start_end(int start_id) {
            ended.add(start_id);
            m_is_foreground = false;
        }
    }

    static svc_start svc() throws Exception {
        final svc_start svc = (svc_start) test_review_ux8.svc(svc_start.class, bluetooth_gnss_service.SOURCE_TCP);
        svc.fg = Collections.synchronizedList(new ArrayList<>());
        svc.wake = Collections.synchronizedList(new ArrayList<>());
        svc.links = Collections.synchronizedList(new ArrayList<>());
        svc.ended = Collections.synchronizedList(new ArrayList<>());
        svc.first_mode = test_review_r4c.OK;
        test_review_ux3.set(svc, "m_bdaddr", "");
        return svc;
    }

    static void end(svc_start svc) throws Exception {
        svc.stop_auto_reconnect_thread();
        svc.close();
        final Thread t = svc.m_connect_thread;
        if (t != null)
            t.join(3000);
    }

    // ---- R8-C1 ----
    // MainActivity.java:124-141 ("connect": the answer goes back to Dart, then a NEW THREAD calls
    // Util.connect -> startForegroundService) and :185-203 ("disconnect": close() on the bound
    // service, stopService), with bluetooth_gnss_service.java:243 (onStartCommand takes every
    // start that is not busy). The activity binds the service with BIND_AUTO_CREATE, so
    // stopService does not end it. A Disconnect that reaches Java after the "connect" call but
    // before Android delivered the start (the thread not yet run, or the start still queued
    // behind a busy main thread: the first frames after a tap) closes nothing - no session
    // exists yet - and the start that arrives afterwards connects: the receiver link comes up
    // and positions go to the apps after the person cancelled, with the app on its idle screen
    // (R7-B "Known: a Disconnect in the start gap can be overtaken by the pending service start").
    // The real onStartCommand: the start was asked for (start_mark, as the "connect" handler
    // does), the Disconnect handler ran (user_stop, close), then the start is delivered.
    static svc_start cancelled_start(boolean auto) throws Exception {
        final svc_start svc = svc();
        final HashMap<String, Object> args = test_review_ux9.tcp_args(1, auto);
        bluetooth_gnss_service.start_mark(args); // MainActivity "connect", main thread
        bluetooth_gnss_service.user_stop();      // MainActivity "disconnect": nothing to close yet
        svc.close();
        test_review_ux9.start(svc, args, 7);     // Android delivers the start
        return svc;
    }

    @Test
    public void r8_c1_a_start_overtaken_by_disconnect_opens_no_link() throws Exception {
        final svc_start svc = cancelled_start(false);
        try {
            Thread.sleep(300); // a connect thread, had one been started, has run
            assertEquals("the person tapped Disconnect before the start arrived, and the service then opened " + svc.links.size()
                    + " link(s); connecting or connected: " + svc.link_busy(), 0, svc.links.size());
            assertFalse(svc.link_busy());
            assertEquals("startForegroundService was answered with startForeground: " + svc.fg, 1, svc.fg.size());
            assertEquals("and that start was ended", Collections.singletonList(7), svc.ended);
        } finally {
            end(svc);
        }
    }

    @Test
    public void r8_c1_a_start_overtaken_by_disconnect_starts_no_auto_reconnect() throws Exception {
        final svc_start svc = cancelled_start(true);
        try {
            assertFalse("the person tapped Disconnect before the start arrived, and the service is now retrying every 15 s",
                    svc.is_auto_reconnecting());
            assertEquals(0, svc.links.size());
            assertEquals(Collections.singletonList(7), svc.ended);
        } finally {
            end(svc);
        }
    }

    // the start thread that runs after the Disconnect does not start the service at all:
    // Util.connect returns before it builds its Intent (which throws on a JVM)
    @Test
    public void r8_c1_util_connect_after_disconnect_starts_nothing() throws Exception {
        final HashMap<String, Object> args = test_review_ux9.tcp_args(1, false);
        bluetooth_gnss_service.start_mark(args);
        bluetooth_gnss_service.user_stop();
        assertEquals(1, com.clearevo.bluetooth_gnss.Util.connect(null, args));
    }

    // the rule, positive and negative
    @Test
    public void r8_c1_start_cancelled_rule() {
        assertTrue(bluetooth_gnss_service.start_cancelled((Object) 3, 4));
        assertFalse("no stop since", bluetooth_gnss_service.start_cancelled((Object) 4, 4));
        assertFalse("a redelivered start in a new process (its count starts at 0)", bluetooth_gnss_service.start_cancelled((Object) 9, 0));
        assertFalse("boot, broadcast: no mark", bluetooth_gnss_service.start_cancelled((Object) null, 100));
        assertFalse("garbage", bluetooth_gnss_service.start_cancelled((Object) "3", 100));
        assertTrue("read back from JSON as a double", bluetooth_gnss_service.start_cancelled((Object) 3.0, 4));
        assertFalse(bluetooth_gnss_service.start_cancelled((Map<String, ?>) null));
    }

    // a start asked for after the Disconnect, one with no mark at all and one with no Disconnect
    // connect as before (guards: pass on the base apart from the new calls)
    @Test
    public void r8_c1_other_starts_connect_guard() throws Exception {
        for (int kind = 0; kind < 3; kind++) {
            final svc_start svc = svc();
            try {
                final HashMap<String, Object> args = test_review_ux9.tcp_args(1, false);
                if (kind == 0) {
                    bluetooth_gnss_service.user_stop(); // an earlier Disconnect
                    bluetooth_gnss_service.start_mark(args);
                } else if (kind == 1) {
                    bluetooth_gnss_service.user_stop(); // boot / broadcast start: never marked
                } else {
                    bluetooth_gnss_service.start_mark(args);
                }
                test_review_ux9.start(svc, args, 1);
                assertTrue("kind " + kind + ": the link came up", test_review_ux9.wait_until(() -> svc.links.size() == 1 && svc.links.get(0).is_connected(), 5000));
                assertTrue("kind " + kind + ": not ended: " + svc.ended, svc.ended.isEmpty());
            } finally {
                end(svc);
            }
        }
    }

    // a cancelled start that arrives when a session (started after that Disconnect) is already
    // live leaves it alone (guard)
    @Test
    public void r8_c1_a_late_cancelled_start_leaves_a_newer_session_guard() throws Exception {
        final svc_start svc = svc();
        try {
            final HashMap<String, Object> old = test_review_ux9.tcp_args(1, false), cur = test_review_ux9.tcp_args(1, false);
            bluetooth_gnss_service.start_mark(old);
            bluetooth_gnss_service.user_stop();
            bluetooth_gnss_service.start_mark(cur);
            test_review_ux9.start(svc, cur, 2);
            assertTrue(test_review_ux9.wait_until(() -> svc.links.size() == 1 && svc.links.get(0).is_connected(), 5000));
            test_review_ux9.start(svc, old, 3);
            assertTrue("the newer session's link is up", svc.links.get(0).is_connected() && svc.is_bt_connected());
            assertEquals(1, svc.links.size());
            assertTrue("not ended: " + svc.ended, svc.ended.isEmpty());
        } finally {
            end(svc);
        }
    }

    // ---- R8-C2 ----
    // bluetooth_gnss_service.java:2939-2952 (fused_mock: setMockMode(true) only when the client is
    // new) with :2953-2966 (setMockLocation per fix; mock mode is asked for again only after
    // three setMockLocation FAILURES in a row). Mock mode is state inside the Play services
    // process. When that process restarts mid-session (Play services updates itself in the
    // background on every Play phone; Android kills it under memory pressure) it comes back
    // without mock mode, our client reconnects by itself on the next call, and a Play services
    // that accepts setMockLocation while not in mock mode reports success: nothing fails, so
    // nothing asks for mock mode again. Google Maps (which reads Play services' fused provider)
    // then gets the phone's own Wi-Fi/cell/GPS fixes for the rest of the session - on a car
    // tablet for days - while the app says "location sent" (the LocationManager test providers
    // still take every fix).
    // The real fused_mock over a fake client that models exactly that; a minute of fixes is
    // simulated by moving the "last asked" stamp back, as the 30 s retry tests do.
    static final class fake_task extends Task<Void> {
        final Exception err;

        fake_task(Exception err) {
            this.err = err;
        }

        @Override
        public boolean isComplete() {
            return true;
        }

        @Override
        public boolean isSuccessful() {
            return err == null;
        }

        @Override
        public boolean isCanceled() {
            return false;
        }

        @Override
        public Void getResult() {
            return null;
        }

        @Override
        public <X extends Throwable> Void getResult(Class<X> c) {
            return null;
        }

        @Override
        public Exception getException() {
            return err;
        }

        @Override
        public Task<Void> addOnSuccessListener(OnSuccessListener<? super Void> l) {
            if (err == null)
                l.onSuccess(null);
            return this;
        }

        @Override
        public Task<Void> addOnSuccessListener(Executor e, OnSuccessListener<? super Void> l) {
            return addOnSuccessListener(l);
        }

        @Override
        public Task<Void> addOnSuccessListener(Activity a, OnSuccessListener<? super Void> l) {
            return addOnSuccessListener(l);
        }

        @Override
        public Task<Void> addOnFailureListener(OnFailureListener l) {
            if (err != null)
                l.onFailure(err);
            return this;
        }

        @Override
        public Task<Void> addOnFailureListener(Executor e, OnFailureListener l) {
            return addOnFailureListener(l);
        }

        @Override
        public Task<Void> addOnFailureListener(Activity a, OnFailureListener l) {
            return addOnFailureListener(l);
        }
    }

    // Play services as the client sees it: mock mode is the process's state
    public static final class fake_gms {
        public boolean mock_mode;
        public int mode_on_calls, mode_off_calls, mocked, unmocked;

        void restart() {
            mock_mode = false; // a new process
        }

        FusedLocationProviderClient client() {
            return (FusedLocationProviderClient) Proxy.newProxyInstance(FusedLocationProviderClient.class.getClassLoader(),
                    new Class<?>[] {FusedLocationProviderClient.class}, (proxy, m, a) -> {
                        if (m.getName().equals("setMockMode")) {
                            mock_mode = (Boolean) a[0];
                            if (mock_mode)
                                mode_on_calls++;
                            else
                                mode_off_calls++;
                            return new fake_task(null);
                        }
                        if (m.getName().equals("setMockLocation")) {
                            if (mock_mode)
                                mocked++;
                            else
                                unmocked++; // accepted, but the fused provider is not in mock mode
                            return new fake_task(null);
                        }
                        throw new UnsupportedOperationException(m.getName());
                    });
        }
    }

    public static class svc_fused extends bluetooth_gnss_service {
        public fake_gms gms;
        public int clients;

        @Override
        FusedLocationProviderClient fused_client() {
            clients++;
            return gms.client();
        }
    }

    static svc_fused fused_svc() throws Exception {
        final svc_fused svc = (svc_fused) test_review_round1.alloc(svc_fused.class);
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        svc.gms = new fake_gms();
        return svc;
    }

    // one simulated minute at 1 Hz: the stamp is moved back a second per fix
    static void minute(svc_fused svc) {
        for (int i = 0; i < 60; i++) {
            svc.m_fused_mode_at -= 1000;
            svc.fused_mock((Location) null);
        }
    }

    @Test
    public void r8_c2_play_services_restarted_mid_session_gets_mock_mode_again() throws Exception {
        final svc_fused svc = fused_svc();
        svc.fused_mock((Location) null);
        assertTrue("premise: mock mode on, the first fix mocked", svc.gms.mock_mode && svc.gms.mocked == 1);
        svc.gms.restart();
        for (int m = 0; m < 10; m++)
            minute(svc);
        assertTrue("Play services restarted and for the next 10 min (600 fixes) " + svc.gms.unmocked
                + " fixes were accepted outside mock mode; mock mode was asked for " + svc.gms.mode_on_calls + " time(s) in all",
                svc.gms.mock_mode && svc.gms.unmocked <= 60);
        assertEquals("the same client all along", 1, svc.clients);
        assertEquals("never switched off on the way (real fixes would pass)", 0, svc.gms.mode_off_calls);
    }

    // bounded: a day of 10 Hz fixes asks for mock mode once a minute, not per fix (guard)
    @Test
    public void r8_c2_mock_mode_is_asked_at_most_once_a_minute_guard() throws Exception {
        final svc_fused svc = fused_svc();
        for (int i = 0; i < 10000; i++)
            svc.fused_mock((Location) null); // real clock: well under a minute
        assertEquals(1, svc.gms.mode_on_calls);
        assertEquals(10000, svc.gms.mocked);
        assertFalse(bluetooth_gnss_service.fused_reassert_due(1000, 1000 + bluetooth_gnss_service.FUSED_REASSERT_MS - 1));
        assertTrue(bluetooth_gnss_service.fused_reassert_due(1000, 1000 + bluetooth_gnss_service.FUSED_REASSERT_MS));
    }

    // a re-ask that fails is the failure the 30 s retry already handles: off, a new client, on (guard)
    @Test
    public void r8_c2_a_failed_re_ask_goes_to_the_retry() throws Exception {
        final svc_fused svc = fused_svc();
        svc.fused_mock((Location) null);
        final fake_gms ok = svc.gms;
        svc.gms = null;
        // the next re-ask fails
        final FusedLocationProviderClient failing = (FusedLocationProviderClient) Proxy.newProxyInstance(
                FusedLocationProviderClient.class.getClassLoader(), new Class<?>[] {FusedLocationProviderClient.class},
                (proxy, m, a) -> new fake_task(m.getName().equals("setMockMode") && (Boolean) a[0] ? new Exception("dead object") : null));
        test_review_ux3.set(svc, "fusedClient", failing);
        svc.m_fused_mode_at -= bluetooth_gnss_service.FUSED_REASSERT_MS;
        svc.fused_mock((Location) null);
        assertTrue("the failed re-ask waits for its retry", svc.m_fused_failed_at != 0);
        svc.gms = ok;
        svc.m_fused_failed_at = bluetooth_gnss_service.mono_ms() - bluetooth_gnss_service.FUSED_RETRY_MS - 1;
        svc.fused_mock((Location) null);
        assertEquals("a new client after the retry", 2, svc.clients);
        assertTrue(ok.mock_mode);
    }

    // ---- R7-C1 / R7-A3 looked at again (guards: pass on the base) ----

    // the closer count never grows past its threads: ended closers are dropped at each look
    @Test
    public void close_hung_forgets_ended_closers_guard() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        for (int i = 0; i < 1000; i++) {
            final Thread t = new Thread(() -> { });
            t.start();
            t.join();
            svc.close_hung(t);
        }
        assertEquals(0, svc.close_hung(null));
        assertTrue(svc.m_close_hung.size() <= 1);
    }
}
