# Archive notes (archived 2026-04, resumed 2026-12)

This repository was archived in April 2026 and resumed in December 2026: with
the help of Claude Code (CLI) the pressure of development has lessened a lot.
The notes below record the build environment and details that are otherwise
easy to lose.

## Toolchain (December 2026)

- **Flutter SDK:** 3.50.1 stable (Dart 3.14)
- **Rust:** 1.100.1 stable, target `aarch64-linux-android`
- **flutter_rust_bridge / codegen:** 2.13.0 (`pubspec.yaml` and `rust/Cargo.toml` must match)
- **cargokit** (in `rust_builder/cargokit`): fzyzcjy/cargokit 6f7144d from the FRB 2.13 template, with one local patch (parse compileSdk `37.0`). `build.sh` checks the APK and AAB for `librust_lib_bluetooth_gnss.so` and arm64-only.
- **Android:** AGP 9.3.1, Gradle 9.5.0, compileSdk 37 (minor 2), targetSdk 36 (Play minimum since Aug 2026), minSdk 26, NDK 28.2.13676358, Java 17
- **Target ABI:** arm64-v8a only (`disable-abi-filtering=true` in `android/gradle.properties`, or Flutter adds 32-bit and x86_64)
- NDK r28+ is needed for 16 KB page alignment of the Rust library (Play requirement for targetSdk 35+); NDK 27 produced 4 KB.

History: 3.0.7 was built with Flutter 3.29.x (its `pubspec.lock` needs Dart 3.7; the docs said 3.24.3) and irondash/cargokit 918f280; `rust_builder/` was only on the build machine until December 2026.

## Versions on Google Play

- 2.1.5 (build 215), August 2025, stayed on Play for over a year; 3.0.1 to 3.0.7 were GitHub pre-releases only.
- From December 2026 versions are dates: name `YYYY.MM.DDN` (`N` = release number of that day, 0-9), code `YYYYMMDDN`. The first is 2026.12.031 (code 202612031). `tool/next_version.py --write` sets the next one.

## Signing

Release builds expect `key.properties` in the **parent** directory of the repo
(i.e. `../key.properties` relative to the project root) with:

```
storeFile=/path/to/keystore.jks
storePassword=...
keyAlias=bluetooth_gnss
keyPassword=...
```

The keystore itself is not in this repo. A forker will need to generate their
own keystore and publish under their own `applicationId`.

## Flutter flavors

Two apps build from this single codebase:

| Flavor   | Entry point              | applicationId                   |
|----------|--------------------------|---------------------------------|
| `btgnss` | `lib/main.dart`          | `com.clearevo.bluetooth_gnss`   |
| `batray` | `lib/main_batray.dart`   | `com.clearevo.batray`           |

Build scripts: `build.sh` / `build_batray.sh`.

## Architecture in one paragraph

Three-language stack: **Dart** (Flutter UI in `lib/`), **Java** (Android
foreground service, Bluetooth RFCOMM, NTRIP in
`android/app/src/main/java/com/clearevo/...`), and **Rust** (NMEA + Qstarz
parsers in `rust/src/`, called from Java via JNI — *not* via
flutter_rust_bridge for the hot parsing path; FRB is only used for a small
`api/simple.rs` surface). Communication between Dart and Java goes over
`MethodChannel` (`com.clearevo.bluetooth_gnss/engine`) and `EventChannel`
(`.../engine_events`, `.../settings_events`).

## Likely first breakage points for a future forker

1. **Google Play `targetSdk` floor** rises every August — bump
   `android/app/build.gradle` and re-test.
2. **Mock location API** behavior on new Android versions. The app sets mocks
   on `"gps"`, `"network"` and (API 31+) `"fused"` LocationManager test
   providers, plus Google Play services' fused provider via Google's
   `play-services-location` (`setMockMode`). From July 2025 to Dec 2026 the
   fused part used microG's client library, which sends only legacy calls; see
   CLAUDE.md "Mock Location Providers". If Google Maps stops following, look
   at the "Play services fused mock" lines in app_trace.txt first.
3. **Bluetooth permission model** changes (Android 12 / 13 / 14 each tightened
   something).
4. **Foreground-service-from-broadcast-receiver** restrictions on Android 12+
   are already worked around by routing intents to `MainActivity` instead of
   `BroadcastReceiver`. See `MainActivity.java` and `Autostart.java`.

## Companion repo

The earlier library extraction at
`https://github.com/ykasidit/libbluetooth_gnss` is also archived as of the
same date.

## License

GPL v2 — fork freely. See `LICENSE` / the README footer.
