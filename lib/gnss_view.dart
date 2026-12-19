// Satellites in view and positions by system, from the parser's "sats" and "pos_by_sys"
// (rust nmea_parser.rs sats_json / pos_by_sys_json), and the fixed-width readout texts.
// Pure: no Flutter widgets, no IO.
import 'dart:math' as math;

import 'package:latlong2/latlong.dart';

class Sat {
  final String sys; // talker id: GP, GL, GA, GB, GQ, GI
  final int prn;
  final double? el; // degrees
  final double? az; // degrees
  final double? cn0; // dB-Hz (the GSV "SNR" field)
  final bool used;
  /// C/N0 per NMEA 4.10 signal ID, ascending id; empty when the receiver sends no signal IDs
  final List<(int, double)> sigs;
  const Sat(this.sys, this.prn, this.el, this.az, this.cn0, this.used, [this.sigs = const []]);
}

/// Signals kept per satellite (a receiver tracks at most a handful of bands).
const maxSigs = 8;

/// The parser's "sigs": [[id, cn0], ...]; bad pairs skipped, at most [maxSigs], ascending id.
List<(int, double)> parseSigs(Object? v) {
  if (v is! List) {
    return const [];
  }
  final out = <(int, double)>[];
  for (final p in v) {
    if (out.length >= maxSigs) {
      break;
    }
    if (p is! List || p.length != 2) {
      continue;
    }
    final id = p[0], cn0 = _num(p[1], 0, 99);
    if (id is! int || id < 1 || id > 15 || cn0 == null || out.any((e) => e.$1 == id)) {
      continue;
    }
    out.add((id, cn0));
  }
  out.sort((a, b) => a.$1.compareTo(b.$1));
  return out;
}

/// At most this many satellites are kept (nmea 0.7 keeps 58).
const maxSats = 64;

/// Display order of systems.
const sysOrder = ["GP", "GL", "GA", "GB", "GQ", "GI"];

double? _num(Object? v, double lo, double hi) {
  if (v is! num || !v.isFinite) {
    return null;
  }
  final d = v.toDouble();
  return d < lo || d > hi ? null : d;
}

/// The parser's list, checked entry by entry; a malformed entry is skipped, never thrown.
/// Null when [v] is not a list (the event carried no satellite update).
List<Sat>? parseSats(Object? v) {
  if (v is! List) {
    return null;
  }
  final out = <Sat>[];
  for (final e in v) {
    if (out.length >= maxSats) {
      break;
    }
    if (e is! Map) {
      continue;
    }
    final sys = e["sys"];
    final prn = e["prn"];
    if (sys is! String || !sysOrder.contains(sys) || prn is! int || prn <= 0 || prn > 999 || out.any((s) => s.sys == sys && s.prn == prn)) {
      continue; // a repeated satellite: the first is kept (the order then does not hang on the sort)
    }
    out.add(Sat(sys, prn, _num(e["el"], -90, 90), _num(e["az"], 0, 360), _num(e["cn0"], 0, 99), e["used"] == true, parseSigs(e["sigs"])));
  }
  out.sort((a, b) {
    final s = sysOrder.indexOf(a.sys).compareTo(sysOrder.indexOf(b.sys));
    return s != 0 ? s : a.prn.compareTo(b.prn);
  });
  return out;
}

/// Satellites of one system that the receiver's GSA name as used in the fix, at most this many.
const maxUsedPrns = 64;

/// The parser's `used_prns` ({"GP": [2, 5], ...}, R40-3) in display order: systems of
/// [sysOrder] only, satellite numbers 1..999 ascending without repeats, at most
/// [maxUsedPrns] each; a system without a valid number is left out. Empty when not a map.
List<(String, List<int>)> parseUsedPrns(Object? v) {
  if (v is! Map) {
    return const [];
  }
  final out = <(String, List<int>)>[];
  for (final sys in sysOrder) {
    final l = v[sys];
    if (l is! List) {
      continue;
    }
    final prns = <int>{};
    for (final p in l) {
      if (prns.length >= maxUsedPrns) {
        break;
      }
      if (p is int && p > 0 && p <= 999) {
        prns.add(p);
      }
    }
    if (prns.isNotEmpty) {
      out.add((sys, prns.toList()..sort()));
    }
  }
  return out;
}

bool sameUsedPrns(List<(String, List<int>)> a, List<(String, List<int>)> b) {
  if (a.length != b.length) {
    return false;
  }
  for (var i = 0; i < a.length; i++) {
    if (a[i].$1 != b[i].$1 || a[i].$2.length != b[i].$2.length) {
      return false;
    }
    for (var j = 0; j < a[i].$2.length; j++) {
      if (a[i].$2[j] != b[i].$2[j]) {
        return false;
      }
    }
  }
  return true;
}

