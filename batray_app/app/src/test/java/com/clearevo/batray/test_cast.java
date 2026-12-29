package com.clearevo.batray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.android.gms.cast.MediaStatus;

import org.junit.Test;

public class test_cast {
    /** The TV is only ever sent to our own server. */
    @Test
    public void links_that_a_tv_may_get() {
        assertTrue(tv_cast.url_ok("https://www.clearevo.com/batray/api/tv/AbC_-9/stream.mp4"));
        assertTrue(tv_cast.url_ok("https://www.clearevo.com/batray/test-tv.97e49c21.mp4"));
        for (final String u : new String[]{"", "http://www.clearevo.com/batray/api/tv/a/stream.mp4", "https://www.clearevo.com.x.org/batray/api/tv/a/stream.mp4", "https://www.clearevo.com/batray/api/tv/a/../b/stream.mp4", "https://www.clearevo.com/batray/api/tv/a/stream.mp4?x", "https://www.clearevo.com/batray/test-tv.mp4"})
            assertFalse(u, tv_cast.url_ok(u));
    }

    @Test
    public void the_players_state_as_the_page_knows_it() {
        assertEquals("PLAYING", tv_cast.player_name(MediaStatus.PLAYER_STATE_PLAYING));
        assertEquals("BUFFERING", tv_cast.player_name(MediaStatus.PLAYER_STATE_LOADING));
        assertEquals("IDLE", tv_cast.player_name(MediaStatus.PLAYER_STATE_IDLE));
        assertEquals("", tv_cast.player_name(99));
    }
}
