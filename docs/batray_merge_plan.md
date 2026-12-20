# batray_merge: plan

Owner decisions of 2026-12-19, merged from Claude's and a Fable research review. Work is on `master` since 2026-12-19
(the `batray_merge` branch, from master 8fc6d54, is merged). Each phase: work, then a Fable review that adds failing
tests, then fixes, then the next phase. Status: clearevo_online_tools `CLAUDE.md`, section 2 "The batray_merge plan".

## Target

- **One Rust engine in the BatRay folder** (`clearevo_online_tools`, `rust/` next to the existing `rust/jkbms` on its
  origin/master): every parser (GNSS: NMEA, UBX, RTCM, Qstarz; JK BMS; later aquaculture sensors: temperature,
  salinity, light), the view state, the share crypto and room protocol. One crate with features (`gnss`, `jkbms`,
  `share`, ...), no JNI or wasm-bindgen inside it; thin glue: wasm beside it, JNI in this repo's `rust/` (JNI symbol
  names belong to the app). Dependency: git with a pinned `rev`, plus an uncommitted local `[patch]` for side by side
  work (repos next to each other).
- **Android: a pure Java shell, no Flutter, no Kotlin.** Java only for what is Android: the foreground service and its
  Bluetooth / USB / TCP I/O, permissions, mock location, notifications, tile / widget, the WebView host, native toolbar,
  navigation and menus. House Java rules (CLAUDE.md "Code"): `final` everywhere it can be, immutable collections
  (`List.of`, `Collections.unmodifiable*`), static functions over objects, functional core / imperative shell.
- **Every panel and the settings are web** (HTML/JS, one bundle shipped in the APK through `WebViewAssetLoader`, never
  loaded from a server). The same bundle is the web viewer on clearevo.com. Settings pages are web too; Java only
  stores the values (same stored keys, see Phase 1 tests).
- **Data flow:** Java reader threads -> bytes -> Rust (JNI) -> one versioned view-state JSON, coalesced to display rate
  -> (a) the WebView when the activity is visible (`addWebMessageListener`, fallback `addJavascriptInterface`; no
  localhost server) and (b) the Rust share sender (sealed, to the relay). The viewer decrypts and calls the same
  `render(viewState)`. View state carries values and string keys, not finished text (one shared string table, EN + JA).
- **Map:** MapLibre GL JS 5.x, pinned (v6 needs WebGL2). Sources: OpenStreetMap, OpenFreeMap (vector), OpenTopoMap,
  NASA GIBS HLS by day, USGS, own tile address with key presets, offline files. WebGL context loss is handled by
  rebuilding the map. Fallback if WebGL fails on a device: Leaflet raster in the same bundle.
- **Offline maps (owner):** nothing big in the APK. The map view has "Download for offline": a region (the visible area
  or a chosen box, zoom range) extracted by HTTP range requests from a published PMTiles file and saved as a local
  `.pmtiles` (Rust: header + directories + tiles, as `pmtiles extract`). Sources to offer: Protomaps daily planet
  builds (`https://build.protomaps.com/YYYYMMDD.pmtiles`, list at `build-metadata.protomaps.dev/builds.json`; 140 GB,
  `accept-ranges: bytes`, checked 2026-12-19; their terms of use still to check), and our own copies on Cloudflare R2.
  Local files are served to MapLibre through the shell's request interceptor (HTTP 206 ranges); MBTiles read with
  Android's SQLite. The web viewer uses the online sources.
