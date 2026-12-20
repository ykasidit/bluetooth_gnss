package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Pattern;

/**
 * Final review round 3 (reviewer Opus): the Java host after phase 8 (MainActivity's lifecycle).
 *
 * FR3-O1  MainActivity is the launcher activity AND the target of the tile, the widget, the notification's
 * Disconnect and Tasker's bluetooth.CONNECT / DISCONNECT. onCreate makes the WebView (make_web: new WebView(this))
 * BEFORE it hands the launch intent to handleExternalIntent, and nothing catches a failure there. `new WebView`
 * throws (an AndroidRuntimeException from WebViewFactory.getProvider: MissingWebViewPackageException "Failed to load
 * WebView provider: No WebView installed", or the provider being replaced while the Android System WebView / Chrome
 * update installs) on a phone whose WebView is disabled, missing or mid-update: the app dies at start, and a tile or
 * Tasker CONNECT that lands in that moment connects nothing (the intent is never read); the same throw from
 * make_web in onStart (a renderer that went while hidden) leaves on_start's bindService undone, and the next onStop's
 * unbindService of a connection never bound throws IllegalArgumentException. Before phase 8 the screen needed no
 * WebView at all, so this is new with the web screen. Suggested: read the intent first (or whatever make_web does),
 * make the WebView inside a try that logs once, shows a plain native message ("Android System WebView is not
 * available - update or enable it") and retries at the next onStart; bind in on_start before make_web.
 *
 * FR3-O2  onRenderProcessGone writes a plain Log.d line and makes the page again at once, every time, without the
 * reason (RenderProcessGoneDetail.didCrash: our renderer crashed, or Android killed it for memory) and without a
 * count or a bound. A renderer that goes again on every load (low memory on a small tablet loading the map) is a
 * loop of WebViews made and lost, one trace line each: CLAUDE.md section 5, "a repeating failure is one line per
 * change plus a count" (Log.repeat), and section 4, "bounded everything, with the number stated" (retries per hour).
 * The trace is how the owner reads the phone test; the line must say crashed / killed.
 */
public class test_review_final3_opus {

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

    @Test
    public void fr3_o1_a_webview_that_cannot_be_made_stops_neither_the_screen_nor_the_intent() throws Exception {
        final String main = src("com/clearevo/bluetooth_gnss/MainActivity.java");
        final String on_create = body_of(main, "protected void onCreate(");
        final String make_web = body_of(main, "void make_web()");
        assertTrue("premise: onCreate and make_web found", !on_create.isEmpty() && !make_web.isEmpty());
        assertTrue("premise: make_web makes the WebView", make_web.contains("new WebView(this)"));
        final int intent_at = on_create.indexOf("handleExternalIntent(getIntent())");
        final int web_at = on_create.indexOf("make_web()");
        assertTrue("premise: onCreate hands the launch intent on and makes the page", intent_at >= 0 && web_at >= 0);
        // the WebView's construction is guarded: a try whose catch takes what WebViewFactory throws
        final boolean guarded = Pattern.compile("try\\s*\\{[^}]*new WebView\\(this\\)[\\s\\S]*?catch\\s*\\(\\s*(?:final\\s+)?(?:Throwable|RuntimeException|android\\.util\\.AndroidRuntimeException|AndroidRuntimeException)\\b")
                .matcher(make_web).find();
        assertTrue("FR3-O1: make_web runs `new WebView(this)` unguarded, before onCreate reads the launch intent: a missing, "
                + "disabled or updating Android System WebView (WebViewFactory.getProvider throws) kills the app at start and a "
                + "tile / widget / Tasker bluetooth.CONNECT or DISCONNECT that lands then is never handled; a throw from onStart's "
                + "make_web skips bindService and the next onStop's unbindService throws", guarded);
    }

    @Test
    public void fr3_o2_a_renderer_that_keeps_going_is_counted_and_bounded() throws Exception {
        final String main = src("com/clearevo/bluetooth_gnss/MainActivity.java");
        final String gone = body_of(main, "public boolean onRenderProcessGone(");
        assertTrue("premise: onRenderProcessGone found", !gone.isEmpty());
        assertTrue("premise: it makes the page again", gone.contains("make_web()"));
        assertTrue("FR3-O2: onRenderProcessGone writes a plain Log.d per renderer lost: a renderer lost at every load is one "
                + "trace line per loss (CLAUDE.md section 5: a repeating failure goes through Log.repeat, one line plus a count)",
                gone.contains("Log.repeat("));
        assertTrue("FR3-O2: the line does not say whether the renderer crashed or Android killed it (RenderProcessGoneDetail.didCrash())",
                gone.contains("didCrash()"));
    }
}
