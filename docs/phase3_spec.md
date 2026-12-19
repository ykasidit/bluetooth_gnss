# Phase 3: the view state in Rust

Plan: docs/batray_merge_plan.md, phase 3. What the screen derives from the receiver stops being Dart and
becomes one Rust module in the engine (`clearevo_engine::view`), shared later by the Java shell's panels
and the remote viewer. Flutter stays the release until phase 8; during phases 3-7 the Dart code and the
Rust module must agree, proven by vectors recorded from the Dart code.

## What moves

The event-stream half of the app, all of it pure today or made pure here:

| Dart today | What it decides |
|---|---|
| `channels.dart` event handler, `mockStatusTick`, `mockStatusReset`, `_sendGapOf`, `rateTick`, `satsTick`, `noGsvStep` / `noGsvTick`, `noRmcStaleFor`, the GGA-only / `pvt_off` rules, ALL_ counts | send state and its age, the "Location sent" line, satellites in view and their age, used PRNs, no-GSV verdict, positions by system, the marker and the antenna position, rate ageing, which values are no longer known |
| `ui_logic.dart` `sendState`, `sendFreshFor`, `sendGapStep`, `sendIsLive`, `valuesLive`, `fixWordLive`-style rules | the freshness rule (R22-R33) |
| `gnss_view.dart` `parseSats`, `parseUsedPrns`, `parsePosBySys`, `shiftPosBySys` | satellite list, per-system positions with the test offset |
| `status_logic.dart` `absentIsUnknown`, `keysToClear`, accuracy / rate texts' values | keys an event leaves out are unknown |
| `session_plot.dart` feed / reset + `plot_logic.dart` + `trip_logic.dart` | track ring, samples ring and their statistics, trip figures, the fix timeline (`FixClock`) |

