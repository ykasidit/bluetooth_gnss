# Porting a Flutter page to the web screen (batray_merge phases 4 and 8)

The Flutter screen (`lib/`) goes in phase 8. Every page is ported to `panels/` first, with the same behaviour, words
(EN + JA), stored settings and calls to Java. The Dart code and its tests (`test/*.dart`, the review rounds in
clearevo_online_tools `CLAUDE.md` section 10) are the specification: read the Dart page, its pure `*_logic.dart`
and its tests before writing the port.

## The frame (already there)

- `pages/<id>.js` exports `page = { id, title, menu, mount(root, ctx) }`; add one import line to
  `pages/registry.js`. `title` is the English text (shown through `tr()`), `menu` the order in the menu (null =
  not in it; Flutter's drawer order, lib/home.dart: Full-screen map 10, Position scatter 15, Receiver data 20,
  Septentrio receiver 22 (only while its experimental switch is on), Recorded files 25, Log 30, Settings 40, Mock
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

## Shell services (Java methods for what Flutter plugins did; implemented in `app_calls`, phase 4)

| method | args | answer |
| --- | --- | --- |
| `app_info` | - | `{version, build}` (package_info_plus) |
| `open_url` | `{url}` https, http, mailto, tel, geo only | `true` when an app took it (url_launcher) |
| `share_text` | `{text, subject?}` | `{shared: bool}` (share_plus `Share.share`) |
| `share_file` | `{dir, name, mime, subject?}` | `{shared: bool}` (share_plus `shareXFiles`) |
| `keep_screen_on` | `{on}` | `null` (wakelock_plus) |
| `files_list` | `{dir}` | `[{name, bytes, mtime_ms}]` |
| `file_read` | `{dir, name, offset, len}` len <= 1 MiB | `{b64, total}` (bytes from offset; total = file size) |
| `file_write` | `{dir, name, b64, append}` dirs `cache`, `share_tmp` only, 64 MiB cap | `{bytes}` |
| `file_delete` | `{dir, name}` | `true` |
| `file_rename` | `{dir, from, to}` | `true` |

`dir` is one of `log` (the folder of recordings and the rx log: `get_log_dir`), `trace` (the folder of
`app_trace.txt`), `cache`, `share_tmp` (under the log folder, emptied at the Log page's open), `track_layers`
(imported track files). A name is `[A-Za-z0-9._ -]`, at most 180 bytes, never `.` / `..`; anything else is refused
(`bad_name`). Gzip in the page: `CompressionStream('gzip')`.
