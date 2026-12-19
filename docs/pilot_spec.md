# batray_merge phase 1: pilot (throwaway APK)

Answers one question before phases 2-8 commit to it: can a pure-Java activity with ONE WebView show the
instrument panels (sky view, signal bars) at 10 Hz and a MapLibre GL JS 5.x map on the owner's phone (vivo iQOO,
Android 17) as well as the Flutter build, for 24 h, with TalkBack? Nothing here ships to users; it is deleted or
absorbed in phase 4. It must not change the Flutter app's build or any phase-0 test.

## Layout

- `pilot/` is its own Gradle project (own `settings.gradle`, `build.gradle`, applicationId `com.clearevo.btgnss_pilot`,
  label "BTGNSS pilot", debug-signed only; never `../key.properties`). Built with the repo's wrapper:
  `android/gradlew -p pilot assembleDebug` / `testDebugUnitTest`. AGP 9.3.1, compileSdk 37, minSdk 26, targetSdk 36,
  Java 17, arm64-v8a only. Dependencies: `androidx.webkit:webkit:1.18.0` only (JUnit 4 for tests). No Kotlin, no
  Flutter, no AndroidX AppCompat (plain `android.app.Activity`).
- `pilot/build_rust.sh`: builds this repo's `rust/` for `aarch64-linux-android` with NDK 28.2.13676358 (cargo
  `--target`, the NDK clang as linker, `--release`) and copies the .so to
  `pilot/app/src/main/jniLibs/arm64-v8a/librust_lib_bluetooth_gnss.so` (gitignored). The JNI class is
  `com.clearevo.libbluetooth_gnss_service.NativeParser`, compiled from the main app's file through a sourceSet entry
  (one file, not a copy).
- `pilot/web/` is the bundle, copied into the APK's assets by a Gradle copy task (served by `WebViewAssetLoader` at
  `https://appassets.androidplatform.net/assets/web/index.html`; never a server, never `file://`).
  - `index.html`, `app.js` (shell: DOM, bridge, MapLibre), `sky-logic.js` (pure, ES module, no DOM/timers/network),
    `measure-logic.js` (pure), `vendor/maplibre-gl.js` + `.css` 5.24.2 (BSD-3, unmodified, its LICENSE beside it).
  - `pilot/web/test/*.test.mjs`: `node --test` unit tests of the pure modules.
  - `pilot/web/test/browser_check.mjs`: headless Chromium (Playwright, preinstalled) loads `index.html` from a local
    static server with a fake bridge, see "Browser check".
- Java under `pilot/app/src/main/java/com/clearevo/btgnss_pilot/`. House rules: `final` fields, static functions on
  plain state, functional core (`*_logic` classes, no Android imports) + thin shell (Activity, threads).

## Data path

1. `demo_10hz` (pure): `static byte[] epoch(long t_ms)` returns the NMEA bytes of the epoch at `t_ms` (ms since start,
   multiple of 100): RMC + GGA every epoch, GSA every epoch, GSV (NMEA 4.11, signal IDs: GPS L1 C/A id 1 and L5 id 8,
   Galileo E1 id 7, BeiDou B1I id 1, GLONASS L1 id 1) once per second (t_ms % 1000 == 0). 24 satellites over 4
   systems, elevations / azimuths moving slowly (deterministic from t_ms, no randomness), C/N0 25-50 dB-Hz. Position
   moves on a circle of 200 m radius around 13.7563 N 100.5018 E at 10 m/s. Checksums valid. Talkers GP/GL/GA/GB for
   GSV and GSA (with NMEA 4.11 system ID), GN for RMC/GGA. Labelled DEMO everywhere it is shown.
2. A reader thread (one loop, stop flag, 100 ms period by `SystemClock.elapsedRealtime()` deadlines, not
   `Thread.sleep(100)` drift) feeds each epoch to `NativeParser.feed_bytes(b, n, 0)`.
