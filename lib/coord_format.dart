// How positions, lengths and times are shown (Settings > Look): coordinate format, UTM,
// metric or feet, UTC or local time. Pure: no Flutter widgets, no IO.
import 'dart:math' as math;
import 'l10n.dart';

enum CoordFormat { dd, dm, dms }

/// Settings value -> format; anything unknown is decimal degrees.
CoordFormat coordFormatOf(Object? pref) => switch (pref) {
      "dm" => CoordFormat.dm,
      "dms" => CoordFormat.dms,
      _ => CoordFormat.dd,
    };

Map<String, String> get coordFormatLabels => {
  "dd": tr("Degrees (48.11730)"),
  "dm": tr("Deg min (48\u00b0 07.038')"),
  "dms": tr("Deg min sec (48\u00b0 07' 02.3\")"),
};

/// Latitude in [f] and "N"/"S"; ("-", "") when unknown.
(String, String) latFmt(Object? v, CoordFormat f) => _angle(v, 90, "N", "S", f);

/// Longitude in [f] and "E"/"W"; ("-", "") when unknown.
(String, String) lonFmt(Object? v, CoordFormat f) => _angle(v, 180, "E", "W", f);

String _two(int x) => x.toString().padLeft(2, "0");

(String, String) _angle(Object? v, double max, String pos, String neg, CoordFormat f) {
  if (v is! num || !v.isFinite || v.abs() > max) {
    return ("-", "");
  }
  final a = v.abs().toDouble();
  final hemi = v < 0 ? neg : pos;
  switch (f) {
    case CoordFormat.dd:
      return (a.toStringAsFixed(7), hemi); // ~1 cm
    case CoordFormat.dm:
      // in whole 1e-5 minutes (~2 cm) so the rounding carries: never "60.00000'"
      final u = (a * 60 * 100000).round();
      final d = u ~/ (60 * 100000);
      final m = u % (60 * 100000);
      return ("$d° ${_two(m ~/ 100000)}.${(m % 100000).toString().padLeft(5, "0")}'", hemi);
    case CoordFormat.dms:
      // in whole milliseconds of arc (~3 cm): never "60.000\""
      final u = (a * 3600 * 1000).round();
      final d = u ~/ 3600000;
      final r = u % 3600000;
      final m = r ~/ 60000;
      final s = r % 60000;
      return ("$d° ${_two(m)}' ${_two(s ~/ 1000)}.${(s % 1000).toString().padLeft(3, "0")}\"", hemi);
  }
}

/// Copy / share text of a position: "48.1173000,11.5166667" in decimal degrees (what map links
/// take), "48 07.03800' N, 11 31.00000' E" style otherwise; "" when unknown.
String positionText(Object? lat, Object? lon, CoordFormat f) {
  final (la, ns) = latFmt(lat, f);
  final (lo, ew) = lonFmt(lon, f);
  if (la == "-" || lo == "-" || lat is! num || lon is! num) {
    return "";
  }
  if (f == CoordFormat.dd) {
    return "${lat.toStringAsFixed(7)},${lon.toStringAsFixed(7)}";
  }
  return "$la $ns, $lo $ew";
}

/// A UTM position: zone with its latitude band ("31U"), easting and northing in metres.
class Utm {
  final int zone;
  final String band;
  final double easting;
  final double northing;
  const Utm(this.zone, this.band, this.easting, this.northing);
  String get zoneText => "$zone$band";
}

/// UTM zone of a position, with the Norway (32V) and Svalbard (31X/33X/35X/37X) exceptions.
int utmZone(double lat, double lon) {
  var z = ((lon + 180) / 6).floor() + 1;
  if (z > 60) {
    z = 60; // lon 180 exactly
  }
  if (lat >= 56 && lat < 64 && lon >= 3 && lon < 12) {
    return 32;
  }
  if (lat >= 72 && lat <= 84 && lon >= 0 && lon < 42) {
    if (lon < 9) {
      return 31;
    }
    if (lon < 21) {
      return 33;
    }
    if (lon < 33) {
      return 35;
    }
    return 37;
  }
  return z;
}

