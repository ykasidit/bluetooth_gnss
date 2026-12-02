# Archived notes (2026-04, updated 2026-12)

This repository was archived in April 2026 and unarchived in December 2026
for one maintenance release (3.0.8) that ships the fixes already in the repo
to Google Play. The notes below capture the last-known-good build environment
and a few details a future forker would otherwise have to rediscover.

## Last-known-good toolchain

- **Flutter SDK:** 3.29.3 — `pubspec.lock` needs Dart >= 3.7 (3.24.3 cannot resolve it)
- **cargokit** (in `rust_builder/cargokit`): irondash/cargokit 918f280. Newer cargokit skips the Rust build on Flutter 3.29 without failing; `build.sh` checks the APK for `librust_lib_bluetooth_gnss.so`.
- **Rust:** 1.90 (`rustup install 1.90 && rustup default 1.90`)
- **flutter_rust_bridge_codegen:** 2.11.1 — must match `pubspec.yaml`
- **Android:** minSdk 26, targetSdk 36, compileSdk 36, NDK 27.0.12077973, Java 17
- **Target ABI:** arm64-v8a only

## Final app version on Google Play

3.0.8 (build 308), the December 2026 maintenance release. Before it, Play had
2.1.5 (build 215, August 2025) for over a year; the 3.0.x versions up to 3.0.7
were GitHub pre-releases only. Version format in `pubspec.yaml` is
`major.minor.patch+buildNumber`.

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
   on both `"fused"` and `"gps"` providers via microg's
   `org.microg.gms:play-services-location` (intentionally not Google Play
   Services). If this stops working, that's the most likely root cause.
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
