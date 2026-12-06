package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// Fable mock review (Dec 2026): each test failed before its fix.
public class test_mock_robustness {
    static final int MODE_ALLOWED = 0, MODE_IGNORED = 1, MODE_ERRORED = 2;

    // A1: Android 10+ add/set silently do nothing when we are not the mock app; do not
    // count providers as registered then (the UI said "sent", nothing retried)
    @Test
    public void not_selected_mock_app_waits() {
        assertFalse(bluetooth_gnss_service.mock_app_selected(MODE_ERRORED));
        assertFalse(bluetooth_gnss_service.mock_app_selected(MODE_IGNORED));
        assertTrue(bluetooth_gnss_service.mock_app_selected(MODE_ALLOWED));
        assertTrue("unreadable AppOp must not block a working setup", bluetooth_gnss_service.mock_app_selected(null));
    }

    // A1: our provider vanished -> register again instead of failing every fix for the session
    @Test
    public void vanished_provider_triggers_reactivation() {
        assertTrue(bluetooth_gnss_service.set_failure_needs_reactivate(new IllegalArgumentException("gps provider is not a test provider")));
        assertTrue(bluetooth_gnss_service.set_failure_needs_reactivate(new IllegalArgumentException("provider \"gps\" unknown")));
        assertTrue(bluetooth_gnss_service.set_failure_needs_reactivate(new SecurityException("not allowed to perform MOCK_LOCATION")));
        assertFalse(bluetooth_gnss_service.set_failure_needs_reactivate(new RuntimeException("binder died")));
    }

    // A2: Android 10 keeps a killed run's provider: "already exists" means it is ours to use
    @Test
    public void already_exists_counts_as_registered() {
        assertTrue(bluetooth_gnss_service.add_failure_means_registered(new IllegalArgumentException("Provider \"gps\" already exists")));
        assertFalse(bluetooth_gnss_service.add_failure_means_registered(new SecurityException("not allowed")));
    }

    // A3: no Play services client without Play services (Fire tablets): it can post a system notification
    @Test
    public void no_gms_client_without_play_services() {
        assertTrue(bluetooth_gnss_service.use_gms_fused(0));   // SUCCESS
        assertFalse(bluetooth_gnss_service.use_gms_fused(1));  // SERVICE_MISSING
        assertFalse(bluetooth_gnss_service.use_gms_fused(2));  // VERSION_UPDATE_REQUIRED
        assertFalse(bluetooth_gnss_service.use_gms_fused(9));  // SERVICE_INVALID
    }

    // A4: a transient setMockMode failure must not disable Play services mocking for a long drive
    @Test
    public void fused_failure_is_retried() {
        assertFalse(bluetooth_gnss_service.fused_retry_due(0, 100_000)); // no failure
        assertFalse(bluetooth_gnss_service.fused_retry_due(100_000, 110_000));
        assertTrue(bluetooth_gnss_service.fused_retry_due(100_000, 100_000 + bluetooth_gnss_service.FUSED_RETRY_MS));
    }

    // A6: HDOP 0 or an empty RMC speed must not become accuracy 0 / speed NaN
    @Test
    public void location_fields_sane() {
        assertEquals(bluetooth_gnss_service.DEFAULT_MOCK_ACCURACY, bluetooth_gnss_service.mock_accuracy(0f), 0);
        assertEquals(bluetooth_gnss_service.DEFAULT_MOCK_ACCURACY, bluetooth_gnss_service.mock_accuracy(-1f), 0);
        assertEquals(bluetooth_gnss_service.DEFAULT_MOCK_ACCURACY, bluetooth_gnss_service.mock_accuracy(Float.NaN), 0);
        assertEquals(2.5f, bluetooth_gnss_service.mock_accuracy(2.5f), 0);
        assertFalse(bluetooth_gnss_service.mock_speed_valid(Double.NaN));
        assertFalse(bluetooth_gnss_service.mock_speed_valid(-1));
        assertTrue(bluetooth_gnss_service.mock_speed_valid(0));
    }

    // UX3-9: the east offset is true metres at the receiver's latitude
    @Test
    public void lon_offset_in_true_metres() {
        assertEquals(100 / 111_320.0, bluetooth_gnss_service.offset_lon_deg(100, 0), 1e-12);
        assertEquals(2 * 100 / 111_320.0, bluetooth_gnss_service.offset_lon_deg(100, 60), 1e-9);
        assertEquals(2 * -100 / 111_320.0, bluetooth_gnss_service.offset_lon_deg(-100, -60), 1e-9);
        assertEquals(0, bluetooth_gnss_service.offset_lon_deg(100, 90), 0);
        assertEquals(0, bluetooth_gnss_service.offset_lon_deg(100, Double.NaN), 0);
    }

    // Google Maps heading (owner, Dec 2026): a bearing goes to Android only while moving
    @Test
    public void mock_bearing_only_when_moving() {
        assertEquals(87.5, bluetooth_gnss_service.mock_bearing_for(87.5, 2.0f), 0);
        assertTrue(Double.isNaN(bluetooth_gnss_service.mock_bearing_for(87.5, 1.5f)));
        assertTrue(Double.isNaN(bluetooth_gnss_service.mock_bearing_for(87.5, 0.3f)));
        assertTrue(Double.isNaN(bluetooth_gnss_service.mock_bearing_for(87.5, Float.NaN)));
        assertTrue(Double.isNaN(bluetooth_gnss_service.mock_bearing_for(Double.NaN, 20f)));
        assertTrue(Double.isNaN(bluetooth_gnss_service.mock_bearing_for(Double.POSITIVE_INFINITY, 20f)));
    }

    // A5 lock: activate / deactivate from several threads (as reader thread vs close())
    // finish and never deadlock; the house rule asks for this liveness test with any lock
    @Test
    public void mock_lock_liveness() throws Exception {
        final bluetooth_gnss_service svc = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        java.lang.reflect.Field f = bluetooth_gnss_service.class.getDeclaredField("m_mock_lock");
        f.setAccessible(true);
        f.set(svc, new Object());
        f = bluetooth_gnss_service.class.getDeclaredField("registered_test_providers");
        f.setAccessible(true);
        f.set(svc, new java.util.HashSet<String>());
        java.lang.reflect.Method act = bluetooth_gnss_service.class.getDeclaredMethod("activate_mock_location");
        java.lang.reflect.Method deact = bluetooth_gnss_service.class.getDeclaredMethod("deactivate_mock_location");
        act.setAccessible(true);
        deact.setAccessible(true);
        java.io.PrintStream old = System.out;
        System.setOut(new java.io.PrintStream(new java.io.ByteArrayOutputStream()));
        Thread[] ts = new Thread[4];
        try {
            for (int i = 0; i < ts.length; i++) {
                final java.lang.reflect.Method m = (i % 2 == 0) ? act : deact;
                ts[i] = new Thread(() -> {
                    for (int k = 0; k < 300; k++) {
                        try {
                            m.invoke(svc);
                        } catch (Exception e) {
                            // android.jar stubs throw inside; we only check the lock
                        }
                    }
                });
                ts[i].start();
            }
            for (Thread t : ts)
                t.join(20_000);
        } finally {
            System.setOut(old);
        }
        for (Thread t : ts)
            assertFalse("mock lock: a thread did not finish", t.isAlive());
    }
}
