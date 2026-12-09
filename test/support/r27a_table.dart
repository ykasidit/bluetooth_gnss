// The R27-A table's cells (test/review_r27a_test.dart; R28-A adds rows and columns).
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
import 'package:bluetooth_gnss/connect_screen_connected.dart' show ConnectScreenConnected;
import 'package:bluetooth_gnss/connect_screen_connecting.dart' show ConnectScreenConnecting;
import 'package:bluetooth_gnss/fix_badge.dart';
import 'package:bluetooth_gnss/map_screen.dart' show MapPreviewSection, mapExternalDevPos, positionIsLive;
import 'package:bluetooth_gnss/mock_options_logic.dart';
import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:bluetooth_gnss/session_plot.dart';
import 'package:bluetooth_gnss/status_view.dart' show FixRateLine;
import 'package:bluetooth_gnss/trip_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'r22a_drive.dart';
import 'r24a_drive.dart';

const _sending = "Sending location to your apps";
const _off = "Not sending to Android - turned off in Settings";
const _old = "No new position from the receiver";
const _noFix = "Receiver has no fix - nothing is sent";
const _notTaken = "Android did not take the position - nothing is sent";

const _waiting = "Waiting for data from the receiver";
const _noRmc = "The receiver sends no RMC sentence - nothing is sent";
const _hintLive = "Long press the map to move the position for a test";
const _hintOld = "Last known position: no new fix is being sent";
const _hintOldHere = "Last known position: no new position is arriving";
const _hintNotTaken = "This position is not sent: Android did not take it";

const r27aRates = [100, 1000, 5000, 10000];
const r27aRows = ["steady", "one_void", "fix_islands", "refused", "sending_off", "silence", "rate_change", "burst"];

/// R28-A: a stop then another rate, a receiver that goes silent after an epoch without a fix
/// or a fix Android did not take, and a receiver that sends GGA but no RMC.
const r28aRows = ["stop_other_rate", "void_silence", "refused_silence", "gga_only"];

/// R29-A: RMC slower than the other sentences (the service's GGA-only notes arrive between
/// two RMC epochs), a receiver whose RMC time stands still or has no date while its position
/// moves, and a DEMO replay that stops reaching the screen after epochs without a fix.
const r29aRows = ["rmc_slow_gga", "time_stuck", "no_date", "demo_void_silence"];

/// R30-A: a receiver whose time field has whole seconds only at several fixes a second, one
/// whose date changes by years between two fixes, and one that sends epochs without a fix
/// and then GGA without any RMC.
const r30aRows = ["whole_second", "date_jump", "void_then_gga"];

/// R33-A: the "Sent:" rows under Sent to Android in a tunnel, and the map preview after the
/// link was lost and came back over a session that has a track.
const r33aRows = ["sent_rows", "reconnect_preview"];
const _other = {100: 10000, 1000: 5000, 5000: 1000, 10000: 100};

/// A clock only the drive moves.
class _Clock extends R24aClock {
  final int base = DateTime.now().millisecondsSinceEpoch;
  @override
  int now() => base + skewMs;
}

/// How long after an epoch the next one arrives: a slow receiver's comes half a second late.
int _period(int everyMs) => everyMs >= 5000 ? everyMs + 500 : everyMs;

class _Cell {
  _Cell(this.d, this.c, int everyMs, {this.off = false, this.appTick = false}) : p = _period(everyMs);
  final R22aDrive d;
  final _Clock c;
  final bool off;

  /// The tick is the app's own check (connect.dart, every 2 s), not a direct mockStatusTick.
  final bool appTick;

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
    if (appTick) {
      await d.wait(2);
      return;
    }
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

  /// The full-screen map's hint over the marker, as the map page shows it now.
  Future<void> mapHint(String en, String why) async {
    await d.menu("Full-screen map");
    d.has(d.t(en), "on the map $why");
    for (final o in [_hintLive, _hintOld, _hintOldHere, _hintNotTaken]) {
      if (o != en) {
        d.hasNot(d.t(o), "on the map $why");
      }
    }
    await d.home();
  }

