package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import androidx.webkit.JavaScriptExecutionException;
import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebViewOutcomeReceiver;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Final review round 1 (reviewer Fable): the app end to end on the first day, the Java host.
 *
 * F1  MainActivity answers a page through `reply`, the JavaScriptReplyProxy, and takes that proxy only
 * from the page's {"k":"ready"} message (on_msg "ready"). The page posts "ready" as the LAST statement
 * of app.js, after nav.js (imported by app.js) has already posted {"k":"call","method":"prefs_all"}
 * (nav.js start() -> prefs.js loadPrefs()); order seen in headless Chromium: listen settings, call
 * prefs_all, ready. prefs_all is answered at once on the main thread (app_calls.handle_web ->
 * result.success -> runOnUiThread runs inline -> send()), while `reply` is still null: send() returns
 * false and the answer is gone (it is answered once). On a phone the page then waits bridge.js CALL_MS
 * 20 s, loadPrefs() throws "timeout", nav.js goes on "with the defaults" and the settings are never
 * read in that run: the chosen receiver is unknown ("Choose receiver and connect"), every setting shows
 * its default, and the start steps run on defaults: ensureProfiles() stores a new one-profile
 * `ntrip_profiles` over the stored list, followSettings() pushes default settings into
 * last_connect_dev.json (Tasker / tile / boot starts), set_experimental says everything is off.
 * The page harness's fake Java answers through window.btgnss.onmessage at any time, so no browser
 * check sees it. The JVM cannot run send() (WebViewFeature has no WebView there), so the test asks for
 * what the fix needs: the proxy that came with a message is the one its answer can go to.
 *
 * F2  onCreate runs app.handleExternalIntent(getIntent()) for every creation. handleExternalIntent
 * clears the action only on this process's Intent object; Android keeps the task's original intent and
 * gives it again when the activity is made again after the process was killed (savedInstanceState is
 * not null) and when the task is opened from Recents after Back (FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY).
 * A screen first opened by the tile, the widget or Tasker (bluetooth.CONNECT) therefore connects again
 * when the person only opens the app later, and one first opened by bluetooth.DISCONNECT ends a running
 * session (one started at boot or by auto-reconnect) when it is opened from Recents.
 */
public class test_review_final1_fable {

    static String src(String name) throws Exception {
        File f = new File("src/main/java/com/clearevo/bluetooth_gnss/" + name);
        if (!f.isFile())
            f = new File("app/src/main/java/com/clearevo/bluetooth_gnss/" + name);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    static final class proxy extends JavaScriptReplyProxy {
        final List<String> got = new ArrayList<>();

        @Override
        public void postMessage(String m) {
            got.add(m);
        }

        @Override
        public void postMessage(byte[] m) {
            got.add("bytes");
        }

        @Override
        public void executeJavaScript(String js, WebViewOutcomeReceiver<String, JavaScriptExecutionException> r) {
            got.add("js");
        }
    }

    @Test
    public void f1_a_call_before_ready_can_be_answered() {
        final MainActivity a = new MainActivity();
        final proxy p = new proxy();
        assertEquals("premise: no page has spoken yet", null, a.reply);
        // nav.js's first message that needs an answer, before app.js's last line posts "ready" (a refused
        // method here: it is answered on the spot, as prefs_all is, without a Context)
        a.on_msg("{\"k\":\"call\",\"id\":1,\"method\":\"not a method\",\"args\":null}", p);
        assertSame("a call that came before the page's \"ready\" has nothing to be answered through: its answer "
                + "(prefs_all at every start) is dropped and the page waits 20 s, then runs on default settings", p, a.reply);
    }

    @Test
    public void f2_a_restored_or_from_recents_screen_does_not_run_its_first_intent_again() throws Exception {
        final String w = src("MainActivity.java");
        final Matcher m = Pattern.compile("protected void onCreate\\(@Nullable Bundle (\\w+)\\) \\{(.*?)\\n    \\}", Pattern.DOTALL).matcher(w);
        assertTrue("premise: onCreate found", m.find());
        final String b = m.group(1), body = m.group(2);
        assertTrue("premise: onCreate hands the launch intent to handleExternalIntent", body.contains("handleExternalIntent("));
        final String rest = body.replace("super.onCreate(" + b + ")", "");
        final boolean asks_restored = Pattern.compile("\\b" + Pattern.quote(b) + "\\b").matcher(rest).find();
        final boolean asks_history = (w + src("app_calls.java") + src("web_logic.java")).contains("FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY");
        assertTrue("onCreate runs the intent the screen was first opened with (bluetooth.CONNECT / DISCONNECT from the tile, "
                + "the widget or Tasker) again when Android makes the screen again after the process was killed: it never "
                + "looks at its saved state", asks_restored);
        assertTrue("an intent given again from Recents (FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) connects or disconnects again",
                asks_history);
    }
}
