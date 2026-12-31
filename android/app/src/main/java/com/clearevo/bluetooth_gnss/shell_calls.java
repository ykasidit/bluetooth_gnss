package com.clearevo.bluetooth_gnss;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.NativeParser;
import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.json_value;
import com.clearevo.libbluetooth_gnss_service.raw_rec;

import org.jspecify.annotations.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The web screen's replacements for the Flutter plugins (package_info_plus, url_launcher, share_plus,
 * wakelock_plus, the clipboard, dart:io files): docs/web_pages.md "Shell services". Called on the
 * main thread by app_calls.handle_web; file work runs off it through main_work (its own count, so
 * a page reading files never starves the other slow jobs) and is answered on the main thread.
 * The trace gets the method and an error code only, never a name, path, address or text.
 */
final class shell_calls {
    static final String TAG = "btgnss_shell";
    static final AtomicInteger live = new AtomicInteger(0);

    static final String APP_INFO = "app_info";
    static final String OPEN_URL = "open_url";
    static final String SHARE_TEXT = "share_text";
    static final String SHARE_FILE = "share_file";
    static final String SAVE_DOWNLOAD = "save_download";
    static final String SHARE_FILES = "share_files";
    static final String KEEP_SCREEN_ON = "keep_screen_on";
    static final String COPY_TEXT = "copy_text";
    static final String FILES_LIST = "files_list";
    static final String FILE_READ = "file_read";
    static final String FILE_WRITE = "file_write";
    static final String FILE_DELETE = "file_delete";
    static final String FILE_RENAME = "file_rename";
    static final String VIEW_TRACK = "view_track";
    static final String VIEW_SAMPLES = "view_samples";
    static final String VIEW_CLEAR_TRACK = "view_clear_track";
    static final String VIEW_CLEAR_SAMPLES = "view_clear_samples";
    static final String VIEW_CLEAR_TRIP = "view_clear_trip";
    static final String SETTINGS_FETCH = "settings_fetch";
    static final String SETTINGS_FETCH_CANCEL = "settings_fetch_cancel";
    static final String MAP_FILE_OPEN = "map_file_open";
    static final String CLOSE_MAP_FILE = "close_map_file"; // Flutter's name too: the web screen's goes here (its own file)

    static final String EXIT_APP = "exit_app";
    static final String CRASH_LAST = "crash_last";
    static final String CRASH_TOLD = "crash_told";
    static final String RAW_STATUS = "raw_status"; // the raw recorder (raw_rec): Settings > Recording
    static final String RAW_DELETE = "raw_delete";
    static final String RAW_EXPORT = "raw_export";
    static final String RAW_EXPORT_CANCEL = "raw_export_cancel";

    static final String LIVE_ROWS = "live_rows";
    static final String LIVE_CLEAR = "live_clear";

    static final Set<String> METHODS = Set.of(LIVE_ROWS, LIVE_CLEAR, EXIT_APP, CRASH_LAST, CRASH_TOLD, APP_INFO, OPEN_URL, SHARE_TEXT, SHARE_FILE, SHARE_FILES, SAVE_DOWNLOAD, KEEP_SCREEN_ON,
            COPY_TEXT, FILES_LIST, FILE_READ, FILE_WRITE, FILE_DELETE, FILE_RENAME, VIEW_TRACK, VIEW_SAMPLES, VIEW_CLEAR_TRACK,
            VIEW_CLEAR_SAMPLES, VIEW_CLEAR_TRIP, SETTINGS_FETCH, SETTINGS_FETCH_CANCEL, MAP_FILE_OPEN, CLOSE_MAP_FILE,
            RAW_STATUS, RAW_DELETE, RAW_EXPORT, RAW_EXPORT_CANCEL);

    static final int LIVE_ROWS_MAX = 2000;

    private shell_calls() {
    }