  String get hintOld => off ? _hintOldHere : _hintOld;
  var _hinted = false;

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
    d.check(d.tile("Fix").dim && d.tile("Speed").dim && fixLineDim, "the last position's tiles are drawn as this moment's $why");
    d.check(badge.endsWith(badgeOldEnd), "the fix badge reads \"$badge\" $why");
    d.check(!positionIsLive(), "the map's marker is drawn as a live position $why");
  }

  /// What TalkBack reads for the fix badge in the title bar.
  String get badge {
    final f = find.descendant(of: find.byType(FixBadge), matching: find.byType(Semantics));
    return f.evaluate().isEmpty ? "" : d.tester.widget<Semantics>(f.first).properties.label ?? "";
  }

  /// The end of the badge's sentence over a value that is not this moment's.
  String get badgeOldEnd => d.t("Fix: {fix}, last known, not current", {"fix": "|"}).split("|").last;

  void noFix(String why) {
    d.has(d.t(_noFix), why);
    // R32-A1: "no fix" is what the receiver says this second, not a last known value
    d.check(badge == fixBadgeOf(0, true).spoken, "the fix badge reads \"$badge\" $why");
    d.hasNot(d.t(_sending), why);
    d.hasNot(d.t(_off), "as the headline $why");
    d.hasNot(d.t(_old), "$why (void epochs arrive on time)");
    d.check(d.tile("Speed").dim, "the last fix's tiles are not dimmed $why");
    // R33-A2: as the badge, the Fix tile and the status line's Fix word are this epoch's
    d.check(!d.tile("Fix").dim, "the Fix tile \"${d.tile("Fix").value}\" is drawn as an old value $why");
    d.check(!fixLineDim, "the status line's Fix word is drawn as an old value $why");
    d.check(!positionIsLive(), "the map's marker is drawn as a live position $why");
    d.check(!satsStale.value, "the satellite list is called old $why");
  }

  /// The status line's Fix word ("Fix No fix  Rate ...") is drawn in the disabled colour.
  bool get fixLineDim {
    final line = find.byType(FixRateLine);
    final tx = d.tester.widget<Text>(find.descendant(of: line, matching: find.byType(Text)).first);
    final v = (tx.textSpan! as TextSpan).children![1] as TextSpan;
    return v.style?.color == Theme.of(d.tester.element(line)).disabledColor;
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
    if (!_hinted) {
      _hinted = true;
      await mapHint(hintOld, "${(limit + 200) / 1000} s after the last epoch ($name)");
    }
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
  await x.mapHint(_hintLive, "while fixes come at a steady rate");
  await x.silent("steady_silent");
}

// (b) one epoch without a fix
Future<void> _oneVoid(_Cell x) async {
  await x.warm();
  final s0 = x.segs, d0 = x.dist;
  x.d.step = "one_void";
  await x.epoch("void", () => x.noFix("at the receiver's one epoch without a fix"));
  await x.mapHint(x.hintOld, "at the receiver's one epoch without a fix");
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
    // R33-A1: the fix arrives this epoch; only its way into Android is closed
    x.d.check(!x.badge.endsWith(x.badgeOldEnd) && x.badge.isNotEmpty, "the fix badge reads \"${x.badge}\" $why (fixes arrive on time)");
    x.d.hasNot(x.d.t("Last known"), "over the position $why (fixes arrive on time)");
    x.d.check(!x.d.tile("Fix").dim && !x.d.tile("Speed").dim && !x.fixLineDim, "this epoch's tiles are drawn as old values $why");
    x.c.skewMs += x.p - x.probe;
  }
  x.d.check(x.segs == s0, "fixes Android did not take cut the map's line");
  await x.mapHint(_hintNotTaken, "over valid fixes Android did not take");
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
  final p0 = x.p, p1 = _period(_other[everyMs]!);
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


// R28-A (i) a stop, then the other rate: what was learned before the stop must not keep a
// position live past the new rate's limit, nor call a slower receiver stopped for good
Future<void> _stopOtherRate(_Cell x, int everyMs) async {
  final p0 = x.p, p1 = _period(_other[everyMs]!);
  await x.warm();
  for (final (from, to) in [(p0, p1), (p1, p0)]) {
    final stop = math.max(3 * x.limit, 35000);
    x.c.skewMs += stop - x.p;
    x.d.simT += (stop - x.p) / 1000;
    await x.tick();
    x.d.step = "stop_${from}_to_$to";
    x.old("${stop / 1000} s into a stop of a receiver that sent one every ${from / 1000} s");
    x.p = to;
    // faster: known from its second epoch (one gap of its own); slower: from its third
    final n = to < from ? 2 : 4;
    for (var k = 1; k <= n; k++) {
      x.d.step = "stop_${from}_to_${to}_$k";
      final known = to < from || k >= 3;
      await x.epoch(x.fix, known ? () => x.live("after fix $k at one every ${to / 1000} s that followed a stop (it was one every ${from / 1000} s)") : null);
    }
    await x.silent("stop_${from}_to_${to}_silent");
  }
}

