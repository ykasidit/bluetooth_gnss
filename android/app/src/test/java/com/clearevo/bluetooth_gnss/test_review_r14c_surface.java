package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.surface_rules;
import com.clearevo.libbluetooth_gnss_service.test_review_round1;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/*
 * Review round R14, reviewer C: the tile and the widget outside a session.
 * R14-C1 the redraw gate knew only the session's state (snap key): idle stays idle, so a new
 * process never redrew the "Connected ..." a killed one left on the widget, and a change of the
 * saved receiver or of an experimental switch never changed the text or what a tap does.
 * R14-C2 Settings told a running service of a changed experimental switch only when the
 * activity was bound to it.
 */
public class test_review_r14c_surface {

    static Map<String, Object> bt() {
        final Map<String, Object> a = new HashMap<>();
        a.put("bdaddr", "00:11:22:33:44:55");
        return a;
    }

    static Map<String, Object> usb() {
        final Map<String, Object> a = new HashMap<>();
        a.put(bluetooth_gnss_service.BT_ARG_SOURCE, bluetooth_gnss_service.SOURCE_USB);
        return a;
    }

    // ---- R14-C1 ----

    @Test
    public void a_new_process_redraws_once_whatever_the_state() {
        surface_shell.s_view.set(null); // a new process
        surface_shell.s_shown.set(null);
        final surface_rules.view idle = surface_rules.view_of(surface_rules.NONE, surface_rules.last_of(bt()), true);
        assertTrue("the first look of a process draws: a killed one may have left anything", surface_shell.refresh_due(idle));
        assertFalse("the same drawing again draws nothing", surface_shell.refresh_due(idle));
        assertFalse(surface_shell.refresh_due(surface_rules.view_of(null, surface_rules.last_of(bt()), true)));
    }

    @Test
    public void idle_changes_the_session_gate_cannot_see_are_redrawn() {
        final surface_rules.last none = surface_rules.last_of(null);
        final surface_rules.last saved = surface_rules.last_of(bt());
        final surface_rules.last gated = surface_rules.last_of(usb());
        assertEquals("premise: a USB receiver needs its experimental switch", Collections.singletonList("usb"), gated.features);
        surface_shell.s_view.set(null);
        surface_shell.s_shown.set(null);
        assertTrue(surface_shell.offer(surface_rules.NONE));
        assertTrue(surface_shell.refresh_due(surface_rules.view_of(surface_rules.NONE, none, true)));
        // the premise of the finding: the session's state is idle before and after each change
        assertFalse(surface_shell.offer(surface_rules.NONE));
        // a first receiver saved: "Choose a receiver in the app" / open -> "Not connected" / connect
        final surface_rules.view v1 = surface_rules.view_of(surface_rules.NONE, saved, true);
        assertEquals(surface_rules.ACT_CONNECT, v1.action);
        assertTrue(surface_shell.refresh_due(v1));
        // the saved receiver's experimental switch goes off, then on again
        final surface_rules.view off = surface_rules.view_of(surface_rules.NONE, gated, false);
        final surface_rules.view on = surface_rules.view_of(surface_rules.NONE, gated, true);
        assertEquals(surface_rules.ACT_OPEN, off.action);
        assertEquals(surface_rules.ACT_CONNECT, on.action);
        assertTrue(surface_shell.refresh_due(off));
        assertFalse(surface_shell.refresh_due(off));
        assertTrue(surface_shell.refresh_due(on));
        assertFalse("another receiver with the same drawing: nothing to redraw", surface_shell.refresh_due(v1));
    }

    @Test
    public void the_view_key_tells_every_part_of_a_drawing_apart() {
        final surface_rules.last saved = surface_rules.last_of(bt());
        final String idle = surface_rules.view_key(surface_rules.view_of(surface_rules.NONE, saved, true));
        final String a = surface_rules.view_key(surface_rules.view_of(new surface_rules.snap(surface_rules.CONNECTED, "GLO2", "Autonomous"), saved, true));
        final String b = surface_rules.view_key(surface_rules.view_of(new surface_rules.snap(surface_rules.CONNECTED, "GLO2", "RTK fixed"), saved, true));
        final String c = surface_rules.view_key(surface_rules.view_of(new surface_rules.snap(surface_rules.CONNECTED, "F9P", "RTK fixed"), saved, true));
        final String d = surface_rules.view_key(surface_rules.view_of(new surface_rules.snap(surface_rules.CONNECTING, "", null), saved, true));
        assertNotEquals(idle, a);
        assertNotEquals(a, b);
        assertNotEquals(b, c);
        assertNotEquals(d, idle);
        assertEquals("", surface_rules.view_key(null));
        assertEquals(a, surface_rules.view_key(surface_rules.view_of(new surface_rules.snap(surface_rules.CONNECTED, "GLO2", "Autonomous"), null, false)));
    }

