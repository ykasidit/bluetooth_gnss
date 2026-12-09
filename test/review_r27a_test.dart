// Review round R27, reviewer A: the whole send-freshness rule as one table (R23-R26 each
// changed a part of it and each next round found a regression in the last): `_sendGapOf`,
// `sendFreshFor`, `sendState`, `rateStaleFor`, `satsStaleFor`, the track / Trip gap rule
// (`fixBreakFor`, trackNoFix / tripNoFix), through the real App over the fake Java side.
//
// Rows: what the receiver does. Columns: its rate (10 Hz, 1 Hz, one epoch every 5 s, every
// 10 s; the slow ones arrive half a second late, as r24a_drive.dart). Every cell asserts:
// - live (headline, tiles, marker, satellite list, rate) just before each next epoch, while
//   epochs come on time,
// - old ("No new position from the receiver") within max(3 s, 2 intervals + 1 s) of silence,
// - a new line on the map and a Trip step left out only over a real gap (a step longer than
//   max(5 s, 2 intervals + 1 s)).
// The clock is frozen ([_Clock]): only the drive moves it, so "in one millisecond" is exact.
import 'dart:math' as math;

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/map_screen.dart' show mapExternalDevPos, positionIsLive;
import 'package:bluetooth_gnss/mock_options_logic.dart';
import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:bluetooth_gnss/session_plot.dart';
import 'package:bluetooth_gnss/trip_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/r22a_drive.dart';
import 'support/r24a_drive.dart';

const _sending = "Sending location to your apps";
const _off = "Not sending to Android - turned off in Settings";
const _old = "No new position from the receiver";
const _noFix = "Receiver has no fix - nothing is sent";
const _notTaken = "Android did not take the position - nothing is sent";

const rates = [100, 1000, 5000, 10000];
const rows = ["steady", "one_void", "fix_islands", "refused", "sending_off", "silence", "rate_change", "burst"];

/// A clock only the drive moves.
class _Clock extends R24aClock {
  final int base = DateTime.now().millisecondsSinceEpoch;
  @override
  int now() => base + skewMs;
}

/// How long after an epoch the next one arrives: a slow receiver's comes half a second late.
int _period(int everyMs) => everyMs >= 5000 ? everyMs + 500 : everyMs;

class _Cell {
  _Cell(this.d, this.c, int everyMs, {this.off = false}) : p = _period(everyMs);
  final R22aDrive d;
  final _Clock c;
  final bool off;

  /// The arrival period now (the rate-change row moves it).
  int p;
  String get head => off ? _off : _sending;
  String get fix => off ? "off" : "fix";

  /// The longest a position may stand as this moment's after the receiver went silent.
  int get limit => math.max(3000, 2 * p + 1000);

  /// Just before the next epoch is due.
  int get probe => p - math.min(100, p ~/ 10);

  /// A step between two fixes longer than this is a real gap.
  int get gapMs => math.max(5000, 2 * p + 1000);
  int get warmN => p < 1000 ? 20 : 5;

  int get segs => trackSegments(sessionTrack.pts).length;
  double get dist => tripFigures(sessionTrip).distanceM;

  /// One event of [kind] (fix, off, void, refused), stamped [atMs] by the service.
  Map<String, Object?> ev(String kind, {int? atMs}) {
    final e = r24aEv(d, c, valid: kind != "void", off: kind == "off", hz: 1000 / p, sats: true);
    final at = atMs ?? c.now();
    if (e.containsKey("mock_location_system_ts")) {
      e["mock_location_system_ts"] = at;
    }
    final ts = e["mock_location_set_ts"];
    if (ts is int && ts != 0) {
      e["mock_location_set_ts"] = at;
    }
    if (kind == "refused") {
      e["mock_location_set_ts"] = 0; // a valid fix, no test provider registered (reported_mock_ts)
      e.remove("intent_pos_broadcast_ts");
    }
    d.simT += p / 1000;
    return e;
  }

  /// The app's tick (mockStatusTick, every 2 s in the app) at the drive's clock.
  Future<void> tick() async {
    mockStatusTick(clockMs());
    await d.tester.pump(const Duration(milliseconds: 20));
  }