// R28-A (j) an epoch without a fix, then silence with the link up
Future<void> _voidSilence(_Cell x) async {
  await x.warm();
  for (var i = 0; i < 3; i++) {
    x.d.step = "void_$i";
    await x.epoch("void", () => x.noFix("at an epoch without a fix"));
  }
  final gone = "${(x.limit + 200) / 1000} s after the last epoch (one without a fix) of a receiver that sent one every ${x.p / 1000} s";
  x.c.skewMs += x.limit + 200 - x.p;
  await x.tick();
  x.d.step = "void_then_silent";
  x.d.hasNot(x.d.t(_noFix), gone);
  x.d.hasNot(x.d.t("Give the receiver a clear view of the sky"), gone);
  x.d.hasNot(x.d.t("NOT SENT - receiver has no fix"), gone);
  x.d.has(x.d.t(_waiting), gone);
  x.d.hasNot(x.d.t(_sending), gone);
  x.d.hasNot(x.d.t(_off), "as the headline $gone");
  x.d.check(x.d.tile("Fix").dim && x.d.tile("Speed").dim, "the last epoch's tiles are drawn as this moment's $gone");
  x.d.check(x.badge.endsWith(x.badgeOldEnd), "the fix badge reads \"${x.badge}\" $gone");
  x.d.check(!positionIsLive(), "the map's marker is drawn as a live position $gone");
  await x.mapHint(x.hintOld, gone);
  final more = math.max(10000, x.limit) - x.limit;
  x.c.skewMs += more;
  await x.tick();
  x.d.check(satsStale.value, "the satellite list is not called old $gone and ${more / 1000} s");
  x.d.check(rateAtMs == 0, "the rate still stands $gone and ${more / 1000} s");
  x.c.skewMs += 40000;
  x.d.simT += 40 + (x.limit + more) / 1000;
  // epochs without a fix again, then fixes
  for (var i = 0; i < 3; i++) {
    x.d.step = "void_back_$i";
    await x.epoch("void", () => x.noFix("at epoch ${i + 1} without a fix after the silence"));
  }
  for (var i = 0; i < 3; i++) {
    x.d.step = "fix_back_$i";
    await x.epoch(x.fix, () => x.live("after fix ${i + 1} that followed epochs without one"));
  }
  await x.silent("void_silence_end");
}

// R28-A (k) valid fixes no provider takes, then silence: what stays on screen stays true
Future<void> _refusedSilence(_Cell x) async {
  await x.warm();
  for (var i = 0; i < 3; i++) {
    x.d.fp.send(x.ev("refused"));
    await x.d.tester.pump(const Duration(milliseconds: 20));
    x.c.skewMs += x.p;
  }
  final gone = "${(math.max(10000, x.limit) + 200) / 1000} s after the last fix (one Android did not take)";
  x.c.skewMs += math.max(10000, x.limit) + 200 - x.p;
  await x.tick();
  x.d.step = "refused_then_silent";
  x.d.hasNot(x.d.t(_sending), gone);
  x.d.hasNot(x.d.t(_noFix), gone);
  x.d.hasNot(x.d.t("No valid position yet - nothing is sent"), gone);
  x.d.check(x.d.tile("Fix").dim && x.d.tile("Speed").dim, "the last fix's tiles are drawn as this moment's $gone");
  x.d.check(x.badge.endsWith(x.badgeOldEnd), "the fix badge reads \"${x.badge}\" $gone");
  x.d.check(!positionIsLive(), "the map's marker is drawn as a live position $gone");
  x.d.check(satsStale.value, "the satellite list is not called old $gone");
  x.d.check(rateAtMs == 0, "the rate still stands $gone");
  x.d.has(x.d.t("Last known"), "over the satellite list $gone");
  await x.mapHint(_hintNotTaken, gone);
}

