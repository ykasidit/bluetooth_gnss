package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Review round R20, reviewer C: the Android main thread and the activity's lifecycle.
 *
 * R20-C1: the method-channel handler runs on the main thread and did slow work there:
 * "list_launchable_apps" (queryIntentActivities + loadLabel for every app: each label is read
 * from that app's package, seconds on a phone with hundreds of apps), "open_map_file"
 * (openFileDescriptor of a document another app provides: a cloud provider fetches the file
 * first) and the picked file's name query (a call into the provider's process). They now run
 * through main_work and are answered later.
 *
 * R20-C2: a pick in flight when the activity is destroyed is answered (nothing chosen).
 *
 * R20-C3: "get_ntrip_cb_count" and "disconnect" read m_service, the service this activity was
 * LAST bound to: after onStop it is not the running one (a session Tasker or the tile started
 * while the app was in the background runs in a new service object until onServiceConnected),
 * so the count came from a closed session and Disconnect closed nothing - and stopService does
 * not end a service the activity is binding to.
 *
 * The handler is a lambda in configureFlutterEngine and cannot run on a JVM (as the other
 * MainActivity tests): its wiring is read from the source; main_work itself runs here.
 */
public class test_review_r20c {
    static String main() throws Exception {
        return test_review_r14c_surface.src("app_calls.java"); // the handler (phase 4/8)
    }

    static String handler() throws Exception {
        final String m = main();
        final int from = m.indexOf("public void handle(final app_call call");
        final int to = m.indexOf("// the end of handle()", from);
        assertTrue("the handler", from > 0 && to > from);
        return m.substring(from, to);
    }

    // one handler branch: from its method test to the next one
    static String branch(String method) throws Exception {
        final String h = handler();
        final int from = h.indexOf("call.method.equals(\"" + method + "\")");
        assertTrue("premise: " + method + " is a handler", from > 0);
        final int to = h.indexOf("} else if (call.method.equals(", from);
        return h.substring(from, to < 0 ? h.length() : to);
    }

    // a method's body: from its declaration to the first closing brace at member depth
    static String body(String decl) throws Exception {
        final String m = main();
        final int from = m.indexOf(decl);
        assertTrue("premise: " + decl, from > 0);
        final int to = m.indexOf("\n    }\n", from);
        assertTrue(to > from);
        return m.substring(from, to);
    }

    static void wait_free(AtomicInteger live) throws Exception {
        for (int i = 0; i < 300 && live.get() != 0; i++)
            Thread.sleep(10);
    }

    // ---- R20-C1: main_work ----

    @Test(timeout = 20000)
    public void r20_c1_a_slow_job_does_not_hold_the_caller_and_is_answered_later() throws Exception {
        final AtomicInteger live = new AtomicInteger(0);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch answered = new CountDownLatch(1);
        final AtomicReference<String> got = new AtomicReference<>();
        final long t0 = System.nanoTime();
        final boolean started = main_work.run(live, "slow", () -> {
            release.await(10, TimeUnit.SECONDS);
            return "done";
        }, "fallback", v -> {
            got.set(v);
            answered.countDown();
        });
        final long held_ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(started);
        assertTrue("the caller (the main thread) went on at once, held " + held_ms + " ms", held_ms < 1000);
        assertFalse("not answered while the job runs", answered.await(200, TimeUnit.MILLISECONDS));
        release.countDown();
        assertTrue("answered when the job is done", answered.await(5, TimeUnit.SECONDS));
        assertEquals("done", got.get());
        wait_free(live);
        assertEquals("its place is free again", 0, live.get());
    }

    @Test(timeout = 20000)
    public void r20_c1_jobs_that_hang_are_bounded_and_one_more_is_answered_at_once() throws Exception {
        final AtomicInteger live = new AtomicInteger(0);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch all = new CountDownLatch(main_work.LIVE_MAX);
        final List<String> late = java.util.Collections.synchronizedList(new ArrayList<>());
        for (int i = 0; i < main_work.LIVE_MAX; i++) {
            assertTrue(main_work.run(live, "hang", () -> {
                release.await(10, TimeUnit.SECONDS);
                return "late";
            }, "fallback", v -> {
                late.add(v);
                all.countDown();
            }));
        }
        final AtomicReference<String> got = new AtomicReference<>();
        final AtomicBooleanRan ran = new AtomicBooleanRan();
        assertFalse("no thread for one more", main_work.run(live, "hang", () -> {
            ran.ran = true;
            return "ran";
        }, "fallback", got::set));
        assertEquals("answered on the spot with its fallback: the app does not wait for good", "fallback", got.get());
        assertFalse(ran.ran);
        assertEquals(main_work.LIVE_MAX, live.get());
        release.countDown();
        assertTrue(all.await(5, TimeUnit.SECONDS));
        assertEquals(main_work.LIVE_MAX, late.size());
        wait_free(live);
        // places are free again
        final CountDownLatch again = new CountDownLatch(1);
        assertTrue(main_work.run(live, "quick", () -> "ran", "fallback", v -> {
            got.set(v);
            again.countDown();
        }));
        assertTrue(again.await(5, TimeUnit.SECONDS));
        assertEquals("ran", got.get());
    }