3. `view_logic` (pure): `static String state(String feed_json, long now_ms, view_logic.memo m)` - takes the parser's
   JSON array (events; the RMC event's `state` carries `lat`, `lon`, `status`, `n_sats_used`, `hdop`, `sats`), keeps
   the last `sats` in `m` (sats arrive once a second, positions 10 times a second) and returns the view state JSON,
   or null when the array held no RMC state:
   `{"v":1,"demo":true,"t":<now_ms>,"seq":<n>,"fix":{"lat":..,"lon":..,"status":"..","used":..,"hdop":..},
     "sats":[{"sys":"GP","prn":5,"el":..,"az":..,"cn0":..,"used":true,"sigs":[[1,42.0],[8,38.5]]},..]}`.
   Unknown values are absent (never 0, never NaN). `seq` counts states from 1. At most 128 sats (cap stated).
4. `coalesce` (pure): `static coalesce.slot offer(slot s, String state)` keeps only the newest state; `take(slot)`
   returns it and empties the slot; `dropped` counts states replaced before they were taken. The UI side takes once per
   `postVisualStateCallback`/frame tick (at most every 50 ms); a hidden activity takes nothing (states are dropped, the
   slot holds one, memory flat).
5. Bridge: `WebViewCompat.addWebMessageListener(webView, "btgnss", Set.of("https://appassets.androidplatform.net"), ..)`
   when `WebViewFeature.WEB_MESSAGE_LISTENER` is supported, else `addJavascriptInterface` with the same message
   names. Java -> JS: `replyProxy.postMessage(state)`. JS -> Java messages are JSON `{"k":"<kind>",...}`:
   `ready`, `rendered` (`seq`, `ms` = render time), `measure` (the report fields below), `ctxlost`, `ctxrestored`,
   `blank` (a render the page judged blank). Unknown kinds are counted and ignored.

## Panels (web)

- Sky view: an SVG (not canvas: TalkBack reads it) polar plot. `sky-logic.js` exports
  `skyPoint(el, az, r)` -> `{x, y}` (north up, east right, zenith at centre, horizon at r; el outside 0..90 or az
  outside 0..360 -> null), `bars(sats)` -> one bar per satellite per signal `{sys, prn, sig, cn0, used, label}` sorted
  by system then PRN then signal (no sigs -> one bar with the satellite's cn0, sig null; no cn0 -> no bar),
  `skySummary(state)` -> one sentence for TalkBack ("DEMO. 18 of 24 satellites used: GPS 6, ..."), `sysName(sys)`.
  The SVG keeps one `<circle>` per satellite and updates attributes in place (no DOM rebuild per state).
- Signal bars: one `<div>` row per bar, width from cn0 (0-55 dB-Hz), filled when used. Updated in place.
- Map: MapLibre 5.24.2, style from `mapStyle(id)` in `sky-logic.js`. Owner (2026-12-19): the default is NOT the
  OpenStreetMap raster look ("arcane, hard to read") but a crisp vector street map like the common map apps:
  `MAP_STYLES` = `liberty` "Streets" (default, `https://tiles.openfreemap.org/styles/liberty`), `positron` "Light"
  (`.../styles/positron`), `osm` "OSM tiles" (raster, attribution "(c) OpenStreetMap contributors"); `ofm` is an alias
  of `liberty`; an unknown id gives the default; `nextMapStyle(id)` cycles, `mapStyleName(id)` names. A vector style
  that cannot be read (offline, blocked) falls back to `osm` once.
  A marker at the DEMO position, moved at most once per animation frame. `webglcontextlost` on the canvas: count it,
  post `ctxlost`, and when restored (or after 2 s without restore) remove the map and build it again at the last
  view (`ctxrestored`). If `maplibregl.supported()` is false or the map throws at creation: a plain message
  "Map needs WebGL - not available in this WebView" and the panels still run (Leaflet fallback is phase 4's).

## Measurement (the pilot's real output)

`measure-logic.js` (pure) exports `fpsWindow(frameTimes)` (frames per second over the times given, null under 2),
`jank(frameTimes, budgetMs)` (count of gaps > budget), `report(parts)` -> one JSON object with `v:1` and the fields:
webview package + version (from Java), `webgl1`, `webgl2` (bool), `maxTextureSize`, renderer string if
`WEBGL_debug_renderer_info` allows, cold start ms (Java: `Process.getStartElapsedRealtime()` to the first `rendered`),
first map `idle` ms, states received / rendered / dropped, render ms p50 / p95 / max, fps during the last pan,
jank count, context losses / rebuilds, blanks, background / foreground cycles, uptime, PSS MB samples (Java:
`Debug.getPss()` each minute, last 1440 kept), TalkBack on (Java: `AccessibilityManager.isTouchExplorationEnabled`).
Java writes the report to `files/pilot_report.json` every minute and on every `onStop`; a "Share report" button sends
it with `ACTION_SEND`. `pilot/measure.sh` (adb, run by the owner): installs the pilot, `am start -W` cold start x5 for
the pilot and for `com.clearevo.bluetooth_gnss` (when installed), `dumpsys meminfo` of both after 60 s,
`dumpsys gfxinfo` of the pilot, pulls the report; prints one table. A 24 h soak = leave it in front with the screen
on, plus `measure.sh soak` cycling HOME / reopen every 10 min (adb), then pull the report.

## Browser check (`browser_check.mjs`, sandbox stand-in for the phone)

Chromium headless with SwiftShader WebGL. A fake bridge (`window.btgnss` with `postMessage` / `onmessage`, the same
shape as the injected object) feeds 10 Hz view states built by a JS copy of nothing - it loads fixture states from
`pilot/web/test/fixtures/states.ndjson` (generated by the Java unit test from the real parser, committed). Checks:
SVG has one circle per satellite with a position, bar count = `bars()` length, the TalkBack summary is the `aria-label`
of the sky SVG, render of a state < 16 ms p95 in the headless run, 10 s at 10 Hz -> >= 95 `rendered` messages, DOM
node count after 10 s equals after 1 s (no growth), the map is created (the default vector style and all tiles are blocked in the
sandbox - the check needs only the map object and its canvas, and that a blocked style is not fetched again and again), a forced `WEBGL_lose_context`
`loseContext()` -> `ctxlost` then a rebuilt map with a canvas, a page with WebGL disabled shows the message and the
panels still render.

## Java unit tests (`pilot/app/src/test`)

On the JVM with the host .so (`rust/target/release`, `-Djava.library.path`): `demo_10hz` checksums and shape;
`view_logic` from the real parser over 10 s of demo epochs (fix every epoch, sats once a second and kept between,
seq increments, absent unknowns, cap); `coalesce` (newest wins, dropped count, empty take is null); the fixture file
`states.ndjson` is regenerated only with `GOLDEN_WRITE=1` and otherwise must equal what the code produces.

## Review amendments (phase 1 Fable review, 2026-12-19)

These override the text above where they differ. Each is pinned by a failing test written before the pilot code
(`pilot/web/test/`, `pilot/app/src/test/`). "Verified" = run in the sandbox's headless Chromium 158 with the
unmodified `maplibre-gl` 5.24.2 npm package.

**Wrong assumptions corrected**

- A1. `maplibregl.supported()` does not exist in 5.24.2 (verified: `undefined`; removed in v3). The page probes with
  its own `canvas.getContext("webgl2") || getContext("webgl")` and wraps `new maplibregl.Map` in try/catch.
- A2. `map.remove()` calls `WEBGL_lose_context.loseContext()` on its own canvas (verified: our listener got one
  `webglcontextlost` after `remove()`). The page's listener is removed (or its map generation checked) BEFORE
  `remove()`, or every rebuild counts a false loss and rebuilds again. One real loss = exactly one `ctxlost` and one
  `ctxrestored`, and the counts then stay still.
- A3. Chromium never restores a context lost through `loseContext()` by itself (verified, both WebGL versions), so a
  forced loss only walks the "2 s without restore" branch. The browser check runs both: loss + `restoreContext()`
  within 2 s, and loss alone. MapLibre 5.24.2 also recovers a restored context itself; the pilot still rebuilds in
  both branches (one code path, and the 24 h soak measures that path).
- A4. `postVisualStateCallback` is not a frame tick (it fires once for one request id when a DOM state is ready to
  draw). The UI side takes from the slot in a `Choreographer.postFrameCallback` loop, at most every 50 ms, started in
  `onStart` and stopped in `onStop`.
- A5. `Debug.getPss()` sees only the app's own process. The WebView renderer is a separate sandboxed process (and is
  where the DOM, JS heap and tile images live), so it is the larger half. The report names the Java sample
  `pss_app_mb`; `measure.sh` adds `dumpsys meminfo` of the `sandboxed_process` bound to the pilot at each sample
  (60 s, and every 10 min in the soak) and prints app + renderer beside Flutter's single process.
- A6. A blank WebView after background / foreground (the thing the soak looks for) cannot be seen from JS: the DOM is
  intact, the surface is not drawn. Java checks it: 2 s after every `onStart` and every 10 min, `PixelCopy` of the
  WebView's window rect into a 32 x 32 bitmap, judged by `blank_logic.is_blank(int[] argb, int tolerance)` (pure:
  true when every pixel's A, R, G, B are within `tolerance` of the first pixel's; null or empty = false, no
  evidence). Counted as `blanks_java`. The page's own `blank` (sky SVG with a zero-size box, or no satellite circle
  while the state has satellites with a position; checked once a second) stays as `blanks`.