// R28-A (l) GGA arrives, no RMC (the service's counts-only event)
Future<void> _ggaOnly(_Cell x, int everyMs) async {
  var n = 0;
  int lim() => math.max(noRmcStaleMs, 2 * x.p + 1000);
  Future<void> ev([void Function()? check]) async {
    x.d.fp.send({"GP_GGA_count": ++n, "gga_only": true});
    await x.d.tester.pump(const Duration(milliseconds: 20));
    x.c.skewMs += x.probe;
    await x.tick();
    check?.call();
    x.c.skewMs += x.p - x.probe;
  }

  void holds(String why) {
    x.d.has(x.d.t(_noRmc), why);
    x.d.hasNot(x.d.t(_waiting), why);
  }

  Future<void> silent(String name) async {
    x.d.step = name;
    x.c.skewMs += lim() - 200 - x.p;
    await x.tick();
    holds("${(lim() - 200) / 1000} s after the last GGA of a receiver that sent one every ${x.p / 1000} s ($name)");
    x.c.skewMs += 400;
    await x.tick();
    final why = "${(lim() + 200) / 1000} s after the last GGA of a receiver that sent one every ${x.p / 1000} s ($name)";
    x.d.has(x.d.t(_waiting), why);
    x.d.hasNot(x.d.t(_noRmc), why);
    x.c.skewMs -= lim() + 200 - x.p;
  }

  Future<void> run(String name, int from) async {
    for (var k = 1; k <= x.warmN; k++) {
      x.d.step = "${name}_$k";
      final known = x.p <= from || k >= 3;
      await ev(known ? () => holds("${x.probe / 1000} s after GGA $k at one every ${x.p / 1000} s ($name)") : null);
    }
    await silent("${name}_silent");
  }

  final p0 = x.p, p1 = _period(_other[everyMs]!);
  await run("gga", 0);
  // a stop, and on at the same rate: the verdict stands after each GGA that follows it (R27-A1's rule)
  x.c.skewMs += math.max(3 * lim(), 35000);
  await x.tick();
  x.d.has(x.d.t(_waiting), "into a stop of a receiver that sent GGA only");
  for (var k = 1; k <= 3; k++) {
    x.d.step = "gga_back_$k";
    await ev(() => holds("${x.probe / 1000} s after GGA $k that followed a stop"));
  }
  // the other rate and back, then the other rate after a stop
  x.p = p1;
  await run("gga_rate_${p0}_to_$p1", p0);
  x.p = p0;
  await run("gga_rate_${p1}_to_$p0", p1);
  x.c.skewMs += math.max(3 * lim(), 35000);
  await x.tick();
  x.p = p1;
  await run("gga_stop_${p0}_to_$p1", p0);
}

// R29-A (m) RMC once per period, GGA / GSA / GSV each second: 3 s after an RMC the service
// sends its counts-only "GGA, no RMC" note each second until the next RMC (gga_only_due)
Future<void> _rmcSlowGga(_Cell x) async {
  var n = 0;
  Future<void> epoch(String name, [void Function()? check]) async {
    x.d.step = name;
    x.d.fp.send(x.ev(x.fix));
    await x.d.tester.pump(const Duration(milliseconds: 20));
    var at = 0;
    for (var s = 3000; s < x.probe; s += 1000) {
      x.c.skewMs += s - at;
      at = s;
      x.d.fp.send({"GP_GGA_count": ++n, "gga_only": true});
      await x.d.tester.pump(const Duration(milliseconds: 20));
      await x.tick();
      x.d.hasNot(x.d.t(_noRmc), "${s / 1000} s after an RMC of a receiver that sends one every ${x.p / 1000} s ($name)");
      x.d.hasNot(x.d.t(_waiting), "${s / 1000} s after an RMC of a receiver that sends one every ${x.p / 1000} s ($name)");
    }
    x.c.skewMs += x.probe - at;
    await x.tick();
    check?.call();
    x.c.skewMs += x.p - x.probe;
  }

  for (var i = 0; i < 8; i++) {
    await epoch("rmc_slow_$i", i < 2 ? null : () => x.live("${x.probe / 1000} s after RMC ${i + 1} at one every ${x.p / 1000} s, GGA each second"));
  }
  final want = x.p > trackBreakMs ? 2 : 1;
  x.d.check(x.segs == want, "the track of a receiver with a slow RMC is ${x.segs} lines, not $want");
  x.d.check(x.dist > 20, "Trip distance is ${x.dist.toStringAsFixed(0)} m with a slow RMC");
  await x.silent("rmc_slow_silent");
}

