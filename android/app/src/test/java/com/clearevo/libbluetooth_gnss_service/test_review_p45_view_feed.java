package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.AbstractMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Review of batray_merge phase 4 (the web screen's feed), reviewer Fable.
 *
 * P4-3  view_feed.java event(): `catch (Throwable t) { native_ok = false; }` is meant for a JVM
 * without the native library, but it also takes whatever json_of throws for ONE event (a map changed
 * under the iteration: ConcurrentModificationException, the trace MainActivity's handler quotes; an
 * OutOfMemoryError building a big line; a value whose toString() throws) and then turns the feed off
 * for the life of the process, without a line in the trace. The web screen then shows its last
 * state for good while the Flutter screen goes on: "a lifecycle that throws is logged and restarted
 * ... never ends silently" (CLAUDE.md, long-running service rules).
 */
public class test_review_p45_view_feed {

    boolean ok0;

    @Before
    public void open() {
        ok0 = view_feed.native_ok;
    }

    @After
    public void close() {
        view_feed.native_ok = ok0;
    }

    // a map whose iteration fails once, as a HashMap changed by another thread does
    static final class torn extends AbstractMap<String, Object> {
        @Override
        public Set<Map.Entry<String, Object>> entrySet() {
            throw new java.util.ConcurrentModificationException();
        }
    }

    @Test
    public void p4_3_one_event_that_cannot_be_written_does_not_end_the_feed() {
        assumeTrue("host librust_lib_bluetooth_gnss.so (cargo build --release in rust/)", test_longrun.native_loaded());
        view_feed.native_ok = true;
        NativeParser.view_reset(3);
        final long v0 = NativeParser.view_version();
        final Map<String, Object> good = new HashMap<>();
        good.put("p45_probe", 1);
        view_feed.event(good);
        assertTrue("premise: an event reaches the view", NativeParser.view_version() > v0);

        view_feed.event(new torn()); // one bad event
        final long v1 = NativeParser.view_version();
        view_feed.event(good);
        assertTrue("the next event still reaches the view (feed switched off: native_ok=" + view_feed.native_ok + ")",
                NativeParser.view_version() > v1);
        final long v2 = NativeParser.view_version();
        view_feed.tick();
        assertTrue("and so does the tick", NativeParser.view_version() > v2);
    }
}
