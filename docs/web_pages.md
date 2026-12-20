# Porting a Flutter page to the web screen (batray_merge phases 4 and 8)

The Flutter screen (`lib/`) goes in phase 8. Every page is ported to `panels/` first, with the same behaviour, words
(EN + JA), stored settings and calls to Java. The Dart code and its tests (`test/*.dart`, the review rounds in
clearevo_online_tools `CLAUDE.md` section 10) are the specification: read the Dart page, its pure `*_logic.dart`
and its tests before writing the port.

## The frame (already there)

- `pages/<id>.js` exports `page = { id, title, menu, mount(root, ctx) }`; add one import line to
  `pages/registry.js`. `title` is the English text (shown through `tr()`), `menu` the order in the menu (null =
  not in it; Flutter's drawer order, lib/home.dart: Full-screen map 10, Position scatter 15, Receiver data 20,
  Septentrio receiver 22 (only while its experimental switch is on), Recorded files 25, Log 30, Share live 35 (web screen only, phase 6), Settings 40, Mock
  location setup 70, Help 80, Report an issue 85, About 90). `mount` builds into `root`; `ctx.signal` aborts when the
  page is left (every wait and every dialog takes it), `ctx.sub` / `ctx.params` are the address parts, `ctx.go(id,
  sub, params)` opens another page. Sub-pages (Settings > Corrections) are `ctx.sub`, not new modules, unless big.
- `bridge.js`: `call(method, args, { ms, signal })` = the Flutter MethodChannel call (same method names and args
  as `lib/` sends; answers as Java gives them, JSON); `callOr(method, args, fallback, opts)` for polls;
  `listen('engine' | 'settings' | 'compass', fn)` = the EventChannels (engine = the service's raw events, the
  `paramMap` source; most screens should read the Rust view state instead, see app.js `render`).
- `prefs.js`: `pref(key)` (stored value, else `APP_DEFAULTS`), `setPref(key, value)`, `watchPrefs(fn)`. Same keys
  as the Dart `pref` package uses (without its `pref_` prefix). What Dart does after a change (setLiveArgs,
  set_alarms, set_experimental, set_app_lang, followSettings / settings_args ...) the page does too.
- `lang.js`: `tr(en, args)`, `trFrom(text)`, `menu(en)`, `phrases(en)`; the Japanese is `strings-ja.js` (generated
  from `lib/l10n_ja.dart` by `dart run tool/export_ja.dart`: a NEW English text needs its Japanese added to
  `lib/l10n_ja.dart` and the export re-run until phase 8, then to `strings-ja.js` directly).
- `ui.js`: `el()` (never innerHTML), `card`, `switchRow` / `choiceRow` / `textRow` bound to a stored key,
  `button` (single flight), `dialog` / `confirmDialog` (take `{ signal }`), `notice`.
- `settings-tables.js`: `APP_DEFAULTS`, `SETTING_SPECS`, `SECRET_SETTINGS`, ... (generated, gated by
  `test/web_tables_test.dart`).

## One copy of each shared part (integration, 2026-12-20)

