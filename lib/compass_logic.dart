// The phone's compass for the screen (WP15): the sky plot and the map can turn with the phone.
// Pure: Java (compass_ui_shell) sends the magnetic azimuth of the screen's top edge, this adds
// the declination, smooths, and turns sky plot positions. Both options are off by default.
import 'dart:math' as math;

/// Android's SensorManager.SENSOR_STATUS_* values; at or below low the reading is shown with a
/// note (the phone says its own compass is not to be trusted).
const int compassAccUnreliable = 0;
const int compassAccLow = 1;

/// Share of a new reading in the shown heading (the sensor already sends at most 10 a second).
const double compassSmoothing = 0.35;

/// One reading from the shell: magnetic azimuth of the screen's top in degrees, and Android's
/// accuracy for it. [none] = the phone has no rotation vector sensor.
class CompassReading {
  final double azMag;
  final int acc;
  final bool none;
  const CompassReading(this.azMag, this.acc, {this.none = false});
}

/// A compass event from Java, or null for anything malformed (never a made-up heading).
CompassReading? compassEventOf(Object? e) {
  if (e is! Map) {
    return null;
  }
  if (e["none"] == true) {
    return const CompassReading(double.nan, compassAccUnreliable, none: true);
  }
  final a = e["az_mag"], acc = e["acc"];
  if (a is! num || !a.isFinite || a < -360 || a > 720) {
    return null;
  }
  return CompassReading(norm360(a.toDouble()), acc is int && acc >= 0 && acc <= 3 ? acc : compassAccUnreliable);
}

/// [a] in 0 <= a < 360.
double norm360(double a) {
  final r = a % 360;
  return r < 0 ? r + 360 : r;
}

/// The smallest signed turn from [from] to [to], -180 < t <= 180.
double turnDeg(double from, double to) {
  final t = norm360(to - from);
  return t > 180 ? t - 360 : t;
}

/// True azimuth from a magnetic one: plus the declination (east positive). Unknown declination
/// (no position yet) leaves it magnetic; [trueNorth] says which it is.
({double az, bool trueNorth}) trueAzimuth(double azMag, double? declination) {
  if (declination == null || !declination.isFinite || declination.abs() > 180) {
    return (az: norm360(azMag), trueNorth: false);
  }
  return (az: norm360(azMag + declination), trueNorth: true);
}

/// The shown heading after a new reading: moves [compassSmoothing] of the way along the shorter
/// turn, so 359 -> 1 goes through north, never round the circle. The first reading is taken as is.
double compassSmooth(double? shown, double next) {
  if (shown == null || !shown.isFinite) {
    return norm360(next);
  }
  return norm360(shown + compassSmoothing * turnDeg(shown, next));
}

/// A sky plot position ([x] east, [y] north, unit circle) as drawn with [heading] at the top:
/// a satellite straight ahead of the phone is at (0, 1).
(double, double) skyTurned((double, double) xy, double heading) {
  final h = heading * math.pi / 180;
  final c = math.cos(h), s = math.sin(h);
  return (xy.$1 * c - xy.$2 * s, xy.$1 * s + xy.$2 * c);
}

/// The map's rotation for heading-up: flutter_map turns the map by this many degrees.
double mapRotationFor(double heading) {
  final r = -norm360(heading);
  return r <= -180 ? r + 360 : r;
}

/// Turn the map only for a change of at least this many degrees (each turn redraws every tile).
const double mapTurnStepDeg = 1;

bool mapTurnDue(double current, double wanted) => turnDeg(current, wanted).abs() >= mapTurnStepDeg;

/// Whole degrees for a label, 0..359.
int headingWhole(double h) => norm360(h).round() % 360;
