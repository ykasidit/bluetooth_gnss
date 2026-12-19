// Phase 3 (docs/phase3_spec.md): the view-state vectors. Without VIEW_VECTORS_WRITE each file in
// test/vectors/view/ is replayed through the Dart code and must give its recorded outputs. With
// VIEW_VECTORS_WRITE=1 the drives run through the real App, the replay of what they fed in must
// equal what the App showed (so nothing reaches that half another way), and the files are written
// (inputs moved to a fixed day, outputs from the replay).
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/l10n.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/r22a_drive.dart';
import 'support/r23a_drive.dart';
import 'support/r24a_drive.dart';
import 'support/r25a_drive.dart';
import 'support/r27a_table.dart';
import 'support/r40_drive.dart';
import 'support/view_recorder.dart';

const _write = bool.fromEnvironment('VIEW_VECTORS_WRITE');
const _dir = "test/vectors/view";

/// Differences between two snapshots; NaN equals NaN, a double equals itself bit for bit.
List<String> viewDiff(Object? want, Object? got, [String path = ""]) {
  if (want is Map && got is Map) {
    final keys = {...want.keys, ...got.keys};
    return [for (final k in keys) ...viewDiff(want[k], got[k], "$path.$k")];
  }
  if (want is List && got is List) {
    if (want.length != got.length) {
      return ["$path: length ${want.length} != ${got.length}"];
    }
    return [for (var i = 0; i < want.length; i++) ...viewDiff(want[i], got[i], "$path[$i]")];
  }
  if (want is double && got is double && want.isNaN && got.isNaN) {
    return const [];
  }
  if (want.runtimeType != got.runtimeType || want != got) {
    return ["$path: want $want (${want.runtimeType}), got $got (${got.runtimeType})"];
  }
  return const [];
}

Future<void> _record(WidgetTester tester, String name, Future<void> Function(WidgetTester) drive) async {
  tester.view.physicalSize = const Size(360, 640);
  tester.view.devicePixelRatio = 1.0;
  addTearDown(tester.view.reset);
  final rec = ViewRecorder()..start();
  try {
    await drive(tester);
  } finally {
    rec.stop();
  }
  expect(rec.inputs, isNotEmpty, reason: "$name fed nothing in");
  final again = viewReplay(rec.inputs);
  for (var i = 0; i < again.length; i++) {
    final d = viewDiff(rec.live[i], again[i]);
    expect(d, isEmpty, reason: "$name input $i (${rec.inputs[i].kind}): the replay differs from the App:\n${d.take(8).join("\n")}");
  }
  final ins = rec.shifted();
  final outs = viewReplay(ins);
  Directory(_dir).createSync(recursive: true);
  File("$_dir/$name.ndjson.gz").writeAsBytesSync(GZipCodec(level: 9).encode(utf8.encode([for (var i = 0; i < ins.length; i++) viewLine(ins[i], outs[i])].join("\n") + "\n")));
}

Future<void> Function(WidgetTester) _d(Future<void> Function(R22aDrive) f) => (t) async {
      final d = R22aDrive(t, langEn);
      await f(d);
      expect(d.problems, isEmpty, reason: d.problems.join("\n"));
    };

void main() {
  if (_write) {
    final drives = <String, Future<void> Function(WidgetTester)>{
      // not r22a's road trip: it ages the app's timers by writing them (satsAtMs -= 60000), which no
      // input can replay; R23-R40 and the R27 table drive the same states by the clock
      for (final v in r23aVariants) "r23a_$v": _d((d) => r23aDrive(d, v)),
      for (final v in r24aVariants) "r24a_$v": _d((d) => r24aDrive(d, v)),
      for (final v in r25aVariants) "r25a_$v": _d((d) => r25aDrive(d, v)),
      "r40_no_gsv": _d(r40Drive),
      for (final row in [...r27aRows, ...r28aRows, ...r29aRows, ...r30aRows, ...r33aRows])
        for (final ms in r27aRates)
          // the rows at the rates their own tests drive (review_r29a / r30a): whole seconds at a
          // slow rate and a slow RMC at 10 Hz are not receivers those rows describe
          if (!(row == "whole_second" && ms >= 5000) && !(row == "rmc_slow_gga" && ms == 100)) "r27a_${row}_$ms": (t) => r27aCell(t, row, ms, langEn),
    };
    for (final e in drives.entries) {
      testWidgets('view vectors: record ${e.key}', (tester) => _record(tester, e.key, e.value));
    }
    return;
  }
  final files = Directory(_dir).existsSync() ? (Directory(_dir).listSync().whereType<File>().where((f) => f.path.endsWith(".ndjson.gz")).toList()..sort((a, b) => a.path.compareTo(b.path))) : <File>[];
  test('view vectors exist', () => expect(files.length, greaterThan(50)));
  for (final f in files) {
    test('view vectors: ${f.uri.pathSegments.last}', () {
      final rows = [for (final l in const LineSplitter().convert(utf8.decode(GZipCodec().decode(f.readAsBytesSync())))) if (l.isNotEmpty) viewParse(l)];
      final got = viewReplay([for (final r in rows) r.$1]);
      for (var i = 0; i < rows.length; i++) {
        final d = viewDiff(rows[i].$2, got[i]);
        expect(d, isEmpty, reason: "line ${i + 1} (${rows[i].$1.kind}):\n${d.take(8).join("\n")}");
      }
    });
  }
}
