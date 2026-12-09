// Review round R18, reviewer B (pure Dart logic). One test per finding (R18-Bn), each failing
// on 2fd8344, and the Dart half of the GPS week rollover table shared with Java
// (test_review_r18b.rollover_table: the same rows).
import 'package:bluetooth_gnss/status_logic.dart';
import 'package:bluetooth_gnss/trip_logic.dart';
import 'package:flutter_test/flutter_test.dart';

double north(double m) => m / 111194.9266;

// {receiver's date as an offset from the phone's clock (ms), eras Java gnss_time.eras_behind
// answers}. era = 1024 weeks, near = 7 days. The same rows are in Java test_review_r18b.
const era = 619315200000, near = 604800000;
const rolloverRows = <List<int>>[
  [0, 0],
  [-near, 0],
  [-era + near + 1, 0],
  [-era + near, 1],
  [-era, 1],
  [-era - near, 1],
  [-era - near - 1, 0],
  [-2 * era + near + 1, 0],
  [-2 * era + near, 2],
  [-2 * era, 2],
  [-2 * era - near, 2],
  [-2 * era - near - 1, 0],
  [-3 * era, 0],
  [era, 0],
];

void main() {
  // R18-B2 trip_logic.dart tripStep. A receiver that sends no speed (or an epoch whose speed
  // field was blanked) is "moving" on a counted step - but only that step's one epoch was
  // added, not the epochs spent crossing the accuracy circle. At 10 Hz and 5 m/s a step is
  // counted every third epoch: the moving time was a third of the truth and the average
  // moving speed three times too high.
  test('R18-B2 moving time without a speed covers the epochs between counted steps', () {
    final s = TripState();
    for (var i = 0; i <= 600; i++) {
      tripStep(s, i * 100, north(i * 0.5), 0); // 60 s at 5 m/s, 10 Hz, no speed, no accuracy
    }
    final f = tripFigures(s);
    expect(f.distanceM, closeTo(300, 2));
    expect(f.movingMs, greaterThan(58000), reason: "moving for the whole minute");
    expect(f.movingMs, lessThanOrEqualTo(60000));
    expect(f.avgMovingSpeed!, closeTo(5, 0.3));
  });

  test('R18-B2 a walk at 1 Hz inside a 5 m accuracy circle', () {
    final s = TripState();
    for (var i = 0; i <= 120; i++) {
      tripStep(s, i * 1000, north(i * 1.4), 0, accH: 5);
    }
    final f = tripFigures(s);
    expect(f.movingMs, greaterThan(110000));
    expect(f.avgMovingSpeed!, closeTo(1.4, 0.15));
  });

  test('R18-B2 negative: standing still without a speed is not moving time', () {
    final s = TripState();
    for (var i = 0; i <= 600; i++) {
      tripStep(s, i * 1000, 0, 0); // ten minutes on one spot
    }
    expect(tripFigures(s).movingMs, 0);
    // then one step out of the circle: only that epoch, not the ten minutes before it
    tripStep(s, 601000, north(3), 0);
    expect(tripFigures(s).movingMs, lessThanOrEqualTo(1000));
    // a gap forgets the waiting time
    final g = TripState();
    tripStep(g, 0, 0, 0);
    tripStep(g, 1000, north(0.4), 0);
    tripStep(g, 2000, north(0.8), 0);
    tripStep(g, 60000, north(0.8), 0);
    tripStep(g, 61000, north(3), 0);
    expect(tripFigures(g).movingMs, 1000);
    // a known speed is still the rule when it is sent
    final k = TripState();
    for (var i = 0; i <= 10; i++) {
      tripStep(k, i * 1000, north(i * 0.2), 0, speed: 2);
    }
    expect(tripFigures(k).movingMs, 10000);
  });

  // The Dart side of R16-C2 / R17-A1 against Java gnss_time.eras_behind, row by row.
  test('rollover table: Dart shows the date Java corrected, on every boundary', () {
    expect(gpsEraMs, era, reason: "Java gnss_time.ERA_MS");
    const ref = 1796774400000; // the phone's clock
    for (final r in rolloverRows) {
      final rx = ref + r[0], eras = r[1];
      // Java puts gnss_week_rollover only when eras > 0
      final Object? key = eras > 0 ? eras : null;
      expect(rolloverEras(key), eras, reason: "$r");
      final used = rolloverCorrectedMs(rx, key);
      if (eras == 0) {
        expect(used, isNull, reason: "$r: no second date for a date that was not corrected");
      } else {
        expect(used, rx + eras * era, reason: "$r");
        expect((used! - ref).abs(), lessThanOrEqualTo(near), reason: "$r: the date used is within a week of the clock");
      }
    }
    // values Java never sends: nothing is shown
    for (final Object? bad in [0, -1, 3, 1.0, "1", true, null, double.nan]) {
      expect(rolloverEras(bad), 0, reason: "$bad");
      expect(rolloverCorrectedMs(ref, bad), isNull, reason: "$bad");
    }
    for (final Object? noTime in [0, -1, null, "x", 1.5, double.infinity]) {
      expect(rolloverCorrectedMs(noTime, 1), isNull, reason: "$noTime");
    }
  });
}
