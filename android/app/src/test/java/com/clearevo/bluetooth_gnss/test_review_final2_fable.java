package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Final review round 2 (Fable): holes in round 1's fixes on the Java side. Each test fails on the defect it names.
 */
public class test_review_final2_fable {
    static final String PKG = "com.clearevo.bluetooth_gnss";

    /**
     * FR2-F5: round 1 made a track file handed in by another app "another app's content:// only", so that a VIEW /
     * SEND intent cannot make the app copy one of its own private files (share.json with the room key, the saved
     * connect settings with the caster password) into the map's layer cache through its own FileProvider
     * (web_logic.track_uri_ok). The check compares the URI's whole authority with the package name. Android's
     * content URIs may carry a user id before the authority ("content://0@authority/...": ContentResolver cuts
     * it off with ContentProvider.getAuthorityWithoutUserId and asks the provider named after the "@"; user 0 is
     * the phone's owner, so the app's own resolver may open it). "0@com.clearevo.bluetooth_gnss.files" neither
     * equals the package nor starts with it, so the check lets it through and import_track opens the app's own
     * provider again: the hole round 1 closed is still open one character further on.
     */
    @Test
    public void fr2_f5_own_provider_behind_a_user_id_is_still_our_own() {
        // premises: another app's provider is taken, our own is refused
        assertTrue(web_logic.track_uri_ok("content", "com.android.providers.downloads.documents", PKG));
        assertFalse(web_logic.track_uri_ok("content", PKG + ".files", PKG));
        for (final String own : new String[] {"0@" + PKG + ".files", "0@" + PKG, "10@" + PKG + ".files", "x@" + PKG + ".files", "0@0@" + PKG + ".files"})
            assertFalse("FR2-F5: content://" + own + "/log_internal/share.json is taken as another app's file: ContentResolver drops what "
                    + "stands before the last '@' (a user id) and opens this app's own FileProvider, so a VIEW / SEND intent still copies a "
                    + "private file into cache/track_layers", web_logic.track_uri_ok("content", own, PKG));
        // another app's provider behind a user id stays allowed (a work-profile file handed over by the system)
        assertTrue(web_logic.track_uri_ok("content", "10@com.android.providers.media.documents", PKG));
    }
}
