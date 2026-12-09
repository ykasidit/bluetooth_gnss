package com.clearevo.bluetooth_gnss;

import com.clearevo.libbluetooth_gnss_service.surface_rules;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

// The tile and widget shell (WP19): a 10 Hz session redraws them once per change, never per fix.
public class test_surface_shell {
    @Test
    public void one_redraw_per_change_from_many_threads() throws Exception {
        surface_shell.s_shown.set(null);
        assertTrue(surface_shell.offer(surface_rules.NONE));
        assertFalse(surface_shell.offer(null)); // null = idle, already shown
        final surface_rules.snap fix = new surface_rules.snap(surface_rules.CONNECTED, "GLO2", "Autonomous");
        final java.util.concurrent.atomic.AtomicInteger redraws = new java.util.concurrent.atomic.AtomicInteger();
        final Thread[] t = new Thread[8];
        for (int i = 0; i < t.length; i++) {
            t[i] = new Thread(() -> {
                for (int k = 0; k < 10000; k++)
                    if (surface_shell.offer(new surface_rules.snap(surface_rules.CONNECTED, "GLO2", "Autonomous")))
                        redraws.incrementAndGet();
            });
            t[i].start();
        }
        for (Thread x : t)
            x.join(10000);
        assertTrue(redraws.get() == 1);
        assertFalse(surface_shell.offer(fix));
        assertTrue(surface_shell.offer(new surface_rules.snap(surface_rules.CONNECTED, "GLO2", "RTK float")));
        assertTrue(surface_shell.offer(surface_rules.NONE));
    }

    @Test
    public void no_context_draws_nothing() {
        surface_shell.s_shown.set(null);
        surface_shell.publish(null, surface_rules.NONE); // the JVM test service has none
        assertTrue(surface_shell.offer(surface_rules.NONE)); // nothing was recorded as drawn
    }
}
