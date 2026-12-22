package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertNull;

import com.clearevo.libbluetooth_gnss_service.track_import;

import org.junit.Test;

import java.io.File;

/**
 * Final review round 8 (Opus): file names the app itself made that shell_logic.name_error (at most NAME_BYTES_MAX
 * 180 bytes of UTF-8) then refuses.
 * F2: a track file picked for the map or shared to the app is copied to "<ms>_<name>"; safe_name lets the name alone
 * have 180 bytes, so with the 14 bytes of "<ms>_" the copy has up to 194 and file_read answers bad_name: "Could not
 * read the file." for a good GPX whose name is over 166 bytes (55 Japanese letters).
 * F3b: a recording the Flutter build renamed (its label: 64 characters of any script, up to 225 bytes) is left out of
 * files_list (shell_files.list skips every name name_error refuses): after the update
 * it is missing from Recorded files, with no way
 * to share or delete it there.
 * Names only, no files: a JVM's file system may not take Japanese names.
 */
public class test_review_final8_opus {

    static String ja(int n) {
        return "\u6e2c".repeat(n); // 3 bytes of UTF-8 each
    }

    /** The file import_track copies `picked` to: its name is what the page hands to file_read. */
    static String copy_of(String picked) {
        return track_import.dest(new File("no_such_folder"), track_import.safe_name(picked), 1_796_600_000_000L).getName();
    }

    @Test
    public void f2_a_picked_track_file_with_a_long_name_can_be_read() {
        assertNull("premise: a usual name", shell_logic.name_error(copy_of(ja(20) + ".gpx")));
        assertNull("premise: 54 letters", shell_logic.name_error(copy_of(ja(54) + ".gpx")));
        assertNull("60 Japanese letters and .gpx (184 bytes)", shell_logic.name_error(copy_of(ja(60) + ".gpx")));
    }

    @Test
    public void f3b_a_recording_renamed_in_the_flutter_build_is_still_listed() {
        for (int letters : new int[]{10, 64}) { // the Flutter build took a label of up to 64 characters
            final String n = "2026-12-07_10-00-00_" + ja(letters) + "_location.csv";
            assertNull("premise: a recording's name", shell_logic.page_name_error(shell_logic.DIR_LOG, n));
            assertNull("a label of " + letters + " Japanese letters", shell_logic.name_error(n));
        }
    }
}
