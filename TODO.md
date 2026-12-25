# TODO

Open questions, decisions, checks and known gaps for the release after 2026.12.110 (test build of 2026-12-11).
Collected by Claude from CLAUDE.md (review rounds R1-R36, WP1-WP20) and `ux_parity/remaining_gaps.md`. Tick or
delete an item when it is done; add new ones here, not only in CLAUDE.md.

## Decisions of 2026-12-24 (owner)

- StingRay (the battery app, a second flavor of this app with its own service) is started again; it comes after the
  release with docs/live_data_spec.md. The rule "never build the batray flavor" stays for the old Flutter flavor's name;
  StingRay gets its own.
- People watching a share see the live data; a clear consent before every share, written to the log.
- Raw input is kept for the last 24 hours in the app's private folder. (Changed 2026-12-25: off by default, see below.)
- Open: is StingRay GPL v2 as this app is (suggested: yes, the same code)?

## Next release: raw data belongs to a recording (owner, 2026-12-25)

The rule (owner): raw data never gets changed; positions and every other format are made from it, again when a new
version decodes better. 2026.12.250 (in Play's review) keeps the 24-hour recorder on, and the policy says so: change the
app, the policy (EN, TH), README, store text and `tool/store/check_privacy.mjs` together, in one release.

- [ ] **24-hour recorder off by default** (`raw_keep`): the switch stays in Settings > Recording, for looking into a
  problem afterwards. Decide in the work: someone who already has the app and never touched the switch gets off too,
  and what is kept then still goes at 24 hours. A choice the person made stays.
- [ ] **Record saves the raw data beside the track, GPX on by default** (`rec_gpx`; the raw file `rec_raw` and the CSV
  are on already). Defaults are in Java and in the page's tables: change both.
- [ ] **Make the files again from the raw data:** Recorded files > a recording > make GPX / CSV / GeoJSON / KML / NMEA
  from its raw file with this version's decoder: for a wrong decode that was fixed, or values a new version adds. The raw
  file is only read; the result is a new file, and an older track is never overwritten.
  Check first: `_rx.txt` has marker lines of ours between the receiver's bytes, no arrival times and nothing we sent
  (corrections are in `_rtcm.bin`); the 24-hour format (`raw_format`) has all of these, so it may be the better file for
  a recording. Old `_rx.txt` files must still work. Settings that change a sent position (test offset, antenna height,
  datum) are not in the raw data.
- [ ] **Live data opens a recording:** choose a drive, scroll its lines, see what each one changed.
- [ ] **Keep the recorder's code for StingRay**, where it is on by default (monitoring all day, nobody taps Record).

## Where the work stands (2026-12-22)

- All phases are built and on master. The final review loop (Opus + Fable reviewers, one failing test per finding) has
  run 16 rounds; every finding is fixed (rounds 14 and 15 still held major ones; round 16, a narrow one over the
  restart after a killed process, two minor). Its fix (`session_record`) was not reviewed again. The test build is
  2026.12.220; do not test 2026.12.201.

## Decisions for the owner

- [ ] An update of Android System WebView (or Chrome) ends every process that loaded it, a running session included
      (final 14 F1; Android's rule, new with the web screen). Now Android is asked to start the session again
      (after about a second by its source, not run on a phone): on Android 12+ that is mostly refused, and a notification
      says "open Bluetooth GNSS to connect" (before: nothing was said). The full cure
      is the service in a process of its own: a large change. Wanted?
- [ ] A Tasker broadcast on Android 12+ (Target "Broadcast Receiver") cannot open the app: it now posts "Tap to
      connect your receiver" and says to set Target to Activity. OK?
- [ ] A DEMO replay "shown here only" is not sent to a live share; one sent to other apps is, and the viewer says DEMO
      (needs the viewer deployed from clearevo_online_tools public/btgnss). OK?
- [ ] Reconnect wake lock (`RECONNECT_WAKE_MAX_MS`): 30 min per outage now, or 10. Play vitals counts it toward
      "excessive partial wake locks" (over 2 h in 24 h); with 10 min a phone with the screen off stops retrying
      after 10 min until something wakes it. Over 30 min, only AlarmManager would keep retrying.
- [ ] A connect that fails before its thread (Bluetooth off, no permission, e.g. at boot): take the reconnect wake
      lock too? Today it does not.
- [ ] Link wake lock `bluetooth_gnss:receiver_link` (12 h cap) is counted by Play vitals: watch the wake lock
      dashboard after release; if flagged, make it a setting?
- [ ] Play services location library (Google's, proprietary) for fused mock mode: keep (issue #97)?
- [ ] A no-fix GGA is still forwarded to the caster (decided: keep; no source says to withhold it). Confirm.
- [ ] Not gated by the experimental switch: RINEX made from a recorded RAWX file, the UBX polls at connect. Keep?
- [ ] Release: version name for Play (2026.12.031 planned; test build is 2026.12.110), store text and README
      reviewed by you before upload.

- [ ] Idle screen text `lib/connect_screen_idle.dart:124` (and its Japanese) says "When disconnected, the internal GPS won't work for most apps" - untrue: Disconnect removes the test providers and Play services mock mode, and Google Maps kept working on your phone (2026-12-18). Your wording?
- [x] Offline maps download area (final review 2 F6, 2026-12-20): moved to the full-screen map (its Offline maps
      panel, the button below Map layers; pan / zoom freely, no receiver needed, the map reopens where it was left).
      The main screen keeps a short line (saved count, the running download) and "Choose the area on the full map".
- [ ] Web screen needs Android System WebView / Chromium 100 or later (final review 2 F3); an older one shows "update
      the WebView" instead of the app. Tablets / head units without the Play Store cannot update it. Acceptable?
- [ ] With the link alarm on and auto-reconnect off, a lost link keeps the service alive while the alarm shows (R37-2). OK?

- [x] **32-bit ARM (armeabi-v7a), for 32-bit Fire tablets and older phones: in the APK since 2026.12.250 (owner, 2026-12-25).**
  2.1.5 to 2026.12.242 were arm64 only. The Rust tests also run as 32-bit ARM code (qemu-arm). Not tried on a real
  32-bit device; docs/pilot_spec.md "Fire tablets" has what is unknown there (WebView version, WebGL for the map).

### From the UI review (2026-12-22, `ux_parity/ui_matrix.md`)

- [ ] Trip's Reset clears the trip at one tap, as before. Ask first?
- [ ] A recorded file's menu and the corrections profile card are rows of equal buttons. Make them lists?
- [ ] At text size 1.5 on a 360 px phone the title bar takes three lines. Accept, or shrink the title there?

## No Flutter (batray_merge phase 8, branch wp-p8; built 2026-12-20, not yet reviewed, nothing run on a phone)

- [ ] **Test on a phone:** install over a Flutter build (2026.12.x from GitHub) and check every setting is still
      there (the page reads Flutter's `FlutterSharedPreferences` file, `flutter_prefs.java`); the launcher icon;
      Tasker `bluetooth.CONNECT` / `DISCONNECT` to the running and to a closed app; the tile and the widget open the
      screen; Back closes the menu, a dialog, a page, then the app (gesture on Android 13+, key below); the launcher
      shows "Bluetooth GNSS".
- [ ] The idle screen line `lib/connect_screen_idle.dart:124` named above is now `panels/main-connect.js` (the same
      words, with its Japanese in `strings-ja.js`): your wording is still asked for there.

## Crash question and Exit app (2026-12-23; not tested on a phone)

- [ ] **Test on a phone:** Developer options off and on again with the app open: the screen stays (the log says "a system
  setting changed", never "made again by Android"). Exit app from the notification with the app closed, and from the
  three dots: the notification goes, the toast shows.
- [ ] A crash cannot be made on purpose in the release build, so the question after one was only tried in tests.

## Live data, raw data, Share button (2026-12-24; not tested on a phone)

- [ ] **Test on a phone:** Live data (main screen card, menu) with your receiver at 10 Hz: it scrolls smoothly, a tap pauses
  it and names the values, Resume goes on. The Share button beside Disconnect asks each time; open the link on
  another phone and open Live data there. After a drive: Settings > Recording shows the raw data kept; Share... makes
  the .gz; Delete now empties it; Exit app and a restart keep what was there.
- [ ] **Play Console, yours:** the Data safety form and the privacy policy must name Share live (position and the
  receiver's lines, end-to-end encrypted, started by the person) and that raw receiver data is kept on the phone 24 h.
- [ ] After this release: StingRay (its own flavor), then what of MantaRay; seaweed farm first (your word of 2026-12-24).

## Sharing (viewer online since 2026-12-23: https://www.clearevo.com/btgnss/; not tested on a phone)

- [ ] **Messages both ways (the plan) are not possible with the relay as it is.** The relay
      (ykasidit.github.io `batray/relay/src/room.rs` `handle()`) forwards from a viewer only `hist-req` and `log-req`
      (a nonce); a viewer cannot send anything encrypted to the phone. BatRay's live.js (0.9.110) already sends a
      `{type:"req", b}` from viewers, which the relay source on this machine drops. Change wanted: a `("req",
      Role::View)` arm that forwards `{type:"req", b, from}` to the publisher (b opaque, the same 64 KiB cap, a per-viewer
      rate limit). OK to change the relay (private repo, deployed by you), or leave sharing one-way?
- [ ] **Retention wording.** The relay's code (read 2026-12-20) keeps the newest message per slot in the room's
      Durable Object storage with no expiry and never deletes a room; the warning says "its code sets no time limit"
      and that Stop replaces the kept view state with "sharing stopped" (the app sends a null view at Stop and
      Disconnect). Is there a storage expiry outside the code (Cloudflare settings)? Want a limit (an alarm that
      deletes `retained` N hours after the publisher left)?
- [ ] **The app says it is the site's page.** POST /room needs `Origin: https://www.clearevo.com` (`log.rs
      origin_ok`); the app sends that header. Fine, or should the relay take an app header instead?
- [ ] **Test from a phone:** connect, Share live (menu) -> the warning, tick, Agree -> open the link on another device
      -> it shows the phone's screen and follows it about once a second; screen off for 10 min -> still live;
      receiver off -> the viewer says so; Stop -> "Sharing stopped". A second phone's link under More -> both on a map.
      Unverified: TLS to the relay from Android (`share_sender.open`), battery cost, data use (estimated 15-30 MB an
      hour while watched). Tested here: the app's real service and sender on a JVM through the live relay to the live
      page, both screens equal at every step (`test/browser/btgnss_live.mjs --live` in clearevo_online_tools).
- [ ] **Play Console, Data safety form:** Share live sends the position (end-to-end encrypted, only after the person
      agrees and taps Start) through clearevo.com. Check that the form and the privacy policy still say the truth.
- [ ] Japanese wording of the viewer and the consent text not read by a native speaker.

## Recheck at each work session (remind the owner)

- [x] OpenFreeMap beta map on the GPU: dropped 2026-12-19 - `vector_map_tiles` was archived on GitHub (2026-12-15),
      the beta is reverted. Vector maps come with the `batray_merge` branch plan instead (MapLibre GL JS 5.x in the
      WebView, see docs/batray_merge_plan.md there).

## Real-device test tools and checks (owner, 2026-12-19)

The owner has Bluetooth Classic (RFCOMM SPP) receivers, a Bad Elf Flex Mini and a u-blox F9P on USB; no BLE-only
receiver and no HM-10 module. Simulators make the other links testable for real, from a PC or a server.

- [ ] **BLE GNSS receiver simulator (Python, PC):** a BLE peripheral (Linux BlueZ GATT server, e.g. the `bless`
      library; the adapter must support peripheral mode) that streams NMEA from a file (replay at the recorded rate)
      or live from the USB F9P. Modes, one per kind of receiver the app reads:
      - Nordic UART service (6E400001-B5A3-F393-E0A9-E50E24DCCA9E, notify on 6E400003): most BLE GNSS receivers;
      - HM-10 / CC2541 style (service FFE0, characteristic FFE1, notify): the app has no code for it today
        (no FFE0/FFE1 in the Java source), so this mode shows whether such receivers work and what to add;
      - Qstarz BLE packets (the 4-notification binary packets of qstarz_parser.rs);
      - options: notification size (20 bytes default MTU vs larger), rate (1 / 5 / 10 Hz), drop / reconnect,
        a Battery Service (0x180F) level.
- [ ] **TCP NMEA server simulator (Python, PC or the owner's server):** replays a recorded NMEA / UBX file (or the
      live F9P) to every client that connects, for the app's TCP client source (tcp_conn.java). Modes like the
      sources users have: a raw TCP stream (ser2net, ESP32 / Wi-Fi serial bridges, receivers' own TCP server
      ports such as Emlid Reach); a gpsd-style port 2947 raw NMEA stream (check what gpsd sends before relying on
      it); options for rate, a dropped connection, a stall (no data, socket open), and partial lines across writes.
      Plus an NTRIP caster mode (v1 ICY and v2 chunked, a sourcetable) serving a recorded RTCM file, so a real phone
      can be tested against it as the JVM tests do against the in-process caster (test_ntrip_parity).
- [ ] **UDP:** the app sends UDP (output, experimental out_udp_bt) but reads no UDP source today. If UDP input is
      wanted (some Wi-Fi bridges broadcast NMEA over UDP), first check which receivers and apps actually use it;
      the simulator gets a UDP sender mode then.
- [ ] **Owner, USB:** the u-blox F9P over USB on a phone (USB source, CDC-ACM): connect, fix, RTK with NTRIP,
      unplug / replug.
- [ ] **Owner, Bad Elf Flex Mini in BLE mode** (its Classic mode is the usual test): paired and by the in-app scan.
- [ ] **Owner, BLE with the simulator** (each mode above), **TCP with the simulator** (on the PC over Wi-Fi and on
      the server over mobile data).

## Road-trip checks (owner, on a phone, Bluetooth Classic receiver)

- [ ] Power-cycle the receiver with the screen off: reconnects within about 15 s.
- [ ] Disconnect then Connect at once, a few times: no stale "Connected" notification, no stuck "connecting".
- [ ] Tunnel: "No fix" stays current (not "last known"); "Sending location" returns at the first fix after it.
- [ ] Recording over a lost link: one recording, a new segment after the reconnect, link lost / back markers.
- [ ] Alarms with the screen off: tone at alarm volume, vibration, the alarm channel.
- [ ] Notification texts: "No fix - no location sent", "No data from the receiver", after a Disconnect between
      two reconnect tries.
- [ ] Quick Settings tile (also on the locked screen) and home-screen widget on your launcher; widget after the
      process was killed.
- [ ] Map: base maps, offline MBTiles / PMTiles file, compass turning (rotation axes, declination, smoothness).
- [ ] Mock options: stationary hold, compass bearing when stopped, geoid model import, datum.
- [ ] Log page: Send the log file (gzip), Report, Mark problem.
- [ ] Settings file export / import / link; share sheet outcome.
- [ ] Google Maps / OsmAnd / a GIS app follow the position; Play services restart mid-session.
- [ ] TalkBack pass over the main screen, checklist and Settings (the one competitor gap left: GNSS Commander).

## Experimental features to promote (needs hardware; set `tested` true in both registries once confirmed)

- [ ] `ble` - BLE receivers, the scan (also on Android 8-11), battery level, Qstarz
- [ ] `usb` - CDC and FTDI / CP210x / PL2303 / CH34x
- [ ] `tcp` - network receiver
- [ ] `serial_port` - /dev/tty (most phones refuse it)
- [ ] `ublox` - u-blox card writes, u-center files (Gen9 port keys, CFG-CFG on M10, 10 Hz on u-blox 6)
- [ ] `ubx_only` - NAV-PVT / HNR-PVT positions (u-blox ADR / UDR receiver)
- [ ] `racebox` - RaceBox Mini / Micro
- [ ] `usb_radio` - corrections from a second USB serial device
- [ ] `out_udp_bt` - UDP and Bluetooth SPP output
- [ ] `ntrip_server` - NTRIP server and local caster (TLS to a real caster)
- [ ] `ublox_base` - survey-in / fixed base, RAWX
- [ ] `septentrio` - Septentrio base set-up
- [ ] `pointperfect` - not built (u-blox MQTT service ended 2026-09-30); NTRIP route needs a SPARTN receiver

## Unverified on a phone (not experimental)

- [ ] MBTiles base map: pick a real file (copied into the app once; a large one takes a while), leave the base and
      come back.
- [ ] While connected, choose None under Developer options > Select mock location app: within 5 s the app says it is
      not sending; choose Bluetooth GNSS again: it sends again.
- [ ] NMEA output server at 127.0.0.1:10110 with another app on the same phone.
- [ ] Update Android System WebView from the Play Store while connected: the session ends, a notification says so.
- [ ] USB receiver (F9P, 1 Hz): watch "Packets ... bad" for checksum failures at the start of a burst (1 s read
      timeout); change the font size while the app runs.
- [ ] Japanese wording: not read by a native speaker.
- [ ] Mock-location guide paths per brand (Sony marked "not from the maker"); no licensed screenshots ship yet.
- [ ] Connect sequence races on a real BluetoothSocket (R25-R29): connect order, `close()` against the 100 ms
      writer check, `close()` of a hung link on the main thread, a stack whose `connect()` survives `close()`.
- [ ] Start gap length (Connect tap to service start); `stopService` between `startForegroundService` and
      `onStartCommand`; Android 10+ intent order before `onServiceConnected`.
- [ ] NTRIP: TLS, the 2.0 fallback, QR scanning, phone position as GGA source, the kept caster over a link loss.
- [ ] RINEX from a real receiver's RAWX; GPS week rollover display.
- [ ] Notifications refused on Android 13+; `location` FGS type for non-Bluetooth sources; mock providers after a
      user switch; Android 14+ boot "Tap to connect".
- [ ] Open an app after connecting; intents / pickers / track layers; managed configurations (Test DPC).
- [ ] storage full (ENOSPC) on the saved connect settings; fsync timing.

## Known issues, not fixed (from the review rounds)

From the owner's phase 0 handoff (2026-12-19), still open
- [ ] README Tasker example sets `log_bt_rx`, which no reader takes (`bm_a7`, `@Ignore` in `test_bm_connect_args.java`):
      fix the README or the reader.
- [ ] Tasker / Autostart: the Activity's `tasker.MOCK` ignores `autostart`; the Autostart MOCK forward drops extras;
      the pre-Android-12 `(boolean)` cast throws an NPE on a missing key.
- [ ] The log folder a 2.1.5 user chose is unused.
- [ ] The `FlutterSharedPreferences.xml` test fixtures were generated from plugin source: replace with a real file
      from `adb`.
- [ ] The return maps of `session_info` / `ntrip_status` / `alarm_status` are not pinned by a contract test.
- [ ] MethodChannel `disconnect` "always returns false" (from the handoff): verify, then fix or drop this line.
- [ ] Decision: remove the archived packages (handoff item, not recorded since).
- [ ] Phase 0 gaps left on purpose: `MainActivity.handleExternalIntent` and the Android 12+ forward are not run on
      the JVM; the `config` extra through `StartConnectionReceiver` is not executed; `setMock`'s Location setters
      are not covered.
- [x] Web screen theme: navy values and the three fonts (B612 default, IBM Plex Sans, Roboto) are in `panels/`.
- [ ] Idea (owner, 2026-12-19, no decision): a "make my own" editable-page UI, maybe later.
- [ ] Ideas (owner, 2026-12-06, no decision, "just summarize"): the phone's own GNSS without an external receiver;
      RTK from the phone's raw measurements with an NTRIP caster; correcting a recorded track with a learned model;
      a paid analysis service with an LLM; video with the GNSS log embedded.

Reliability
- [ ] A reconnect loop that throws ends without a restart while auto-reconnect stays on (against the
      "supervised loops" rule).
- [ ] A start with auto-reconnect off does not forget the old loop: a give-up posted just before it can end the
      new session (ms window, Tasker CONNECT at give-up).
- [ ] No restart or provider clean-up after an app update while connected; a connected but silent receiver is not
      reconnected.
- [ ] `connect_give_up` does not release the link wake lock; microsecond Disconnect+Connect windows (R29).
- [ ] With a give-up count, a main-thread stall over the reconnect interval can post the give-up beside a queued
      connect; a start while a lost link's `close()` runs is dropped as "busy".
- [ ] Main thread: `trace_shell.start`, `permissions_state` (every 2 s), `get_bd_list` / `get_bd_map`, `Log.d`
      file write; the saved settings file per changed setting.
- [ ] `track_files.point` advances state before its write; a blocked output writer keeps its client place.
- [ ] Multi-band receivers: GSV per-band `sigs` kept by list count; GSV signal sets differing in page count may
      lose satellites (needs a receiver log).
- [ ] GSA: a 4.10 receiver that stops a system's GSA keeps its count; Galileo / BeiDou PRNs in a GN GSA without
      system ID uncounted; no NavIC row on screen.
- [ ] The old link's reader can re-join a half line after the new link's start (needs the old thread to outlive a
      whole connect).
- [ ] A UBX header with damaged length bytes holds the NMEA behind it for seconds (delivered late, not lost).
- [ ] Boot autostart of the location FGS on Android 14+ without background location; no mock without RMC; nmea
      0.7 drops the GQ talker.

Screen and text
- [ ] The no-fix and not-taken headlines do not age when events stop; one epoch after a stop is judged by the
      old interval.
- [ ] Share / Copy position snackbars say "No position yet"; "Altitude sent" / "Bearing sent from" not dimmed;
      a GGA fix quality beside a void RMC shown as current.
- [ ] Never-received detail rows are blank while cleared ones say "No data".
- [ ] Waiting advice says "NMEA" for a Qstarz / binary receiver; a DEMO replay that stops says "from the
      receiver".
- [ ] Japanese body sentences can leave one character alone at text 1.5; a long caster or stream name breaks
      inside at 360 px text 1.5; some texts say "this phone" on a tablet.
- [ ] A few English fragments outside `tr()` (alarm count line, corrections import dialog, "ago", "B/s",
      stored-point labels); units untranslated.
- [ ] Hints (Connected / Connecting, u-blox default port) read the settings' source, not the session's.
- [ ] A Tasker `config` override is not shown by every banner; settings changed since the last Connect reach
      tile / Tasker / boot starts only after the next Connect from the app.
- [ ] `ble_gap_scan_mode` and three other settings have no switch on screen.
- [ ] A Tasker DISCONNECT after an experimental refusal says "Disconnected" over the refusal.

Tests
- [ ] Flaky under load (pass alone): `test_wp17_outputs` stuck caster, `test_track_files` roll, `test_output`
      s9, `review_r8a` R8-A3, `test_review_r13c` failure kind, `test_stream_sources` end_of_stream.
- [ ] `test_review_r1.java:464`, `test_ntrip_parity.java:320-327` still use `contains` for positions (use
      `trace_leak.holds`).
- [ ] Gradle: deprecated features (Gradle 10), plugins that apply KGP (future Flutter fails the build).

## Remaining gaps against the competitor apps

See `ux_parity/remaining_gaps.md`. Open: a TalkBack pass on a phone (GNSS Commander); PointPerfect (above).
Everything else is built or decided n/a with its reason there.
