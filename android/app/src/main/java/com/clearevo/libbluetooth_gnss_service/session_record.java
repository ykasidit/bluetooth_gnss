package com.clearevo.libbluetooth_gnss_service;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

/**
 * What Android's own restart of an ended process needs beside the saved connect settings (restart_policy):
 * - what the running session was started with that the saved settings do not hold (a Tasker start's `config`);
 * - that the session had already ended by a lost link or a give-up: such a session is not started again. The service
 *   stays started then while its "link lost" alarm shows.
 * No file: nothing to add. A value the person changed in the saved settings since the start wins over the start's own.
 */
final class session_record {
    private session_record() {
    }

    static final String FILE_NAME = "session_start.json"; // left out of backups: res/xml/*backup*, *extraction*
    private static final String K_ENDED = "ended";
    private static final String K_KEYS = "keys";
    private static final String K_START = "start";
    private static final String K_SAVED = "saved";
    // the keys of one start, never carried to another
    private static final List<String> ONE_START = Arrays.asList(connect_reach.ARG_STARTED_BY, connect_reach.ARG_OPEN_APP,
            bluetooth_gnss_service.ARG_STOP_GEN);

    private static boolean plain(@Nullable Object v) {
        return v == null || v instanceof String || v instanceof Boolean || v instanceof Number;
    }

    // numbers come back from a file as another type: 3 and 3.0 are one value
    static boolean same(@Nullable Object a, @Nullable Object b) {
        if (a instanceof Number x && b instanceof Number y)
            return x.doubleValue() == y.doubleValue();
        return Objects.equals(a, b);
    }

    /** The record of a session that starts with `args` while `saved` is stored; pure. */
    static String of_start(Map<String, Object> args, Map<String, Object> saved) throws JSONException {
        final JSONObject start = new JSONObject(), was = new JSONObject();
        final StringBuilder keys = new StringBuilder();
        for (Map.Entry<String, Object> e : args.entrySet()) {
            final String k = e.getKey();
            final Object v = e.getValue(), s = saved.get(k);
            if (ONE_START.contains(k) || !plain(v) || !plain(s) || same(v, s))
                continue;
            keys.append(keys.length() == 0 ? "" : ",").append(k);
            if (v != null)
                start.put(k, v);
            if (s != null)
                was.put(k, s);
        }
        return new JSONObject().put(K_ENDED, false).put(K_KEYS, keys.toString()).put(K_START, start).put(K_SAVED, was).toString();
    }

    /** `saved` with the session's own values in it; pure. */
    static Map<String, Object> restart_args(Map<String, Object> saved, @Nullable String record) {
        final Map<String, Object> out = new HashMap<>(saved);
        if (record == null)
            return out;
        try {
            final JSONObject o = new JSONObject(record);
            final JSONObject start = o.getJSONObject(K_START), was = o.getJSONObject(K_SAVED);
            for (String k : o.getString(K_KEYS).split(",", -1)) {
                if (!k.isEmpty() && same(was.opt(k), saved.get(k)))
                    out.put(k, start.opt(k));
            }
        } catch (JSONException e) {
            return new HashMap<>(saved); // a cut file: the saved settings alone
        }
        return out;
    }

    /** Pure. */
    static boolean ended(@Nullable String record) {
        if (record == null)
            return false;
        try {
            return new JSONObject(record).optBoolean(K_ENDED, false);
        } catch (JSONException e) {
            return false;
        }
    }

    // ---- shell: one small file, written at a start and at an end, never per fix ----

    static void write_start(File dir, Map<String, Object> args, Map<String, Object> saved) throws IOException, JSONException {
        write(dir, of_start(args, saved));
    }

    static void write_ended(File dir) throws IOException, JSONException {
        write(dir, new JSONObject().put(K_ENDED, true).toString());
    }

    private static void write(File dir, String text) throws IOException {
        // a plain stream: the end is written on the link's own thread, which close() has interrupted by then, and
        // Files.write goes through a channel that an interrupt closes with the file already emptied
        try (FileOutputStream out = new FileOutputStream(new File(dir, FILE_NAME))) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    static @Nullable String read(File dir) {
        try {
            return new String(Files.readAllBytes(new File(dir, FILE_NAME).toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null; // none
        }
    }

    static void clear(File dir) throws IOException {
        Files.deleteIfExists(new File(dir, FILE_NAME).toPath());
    }
}