// R29-A (n) the RMC time stands still ([stamp] > 0) or has no date (-1, as the parser gives
// it) while the position moves: the map's line and the Trip distance still follow the marker
Future<void> _timeStuck(_Cell x, int stamp0) async {
  var stamp = stamp0;
  final what = stamp > 0 ? "whose time stands still" : "whose RMC has no date";
  Map<String, Object?> ev() => x.ev(x.fix)..["ANY_rmc_ts"] = stamp;
  final n = math.max(14, (12000 / x.p).ceil());
  for (var i = 0; i < n; i++) {
    x.d.step = "stuck_$i";
    x.d.fp.send(ev());
    await x.d.tester.pump(const Duration(milliseconds: 20));
    x.c.skewMs += x.probe;
    await x.tick();
    if (i >= 2) {
      x.live("after fix ${i + 1} of a receiver $what");
    }
    x.c.skewMs += x.p - x.probe;
  }
  final moved = n * x.p / 1000 * 11; // about 11 m/s
  final last = trackSegments(sessionTrack.pts).last.length;
  x.d.check(last >= 3, "the map's line has $last points (${x.segs} lines) after $n fixes over ${moved.toStringAsFixed(0)} m of a receiver $what");
  x.d.check(x.segs <= 3, "the track of a receiver $what is ${x.segs} lines");
  x.d.check(x.dist > moved / 4, "Trip distance is ${x.dist.toStringAsFixed(0)} m after about ${moved.toStringAsFixed(0)} m of a receiver $what");
  // R30-A1: the figures that are times stay the drive's time, whatever the stamp says
  final ranMs = n * x.p;
  void sane(String when) {
    final ses = tripFigures(sessionTrip).sessionMs, span = plotStats(sessionSamples)?.spanMs ?? -1;
    x.d.check(ses >= ranMs ~/ 2 && ses <= 2 * ranMs + 20000,
        "Trip session time is ${tripDurationText(ses)} $when, ${ranMs / 1000} s into the fixes of a receiver $what");
    x.d.check(span <= 2 * ranMs + 20000, "the scatter samples span ${span / 1000} s $when, ${ranMs / 1000} s into the fixes of a receiver $what");
  }

  sane("while the time does not order fixes");
  // the receiver's time moves again (a date arrives; it runs behind the phone's clock here)
  {
    final n0 = sessionSamples.length, s0 = x.segs, d0 = x.dist;
    final from = stamp > 0 ? stamp + 1000 : x.c.now() - 7000;
    for (var i = 0; i < 6; i++) {
      x.d.step = "unstuck_$i";
      x.d.fp.send(x.ev(x.fix)..["ANY_rmc_ts"] = from + i * x.p);
      await x.d.tester.pump(const Duration(milliseconds: 20));
      x.c.skewMs += x.p;
    }
    x.d.check(sessionSamples.length > n0, "the scatter samples were dropped (${sessionSamples.length}, $n0 before) when the time of a receiver $what moved again");
    x.d.check(x.segs == s0, "the map's line was cut when the time of a receiver $what moved again");
    x.d.check(x.dist > d0, "Trip distance did not grow after the time of a receiver $what moved again");
    sane("after its time moved again");
    stamp = from + 5 * x.p; // and it stands again at its last value, for the rest of the cell
    for (var i = 0; i < math.max(8, (8000 / x.p).ceil()); i++) {
      x.d.step = "stuck_again_$i";
      x.d.fp.send(ev());
      await x.d.tester.pump(const Duration(milliseconds: 20));
      x.c.skewMs += x.p;
    }
    x.d.check(x.segs == s0, "the map's line was cut when the time of a receiver $what stood again");
    sane("after its time stood again");
  }
  // a real gap is still a gap
  final stop = math.max(3 * x.limit, 35000);
  x.c.skewMs += stop - x.p;
  x.d.simT += (stop - x.p) / 1000;
  final s0 = x.segs, d0 = x.dist;
  x.d.fp.send(ev());
  await x.d.tester.pump(const Duration(milliseconds: 20));
  x.d.check(x.segs == s0 + 1, "the map draws a line over ${stop / 1000} s of silence of a receiver $what");
  x.d.check(x.dist == d0, "Trip distance grew over ${stop / 1000} s of silence of a receiver $what");
  x.c.skewMs += x.p;
  await x.silent("stuck_silent");
}

// R29-A (o) a DEMO replay shown here only: positions, epochs without a fix, then nothing
// reaches the screen. The waiting advice of a session's start ("the DEMO file has no NMEA
// positions the app can read") is not true of a file that showed positions.
Future<void> _demoVoidSilence(_Cell x) async {
  const start = "If this stays, the DEMO file has no NMEA positions the app can read.";
  Map<String, Object?> pos() {
    final e = x.ev("off");
    e.remove("mock_send_off");
    e["mock_demo_not_sent"] = true;
    return e;
  }

  for (var i = 0; i < x.warmN; i++) {
    x.d.fp.send(pos());
    await x.d.tester.pump(const Duration(milliseconds: 20));
    x.c.skewMs += x.p;
  }
  await x.tick();
  x.d.step = "demo_positions";
  x.d.has(x.d.t("DEMO - shown here only, nothing is sent"), "premise: a DEMO replay shown here only");
  for (var i = 0; i < 3; i++) {
    x.d.step = "demo_void_$i";
    await x.epoch("void", () => x.d.has(x.d.t(_noFix), "at a DEMO replay's epoch without a fix"));
  }
  final gone = "${(x.limit + 200) / 1000} s after the last epoch (one without a fix) of a DEMO replay that showed positions";
  x.c.skewMs += x.limit + 200 - x.p;
  await x.tick();
  x.d.step = "demo_void_then_silent";
  x.d.has(x.d.t(_waiting), gone);
  x.d.hasNot(x.d.t(_noFix), gone);
  x.d.hasNot(x.d.t(start), gone);
  x.d.hasNot(x.d.t("If this stays, the receiver may not be sending NMEA data."), "$gone: there is no receiver in a replay");
  x.d.check(!positionIsLive(), "the map's marker is drawn as a live position $gone");
}

