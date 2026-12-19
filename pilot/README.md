# BTGNSS pilot (batray_merge phase 1)

Throwaway measurement app: a plain Java activity with one WebView showing a 10 Hz DEMO sky view, signal bars and a
MapLibre map, fed by the real Rust parser. It answers whether a Java + WebView shell can replace the Flutter UI.
Contract and findings: `../docs/pilot_spec.md`. Debug-signed only; never published.

## Build and test (from the repo root)

    cd rust && cargo build --release && cd ..        # host library for the Java tests
    pilot/build_rust.sh                              # arm64 library into the APK (NDK 28)
    android/gradlew -p pilot assembleDebug testDebugUnitTest
    node --test pilot/web/test/*.test.mjs
    node pilot/web/test/browser_check.mjs            # headless Chromium, software WebGL

APK: `pilot/app/build/outputs/apk/debug/app-debug.apk`. `android/gradlew` is made by Flutter (`flutter pub get`
in the repo) and is not in git; with `ANDROID_HOME` set any Gradle 9.5 works too. The build stops when the Rust
library is missing.

Also the review rounds' browser checks: `for t in pilot/web/test/browser_review*.mjs; do node $t; done` (headless
Chromium; rounds 8 and 9 hold the page hidden or wait on a silent style, a few minutes each).

## On the phone (owner)

1. `pilot/measure.sh` - installs the pilot, cold start x5 for the pilot and the Flutter app, memory (app + WebView
   renderer) after 60 s, frame stats, pulls `files/pilot_report.json`. Run it with TalkBack off, then on.
2. For a fair memory / CPU comparison, give the Flutter app the same stream: run
   `PILOT_DEMO_WRITE=1 android/gradlew -p pilot testDebugUnitTest --tests '*test_demo_10hz*'`, copy
   `pilot/build/demo_10hz_600s.nmea` to the phone and pick it as the Flutter app's DEMO file.
3. Soak: `pilot/measure.sh soak` (24 h, HOME and reopen every 10 min; keep the phone on its charger).
4. In the app: "Pan test" (3 s of panning, fps on the button), "Map: ..." cycles Streets / Light / OSM tiles,
   "Share report" sends the report text.

By hand with TalkBack on: the sky summary is read on focus, a bar is read on swipe, the map is explorable or
skipped, and nothing is spoken over and over while the panel updates.