- A7. The Flutter build's bundled DEMO is 1 Hz with 8 GPS satellites, the pilot is 10 Hz with 24. Memory, CPU and
  frame numbers are compared only when Flutter replays the same stream: `test_demo_10hz` writes 600 s of
  `demo_10hz` to `pilot/build/demo_10hz_600s.nmea` when `PILOT_DEMO_WRITE=1`, and the owner picks that file as the
  Flutter DEMO source before `measure.sh`. `am start -W` times the activity's first frame in both apps, not the
  first rendered state; only the pilot's own `cold_start_ms` reaches the first state.

**Gaps filled**

- A8. Renderer death: `WebViewClient.onRenderProcessGone` returns true, counts `renderer_gone`, destroys the WebView
  and builds a new one (without it the app is killed with the renderer). The `replyProxy` exists only after the
  page's `ready`; states offered before `ready`, and after a renderer death until the next `ready`, are dropped and
  counted. Java -> JS messages are a view state (has `seq`) or a command `{"k":"measure?"}`; the page answers that
  with `measure` at once, and also posts `measure` every 60 s. Java asks in `onPause` (JS may not run after `onStop`).
- A9. Soak validity: the activity sets `FLAG_KEEP_SCREEN_ON`. The pilot has no foreground service, so Android may
  kill it between HOME / reopen cycles; the report carries `starts` (process starts, kept in SharedPreferences)
  and `uptime_ms` of this process, and `measure.sh soak` pulls the report before each HOME so a kill loses nothing.
  A soak whose `starts` rose says so in the table: it measured cold restarts, not resumes.
