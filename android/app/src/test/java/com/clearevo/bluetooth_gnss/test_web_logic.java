package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// batray_merge phase 4: the web screen's decisions.
public class test_web_logic {
    static final long MS = 1_000_000L;

    @Test
    public void a_view_state_goes_at_most_twenty_times_a_second_and_only_when_it_moved() {
        assertTrue(web_logic.send_due(5, -1, 1000 * MS, 0, true, true));
        assertFalse("unchanged", web_logic.send_due(5, 5, 2000 * MS, 1000 * MS, true, true));
        assertFalse("too soon", web_logic.send_due(6, 5, 1049 * MS, 1000 * MS, true, true));
        assertTrue(web_logic.send_due(6, 5, 1050 * MS, 1000 * MS, true, true));
        assertFalse("page not ready", web_logic.send_due(6, 5, 2000 * MS, 1000 * MS, false, true));
        assertFalse("hidden", web_logic.send_due(6, 5, 2000 * MS, 1000 * MS, true, false));
    }

    @Test
    public void the_link_as_the_page_shows_it() {
        assertEquals("idle", web_logic.link_state(false, true, true, true));
        assertEquals("connected", web_logic.link_state(true, true, false, false));
        assertEquals("reconnecting", web_logic.link_state(true, false, false, true));
        assertEquals("connecting", web_logic.link_state(true, false, true, false));
        assertEquals("idle", web_logic.link_state(true, false, false, false));
    }

    @Test
    public void only_the_page_commands_are_taken() {
        for (String k : new String[] {"ready", "connect", "disconnect", "classic"})
            assertEquals(k, web_logic.command_of(k));
        for (String k : new String[] {"", "Connect", "close", "javascript:", null})
            assertEquals("", web_logic.command_of(k));
    }
}
