package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Pattern;

/**
 * Final review round 1 (Opus), build / release and boundaries. Each test fails on the defect it names.
 */
public class test_review_final1_opus {

    static String src(String rel) throws Exception {
        File f = new File("src/main/java/" + rel);
        if (!f.isFile())
            f = new File("app/src/main/java/" + rel);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    static String body_of(String text, String signature) {
        final int at = text.indexOf(signature);
        if (at < 0)
            return "";
        int depth = 0;
        for (int i = text.indexOf('{', at); i < text.length(); i++) {
            final char c = text.charAt(i);
            if (c == '{')
                depth++;
            else if (c == '}' && --depth == 0)
                return text.substring(at, i + 1);
        }
        return "";
    }

    /**
     * FR1-O1: the tile, the widget and Tasker start MainActivity with bluetooth.CONNECT / bluetooth.DISCONNECT in a
     * new task (surface_shell.intent_for: FLAG_ACTIVITY_NEW_TASK; taskAffinity ""), so that intent is the task's base
     * intent. When Android has killed the process and the person comes back from Recents, the activity is created
     * again WITH that same base intent (FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY, a saved-state bundle); onCreate hands it
     * to handleExternalIntent again: a session the person had Disconnected is connected again and mock locations go
     * out (start_mark counts stops from 0 in the new process, so the R8 stale-start check does not catch it), or a
     * running boot / Tasker session is disconnected by a stale DISCONNECT. The setAction(null) the handler does is in
     * memory only; the restored intent still carries the action.
     */
    @Test
    public void fr1_o1_intent_replayed_from_recents_is_not_handled_again() throws Exception {
        final String main = src("com/clearevo/bluetooth_gnss/MainActivity.java");
        final String on_create = body_of(main, "protected void onCreate(");
        assertTrue("onCreate not found", !on_create.isEmpty());
        assertTrue("onCreate must hand the launch intent to handleExternalIntent (premise)",
                on_create.contains("handleExternalIntent(getIntent())"));
        final boolean guarded = on_create.contains("FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY")
                || Pattern.compile("if\\s*\\(\\s*b\\s*==\\s*null[^)]*\\)\\s*[^;]*handleExternalIntent", Pattern.DOTALL).matcher(on_create).find();
        assertTrue("FR1-O1: MainActivity.onCreate runs handleExternalIntent(getIntent()) also when the activity is recreated from "
                + "Recents after the process was killed (FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY / a saved-state bundle): the tile's, "
                + "widget's or Tasker's bluetooth.CONNECT is replayed and connects a session the person had stopped", guarded);
    }
}
