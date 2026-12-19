// Phase 3 review (Fable, docs/phase3_spec.md): inputs the recorded drives never carry, fed through
// the Dart code (viewReplay). The files in test/vectors/view_review_p3/ hold what Dart gives; the
// engine replays copies of them (clearevo_online_tools rust/engine/src/review_p3_tests.rs, its
// vectors/view_review_p3/), and each one fails there today. Dart is the truth while it lives, so
// the vector tests here pass; P3-9 and P3-10 are about the recorder itself and fail here.
// Write the files again: flutter test test/review_p3_view_test.dart --dart-define=P3_WRITE=true
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/session_plot.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/view_recorder.dart';

const _write = bool.fromEnvironment('P3_WRITE');
const _dir = "test/vectors/view_review_p3";
const _t0 = viewBase;

/// A fix the service sent, [i] seconds into the drive.
Map<String, dynamic> _fix(int i, {double lat = 48.1, double lon = 11.5, Map<String, dynamic> more = const {}}) => {
      "status": "Valid",
      "lat": lat,
      "lon": lon,
      "ANY_rmc_ts": _t0 + i * 1000,
      "mock_location_set_ts": _t0 + i * 1000,
      "mock_location_system_ts": _t0 + i * 1000,
      "mock_location_base_lat": lat,
      "mock_location_base_lon": lon,
      "mock_location_set_lat": lat,
      "mock_location_set_lon": lon,
      "GP_GGA_count": i + 1,
      "GP_RMC_count": i + 1,
      ...more,
    };

ViewInput _ev(int i, Map<String, dynamic> ev) => ViewInput("event", ev, _t0 + i * 1000 + 20);

Map<String, List<ViewInput>> _cases() => {
      // P3-1: more than 32 satellites with one (system, number) twice: Dart's List.sort is an
      // insertion sort up to 32 entries and a quicksort above (not stable); Rust's sort_by is stable
      "p3_1_sats_dups": [
        _ev(0, _fix(0, more: {
          "sats": [
            for (var s = 0; s < 40; s++) {"sys": "GP", "prn": s % 20 + 1, "el": 10.0 + s, "az": 100.0 + s, "cn0": 20.0 + s, "used": s.isEven}
          ]
        })),
      ],
      // P3-2: a key whose value comes as an int, then as the double of the same value: Dart's
      // ValueNotifier keeps the old value (5 == 5.0), so the screen's value stays an int
      "p3_2_param_retype": [
        _ev(0, _fix(0, more: {"hdop": 1, "speed_m_s": 0.0})),
        _ev(1, _fix(1, more: {"hdop": 1.0, "speed_m_s": 0})),
      ],
      // P3-3: int.tryParse takes blanks around the digits
      "p3_3_fixq_blank": [
        _ev(0, _fix(0, more: {"fix_quality": " 4"})),
        _ev(1, _fix(1, more: {"ANY_fix_quality": "5\n"})),
      ],
      // P3-4: num.tryParse takes hex
      "p3_4_hold_hex": [
        _ev(0, _fix(0, more: {"mock_held": true, "mock_hold_kmh": "0x5"})),
      ],
      // P3-5: Dart's int arithmetic wraps; the counts of two talkers
      "p3_5a_count_overflow": [
        _ev(0, _fix(0, more: {"GP_GGA_count": 9223372036854775807, "GN_GGA_count": 1})),
      ],
      // ... and a send time far from the clock
      "p3_5b_ts_overflow": [
        _ev(0, _fix(0, more: {"mock_location_system_ts": -9223372036854775807 - 1})),
        const ViewInput("tick", null, _t0 + 2000),
      ],
      // P3-6: a double that is NaN is still "is double" (the files tag it; serde_json has no NaN)
      "p3_6_nan_input": [
        _ev(0, _fix(0)),
        _ev(1, _fix(1, lat: double.nan, more: {"hdop": double.nan})),
      ],
      // P3-7: String.length counts UTF-16 units
      "p3_7_by_sys_astral": [
        _ev(0, _fix(0, more: {
          "pos_by_sys": {
            "\u{1F600}": [48.1, 11.5],
            "GP": [48.2, 11.6]
          }
        })),
      ],
      // P3-8: the track ring at its cap (the recorded drives hold at most 100 points)
      "p3_8_track_wrap": [
        for (var i = 0; i < 3700; i++) _ev(i, _fix(i, lat: 10 + i * 2e-5, lon: 20.0)),
      ],
    };