- **Sharing (like BatRay's viewer):** everything the phone shows, location included, end-to-end encrypted (AES-GCM key
  only in the link's `#` fragment), same relay and retention as BatRay, byte-compatible with BatRay's format (cross
  tests against `live-logic.js`). Strong warning and consent before the first share. A viewer tab can add more phones
  ("Add another device": paste another phone's full share link): all on one map, a tab per phone to view each live
  (like BatRay's multi-BMS tabs). Messages both ways between the viewer and each shared phone.
- **NTRIP:** the client engine stays as it is (reliable after long debugging against live casters). The input stream
  -> queue reader plumbing is replaced by plain streams / pipes (one InputStream, one OutputStream), or removed where
  not needed. Phase 1 tests pin its behaviour first.
- **Sponsors:** no donation link inside the Play app (Payments policy; AnkiDroid was told to remove one). On
  clearevo.com and GitHub (`.github/FUNDING.yml`).

- **Shell choice (owner, 2026-12-19): our own Java shell on Android, not Tauri.** Tauri 2 does not cover what this
  app is mostly made of (foreground service, Bluetooth Classic, mock location, Tasker intents, tile / widget), its
  Android side is Kotlin and its runtime owns the lifecycle. Kept open on purpose: the engine crate carries no JNI or
  Tauri types and the web bundle is plain HTML/JS, so a later desktop app (e.g. a USB receiver on a laptop) can be a
  Tauri shell over the same engine and panels.

## Phases

0. **Safety net (this branch's first commit):** characterization tests on the current code so later phases cannot
   change behaviour unseen: parser output, the service's event contract, method channel calls, Tasker intents, stored
   settings, NTRIP. Fable review of their completeness; gaps added. Handoff file.
1. **Pilot (throwaway APK):** Java activity + one WebView: a sky / signal panel at 10 Hz from a DEMO replay, and a
   MapLibre 5.x map. Measure against the current Flutter build: WebView version, WebGL 1/2, cold start, memory, map
   pan, a 24 h soak with background / foreground cycles (blank views, context loss), TalkBack. No Fire tablet at hand:
   decide on the vivo plus theory; check Fire models are arm64 (the APK is arm64-only).
2. **Engine move:** this repo's `rust/src` joins `rust/jkbms` in one engine crate in the BatRay folder (start from the
   `wasm` branch gating, `/data/hobby/bt_gnss_wasm`). This repo depends on it by git rev. Phase 0 parser goldens must
   pass unchanged.
3. **View state in Rust:** the pure Dart `*_logic.dart` behaviour moves into Rust view-state builders; Dart pure tests
   ported as vectors.
4. **Java shell + web panels** (started 2026-12-19: `web_activity` + `panels/` over the Rust view state, status / glance / position / sky / bars / map, Connect / Disconnect; settings and the other pages next): a second activity on the same service, panel by panel, settings included; beta track
   on Play. Flutter stays the release until parity.
5. **NTRIP plumbing:** streams / pipes instead of the queue reader; Phase 0 NTRIP tests pass unchanged.
6. **Sharing:** Rust share module, consent, viewer on clearevo.com with multi-device and messages. Built 2026-12-20 (branch wp-share, not yet reviewed): engine `share` (clearevo_online_tools
   `rust/engine/src/share.rs`: BatRay's format, cross-tested both ways with live-logic.js), JNI `NativeParser.share_*`,
   Java `share_sender` (one loop: room reused while the relay knows it, our own RFC 6455 client over TLS, the view state
   sealed as slot `data0` at most once a second, `hello` every 10 s, ping 10 s / dead 30 s, 4 s doubling to 60 s;
   ended by Stop, the person's Disconnect and the service's end, with a null view so no last position stays),
   `share_store` (consent only from the warning's tick, not a setting), the web screen's Share page (menu 35), the
   viewer `https://www.clearevo.com/btgnss/?view=<room>#k=<key>` (several phones, one map, a tab each). Messages
   both ways need a relay change (TODO.md "Sharing").
7. **Offline map download** (PMTiles region extract) and the map sources. Started 2026-12-20: engine `pmtiles` (extract step by step, reader, review round 2 bounds), Java `offline_map` / `offline_tiles`, the web screen's "Offline maps" section from an address the person types; MBTiles and the source list (Protomaps, R2) still to do.
8. **Delete Flutter**, flutter_rust_bridge, all Dart; Dart widget tests replaced by JS logic tests (`node --test`) and
   headless-Chrome checks in BatRay's style. Done 2026-12-20 (branch wp-p8, not yet reviewed, not run on a phone):
   `lib/`, the Dart tests, `pubspec.*`, `rust_builder/`, `rust/src/api` + `frb_generated.rs`, the platform folders
   (ios, linux, macos, web) and the batray flavor are gone. `MainActivity` (still the launcher and the Tasker / tile /
   widget / notification target) is the WebView host (`web_activity` merged into it; Back goes to the page first);
   gradle builds the Rust .so with the NDK (`buildRust`, `tool/build_rust_android.sh`); the version is `VERSION`;
   Error Prone + NullAway run on the app with a legacy list (`android/app/errorprone_legacy.txt`). The tables JS
   tests had read from Dart files are frozen in `panels/test/support/frozen_dart.json`; `panels/strings-ja.js`,
   `settings-tables.js` and `oem-guides-logic.js` are the sources now.

## Open

- Protomaps builds terms of use for app downloads; R2 copies and their cost.
- The relay's retention: read in its code 2026-12-20 (no expiry for a room's kept messages); the owner's question is in TODO.md.
- Upgrade from 2.1.5 (Play): stored settings live in Flutter's SharedPreferences file; the Java shell must read them
  (pinned by Phase 0 tests). The web screen reads and writes that same file (`flutter_prefs.java`) since phase 4, so
  phase 8 keeps every stored setting; unverified on a phone upgraded from a Flutter build.