    /** The engine's rows with what the send box needs to know of the link: {"connected", "writable", "v", "rows", ...}. */
    static String live_answer(String rows) {
        final bluetooth_gnss_service s = bluetooth_gnss_service.curInstance;
        final String link = "{\"connected\":" + (s != null && s.is_bt_connected()) + ",\"writable\":" + (s != null && s.link_takes_writes());
        return rows.length() > 2 ? link + "," + rows.substring(1) : link + "}";
    }

    // absent, or a number a long can hold
    private static boolean whole(@Nullable Object v) {
        return v == null || v instanceof Number && Double.isFinite(((Number) v).doubleValue());
    }

    static void handle(shell_host h, app_call call, app_result r) {
        try {
            dispatch(h, call, r);
        } catch (Throwable tr) {
            // a ClassCastException (args not a map) and the like: class only
            fail(r, call.method, shell_logic.E_FAILED, tr.getClass().getSimpleName());
        }
    }

    static void dispatch(shell_host h, app_call call, app_result r) throws Exception {
        final String m = call.method;
        switch (m) {
            case APP_INFO:
                r.success(h.app_info());
                return;
            case OPEN_URL: {
                final Object url = call.argument("url");
                final String scheme = shell_logic.url_scheme(url);
                if (scheme == null) {
                    fail(r, m, shell_logic.E_BAD_URL, "scheme");
                    return;
                }
                final boolean took = h.view((String) url);
                Log.d(TAG, "open_url: " + scheme + (took ? " taken" : " no app")); // the scheme, never the address
                r.success(took);
                return;
            }
            case SHARE_TEXT: {
                final Object text = call.argument("text"), subject = call.argument("subject");
                if (!text_ok(text) || !opt_text(subject)) {
                    fail(r, m, shell_logic.E_BAD_ARGS, text_ok(text) ? "subject" : "text");
                    return;
                }
                if (((String) text).length() > shell_logic.SHARE_CHARS_MAX) {
                    fail(r, m, shell_logic.E_TOO_BIG, "text"); // the page sends a longer one as a file
                    return;
                }
                r.success(shared(h.share_text((String) text, (String) subject)));
                return;
            }
            case SHARE_FILE:
            case SHARE_FILES:
                share(h, call, r);
                return;
            case SAVE_DOWNLOAD:
                save_download(h, call, r);
                return;
            case KEEP_SCREEN_ON: {
                final Object on = call.argument("on");
                if (!(on instanceof Boolean)) {
                    fail(r, m, shell_logic.E_BAD_ARGS, "on");
                    return;
                }
                h.keep_screen_on((Boolean) on);
                r.success(true);
                return;
            }
            case COPY_TEXT: {
                final Object text = call.argument("text");
                if (!text_ok(text)) {
                    fail(r, m, shell_logic.E_BAD_ARGS, "text");
                    return;
                }
                h.copy_text((String) text);
                r.success(true);
                return;
            }
            case VIEW_TRACK:
            case VIEW_SAMPLES: {
                final Object a = call.argument("after_ms");
                if (a != null && !(a instanceof Number && Double.isFinite(((Number) a).doubleValue()))) {
                    fail(r, m, shell_logic.E_BAD_ARGS, "after_ms");
                    return;
                }
                final long after = a == null ? Long.MIN_VALUE : ((Number) a).longValue();
                final int which = m.equals(VIEW_TRACK) ? VIEW_WHICH_TRACK : VIEW_WHICH_SAMPLES;
                // up to 36000 rows: built off the main thread, sent to the page as the engine wrote it
                run(h, m, () -> shell_files.outcome.ok(new json_value.raw(NativeParser.view_rows(which, after))), r);
                return;
            }
            case LIVE_ROWS: {
                final Object a = call.argument("after"), b = call.argument("before"), n = call.argument("max");
                if (!whole(a) || !whole(b) || !whole(n)) {
                    fail(r, m, shell_logic.E_BAD_ARGS, "live_rows");
                    return;
                }
                final long after = a == null ? -1 : ((Number) a).longValue(), before = b == null ? 0 : ((Number) b).longValue();
                final int max = n == null ? LIVE_ROWS_MAX : (int) Math.max(0, Math.min(LIVE_ROWS_MAX, ((Number) n).longValue()));
                run(h, m, () -> shell_files.outcome.ok(new json_value.raw(live_answer(NativeParser.live_rows(after, before, max)))), r);
                return;
            }
            case LIVE_CLEAR:
                run(h, m, () -> {
                    NativeParser.live_clear();
                    return shell_files.outcome.ok(true);
                }, r);
                return;
            case SETTINGS_FETCH: {
                final java.net.URI url = settings_fetch_logic.url_of(call.argument("url"));
                final long max = settings_fetch_logic.arg(call.argument("max_bytes"), settings_fetch_logic.BYTES_MAX, 1, settings_fetch_logic.BYTES_MAX);
                final long ms = settings_fetch_logic.arg(call.argument("timeout_ms"), settings_fetch_logic.TIMEOUT_MS_MAX, 1, settings_fetch_logic.TIMEOUT_MS_MAX);
                final long hops = settings_fetch_logic.arg(call.argument("redirects_max"), settings_fetch_logic.REDIRECTS_MAX, 0, settings_fetch_logic.REDIRECTS_MAX);
                if (url == null) {
                    fail(r, m, shell_logic.E_BAD_URL, "url");
                    return;
                }
                if (max < 0 || ms < 0 || hops < 0) {
                    fail(r, m, shell_logic.E_BAD_ARGS, max < 0 ? "max_bytes" : ms < 0 ? "timeout_ms" : "redirects_max");
                    return;
                }
                // its own thread: up to 20 s of network, never a slot of the file work
                final Thread t = new Thread(() -> {
                    final HashMap<String, Object> out = settings_fetch.fetch(url, (int) max, (int) ms, (int) hops);
                    h.post(() -> r.success(out));
                }, "settings_fetch");
                t.start();
                return;
            }
            case MAP_FILE_OPEN: {
                final Object uri = call.argument("uri");
                if (!(uri instanceof String) || ((String) uri).isEmpty() || ((String) uri).length() > shell_logic.URL_CHARS_MAX) {
                    fail(r, m, shell_logic.E_BAD_ARGS, "uri");
                    return;
                }
                final long gen = map_file.next_gen(); // the shown file goes: a page that opens another shows nothing meanwhile
                map_file.owner.set(h); // this screen's file now (close_owned at its onDestroy)
                map_file.release(map_file.current.getAndSet(null));
                final long room = shell_logic.free_floor(h.busy_names(shell_logic.DIR_LOG));
                final boolean started = main_work.run(live, m, () -> map_file.open(h, gen, (String) uri, room), map_file.refused_busy(),
                        out -> h.post(() -> r.success(out)));
                if (!started)
                    Log.d(TAG, m + ": answered busy");
                return;
            }
            case CLOSE_MAP_FILE:
                map_file.close();
                if (Boolean.TRUE.equals(call.argument("forget"))) { // another base map was chosen
                    final long at = map_file.gens.get();
                    main_work.run(live, m, () -> {
                        map_file.forget_copy(h, at);
                        return true;
                    }, false, out -> h.post(() -> r.success(null)));
                    return;
                }
                r.success(null);
                return;
            case EXIT_APP:
                r.success(true); // first: the screen is gone after it
                h.exit_app();
                return;
            case CRASH_LAST: {
                final long[] c = h.crash_last();
                r.success(c == null ? null : java.util.Map.of("ms", c[0], "froze", c[1] == 1));
                return;
            }
            case CRASH_TOLD:
                h.crash_told();
                r.success(null);
                return;
            case RAW_STATUS:
                run(h, m, () -> shell_files.outcome.ok(raw_rec.status()), r);
                return;
            case RAW_DELETE: {
                final File shared = h.dir(shell_logic.DIR_SHARE_TMP);
                run(h, m, () -> {
                    final long n = raw_rec.delete_now();
                    if (shared != null)
                        shell_files.delete_prefix(shared, raw_rec.SHARE_PREFIX); // the copy the last share made
                    return n < 0 ? shell_files.outcome.err(shell_logic.E_BUSY, "raw") : shell_files.outcome.ok(java.util.Map.of("bytes", n));
                }, r);
                return;
            }
            case RAW_EXPORT: {
                final File to = h.dir(shell_logic.DIR_SHARE_TMP);
                if (to == null) {
                    fail(r, m, shell_logic.E_NO_DIR, "unavailable");
                    return;
                }
                final long room = shell_logic.free_floor(h.busy_names(shell_logic.DIR_LOG));
                run(h, m, () -> shell_files.outcome.ok(raw_rec.export(to, room)), r);
                return;
            }
            case RAW_EXPORT_CANCEL:
                raw_rec.export_cancel();
                r.success(null);
                return;
            case SETTINGS_FETCH_CANCEL:
                settings_fetch.cancel();
                r.success(null);
                return;
            case VIEW_CLEAR_TRACK:
                NativeParser.view_clear(VIEW_WHICH_TRACK);
                r.success(null);
                return;
            case VIEW_CLEAR_SAMPLES:
                NativeParser.view_clear(VIEW_WHICH_SAMPLES);
                r.success(null);
                return;
            case VIEW_CLEAR_TRIP:
                NativeParser.view_clear(VIEW_WHICH_TRIP);
                r.success(null);
                return;
            default:
                files(h, call, r);
        }
    }

