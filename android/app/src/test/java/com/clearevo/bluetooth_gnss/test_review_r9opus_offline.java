package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Review round 9 (Opus) of batray_merge phase 7, offline maps, at 459bff0 (engine a4730b5).
 *
 * R9-J1 (offline_map.start, R8S-2's t.start() catch; MainActivity.offline_get) Since R8S-2, start() returns false in two
 * cases: another download holds the slot, or no thread could be made (Android: OutOfMemoryError "pthread_create
 * failed" under memory pressure). offline_get reports every false as error "already_running", so in the second case
 * the page says "A download is already running." (offline-logic.js ERRORS) while none runs: the slot was freed, the
 * Download button is enabled and no bar or Cancel is shown. Public text must be true (CLAUDE.md "Content and honesty").
 * A JVM cannot make Thread.start() fail on demand, so this reads the two sources: the shell must not answer
 * "already_running" from start()'s false alone.
 */
public class test_review_r9opus_offline {
    static String src(String name) throws Exception {
        File f = new File("src/main/java/com/clearevo/bluetooth_gnss/" + name);
        if (!f.isFile())
            f = new File("app/src/main/java/com/clearevo/bluetooth_gnss/" + name);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void r9_j1_a_thread_that_could_not_start_is_not_told_as_already_running() throws Exception {
        final String om = src("offline_map.java");
        // since R10-J1 start_why() decides the reason: a thread that cannot start frees the slot and is NO_THREAD
        assertTrue("premise: start_why() frees the slot and answers NO_THREAD when t.start() throws",
                Pattern.compile("t\\.start\\(\\);\\s*\\}\\s*catch \\(Throwable e\\)[^}]*current\\.compareAndSet\\(j, null\\);\\s*return NO_THREAD;", Pattern.DOTALL)
                        .matcher(om).find());
        final String wa = src("MainActivity.java");
        assertTrue("offline_get tells NO_THREAD as cannot_start and BUSY as already_running, never one for the other",
                Pattern.compile("offline_map\\.BUSY\\.equals\\(why\\)\\)\\s*send_job\\(\"error\", \"already_running\"\\);\\s*else if \\(offline_map\\.NO_THREAD\\.equals\\(why\\)\\)\\s*send_job\\(\"error\", \"cannot_start\"\\);", Pattern.DOTALL)
                        .matcher(wa).find());
    }
}