- Args to Java: `connect-args-logic.js` (connect, setLiveArgs, set_alarms, set_experimental, settings_args; the
  golden `test/golden/connect_args.txt`). The pushes after a change: `live-push.js` (`pushLiveArgs`, `pushAlarms`,
  `pushExperimental`, `pushLang`; `onLiveArgs` for the main screen's session state).
- Experimental features: `experimental-logic.js` only (`expAllowed(id, get)`), compared line by line with
  lib/experimental.dart and experimental.java.
- Datum and geoid: `datum-logic.js` + the mounts of `pages/position_out.js` (shown inside Settings > Sent to Android).
- Lengths and coordinates: `coord-format-logic.js` (lib/coord_format.dart). Settings labels: `settings-labels-logic.js`.
- The app's start (lib/main.dart order): `app-start.js` (`appReady`), run by nav.js before the first page.
- A page address is a registered id (`test/page_links.test.mjs`); `ui.js fill()` for children that can be null
  (`test/dom_null.test.mjs`). `test/app_drive_browser.mjs` drives every page in EN / JA at 412 / 1280 px.

## Rules (clearevo_online_tools CLAUDE.md sections 3, 4, 10)

- Decisions in a pure `<flow>-logic.js` (no DOM, timers, clock, network; the gate checks), ported from the Dart
  pure code WITH its tests (port the relevant `test/*_test.dart` cases to `test/<flow>_logic.test.mjs`, positive
  and negative). The page module is the shell.
- `async` / `await` only, no `.then`, no `new Promise`, no own timers (`sync.js` sleep / every / select / Flag /
  Channel), every wait takes the page's signal, a paint after an await re-checks first (`house/ui-after-await`),
  a deliberately unawaited call is `void f()`. `node --test test/static_analysis.test.mjs` must stay clean.
- Words exactly as the Dart page's (they have their Japanese already), units and number formats as Dart; no emoji;
  48 px targets; state colours from the CSS variables; text wraps, never cut with an ellipsis.
- Privacy (section 5): nothing personal into `dlog` / the trace; positions, hosts, file names stay on screen.
- A browser check per page through `test/support/page_harness.mjs` (fake Java: answers table, prefs, events):
  `test/<page>_browser.mjs`, prints `ok: ...` or `FAIL: ...` and sets the exit code. English and Japanese, a
  412 px phone and a 1280 px tablet.

## Shell services (Java methods for what Flutter plugins did, phase 4)

Built in `shell_calls` (dispatch, argument checks), `shell_logic` (pure rules), `shell_files` (the file calls over
one folder) and `shell_android` (the platform side, behind the `shell_host` seam); `app_calls.handle_web` hands
these names to `shell_calls`, every other name goes to the Flutter screen's handler. Tests:
`android/app/src/test/java/com/clearevo/bluetooth_gnss/test_shell_calls.java`. Not Flutter channel methods: the
Flutter screen keeps its plugins.

| method | args | answer |
| --- | --- | --- |
| `app_info` | - | `{version: "<versionName>", build: <longVersionCode>}` (package_info_plus) |
| `open_url` | `{url}` | `true` when an app took it, `false` when no app can (url_launcher); ACTION_VIEW, no chooser |
| `share_text` | `{text, subject?}` | `{shared: true}` when the share sheet was shown (share_plus `Share.share`) |
| `share_file` | `{dir, name, mime?, subject?, text?}` | `{shared: bool}` (share_plus `shareXFiles`, one file) |
| `share_files` | `{files: [{dir, name, mime?}, ...] (1-100), subject?, text?}` | `{shared: bool}` (ACTION_SEND_MULTIPLE) |
| `keep_screen_on` | `{on: bool}` | `true` (wakelock_plus; the hosting activity's FLAG_KEEP_SCREEN_ON) |
| `copy_text` | `{text}` | `true` (the clipboard; a fallback for `navigator.clipboard`) |
| `files_list` | `{dir}` | `[{name, bytes, mtime_ms}]` regular files by name, at most 10000; a missing folder is `[]` |
| `file_read` | `{dir, name, offset, len}` offset >= 0, 0 <= len <= 1 MiB | `{b64: "<standard base64>", total: <file size>}`; past the end `b64` is `""` |
| `file_write` | `{dir, name, b64, append?}` dirs `cache`, `share_tmp` only | `{bytes: <file size after>}`; makes the folder; a file over 64 MiB after the write is refused |
| `file_delete` | `{dir, name}` | `true` |
| `file_rename` | `{dir, from, to}` | `true`; never replaces a file |
| `view_track` | `{after_ms?}` (any number; absent = everything) | `{gen, first_ms, rows: [[lat, lon, ms, new_seg], ...]}` |
| `view_samples` | `{after_ms?}` | `{gen, first_ms, rows: [[lat, lon, alt or null, fix (0..8, -1 unknown), ms], ...]}` |
| `view_clear_track` / `view_clear_samples` | - | `null` (the map's Clear track / the plot's Clear) |
| `settings_fetch` | `{url, max_bytes? (1..1048576), timeout_ms? (1..20000), redirects_max? (0..3)}` (absent = the cap) | `{text}` or `{error, code?}`, `error` one of `timeout`, `tls`, `redirects`, `redirect to non-https`, `http` (with `code`, the status), `too big`, `not utf-8`, `network`, `cancelled` |
| `settings_fetch_cancel` | - | `null`; the fetch in flight answers `{error: "cancelled"}` |
| `map_file_open` | `{uri}` (the picked file's content URI, as `pick_map_file` gives it) | `{url: "https://appassets.androidplatform.net/mapfile/<gen>/{z}/{x}/{y}", kind: "mbtiles"\|"pmtiles", format: "png"\|"jpg"\|"webp", min_zoom, max_zoom, attribution}` or `{refused: "notMapFile"\|"vector"\|"unsupported"\|"noIndex"\|"corrupt"\|"notOpened"\|"closed"\|"busy"}` |
| `close_map_file` | - | `null` (the web screen's own file; the Flutter screen's `close_map_file` stays its own) |

- `dir` is one of `log` (the folder of recordings and the rx log, as `get_log_dir`), `trace` (the folder of
  `app_trace.txt`: the same folder), `cache` (`getCacheDir()`), `share_tmp` (`<log>/share_tmp`, as
  `lib/log_share.dart`), `track_layers` (`<cache>/track_layers`, imported track files).
- A name is any text without `/`, `\`, NUL or another control character (and no half of a surrogate pair), not
  `.` or `..`, at most 180 bytes of UTF-8: any script (a recording's label, `track_import.safe_name`'s output). Its
  canonical path must sit directly in the folder (a link that leads out is refused). `files_list` leaves out files
  whose names break this.
- `file_delete` / `file_rename` refuse a file being written (`file_open`): the open recording's files (the service's
  `rec_files_open()`, read on the main thread at the call) and `app_trace.txt`, in `log` / `trace`. The Recorded
  files page still makes its rename plan (`recRenamePlan`: all files of a recording, label rules); Java refuses only
  what would break.
- `mime` is `type/subtype` in lower case, else `application/octet-stream`; several files share their common type
  (`text/csv`, `text/*`, else `*/*`). Shares go through `share_provider` (FileProvider, authority
  `<applicationId>.files`, `res/xml/share_paths.xml`: the external files root, the files root, the cache); a file is
  checked against the disk before the sheet. `shared` is true when the sheet was shown (Android does not say what
  was picked).
- `open_url` takes `https` / `http` (with a host), `mailto`, `tel`, `geo`, at most 8192 characters, no blank or
  control character (encode them).
- File work and the share's file check run off the main thread (`main_work`, its own count: at most 4 at a time, one
  more is answered `busy` at once); answers come on the main thread.
- Errors (`{"ok":false,"code":...,"message":...}`): `bad_args` (message: the argument), `bad_dir` (`dir`, or
  `read_only` for a write outside `cache` / `share_tmp`), `bad_name` (`not_text`, `empty`, `dots`, `separator`,
  `control`, `surrogate`, `too_long`, `outside`, `encoding`), `bad_url`, `no_dir` (the phone has no such folder),
  `not_found`, `exists` (rename target, or a folder of that name), `file_open`, `too_big`, `io_failed` (message:
  the exception's class), `busy`, `call_failed` (arguments not a map, a platform failure).
- `view_track` / `view_samples` read the Rust view state (`clearevo_engine::view_rows`, JNI
  `NativeParser.view_rows` / `view_clear`): rows with `ms` > `after_ms` (the view's fix timeline), oldest first, at
  most 36000; `first_ms` is the ring's oldest row (null when empty): a cursor under it lost rows. `gen` changes at
  every clear, plot reset (a new session) and when a fix time goes back: a page whose `gen` differs drops its copy
  and asks again without `after_ms`. The JSON is the engine's own, passed to the page unchanged
  (`json_value.raw`); built off the main thread.
- `settings_fetch` is `lib/settings_link.dart`'s fetch in Java (`settings_fetch`, rules in `settings_fetch_logic`):
  the link as `settingsUrlError` takes it (ASCII trim, at most 2048 characters, no blank / control / no-break /
  ideographic space, https with a host, no name or password; else the call fails `bad_url`); redirects by hand
  (301 302 303 307 308), every hop https without user info; status 200 only; Content-Length and the bytes read
  both capped; strict UTF-8 (`CharsetDecoder` REPORT); the whole fetch within `timeout_ms` (a watchdog disconnects
  at the deadline: a server that drips is `timeout`). One fetch at a time: a new one cancels the one before. The
  trace gets the outcome kind and a character count, never the link or its host.
- `map_file_open` (`map_file`, rules in `map_file_logic`): the file is known by its first bytes (`SQLite format 3`,
  `PMTiles`); MBTiles opens read only in Android's SQLite (`map_db_sqlite`, at `/proc/self/fd/<n>`): metadata
  `format` png / jpg / webp (pbf / mvt = `vector`, another = `unsupported`, none = the first tile's bytes tell),
  SQLite's own plan for the tile lookup must search every table by an index (a `SCAN` = `noIndex`; no tiles table
  or view = `unsupported`), zooms from metadata `minzoom` / `maxzoom`, else the tiles'; rows are TMS (flipped).
  PMTiles goes through the engine reader (`pm_ropen` / `pm_rstep` / `pm_rleaf`): tile type 1 = `vector`, another
  version or compression = `unsupported`, a damaged header or directory = `corrupt`. `attribution` is plain text
  (tags dropped, at most 200 characters). `notOpened`: the content URI could not be opened (permission gone: choose
  it again); `closed`: a newer open or a close came first; `busy`: no worker (ask again). Tiles are served by
  `web_activity`'s asset loader at `/mapfile/<gen>/<z>/<x>/<y>`: 200, 204 for a tile the file lacks, 404 for
  another `gen` or a failure (never the network). One file at a time: a new open closes the shown one first; the
  web screen closes it when it is destroyed. Neither the file's name nor a tile's address reaches the trace.
- The settings stream (`listen` `settings`) carries the Flutter screen's callback maps unchanged, e.g.
  `get_mountpoint_list`'s `{callback_src: "get_mountpoint_list", callback_payload: [stream rows], callback_error:
  "" or the reason}`.
- Numbers in connect / `setLiveArgs` / `set_alarms` args may come as any JSON number (a whole one arrives as an
  integer): the service reads them as `Number` (or text from Tasker).
- The trace gets the method and the error code (and `open_url`'s scheme), never a name, path, address or text.

Gzip in the page: `CompressionStream('gzip')`.
