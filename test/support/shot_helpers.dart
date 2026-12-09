// Screenshot helpers: reach a widget on a long, lazily built page (Settings) and wait for one
// that appears after real IO.
import 'dart:math';

// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'fake_platform.dart' show expAllOn, settleIo;

// the text size of the shots that are taken at 1.3; --dart-define=SHOT_TEXT=1.5 for a review at 1.5
const shotText = String.fromEnvironment('SHOT_TEXT', defaultValue: '1.3');

/// Scrolls [scrollable] (default: the first Scrollable on screen) until [target] is built, then
/// into view. Moves the scroll position itself, most of a screen at a time, so a drag that lands
/// on a slider, a text field or a nested list cannot stall it; starts from the top once when the
/// end is reached without the target. Bounded: at most [maxSteps] moves.
Future<void> scrollTo(WidgetTester tester, Finder target, {Finder? scrollable, int maxSteps = 300}) async {
  final view = scrollable ?? find.byType(Scrollable).first;
  var fromTop = false;
  for (var i = 0; i < maxSteps && target.evaluate().isEmpty; i++) {
    final p = tester.state<ScrollableState>(view).position;
    if (p.pixels >= p.maxScrollExtent - 0.5) {
      if (fromTop) {
        break;
      }
      fromTop = true;
      p.jumpTo(p.minScrollExtent);
    } else {
      p.jumpTo(min(p.pixels + p.viewportDimension * 0.6, p.maxScrollExtent));
    }
    await tester.pump();
  }
  if (target.evaluate().isEmpty) {
    throw StateError("scrollTo: not found after scrolling the whole list: $target");
  }
  await tester.ensureVisible(target.first);
  await tester.pump();
}

/// Pumps (with real time for IO) until [target] is built; bounded by [rounds].
Future<void> pumpUntilFound(WidgetTester tester, Finder target, {int rounds = 200}) async {
  for (var i = 0; i < rounds && target.evaluate().isEmpty; i++) {
    await settleIo(tester, 1);
  }
  if (target.evaluate().isEmpty) {
    throw StateError("pumpUntilFound: not found after $rounds rounds: $target");
  }
}

/// Removes every experimental switch [expAllOn] set, so later shots in the file start with
/// them off as a user does (initPrefs keeps what earlier shots saved).
Future<void> expPrefsClear(BasePrefService p) async {
  for (final k in expAllOn.keys) {
    await p.remove(k);
  }
}