Not moving (settings, pages, formatting; they go to the web bundle in phase 4): `coord_format`, `datum_logic`,
`map_base_logic`, `mock_options_logic` (except `mockHeldFrom`'s input, which is event data), `recording_logic`,
`usb_radio_logic`, `ui_logic`'s permission / guide texts, `ntrip_logic`, `rx_data_logic`, `alarm_logic`.
Java-polled statuses (`ntrip_status`, `alarm_status`, `session_info`) are not derived here; the shell passes
them into the view state as they are (phase 4).

## Contract

```
view_new() -> View
view_event(&mut View, ev: &serde_json::Map, now_ms: i64)   // one engine event, as Dart gets it
view_tick(&mut View, now_ms: i64)                           // the 2 s state check
view_reset_status(&mut View)                                // mockStatusReset: connect, link lost
view_reset_plot(&mut View)                                  // sessionPlotReset: a new session
view_json(&View) -> String                                  // the view state, versioned ("view_v": 1)
```

No clock, IO, threads or globals: the caller gives `now_ms` (the phone's clock at the arrival or tick).
`#![forbid(unsafe_code)]` holds. Values and keys only: the view state carries numbers, enum names and
string keys, never finished sentences. The English and Japanese texts are built by the panels; for the
vectors the engine has a test-only English renderer that reproduces today's Dart strings exactly, and the
phase 4 JS renderer is checked against the same vectors.

View state v1 (names final in the implementation; every field below must be present or null):
- `send`: state (`waiting|sending|stale|noFix|notSent|noRmc|demoLocal|off|shownStale`), `age_s` (the double
  Dart computes), `live` (`sendIsLive`), `values_live` (`valuesLive`), `pvt_off` feature id or "".
- `mock_line`: kind (`waiting|noFix|demoLocal|off|notTaken|sent`), `ago_s`, `expired`, `held` - the inputs
  of the "Location sent" line, not its text.
- `sats`: the list in view (sys, prn, el, az, cn0, used, sigs), `stale`, `used_prns`, `no_gsv`.
- `pos`: the marker (lat, lon), the antenna position before any offset, `by_sys` (shifted as today).
- `params`: every value the event stream carries, with the Dart rules applied: an event's keys overwrite,
  `keysToClear` sets null, the rate keys age out, `ALL_GGA_count` / `ALL_RMC_count` sums, reset to "".
- `track`: point count, segment count, the last point; `trip`: the figures `tripText` shows; `samples`:
  count and the statistics of the plot's windows.

## Proof: vectors recorded from Dart

1. A test-only recorder in the Dart app (`test/support/view_recorder.dart`) hooks the real handler, tick
   and resets (one hook variable in `channels.dart` / `connect.dart`, null in the app) and, after each
   input, takes a snapshot of every derived notifier listed above. Before the first event it subscribes
   `paramMap` to every key it will see, so `params` is the full map, through the real code.
2. Recorded drives: the R27 freshness table (`test/support/r27a_table.dart`, every row and rate), the
   R23 / R24 / R25 / R40 drives (not R22's: it ages the app's timers by writing them, no input replays that), and a 10 min 10 Hz slice of the long run. Output:
   `test/vectors/view/<drive>.ndjson`, one line per input: `{"in": {"kind", "ev"?, "now"}, "out": {...}}`.
   Wall clock values in events are fixed by the drives' frozen clocks, so files are stable; regenerate on
   purpose with `VIEW_VECTORS_WRITE=1 flutter test test/view_vectors_test.dart` and review the diff.
3. The same Dart test, without the variable, replays each file through the Dart code and fails on any
   difference: the vectors stay true while Dart lives.
4. The engine copies the files to `rust/engine/vectors/view/` and replays them through `view_*`; every
   `out` must match. Numbers compare exactly, except the plot statistics (mean, deviation, DRMS, CEP,
   ellipse), which compare to 1e-9 relative (Dart and Rust may call different libm builds).
5. bluetooth_gnss's glue test replays the same files against the pinned engine.

Phase 3 is done when every vector replays in Rust, the Fable review adds no failing test, and the long
run still passes. Nothing calls the Rust view state in the shipped app until phase 4 (no JNI entry yet).

## Known before starting

- `channels.dart` keeps module-level state (`_lastMockEv`, `_sentAtMs`, `satsAtMs`, ...); the Rust `View`
  holds all of it in one struct, reset per the two resets above. Any Dart global not reset by either reset
  is a finding to record (it survives sessions today).
- Dart's `int` is 64-bit, JSON numbers from Java arrive as `int` or `double`; the event's types matter
  (`ev["lat"] is double`). The vectors record the JSON with a type tag where Dart's type decides
  (`1` vs `1.0`), and the Rust side must apply the same `is int` / `is double` tests.
- `mockHeldFrom` (mock_options.dart) reads the event; its output belongs in the view state.

## After the review (2026-12-19, Fable round P3)

- Inputs are JSON. Java's `view_feed` writes a NaN or infinite double as null, the Dart replay feeds
  Dart the same (`viewJsonSafe`), and the Rust replay refuses a vector that holds one (P3-6).
- Two more inputs: the map's Clear track and the plot's Clear (`clear_track`, `clear_samples`;
  `view_clear_track` / `view_clear_samples`; P3-9, P3-10).
- `view_json` carries the samples' count and last point; the window statistics are asked for while the
  plot is open (`view_stats_json`: "all" and "min1"), not summed for every view state (P3-11). The
  replay's snapshot is built from `view_json` and `view_stats_json`, so the vectors prove the contract.
- Dart semantics ported where inputs the drives never carried showed a difference: wrapping int
  arithmetic, `int.tryParse` blanks, `num.tryParse` hex, UTF-16 key length, a `ValueNotifier` keeping an
  equal value; a repeated satellite is now left out in both (P3-1..P3-5, P3-7).
- `vectors/view` holds the drives, the review's cases and eight seeded fuzz drives
  (`test/review_p3_fuzz_test.dart --dart-define=P3_FUZZ_OUT=<abs>/test/vectors/view`); the samples ring
  at its cap is `p3_8_samples_wrap.json` (Dart's last snapshot of 36100 fixes).
- Not ported (shell work, phase 4): Dart's `_logSend` trace lines, the repaint throttles, `sessionHeightRef`.