    static final int VIEW_WHICH_TRACK = 1, VIEW_WHICH_SAMPLES = 2, VIEW_WHICH_TRIP = 3;

    static void files(shell_host h, app_call call, app_result r) {
        final String m = call.method;
        final String kind = shell_logic.dir_of(call.argument("dir"));
        if (kind == null) {
            fail(r, m, shell_logic.E_BAD_DIR, "dir");
            return;
        }
        if (m.equals(FILE_WRITE) && !shell_logic.WRITE_DIRS.contains(kind)) {
            fail(r, m, shell_logic.E_BAD_DIR, "read_only");
            return;
        }
        final File root = h.dir(kind);
        if (root == null) {
            fail(r, m, shell_logic.E_NO_DIR, "unavailable");
            return;
        }
        final Set<String> busy = h.busy_names(kind); // read here, on the main thread, where the service's fields are written
        final Callable<shell_files.outcome> job;
        switch (m) {
            case FILES_LIST:
                job = () -> shell_files.list(root, kind);
                break;
            case FILE_READ:
                job = () -> shell_files.read(root, kind, call.argument("name"), call.argument("offset"), call.argument("len"));
                break;
            case FILE_WRITE:
                final long free_min = shell_logic.free_floor(h.busy_names(shell_logic.DIR_LOG));
                job = () -> shell_files.write(root, call.argument("name"), call.argument("b64"), call.argument("append"), free_min);
                break;
            case FILE_DELETE:
                job = () -> shell_files.delete(root, kind, call.argument("name"), busy);
                break;
            case FILE_RENAME:
                job = () -> shell_files.rename(root, kind, call.argument("from"), call.argument("to"), busy);
                break;
            default:
                r.notImplemented();
                return;
        }
        run(h, m, job, r);
    }

