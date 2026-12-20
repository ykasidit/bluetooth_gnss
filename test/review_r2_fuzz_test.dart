// Review round 2 (Fable): a second differential fuzz of the view state, with the values round 1's
// generator never drew (blanks Dart trims, 64-bit edges, zero signs, list / map params, caps met
// by entries that do not count, boundary gaps). With --dart-define=R2_FUZZ_OUT=/abs/dir the inputs
// and Dart's snapshots are written as vector files for the engine's replay
// (P3_FUZZ_DIR=<dir> cargo test p3_fuzz_dir). Scratch tool: findings are named cases elsewhere.
import 'dart:convert';
import 'dart:io';
import 'dart:math';

import 'package:flutter_test/flutter_test.dart';

import 'support/view_recorder.dart';

const _out = String.fromEnvironment('R2_FUZZ_OUT');
const _seeds = int.fromEnvironment('R2_FUZZ_SEEDS', defaultValue: 12);
const _n = int.fromEnvironment('R2_FUZZ_N', defaultValue: 2500);
const _skip = String.fromEnvironment('R2_FUZZ_SKIP');

T pick<T>(Random r, List<T> l) => l[r.nextInt(l.length)];

const maxI = 9223372036854775807;
const minI = -9223372036854775808;

List<ViewInput> fuzz(int seed, Set<String> skip) {
  final r = Random(seed * 7919);
  var now = viewBase;
  var rx = viewBase - 5000;
  var lat = 48.1, lon = 11.5;
  final out = <ViewInput>[];
  var gga = 0, rmc = 0;
  bool on(String f, [int oneIn = 4]) => !skip.contains(f) && r.nextInt(oneIn) == 0;
  final bom = !skip.contains("bom");
  final numStrings = <Object?>[
    "4", " 4", "4 ", "\t4\n", "\u00A04", "\u30004\u2003", "\u180E4", "\u200B4", "\u001C4", if (bom) "\uFEFF4", if (bom) "4\uFEFF", "+4", "-0", "0x4", "0X4", "+0x4", "-0x4",
    "0x0000000000000000000004", "00000000000000000000000000004", "0xFFFFFFFFFFFFFFFC", "9223372036854775807", "-9223372036854775808", "9223372036854775808",
    "4.", ".4e1", "4e0", "4.e0", "4.0", "40e-1", "+.4e1", "0.4E1", "4e", "Infinity", "NaN", "-Infinity", "inf", "nan", "infinity", "1e400", "4d", "4,0", "4_0", "+ 4", "", " ", "0x", "x",
    "rtK", "RT\u212A", "RTK ", " rtk", "FLOATRTK", "FloatRtk", "Dgps", "PPS", "pps\u0000", "ESTIMATED", if (!skip.contains("dot_i")) "\u0130nvalid", "GPS",
  ];
  final oddVals = <Object?>[
    1, 1.0, "1", true, false, null, [1], [1], {"a": 1}, {"a": 1}, 9007199254740993, 9007199254740992.0, 9007199254740992, -0.0, 0, 0.0, "", 1e100, 1e22, maxI, minI, 9.223372036854776e18, -9.223372036854776e18,
    5e-324, 1.0000000000000002, [], {}, [null], "\u00e9", 0.1, 3, 3.0, 3.5,
  ];
  for (var i = 0; i < _n; i++) {
    now += pick(r, [0, 1, 50, 100, 100, 100, 999, 1000, 1000, 1001, 2000, 2999, 3000, 3001, 4999, 5000, 5001, 9999, 10000, 10001, 12000, 14500, 15000, 15001, 30000, 30001, 31000, 60999, 61000, 61001]);
    if (on("now_back", 60)) {
      now -= pick(r, [1, 500, 20000]);
    }
    final k = r.nextInt(100);
    if (k < 12) {
      out.add(ViewInput("tick", null, on("tick_odd", 40) ? pick(r, [0, -1, now - 100000, now + 100000, if (!skip.contains("now_ext")) maxI, if (!skip.contains("now_ext")) minI]) : now));
      continue;
    }
    if (k < 14) {
      out.add(ViewInput("reset_status", null, 0));
      continue;
    }
    if (k < 15) {
      out.add(ViewInput("reset_plot", null, 0));
      continue;
    }
    if (k < 16) {
      out.add(ViewInput(pick(r, ["clear_track", "clear_samples"]), null, 0));
      continue;
    }
    rx += pick(r, [0, 0, 100, 100, 999, 1000, 1000, 1000, 1001, 2500, 5000, 5001, 10000, 14500, 30000, 30001, 31000, 61000, 61001]);
    if (on("rx_jump", 80)) {
      rx += pick(r, [-1, -3000, -86400000 * 3, 86400000, 86400001, 86400000 * 2, 86400000 * 400]);
    }
    lat += pick(r, [0.0, 0.0, 1e-6, 5e-6, 9e-6, 1e-5, 1e-4, 2.3e-4, -1e-5, 1e-3]);
    lon += pick(r, [0.0, 1e-6, 1e-5, 1e-4, -1e-5]);
    final ev = <String, dynamic>{};
    final kind = r.nextInt(20);
    if (kind == 0) {
      gga++;
      ev["gga_only"] = pick<Object?>(r, [true, true, false, 1, "true"]);
      ev["GP_GGA_count"] = gga;
      if (on("pvt_off", 3)) {
        ev["pvt_off"] = pick<Object?>(r, ["ubx_only", "racebox", "", 5, true, null, [1]]);
      }
      if (on("gga_only_rmc", 5)) {
        ev["GP_RMC_count"] = pick<Object?>(r, [0, 0, rmc, 0.0, -1, "0"]);
      }
      if (on("gga_only_pos", 5)) {
        ev["lat"] = lat;
        ev["lon"] = lon;
      }
      if (on("gga_only_used", 5)) {
        ev["used_prns"] = {
          "GP": [1, 2]
        };
      }
      out.add(ViewInput("event", ev, now));
      continue;
    }
    gga++;
    rmc++;
    ev["GP_GGA_count"] = gga;
    ev["GP_RMC_count"] = rmc;
    if (on("counts")) {
      ev[pick(r, ["GN_GGA_count", "_GGA_count", "ALL_GGA_count", "x_GGA_count_", "GGA_count", "\u00e9_GGA_count"])] = pick<Object?>(r, [0, 3, 3.0, "3", null, -5, maxI, minI, true]);
      ev[pick(r, ["GN_RMC_count", "_RMC_count", "ALL_RMC_count"])] = pick<Object?>(r, [0, 2, 2.5, -rmc, maxI, null]);
      ev[pick(r, ["GP_GSV_count", "_GSV_count", "GL_GSV_count"])] = pick<Object?>(r, [0, 0, 1, 1.0, -1, "1", true]);
    }
    if (on("odd_param", 3)) {
      ev[pick(r, ["odd_a", "odd_b", "hdop", "rx_model", "ALL_GGA_count", "ALL_RMC_count", "rx_rate_hz", "rx_bytes_per_s", "", "\u{1F600}"])] = pick(r, oddVals);
    }
    if (kind == 1) {
      ev["status"] = "Invalid";
      if (on("void_pos", 2)) {
        ev["lat"] = lat;
        ev["lon"] = lon;
      }
      if (on("void_ts", 3)) {
        ev["ANY_rmc_ts"] = rx;
      }
      if (on("void_mock", 3)) {
        ev["mock_location_set_ts"] = pick<Object?>(r, [0, rx, -1, null]);
        ev["mock_location_system_ts"] = pick<Object?>(r, [now, now - 50, null, 0]);
        ev["mock_held"] = pick<Object?>(r, [true, false]);
        ev["mock_hold_kmh"] = pick<Object?>(r, [3, 5, "2"]);
      }
      if (on("void_local", 6)) {
        ev[pick(r, ["mock_send_off", "mock_demo_not_sent"])] = true;
      }
    } else {
      ev["status"] = pick<Object?>(r, ["Valid", "Valid", "Valid", null, 1, "invalid", "Invalid ", true]);
      ev["lat"] = on("lat_odd", 12) ? pick<Object?>(r, [48, 0.0, -0.0, 0, 90.0, 90, 90.00000000000001, -90.0, null, "48.1", 1e308, -1e308, 5e-324, [48.1], true]) : lat;
      ev["lon"] = on("lon_odd", 12) ? pick<Object?>(r, [11, 0.0, -0.0, 0, 180.0, -180.0, 180, 180.00000000000003, 179.99999, -179.99999, null, 1e308, 5e-324]) : lon;
      ev["ANY_rmc_ts"] = on("ts_odd", 10)
          ? pick<Object?>(r, [-1, 0, 1, rx.toDouble(), null, rx - 86400000 * 365 * 20, if (!skip.contains("ts_ext")) maxI, if (!skip.contains("ts_ext")) minI, if (!skip.contains("ts_ext")) maxI - 1000, 9007199254740993, 9007199254740992, "5", true, now, now + 1])
          : rx;
      final mode = r.nextInt(12);
      if (mode == 0) {
        ev[pick(r, ["mock_send_off", "mock_demo_not_sent"])] = pick<Object?>(r, [true, true, 1, "true", false]);
        if (r.nextBool()) {
          ev["mock_location_set_ts"] = pick<Object?>(r, [0, rx, -1, 0.0, null]);
        }
        if (r.nextBool()) {
          ev["mock_location_system_ts"] = pick<Object?>(r, [now - r.nextInt(300), now, 0, -1, now + 5000, if (!skip.contains("ts_ext")) minI, if (!skip.contains("ts_ext")) maxI, now.toDouble()]);
        }
        if (r.nextInt(4) == 0) {
          ev["mock_send_off"] = true;
          ev["mock_demo_not_sent"] = true;
        }
      } else if (mode == 1) {
        ev["mock_location_set_ts"] = pick<Object?>(r, [0, 0, -1, 0.0, minI, "0"]);
        if (r.nextBool()) {
          ev["mock_location_system_ts"] = pick<Object?>(r, [now, now - 10, 0]);
        }
      } else if (mode == 2) {
        // no mock keys at all
      } else {
        ev["mock_location_set_ts"] = on("set_odd", 20) ? pick<Object?>(r, [1, now, now + 100000, if (!skip.contains("ts_ext")) maxI, if (!skip.contains("ts_ext")) minI, -5]) : rx;
        if (!on("no_sys", 20)) {
          ev["mock_location_system_ts"] = on("sys_odd", 20) ? pick<Object?>(r, [0, -1, now + 2999, now + 3000, now + 100000, if (!skip.contains("ts_ext")) minI, if (!skip.contains("ts_ext")) maxI, now.toDouble(), "x", now - 2999, now - 3000, now - 3001]) : now - r.nextInt(200);
        }
      }
      if (on("held", 6)) {
        ev["mock_held"] = pick<Object?>(r, [true, true, true, false, 1, "true", null]);
        ev["mock_hold_kmh"] = on("hold_str", 2)
            ? pick(r, numStrings).toString().replaceAll("4", pick(r, ["5", "3", "4", "1"]))
            : pick<Object?>(r, [0, 1, 2, 3, 5, 4, 5.0, 4.999999999999999, 5.000000000000001, 2.5, -0.0, -1, true, false, [5], {"k": 5}, null, maxI, 1e308, 5e-324, 3.0]);
      }
      if (!on("no_base", 8)) {
        ev["mock_location_base_lat"] = on("base_odd", 15) ? pick<Object?>(r, [48, null, 0.0, "x", 91.0, -0.0, 1e308, 90]) : lat;
        ev["mock_location_base_lon"] = on("base_odd", 15) ? pick<Object?>(r, [11, null, 0.0, 181.0, -0.0, -180]) : lon;
        final off = pick(r, [0.0, 0.0, 0.0, 1e-4, -0.0, 5e-324]);
        ev["mock_location_set_lat"] = on("set_ll_odd", 20) ? pick<Object?>(r, [48, null, "x", 1e308, -1e308]) : lat + off;
        ev["mock_location_set_lon"] = on("set_ll_odd", 20) ? pick<Object?>(r, [11, null, 1e308]) : lon + off;
        if (off != 0 && ev["lat"] is double) {
          ev["lat"] = lat + off;
          ev["lon"] = lon + off;
        }
        if (on("datum", 8)) {
          ev["mock_datum"] = pick<Object?>(r, ["etrf2000", "", 1, false, 0, [], null]);
          ev["mock_location_set_lat"] = lat + off + 3e-6;
        }
      }
      if (on("alt", 2)) {
        ev[pick(r, ["alt", "mock_location_base_alt"])] = pick<Object?>(r, [100.0, 104.5, 130, 99.0, 70.25, null, "5", 103.0, 103.00000000000001, 97.0, 96.99, -0.0, 0, 1e15, -1e15, 123.5, 120.0, 143.5]);
      }
      if (on("speed", 2)) {
        ev["speed_m_s"] = pick<Object?>(r, [0.0, -0.0, 0.4, 0.5, 0.5000000000000001, 0.6, 3.5, 30, 500.0, 500, 500.00000000000006, 600.0, -1.0, null, "3", 5e-324, 0]);
      }
      if (on("acc", 3)) {
        ev[pick(r, ["accuracy_h_m", "mock_location_set_accuracy", "accuracy_v_m"])] = pick<Object?>(r, [0.02, 3.0, 40.0, 0, -0.0, -1.0, 5, 25.0, 25.000000000000004, 1.0, 20, 20.5, 5e-324, 1e308, null, "3", 2.9999999999999996]);
      }
      if (on("fixq", 2)) {
        final key = pick(r, ["ANY_fix_quality", "fix_quality"]);
        ev[key] = on("fixq_str", 2) ? pick(r, numStrings) : pick<Object?>(r, [0, 1, 4, 5, 8, 9, -1, 4.0, 4.5, null, true, [4], maxI, minI, 127, 128, 255, 256, -128, -129]);
        if (on("fixq_both", 4)) {
          ev["ANY_fix_quality"] = pick<Object?>(r, ["", 4.0, null, true, [1], "5", 2]);
          ev["fix_quality"] = pick<Object?>(r, [7, "Rtk", "", null, 1.0]);
        }
      }
      if (on("rate", 3)) {
        ev["rx_rate_hz"] = pick<Object?>(r, [10.0, 1.0, 1, 2, 0.2, 0.1, 0.05, 0.03, 0, -1.0, "1", null, 0.3, 1 / 30, 0.033333333333333326, 0.03333333333333334, 1e-320, 1e308, 4 / 3, 0.8, 0.16, 0.4, 0.3333333333333333, 16.0, maxI, true, [1.0]]);
        if (r.nextBool()) {
          ev["rx_bytes_per_s"] = pick<Object?>(r, [1234, 12.5, null, "", 0]);
        }
      } else if (on("bytes_only", 12)) {
        ev["rx_bytes_per_s"] = pick<Object?>(r, [1234, null, "", 0, false]);
      }
      if (on("absent", 4)) {
        ev[pick(r, ["hdop", "ANY_alt", "gst_rms", "diff_age_s", "rx_model", "logfile_paused", "vdop", "gnss_week_rollover", "accuracy_h_src"])] = pick(r, oddVals);
      }
      if (on("other_kind", 20)) {
        ev.remove("lat");
        ev[pick(r, ["fix_status", "pvt_source"])] = pick<Object?>(r, [1, "nav_pvt", null]);
      }
      if (on("no_lat", 40)) {
        ev.remove("lat");
      }
    }
    if (on("sats", 4)) {
      final n = pick(r, [0, 1, 5, 12, 31, 32, 33, 40, 63, 64, 65, 70, 140]);
      ev["sats"] = on("sats_odd", 15)
          ? pick<Object?>(r, [null, "x", {}, 5, true, []])
          : [
              for (var s = 0; s < n; s++)
                on("sat_odd", 4)
                    ? pick<Object?>(r, [
                        null, 5, [], {"sys": "GP"}, {"sys": "XX", "prn": 3}, {"sys": "gp", "prn": 3}, {"sys": "GP ", "prn": 3}, {"sys": "GP", "prn": 0}, {"sys": "GP", "prn": 1000}, {"sys": "GP", "prn": 999}, {"sys": "GP", "prn": 7.0},
                        {"sys": 5, "prn": 7}, {"sys": "GP", "prn": maxI}, {"sys": "GP", "prn": minI}, {"sys": "GI", "prn": 1, "el": 90, "az": 360, "cn0": 99}, {"sys": "GI", "prn": 2, "el": -90, "az": -0.0, "cn0": -0.0},
                        {"sys": "GQ", "prn": 3, "el": 90.00000000000001, "az": 360.00000000000006, "cn0": 99.00000000000001}, {"sys": "GQ", "prn": 4, "el": 1e308, "az": 5e-324, "cn0": "9"},
                        {"sys": "GA", "prn": 1 + r.nextInt(3), "used": "true"}, {"sys": "GB", "prn": 1 + r.nextInt(3), "used": true, "sigs": [[1, 0], [1, 5], [15, 99], [15, 98.0], [16, 1], [0, 1], [2, 99.00000000000001], [3, -0.0], [maxI, 1.0], [4, null], [5, "x"], [6, 1, 2], [7], [8, 8.0], [9, 9.0], [10, 10.0], [11, 11.0], [12, 12.0], [13, 13.0], [14, 14.0]]},
                        {"sys": "GB", "prn": 9, "sigs": [[9, 1.0], [8, 1.0], "x", null, [1.0, 1.0], [7, 1.0], [6, 1.0], [5, 1.0], [4, 1.0], [3, 1.0], [2, 1.0], [1, 77.0], [10, 1.0]]},
                        {"sys": "GB", "prn": 10, "sigs": {"1": 5}},
                      ])
                    : {
                        "sys": pick(r, ["GP", "GP", "GL", "GA", "GB", "GQ", "GI"]),
                        "prn": 1 + r.nextInt(n > 64 ? 60 : 200),
                        "el": pick<Object?>(r, [45.0, 10, 90, -5.0, 91.0, null, "x", -90.0, -0.0]),
                        "az": pick<Object?>(r, [0, 359.5, 360.0, 361, -1.0, null, -0.0]),
                        "cn0": pick<Object?>(r, [35.0, 0, 99, 100.0, null, 41, -0.0]),
                        "used": pick<Object?>(r, [true, false, null, 1]),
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
          "GL": [70, 0, 1000, 3.0, "4", 999, maxI, minI, -3, true, null, [1]],
          "GP": [],
          "XX": [1],
          "GA": "x",
          "GB": {"1": 1},
          "gi": [4],
          "GI": [7, 7, 7]
        },
        {
          // the cap met by repeats and entries that do not count
          "GP": [for (var p = 0; p < 200; p++) p % 3 == 0 ? 0 : (p % 5 == 0 ? 7 : 300 - p)],
          "GQ": [for (var p = 80; p > 0; p--) p]
        },
        {
          "GI": [1],
          "GQ": [2],
          "GB": [3],
          "GA": [4],
          "GL": [5],
          "GP": [6]
        },
        {},
        [],
        null,
        "x",
        5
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
          "GI": [lat, 180.0],
          "": [lat, lon],
          "\u{1F600}": [lat, lon],
          "\u00e9\u00e9": [90, -180],
          "e\u0301": [-90.0, 180],
          "\u{1F600}x": [lat, lon],
          "zz": [89.99999, 179.99999],
          "ab": [lat, lon, 1.0],
          "cd": [[lat], lon],
          "ef": [null, lon],
          "gh": {"0": lat, "1": lon},
          "ij": [-0.0, -0.0],
          "kl": [5e-324, 1e308]
        },
        {"GP": [0, 0]},
        {},
        null,
        "x",
        [1, 2],
        true
      ]);
    }
    out.add(ViewInput("event", ev, now));
  }
  return out;
}

void main() {
  final skip = {for (final s in _skip.split(",")) if (s.isNotEmpty) s};
  for (var seed = 1; seed <= _seeds; seed++) {
    test('r2 fuzz seed $seed', () {
      final ins = fuzz(seed, skip);
      final outs = viewReplay(ins);
      expect(outs.length, ins.length);
      if (_out.isNotEmpty) {
        Directory(_out).createSync(recursive: true);
        File("$_out/r2fuzz_$seed.ndjson.gz")
            .writeAsBytesSync(GZipCodec(level: 6).encode(utf8.encode("${[for (var i = 0; i < ins.length; i++) viewLine(ins[i], outs[i])].join("\n")}\n")));
      }
    });
  }
}