// R30-A (p) several fixes a second, the time field in whole seconds: every fix of a second
// carries one time (Trip counted a tenth of the way at 10 Hz: each repeated time moved its
// anchor without counting the step)
Future<void> _wholeSecond(_Cell x) async {
  var moved = 0.0;
  double? pLat, pLon;
  final n = math.max(100, 60000 ~/ x.p ~/ 4);
  for (var i = 0; i < n; i++) {
    x.d.step = "whole_$i";
    final e = x.ev(x.fix);
    final ts = e["ANY_rmc_ts"], lat = e["lat"], lon = e["lon"];
    if (ts is int) {
      e["ANY_rmc_ts"] = ts ~/ 1000 * 1000;
    }
    if (lat is double && lon is double) {
      if (pLat != null && pLon != null) {
        moved += tripDistance(pLat, pLon, lat, lon);
      }
      pLat = lat;
      pLon = lon;
    }
    x.d.fp.send(e);
    await x.d.tester.pump(const Duration(milliseconds: 20));
    x.c.skewMs += x.probe;
    if (i % 10 == 9) {
      await x.tick();
      x.live("after fix ${i + 1} of a receiver whose time has whole seconds only");
    }
    x.c.skewMs += x.p - x.probe;
  }
  final ran = n * x.p;
  final f = tripFigures(sessionTrip);
  x.d.check(moved > 20, "premise: the drive moved ${moved.toStringAsFixed(0)} m");
  x.d.check(x.dist > 0.7 * moved && x.dist < 1.2 * moved,
      "Trip distance is ${x.dist.toStringAsFixed(0)} m after ${moved.toStringAsFixed(0)} m at one fix every ${x.p} ms with whole-second times");
  x.d.check(f.sessionMs > ran - 2000 && f.sessionMs <= ran, "Trip session time is ${f.sessionMs} ms after $ran ms");
  x.d.check(f.movingMs > ran ~/ 2 && f.movingMs <= ran, "Trip moving time is ${f.movingMs} ms after $ran ms at about 11 m/s");
  final avg = f.avgMovingSpeed ?? 0, truth = moved / (ran / 1000);
  x.d.check(avg > 0.6 * truth && avg < 1.5 * truth, "Trip average speed is ${avg.toStringAsFixed(1)} m/s, the drive's ${truth.toStringAsFixed(1)} m/s");
  x.d.check(x.segs == 1, "the track is ${x.segs} lines");
  final secs = ran ~/ 1000;
  x.d.check(sessionSamples.length >= secs - 1 && sessionSamples.length <= secs + 1, "${sessionSamples.length} scatter samples after $secs seconds (one per time)");
  await x.silent("whole_second_silent");
}

// R30-A (q) valid fixes under a date years off, then the date is right between two fixes
// (the receiver learned the week): the fixes went on, so do the line, the samples and Trip
Future<void> _dateJump(_Cell x) async {
  const off = 7 * 365 * 86400000;
  final n = x.warmN + 3;
  for (var i = 0; i < n; i++) {
    x.d.step = "old_date_$i";
    final e = x.ev(x.fix);
    final ts = e["ANY_rmc_ts"];
    if (ts is int) {
      e["ANY_rmc_ts"] = ts - off;
    }
    x.d.fp.send(e);
    await x.d.tester.pump(const Duration(milliseconds: 20));
    x.c.skewMs += x.p;
  }
  final s0 = x.segs, d0 = x.dist, n0 = sessionSamples.length;
  for (var i = 0; i < 6; i++) {
    x.d.step = "right_date_$i";
    await x.epoch(x.fix, i < 2 ? null : () => x.live("after fix ${i + 1} under the right date"));
  }
  final ran = (n + 6) * x.p, ses = tripFigures(sessionTrip).sessionMs, span = plotStats(sessionSamples)?.spanMs ?? -1;
  x.d.check(ses <= 2 * ran + 20000, "Trip session time is ${tripDurationText(ses)} after ${ran / 1000} s of fixes whose date changed by 7 years between two of them");
  x.d.check(span <= 2 * ran + 20000, "the scatter samples span ${span / 1000} s after ${ran / 1000} s of fixes whose date changed");
  x.d.check(sessionSamples.length > n0, "premise: samples kept over the date change");
  x.d.check(x.segs == s0, "the map's line was cut where the receiver's date changed between two fixes on time");
  x.d.check(x.dist > d0, "Trip distance did not grow after the date change");
  // a real gap after it is still a gap
  final stop = math.max(3 * x.limit, 35000);
  x.c.skewMs += stop - x.p;
  x.d.simT += (stop - x.p) / 1000;
  final s1 = x.segs, d1 = x.dist;
  x.d.fp.send(x.ev(x.fix));
  await x.d.tester.pump(const Duration(milliseconds: 20));
  x.d.check(x.segs == s1 + 1, "the map draws a line over ${stop / 1000} s of silence after a date change");
  x.d.check(x.dist == d1, "Trip distance grew over ${stop / 1000} s of silence after a date change");
  x.c.skewMs += x.p;
  await x.silent("date_jump_silent");
}

