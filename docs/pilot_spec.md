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
node count after 10 s equals after 1 s (no growth), the map is created (`ofm` not fetched: offline sandbox may block;
`osm` tiles may fail - the check needs only the map object and its canvas), a forced `WEBGL_lose_context`
`loseContext()` -> `ctxlost` then a rebuilt map with a canvas, a page with WebGL disabled shows the message and the
panels still render.

## Java unit tests (`pilot/app/src/test`)

On the JVM with the host .so (`rust/target/release`, `-Djava.library.path`): `demo_10hz` checksums and shape;
`view_logic` from the real parser over 10 s of demo epochs (fix every epoch, sats once a second and kept between,
seq increments, absent unknowns, cap); `coalesce` (newest wins, dropped count, empty take is null); the fixture file
`states.ndjson` is regenerated only with `GOLDEN_WRITE=1` and otherwise must equal what the code produces.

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
