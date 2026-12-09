// Review round R22-A screenshots: every step of the road trip drive (test/support/r22a_drive.dart,
// the same run the regression test checks) in English and Japanese, 360x640, text 1.0.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/l10n.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/r22a_drive.dart';
import 'wp10_shots.dart' show loadCjkFont;

Future<void> r22aShots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.view.reset);
  final problems = <String>[];
  for (final lang in [langEn, langJa]) {
    tester.view.physicalSize = const Size(720, 1280);
    tester.view.devicePixelRatio = 2;
    var n = 0;
    final d = R22aDrive(tester, lang, shot: (step) async {
      final el = find.byKey(rootKey).evaluate().single;
      await tester.runAsync(() async {
        final img = await captureImage(el);
        final bd = await img.toByteData(format: ui.ImageByteFormat.png);
        n++;
        File("$outDir/r22a_${lang}_${n.toString().padLeft(2, '0')}_$step.png").writeAsBytesSync(bd!.buffer.asUint8List());
        img.dispose();
      });
    });
    await d.drive();
    problems.addAll(d.problems);
    await tester.pumpWidget(const SizedBox());
  }
  expect(problems, isEmpty, reason: problems.join("\n"));
}
