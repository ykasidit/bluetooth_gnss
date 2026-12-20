package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.Test;

/**
 * Batray_merge phase 8 (2026-12-20): Flutter, flutter_rust_bridge and all Dart are gone; MainActivity is the
 * launcher and hosts the web screen; Error Prone + NullAway run on every Java compile. Source and build-file
 * checks: what must not come back, and the static-analysis wiring (a check that silently stops running looks
 * the same as a clean build).
 */
public class test_phase8_no_flutter {
    /** The app module's dir (the test JVM runs in android/app; tolerated from android/). */
    static File app() {
        return new File("src/main").isDirectory() ? new File(".") : new File("app");
    }

    static String read(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    static List<File> java_files(File dir) throws IOException {
        final List<File> out = new ArrayList<>();
        try (Stream<java.nio.file.Path> s = Files.walk(dir.toPath())) {
            s.filter(p -> p.toString().endsWith(".java")).forEach(p -> out.add(p.toFile()));
        }
        return out;
    }

    @Test
    public void no_flutter_in_the_app_sources_build_or_manifest() throws Exception {
        for (File f : java_files(new File(app(), "src/main/java")))
            for (String l : read(f).split("\n", -1))
                assertFalse(f + ": " + l.trim(), l.trim().startsWith("import io.flutter") || l.contains("FlutterActivity"));
        assertFalse("no io/flutter sources", new File(app(), "src/main/java/io/flutter").exists());
        final String gradle = read(new File(app(), "build.gradle"));
        assertFalse(gradle.contains("flutter-gradle-plugin") || gradle.contains("flutter {") || gradle.contains("flutter.version"));
        final String settings = read(new File(app(), "../settings.gradle"));
        assertFalse(settings.contains("flutter"));
        final String man = read(new File(app(), "src/main/AndroidManifest.xml"));
        assertFalse(man.contains("io.flutter") || man.contains("flutterEmbedding") || man.contains("web_activity"));
        final File root = new File(app(), "../..");
        for (String gone : new String[] {"lib", "pubspec.yaml", "rust_builder", "flutter_rust_bridge.yaml", "rust/src/api",
                "rust/src/frb_generated.rs", "build_batray.sh", "android/app/src/main/java/com/clearevo/bluetooth_gnss/web_activity.java"})
            assertFalse(gone + " came back", new File(root, gone).exists());
        assertFalse("no batray flavor", gradle.contains("batray {") || gradle.contains("com.clearevo.batray"));
    }

    @Test
    public void main_activity_is_the_launcher_and_the_one_web_host() throws Exception {
        final String man = read(new File(app(), "src/main/AndroidManifest.xml"));
        final int at = man.indexOf("android:name=\".MainActivity\"");
        assertTrue(at > 0);
        final String act = man.substring(at, man.indexOf("</activity>", at));
        assertTrue("launcher", act.contains("android.intent.action.MAIN") && act.contains("android.intent.category.LAUNCHER"));
        assertTrue("Tasker intents", act.contains("bluetooth.CONNECT") && act.contains("bluetooth.DISCONNECT") && act.contains("tasker.MOCK"));
        assertTrue("singleTop: an intent to the running screen goes to onNewIntent", act.contains("android:launchMode=\"singleTop\""));
        assertTrue("Back reaches the OnBackInvokedCallback on Android 13+", act.contains("android:enableOnBackInvokedCallback=\"true\""));
        assertEquals("one activity", 1, man.split("<activity", -1).length - 1);
        final String m = read(new File(app(), "src/main/java/com/clearevo/bluetooth_gnss/MainActivity.java"));
        assertTrue(m.contains("public class MainActivity extends Activity {"));
        assertTrue(m.contains("MAIN_ACTIVITY_CLASSNAME = \"com.clearevo.bluetooth_gnss.MainActivity\""));
        assertTrue(m.contains("app.handleExternalIntent(getIntent());") && m.contains("app.handleExternalIntent(intent);"));
        assertTrue("Back asks the page", m.contains("send(\"{\\\"k\\\":\\\"back\\\"}\")") && m.contains("case \"back_done\" -> on_back_done("));
        assertTrue("Android 13+ Back", m.contains("registerOnBackInvokedCallback("));
    }

    @Test
    public void error_prone_and_nullaway_are_wired_and_the_legacy_list_only_shrinks() throws Exception {
        final String g = read(new File(app(), "build.gradle"));
        assertTrue(g.contains("id \"net.ltgt.errorprone\""));
        assertTrue("warnings are errors", g.contains("\"-Werror\""));
        assertTrue(g.contains("error(\"NullAway\")"));
        // AGP 9: without these Error Prone never runs, silently (a probe with a known bug proved it)
        assertTrue(g.contains("annotationProcessor 'com.google.errorprone:error_prone_core:"));
        assertTrue(g.contains("annotationProcessor 'com.uber.nullaway:nullaway:"));
        final List<String> legacy = new ArrayList<>();
        for (String l : read(new File(app(), "errorprone_legacy.txt")).split("\n", -1))
            if (!l.trim().isEmpty() && !l.startsWith("#"))
                legacy.add(l.trim());
        // the list as it came (84 main + 124 test files): a file leaves once clean, none joins
        assertTrue("the legacy list grew: " + legacy.size(), legacy.size() <= 208);
        for (String l : legacy) {
            assertTrue("a listed file that is gone leaves the list: " + l, new File(app(), "src/" + l).isFile());
            assertTrue(l, l.startsWith("main/java/com/clearevo/") || l.startsWith("test/java/com/clearevo/"));
        }
        for (String fresh : new String[] {"MainActivity.java", "web_logic.java", "test_phase8_no_flutter.java"})
            for (String l : legacy)
                assertFalse("a phase 8 file is checked: " + fresh, l.endsWith("/" + fresh));
    }
}
