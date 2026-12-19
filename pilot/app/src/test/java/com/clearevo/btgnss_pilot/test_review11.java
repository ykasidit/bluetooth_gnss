// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
package com.clearevo.btgnss_pilot;

import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;

/**
 * Review round 11 (code as of 5597194).
 *
 * R11-M1 (medium-low; not run on a phone: read in AOSP ActivityStarter.complyActivityFlags) pilot_activity is a
 * standard-mode activity that owns process-wide things: its reader thread feeds the one NativeParser of the process,
 * its reporter thread writes the one pilot_report.json and adds to the one PSS ring, and it counts into the static
 * report (REP). Nothing keeps Android from making a second instance in the same task: a start whose intent differs
 * from the one the task was made with (measure.sh's `am start -n` has no action or category, the launcher's icon sends
 * MAIN / LAUNCHER; a package installer's Open button differs again) is "the root activity of the task, but with a
 * different intent" and gets a new instance on top. Then two shells run in one process (two WebViews and maps in the
 * memory numbers, two readers on one parser, offered doubled, dropped_hidden + 600 a minute, the report file written
 * in turn with the covered page's old measure, two PSS samples a minute) and the report does not say so. CLAUDE.md:
 * "One loop, one writer per lifecycle ... start refuses a second loop".
 * Fix: one instance however it is started - android:launchMode="singleTask" on the activity (a second start then
 * only brings it to the front); measure.sh also starts it as the launcher does (measure_sh_review11.test.mjs).
 */
public class test_review11 {
    static String manifest() throws Exception {
        final File f = new File(nmea_t.pilot_dir(), "app/src/main/AndroidManifest.xml");
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    /** The opening tag of the pilot's activity. */
    static String activity_tag(String xml) {
        final Matcher m = Pattern.compile("<activity\\b[^>]*android:name=\"\\.pilot_activity\"[^>]*>").matcher(xml);
        assertTrue("the manifest declares .pilot_activity", m.find());
        return m.group();
    }

    @Test
    public void premise_the_activity_is_the_exported_launcher_activity() throws Exception {
        final String xml = manifest();
        assertTrue(activity_tag(xml).contains("android:exported=\"true\""));
        assertTrue(xml.contains("android.intent.category.LAUNCHER"));
    }

    @Test
    public void r11_m1_the_activity_keeps_one_instance_however_it_is_started() throws Exception {
        final String tag = activity_tag(manifest());
        assertTrue("pilot_activity has the default launch mode: a start with another intent (adb's component-only one, then"
                + " the launcher's icon) puts a second instance on the first - two readers on the one parser, two report"
                + " writers, two WebViews in the memory numbers. Tag: " + tag,
                Pattern.compile("android:launchMode=\"(singleTask|singleInstance|singleInstancePerTask|singleTop)\"").matcher(tag).find());
    }
}
