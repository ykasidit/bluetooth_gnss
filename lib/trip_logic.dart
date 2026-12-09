// Trip figures of the session (WP15): distance, session time, moving time, average and maximum
// speed, ascent and descent. Memory only, reset with every new session (session_plot.dart).
// Pure: fixes in (receiver time, antenna position), figures out; no IO, no clock.
//
// Noise rules (a still receiver wanders by its accuracy):
// - distance: a fix counts only once it is farther from the last counted point than the
//   horizontal accuracy (at least [tripMinStepM], at most [tripMaxStepM]); the wander inside
//   that circle adds nothing.
// - a gap over [tripGapMs] (two intervals and a second of a slower receiver, [fixBreakFor]),
//   or time going back, restarts from the next fix: the distance over a
//   gap (tunnel, lost link) is not counted, and the gap is not moving time.
// - maximum speed: the smaller of two following speeds, so a one-epoch spike never counts.
// - ascent / descent: a height change counts once it is larger than the vertical accuracy
//   (at least [tripMinClimbM], at most [tripMaxClimbM]) from the last counted height.
import 'dart:math' as math;

import 'plot_logic.dart' show fixBreakFor;

const tripGapMs = 5000;
const tripMinStepM = 1.0;
const tripMaxStepM = 25.0;
const tripMinClimbM = 3.0;
const tripMaxClimbM = 20.0;

/// Moving: above this speed (m/s), or the way to a counted step when the receiver sends no speed.
const tripMovingMs = 0.5;

/// Speeds above this (m/s, ~1800 km/h) are a receiver's error, never a maximum.
const tripSpeedMax = 500.0;

class TripState {
  double distanceM = 0;
  int sessionMs = 0;
  int lastMs = -1;
  int movingMs = 0;
  double maxSpeed = 0;
  double ascentM = 0;
  double descentM = 0;
  // the last counted point and height, the previous speed
  double? _aLat, _aLon, _aAlt;
  double? _prevSpeed;
  // time since the last counted step over epochs that carried no speed
  int _pendMs = 0;
  // the two steps before the last fix, 0 = none: the receiver's interval
  int _prevDt = 0, _prev2Dt = 0;

  /// An epoch without a fix came since the last fix ([tripNoFix]).
  bool _noFix = false;
}

/// Figures to show.
class TripFigures {
  final double distanceM;
  final int sessionMs;
  final int movingMs;
  final double? avgMovingSpeed; // m/s, null before any moving time
  final double maxSpeed; // m/s
  final double ascentM, descentM;
  const TripFigures(this.distanceM, this.sessionMs, this.movingMs, this.avgMovingSpeed, this.maxSpeed, this.ascentM, this.descentM);
}

bool _ok(double? v) => v != null && v.isFinite;

double tripDistance(double lat1, double lon1, double lat2, double lon2) {
  const r = 6371008.8; // mean earth radius
  final p1 = lat1 * math.pi / 180, p2 = lat2 * math.pi / 180;
  final dp = p2 - p1, dl = (lon2 - lon1) * math.pi / 180;
  final a = math.sin(dp / 2) * math.sin(dp / 2) + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) * math.sin(dl / 2);
  return 2 * r * math.asin(math.min(1.0, math.sqrt(a)));
}

