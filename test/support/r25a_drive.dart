// Review round R25-A: the receiver's interval as the screen learns it (R23 / R24), against a
// receiver whose fix comes and goes and one whose rate changes mid-session, through the real
// App over the fake Java side (clock and epochs as r24a_drive.dart).
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/map_screen.dart' show positionIsLive;
import 'package:bluetooth_gnss/session_plot.dart';
import 'package:bluetooth_gnss/trip_logic.dart';
import 'package:flutter_test/flutter_test.dart';

import 'r22a_drive.dart';
import 'r24a_drive.dart';

const r25aVariants = ["fix_islands", "fix_islands_send_off", "rate_change"];

/// [count] epochs [everyMs] apart; the clock and the receiver's time move with them.
Future<void> _run(R22aDrive d, R24aClock c, int count, int everyMs, {bool valid = true, bool off = false}) async {
  for (var i = 0; i < count; i++) {
    d.fp.send(r24aEv(d, c, valid: valid, off: off, hz: 1000 / everyMs, sats: true));
    await d.tester.pump(const Duration(milliseconds: 100));
    d.simT += everyMs / 1000;
    c.skewMs += everyMs;
  }
}

void _stopped(R22aDrive d, String why) {
  d.has(d.t("No new position from the receiver"), why);
  d.hasNot(d.t("Sending location to your apps"), why);
  d.hasNot(d.t("Not sending to Android - turned off in Settings"), "as the headline $why");
  d.check(d.tile("Fix").dim && d.tile("Speed").dim, "the last position's tiles are drawn as this moment's $why");
  d.check(!positionIsLive(), "the map's marker is drawn as a live position $why");
}

// ---- a 1 Hz receiver under trees: one fix, 7 s of void RMC, one fix, ... then it goes silent ----

Future<void> _islands(R22aDrive d, R24aClock c, {required bool off}) async {
  await r24aConnect(d, prefs: off ? {"mock_send": false} : const {});
  if (off) {
    d.fp.sessionInfo = {...?d.fp.sessionInfo, "mock": {"mock_send": false}};
  }
  await _run(d, c, 10, 1000, off: off);
  await d.wait(2);
  await d.mark("islands_before");
  final before = tripFigures(sessionTrip);
  d.check(before.distanceM > 50, "Trip distance is ${before.distanceM.toStringAsFixed(0)} m after 10 s at about 11 m/s");
  for (var k = 0; k < 4; k++) {
    await _run(d, c, 7, 1000, valid: false);
    d.step = "islands_void_$k";
    d.has(d.t("Receiver has no fix - nothing is sent"));
    await _run(d, c, 1, 1000, off: off);
    d.step = "islands_fix_$k";
    // 7 s without a fix is a gap for a receiver that sends a sentence every second
    d.check(sessionTrack.pts.last.newSeg, "the map draws a line over 7 s without a fix (island $k)");
    final f = tripFigures(sessionTrip);
    d.check(f.distanceM == before.distanceM,
        "Trip distance grew over 7 s without a fix (island $k): ${before.distanceM.toStringAsFixed(0)} -> ${f.distanceM.toStringAsFixed(0)} m");
    d.check(f.movingMs == before.movingMs, "Trip moving time grew over 7 s without a fix (island $k)");
  }
  // the receiver goes silent right after a fix (the link stays up): 1 s + 3.5 s + the tick
  c.skewMs += 3500;
  await d.wait(2);
  await d.mark("islands_silent");
  _stopped(d, "4.5 s after the last sentence of a receiver that sent one every second (its fix came every 8 s)");
}

// ---- 10 Hz, 1 Hz, one fix every 10 s, 1 Hz, 10 Hz: the interval follows, in both directions ----

Future<void> _rateChange(R22aDrive d, R24aClock c) async {
  await r24aConnect(d);
  Future<void> silent(String name, String why) async {
    c.skewMs += 3500;
    await d.wait(2);
    await d.mark(name);
    _stopped(d, why);
    c.skewMs -= 3500;
  }

  await _run(d, c, 30, 100);
  await d.wait(2);
  await d.mark("rate_10hz");
  d.has(d.t("Sending location to your apps"), "at 10 Hz");
  r24aLive(d, "at 10 Hz");
  await _run(d, c, 5, 1000);
  c.skewMs -= 100; // 0.9 s after a fix
  await d.wait(2);
  await d.mark("rate_1hz");
  d.has(d.t("Sending location to your apps"), "0.9 s after a fix at 1 Hz, after 10 Hz");
  r24aLive(d, "0.9 s after a fix at 1 Hz, after 10 Hz");
  c.skewMs += 100;
  // now one fix every 10 s: known from its third fix on
  await _run(d, c, 4, 10000);
  c.skewMs -= 600; // 9.4 s after a fix
  await d.wait(2);
  await d.mark("rate_10s");
  d.has(d.t("Sending location to your apps"), "9.4 s after a fix of a receiver now at one every 10 s");
  r24aLive(d, "9.4 s after a fix of a receiver now at one every 10 s");
  d.check(!sessionTrack.pts.last.newSeg, "the third 10 s step is a gap on the map");
  c.skewMs += 600;
  // back to 1 Hz: the 10 s interval must not stay (stale data shown as this moment's)
  await _run(d, c, 3, 1000);
  final d1 = tripFigures(sessionTrip).distanceM;
  await silent("rate_1hz_again_silent", "4.5 s after the last fix of a receiver back at 1 Hz (it was at one every 10 s)");
  // and 8 s without a fix is a gap again
  d.simT += 7;
  c.skewMs += 7000;
  await _run(d, c, 1, 1000);
  d.check(sessionTrack.pts.last.newSeg, "the map draws a line over 8 s without a fix of a receiver back at 1 Hz");
  d.check(tripFigures(sessionTrip).distanceM == d1, "Trip distance counted 8 s without a fix of a receiver back at 1 Hz");
  await _run(d, c, 20, 100);
  await d.wait(2);
  d.has(d.t("Sending location to your apps"), "at 10 Hz again");
  await silent("rate_10hz_again_silent", "3.6 s after the last fix of a receiver back at 10 Hz");
  d.check(!satsStale.value, "the satellite list is called old 3.6 s after the last one");
}

/// One variant's trip; problems are collected in [d].
Future<void> r25aDrive(R22aDrive d, String variant) async {
  final c = R24aClock();
  final real = clockMs;
  clockMs = c.now;
  try {
    await d.drive(() => switch (variant) {
          "fix_islands" => _islands(d, c, off: false),
          "fix_islands_send_off" => _islands(d, c, off: true),
          "rate_change" => _rateChange(d, c),
          _ => throw ArgumentError(variant),
        });
  } finally {
    clockMs = real;
  }
}
