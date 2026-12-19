// Phase 3 review (Fable): differential fuzz of the view state. Seeded random inputs (events with
// odd but possible values, ticks, resets) go through the Dart code (viewReplay); with
// --dart-define=P3_FUZZ_OUT=/abs/dir the inputs and Dart's snapshots are written as vector files
// the engine replays (clearevo_engine view_replay::replay_file). Scratch tool of the review: the
// findings it led to are the named cases in review_p3_view_test.dart.
import 'dart:convert';
import 'dart:io';
import 'dart:math';

import 'package:flutter_test/flutter_test.dart';

import 'support/view_recorder.dart';

const _out = String.fromEnvironment('P3_FUZZ_OUT');
const _seeds = int.fromEnvironment('P3_FUZZ_SEEDS', defaultValue: 8);
const _n = int.fromEnvironment('P3_FUZZ_N', defaultValue: 1500);
const _skip = String.fromEnvironment('P3_FUZZ_SKIP'); // comma list of feature names left out

T pick<T>(Random r, List<T> l) => l[r.nextInt(l.length)];

List<ViewInput> fuzz(int seed, Set<String> skip) {
  final r = Random(seed);
  var now = viewBase;
  var rx = viewBase - 5000; // the receiver's time
  var lat = 48.1, lon = 11.5;
  final out = <ViewInput>[];
  var gga = 0, rmc = 0;
  bool on(String f, [int oneIn = 4]) => !skip.contains(f) && r.nextInt(oneIn) == 0;
  // an int and a double of one value in one key: left out with "retype"
  final rt = skip.contains("retype");
  final ws = skip.contains("fixq_ws");
  for (var i = 0; i < _n; i++) {
    now += pick(r, [0, 1, 50, 100, 100, 100, 1000, 1000, 1000, 2000, 5000, 10000, 12000, 31000, 40000]);
    if (on("now_back", 60)) {
      now -= pick(r, [1, 500, 20000]);
    }
    final k = r.nextInt(100);
    if (k < 10) {
      out.add(ViewInput("tick", null, now));
      continue;
    }
    if (k < 12) {
      out.add(ViewInput("reset_status", null, 0));
      continue;
    }
    if (k < 13) {
      out.add(ViewInput("reset_plot", null, 0));
      continue;
    }
    rx += pick(r, [0, 100, 100, 1000, 1000, 1000, 5000, 10000, 31000]);
    if (on("rx_jump", 80)) {
      rx += pick(r, [-3000, -86400000 * 3, 86400000 * 2, 86400000 * 400]);
    }
    lat += pick(r, [0.0, 0.0, 1e-6, 1e-5, 1e-4, -1e-5]);
    lon += pick(r, [0.0, 1e-6, 1e-5, 1e-4, -1e-5]);
    final ev = <String, dynamic>{};
    final kind = r.nextInt(20);
    if (kind == 0 && !skip.contains("gga_only")) {
      gga++;
      ev["gga_only"] = pick<Object?>(r, [true, true, false, 1]);
      ev["GP_GGA_count"] = gga;
      if (on("pvt_off", 3)) {
        ev["pvt_off"] = pick<Object?>(r, ["ubx_only", "racebox", "", 5]);
      }
      if (on("gga_only_rmc", 5)) {
        ev["GP_RMC_count"] = pick(r, [0, 0, rmc]);
      }
      out.add(ViewInput("event", ev, now));
      continue;
    }
    gga++;
    rmc++;
    ev["GP_GGA_count"] = gga;
    ev["GP_RMC_count"] = rmc;
    if (on("counts")) {
      ev["GN_GGA_count"] = pick<Object?>(r, [0, 3, rt ? 3.5 : 3.0, "3", null]);
      ev["GN_RMC_count"] = pick<Object?>(r, [0, 2, 2.5]);
      ev["GP_GSV_count"] = pick<Object?>(r, [0, 0, 1, rt ? 1.5 : 1.0]);
    }
    if (kind == 1) {
      ev["status"] = "Invalid";
      ev["lat"] = lat;
      ev["lon"] = lon;
      if (on("void_ts", 3)) {
        ev["ANY_rmc_ts"] = rx;
      }
    } else {
      ev["status"] = pick<Object?>(r, ["Valid", "Valid", "Valid", null, 1]);
      ev["lat"] = on("lat_odd", 15) ? pick<Object?>(r, [48, 0.0, 91.5, -90.0, null, "48.1", rt ? 7 : 0]) : lat;
      ev["lon"] = on("lon_odd", 15) ? pick<Object?>(r, [11, 0.0, 181.0, 180.0, null, rt ? 7 : 0]) : lon;
      ev["ANY_rmc_ts"] = on("ts_odd", 12) ? pick<Object?>(r, [-1, 0, 1, rt ? rx + 0.5 : rx.toDouble(), null, rx - 86400000 * 365 * 20]) : rx;
      final mode = r.nextInt(12);
      if (mode == 0 && !skip.contains("send_off")) {
        ev["mock_send_off"] = pick<Object?>(r, [true, true, 1]);
        ev["mock_location_set_ts"] = 0;
        if (r.nextBool()) {
          ev["mock_location_system_ts"] = now - r.nextInt(300);
        }
      } else if (mode == 1 && !skip.contains("demo")) {
        ev["mock_demo_not_sent"] = true;
        ev["mock_location_set_ts"] = 0;
      } else if (mode == 2 && !skip.contains("not_taken")) {
        ev["mock_location_set_ts"] = pick<Object?>(r, [0, 0, -1, rt ? 0.5 : 0.0]);
        if (r.nextBool()) {
          ev["mock_location_system_ts"] = now;
        }
      } else if (mode == 3 && !skip.contains("no_mock")) {
        // no mock keys at all
      } else {
        ev["mock_location_set_ts"] = rx;
        if (!on("no_sys", 20)) {
          ev["mock_location_system_ts"] = now - r.nextInt(200);
        }
      }
      if (on("held", 8)) {
        ev["mock_held"] = pick<Object?>(r, [true, true, false, 1]);
        ev["mock_hold_kmh"] = pick<Object?>(r, [0, 1, 2, 3, 5, 4, rt ? 5.5 : 5.0, 2.5, "3", " 5 ", "5.", "1e0", if (!skip.contains("held_hex")) "0x5", "x", null, true]);
      }
      if (!on("no_base", 10)) {
        ev["mock_location_base_lat"] = on("base_odd", 20) ? pick<Object?>(r, [48, null, 0.0, "x"]) : lat;
        ev["mock_location_base_lon"] = on("base_odd", 20) ? pick<Object?>(r, [11, null, 0.0]) : lon;
        final off = pick(r, [0.0, 0.0, 0.0, 1e-4]);
        ev["mock_location_set_lat"] = lat + off;
        ev["mock_location_set_lon"] = lon + off;
        if (off != 0) {
          ev["lat"] = lat + off;
          ev["lon"] = lon + off;
        }
        if (on("datum", 10)) {
          ev["mock_datum"] = pick<Object?>(r, ["etrf2000", "", 1]);
          ev["mock_location_set_lat"] = lat + off + 3e-6;
        }
      }
      if (on("alt", 2)) {
        ev[pick(r, ["alt", "mock_location_base_alt"])] = pick<Object?>(r, [100.0, 104.5, 130, 99.0, 70.25, null, "5"]);
      }
      if (on("speed", 2)) {
        ev["speed_m_s"] = pick<Object?>(r, [0.0, 0.4, 0.6, 3.5, 30, 600.0, -1.0, null]);
      }
      if (on("acc", 3)) {
        ev[pick(r, ["accuracy_h_m", "mock_location_set_accuracy", "accuracy_v_m"])] = pick<Object?>(r, [0.02, 3.0, 40.0, 0, -1.0, 5]);
      }
      if (on("fixq", 2)) {
        ev[pick(r, ["ANY_fix_quality", "fix_quality"])] =
            pick<Object?>(r, [0, 1, 4, 5, 8, 9, -1, "4", "Rtk", "FloatRtk", "GPS", "dgps", "", "0x4", "+5", if (!ws) " 4", if (!ws) "4 ", "-0", "08", "4.0", rt ? 4.5 : 4.0, null, "Estimated", "manual", "SIMULATION", "junk"]);
      }
      if (on("rate", 3)) {
        ev["rx_rate_hz"] = pick<Object?>(r, [10.0, 1.0, rt ? 2 : 1, 0.2, 0.1, 0.05, 0.03, 0, -1.0, "1", null, 0.3]);
        if (r.nextBool()) {
          ev["rx_bytes_per_s"] = pick<Object?>(r, [1234, 12.5, null]);
        }
      }
      if (on("absent", 4)) {
        ev[pick(r, ["hdop", "ANY_alt", "gst_rms", "diff_age_s", "rx_model", "logfile_paused"])] = pick<Object?>(r, [1.5, 2, "x", true, null]);
      }
      if (on("other_kind", 25)) {
        ev.remove("lat");
        ev[pick(r, ["fix_status", "pvt_source"])] = pick<Object?>(r, [1, "nav_pvt", null]);
      }
    }
    if (on("sats", 4)) {
      final n = pick(r, [0, 1, 5, 12, 31, 32, 33, 40, 64, 70]);
      ev["sats"] = on("sats_odd", 15)
          ? pick<Object?>(r, [null, "x", {}, 5])
          : [
              for (var s = 0; s < n; s++)
                on("sat_odd", 12)
                    ? pick<Object?>(r, [null, 5, [], {"sys": "GP"}, {"sys": "XX", "prn": 3}, {"sys": "GP", "prn": 0}, {"sys": "GP", "prn": 1000}, {"sys": "GP", "prn": 7.0}, {"sys": 5, "prn": 7}])
                    : {
                        "sys": pick(r, ["GP", "GP", "GL", "GA", "GB", "GQ", "GI"]),
                        "prn": skip.contains("sat_dups") ? s + 1 : 1 + r.nextInt(40),
                        "el": pick<Object?>(r, [45.0, 10, 90, -5.0, 91.0, null, "x", -90.0]),
                        "az": pick<Object?>(r, [0, 359.5, 360.0, 361, -1.0, null]),
                        "cn0": pick<Object?>(r, [35.0, 0, 99, 100.0, null, 41]),
                        "used": pick<Object?>(r, [true, false, null, 1]),
                        if (on("sigs", 3))
                          "sigs": pick<Object?>(r, [
                            [
                              [1, 40.0],
                              [8, 35]
                            ],
                            [
                              [8, 35.5],
                              [1, 40],
                              [1, 41.0],
                              [16, 3.0],
                              [0, 3.0],
                              [2.0, 3.0],
                              [3, 100.0],
                              [4],
                              "x"
                            ],
                            [
                              for (var g = 15; g > 3; g--) [g, g * 2.0]
                            ],
                            "x",
                            null
                          ]),
                      }
            ];
    }
    if (on("used_prns", 5)) {
      ev["used_prns"] = pick<Object?>(r, [
        {
          "GP": [5, 2, 2, 9],
          "GL": [70]
        },
        {
          "GL": [70, 0, 1000, 3.0, "4"],
          "GP": [],
          "XX": [1],
          "GA": "x"
        },
        {
          "GP": [for (var p = 80; p > 0; p--) p]
        },
        {},
        [],
        null,
        "x"
      ]);
    }
    if (on("by_sys", 5)) {
      ev["pos_by_sys"] = pick<Object?>(r, [
        {
          "GN": [lat, lon],
          "GP": [lat + 1e-5, lon]
        },
        {
          "GP": [lat, lon],
          "GL": [91.0, lon],
          "GA": [lat],
          "GNX": [lat, lon],
          "G": [lat, lon],
          "GB": [48, 11],
          "GQ": "x",
          "GI": [lat, 180.0]
        },
        {},
        null,
        "x",
        [1, 2]
      ]);
    }
    out.add(ViewInput("event", ev, now));
  }
  return out;
}

void main() {
  final skip = {for (final s in _skip.split(",")) if (s.isNotEmpty) s};
  for (var seed = 1; seed <= _seeds; seed++) {
    test('p3 fuzz seed $seed', () {
      final ins = fuzz(seed, skip);
      final outs = viewReplay(ins);
      expect(outs.length, ins.length);
      if (_out.isNotEmpty) {
        Directory(_out).createSync(recursive: true);
        File("$_out/fuzz_$seed.ndjson.gz")
            .writeAsBytesSync(GZipCodec(level: 6).encode(utf8.encode("${[for (var i = 0; i < ins.length; i++) viewLine(ins[i], outs[i])].join("\n")}\n")));
      }
    });
  }
}
