# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

This repo builds two Android apps from one codebase using Flutter flavors:
- **Bluetooth GNSS** — connects to external Bluetooth GPS/GNSS receivers and provides location data to Android via mock location providers. Published on [Google Play](https://play.google.com/store/apps/details?id=com.clearevo.bluetooth_gnss). Entry point: `lib/main.dart`
- **BatRay** — Not built or published (owner, 2026-12-02). Entry point: `lib/main_batray.dart`. Never build or publish the `batray` flavor.

Both share the same Flutter + Rust + Java three-language stack and `libbluetooth_gnss_service`. Licensed under GPL v2.

## Status: resumed (owner, Dec 2026)

Resumed in Dec 2026 (owner: with Claude Code the pressure of development has lessened a lot). The first release, 2026.12.031, ships to Google Play the fixes that were on `master` but never released (Play had 2.1.5 from Aug 2025 while `master` was 3.0.7+307) plus the review fixes. For that release: no feature work, no merges of other apps, no refactors. Issues are read, not on a schedule. The app's job is to be a reliable bridge from the receiver into the app the user already chose (Google Maps, OsmAnd, GIS apps); judge every change by that. Users to keep in mind: tablets with weak or no GPS used as car navigation (largest group, Japan, Fire tablets), field GIS with Bad Elf, mining/exploration tablets, OSM mapping with u-blox F9P + NTRIP, boat/RV with Garmin GLO 2, legacy and DIY receivers.

## Build Commands

The project uses **Flutter flavors** to build two apps from one codebase:
- **btgnss** — Bluetooth GNSS (applicationId: `com.clearevo.bluetooth_gnss`)
- **batray** — BatRay (applicationId: `com.clearevo.batray`)

```bash
# Install dependencies
flutter pub get

# Analyze (strict mode: --fatal-warnings)
flutter analyze --fatal-warnings

# Build Bluetooth GNSS (btgnss flavor)
flutter build apk --flavor btgnss -t lib/main.dart
./build.sh                        # full release: analyze + clean + build + copy APK

# Build BatRay (batray flavor)
flutter build apk --flavor batray -t lib/main_batray.dart
./build_batray.sh                 # full release: analyze + clean + build + copy APK

# Debug run
flutter run --flavor btgnss -t lib/main.dart
flutter run --flavor batray -t lib/main_batray.dart

# Release build + push
./build_and_push_release.sh       # btgnss
./build_and_push_release_batray.sh  # batray

# Regenerate Rust FFI bindings (after modifying rust code)
flutter_rust_bridge_codegen generate
# May need to restore main.dart afterwards:
git checkout lib/main.dart

# Regenerate app icons
dart run flutter_launcher_icons
```

## Tests

```bash
# Run Dart/Flutter tests
flutter test

# Run a single test file
flutter test test/some_test.dart

# Java unit tests: open the `android/` subfolder as a separate Android Studio project,
# then navigate to libecodroidgnss_parse > java > (test) and run tests from there.
```

Test coverage is minimal — `test/widget_test.dart` and `test/some_test.dart` exist.

## Required Toolchain

- **Flutter SDK**: 3.50.1 stable (Dart 3.14). `package:flutter/material.dart` is deprecated since 3.47 in favour of `material_ui`, but `pref` and `flutter_map` still take Flutter-material types, so each import carries a reasoned `ignore`; migrate when they do.
- **rust_builder/**: flutter_rust_bridge 2.13 app template, cargokit fzyzcjy/cargokit `6f7144d` with one local patch (`bluetooth_gnss patch` in `gradle/plugin.gradle`: AGP 9 reports compileSdk `android-37.0`). It builds the Rust .so during the Flutter build. Before Dec 2026 it existed only on the owner's machine, and irondash cargokit silently skipped the Rust build on a mismatched Flutter, so `build.sh` fails when the APK/AAB lacks `librust_lib_bluetooth_gnss.so` or carries a non-arm64 ABI.
- **Rust**: 1.100.1 stable, `rustup target add aarch64-linux-android`
- **flutter_rust_bridge_codegen**: 2.13.0, must match `pubspec.yaml` and `rust/Cargo.toml`; only needed when `rust/src/api/` changes
- **Android signing**: `key.properties` file in parent directory (`../key.properties`) with keystore path and credentials

## Architecture

### Three-Language Stack

```
┌──────────────────────────────────────────┐
│  Flutter/Dart (UI layer)                 │
│  lib/*.dart                              │
├──────────────────────────────────────────┤
│  Platform Channels (MethodChannel/Event) │
├────────────────────┬─────────────────────┤
│  Java (Android)    │  Rust (via JNI)     │
│  android/app/src/  │  rust/src/          │
│  Service, BT mgmt  │  GNSS parsing       │
└────────────────────┴─────────────────────┘
```

**Dart** (`lib/`): UI screens, connection state machine, settings. Entry point is `main.dart`, main navigation in `home.dart` (tabs: Connect, Map, Settings, Messages).

**Java** (`android/app/src/main/java/`): Two packages:
- `com.clearevo.bluetooth_gnss` — `MainActivity.java` (platform channel setup, method/event handling), `Autostart.java`, `StartConnectionReceiver.java`
- `com.clearevo.libbluetooth_gnss_service` — `bluetooth_gnss_service.java` (core foreground service), `rfcomm_conn_mgr.java` (Bluetooth RFCOMM), `ntrip_conn_mgr.java` (NTRIP RTK corrections), I/O threads, logging

**Rust** (`rust/src/`): Performance-critical GNSS parsing called from Java via JNI (not through flutter_rust_bridge for the main parsing path):
- `lib.rs` — JNI entry points (`NativeParser.parse()`, `NativeParser.reset()`, `NativeParser.parse_qstarz_pkt()`)
- `nmea_parser.rs` — NMEA 0183 sentences (GGA, GSA, RMC, VTG, GLL, $PUBX), multi-constellation
- `qstarz_parser.rs` — Qstarz proprietary binary protocol
- `gnss_parser.rs` — Parser orchestration
- `api/simple.rs` — flutter_rust_bridge FFI interface (basic functions)

### Platform Communication

- **MethodChannel** `com.clearevo.bluetooth_gnss/engine`: Dart→Java request-response (connect, get_bd_map, get_mountpoint_list, etc.)
- **EventChannel** `com.clearevo.bluetooth_gnss/engine_events`: Java→Dart streaming (live GNSS data, mock location timestamps, device messages)
- **EventChannel** `com.clearevo.bluetooth_gnss/settings_events`: Settings change notifications

### Connection State Machine

`ConnectState` enum drives UI: Loading → PendingRequirements → ReadyToConnect → Connecting → Connected. Each state has a corresponding screen widget (`connect_screen_idle.dart`, `connect_screen_connecting.dart`, `connect_screen_connected.dart`).

### Generated Code

`lib/src/rust/` contains auto-generated flutter_rust_bridge bindings — do not edit manually. Regenerate with `flutter_rust_bridge_codegen generate`.

## Code Style

- Analysis uses `flutter_lints` with `strict-casts: true` and `strict-raw-types: true`
- Snake_case identifiers are allowed (non_constant_identifier_names and constant_identifier_names disabled)
- Java code uses snake_case for class names (e.g., `bluetooth_gnss_service`, `rfcomm_conn_mgr`)
- R8 minification is ON in release builds (since 2026-03). `android/app/proguard-rules.pro` keeps `NativeParser` (JNI), all `com.clearevo.**`, Gson, microG and Flutter. A new JNI entry point, a native callback into Java, or new reflection = a keep rule in the same commit, then check the release APK (`apkanalyzer dex packages`), not the debug one.
- Target ABI: arm64-v8a only
- Android Gradle lint: `abortOnError = true`, `warningsAsErrors = true`

### Tasker/External Intent Support

External apps (Tasker, Automate, etc.) can trigger connect/disconnect via intents. On Android 12+ (API 31+), intents must target the **Activity** (not Broadcast Receiver) because foreground service starts from broadcast receivers are restricted.

- **Intent actions**: `bluetooth.CONNECT`, `bluetooth.DISCONNECT`, `tasker.MOCK`
- **MainActivity** handles intents via `onNewIntent()` (singleTop) and `configureFlutterEngine()` (fresh launch)
- **BroadcastReceivers** (`StartConnectionReceiver`, `Autostart`) still exist for backward compatibility — on Android 12+ they forward to MainActivity
- **BOOT_COMPLETED** is exempt from the restriction and starts the service directly via `Autostart`
- Connection parameters are loaded from `last_connect_dev.json` (saved by `Util.save_connect_args()` on each connect from the app)
- `bluetooth.CONNECT` supports a `config` extra with JSON overrides for keys in `BT_CONNECT_ARGS`, `BT_MOCK_ARGS`, `NTRIP_CONNECT_ARGS`

### Mock Location Providers

`gps`, `network` and (API 31+) `fused` are LocationManager test providers (`lm_test_provider()`; properties from `getProvider()`, defaults when null, e.g. Fire tablets without GPS). Activation is gated on the mock-location AppOp (fail open if unreadable; Android 10+ add/set do nothing silently for a non-selected app), removes a killed run's leftover provider first and treats "already exists" as ours; a provider that vanishes mid-session (IllegalArgumentException/SecurityException on set) is registered again. On top, when `GoogleApiAvailability` reports SUCCESS, Google's `com.google.android.gms:play-services-location` `setMockMode(true)` + `setMockLocation()` per fix (`fused_mock()`): Google Maps reads Play services' fused provider, which otherwise blends its own Wi-Fi/cell fixes. A failure is retried after 30 s with `setMockMode(false)` then `true` (21.4 ignores a second `true`); callbacks carry a generation so a closed session's results are ignored; results logged once per change (`fused_status_line`). `m_mock_lock` serialises activate / per-fix provider calls / deactivate against close() (liveness test in test_mock_robustness). Sources (Dec 2026, read in source): FakeTraveler, gnss-link, locationjoystick register gps+network+fused(31+) via LocationManager only; Mock-my-GPS and anyloc (`MockLocationService.kt`: "Google Maps and most apps read Play Services' fused location ... Its mock mode is the only way to silence the real fixes there") also call Play services' setMockMode with Google's library. microG's client (0.3.6 to 0.3.14) sends only the legacy calls that Google's client uses for old Play services, and our results were never checked. Trade-off: a proprietary library again (issue #97). History: 2.0.3-2.0.8 mocked every provider; 2.0.9-3.0.7 dropped `network` (issue #101); 2.1.5 also threw on a null `getProvider("gps")`; July 2025 moved fused to microG's client.

## Git Workflow

- Use `git pull` and `git push` — **never rebase**. Exact commit history and line-by-line authorship must be preserved.

## Key Build Notes

- Android: AGP 9.3.1, Gradle 9.5.0, minSdk 26, targetSdk 36 (Play minimum since Aug 2026), compileSdk 37 + compileSdkMinor 2, NDK 28.2.13676358 (r28+ = 16 KB page alignment, a Play requirement; NDK 27 gave 4 KB), Java 17. `android/gradle.properties`: `disable-abi-filtering=true` keeps arm64-v8a only (Flutter 3.50 otherwise adds every ABI), `nonFinalResIds=true` (R8 resource shrinking), `newDsl/builtInKotlin=false` as in the Flutter template, heap 4 GB.
- Version format (from Dec 2026): `YYYY.MM.DDN+YYYYMMDDN`, N = release of that day 0-9 (e.g. 2026.12.031+202612031). Set it with `python3 tool/next_version.py --write`; tests in `tool/test_next_version.py`. Flutter writes the name with its leading zeros unchanged.
- `push_release.py` creates the GitHub release `v<version>` with `app-release.apk`; `build.sh` also writes `app-release.aab` for Play.

## House rules (merged from the ClearEvo tools rules, 2026-12-02)

Same spirit as `ykasidit/tools` CLAUDE.md "Engineering rules, all languages" and the BatRay Lifecycle rule, in this repo's languages. They apply to NEW and CHANGED code; the legacy service is not refactored to match during maintenance (owner: no refactor), but a fix must not make it worse.

### Truthfulness (store text, README, release notes, commit messages)
- Every public sentence traces to the owner's words, the code, or a verified record. "Tested" = the owner tested it on a device; everything else is "reported by users". No plausible filler ("trusted by", "many users", "works with all apps"), no 32-bit claims (arm64-v8a only).
- Never name an employer, customer, operator or vendor anywhere unless the owner put it there.
- Disclose Claude co-authorship where Claude wrote code or text. After writing public copy, re-read it once as a hostile fact-checker.

### Code
- **Style:** Linux kernel coding style where it applies (brace rule: no braces around a single statement, but if one branch needs braces all do). Rust: rustfmt default. Dart: `flutter analyze --fatal-warnings` clean. Java: existing snake_case names stay.
- **No emoji in program output** (log lines, toasts that go to logs, notifications text is UI and fine). Plain ASCII in logs.
- **Comments concise:** one line on *why*; keep load-bearing facts (why an `unsafe` is sound, a corrected magic number) tersely.
- **Functional core, imperative shell:** decode, rules and computation are pure functions (input in, result out, no IO, clock or device). The Rust parser is the model (`State` handle passed explicitly, no globals). IO, threads and Android APIs stay in a thin shell so the logic runs in PC tests from files.
- **Every logic change gets PC tests** (`cargo test` in `rust/`, JUnit under `android/app/src/test`), positive AND negative cases (truncated / garbage / edge input is rejected or handled, never a crash or a silent wrong value). No device needed where avoidable.
- **No OOP:** no class hierarchies, no single-impl interfaces (a real impl + a test fake is fine). Logic = static methods / free functions taking the struct explicitly (`f(&mut s)` in Rust, static methods in Java). Subclass only where Android forces it (Activity, Service, BroadcastReceiver) and keep that subclass a thin shell.
- **Immutable by default:** Java fields `final`, Dart `final`/`const`; mutable only where it really changes.
- **State lives in control flow, not state variables:** a multi-step flow (connect, NTRIP handshake, retry, read) is ONE sequential function on its own worker thread that blocks on each step; the line it is on and its logs are the state. Callbacks only post to a latch/queue (`CountDownLatch` one-shot, `BlockingQueue` streams) and return. Every wait is bounded and cancellable (timeout + wake on stop: interrupt or poison message), so disconnect never hangs. Retries are loops. Never block the main/UI thread. Exception: incremental byte parsers.
- **Share memory by communicating:** queues/pipes between threads, not mutex-guarded shared buffers. Think twice before `synchronized` on a method: never hold a lock while calling out (listeners, another locked object); if a lock is really needed, state the lock order in a comment and add a liveness test (threads hammering it, `join` with a timeout).
- **Bulk data = streams** (`InputStream`/`OutputStream`, Rust `Read`/`Write`), not queues of per-message objects.
- **Android IPC:** prefer localhost HTTP or a unix socket over Intent broadcasts for anything big (binder kills receivers over ~0.5 MB); the small position broadcast for Tasker is fine.
- **Mechanism low, policy in callers:** the Rust parser emits generic values (versioned JSON is its contract); thresholds, accuracy policy and formatting live in Java/Dart where they can change without a native rebuild.
- **Every new async call from Dart** is awaited or explicitly `unawaited(...)`; after an `await`, check `mounted` before touching UI (`use_build_context_synchronously`).

### Long-running service rules (merged from the ClearEvo tools / BatRay rules, Dec 2026; new and changed code)
The app runs for days to months (car tablets, field GIS, 10 Hz receivers). Same spirit as `ykasidit/tools` CLAUDE.md "Lifecycle rule" and the BatRay 0.9.52-0.9.95 notes:
- **One loop, one writer per lifecycle.** A link (receiver, NTRIP) is one function with a loop on its own thread and the only writer of that link's state; start refuses a second loop, stop cancels it. A result that arrives after its attempt was stopped or replaced reports nothing (generation check after every blocking step, as `m_start_gen` / `m_fused_gen` do).
- **Supervised loops:** a lifecycle thread that throws is logged and restarted or its link closed; it never ends silently while the session goes on.
- **Deadlines are monotonic** (`SystemClock.elapsedRealtime()` / `System.nanoTime()`, Rust `Instant`); wall-clock time only for timestamps shown, logged or mocked.
- **Periodic work never overlaps:** one loop with a sleep, not timers or posts that can stack.
- **Log every state change, nothing per sentence or per fix.** A steady state writes no trace line except the watch loop's heartbeat (one `hb:` line per 15 min); a repeating failure is one line per change plus a count. `app_trace.txt` must hold days, not hours (10 Hz = 864,000 epochs a day).
- **The trace, the Log page ("Messages"), logcat lines and debug logs are ONE thing, and it never holds personal information (owner, Dec 2026).** Always on, shared by the person when something goes wrong: no position (coordinates, NMEA sentence bodies, `Location[...]`, a reference position), no credentials or account names, no full Bluetooth address (last two bytes only), no host on the person's network, no file paths the person chose. Only logs the person switched on themselves (rx log, location CSV) may hold positions and raw data. Enforced twice: `Log.scrub()` on every line (Java, so Dart's `dlog` too; `test_app_trace` j4) and the callers (`args_for_log`, `settingLogText`'s `secretSettings`, Rust diag events carry kinds and sentence ids only, digit runs masked). A new log line that could carry such a value is masked at the caller, not left to the scrubber.
- **What the trace covers (Dec 2026, BatRay's rules):** a start report once per process (`trace_shell.start`: version, device, Android, power, permissions, location settings; then how the previous run ended: `last_run.txt` session record + `ApplicationExitInfo` on API 30+, each exit once); uncaught Java exceptions (`Log.install_crash_handler`, Android's handler still runs); the service's watch loop (`app_trace.watch_step`, 1 s: receiver silent 5 s / data again, Rust parser diagnostics every 10 s, heartbeat 15 min, run record each minute); Rust `diag.rs` (counts per kind: junk bytes, checksum, refused, shape, blanked field, caught panic; one event per kind and sentence id per session; Java fetches it with `NativeParser.diag()` - Rust does no IO); Dart `app_log.dart` (Flutter and uncaught async errors with stacks, app lifecycle, pages opened, `ui state: A -> B`, settings changed). Tests: `rust/src/diag_tests.rs` R1-R3, `test_app_trace` J1-J4, `test/app_log_test.dart` D1-D5. The Log page says what it is for, has Mark problem and Report (GitHub issue with the log's start header and tail, or the file by email / any app); nothing is uploaded unless the person taps.
- **Trace review round L1 (Dec 2026, `rust/src/review_log1_tests.rs`, Java `test_review_log1`, `test/review_log1_test.dart`):** a repeating error is written in full once, then one short line at the 10th, 100th... time (`errorLogText`, Dart; Rust `diag_once` for panics, `sentence_id` names only known ids, others are "other"); bytes with nothing parsed for 60 s are one line (`junk_step`); a link's parser counts are written when it ends (`link: ended | parser: ...`); the run record counts auto-reconnect waiting as a session (`session_live()`) and `close()` writes it closed; `Log.scrub` masks IPv4 literals, resolver / connect host names and content:// / file:// URIs; NTRIP host and mountpoint are masked like the receiver's host (Java `args_for_log`, `request_for_log`, Dart `secretSettings`): a caster can be the person's own box; caster stream lists are logged as counts only; the trace file re-writes the process start header after a restart at its cap, and the Log page reads the file's head for it (`startHeader`), issue lines are cut at `issueLineMax` 300; the Log page's controls scroll in at most half its height and the Report sheet scrolls (640x360, text 1.3, keyboard open). Pages are logged by name (`LogPage`, `SettingsPage`).
- **Trace review round L2 (Dec 2026, `rust/src/review_log2_tests.rs`, Java `test_review_log2`, `test/review_log2_test.dart`):** a failure that can repeat (per read, per fix, per retry) goes through `Log.repeat(tag, key, text)` (`app_trace.repeat_line`: full text once, then "again (N times)" at 10, 100, 1000..., `Log.repeat_reset` when it stops) with `Log.short_stack(t, 6)`; an NTRIP retry that follows a failure runs quiet (`Log.set_quiet` on its thread, `m_ntrip_last_fail`) and writes only its outcome; NTRIP response lines and sourcetable rows are never logged (the status line and a count are), and errors do not name the mountpoint; `Log.scrub` masks IPv6 literals (`mask_ipv6`: "::" or a 3-4 digit hex group with a letter, never a time); RTCM dropped because the receiver takes no writes is logged (`offer_bounded`). Logged once per change: GGA without RMC, no valid fix / valid fix sent (`note_fix_state`, `fixes sent` in the heartbeat), UBX frames without NMEA for 60 s, Dart `send state: A -> B`. Rust counts valid "no sky" sentences as `rmc_void` / `gga_no_fix` / `gll_void` / `gsv_no_sats` (not as unparsed), refused Qstarz packets, and keys panics without their numbers. The issue link carries the last Mark problem with the 20 lines before it (`markContext`), and a link no app took is logged.
- **Trace review round L3 (Dec 2026, `review_log3` tests in all three languages):** what makes two failures "the same" has its numbers masked (Java `fail_key`: scrubbed, digits as #, then cut; Dart `errorLogText`); a new session (`gga_only_reset`) clears the repeat counts and the NTRIP failure (`Log.repeat_clear`); the quiet flag is inherited by threads a quiet retry starts and lifted where the stream ends (`on_target_tcp_disconnected`) or proves steady (`ntrip_steady`: up 60 s after a failure); a caster that accepts then drops within a minute is a failure (quiet, counted); `note_fix_state` tells no fix / valid fix not taken by any provider / sent (only "sent" counts in `fixes sent`), Qstarz too; "GGA sent to the caster" goes through `Log.repeat`; IPv6 in full 8-group form is masked; a receiver whose every sentence is refused gets the 60 s "none taken" line; Rust counts `nmea_no_checksum` and `qstarz_no_fix`. Dart: "stale" is written only after `staleLogSecs` 30 s (a 3-5 s fix interval flaps sending / stale); Delete the log keeps the start header (Java writes it back, the page keeps it); a failed share is logged and shown for 10 s.
- **Trace review round L4 (Dec 2026, `review_log4` tests):** the quiet flag is a shared switch (`Log.set_quiet` returns an `AtomicBoolean` the threads a quiet retry starts inherit; `lift_ntrip_quiet()` un-quiets the connect, watcher and reader threads together once the stream is steady), so a stream that came up on a retry still says why it ended; `Log.repeat` writes on a quiet thread too (it is counted, so its full text is never lost); two NTRIP failures taking turns keep their counts (no reset on a change of key); each NTRIP try carries `m_ntrip_gen`, bumped by `close()`: the person's Disconnect during a try is not an NTRIP failure (no line, no toast, no `m_ntrip_last_fail`); a fix that comes and goes (a state that held under 30 s, not the session's first) is counted, not written, in Java `note_fix_state` and Dart `_logSend` (a change to or from "waiting" is always written).
- **Trace review round L5 (Dec 2026, `review_log5` tests):** after counted flips, the state a fix settles in is written once it holds 30 s (Java `m_fix_flapping`, Dart `_sendFlaps`); a stream that proves steady resets the counts of EVERY failure of that outage (`ntrip_fail` / `ntrip_fail_keys_take`), so a later outage is named again; the NTRIP manager writes no exception for a try `close()` stopped and opens no stream after it (`closed` checked before the reader starts); the crash handler writes on a quiet thread too (`Log._write`); `m_ntrip_gen` is bumped atomically (field updater: tests build the service without its constructor, so new object fields must not rely on initializers).
- **Trace review round L6 (Dec 2026, `review_log6` tests):** the auto-reconnect loop writes nothing per pass while connected; a reconnect try after a failed one runs quiet (`m_link_last_fail`, `m_link_quiet` shared with its connect thread, counts kept across tries: `gga_only_reset` clears them only when not retrying) and its failure is `Log.repeat`ed; the link coming up writes "connected after failing with" and lifts the switch; the person's start clears it; the NTRIP port is trimmed (the settings check trims) and a start that fails before any try goes through `ntrip_fail`; the watch loop learns the receiver's rhythm (`rhythm_step`: gaps up to 30 s) and calls a stall only after max(5 s, 2 x rhythm + 1 s), so a 10 s fix interval is not a stall per fix. Java tests share one JVM: a reader thread another test left behind can write into the next test's trace - premises read only the lines they own.
- **Trace review round L7 (Dec 2026, `review_log7` tests):** a receiver link that drops within a minute of coming up (`LINK_STEADY_NS`, `m_link_came_ns`) is a failure (`LINK_DROP_KEY`: quiet retries, counted), and a link that comes up after failures is counted ("connected after failing with") until it holds a minute: only then `link_steady()` (watch loop, 1 s) writes "up for a minute after failing with", lifts the switch and clears the failure. The stall watch: data on 3 ticks in a row = a fast receiver (no slow rhythm kept, so its stops are stalls); stops under `STALL_EPISODE_NS` 60 s apart are an episode: the first two written in full, then a count at 10, 100... Known, not fixed: a BLE try's GATT callbacks run on a binder thread and are not quiet (2-5 lines per failed BLE try).
- **Trace review round L8 (Dec 2026, `review_log8` tests):** once-per-change lines (fix state, GGA-only) go through `Log.always` (written on a quiet thread too) and a retry of a failed link keeps the fix state, NTRIP failure and counts it already told (`gga_only_reset` resets them only when `m_link_last_fail` is null); the connect thread's catch zeroes `m_link_up_ns` (a try that reported connected and then failed is not a link that held a minute); `connect_ntrip` restores its caller's switch, and an NTRIP try started from a quiet link shares the link's switch; the stall watch writes a counted stop that lasts `STALL_EPISODE_NS` ("after N shorter stops") and the end of a counted episode with its count ("steady again ... after N stops").
- **Trace review round L9 (Dec 2026, `review_log9` tests):** a retry keeps the told fix state only if the last link came up under `FIX_KEEP_NS` 10 min ago (`m_link_came_ns`), and the kept state's clock restarts at the retry (link-down time is not time a state held); "steady again" is judged by the last byte (`last_rx_ns - stall_end_ns`), like the episode test, so it is never written inside a stop; a stop whose start was written has its end written, also inside an episode.
- **Trace review round L10 (Dec 2026, `review_log10` tests):** failure keys mask hex before digits (Java `fail_key`, Dart `errorLogText`: `0x...` native pointers, `#xxxxx` render-object hashes differ per occurrence); the Play services mock "retrying" line goes through `Log.repeat`; a Tasker / broadcast `config` that does not parse is logged as `Log.config_error_text(e)` (class only): the parse message quotes the whole input, NTRIP password included.
- **Trace review round L11 (Dec 2026, `review_log11` tests):** a caster typed as a URL (`http://host`, `ntrip://host:2101/`), with `user@` or a leading blank is masked whole in resolver / connect lines (`Log.P_RESOLVE` takes everything up to a blank or quote after an optional blank); the old pattern stopped at `/` or `:` and left the host after the scheme.
- **Trace review round L12 (Dec 2026, `review_log12` tests):** the parser's once-per-link events ("parser: first <kind> on <id>") are written once per outage, not once per pass: a reconnect resets the parser and it tells them again, so `app_trace.watch.told` (cap 256) skips repeats until `app_trace.told_reset()` (a new session in `gga_only_reset`, or `link_steady`). The counts in "link: ended | parser: ..." keep the numbers.
- **Trace review round L13 (Dec 2026, `review_log13` tests):** a connect that fails before its thread starts (no Nearby devices permission at a boot / Tasker start, a bad saved address) is a link failure like the thread's: `m_link_last_fail` + `Log.repeat`, toast only for a new failure, and `get_bd_map`'s failure is counted too; `Autostart` and `StartConnectionReceiver` open the trace first (`trace_shell.start`, once per process), so a boot that decided not to start is in it; the Log page's issue takes the LAST start header before its tail (`lastHeaderBefore`, own file handle, backwards in 1 MB chunks up to 32 MB, after the first read), not the file's first one (the file holds every process since its last cut).
- **Trace review round L14 (Dec 2026, `review_log14` tests):** asking whether a BLE link is up writes nothing (`rfcomm_conn_mgr.is_bt_connected`: the app asks every 2 s, a 15 s GATT try wrote a line per question); the Log page keeps the newest start header it has read (`_pollAppend`, before the 10000-line trim, the 8 lines before the new ones for a header split across polls), so an issue still has the running process's header after it is trimmed; `lastHeaderBefore` runs only when the first read held none.
- **Trace review round L15 (Dec 2026, `review_log15` tests):** the heartbeat's NTRIP field is the session's switch and the stream's state ("ntrip off" when corrections are off or none was started, else "ntrip on (up|down), N reads"), not a manager left from an earlier session; every method-channel question the app asks every 2 s writes nothing (checked).
- **Unknown is not a number:** a value the receiver did not send (altitude, speed, bearing, accuracy) is left unset on the Location, never NaN or 0.
- **Bounded everything, with the number stated:** queues, files, buffers, retries per hour.
- **Long run before every release and between review rounds:** `tool/longrun.sh` (a month at 10 Hz on a simulated clock from now: sine-wave truth -> NMEA bytes with link damage -> Rust parser over JNI -> `fix_from_params` -> `csv_line` -> location CSV; every row checked against the truth, every clean epoch must have its row; Java heap, native memory and CPU per epoch must stay flat). `DAYS=1 HZ=1 tool/longrun.sh` for a short one. A new input kind (UBX, PUBX, BLE, NTRIP) joins the harness with the change that adds it. Never rebuild `rust/target/release` while a long run is using it.
- **Review method:** every finding is a test that fails first; read why it fails, not only that it fails. Wiring between a callback and the logic is tested through the real handler (`on_read_object`) where the JVM allows, not only a copy of it.
- **No new `#![allow(warnings)]`;** new Rust code is clippy-clean.
- **A check that refuses valid input names the sources it was verified against**; a refusal that can repeat must re-admit (taken on the second agreeing sentence), never block for good.

### Dart / Flutter (Dec 2026 Dart review; new and changed code)
- Nothing is logged per event: the engine-event handler writes no dlog line in a steady state; a repeating failure is one line per change plus a count.
- No `as` cast on event data: a key the service may omit (a void RMC has lat/lon but no `mock_*`) is tested with `is`; unknown stays unknown on screen.
- A widget never reads `notifier.value` in build: it listens (`ValueListenableBuilder` / `reactiveText`), so the screen cannot keep an old value.
- A status that depends on age is re-evaluated by the clock (the 2 s `checkConnectState` tick ages "Location sent" from `mock_location_system_ts`, never `set_ts`, which carries the user's offset) and reset when the link leaves Connected.
- Periodic work is single-flight: `checkConnectState` returns at once while one runs; the log viewer re-arms a one-shot Timer after each poll. Never `Timer.periodic` around an async body.
- No timer that only calls setState: rebuild the smallest widget from what changed (the Copy button listens to the TerminalController).
- Every list or buffer has a stated cap (log viewer `_allLines` 10000, trimmed once per poll); a field only appended to is a leak.
- Parsing outside data (NTRIP sourcetable rows) checks the field count it reads; a short row is skipped, never thrown.
- Tests install channel fakes inside the test body (`test/support/fake_platform.dart`) and send events through the real channel handler. `flutter test` runs `test/longrun_test.dart` (10 simulated minutes at 10 Hz through the real App: every shown value against the sine truth, sizes, timers, rebuilds) before every release; `flutter test test/longrun_test.dart --dart-define=LONGRUN_DAYS=5` (~10 min; fails on HEAP if the Dart heap grows over 8 MB in the second half, after the log viewer is filled to its cap on day 1) between review rounds and before a release; a 30-day run passed 24 days clean (Dec 2026) before the Flutter test tool dropped the process. Read its output with `grep LONGRUN` (flutter_map tile requests print HTTP 400 noise).

### UI (Dec 2026 UX round; new and changed code)
- Navigation (owner, Dec 2026, "industrial instrument" round): no bottom tabs, no popup menu. One scrolling main screen; while connected it has sections (Status, At a glance, Position, Signal levels, Sky view, Map preview, Corrections, Receiver details, Sent to Android) keyed by `sectionKeys`; the drawer (`home.dart`, a permanent 280 px side menu at width >= 900) jumps to them with `Scrollable.ensureVisible` and pushes the tools (Full-screen map, Log, Settings) as pages. Before connecting the screen is one card with one main button ("Connect to NAME", or "Choose receiver and connect") plus the Setup checklist (`CheckRow`s from `_checkConnectStateOnce`); each open row has its own action button into the system page. Disconnect is the AppBar icon while connecting/connected and a button on the status block. Pushed pages start empty: the Log page reads the trace file's last `logTailBytes` (1 MB) at open.
- Instrument readouts (`instrument.dart`, `gnss_view.dart` pure): `Readout` label / value / unit column, `BigReadout` for the glance grid; values use `InstrumentText.value` (tabular figures) and fixed decimals (lat/lon 7 decimals as absolute value + N/S/E/W unit, `fixed()`), so nothing jitters at 10 Hz. Unknown = "-". Course is shown only above `headingMinSpeedMs` 1.5 m/s, the same rule as the bearing sent to Android (`mock_bearing_for` in the service; no compass azimuth). Signal levels = C/N0 bars per satellite (filled = used in the fix), sky plot from the parser's `sats` (once per GSV cycle), positions by system from `pos_by_sys` (only what the receiver itself sends: a GN-only receiver has none; apps always get the combined fix).
- Fonts (owner): Settings > Look > Font, three by their official names: B612 (default; Airbus' cockpit font), IBM Plex Sans, Roboto (`app_font` pref, `fontId` notifier, `fontFamilyFor/valueFamilyFor`). Values use the same family with tabular figures: all three have equal-width digits and narrow "." / ":" (a mono cut put a full cell after each, "0. 0113098"; a test measures it). Files in `assets/fonts/` are unmodified SIL OFL 1.1 releases (IBM Plex reserves the name "Plex": never subset or modify them); the OFL texts are registered with `LicenseRegistry` and listed in SOURCES.txt.
- No emoji anywhere in `lib/` (owner: "doesn't look professional"); `instrument_ui_test.dart` scans the sources. Status words are plain: "OK - location sent 0.4 s ago", "NOT SENT - ...".
- Map (`map_screen.dart`): OSM tiles with the attribution layer, scale bar, zoom +/-, follow (my_location / location_searching), north-up button only while rotated, layers sheet (accuracy circle in metres, positions by system), puck with a heading cone only while moving. Long press = test offset (confirm dialog, hint text on the map). The connected screen has a non-interactive preview that opens the full map.
- Status, not toasts: connection steps are log lines; why a session ended is `end_reason()` in the service, shown by `LastEndBanner` until the next connect. Toasts only for a result the person just asked for.
- No Bluetooth address on screen or in notifications (`label_for()`: the name, else "your receiver"; the picker shows `...xx:xx` only to tell two of one model apart).
- The mock-location guide (`mock_guide.dart`) takes its paths from `oem_guides.dart` (research 2026-12-06, `/home/user/ux_review/oem_steps.json` at the time; sources per family). A path the maker's own pages did not confirm has `fromMaker: false` and the screen says so. Never name a section for "Select mock location app" as fact: AOSP puts it under Debugging on Android 10-11 and Location on 12+ (`mockWhere(sdk)`; on 12+ it adds that Google's developer page still shows Debugging); skins were not checked. "Open Developer options" is enabled only when `dev_options_enabled` is true (Android 15+ closes the page with a toast while hidden). No drawn walkthrough (owner, Dec 2026: "they aren't real"): the steps link to the maker's own guide and reputable videos, and can show licensed real screenshots (`GuideShot`; none ships yet: no freely licensed Samsung/Pixel Build number capture was found). Link titles are the page's or video's own title (`review_ux2_test.dart` checks them against the research); a link that cannot be opened shows a SnackBar with the address. iQOO is its own family (detected by BRAND before vivo; MANUFACTURER is "vivo"): Settings > About phone > Version info > Software version is from the owner's iQOO screenshots (Android 16, I2405); vivo follows vivo's 2024 manual (Software information > Build number, then Settings > System). Focus (owner): the five brands with the most users, not the owner's phone.
- Look (owner, Dec 2026): default "navy" = the BatRay / DICOM viewer palette (`app_theme.dart`, from clearevo_online_tools batray index.html); "light" = the earlier teal theme, an option in Settings > Look (`app_theme` pref, `themeId` notifier). State colours come from the `StatusColors` extension, never Colors.green/orange; `theme_test.dart` checks 4.5:1 contrast in both looks.
- A test offset is applied only after a confirmation dialog, and `OffsetBanner` with "Remove offset" stays while any offset is non-zero.
- Corrections: `use_ntrip` is the switch the person sees; the service still reads `disable_ntrip` (kept in step; `migrateNtripSwitch` once). Caster fields show only when it is on; "Test" reports the stream count or the reason.
- UX review round 1 (Dec 2026, `test/review_ux1_test.dart`, Java `test_ux_texts`, `test_perm_blocked`): the checklist's row actions read only the `CheckRow` (its `blocked` field), never another notifier; "Choose receiver and connect" re-checks with `checkConnectStateFresh()` (waits for the 2 s check in flight); the person's own Cancel/Disconnect stores no end reason (`end_reason(by_user, ...)`, `closing` read in the catch) and a new link clears the old one (`on_rfcomm_connected` + Dart on Connected); between auto-reconnect tries the app is Connecting ("Link lost. Trying again every 15 seconds.", `is_auto_reconnecting`) so Disconnect stays on screen, and the notification keeps its Disconnect action while a session lives; "Connected to X" is `sessionReceiverName` (fixed at connect); the guide works at 640x360; a GGA-only receiver gets `SendState.noRmc`; permission "blocked" is decided in `onRequestPermissionsResult` (`Util.perm_blocked`: rationale true -> false, or answered in < 300 ms without a dialog), not by the poll. Sony and Amazon guides: Sony `fromMaker: false`; Amazon notes that no Amazon page names the mock row.
- UX review round 3 (Dec 2026, `test/review_ux3_test.dart`, Java `test_review_ux3`): a link lost while connecting keeps its end reason (`m_link_lost`, set in `on_rfcomm_disconnected` before `close()`; only the person's own stop is `by_user`); the longitude test offset is true metres (`offset_lon_deg`: divided by cos(lat), the map does the same); Signal levels and Sky view grey out with "Last known" after `satsStaleSecs` 10 s without a satellite list (`satsTick` in the 2 s check); map controls: banner + hint at the top, layers top-right, north-up bottom-left; Connect over USB finds the device again (`findUsbDevice`: name, else vendor/product, else the only one) and asks Android's permission there (lost on every replug); the source tabs show a small BETA tag on USB and Network; texts that are not about Bluetooth say "receiver"; the glance tile says "Satellites used" and the fix in NMEA/u-blox words (`fixQualityText`: number or the parser's FixType name -> No fix / Autonomous / DGNSS / PPS / RTK fixed / RTK float / Dead reckoning / Manual / Simulation); Receiver details keep the raw values.
- UX review round 4 (Dec 2026, `test/review_ux4_test.dart`, Java `test_review_ux4`): "Automatic" speed unit reads the phone's region (`deviceCountry()`, platformDispatcher; the MaterialApp has no supportedLocales, so its locale is always en_US); per-system positions get the marker's test offset (`shiftPosBySys`) and are cleared when the parser stops sending them; "Last known" only over a position that exists; the map greys an old puck (no cone, no accuracy circle) and says "Last known position" (`positionIsLive()`: stale / no fix / not sent / no RMC); per-system names sit on a fixed side of their square (`_labelSide`); Settings names a USB / network receiver (`receiverChosen`); the connecting advice is per source (`connectingAdvice`); a GGA-only receiver reaches the screen (service `gga_only_due`: at most one counts-only event a second while no RMC for 3 s, `gga_only` events are not broadcast or mocked) and `mockStatusReset` always puts the send state back to waiting. `connect()` resets paramMap VALUES, never clears the map: a page living across sessions keeps its notifiers (builders hold the notifiers they listen to). The long run counts elements without any FlutterMap (the preview's tile grid follows the position).
- UX review round 5 (Dec 2026, `test/review_ux5_test.dart`, Java `test_review_ux5`): `on_rfcomm_disconnected` during our own `close()` is ignored, so the person's Disconnect is never "Lost the connection"; the "no RMC" verdict needs 3 s without RMC from the session start (`gga_only_due(last_rmc, session, last_sent, now)`) and ages back to waiting after `noRmcStaleMs` 10 s without a GGA-only event; `mockStatusReset()` puts every paramMap value back to "none" (also for sessions the service starts: auto-reconnect, Tasker, boot); `findUsbDevice` trusts saved vendor/product ids first (the bus name only picks between two of one model: Android reuses freed bus names) and takes the only device only when nothing was named; the map hint says "Waiting for the receiver's position" while there is no marker.
- UX review round 6 (Dec 2026, `test/review_ux6_test.dart`, Java `test_review_ux6`): the rfcomm watcher must NOT check `closed` before `on_rfcomm_disconnected()` - it runs in a try-with-resources on the manager, so `closed` is already true in its catch and a real loss would never reach the service (mock providers left registered, NTRIP and logs left open); the service's `if (closing) return` is the one guard. The "no RMC" wait restarts at link-up (`on_rfcomm_connected`). The Dart handler writes ALL_GGA_count / ALL_RMC_count only when the event carries such counts. Java tests that define a class from bytecode cache it (`test_review_ux5.handler_class`): defining it twice in one JVM throws.
- UX review round 7 (Dec 2026, Java `test_review_ux7`, link lifecycle through the real service / connect thread / rfcomm_conn_mgr with bytecode fakes): a BLE connect whose GATT never answers throws (`connect_ble`, 15 s), so it ends as "could not connect", never "lost the connection"; a closed manager is never connected (`is_bt_connected` checks `closed` first: Android may still list the device GATT-connected); a start while a session is connecting or connected (`link_busy()`: Tasker CONNECT, a second tap) re-asserts foreground with the notification as last shown (`m_notif_title/text`, kept by `updateNotification`) and changes nothing else, log files included. 
- Review round 8 (Dec 2026, Java `test_review_ux8`): `connect_ble` also throws when the latch opened without a usable link (GATT refused, no UART service: `m_ble_ready` false), and `ble_link_ready` on a closed manager does nothing; the busy check is the FIRST thing in `onStartCommand` (auto-reconnect on or off, before any arg is read), so a second start changes nothing; `stop_auto_reconnect_thread` forgets the thread and a connect it already posted runs only while that thread is still the current one (the person's Disconnect wins).
- Review round 9 (Dec 2026, Java `test_review_ux9`; round 8 had no regression): each connect thread carries its link generation (`m_link_gen`, bumped where `closing` / `m_link_lost` are reset - a non-busy `onStartCommand` and `connect()` - and in `start_connecting_thread`; round 10: bumped only at the thread, a start in progress had already reset the flags the old thread read); a thread that ends after a newer link started (a TCP name lookup `close()` cannot stop) reports nothing: no end reason, no notification, no wake-lock release on the new link. A lost link does not bump it, so it still reports. MainActivity's DISCONNECT (notification action, Tasker) reaches the service through `Util.state_source(mBound, m_service, curInstance)`: with the app in the background the activity is not bound yet when the intent arrives. Unverified on a phone: the Android 10+ order onStart -> onNewIntent before onServiceConnected. Tests that read the shared `test_review_ux5.posted` list wait for the runnable they need, not for "not empty" (a stop posts its own log runnable first).
- Screenshots for review: `flutter test test/screens/screens_test.dart --dart-define=SCREENS_OUT=/abs/dir` (real screens over the fake Java side; Roboto and Material Icons from the SDK cache). Fonts: one FontLoader per file, each `load` in its own `runAsync`, bytes as `Future.value(...)` (several fonts in one load never finished). Detail rows are folded in ExpansionTiles: tests call `expandAll(tester)` (test/support) before reading them.

### Release discipline
- Before every release: `cargo test` (rust/), Java unit tests (`./gradlew :app:testBtgnssDebugUnitTest` in `android/`; AGP 9 has no release unit-test task; the NTRIP test needs internet or `~/test_ntrip_conn_mgr.properties`), `python3 -m unittest test_next_version` in `tool/`, `flutter test`, `flutter analyze --fatal-warnings`, then the release build via `./build.sh`. A release build nobody has run on a phone is not released.
- Signing: `../key.properties` only; never print, commit or move keys or passwords.
- Never build or publish `batray`. No staged rollouts or beta tracks unless the owner asks.
- Store text and README change in the same release as the code they describe.

### Guarantees from the Dec 2026 review (8 rounds; each has a test in `rust/src/review_tests.rs`, `robustness_tests.rs`, `android/app/src/test/java/**/test_review_round*.java`, `test/*_test.dart`)
- Rust never panics across JNI: `feed_guarded()` catches, resets the parser and returns `[]`; nmea 0.7 `satellites()` panics past 58 satellites, so it is only called in a `catch_unwind`. No `println!` in parse code (a test refuses it).
- `start_foreground` calls `startForeground` once per service; later calls only update the notification. A refusal (Android 14+ location FGS from the background: SecurityException / ForegroundServiceStartNotAllowedException, 95.6% of 2.1.5's Play crashes) posts a plain 'open Bluetooth GNSS to connect' notification and stops instead of crashing; `updateNotification` never throws; `restart_policy`: START_NOT_STICKY on Android 14+ (a background restart cannot legally go foreground), START_REDELIVER_INTENT below.
- Each `onStartCommand` re-asserts foreground (the flag can be stale: Android 9-13 silently ignores `startForeground` for a battery-restricted app) and goes foreground BEFORE opening the receiver link. A refused re-assert on a session that was already foreground keeps it (no refusal flag, it still connects/reconnects). A refusal of a new session: `m_fgs_refused` (cleared at the next start), refusal notification, stop auto-reconnect, close, `stopSelf(startId)` (a no-op if a newer start arrived) and only if `refusal_should_stop` (same start generation). AOSP 8.1-16 clears `fgRequired` before every refusal throw, so stopping after a refusal cannot raise 'did not then call startForeground'. Rounds A-F after the Play crash fixes; tests test_review_round{A..E}.java, test_fgs_crashes.java.
- Every `onStartCommand` path calls `startForeground` (the app was started with `startForegroundService`); the notification's activity class and icon are set first.
- The permission gate blocks Connect only for what the service needs (`Util.required_missing`): nearby devices and COARSE or FINE. Notifications, precise location and storage are asked once per run and never block. COARSE is declared for every API level (Android 12+ shows no dialog for FINE alone).
- Nothing secret goes to `app_trace.txt` (users share it): NTRIP requests are logged with the auth masked; connect args only via `args_for_log()`.
- Intents from other apps (Tasker CONNECT is exported): the saved NTRIP credentials stay with the saved caster (`apply_connect_overrides` compares the host that won); the service is not exported.
- BLE: `connect()` is released only after the watcher runs (`ble_link_ready`); a link loss is reported to the service once (`ble_link_lost`). Dual-mode receivers use RFCOMM.
- Mock: a void RMC is not mocked; the UI says "sent" only when an Android test provider took the location; activation waits for the mock-location AppOp and retries every 5 s; lost providers re-register; Play services mock mode retries every 30 s; accuracy never 0, no NaN speed.
- Partial wake lock `bluetooth_gnss:receiver_link` only while the receiver link is up (`link_wake()`: acquired in on_rfcomm_connected, released on link loss / close / onDestroy, 12 h safety timeout). Flutter's wakelock_plus only keeps the screen on while the app is visible. Play vitals counts manual partial wake locks over 2 h in 24 h as excessive (location-API callbacks are exempt, this lock is not): watch the Play Console wake lock dashboard after release; if flagged, make it a setting.
- Link splices that keep the 8-bit NMEA checksum (dropped bytes XORing to 0): RMC/GGA/GSA/VTG need strict field formats; RMC/GGA time/lat/lon decimals are shape-locked (a changed shape is refused once, taken on the second). Free-width altitude/speed/course (course above 5 kn) must be near the last accepted value, the trend of the last two seen, or the last seen (base + rate x seconds since that sentence's previous one: 2 m + 20 m/s, 1 kn + 20 kn/s, 2 deg + 45 deg/s; a gap over 5 s starts again) and keep their integer digit count within one, else that FIELD is blanked for the epoch - the fix is never withheld for it; a steady fast turn or climb costs one unknown value. Residual risk, stated: a splice inside the decimals moves a free-width number by < 1 unit; a course splice can land within 2 + 45 x interval deg of the expected course (6.5 deg at 10 Hz, 47 at 1 Hz), and below 5 kn the course is unchecked; HDOP, geoid, satellite count and GSA/VTG get the format check only; the value checks are off for the first sentence, after a gap over 5 s, and when the time field is missing or repeats (a splice there is taken as is) (`rust/src/longrun_tests.rs`, `review_jr2_tests.rs`, `review_jr3_tests.rs`).
- Bounded: RTCM queue (256, newest kept), trace file (cap, restarted in place), rx/csv logging stops under 200 MB free.
- Known open (decided, not bugs): a UBX header whose length bytes were damaged to <= 8192 holds back the NMEA behind it until that many bytes arrive (seconds), then delivers it late, nothing lost; boot autostart of the location FGS on Android 14+ without background location; no mock without RMC; nmea 0.7 drops the GQ talker; the hidden Map tab still follows fixes.

