package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Review round 12 (Opus) of batray_merge phase 7, offline maps, at 8b71799 (engine a4730b5).
 *
 * R12-1 (offline_tiles.get / serve_tile, R11S-2) R11S-2's premise is a request thread of WebView's pool whose
 * interrupt flag is set. A FileChannel read on such a thread closes the channel (ClosedByInterruptException) and
 * leaves the flag set, so that thread stays interrupted for good. R11S-2 opens the file again on the NEXT request,
 * but every read on the interrupted thread closes the shared channel again: (a) that thread never serves a tile of
 * the map (its own reopen in get() reads the first 16 KB on the same thread and is refused: "not readable", and the
 * map is listed with the broken files if list() ever ran there), and (b) each of its requests closes the channel
 * every other request thread is reading (their reads in flight fail: 404). The read must not depend on the
 * caller's interrupt flag (clear it around the positional read and set it again, or read through a channel an
 * interrupt does not close).
 *
 * R12-2 (offline_map_logic.plain_text, R11-J2) The credit is cut at 200 UTF-16 units after the references are
 * decoded. A numeric reference above U+FFFF (a map's "&#x1F5FA;" sign, or any emoji written as itself) is two units;
 * when it straddles the cut, only its high surrogate is kept and the page's credit ends in a broken character
 * (U+FFFD). The cut must step back over a split pair (Character.isHighSurrogate of the last unit kept).
 */
public class test_review_r12opus_offline {
    @Test
    public void r12_1_an_interrupted_request_thread_reads_its_tile_and_leaves_the_shared_channel_open() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        final test_offline_map t = new test_offline_map();
        try {
            t.make_dir();
            final String url = t.serve(test_offline_map.fixture(), true, new AtomicInteger(0), new ArrayList<>(), new CountDownLatch(0));
            final org.json.JSONObject last = t.download(url, offline_map_logic.region(-10, 35, 30, 60, 2, 7));
            assertEquals(last.toString(), "done", last.getString("phase"));
            final offline_tiles.open_file shared = offline_tiles.get(t.dir, 1); // opened by a clean thread
            assertTrue(shared != null && shared.ch.isOpen());
            final AtomicReference<String> own = new AtomicReference<>("not run");
            final Thread th = new Thread(() -> {
                Thread.currentThread().interrupt(); // a pool thread that was interrupted once
                offline_tiles.serve(t.dir, "1/2/2/1"); // one request: reads with the cached channel
                // the next request on the same thread: get() must give it a readable map
                final offline_tiles.open_file o = offline_tiles.get(t.dir, 1);
                if (o == null) {
                    own.set("get() on the interrupted thread answers null: the map is unreadable there");
                    return;
                }
                try {
                    offline_tiles.read(o.ch, 0, 127);
                    own.set("ok");
                } catch (java.io.IOException e) {
                    own.set("a read on the interrupted thread fails: " + e.getClass().getSimpleName());
                }
            });
            th.start();
            th.join(60000);
            final boolean still_open = shared.ch.isOpen();
            assertTrue("shared channel open after the interrupted request: " + still_open + "; the interrupted thread's own "
                    + "next request: " + own.get(), still_open && "ok".equals(own.get()));
        } finally {
            t.end();
        }
    }

    @Test
    public void r12_2_the_credit_is_never_cut_inside_a_character() {
        final String credit = "a".repeat(199) + "&#x1F5FA; OpenStreetMap";
        final String t = offline_map_logic.plain_text(credit, 200);
        final char last = t.charAt(t.length() - 1);
        assertTrue("the cut kept half of U+1F5FA: the text ends in a lone surrogate \\u" + Integer.toHexString(last),
                !Character.isHighSurrogate(last));
    }
}