// R30-A (r) epochs without a fix, then the RMC stops while GGA goes on (the service's
// counts-only note, at most one a second): data arrives, so "Waiting for data from the
// receiver ... may not be sending NMEA data" is not true
Future<void> _voidThenGga(_Cell x) async {
  await x.warm();
  for (var i = 0; i < 3; i++) {
    x.d.step = "void_$i";
    await x.epoch("void", () => x.noFix("at an epoch without a fix"));
  }
  final q = math.max(x.p, 1000); // the notes' period
  var n = 0, since = x.p; // ms since the last RMC epoch
  final until = x.limit + 3 * q;
  while (since < until) {
    x.d.step = "gga_${n + 1}";
    x.d.fp.send({"GP_GGA_count": ++n, "gga_only": true});
    await x.d.tester.pump(const Duration(milliseconds: 20));
    await x.tick();
    final why = "${since / 1000} s after the last RMC (one without a fix), at GGA note $n of one every ${q / 1000} s";
    x.d.hasNot(x.d.t(_sending), why);
    if (since >= x.limit + q) {
      x.d.has(x.d.t(_noRmc), why);
      x.d.hasNot(x.d.t(_waiting), why);
      x.d.hasNot(x.d.t(_noFix), why);
      x.d.check(!positionIsLive(), "the map's marker is drawn as a live position $why");
    } else if (since < x.limit) {
      x.d.hasNot(x.d.t(_waiting), why);
    }
    x.c.skewMs += q;
    since += q;
  }
  // the GGA stops too: waiting again
  final lim = math.max(noRmcStaleMs, 2 * q + 1000);
  x.c.skewMs += lim + 200 - q;
  await x.tick();
  x.d.step = "gga_gone";
  x.d.has(x.d.t(_waiting), "${(lim + 200) / 1000} s after the last GGA note");
  x.d.hasNot(x.d.t(_noRmc), "${(lim + 200) / 1000} s after the last GGA note");
  // R31-A1: the marker of the epochs before the notes is an old position, not this moment's
  final gone = "${(lim + 200) / 1000} s after the last GGA note that followed RMC epochs";
  x.d.check(!positionIsLive(), "the map's marker is drawn as a live position $gone");
  await x.mapHint(x.hintOld, gone);
  x.c.skewMs += 4000;
  await x.tick();
  x.d.has(x.d.t(_waiting), "$gone and 4 s");
  x.d.check(!positionIsLive(), "the map's marker is drawn as a live position $gone and 4 s");
  // RMC again: epochs without a fix, then fixes
  x.c.skewMs += 40000;
  x.d.simT += 40 + until / 1000 + lim / 1000;
  for (var i = 0; i < 3; i++) {
    x.d.step = "void_back_$i";
    await x.epoch("void", () => x.noFix("at epoch ${i + 1} without a fix after the RMC came back"));
  }
  for (var i = 0; i < 3; i++) {
    x.d.step = "fix_back_$i";
    await x.epoch(x.fix, () => x.live("after fix ${i + 1} that followed the RMC coming back"));
  }
  await x.silent("void_then_gga_end");
}

// R33-A (t) the "Sent:" rows keep the last sent fix's values (they come only with a sent
// fix): drawn as old once no position is being sent (a tunnel, silence), as the tiles are
Future<void> _sentRows(_Cell x) async {
  const rows = ["Sent: time", "Sent: lat (deg)", "Sent: lon (deg)", "Sent: accuracy (m)"];
  await x.warm();
  await x.d.expand("Sent to Android (advanced)");
  await x.epoch("fix", () {
    for (final en in rows) {
      x.d.check(x.d.detailDim(en) == false, "\"$en\" is drawn as old (${x.d.detailDim(en)}) while positions are sent");
    }
  });
  for (var i = 0; i < 3; i++) {
    x.d.step = "sent_rows_void_$i";
    await x.epoch("void", () {
      x.d.has(x.d.t("NOT SENT - receiver has no fix"), "at an epoch without a fix");
      for (final en in rows) {
        x.d.check(x.d.detailDim(en) == true, "\"$en\" shows the last sent fix's ${x.d.detailText(en)?.data} as a current value under NOT SENT - receiver has no fix");
        x.d.check(x.d.val(en) != x.d.t("No data") && x.d.val(en) != x.d.t("Not sent"), "\"$en\" lost its last sent value");
      }
    });
  }
  x.d.step = "sent_rows_fix_again";
  await x.epoch("fix", () {
    for (final en in rows) {
      x.d.check(x.d.detailDim(en) == false, "\"$en\" is drawn as old after a fix was sent again");
    }
  });
  x.c.skewMs += x.limit + 200 - x.p;
  await x.tick();
  x.d.step = "sent_rows_silent";
  for (final en in rows) {
    x.d.check(x.d.detailDim(en) == true, "\"$en\" is drawn as a current value ${(x.limit + 200) / 1000} s after the last epoch");
  }
}

