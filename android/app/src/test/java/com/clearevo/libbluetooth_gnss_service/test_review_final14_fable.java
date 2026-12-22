package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertTrue;

import android.app.Service;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Final review round 14 (Fable), "Android is not the JVM": what Android does to the app's one process, and what a
 * broadcast receiver may start. Each test fails on master 8b4d605 for the reason its message gives.
 *
 * F1 (major)  Since phase 8 the foreground location service lives in the process that loads Android System WebView
 *     (MainActivity makes a WebView; the manifest gives no component its own process). Android kills every process
 *     that has loaded a package when that package is replaced: WebViewFactory registers the dependency
 *     (frameworks/base core/java/android/webkit/WebViewFactory.java, ActivityManager.addPackageDependency) and
 *     ProcessList.killPackageProcessesLSP takes a process whose pkgDeps hold the package, whatever its state (a
 *     foreground service and the top app included: forceStopPackage passes no minimum adj; the reason recorded is
 *     ApplicationExitInfo.REASON_DEPENDENCY_DIED). WebViewUpdateServiceImpl says so itself: "The framework only kills
 *     dependents of packages that are being removed" (android-14.0.0_r75). So every Play Store update of Android
 *     System WebView (or of Chrome where Chrome is the provider) ends a running session: the receiver link, the mock
 *     providers' feed, the recording, NTRIP. On Android 14+ onStartCommand answers START_NOT_STICKY
 *     (restart_policy), so nothing starts again and nothing is said: the notification just goes, the map app's
 *     position stops (the test providers stay registered: the known "no clean-up after a kill"). Below 14 the start
 *     is redelivered (Android 12-13: refused in the background, the "open Bluetooth GNSS to connect" notice; 8-11:
 *     reconnects). The Flutter builds loaded no WebView: this is new with the web screen.
 *     The test takes either way out it can see from the JVM: the service (or the screen) in its own process, or a
 *     restart asked for on Android 14+ so that the refusal notice tells the person. Which one is the owner's call.
 *
 * F3 (minor)  StartConnectionReceiver / Autostart on Android 12+ "forward" a Tasker broadcast (bluetooth.CONNECT,
 *     tasker.MOCK) with context.startActivity. From Android 10 an app without a visible window may not start an
 *     activity (developer.android.com/guide/components/activities/background-starts): the call returns normally,
 *     nothing opens, nothing connects. The trace says "forwarding ... to MainActivity" and nothing else, and the
 *     person is told nothing (the README asks for Target Activity; a profile kept from Android 11 just stops
 *     working). A notification the person can tap ("Tap to connect", as the boot refusal has) may start it.
 *
 * Run: cd android && ./gradlew :app:testBtgnssDebugUnitTest --tests '*test_review_final14_fable'
 */
public class test_review_final14_fable {
    static File app() {
        final File here = new File("src/main/AndroidManifest.xml");
        return here.isFile() ? new File(".") : new File("android/app");
    }

    static String read(String rel) throws Exception {
        return new String(Files.readAllBytes(new File(app(), rel).toPath()), StandardCharsets.UTF_8);
    }

    /** The android:process of the first tag that names the component, "" when it has none. */
    static String process_of(String manifest, String tag, String name) {
        final Matcher m = Pattern.compile("<" + tag + "\\b[^>]*android:name=\"" + Pattern.quote(name) + "\"[^>]*>", Pattern.DOTALL).matcher(manifest);
        assertTrue("premise: the manifest declares " + name, m.find());
        final Matcher p = Pattern.compile("android:process=\"([^\"]*)\"").matcher(m.group());
        return p.find() ? p.group(1) : "";
    }

    // ---- F1

    @Test
    public void f1_a_webview_update_does_not_end_a_session_without_a_word() throws Exception {
        final String manifest = read("src/main/AndroidManifest.xml");
        assertTrue("premise: the screen is a WebView, made in MainActivity's process",
                read("src/main/java/com/clearevo/bluetooth_gnss/MainActivity.java").contains("new WebView(this)"));
        final String svc = process_of(manifest, "service", "com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service");
        final String act = process_of(manifest, "activity", ".MainActivity");
        final Matcher app_proc = Pattern.compile("<application\\b[^>]*android:process=", Pattern.DOTALL).matcher(manifest);
        final boolean own_process = !svc.equals(act) && !app_proc.find();
        final boolean restarted_on_14 = bluetooth_gnss_service.restart_policy(34) != Service.START_NOT_STICKY
                && bluetooth_gnss_service.restart_policy(36) != Service.START_NOT_STICKY;
        assertTrue("The receiver service runs in the process that loads Android System WebView (service process \"" + svc
                + "\", screen process \"" + act + "\"). Android kills every process that loaded the WebView package when the"
                + " Play Store updates it (ProcessList.killPackageProcessesLSP: pkgDeps, reason DEPENDENCY_DIED), a foreground"
                + " service included: a running session ends in the middle of a drive. On Android 14+ restart_policy answers"
                + " START_NOT_STICKY, so nothing starts again and nothing tells the person (no notification, the map app's"
                + " position just stops). Neither way out is taken: the service is not in a process of its own, and no"
                + " restart is asked for on Android 14+ (whose refusal notice would say \"open Bluetooth GNSS to connect\").",
                own_process || restarted_on_14);
    }

    // ---- F3

    /** The Android 12+ branch of a receiver: from its SDK test to the branch's return. */
    static String forward_branch(String src) {
        final int at = src.indexOf("Build.VERSION.SDK_INT >= Build.VERSION_CODES.S");
        assertTrue("premise: the receiver has an Android 12+ branch", at > 0);
        final int start = src.indexOf("startActivity(", at);
        assertTrue("premise: the branch forwards with startActivity (a background activity start)", start > at);
        final int end = src.indexOf("return;", start);
        assertTrue("premise: the branch ends with a return", end > start);
        return src.substring(at, end);
    }

    @Test
    public void f3_a_tasker_broadcast_android_does_not_let_through_is_told() throws Exception {
        for (String name : new String[] {"StartConnectionReceiver", "Autostart"}) {
            final String branch = forward_branch(read("src/main/java/com/clearevo/bluetooth_gnss/" + name + ".java"));
            assertTrue(name + " on Android 12+ only calls startActivity from a broadcast receiver. With no window of this app"
                    + " on screen (the case for a Tasker broadcast) Android 10+ blocks that start and reports nothing to the"
                    + " caller: startActivity returns, no screen opens, no service starts. The branch posts no notification"
                    + " and writes only \"forwarding ... to MainActivity\": the person's profile does nothing and nothing says"
                    + " why. Branch: " + branch.replaceAll("\\s+", " "),
                    Pattern.compile("notif|NotificationManager", Pattern.CASE_INSENSITIVE).matcher(branch).find());
        }
    }
}