/// The samples ring past its cap (36000): too long for a file with a snapshot a line, so the
/// engine's test builds the same inputs and compares the last snapshot.
Map<String, dynamic> _samplesWrapEv(int i) => {
      "status": "Valid",
      "lat": 10 + i * 1e-6,
      "lon": 20 + (i % 7) * 1e-6,
      "alt": 100.0 + i % 5,
      "speed_m_s": 1.0,
      "fix_quality": i % 3 == 0 ? 4 : 1,
      "ANY_rmc_ts": _t0 + i * 100,
      "mock_location_set_ts": _t0 + i * 100,
      "mock_location_system_ts": _t0 + i * 100,
    };

Map<String, dynamic> _samplesWrap() {
  viewFreshState();
  final saved = clockMs;
  try {
    for (var i = 0; i < 36100; i++) {
      clockMs = () => _t0 + i * 100 + 5;
      handleEngineEvent(_samplesWrapEv(i));
    }
  } finally {
    clockMs = saved;
  }
  return viewSnapshot({});
}

void main() {
  final cases = _cases();
  for (final e in cases.entries) {
    test('p3 review vector ${e.key}: Dart gives what the file holds', () {
      final outs = viewReplay(e.value);
      final lines = [for (var i = 0; i < outs.length; i++) viewLine(e.value[i], outs[i])];
      final f = File("$_dir/${e.key}.ndjson.gz");
      if (_write) {
        Directory(_dir).createSync(recursive: true);
        f.writeAsBytesSync(GZipCodec(level: 9).encode(utf8.encode("${lines.join("\n")}\n")));
      }
      final had = const LineSplitter().convert(utf8.decode(GZipCodec().decode(f.readAsBytesSync())));
      expect(had.length, lines.length);
      for (var i = 0; i < lines.length; i++) {
        expect(had[i] == lines[i], isTrue, reason: "${e.key} line ${i + 1}");
      }
    });
  }

  test('p3 review: the samples ring past its cap, last snapshot', () {
    final snap = jsonEncode(tagged(_samplesWrap()));
    final f = File("$_dir/p3_8_samples_wrap.json");
    if (_write) {
      f.writeAsStringSync("$snap\n");
    }
    expect(f.readAsStringSync().trim(), snap);
  });

  // P3-9 / P3-10: the map's "Clear track" and the plot's "Clear" change the track and the samples
  // (map_screen.dart, plot_screen.dart), but no viewTap tells the recorder: a drive that taps one
  // replays to another state, and the engine's view has no input for either.
  Map<String, dynamic> last(ViewRecorder rec) => rec.live.last;
  void drive(void Function() tap) {
    final saved = clockMs;
    try {
      for (var i = 0; i < 4; i++) {
        if (i == 3) {
          tap();
        }
        clockMs = () => _t0 + i * 1000 + 20;
        handleEngineEvent(_fix(i, lat: 48.1 + i * 1e-4));
      }
    } finally {
      clockMs = saved;
    }
  }

  test('P3-9 Clear track is an input of the view state: the replay of a drive that taps it is the App', () {
    final rec = ViewRecorder()..start();
    try {
      drive(sessionTrackClear);
    } finally {
      rec.stop();
    }
    final again = viewReplay(rec.inputs);
    expect((last(rec)["track"] as Map)["n"], 1, reason: "premise: the App's track was cleared");
    expect((again.last["track"] as Map)["n"], (last(rec)["track"] as Map)["n"], reason: "the replay never saw Clear track");
  });

  test('P3-10 the plot\'s Clear is an input of the view state: the replay of a drive that taps it is the App', () {
    final rec = ViewRecorder()..start();
    try {
      drive(sessionSamplesClear);
    } finally {
      rec.stop();
    }
    final again = viewReplay(rec.inputs);
    expect((last(rec)["samples"] as Map)["n"], 1, reason: "premise: the App's samples were cleared");
    expect((again.last["samples"] as Map)["n"], (last(rec)["samples"] as Map)["n"], reason: "the replay never saw Clear");
  });
}
