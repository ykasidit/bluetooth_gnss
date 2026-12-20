package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Final review round 2 (reviewer Opus): the round 1 fixes, the Java host.
 *
 * FR2-O2  web_logic.track_uri_ok (FR1 follow-up: "a file:// path or our own provider would copy a private file
 * into the layer cache") compares the content:// authority with our package. An authority may carry a user id
 * before "@" (content://0@com.clearevo.bluetooth_gnss.files/log_internal/share.json): ContentResolver opens it
 * with ContentProvider.getAuthorityWithoutUserId(authority) and the user id from the prefix
 * (ApplicationContentResolver.acquireUnstableProvider; the provider's Transport strips it again with
 * maybeGetUriWithoutUserId when it is the calling user), so for user 0 (or the calling user) it is OUR
 * share_provider, and our own process may read any file under files/, the external files folder and the cache.
 * Any app can send that address in a VIEW or SEND intent (MainActivity is exported); handleExternalIntent then
 * copies the private file (share.json, ...) into cache/track_layers as a "track". The check must look at the
 * authority without its user id.
 */
public class test_review_final2_opus {
    static final String PKG = "com.clearevo.bluetooth_gnss";

    @Test
    public void premise_our_own_provider_is_refused() {
        assertFalse(web_logic.track_uri_ok("content", PKG + ".files", PKG));
        assertTrue(web_logic.track_uri_ok("content", "com.android.providers.downloads.documents", PKG));
    }

    @Test
    public void fr2_o2_our_own_provider_with_a_user_id_prefix_is_refused() {
        assertFalse("content://0@" + PKG + ".files/... is our own share_provider for user 0 (ContentProvider.getAuthorityWithoutUserId)",
                web_logic.track_uri_ok("content", "0@" + PKG + ".files", PKG));
        assertFalse("content://10@" + PKG + ".files/... is our own share_provider when the app runs as user 10",
                web_logic.track_uri_ok("content", "10@" + PKG + ".files", PKG));
    }
}