    static void share(shell_host h, app_call call, app_result r) throws Exception {
        final String m = call.method;
        final Object subject = call.argument("subject"), text = call.argument("text");
        if (!opt_text(subject) || !opt_text(text)) {
            fail(r, m, shell_logic.E_BAD_ARGS, opt_text(subject) ? "text" : "subject");
            return;
        }
        final List<Object> entries = new ArrayList<>();
        if (m.equals(SHARE_FILE)) {
            entries.add(call.arguments());
        } else {
            final Object fs = call.argument("files");
            if (!(fs instanceof List) || ((List<?>) fs).isEmpty() || ((List<?>) fs).size() > shell_logic.SHARE_FILES_MAX) {
                fail(r, m, shell_logic.E_BAD_ARGS, "files");
                return;
            }
            entries.addAll((List<?>) fs);
        }
        final List<File> roots = new ArrayList<>();
        final List<String> kinds = new ArrayList<>();
        final List<Object> names = new ArrayList<>();
        final List<String> mimes = new ArrayList<>();
        for (Object e : entries) {
            if (!(e instanceof Map)) {
                fail(r, m, shell_logic.E_BAD_ARGS, "files");
                return;
            }
            final Map<?, ?> f = (Map<?, ?>) e;
            final String kind = shell_logic.dir_of(f.get("dir"));
            if (kind == null) {
                fail(r, m, shell_logic.E_BAD_DIR, "dir");
                return;
            }
            final File root = h.dir(kind);
            if (root == null) {
                fail(r, m, shell_logic.E_NO_DIR, "unavailable");
                return;
            }
            roots.add(root);
            kinds.add(kind);
            names.add(f.get("name"));
            mimes.add(shell_logic.mime_of(f.get("mime")));
        }
        // the names are checked against the disk off the main thread, then the sheet is shown on it
        final boolean started = main_work.run(live, m, () -> {
            try {
                return shell_files.outcome.ok(shell_files.share_list(roots, kinds, names));
            } catch (shell_files.refused e) {
                return shell_files.outcome.err(e.code, e.getMessage());
            }
        }, shell_files.outcome.err(shell_logic.E_BUSY, "busy"), o -> h.post(() -> {
            if (o.code != null) {
                fail(r, m, o.code, o.message);
                return;
            }
            @SuppressWarnings("unchecked") final List<File> files = (List<File>) o.value;
            try {
                r.success(shared(h.share_files(files, mimes, (String) subject, (String) text)));
            } catch (Throwable tr) {
                fail(r, m, shell_logic.E_FAILED, tr.getClass().getSimpleName());
            }
        }));
        if (!started)
            Log.d(TAG, m + ": answered busy");
    }