/// Per system: (used, in view), in display order, only systems that have satellites.
List<(String, int, int)> satSummary(List<Sat> sats) {
  final r = <(String, int, int)>[];
  for (final s in sysOrder) {
    final of = sats.where((x) => x.sys == s);
    if (of.isEmpty) {
      continue;
    }
    r.add((s, of.where((x) => x.used).length, of.length));
  }
  return r;
}

/// {"GN": [lat, lon], ...} -> positions; bad entries skipped. Null when not a map.
/// The per-system positions moved as the marker is (the shown position minus the receiver's:
/// test offset and hold), so they keep their place around the marker; raw when the event has
/// no mock fields. Not "sent minus base": the sent position also carries the datum
/// transformation, which the marker does not (R16-A5).
Map<String, LatLng> shiftPosBySys(Map<String, LatLng> by, Map<dynamic, dynamic> ev) {
  final bl = ev["mock_location_base_lat"], bo = ev["mock_location_base_lon"];
  // a mocked fix has the service's own datum mark only while a datum moves what is sent
  final datum = ev["mock_datum"] != null;
  final sl = datum ? ev["lat"] : ev["mock_location_set_lat"], so = datum ? ev["lon"] : ev["mock_location_set_lon"];
  if (by.isEmpty || bl is! num || bo is! num || sl is! num || so is! num) {
    return by;
  }
  final dl = sl - bl, dlo = so - bo;
  if (!dl.isFinite || !dlo.isFinite || (dl == 0 && dlo == 0)) {
    return by;
  }
  return by.map((k, p) => MapEntry(k, LatLng(p.latitude + dl, p.longitude + dlo)));
}

Map<String, LatLng>? parsePosBySys(Object? v) {
  if (v is! Map) {
    return null;
  }
  final out = <String, LatLng>{};
  for (final e in v.entries) {
    final k = e.key;
    final p = e.value;
    if (k is! String || k.length != 2 || p is! List || p.length != 2) {
      continue;
    }
    final la = _num(p[0], -90, 90);
    final lo = _num(p[1], -180, 180);
    if (la != null && lo != null) {
      out[k] = LatLng(la, lo);
    }
  }
  return out;
}

/// "48.1173000" and "N"/"S" (or "E"/"W"); "-" and "" when unknown. Fixed 7 decimals (~1 cm).
(String, String) latText(Object? v) => _hemi(v, 90, "N", "S");
(String, String) lonText(Object? v) => _hemi(v, 180, "E", "W");

(String, String) _hemi(Object? v, double max, String pos, String neg) {
  if (v is! num || !v.isFinite || v.abs() > max) {
    return ("-", "");
  }
  return (v.abs().toStringAsFixed(7), v < 0 ? neg : pos);
}

/// A number with fixed decimals, or "-" when the receiver did not send it.
String fixed(Object? v, int digits) => v is num && v.isFinite ? v.toStringAsFixed(digits) : "-";

/// UTC time of day from a millisecond timestamp: "14:29:58.26".
String utcText(Object? ms) {
  if (ms is! int || ms <= 0) {
    return "-";
  }
  final t = DateTime.fromMillisecondsSinceEpoch(ms, isUtc: true);
  String two(int x) => x.toString().padLeft(2, "0");
  return "${two(t.hour)}:${two(t.minute)}:${two(t.second)}.${two(t.millisecond ~/ 10)}";
}

/// UTC date from a millisecond timestamp: "2026-12-06".
String utcDateText(Object? ms) {
  if (ms is! int || ms <= 0) {
    return "-";
  }
  final t = DateTime.fromMillisecondsSinceEpoch(ms, isUtc: true);
  return "${t.year}-${t.month.toString().padLeft(2, "0")}-${t.day.toString().padLeft(2, "0")}";
}

/// Course only when moving, as the service sends it to Android (bluetooth_gnss_service setMock:
/// bearing only above 1.5 m/s); the readout shows the same so both agree.
const headingMinSpeedMs = 1.5;
double? headingOf(Object? course, Object? speedMs) {
  if (course is! num || !course.isFinite || speedMs is! num || !speedMs.isFinite || speedMs <= headingMinSpeedMs) {
    return null;
  }
  return course.toDouble() % 360;
}

/// Sky plot position of a satellite: unit-circle x (east) and y (north) from azimuth and
/// elevation, the zenith in the centre and the horizon on the rim. Null without both angles.
(double, double)? skyXY(Sat s) {
  final el = s.el, az = s.az;
  if (el == null || az == null || el < 0) {
    return null;
  }
  final r = (90 - el) / 90;
  final a = az * math.pi / 180;
  return (r * math.sin(a), r * math.cos(a));
}
