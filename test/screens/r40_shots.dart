// Review round R40 screenshots: the Signal levels and Sky view sections of a receiver that
// sends fixes but no GSV, and after its GSV starts (test/support/r40_drive.dart, the run the
// regression test checks), English and Japanese, 360x640, text 1.0 and 1.5.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/l10n.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/r22a_drive.dart';
import '../support/r40_drive.dart';
import 'wp10_shots.dart' show loadCjkFont;

Future<void> r40Shots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.view.reset);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final problems = <String>[];
  for (final lang in [langEn, langJa]) {
    for (final scale in [1.0, 1.5]) {
      tester.view.physicalSize = const Size(720, 1280);
      tester.view.devicePixelRatio = 2;
      tester.platformDispatcher.textScaleFactorTestValue = scale;
      final d = R22aDrive(tester, lang, shot: (step) async {
        // the sections are below the first screen: bring the one the step is about into view
        for (final key in const ["no_gsv_signals", "no_gsv_sky"]) {
          final f = find.byKey(ValueKey(key));
          if (f.evaluate().isEmpty) {
            continue;
          }
          await tester.ensureVisible(f);
          await tester.pump(const Duration(milliseconds: 300));
          await _png(tester, "$outDir/r40_${lang}_${scale}_${step}_$key.png");
        }
        if (step.contains("gsv_started")) {
          await tester.ensureVisible(find.byType(SignalBars));
          await tester.pump(const Duration(milliseconds: 300));
          await _png(tester, "$outDir/r40_${lang}_${scale}_$step.png");
        }
      });
      await r40Drive(d);
      problems.addAll(d.problems);
      await tester.pumpWidget(const SizedBox());
    }
  }
  expect(problems, isEmpty, reason: problems.join("\n"));
}

Future<void> _png(WidgetTester tester, String path) async {
  final el = find.byKey(rootKey).evaluate().single;
  await tester.runAsync(() async {
    final img = await captureImage(el);
    final bd = await img.toByteData(format: ui.ImageByteFormat.png);
    File(path).writeAsBytesSync(bd!.buffer.asUint8List());
    img.dispose();
  });
}
