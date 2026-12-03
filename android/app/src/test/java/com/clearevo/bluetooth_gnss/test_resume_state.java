package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

// Owner's logcat 2026-12-03: back in the app while connected, the UI showed ReadyToConnect
// for ~1.6 s (activity not yet re-bound), offering a second Connect on a live link.
public class test_resume_state {
    @Test
    public void unbound_activity_asks_running_service() {
        assertEquals("running", Util.state_source(false, null, "running"));
        assertEquals("bound", Util.state_source(true, "bound", "running"));
        assertEquals("running", Util.state_source(true, null, "running"));
        assertNull(Util.state_source(false, null, null));
    }
}
