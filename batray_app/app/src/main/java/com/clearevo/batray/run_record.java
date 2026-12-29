package com.clearevo.batray;

import com.clearevo.libbluetooth_gnss_service.Log;

import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** How the run before this one ended, for the viewers' status: {clean, at}. Written every minute, "clean" at the end. */
final class run_record {
    private run_record() {
    }

    private static File file(File dir) {
        return new File(dir, "run.json");
    }

    static @Nullable JSONObject take(File dir) {
        try {
            return file(dir).isFile() ? new JSONObject(new String(Files.readAllBytes(file(dir).toPath()), StandardCharsets.UTF_8)) : null;
        } catch (IOException | JSONException e) {
            return null; // cut by a power loss: not known
        }
    }

    static void write(File dir, boolean clean) {
        try {
            Files.write(file(dir).toPath(), new JSONObject().put("clean", clean).put("at", System.currentTimeMillis()).toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            Log.repeat("watch", "run record", "watch: the run record was not written (" + e.getClass().getSimpleName() + ")");
        }
    }
}