const _bands = "CDEFGHJKLMNPQRSTUVWXX"; // 8 degrees each from 80 S; X spans 72..84 N

double _sinh(double x) => (math.exp(x) - math.exp(-x)) / 2;
double _cosh(double x) => (math.exp(x) + math.exp(-x)) / 2;
double _atanh(double x) => 0.5 * math.log((1 + x) / (1 - x));

/// WGS84 latitude / longitude -> UTM (Krueger series to n^4, Karney 2011: well under 1 mm in a
/// zone). Null outside 80 S .. 84 N (the polar UPS grid is not done) or when unknown.
Utm? utmOf(Object? latV, Object? lonV) {
  if (latV is! num || lonV is! num || !latV.isFinite || !lonV.isFinite) {
    return null;
  }
  final lat = latV.toDouble(), lon = lonV.toDouble();
  if (lat < -80 || lat > 84 || lon < -180 || lon > 180) {
    return null;
  }
  const a = 6378137.0, f = 1 / 298.257223563, k0 = 0.9996;
  const n = f / (2 - f);
  final n2 = n * n, n3 = n2 * n, n4 = n3 * n;
  final bigA = a / (1 + n) * (1 + n2 / 4 + n4 / 64);
  final alpha = [
    n / 2 - 2 / 3 * n2 + 5 / 16 * n3 + 41 / 180 * n4,
    13 / 48 * n2 - 3 / 5 * n3 + 557 / 1440 * n4,
    61 / 240 * n3 - 103 / 140 * n4,
    49561 / 161280 * n4,
  ];
  final zone = utmZone(lat, lon);
  final lon0 = (zone - 1) * 6 - 180 + 3;
  final phi = lat * math.pi / 180;
  final lam = (lon - lon0) * math.pi / 180;
  final c = 2 * math.sqrt(n) / (1 + n);
  final sp = math.sin(phi);
  final t = _sinh(_atanh(sp) - c * _atanh(c * sp));
  final xi = math.atan2(t, math.cos(lam));
  final eta = _atanh(math.sin(lam) / math.sqrt(1 + t * t));
  var e = eta, nn = xi;
  for (var j = 1; j <= 4; j++) {
    e += alpha[j - 1] * math.cos(2 * j * xi) * _sinh(2 * j * eta);
    nn += alpha[j - 1] * math.sin(2 * j * xi) * _cosh(2 * j * eta);
  }
  final easting = 500000 + k0 * bigA * e;
  final northing = (lat < 0 ? 10000000 : 0) + k0 * bigA * nn;
  final band = _bands[((lat + 80) / 8).floor().clamp(0, _bands.length - 1)];
  return Utm(zone, band, easting, northing);
}

/// metric; international feet (decimal); feet and inches (international foot); US survey feet.
enum LenUnit { metric, feet, feetInches, usFeet }

/// Pref values of [LenUnit] (Settings > Look, alarm args): anything unknown is metric.
const Map<LenUnit, String> lenUnitPref = {LenUnit.metric: "metric", LenUnit.feet: "feet", LenUnit.feetInches: "ft_in", LenUnit.usFeet: "us_ft"};

LenUnit lenUnitOf(Object? pref) => switch (pref) {
      "feet" => LenUnit.feet,
      "ft_in" => LenUnit.feetInches,
      "us_ft" => LenUnit.usFeet,
      _ => LenUnit.metric,
    };

Map<String, String> get lenUnitLabels => {
      "metric": tr("Metres"),
      "feet": tr("Feet"),
      "ft_in": tr("Feet and inches"),
      "us_ft": tr("US survey feet"),
    };

/// International foot.
const metresPerFoot = 0.3048;

/// US survey foot (1200/3937 m, NIST; still used by some US state plane grids).
const metresPerUsFoot = 1200 / 3937;

/// Inch (international).
const metresPerInch = 0.0254;