- A10. TalkBack: the sky SVG has `role="img"` and its `aria-label` is `skySummary(state)`, rewritten only when the
  sentence changes (so at most once a second; no `aria-live`). The bars container is `role="list"`, each bar
  `role="listitem"` with `aria-label` = its `label` + level. With TalkBack on, Chromium builds the accessibility
  tree and every attribute write costs more: the owner runs the 60 s measurement twice, TalkBack off and on (the
  report's `talkback` tells them apart), and notes by hand: summary read on focus, a bar read on swipe, map
  explorable or skipped, no speech flood while the panel updates.
- A11. Frame pacing is measured all the time, not only while panning: the page keeps the last 600
  `requestAnimationFrame` times (`fps`, `jank` in the report, budget 34 ms), plus `pan_fps` / `pan_jank` over the
  last map `movestart`..`moveend`. `rendered.ms` is only the JS time of the DOM writes; style, layout and paint
  happen after it and show in `jank` and in `dumpsys gfxinfo`.
- A12. Bounded: render times keep the last 6000 (`RENDER_KEEP`), frame times the last 600, `bars()` returns at
  most 512 bars, `view_logic.SATS_MAX` = 128 (the first 128 of the parser's list).

**Contracts made exact (the tests use these names)**

- A13. Page: `#sky` (the SVG; satellites are `circle.sat` with `data-sat="<sys><prn>"`, `cx`, `cy`), `#bars`
  (rows are `.bar`), `#map` (MapLibre container; its canvas is `canvas.maplibregl-canvas`), `#mapmsg` (hidden unless
  the map cannot be made), a visible "DEMO" label. Bridge object `window.btgnss`: `postMessage(string)`, and the page
  sets `onmessage` (called with `{data: string}`) before it posts `ready`.
- A14. `sky-logic.js`: `skyPoint` is relative to the centre (north `{x:0, y:-r}`, east `{x:r, y:0}`, radius linear in
  elevation; az 360 = 0; a non-number, NaN or r <= 0 -> null). `bars`: system order GP, GL, GA, GB, GQ, GI, then
  others by code; a non-finite cn0 gives no bar; empty `sigs` = no sigs; not an array -> `[]`. `sysName`: GPS,
  GLONASS, Galileo, BeiDou, QZSS, NavIC, an unknown code as given, a non-string "?". `skySummary`:
  `"DEMO. 18 of 24 satellites used: GPS 6, GLONASS 4, Galileo 4, BeiDou 4."` (used per system, systems with none
  left out, "DEMO. " only when `state.demo`), `"0 of 5 satellites used."`, `"No satellites."` for no list or no state.
  `mapStyle(id)` returns the style address (a string) for a vector style and a style object for `osm`; `DEFAULT_MAP`
  = `"liberty"`; `MAP_STYLES` is frozen `[{id, name}]` in cycle order; `nextMapStyle` of the last, of `ofm` + 1 and
  of an unknown id continue from where that id resolves (`ofm` -> `positron`, unknown -> `positron`);
  `mapStyleName` of an unknown id is the default's name. The fallback is `mapFallback(id, failed)` (pure: the id to
  try after style `id` could not be read, `"osm"` the first time, null when `id` is already `osm` or `failed` already
  holds `osm`), so a blocked network never loops; a rebuild after a context loss starts from the style in use.
- A15. `measure-logic.js`: `fpsWindow` = (n - 1) * 1000 / (last - first); null under 2 times, for a non-array, a
  non-finite time or a span <= 0. `jank` counts gaps > budget; bad input counts 0. Percentiles are nearest rank
  (`sorted[ceil(p * n) - 1]`). `report(parts)`, `parts` = `{gl: {webgl1, webgl2, maxTextureSize, renderer},
  renderMs: [], frameTimes: [], panFrameTimes: [], budgetMs, counts: {received, rendered, ctxLost, ctxRebuilt,
  blanks}, mapIdleMs, uptimeMs}` -> `{v: 1, webgl1, webgl2, max_texture_size, renderer, map_idle_ms,
  states: {received, rendered}, render_ms: {p50, p95, max}, fps, jank, pan_fps, pan_jank, ctx_lost, ctx_rebuilt,
  blanks, uptime_ms}`; a part that is missing or not a finite number is left out (never 0, null or NaN).
  The `measure` message is `{"k":"measure", ...the report's fields}`. Java's file
  is `{"v":1,"java":{webview_pkg, webview_version, cold_start_ms, dropped, renderer_gone, blanks_java, bg_fg_cycles,
  starts, uptime_ms, pss_app_mb, talkback},"web":<the last measure>}` (implementation adds `device` and
  `android`, so a shared report names its phone; `pss_app_mb` is the list of one-minute samples, at most 1440).
- A16. `coalesce`: `new coalesce.slot()` is one mutable struct shared by the reader thread and the UI thread;
  `offer(s, state)` stores and returns `s` (a null state is ignored); `take(s)` returns the state or null and
  empties; `dropped(s)` reads the count. Safe from two threads (a private lock around the few lines, no call-out
  under it); a liveness test hammers it.
- A17. `view_logic`: `new view_logic.memo()`; the state also carries `"sats_t"` (the `now_ms` at which the kept list
  arrived) so the page can call a list old (mechanism here, the age policy in the page); a list entry without `sys`
  or `prn` is skipped; null, empty or unparsable `feed_json` returns null and leaves `m` (and `seq`) unchanged. JSON
  on the JVM: `testImplementation 'org.json:json:20240303'` as the main app (android.jar has stubs only), and
  `systemProperty "java.library.path", "${rootDir}/../rust/target/release"` in the pilot's test task.
- A18. `demo_10hz.epoch`: a negative `t_ms` or one that is not a multiple of 100 throws
  `IllegalArgumentException`. The UTC time starts at 2026-01-01 00:00:00 and the date rolls at midnight (a 24 h soak
  crosses it; a time that goes back would be refused by the parser). Lines are ASCII, at most 82 bytes, CR LF ended.

**Running the failing-first tests**

- `node --test pilot/web/test/*.test.mjs` (49 tests), `node pilot/web/test/browser_check.mjs` (54 checks, exit 1 on
  a failure; `PILOT_WEB_DIR` / `PILOT_FIXTURE` point it at another bundle or fixture), the Java tests through the
  pilot's `testDebugUnitTest` after `cd rust && cargo build --release` (43 tests; `test_blank_logic` joins the
  classes named under "Java unit tests").
