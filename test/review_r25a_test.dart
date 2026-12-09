// Review round R25, reviewer A: the R24-A interval rules re-read (fixBreakFor, satsStaleFor,
// noRmcStaleFor, SendState.shownStale, the clock seam) against a fix that comes and goes and
// a receiver whose rate changes mid-session (test/support/r25a_drive.dart, the real App).
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:bluetooth_gnss/session_plot.dart';
import 'package:bluetooth_gnss/trip_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/r22a_drive.dart';
import 'support/r25a_drive.dart';

const _dump = String.fromEnvironment('R25A_DUMP');

Map<String, dynamic> _fix(int i, int tMs) =>
    {"ANY_rmc_ts": tMs, "lat": 10 + i * 0.0001, "lon": 100.0, "speed_m_s": 11.0, "accuracy_h_m": 3.0, "status": "Active"};
Map<String, dynamic> _void(int tMs) => {"ANY_rmc_ts": tMs, "lat": 10.0, "lon": 100.0, "status": "Invalid"};

void main() {
  // R25-A1: the gap between two fixes was taken as the receiver's interval also when void
  // RMC epochs came between them. Fixes 8 s apart (a 1 Hz receiver whose fix comes and goes)
  // made 17 s the gap limit from the third on: the map drew a line and the Trip counted
  // distance and moving time over the stretches without a fix.
  test('R25-A1 epochs without a fix between two fixes are not the receiver interval (track, Trip)', () {
    sessionPlotReset();
    addTearDown(sessionPlotReset);
    var t = 1000000, i = 0;
    for (var k = 0; k < 10; k++, t += 1000, i++) {
      sessionPlotFeed(_fix(i, t));
    }
    final d0 = tripFigures(sessionTrip).distanceM, m0 = tripFigures(sessionTrip).movingMs;
    expect(d0, greaterThan(80));
    for (var k = 0; k < 5; k++) {
      for (var v = 0; v < 7; v++, t += 1000, i++) {
        sessionPlotFeed(_void(t));
      }
      sessionPlotFeed(_fix(i, t));
      t += 1000;
      i++;
      expect(sessionTrack.pts.last.newSeg, isTrue, reason: "island $k: a line over 7 s without a fix");
      expect(tripFigures(sessionTrip).distanceM, d0, reason: "island $k: distance over 7 s without a fix");
      expect(tripFigures(sessionTrip).movingMs, m0, reason: "island $k");
    }
  });

  test('R25-A1 negative: a slow receiver without void epochs keeps its interval (R24-A1)', () {
    sessionPlotReset();
    addTearDown(sessionPlotReset);
    for (var k = 0; k < 8; k++) {
      sessionPlotFeed(_fix(k * 10, 1000000 + k * 10000));
    }
    expect(trackSegments(sessionTrack.pts).last.length, 7);
    expect(tripFigures(sessionTrip).distanceM, greaterThan(500));
    // a slow receiver that reports no fix once (its own void epoch) and goes on: the steps
    // after it are its interval again from the second one
    sessionPlotFeed(_void(1000000 + 80000));
    for (var k = 9; k < 13; k++) {
      sessionPlotFeed(_fix(k * 10, 1000000 + k * 10000));
    }
    expect(sessionTrack.pts.last.newSeg, isFalse);
    // garbage never throws
    sessionPlotFeed({"status": "Invalid"});
    sessionPlotFeed({"ANY_rmc_ts": "x", "status": "Invalid"});
    sessionPlotFeed({});
    // a void epoch before any fix, and twice: the first fix is a start as before
    final tk = TrackState();
    trackNoFix(tk);
    trackNoFix(tk);
    expect(trackAdd(tk, 1, 1, 5000), isTrue);
    expect(tk.pts.single.newSeg, isTrue);
    expect(trackAdd(tk, 1.001, 1, 6000), isTrue);
    expect(tk.pts.last.newSeg, isFalse);
    final tp = TripState();
    tripNoFix(tp);
    tripStep(tp, 5000, 1, 1, speed: 11);
    tripStep(tp, 6000, 1.001, 1, speed: 11);
    expect(tripFigures(tp).distanceM, closeTo(111.2, 1));
  });

  for (final variant in r25aVariants) {
    for (final (lang, scale) in [(langEn, 1.0), (langJa, 1.5)]) {
      testWidgets('R25-A $variant: every state true on screen ($lang, text $scale)', (tester) async {
        tester.view.physicalSize = const Size(360, 640);
        tester.view.devicePixelRatio = 1.0;
        tester.platformDispatcher.textScaleFactorTestValue = scale;
        addTearDown(tester.view.reset);
        addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
        final d = R22aDrive(tester, lang, dumpDir: _dump.isEmpty ? null : "$_dump/$variant");
        await r25aDrive(d, variant);
        expect(d.problems, isEmpty, reason: d.problems.join("\n"));
      });
    }
  }
}
