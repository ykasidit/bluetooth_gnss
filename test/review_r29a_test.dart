// Review round R29, reviewer A: the R27-A table (support/r27a_table.dart) with rows for
// receivers it lacked.
// Rows: RMC slower than the other sentences (the service's GGA-only notes between two RMC
// epochs must not become "The receiver sends no RMC sentence"), a receiver whose RMC time
// stands still or has no date while its position moves (R29-A1: the map drew no line and
// Trip distance stayed 0), a DEMO replay that stops reaching the screen after epochs without
// a fix (R29-A2: the advice of a session's start, "the DEMO file has no NMEA positions").
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/r27a_table.dart';

void main() {
  for (final everyMs in [5000, 10000]) {
    testWidgets('R29-A table: rmc_slow_gga, one RMC every $everyMs ms (en)', (tester) => r27aCell(tester, "rmc_slow_gga", everyMs, langEn));
    testWidgets("R29-A table: rmc_slow_gga, one RMC every $everyMs ms (ja, text 1.5, the app's own 2 s check)",
        (tester) => r27aCell(tester, "rmc_slow_gga", everyMs, langJa, text: 1.5, appTick: true));
  }
  for (final row in ["time_stuck", "no_date"]) {
    for (final everyMs in r27aRates) {
      testWidgets('R29-A table: $row, one epoch every $everyMs ms (en)', (tester) => r27aCell(tester, row, everyMs, langEn));
    }
    testWidgets("R29-A table: $row, one epoch every 1000 ms (ja, text 1.5, the app's own 2 s check)",
        (tester) => r27aCell(tester, row, 1000, langJa, text: 1.5, appTick: true));
  }
  for (final everyMs in [1000, 10000]) {
    testWidgets('R29-A table: demo_void_silence, one epoch every $everyMs ms (en)', (tester) => r27aCell(tester, "demo_void_silence", everyMs, langEn));
    testWidgets('R29-A table: demo_void_silence, one epoch every $everyMs ms (ja, text 1.5)',
        (tester) => r27aCell(tester, "demo_void_silence", everyMs, langJa, text: 1.5));
  }

  // the pure rule behind R29-A1, with its negative cases
  test('R29-A1 fixTimeStep: the phone clock stands in only for a receiver time that does not move', () {
    const now = 5000000;
    // a moving receiver time is used as it is, at any rate
    var st = (0, 0);
    for (var i = 0; i < 100; i++) {
      final (raw, since, t) = fixTimeStep(st.$1, st.$2, 777000 + i * 100, now + i * 100);
      st = (raw, since);
      expect(t, 777000 + i * 100);
    }
    // the same epoch twice (two events of one epoch): still the receiver's time
    final (r1, s1, t1) = fixTimeStep(0, 0, 777000, now);
    expect(t1, 777000);
    expect(fixTimeStep(r1, s1, 777000, now + 5).$3, 777000);
    expect(fixTimeStep(r1, s1, 777000, now + fixTimeStuckMs - 1).$3, 777000);
    // it stood for fixTimeStuckMs: the phone's clock
    expect(fixTimeStep(r1, s1, 777000, now + fixTimeStuckMs).$3, now + fixTimeStuckMs);
    // and the receiver's own again once it moves
    expect(fixTimeStep(r1, s1, 778000, now + 60000), (778000, now + 60000, 778000));
    // no date (the parser's -1), 0 or less: the phone's clock at once
    for (final bad in [-1, 0, -999999]) {
      expect(fixTimeStep(0, 0, bad, now).$3, now, reason: "$bad");
    }
    // a phone clock set back while the time stands: not "stood for long", never a throw
    expect(fixTimeStep(r1, s1, 777000, now - 60000).$3, 777000);
  });

  test('R29-A2: the waiting advice of a DEMO replay that showed epochs is not the one of its start', () {
    const start = "If this stays, the DEMO file has no NMEA positions the app can read.";
    expect(sendStateDetail(SendState.waiting, 0, source: demoSourceId), start);
    final later = sendStateDetail(SendState.waiting, 12.4, source: demoSourceId);
    expect(later, isNot(contains("has no NMEA positions")), reason: later);
    expect(later, isNot(contains("receiver")), reason: later);
    expect(later, contains("DEMO"));
    expect(later, contains("12 s"));
    // a receiver's advice is unchanged by the age
    expect(sendStateDetail(SendState.waiting, 12.4, source: "bt"), sendStateDetail(SendState.waiting, 0, source: "bt"));
  });
}