/// True for every unit shown in feet (decimal or with inches).
bool isFeetUnit(LenUnit u) => u != LenUnit.metric;

/// Numbers of [u] in one metre: charts and rings draw in these (feet and inches draw in feet).
double lenPerMetre(LenUnit u) => switch (u) {
      LenUnit.metric => 1.0,
      LenUnit.usFeet => 1 / metresPerUsFoot,
      _ => 1 / metresPerFoot,
    };

/// The unit word after a decimal number of [u] ("m", "ft", "ftUS"; feet and inches: "ft").
String lenSym(LenUnit u) => switch (u) {
      LenUnit.metric => "m",
      LenUnit.usFeet => "ftUS",
      _ => "ft",
    };

/// Feet and inches: `5' 3.2"`, `-0' 0.5"`; the inch decimals follow [digits] of a metre value
/// (2 -> 1 decimal, 3 -> 2). Rounded as a whole, so never `12.0"`.
String feetInchesText(double metres, int digits) {
  final d = digits <= 1 ? 0 : (digits - 1).clamp(0, 3);
  final scale = math.pow(10, d).toInt();
  final total = (metres.abs() / metresPerInch * scale).round();
  final perFoot = 12 * scale;
  final ft = total ~/ perFoot;
  final inch = (total % perFoot) / scale;
  final sign = metres < 0 && total > 0 ? "-" : "";
  return "$sign$ft' ${inch.toStringAsFixed(d)}\"";
}

/// A length from metres in [u] with fixed decimals, and its unit; ("-", unit) when unknown.
/// Feet and inches carry their marks in the value and an empty unit.
(String, String) lenText(Object? metres, LenUnit u, int digits) {
  final unit = u == LenUnit.feetInches ? "" : lenSym(u);
  if (metres is! num || !metres.isFinite) {
    return ("-", unit);
  }
  if (u == LenUnit.feetInches) {
    return (feetInchesText(metres.toDouble(), digits), unit);
  }
  return ((metres * lenPerMetre(u)).toStringAsFixed(digits), unit);
}

/// A length for the big tiles: one decimal from 1 up, two below, three where two would read
/// 0.00 or 0.01-0.09 (an RTK accuracy of 14 mm is "0.014", never "0.0").
(String, String) lenGlance(Object? metres, LenUnit u) {
  if (metres is! num || !metres.isFinite) {
    return lenText(metres, u, 1);
  }
  final v = (metres * lenPerMetre(u)).abs();
  return lenText(metres, u, v >= 0.995 || v == 0 ? 1 : (v >= 0.095 ? 2 : 3));
}

enum TimeRef { utc, local }

TimeRef timeRefOf(Object? pref) => pref == "local" ? TimeRef.local : TimeRef.utc;

Map<String, String> get timeRefLabels => {"utc": "UTC", "local": tr("This device's time zone")};

DateTime? _at(Object? ms, TimeRef r) {
  if (ms is! int || ms <= 0) {
    return null;
  }
  return DateTime.fromMillisecondsSinceEpoch(ms, isUtc: r == TimeRef.utc);
}

/// "14:29:58.26" in UTC or local time; "-" when unknown.
String timeOfDayText(Object? ms, TimeRef r) {
  final t = _at(ms, r);
  if (t == null) {
    return "-";
  }
  return "${_two(t.hour)}:${_two(t.minute)}:${_two(t.second)}.${_two(t.millisecond ~/ 10)}";
}

/// "2026-12-06" in UTC or local time; "-" when unknown.
String dateText(Object? ms, TimeRef r) {
  final t = _at(ms, r);
  if (t == null) {
    return "-";
  }
  return "${t.year}-${_two(t.month)}-${_two(t.day)}";
}

/// Row labels for the time rows.
String timeLabel(TimeRef r) => r == TimeRef.utc ? tr("UTC time") : tr("Local time");
String dateLabel(TimeRef r) => r == TimeRef.utc ? tr("UTC date") : tr("Local date");