    @Test
    public void no_context_refreshes_nothing_and_never_throws() {
        surface_shell.s_view.set(null);
        surface_shell.refresh(null);
        assertNull("nothing was recorded as drawn", surface_shell.s_view.get());
    }

    // a 10 Hz session still redraws once per change: publish's gate is unchanged
    @Test
    public void the_session_gate_is_unchanged() {
        surface_shell.s_shown.set(null);
        assertTrue(surface_shell.offer(new surface_rules.snap(surface_rules.CONNECTED, "GLO2", "Autonomous")));
        for (int i = 0; i < 1000; i++)
            assertFalse(surface_shell.offer(new surface_rules.snap(surface_rules.CONNECTED, "GLO2", "Autonomous")));
    }

    static String src(String name) throws Exception {
        File f = new File("src/main/java/com/clearevo/bluetooth_gnss/" + name);
        if (!f.isFile())
            f = new File("app/src/main/java/com/clearevo/bluetooth_gnss/" + name);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    static String after(String s, String mark, int n) {
        final int i = s.indexOf(mark);
        assertTrue("found: " + mark, i >= 0);
        return s.substring(i, Math.min(s.length(), i + n));
    }

    // the wiring: every way a process starts, and every change the idle drawing depends on
    @Test
    public void the_refresh_is_called_where_the_drawing_can_change() throws Exception {
        final String main = src("MainActivity.java");
        assertTrue("process start with the app", after(main, "trace_shell.start(", 300).contains("surface_shell.refresh("));
        final String calls = src("app_calls.java"); // the method handler (phase 4/8)
        assertTrue("saved connect settings", after(calls, "Util.queue_connect_args(", 400).contains("surface_shell.refresh("));
        assertTrue("experimental switches", after(calls, "call.method.equals(\"set_experimental\")", 1200).contains("surface_shell.refresh("));
        assertTrue("boot", after(src("Autostart.java"), "trace_shell.start(", 300).contains("surface_shell.refresh("));
        assertTrue("broadcast start", after(src("StartConnectionReceiver.java"), "trace_shell.start(", 300).contains("surface_shell.refresh("));
    }

    // ---- R14-C2 ----

    public static class svc_count extends bluetooth_gnss_service {
        int told;

        @Override
        public void exp_changed() {
            told++;
        }
    }

    @Test
    public void a_running_service_the_activity_is_not_bound_to_is_told_of_a_switch() throws Exception {
        final svc_count running = (svc_count) test_review_round1.alloc(svc_count.class);
        final svc_count bound = (svc_count) test_review_round1.alloc(svc_count.class);
        // after a resume, or a session a boot / Tasker start made: m_service is null, mBound false
        assertSame(running, Util.exp_tell(false, null, running));
        assertEquals("the running session's part that is now off stops", 1, running.told);
        assertSame(running, Util.exp_tell(true, null, running));
        assertEquals(2, running.told);
        assertSame(bound, Util.exp_tell(true, bound, running));
        assertEquals(1, bound.told);
        assertEquals("only one service is told", 2, running.told);
        assertNull("no service: nothing to tell", Util.exp_tell(false, null, null));
    }

    @Test
    public void set_experimental_tells_the_service_through_exp_tell() throws Exception {
        final String h = after(src("app_calls.java"), "call.method.equals(\"set_experimental\")", 1200);
        assertTrue(h, h.contains("Util.exp_tell(mBound, m_service, bluetooth_gnss_service.curInstance)"));
        assertFalse("not only a bound service", h.contains("m_service != null && mBound"));
    }
}