/// One valid fix. [tMs] the receiver's fix time; [speed] m/s, [accH] / [accV] metres, each
/// null when not sent. Bad input (NaN, out-of-range position) is ignored.
void tripStep(TripState s, int tMs, double lat, double lon, {double? alt, double? speed, double? accH, double? accV}) {
  if (!lat.isFinite || !lon.isFinite || lat.abs() > 90 || lon.abs() > 180) {
    return;
  }
  if (tMs == s.lastMs) {
    // the same time again is the same epoch (a time field in whole seconds at several fixes
    // a second): taken as a new start it moved the anchor without counting the step, a
    // tenth of the way at 10 Hz (R30-A3)
    return;
  }
  final stepMs = s.lastMs >= 0 && tMs > s.lastMs ? tMs - s.lastMs : 0;
  final gap = s.lastMs < 0 || tMs < s.lastMs || stepMs > fixBreakFor(s._prevDt, s._prev2Dt);
  s._prev2Dt = s._prevDt;
  s._prevDt = s._noFix ? 0 : stepMs;
  s._noFix = false;
  // session time counts every forward step, gaps included; time going back (a receiver reset)
  // adds nothing and the clock goes on from there
  if (s.lastMs >= 0 && tMs > s.lastMs) {
    s.sessionMs += tMs - s.lastMs;
  }
  final dt = gap ? 0 : tMs - s.lastMs;
  s.lastMs = tMs;
  final sp = _ok(speed) && speed! >= 0 && speed <= tripSpeedMax ? speed : null;
  if (gap) {
    s._aLat = lat;
    s._aLon = lon;
    s._aAlt = _ok(alt) ? alt : null;
    s._prevSpeed = sp;
    s._pendMs = 0;
    return;
  }
  final step = math.max(tripMinStepM, math.min(tripMaxStepM, _ok(accH) && accH! > 0 ? accH : tripMinStepM));
  final d = tripDistance(s._aLat!, s._aLon!, lat, lon);
  var counted = false;
  if (d > step) {
    s.distanceM += d;
    s._aLat = lat;
    s._aLon = lon;
    counted = true;
  }
  if (sp != null) {
    s._pendMs = 0;
    if (sp > tripMovingMs) {
      s.movingMs += dt;
    }
  } else {
    // no speed: a counted step is moving for the epochs it took to leave the accuracy circle,
    // unless that is slower than the moving speed (a wait, then one step: its last epoch only)
    s._pendMs += dt;
    if (counted) {
      s.movingMs += d * 1000 > tripMovingMs * s._pendMs ? s._pendMs : dt;
      s._pendMs = 0;
    }
  }
  if (sp != null && s._prevSpeed != null) {
    s.maxSpeed = math.max(s.maxSpeed, math.min(sp, s._prevSpeed!));
  }
  s._prevSpeed = sp;
  if (_ok(alt)) {
    if (s._aAlt == null) {
      s._aAlt = alt;
    } else {
      final climb = math.max(tripMinClimbM, math.min(tripMaxClimbM, _ok(accV) && accV! > 0 ? accV : tripMinClimbM));
      final dh = alt! - s._aAlt!;
      if (dh > climb) {
        s.ascentM += dh;
        s._aAlt = alt;
      } else if (dh < -climb) {
        s.descentM -= dh;
        s._aAlt = alt;
      }
    }
  }
}

TripFigures tripFigures(TripState s) => TripFigures(
      s.distanceM,
      s.sessionMs,
      s.movingMs,
      s.movingMs <= 0 ? null : s.distanceM / (s.movingMs / 1000),
      s.maxSpeed,
      s.ascentM,
      s.descentM,
    );

/// The receiver sent an epoch without a fix: the step to the next fix is not its interval
/// (as trackNoFix, R25-A1).
void tripNoFix(TripState s) {
  s._noFix = true;
}

void tripClear(TripState s) {
  s.distanceM = 0;
  s.sessionMs = 0;
  s.lastMs = -1;
  s.movingMs = 0;
  s.maxSpeed = 0;
  s.ascentM = 0;
  s.descentM = 0;
  s._aLat = s._aLon = s._aAlt = null;
  s._prevSpeed = null;
  s._pendMs = 0;
  s._prevDt = 0;
  s._prev2Dt = 0;
  s._noFix = false;
}

/// Distance in the person's length family: km / m, or mi / ft for any feet unit.
/// [foot] and [footSym]: the chosen foot (US survey feet: 1200/3937 m, "ftUS").
(String, String) tripDistanceText(double m, bool feet, {double foot = 0.3048, String footSym = "ft"}) {
  if (!m.isFinite) {
    return ("-", feet ? "mi" : "km");
  }
  if (feet) {
    final ft = m / foot;
    return ft < 1000 ? (ft.toStringAsFixed(0), footSym) : ((m / 1609.344).toStringAsFixed(2), "mi");
  }
  return m < 1000 ? (m.toStringAsFixed(0), "m") : ((m / 1000).toStringAsFixed(2), "km");
}

/// "1:02:03" or "02:03" from milliseconds.
String tripDurationText(int ms) {
  final s = ms < 0 ? 0 : ms ~/ 1000;
  String two(int x) => x.toString().padLeft(2, "0");
  final h = s ~/ 3600, m = (s % 3600) ~/ 60, sec = s % 60;
  return h > 0 ? "$h:${two(m)}:${two(sec)}" : "${two(m)}:${two(sec)}";
}
