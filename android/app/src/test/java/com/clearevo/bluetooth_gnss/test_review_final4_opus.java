package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.net.Socket;

/**
 * Final review round 4 (reviewer Opus): the Java shell and its boundaries.
 *
 * FR4-O1  share_sender.run takes how long the socket was up from serve()'s RETURN value only. A socket that ends by
 * an exception (connection reset or aborted, a failed write: what a phone sees when it changes network) goes to the
 * catch, which counts one more failure whatever the up time was. share_logic says "a socket that held a minute
 * starts again at 4 s"; here the count only grows, so a share left on over a day of network changes waits 8, 16, 32
 * and then 60 s at every one, with viewers looking at an old position meanwhile ("share fail" is never reset either).
 *
 * FR4-O2  A Back the page never answered (its renderer died) stays in MainActivity.back_asked_ns when the page is
 * made again: back_leaves then takes the first Back on the NEW page, any time later, as "the page hangs" and closes
 * the screen instead of going back a page or closing the open dialog.
 */
public class test_review_final4_opus {
    final test_share h = new test_share();

    @Before
    public void setup() throws Exception {
        h.setup();
    }

    @After
    public void tear() throws Exception {
        h.tear();
    }

    @Test
    public void fr4_o1_a_socket_that_held_a_minute_and_was_reset_is_opened_again_after_4_s() throws Exception {
        assumeTrue("the engine over JNI (cargo build --release in rust/)", test_share.native_loaded());
        h.use_relay();
        h.r.cut_after_status = true;
        share_store.update(h.dir, (x) -> share_store.with_consent(x, true));
        assertEquals(share_sender.STARTED, share_sender.start(h.dir, null));
        assertTrue("two short sockets first", test_share.wait_for(() -> h.r.sockets.get() == 2, 15_000));
        h.r.cut_after_status = false;
        // the second one may still read the old switch: whichever socket lives is the one held
        assertTrue("then one that stays", test_share.wait_for(() -> h.r.sockets.get() >= 2
                && h.r.texts.stream().anyMatch((t) -> t.contains("\"slot\":\"data0\"")) && live_for(1000), 30_000));
        final int n = h.r.sockets.get();
        Thread.sleep(share_logic.STEADY_MS + 1500);
        assertEquals("premise: the same socket held over a minute", n, h.r.sockets.get());
        assertEquals("premise: live", "live", share_sender.status(h.dir).optString("state"));
        final Socket s;
        synchronized (h.r.open) {
            s = h.r.open.get(h.r.open.size() - 1);
        }
        s.setSoLinger(true, 0); // close = RST: a reset, not a clean end
        final long t0 = System.nanoTime();
        s.close();
        assertTrue("premise: the share saw the end", test_share.wait_for(() -> "retry".equals(share_sender.status(h.dir).optString("state")), 3000));
        assertFalse("premise: it ended by an exception", share_sender.status(h.dir).optString("why").isEmpty());
        final boolean again = test_share.wait_for(() -> h.r.sockets.get() > n, 25_000);
        final long took = (System.nanoTime() - t0) / 1_000_000L;
        assertTrue("premise: it is opened again", again);
        assertTrue("FR4-O1: a socket that held over a minute was opened again after " + took + " ms, not about "
                + share_logic.RETRY_MIN_MS + " ms: its up time is lost when it ends by an exception", took < share_logic.RETRY_MIN_MS + 2500);
    }

    boolean live_for(long ms) {
        final int n = h.r.sockets.get();
        final long end = System.nanoTime() + ms * 1_000_000L;
        while (System.nanoTime() < end) {
            if (h.r.sockets.get() != n || !"live".equals(share_sender.status(h.dir).optString("state")))
                return false;
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                return false;
            }
        }
        return true;
    }

    @Test
    public void fr4_o2_a_back_the_dead_page_never_answered_does_not_close_the_new_page() {
        final MainActivity a = new MainActivity();
        a.page_ready = true;
        a.back_asked_ns = 1; // on_back asked the page; its renderer died before "back_done"
        try {
            a.make_web(); // onRenderProcessGone, or onStart; the JVM has no WebView, so it ends early
        } catch (RuntimeException | LinkageError e) {
            // android.jar stubs
        }
        assertFalse("premise: make_web started a new page", a.page_ready);
        final long later = a.back_asked_ns + 10 * MainActivity.BACK_WAIT_NS;
        assertFalse("FR4-O2: the first Back on the page made again closes the screen: the Back the dead page never answered "
                + "is still counted against the new one", web_logic.back_leaves(true, a.back_asked_ns, later, MainActivity.BACK_WAIT_NS));
    }
}
