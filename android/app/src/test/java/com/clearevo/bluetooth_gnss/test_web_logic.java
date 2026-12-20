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
        for (String k : new String[] {"ready", "connect", "disconnect", "back_done"})
            assertEquals(k, web_logic.command_of(k));
        // "classic" (back to the Flutter screen) went with Flutter in phase 8
        for (String k : new String[] {"", "Connect", "close", "javascript:", "classic", "back", null})
            assertEquals("", web_logic.command_of(k));
    }

    @Test
    public void back_asks_the_page_unless_it_is_not_up_or_left_a_back_unanswered() {
        final long w = 2_000_000_000L;
        assertTrue("no page yet: leave at once", web_logic.back_leaves(false, 0, 5, w));
        assertFalse("the page is up and nothing is waiting: ask it", web_logic.back_leaves(true, 0, 5, w));
        assertFalse("asked just now: ask again, keep the first time", web_logic.back_leaves(true, 10, 10 + w - 1, w));
        assertTrue("the page did not answer for the wait: leave", web_logic.back_leaves(true, 10, 10 + w, w));
        assertTrue("an unanswered Back and no page: leave", web_logic.back_leaves(false, 10, 11, w));
    }
}
