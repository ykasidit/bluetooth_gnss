// Review round 2 (Fable, docs/phase3_spec.md "After the review"): inputs neither the drives nor
// round 1's cases carry, found by test/review_r2_fuzz_test.dart. The files in test/vectors/view/
// hold what the Dart code gives (so these tests pass); the engine replays copies of them
// (clearevo_online_tools rust/engine/src/review_r2_view_tests.rs) and this repo's glue replays
// the folder (rust/src/view_vectors_tests.rs): both fail on them today.
// Write the files again: flutter test test/review_r2_view_test.dart --dart-define=R2_WRITE=true
import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

import 'support/view_recorder.dart';

const _write = bool.fromEnvironment('R2_WRITE');
const _dir = "test/vectors/view";
const _t0 = viewBase;

Map<String, dynamic> _fix(int i, Map<String, dynamic> more) => {
      "status": "Valid",
      "lat": 48.1 + i * 1e-4,
      "lon": 11.5,
      "ANY_rmc_ts": _t0 + i * 1000,
      "mock_location_set_ts": _t0 + i * 1000,
      "mock_location_system_ts": _t0 + i * 1000,
      "GP_GGA_count": i + 1,
      "GP_RMC_count": i + 1,
      ...more,
    };

ViewInput _ev(int i, Map<String, dynamic> more) => ViewInput("event", _fix(i, more), _t0 + i * 1000 + 20);

Map<String, List<ViewInput>> _cases() => {
      // R2-V1: the blanks int.tryParse / num.tryParse take around a number include U+FEFF (the
      // byte order mark; Dart's whitespace list has it, Unicode's White_Space - Rust's trim() -
      // does not). The fix quality text "<BOM>4" is 4 (RTK) in Dart, the hold speed "<BOM>5" is 5.
      "r2_1_bom_blank": [
        _ev(0, {"fix_quality": "\uFEFF4"}),
        _ev(1, {"ANY_fix_quality": "5\uFEFF"}),
        _ev(2, {"fix_quality": " \uFEFF 2\uFEFF\n"}),
        _ev(3, {"mock_held": true, "mock_hold_kmh": "\uFEFF5"}),
        _ev(4, {"mock_held": true, "mock_hold_kmh": "3.0\uFEFF"}),
        // the blanks both take, and the look-alikes neither takes
        _ev(5, {"fix_quality": "\u00A04\u3000"}),
        _ev(6, {"fix_quality": "\u180E4"}),
        _ev(7, {"fix_quality": "\u200B4"}),
      ],
      // R2-V2: a fix type by name is matched in lower case, and Dart's toLowerCase maps each
      // code point to one (U+0130, the dotted capital I, becomes "i"); Rust's to_lowercase gives
      // "i" + U+0307. "\u0130nvalid" is fix 0 in Dart.
      "r2_2_fix_name_dotted_i": [
        _ev(0, {"fix_quality": "\u0130nvalid"}),
        _ev(1, {"ANY_fix_quality": "S\u0130MULAT\u0130ON"}),
        _ev(2, {"fix_quality": "RT\u212A"}), // the Kelvin sign lowers to k in both
      ],
    };

void main() {
  for (final e in _cases().entries) {
    test('r2 review vector ${e.key}: Dart gives what the file holds', () {
      final outs = viewReplay(e.value);
      final lines = [for (var i = 0; i < outs.length; i++) viewLine(e.value[i], outs[i])];
      final f = File("$_dir/${e.key}.ndjson.gz");
      if (_write) {
        f.writeAsBytesSync(GZipCodec(level: 9).encode(utf8.encode("${lines.join("\n")}\n")));
      }
      final had = const LineSplitter().convert(utf8.decode(GZipCodec().decode(f.readAsBytesSync())));
      expect(had.length, lines.length);
      for (var i = 0; i < lines.length; i++) {
        expect(had[i] == lines[i], isTrue, reason: "${e.key} line ${i + 1}");
      }
    });
  }
}