- Sandbox Chromium (Playwright headless, 158): WebGL 1 and 2 run on SwiftShader (ANGLE over Vulkan) with no flags
  at all; `--use-gl=angle --use-angle=swiftshader --enable-unsafe-swiftshader` give the same and are passed only to
  pin the backend. `WEBGL_lose_context` works on both; MAX_TEXTURE_SIZE 8192.

**Noted, not changed**

- OpenStreetMap's tile policy asks for an identifying User-Agent / Referer; a WebView sends Chromium's UA and the
  referer `https://appassets.androidplatform.net/`. Fine for a pilot on one phone; phase 4 must decide.
- The pilot runs one WebView with a map always mounted. Phase 4's real shell keeps a foreground service alive and
  may hide the map; memory and blank-view numbers from the pilot are an upper bound for the panels alone.

## Review round 1 (implementation, 2026-12-19)

Fixed with failing tests first (`pilot/web/test/browser_review1.mjs`, `measure_sh.test.mjs`): a style that was
read keeps its vector look when a sprite / glyph / tile fails (only a style that never arrived falls back:
`styledata` seen); a rebuild after a loss that cannot make a map is not counted, leaves no canvas, and is tried
again every 3 s until the GPU is back; frame times are cleared when the page is hidden (a pause is no frame gap);
`measure.sh` prints the report's cold_start_ms, blanks_java, renderer gone, page blanks, context counts and starts,
with a NOTE when starts rose (cold restarts, not resumes), and asks the owner to run the Flutter DEMO on the same
10 Hz file before its memory sample. Shell fixes (not runnable on the JVM): the Java report is one per process;
`dropped` is split into hidden / visible / not ready beside offered and sent; the blank check waits for the first
rendered state and re-checks the WebView; a frozen surface is caught by three PixelCopies of a 12 dp beat block
the page shades per state (`blank_logic.all_alike`, `frozen_java`); the previous run's report is kept as
`pilot_report.prev.json`; a renderer death keeps the dead page's last measure (`web_earlier`); talkback is read
at report time; one report writer at a time; a WebView leaves its parent before destroy; unknown page messages
are counted; the build fails without the Rust library; the page sits inside the system bars (edge-to-edge).

