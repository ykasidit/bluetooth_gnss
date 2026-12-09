// Review round R24, reviewer A: the screen's fixed age limits against receivers slower than
// them, a receiver that stops while "Send positions to Android" is off, and a 60 s tunnel
// (test/support/r24a_drive.dart, through the real App).
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:bluetooth_gnss/trip_logic.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/r22a_drive.dart';
import 'support/r24a_drive.dart';

const _dump = String.fromEnvironment('R24A_DUMP');

/// [n] fixes [everyMs] apart, about 111 m north each.
(TrackState, TripState) _walk(int n, int everyMs, {TrackState? tr, TripState? tp, int t0 = 1000000, double lat0 = 10}) {
  final track = tr ?? TrackState(), trip = tp ?? TripState();
  for (var i = 0; i < n; i++) {
    trackAdd(track, lat0 + i * 0.001, 100, t0 + i * everyMs);
    tripStep(trip, t0 + i * everyMs, lat0 + i * 0.001, 100, speed: 11, accH: 3);
  }
  return (track, trip);
}

void main() {
  // R24-A1: a step between two fixes over 5 s was a gap whatever the receiver's interval, so a
  // receiver set to one fix every 6 s or more had no line on the map and a Trip distance of 0.
  test('R24-A1 a slow receiver own interval is not a gap for the track and the Trip', () {
    for (final every in [6000, 10000, 15000, 30000]) {
      final (track, trip) = _walk(10, every);
      final segs = trackSegments(track.pts);
      expect(segs.last.length, 9, reason: "fixes $every ms apart: lines of ${[for (final s in segs) s.length]}");
      expect(tripFigures(trip).distanceM, closeTo(8 * 111.2, 5), reason: "fixes $every ms apart");
      expect(tripFigures(trip).movingMs, 8 * every, reason: "fixes $every ms apart");
    }
    // one missed fix of a 10 s receiver is not a gap, two are
    var (track, trip) = _walk(5, 10000);
    final d0 = tripFigures(trip).distanceM;
    (track, trip) = _walk(1, 10000, tr: track, tp: trip, t0: 1000000 + 60000, lat0: 10.006);
    expect(tripFigures(trip).distanceM, greaterThan(d0 + 150), reason: "one missed fix");
    expect(track.pts.last.newSeg, isFalse);
    (track, trip) = _walk(1, 10000, tr: track, tp: trip, t0: 1000000 + 90000, lat0: 10.009);
    expect(track.pts.last.newSeg, isTrue, reason: "30 s without a fix of a 10 s receiver");
    expect(tripFigures(trip).distanceM, closeTo(d0 + 222.4, 5));
  });

  test('R24-A1 negative: 1 Hz and 5 s receivers keep the 5 s rule, a stop is a gap', () {
    for (final (prev, prev2, limit) in [
      (0, 0, 5000), (1000, 1000, 5000), (2000, 2000, 5000), (7000, 1000, 5000), (1000, 7000, 5000), (60000, 0, 5000), (30001, 0, 5000), (-5, -9000, 5000),
      (5000, 5000, 11000), (10000, 0, 21000), (10000, 10000, 21000), (20000, 10000, 21000), (60000, 10000, 21000), (30000, 30000, 61000),
    ]) {
      expect(fixBreakFor(prev, prev2), limit, reason: "after steps of $prev and $prev2 ms");
    }
    // 1 Hz, a 60 s tunnel, 1 Hz: two lines, the tunnel's length not counted
    var (track, trip) = _walk(10, 1000);
    final d0 = tripFigures(trip).distanceM;
    (track, trip) = _walk(10, 1000, tr: track, tp: trip, t0: 1000000 + 70000, lat0: 10.07);
    expect(trackSegments(track.pts).map((s) => s.length), [10, 10]);
    expect(tripFigures(trip).distanceM, closeTo(2 * d0, 1));
    // time going back restarts, garbage is ignored
    (track, trip) = _walk(3, 10000, tr: track, tp: trip, t0: 5000, lat0: 11);
    expect(track.pts.elementAt(20).newSeg, isTrue);
    tripStep(trip, 9000000, double.nan, 100);
    expect(trackAdd(track, double.infinity, 100, 9000000), isFalse);
  });

  // R24-A2: the satellite list was "Last known" 10 s after it came, whatever the interval.
  test('R24-A2 a satellite list stands for the receiver own interval', () {
    expect(satsStaleFor(10000), 21000);
    expect(satsStaleFor(30000), 61000);
    for (final Object? gap in [null, 0, -1, 1000, 4000, 30001, "10000", 10000.0]) {
      expect(satsStaleFor(gap), satsStaleSecs * 1000, reason: "gap $gap");
    }
  });

  // R24-A3: with sending off (or a DEMO replay shown here only) the last position never aged.
  test('R24-A3 a position shown here only ages when no new one comes', () {
    final off = {"mock_location_set_ts": 0, "mock_send_off": true, "mock_location_system_ts": 1000000, "shown_ms": 1000000};
    expect(sendState(off, 1000000 + 2900), (SendState.off, 0.0));
    expect(sendState(off, 1000000 + 3000), (SendState.shownStale, 3.0));
    expect(sendState({...off, "send_gap_ms": 5000}, 1000000 + 10900).$1, SendState.off);
    expect(sendState({...off, "send_gap_ms": 5000}, 1000000 + 11000).$1, SendState.shownStale);
    final demo = {"mock_location_set_ts": 0, "mock_demo_not_sent": true, "shown_ms": 1000000};
    expect(sendState(demo, 1000000 + 2900), (SendState.demoLocal, 0.0));
    expect(sendState(demo, 1000000 + 60000), (SendState.shownStale, 60.0));
    // an event without any time (older callers) stays as it was
    expect(sendState({"mock_send_off": true}, 5000000).$1, SendState.off);
    expect(sendState({"mock_demo_not_sent": true, "shown_ms": "x"}, 5000000).$1, SendState.demoLocal);
    // no fix wins, as before, while such epochs arrive (R28-A1: not over a receiver gone silent)
    expect(sendState({...off, "status": "Invalid"}, 1000000 + 2900).$1, SendState.noFix);
    expect(sendState({...off, "status": "Invalid"}, 1000000 + 60000).$1, SendState.waiting);
    expect(sendIsLive(SendState.shownStale), isFalse);
    expect(sendStateTitle(SendState.shownStale), sendStateTitle(SendState.stale));
    expect(sendStateDetail(SendState.shownStale, 21), isNot(contains("sent")), reason: "nothing was sent");
  });

  // R24-A4: "GGA but no RMC" fell back to "Waiting for data" 10 s after each event.
  test('R24-A4 the no-RMC verdict holds for the receiver own interval', () {
    expect(noRmcStaleFor(10000), 21000);
    for (final Object? gap in [null, 0, 1000, 4500, 30001]) {
      expect(noRmcStaleFor(gap), noRmcStaleMs, reason: "gap $gap");
    }
  });

  for (final variant in r24aVariants) {
    for (final (lang, scale) in [(langEn, 1.0), (langJa, 1.5)]) {
      testWidgets('R24-A $variant: every state true on screen ($lang, text $scale)', (tester) async {
        tester.view.physicalSize = const Size(360, 640);
        tester.view.devicePixelRatio = 1.0;
        tester.platformDispatcher.textScaleFactorTestValue = scale;
        addTearDown(tester.view.reset);
        addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
        final d = R22aDrive(tester, lang, dumpDir: _dump.isEmpty ? null : "$_dump/$variant");
        await r24aDrive(d, variant);
        expect(d.problems, isEmpty, reason: d.problems.join("\n"));
      });
    }
  }
}