    /** One file of a shell folder copied to the phone's Downloads: {name} as it is called there, name null = this phone
     *  gives the app no way to. */
    static void save_download(shell_host h, app_call call, app_result r) {
        final String m = call.method, kind = shell_logic.dir_of(call.argument("dir"));
        if (kind == null) {
            fail(r, m, shell_logic.E_BAD_DIR, "dir");
            return;
        }
        final File root = h.dir(kind);
        if (root == null) {
            fail(r, m, shell_logic.E_NO_DIR, "unavailable");
            return;
        }
        final Object name = call.argument("name");
        final String mime = shell_logic.mime_of(call.argument("mime"));
        run(h, m, () -> {
            try {
                final HashMap<String, Object> o = new HashMap<>();
                o.put("name", h.save_download(shell_files.share_list(List.of(root), List.of(kind), java.util.Collections.singletonList(name)).get(0), mime));
                return shell_files.outcome.ok(o);
            } catch (shell_files.refused e) {
                return shell_files.outcome.err(e.code, e.getMessage());
            } catch (java.io.IOException e) {
                return shell_files.outcome.err(shell_logic.E_IO, e.getClass().getSimpleName());
            }
        }, r);
    }

    static void run(shell_host h, String m, Callable<shell_files.outcome> job, app_result r) {
        main_work.run(live, m, job, shell_files.outcome.err(shell_logic.E_BUSY, "busy"), o -> h.post(() -> {
            if (o.code != null)
                fail(r, m, o.code, o.message);
            else
                r.success(o.value);
        }));
    }

    static void fail(app_result r, String method, String code, @Nullable String why) {
        // the method and the reason's kind only
        Log.repeat(TAG, "shell " + method + " " + code, "shell: " + method + " refused: " + code + (why == null ? "" : " (" + why + ")"));
        r.error(code, why, null);
    }

    static boolean text_ok(@Nullable Object t) {
        return t instanceof String && ((String) t).length() <= shell_logic.TEXT_CHARS_MAX;
    }

    static boolean opt_text(@Nullable Object t) {
        return t == null || text_ok(t);
    }

    static HashMap<String, Object> shared(boolean shown) {
        final HashMap<String, Object> m = new HashMap<>();
        m.put("shared", shown);
        return m;
    }
}
