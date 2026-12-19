# TODO

Open questions, decisions, checks and known gaps for the release after 2026.12.110 (test build of 2026-12-11).
Collected by Claude from CLAUDE.md (review rounds R1-R36, WP1-WP20) and `ux_parity/remaining_gaps.md`. Tick or
delete an item when it is done; add new ones here, not only in CLAUDE.md.

## Decisions for the owner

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
- [ ] With the link alarm on and auto-reconnect off, a lost link keeps the service alive while the alarm shows (R37-2). OK?

## Recheck at each work session (remind the owner)

- [ ] OpenFreeMap beta map on the GPU (added 2026-12-19, `a8dc475`): it is drawn by `vector_map_tiles`
      9.0.0-beta.9, CPU renderer. The GPU renderer is only in `vector_map_tiles` 10.x / `vector_tile_renderer`
      7.x, which need `flutter_gpu` (Flutter dev channel today) enabled app-wide in the manifest, plus Impeller.
      Check: is `flutter_gpu` in a stable Flutter release, and is `vector_map_tiles` 10.x stable (not beta) and
      compatible with our flutter_map / latlong2? If yes, try 10.x, still as the opt-in beta, never the default.
      Also: a stable `vector_map_tiles` 9.x would replace the pinned beta.
      Last checked 2026-12-19: no (10.0.0-beta.2 from Oct 2025 is the newest; 9.x newest is 9.0.0-beta.13).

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