Known, not changed: the renderer PID in `measure.sh` is the newest sandboxed process after the pilot started
(close other WebView apps first). The pilot keeps a rAF loop and a Choreographer callback running every frame
(A11) where Flutter idles when nothing changes, so its CPU / battery numbers are an upper bound.

## Review round 2 (2026-12-19)

Fixed (failing tests first: `browser_review2.mjs`, `measure_sh_review2.test.mjs`): `measure.sh` says "killed and
restarted" only when `starts` rose during a soak (it counts every start since install), prints fps, jank, render p95,
dropped while shown, frozen_java and the number of blank checks done, pulls the report after HOME (so the page's
answer to onPause is in it), keeps the other app stopped during each memory sample, and goes on without a terminal
at the Flutter step; a measure taken while hidden keeps the frames last drawn (frames are cleared only on coming
back, the page's own timer stays quiet while hidden); only the style asked for falls back to OSM tiles, on its own
fetch error or on an answer that is no style (a sign-in page), never on a sprite / tile error of the style it
replaces. Shell: the edge-to-edge insets are API 30+ only (minSdk 26 crashed; lint now fails the build on errors), a
measure that arrives while hidden is written at once, blank checks retry every second until the first render and
then run every 4 min (`blank_checks` counts them), drops are accounted when a hidden report is written, a renderer
lost in the background is rebuilt at onStart, the previous report is kept only when its run lasted a minute, and
the report text is built under the file lock.

## Not in the pilot

Settings, NTRIP, the service, mock location, real receivers, sharing, offline maps, i18n, the Leaflet fallback.

## Fire tablets (theory, no device; Amazon spec pages read 2026-12-19)

- ABIs (Amazon device specifications, Fire and Fire HD models pages): every 2019-2020 model (Fire 7 9th gen, Fire HD
  10 9th gen, Fire HD 8 / 8 Plus 10th gen) is 32-bit only, so an arm64-only APK - the current release AND this
  pilot - cannot run there. 2021-2024 models list "32bit/64bit". 2026 models: field blank. Amazon's submission page
  says "Do not remove support for 32-bit (armeabi-v7a)". This is a question for the release app, not the pilot
  (TODO.md).
- WebView: Amazon WebView (a Chromium build, "transparent replacement" of Android's). Package, update path, Chromium
  version and WebGL 1/2 are not documented; a forum post says it updates only with the OS. The shell already checks
  `WEB_MESSAGE_LISTENER` at run time and falls back to `addJavascriptInterface`; the page already says "Map needs
  WebGL" when there is none. Verdict in theory: the panels run on any Fire OS WebView; the MapLibre map is the risk
  (old Chromium, WebGL unknown), which the Leaflet raster fallback planned for phase 4 covers.
- Mock location: Amazon documents Developer options (tap the serial number 7 times) but not "Select mock location
  app"; unconfirmed.