  /// One epoch; [check] runs just before the next one is due, which then is.
  Future<void> epoch(String kind, [void Function()? check]) async {
    d.fp.send(ev(kind));
    await d.tester.pump(const Duration(milliseconds: 20));
    c.skewMs += probe;
    await tick();
    check?.call();
    c.skewMs += p - probe;
  }

  void live(String why) {
    d.has(d.t(head), why);
    d.hasNot(d.t(_old), why);
    r24aLive(d, why);
    d.check(!satsStale.value, "the satellite list is called old $why");
    d.check(rateAtMs != 0, "the rate is cleared $why");
  }

  void old(String why) {
    d.has(d.t(_old), why);
    d.hasNot(d.t(_sending), why);
    d.hasNot(d.t(_off), "as the headline $why");
    d.check(d.tile("Fix").dim && d.tile("Speed").dim, "the last position's tiles are drawn as this moment's $why");
    d.check(!positionIsLive(), "the map's marker is drawn as a live position $why");
  }

  void noFix(String why) {
    d.has(d.t(_noFix), why);
    d.hasNot(d.t(_sending), why);
    d.hasNot(d.t(_off), "as the headline $why");
    d.hasNot(d.t(_old), "$why (void epochs arrive on time)");
    d.check(d.tile("Speed").dim, "the last fix's tiles are not dimmed $why");
    d.check(!positionIsLive(), "the map's marker is drawn as a live position $why");
    d.check(!satsStale.value, "the satellite list is called old $why");
  }

  Future<void> connect() async {
    await r24aConnect(d, prefs: off ? {prefMockSend: false} : const {});
    if (off) {
      d.fp.sessionInfo = {...?d.fp.sessionInfo, "mock": {prefMockSend: false}};
    }
  }

  /// Steady fixes until the interval is known (from the third epoch).
  Future<void> warm() async {
    for (var i = 0; i < warmN; i++) {
      d.step = "warm_$i";
      await epoch(fix, i < 2 ? null : () => live("${probe / 1000} s after fix ${i + 1} at one every ${p / 1000} s"));
    }
  }

  /// The receiver goes silent after its last epoch (the clock stands one period after it).
  Future<void> silent(String name) async {
    c.skewMs += limit + 200 - p;
    await tick();
    d.step = name;
    old("${(limit + 200) / 1000} s after the last epoch of a receiver that sent one every ${p / 1000} s ($name)");
    // the satellite list and the rate, by their own limits
    final more = math.max(10000, limit) - limit;
    c.skewMs += more;
    await tick();
    d.check(satsStale.value, "the satellite list is not called old ${(limit + more + 200) / 1000} s after the last one ($name)");
    d.check(rateAtMs == 0, "the rate still stands ${(limit + more + 200) / 1000} s after the last one ($name)");
    c.skewMs -= limit + 200 + more - p;
  }
}

// (a) steady fixes, then silence
Future<void> _steady(_Cell x) async {
  await x.warm();
  for (var i = 0; i < 5; i++) {
    x.d.step = "steady_$i";
    await x.epoch(x.fix, () => x.live("at a steady rate"));
  }
  // a slow receiver's first step is a gap (its interval is not known yet), no other
  final want = x.p > trackBreakMs ? 2 : 1;
  x.d.check(x.segs == want, "the track of steady fixes is ${x.segs} lines, not $want");
  x.d.check(x.dist > 20, "Trip distance is ${x.dist.toStringAsFixed(0)} m after steady fixes at about 11 m/s");
  await x.silent("steady_silent");
}

// (b) one epoch without a fix
Future<void> _oneVoid(_Cell x) async {
  await x.warm();
  final s0 = x.segs, d0 = x.dist;
  x.d.step = "one_void";
  await x.epoch("void", () => x.noFix("at the receiver's one epoch without a fix"));
  for (var i = 0; i < 4; i++) {
    x.d.step = "one_void_after_$i";
    await x.epoch(x.fix, () => x.live("after fix ${i + 1} that followed one epoch without a fix"));
  }
  x.d.check(x.segs == s0, "one epoch without a fix (a step of two intervals) cut the map's line");
  x.d.check(x.dist > d0, "Trip distance did not grow after one epoch without a fix");
  await x.silent("one_void_silent");
}

