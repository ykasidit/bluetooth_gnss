// Review round R30, reviewer A: R29-A's phone-clock fallback re-read (fixTimeStep), and the
// R29-A known items on the screen. Cells in support/r27a_table.dart.
// R30-A1: the fallback switched between two clocks: a receiver whose time stood (or had no
// date) put the phone's clock after its own stamp, so Trip "Session time" and the scatter
// samples' span jumped by the difference (years for an old stamp), and the samples were
// dropped and the line cut when its time moved again behind the phone's clock.
// R30-A2: a receiver whose date changes by years between two fixes on time: the same jump.
// R30-A3: a time field in whole seconds at several fixes a second: each repeated time moved
// the Trip anchor without counting its step (a tenth of the distance at 10 Hz).
// R30-A4: epochs without a fix, then GGA without RMC: "Waiting for data from the receiver".
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:bluetooth_gnss/trip_logic.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/r27a_table.dart';

void main() {
  for (final row in ["time_stuck", "no_date"]) {
    for (final everyMs in r27aRates) {
      testWidgets('R30-A1 table: $row, one epoch every $everyMs ms (en)', (tester) => r27aCell(tester, row, everyMs, langEn));
    }
  }
  for (final everyMs in [100, 1000, 10000]) {
    testWidgets('R30-A2 table: date_jump, one epoch every $everyMs ms (en)', (tester) => r27aCell(tester, "date_jump", everyMs, langEn));
  }
  for (final everyMs in [100, 200, 1000]) {
    testWidgets('R30-A3 table: whole_second, one epoch every $everyMs ms (en)', (tester) => r27aCell(tester, "whole_second", everyMs, langEn));
  }
  for (final everyMs in r27aRates) {
    testWidgets('R30-A4 table: void_then_gga, one epoch every $everyMs ms (en)', (tester) => r27aCell(tester, "void_then_gga", everyMs, langEn));
  }
  testWidgets("R30-A4 table: void_then_gga, one epoch every 1000 ms (ja, text 1.5, the app's own 2 s check)",
      (tester) => r27aCell(tester, "void_then_gga", 1000, langJa, text: 1.5, appTick: true));

  test('R30-A1/A2 fixClockStep: one timeline, whichever clock orders the fixes', () {
    const now = 1800000000000;
    // a moving receiver time is the timeline, exactly (bursts and gaps included)
    var c = FixClock();
    for (final (ts, at) in [(777000, 0), (777100, 100), (777200, 100), (777300, 100), (1377300, 600100), (1377400, 600200)]) {
      expect(fixClockStep(c, ts, now + at), ts);
    }
    // time going back is still time going back (a receiver reset, a DEMO replay's loop)
    expect(fixClockStep(c, 5000, now + 600300), 5000);
    // a gap in the receiver's time the phone's clock did not see (a DEMO file's gap, replayed
    // at one epoch a second) stays a gap, up to a day
    expect(fixClockStep(c, 5000 + fixTimeJumpMs, now + 601300), 5000 + fixTimeJumpMs);
    // a date change: more than that ahead of the phone's clock - the timeline goes on by the phone's
    c = FixClock();
    expect(fixClockStep(c, 777000, now), 777000);
    expect(fixClockStep(c, 778000, now + 1000), 778000);
    const far = 778000 + 5 * 365 * 86400000;
    expect(fixClockStep(c, far, now + 2000), 779000);
    expect(fixClockStep(c, far + 1000, now + 3000), 780000);
    expect(fixClockStep(c, far + 31000, now + 33000), 810000); // its own steps count again
    // a time that stands: itself for fixTimeStuckMs, then on by the phone's clock from when it was first seen
    c = FixClock();
    expect(fixClockStep(c, 500000, now), 500000);
    expect(fixClockStep(c, 500000, now + 1000), 500000);
    expect(fixClockStep(c, 500000, now + 2999), 500000);
    expect(fixClockStep(c, 500000, now + 3000), 503000);
    expect(fixClockStep(c, 500000, now + 4000), 504000);
    expect(fixClockStep(c, 500000, now + 4000), 504000); // two events in one millisecond: one time
    // it moves again: on from there, never back and never the difference of the two clocks
    expect(fixClockStep(c, 500100, now + 5000), 505000);
    expect(fixClockStep(c, 501100, now + 6000), 506000);
    expect(fixClockStep(c, 501100, now + 7000), 506000);
    expect(fixClockStep(c, 501100, now + 9000), 509000); // stands again
    // no date (-1): the phone's clock; a date that arrives goes on from it
    c = FixClock();
    expect(fixClockStep(c, -1, now), now);
    expect(fixClockStep(c, -1, now + 100), now + 100);
    expect(fixClockStep(c, now - 86400000, now + 200), now + 200);
    expect(fixClockStep(c, now - 86400000 + 100, now + 300), now + 300);
    expect(fixClockStep(c, 0, now + 400), now + 400);
    // the phone's clock set back while it is the clock: time goes back, never a throw
    expect(fixClockStep(c, 0, now - 5000), lessThan(now + 400));
    // and set back at a switch: no step back from it
    c = FixClock();
    expect(fixClockStep(c, 500000, now), 500000);
    expect(fixClockStep(c, -1, now - 99999), 500000);
  });

  test('R30-A3 tripStep: fixes that repeat a time are one epoch', () {
    // 10 Hz along a meridian at 10 m/s, the time in whole seconds
    final s = TripState();
    const mPerDeg = 111194.93;
    for (var i = 0; i < 600; i++) {
      tripStep(s, 1000000 + i ~/ 10 * 1000, 10 + i * 1.0 / mPerDeg, 100, speed: 10, accH: 1);
    }
    final f = tripFigures(s);
    expect(f.distanceM, inInclusiveRange(585, 600));
    expect(f.sessionMs, 59000);
    expect(f.movingMs, 59000);
    expect(f.avgMovingSpeed, closeTo(10, 0.2));
    expect(f.maxSpeed, 10);
    // negative: time going back still restarts (nothing counted over it)
    final d0 = f.distanceM;
    tripStep(s, 900000, 20, 100, speed: 10, accH: 1);
    tripStep(s, 901000, 20 + 10 / mPerDeg, 100, speed: 10, accH: 1);
    expect(tripFigures(s).distanceM, closeTo(d0 + 10, 0.5));
    // garbage never throws or counts
    tripStep(s, 902000, double.nan, 100);
    tripStep(s, 902000, 95, 100);
    expect(tripFigures(s).distanceM, closeTo(d0 + 10, 0.5));
  });
}