// R33-A (u) the receiver is switched off and on (auto-reconnect): the session keeps its
// track, and the map preview must not say the session has had no position
Future<void> _reconnectPreview(_Cell x) async {
  await x.warm();
  x.d.check(x.segs > 0 && x.dist > 0, "premise: the session has a track");
  x.d.fp.btConnected = false;
  x.d.fp.autoReconnecting = true;
  await x.d.wait(5);
  x.d.check(find.byType(ConnectScreenConnecting).evaluate().isNotEmpty, "premise: the Connecting screen after the link was lost");
  x.d.fp.autoReconnecting = false;
  x.d.fp.btConnected = true;
  await x.d.wait(3);
  x.d.step = "reconnected_before_fix";
  x.d.check(find.byType(ConnectScreenConnected).evaluate().isNotEmpty, "premise: the Connected screen after the link came back");
  x.d.check(x.segs > 0 && x.dist > 0, "premise: the session kept its track over the reconnect");
  const why = "after a reconnect, over a session that has a track";
  // by the preview's own text (in Japanese the sky view's line holds the same words)
  bool says(String en) => find.descendant(of: find.byType(MapPreviewSection), matching: find.text(x.d.t(en))).evaluate().isNotEmpty;
  x.d.check(!says("No position yet"), "the map preview says \"No position yet\" $why");
  x.d.check(says("Waiting for the receiver's position"), "the map preview does not say it waits for the receiver's position $why");
  await x.epoch("fix");
  x.d.check(!says("Waiting for the receiver's position") && !says("No position yet"), "the map preview has no map after the new link's first fix");
}

/// One cell of the table through the real App. [text]: the text size; [appTick]: the clock
/// tick is the app's own 2 s check.
Future<void> r27aCell(WidgetTester tester, String row, int everyMs, String lang, {double text = 1.0, bool appTick = false}) async {
  tester.view.physicalSize = const Size(360, 640);
  tester.view.devicePixelRatio = 1.0;
  tester.platformDispatcher.textScaleFactorTestValue = text;
  addTearDown(tester.view.reset);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final d = R22aDrive(tester, lang);
  final c = _Clock();
  final x = _Cell(d, c, everyMs, off: row == "sending_off", appTick: appTick);
  final real = clockMs;
  clockMs = c.now;
  try {
    await d.drive(() async {
      await x.connect();
      if (row == "demo_void_silence") {
        d.fp.demoSession = "local";
        d.fp.sessionInfo = {...?d.fp.sessionInfo, "source": "demo"};
        await d.wait(3);
      }
      await switch (row) {
        "steady" => _steady(x),
        "one_void" => _oneVoid(x),
        "fix_islands" => _islands(x),
        "refused" => _refused(x),
        "sending_off" => _sendOff(x),
        "silence" => _silence(x),
        "rate_change" => _rateChange(x, everyMs),
        "burst" => _burst(x),
        "stop_other_rate" => _stopOtherRate(x, everyMs),
        "void_silence" => _voidSilence(x),
        "refused_silence" => _refusedSilence(x),
        "gga_only" => _ggaOnly(x, everyMs),
        "rmc_slow_gga" => _rmcSlowGga(x),
        "time_stuck" => _timeStuck(x, 1700000000000),
        "no_date" => _timeStuck(x, -1),
        "demo_void_silence" => _demoVoidSilence(x),
        "whole_second" => _wholeSecond(x),
        "date_jump" => _dateJump(x),
        "void_then_gga" => _voidThenGga(x),
        "sent_rows" => _sentRows(x),
        "reconnect_preview" => _reconnectPreview(x),
        _ => throw ArgumentError(row),
      };
      await d.mark("end"); // a layout exception at this text size is a problem of the cell
    });
  } finally {
    clockMs = real;
  }
  expect(d.problems, isEmpty, reason: d.problems.join("\n"));
}
