package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

/** What a restart by Android takes from the session it ended (final 16). */
public class test_session_record {
    static Map<String, Object> map(Object... kv) {
        final Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2)
            m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    @Test
    public void a_starts_own_values_are_kept_and_its_one_time_keys_are_not() throws Exception {
        final Map<String, Object> saved = map("bdaddr", "A", "reconnect", true, "x", 3.0);
        final String r = session_record.of_start(map("bdaddr", "B", "reconnect", true, "x", 3, connect_reach.ARG_STARTED_BY, "boot",
                bluetooth_gnss_service.ARG_STOP_GEN, 7), saved);
        assertFalse(session_record.ended(r));
        assertEquals(map("bdaddr", "B", "reconnect", true, "x", 3.0), session_record.restart_args(saved, r));
    }

    @Test
    public void what_the_person_changed_since_wins() throws Exception {
        final String r = session_record.of_start(map("off", 25.0, "send", true, "host", "h"), map("off", 0.0, "send", true));
        final Map<String, Object> now = map("off", 5.0, "send", false);
        assertEquals(map("off", 5.0, "send", false, "host", "h"), session_record.restart_args(now, r));
    }

    @Test
    public void no_record_or_a_cut_one_is_the_saved_settings() {
        final Map<String, Object> saved = map("bdaddr", "A");
        for (String r : new String[] {null, "", "{", "{\"ended\":fal", "[]", "{\"keys\":\"bdaddr\"}"}) {
            assertEquals(saved, session_record.restart_args(saved, r));
            assertFalse(session_record.ended(r));
        }
        assertTrue(session_record.ended("{\"ended\":true}"));
    }

    // the end of a session is written on the link's thread, which close() has interrupted by then. Android's Files.write
    // throws there and leaves the file empty; the desktop JVM's does not, so only the source can be checked here
    // (seen on an emulated phone, tool/emu, 2027-01-02)
    @Test
    public void the_end_is_written_on_an_interrupted_thread() throws Exception {
        final String src = new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/clearevo/libbluetooth_gnss_service/session_record.java")), StandardCharsets.UTF_8);
        assertFalse(src.contains(" Files.write(new") || src.contains("FileChannel"));
        final File dir = Files.createTempDirectory("rec").toFile();
        Thread.currentThread().interrupt();
        try {
            session_record.write_ended(dir);
        } finally {
            assertTrue(Thread.interrupted()); // the thread still knows
        }
        assertTrue(session_record.ended(session_record.read(dir)));
        session_record.clear(dir);
        assertTrue(dir.delete());
    }
}