// (c) epochs without a fix at the rate, a fix every 8th
Future<void> _islands(_Cell x) async {
  await x.warm();
  final real = 8 * x.p > x.gapMs;
  for (var k = 0; k < 3; k++) {
    for (var v = 0; v < 7; v++) {
      x.d.step = "island_${k}_void_$v";
      await x.epoch("void", () => x.noFix("between two fixes 8 epochs apart"));
    }
    final s0 = x.segs, d0 = x.dist;
    x.d.step = "island_${k}_fix";
    await x.epoch(x.fix, () => x.live("after a fix that came between epochs without one"));
    if (real) {
      x.d.check(x.segs == s0 + 1, "the map draws a line over ${8 * x.p / 1000} s without a fix (island $k)");
      x.d.check(x.dist == d0, "Trip distance grew over ${8 * x.p / 1000} s without a fix (island $k)");
    } else {
      x.d.check(x.segs == s0, "${8 * x.p} ms without a fix cut the map's line (island $k)");
    }
  }
  await x.silent("islands_silent");
}

// (d) valid fixes no provider takes, then taken again
Future<void> _refused(_Cell x) async {
  await x.warm();
  final s0 = x.segs, d0 = x.dist;
  for (var i = 0; i < 5; i++) {
    x.d.step = "refused_$i";
    final e = x.ev("refused");
    x.d.fp.send(e);
    await x.d.tester.pump(const Duration(milliseconds: 20));
    x.c.skewMs += x.probe;
    await x.tick();
    const why = "over a valid fix Android did not take";
    x.d.has(x.d.t(_notTaken), why);
    x.d.hasNot(x.d.t("No valid position yet - nothing is sent"), "$why: the position is valid");
    x.d.hasNot(x.d.t(_sending), why);
    x.d.hasNot(x.d.t(_old), "$why (fixes arrive on time)");
    x.d.check(mapExternalDevPos.value?.latitude == e["lat"], "the map's marker does not follow a fix Android did not take");
    x.d.check(!satsStale.value, "the satellite list is called old $why");
    x.c.skewMs += x.p - x.probe;
  }
  x.d.check(x.segs == s0, "fixes Android did not take cut the map's line");
  x.d.check(x.dist > d0, "Trip distance did not grow over fixes Android did not take");
  for (var i = 0; i < 3; i++) {
    x.d.step = "taken_again_$i";
    await x.epoch("fix", () => x.live("after fix ${i + 1} Android took again"));
  }
  x.d.check(x.segs == s0, "the first fix Android took again cut the map's line");
  await x.silent("refused_silent");
}

// (f) silence with the link up, then on (also (e): the same with sending off)
Future<void> _silence(_Cell x) async {
  await x.warm();
  await x.silent("silence");
  // a stop: longer than any interval taken as a rhythm
  final stop = math.max(3 * x.limit, 35000);
  x.c.skewMs += stop - x.p;
  x.d.simT += (stop - x.p) / 1000;
  await x.tick();
  x.old("${stop / 1000} s into the silence");
  final s0 = x.segs, d0 = x.dist;
  for (var i = 0; i < 4; i++) {
    x.d.step = "back_$i";
    await x.epoch(x.fix, () => x.live("after fix ${i + 1} of a receiver that sends again after ${stop / 1000} s of silence"));
    if (i == 0) {
      x.d.check(x.segs == s0 + 1, "the map draws a line over ${stop / 1000} s of silence");
      x.d.check(x.dist == d0, "Trip distance grew over ${stop / 1000} s of silence");
    }
  }
  x.d.check(x.segs == s0 + 1, "the steps after the silence cut the map's line (${x.segs - s0} lines)");
  x.d.check(x.dist > d0, "Trip distance did not grow after the silence");
  await x.silent("silence_again");
}

// (e) "Send positions to Android" off: steady, one void epoch, silence and back
Future<void> _sendOff(_Cell x) async {
  await x.warm();
  x.d.step = "off_void";
  await x.epoch("void", () => x.noFix("with sending off"));
  await x.epoch("off", () => x.live("after the fix that followed an epoch without one, sending off"));
  await x.epoch("off", () => x.live("with sending off"));
  await x.silent("off_silent");
  x.c.skewMs += 40000;
  x.d.simT += 40;
  for (var i = 0; i < 3; i++) {
    x.d.step = "off_back_$i";
    await x.epoch("off", () => x.live("after fix ${i + 1} of a receiver that sends again, sending off"));
  }
  for (final en in [_sending, "Last position sent just now", "Check that your map app follows"]) {
    x.d.hasNot(x.d.t(en), "with sending off");
  }
}