    static final class AtomicBooleanRan {
        volatile boolean ran = false;
    }

    @Test(timeout = 20000)
    public void r20_c1_a_job_that_throws_is_answered_with_its_fallback() throws Exception {
        final AtomicInteger live = new AtomicInteger(0);
        final CountDownLatch answered = new CountDownLatch(1);
        final AtomicReference<Object> got = new AtomicReference<>("unset");
        assertTrue(main_work.<Object>run(live, "throws", () -> {
            throw new java.io.FileNotFoundException("no such file");
        }, null, v -> {
            got.set(v);
            answered.countDown();
        }));
        assertTrue(answered.await(5, TimeUnit.SECONDS));
        assertNull(got.get());
        wait_free(live);
        assertEquals(0, live.get());
    }

    @Test
    public void r20_c1_the_app_list_is_made_off_the_main_thread() throws Exception {
        final String b = branch("list_launchable_apps");
        assertFalse("every app's label is not read in the handler's turn:\n" + b, b.contains("= launchable_apps()"));
        assertTrue("it runs as a main_work job:\n" + b, b.contains("main_work.run("));
        assertTrue("and is answered on the main thread:\n" + b, b.contains("m_handler.post("));
        assertTrue("answered later, so the handler's end does not answer it again:\n" + b, b.contains("return;"));
    }

    @Test
    public void r20_c1_a_map_file_is_opened_off_the_main_thread() throws Exception {
        final String open = body("void open_map_file(");
        final int job = open.indexOf("main_work.");
        final int fd = open.indexOf("openFileDescriptor(");
        assertTrue("the provider is asked inside a main_work job:\n" + open, job > 0 && fd > job);
        // the descriptor is kept on the main thread, and only when no other file was asked for meanwhile
        final String done = body("HashMap<String, Object> map_file_opened(");
        assertTrue("an open that ended after a newer open or close is closed, not kept:\n" + done,
                done.contains("gen != m_map_gen") && done.contains(".close()"));
        assertTrue(body("void close_map_file(").contains("m_map_gen++"));
    }

    @Test
    public void r20_c1_a_picked_files_name_is_asked_off_the_main_thread() throws Exception {
        for (String decl : new String[] {"void map_file_picked(", "void demo_file_picked("}) {
            final String b = body(decl);
            assertFalse("no question to the file's provider in onActivityResult's turn:\n" + b, b.contains(".query("));
            assertTrue(b, b.contains("main_work.run("));
        }
    }

    // ---- R20-C2 ----

    @Test
    public void r20_c2_every_pick_in_flight_is_answered_when_the_activity_is_destroyed() throws Exception {
        final String m = main();
        final String drop = body("void answer_pending_picks(");
        final Matcher f = Pattern.compile("app_result (m_\\w+) = null;").matcher(m);
        int n = 0;
        while (f.find()) {
            n++;
            assertTrue("the pick kept in " + f.group(1) + " is answered:\n" + drop, drop.contains(f.group(1)));
        }
        assertTrue("premise: the six picks' fields were found, got " + n, n >= 6);
        final String destroy = body("public void on_destroy()");
        assertTrue(destroy, destroy.contains("answer_pending_picks();"));
        // each host hands its onDestroy on before its own super.onDestroy() (Flutter's engine goes there)
        for (String host : new String[] {"MainActivity.java", "web_activity.java"}) {
            final String h = test_review_r14c_surface.src(host);
            final String d = h.substring(h.indexOf("void onDestroy()"));
            assertTrue(host + " calls app.on_destroy()", d.contains("app.on_destroy();"));
            assertTrue(host + ": before the engine goes", d.indexOf("app.on_destroy();") < d.indexOf("super.onDestroy()"));
        }
    }

    // ---- R20-C3 ----

    @Test
    public void r20_c3_no_handler_asks_the_service_it_was_last_bound_to() throws Exception {
        final String h = handler();
        assertTrue("premise: the handlers use state_source", h.contains("Util.state_source(mBound, m_service, bluetooth_gnss_service.curInstance)"));
        final Matcher use = Pattern.compile("m_service(.{0,40})").matcher(h);
        while (use.find()) {
            assertTrue("m_service is only handed on with mBound and the running service, found: m_service" + use.group(1),
                    use.group(1).startsWith(", bluetooth_gnss_service.curInstance"));
        }
        assertTrue(branch("get_ntrip_cb_count").contains("Util.state_source("));
        assertTrue(branch("disconnect").contains("Util.state_source("));
    }
}