// (g) the rate changes mid-session, and back
Future<void> _rateChange(_Cell x, int everyMs) async {
  const other = {100: 10000, 1000: 5000, 5000: 1000, 10000: 100};
  final p0 = x.p, p1 = _period(other[everyMs]!);
  await x.warm();
  for (final (from, to) in [(p0, p1), (p1, p0)]) {
    x.p = to;
    final d0 = x.dist;
    for (var k = 1; k <= x.warmN; k++) {
      x.d.step = "rate_${from}_to_${to}_$k";
      // slower: known from two of its own gaps (its third epoch); faster: at once
      final known = to < from || k >= 3;
      await x.epoch("fix", known ? () => x.live("after fix $k at one every ${to / 1000} s (it was one every ${from / 1000} s)") : null);
    }
    x.d.check(!sessionTrack.pts.last.newSeg || x.p < 1000, "fix ${x.warmN} at the new rate starts a new line on the map");
    x.d.check(x.dist > d0, "Trip distance did not grow at one fix every ${to / 1000} s");
    await x.silent("rate_${from}_to_${to}_silent");
  }
}

// (h) events queued while the app could not take them, delivered in one millisecond
Future<void> _burst(_Cell x) async {
  await x.warm();
  final s0 = x.segs;
  for (final kinds in [
    ["fix", "fix", "fix", "fix"],
    ["fix", "void", "fix", "fix"],
  ]) {
    final name = kinds.contains("void") ? "burst_void" : "burst";
    final d0 = x.dist, t0 = x.c.now();
    final evs = [for (final (j, k) in kinds.indexed) x.ev(k, atMs: t0 + j * x.p)];
    x.c.skewMs += (kinds.length - 1) * x.p + 3; // the app wakes 3 ms after the last was sent
    evs.forEach(x.d.fp.send);
    await x.d.tester.pump(const Duration(milliseconds: 20));
    x.c.skewMs += x.probe - 3;
    await x.tick();
    x.d.step = name;
    x.live("after ${kinds.length} queued epochs (${kinds.join(", ")}) arrived in one millisecond");
    x.c.skewMs += x.p - x.probe;
    for (var i = 0; i < 3; i++) {
      x.d.step = "${name}_after_$i";
      await x.epoch("fix", () => x.live("after fix ${i + 1} that followed queued epochs (${kinds.join(", ")})"));
    }
    x.d.check(x.segs == s0, "queued epochs cut the map's line ($name)");
    x.d.check(x.dist > d0, "Trip distance did not grow over queued epochs ($name)");
  }
  await x.silent("burst_silent");
}

void main() {
  for (final row in rows) {
    for (final everyMs in rates) {
      for (final lang in [langEn, if (row == "refused" && everyMs == 1000) langJa]) {
        testWidgets('R27-A table: $row, one epoch every $everyMs ms ($lang)', (tester) async {
          tester.view.physicalSize = const Size(360, 640);
          tester.view.devicePixelRatio = 1.0;
          addTearDown(tester.view.reset);
          final d = R22aDrive(tester, lang);
          final c = _Clock();
          final x = _Cell(d, c, everyMs, off: row == "sending_off");
          final real = clockMs;
          clockMs = c.now;
          try {
            await d.drive(() async {
              await x.connect();
              await switch (row) {
                "steady" => _steady(x),
                "one_void" => _oneVoid(x),
                "fix_islands" => _islands(x),
                "refused" => _refused(x),
                "sending_off" => _sendOff(x),
                "silence" => _silence(x),
                "rate_change" => _rateChange(x, everyMs),
                "burst" => _burst(x),
                _ => throw ArgumentError(row),
              };
            });
          } finally {
            clockMs = real;
          }
          expect(d.problems, isEmpty, reason: d.problems.join("\n"));
        });
      }
    }
  }

  // The headline over a valid fix Android did not take (the R26-A known item): the Japanese text.
  test('R27-A2 the not-taken headline and status line have their Japanese', () {
    langActive.value = langJa;
    addTearDown(() => langActive.value = langEn);
    for (final en in [_notTaken, "NOT SENT - Android did not take the position"]) {
      expect(tr(en), isNot(en));
    }
  });
}
