// Corrections (NTRIP) logic for the screens (WP1, Dec 2026): pure functions, no Flutter, no IO.
import 'dart:math' show asin, cos, max, min, sqrt;
import 'l10n.dart';
import 'ntrip_profiles.dart' show ntripPortOf;

/// One stream from a caster's sourcetable STR row (https://software.rtcm-ntrip.org/wiki/STR):
/// 1 mountpoint, 2 identifier, 3 format, 4 format details, 5 carrier, 6 nav systems,
/// 7 network, 8 country, 9 latitude, 10 longitude.
class StreamRow {
  final String mount, ident, format, details, systems, network, country;
  final double? lat, lon;
  final double? km; // from the position known, else null

  const StreamRow(this.mount, this.ident, this.format, this.details, this.systems, this.network, this.country, this.lat,
      this.lon, this.km);
}

double distanceKm(double lat1, double lon1, double lat2, double lon2) {
  const p = 0.017453292519943295;
  final a = 0.5 - cos((lat2 - lat1) * p) / 2 + cos(lat1 * p) * cos(lat2 * p) * (1 - cos((lon2 - lon1) * p)) / 2;
  return 12742 * asin(sqrt(a.clamp(0.0, 1.0)));
}

double? _coord(String s, double lim) {
  final v = double.tryParse(s.trim());
  return v != null && v.isFinite && v.abs() <= lim ? v : null;
}

/// The streams in a sourcetable: STR rows with at least the 10 fields read; other rows
/// (CAS, NET, short or garbled ones) are skipped. Distance is set whenever [ref] is known;
/// [nearestFirst] sorts by it (streams without a position last), else by mountpoint.
List<StreamRow> parseStreamRows(Iterable<Object?> rows, {(double, double)? ref, bool nearestFirst = true}) {
  final out = <StreamRow>[];
  for (final r in rows) {
    final s = '${r ?? ''}'.trim();
    if (!s.startsWith('STR;')) {
      continue;
    }
    final f = s.substring(4).split(';');
    if (f.length < 10 || f[0].trim().isEmpty) {
      continue;
    }
    final lat = _coord(f[8], 90), lon = _coord(f[9], 180);
    final km = ref != null && lat != null && lon != null ? distanceKm(ref.$1, ref.$2, lat, lon) : null;
    out.add(StreamRow(f[0].trim(), f[1].trim(), f[2].trim(), f[3].trim(), f[5].trim(), f[6].trim(), f[7].trim(), lat, lon, km));
  }
  int byName(StreamRow a, StreamRow b) => a.mount.toLowerCase().compareTo(b.mount.toLowerCase());
  if (nearestFirst && ref != null) {
    out.sort((a, b) {
      final x = a.km, y = b.km;
      if (x == null || y == null) {
        return x == null && y == null ? byName(a, b) : (x == null ? 1 : -1);
      }
      final c = x.compareTo(y);
      return c != 0 ? c : byName(a, b);
    });
  } else {
    out.sort(byName);
  }
  return out;
}

/// Every word of [query] must be in the stream's name, place, format, systems, network or country.
List<StreamRow> filterStreams(List<StreamRow> rows, String query) {
  final words = query.toLowerCase().split(RegExp(r'\s+')).where((w) => w.isNotEmpty).toList();
  if (words.isEmpty) {
    return rows;
  }
  return [
    for (final r in rows)
      if (words.every((w) => '${r.mount} ${r.ident} ${r.format} ${r.details} ${r.systems} ${r.network} ${r.country}'
          .toLowerCase()
          .contains(w)))
        r
  ];
}

/// A distance to a station: km, or miles when a feet unit is chosen (as the Trip section).
String kmText(double km, {bool miles = false}) {
  final v = miles ? km / 1.609344 : km;
  return '${v < 10 ? v.toStringAsFixed(1) : '${v.round()}'} ${miles ? 'mi' : 'km'}';
}

/// One stream's second line: format, systems, country, distance (each only when known).
String streamDetail(StreamRow r, {bool miles = false}) => [
      if (r.ident.isNotEmpty) r.ident,
      if (r.format.isNotEmpty) r.format,
      if (r.systems.isNotEmpty) r.systems,
      if (r.country.isNotEmpty) r.country,
      if (r.km != null) kmText(r.km!, miles: miles),
    ].join(' · ');

// ---- the corrections status

String bytesText(int b) {
  if (b < 1024) {
    return '$b B';
  }
  if (b < 1024 * 1024) {
    return '${(b / 1024).toStringAsFixed(1)} KB';
  }
  return '${(b / 1024 / 1024).toStringAsFixed(1)} MB';
}

String durationText(int s) {
  if (s < 60) {
    return '$s s';
  }
  if (s < 3600) {
    return '${s ~/ 60} min ${s % 60} s';
  }
  return '${s ~/ 3600} h ${s % 3600 ~/ 60} min';
}

/// Short names of the common RTCM 3 messages (RTCM 10403.3 message list).
String rtcmName(int t) {
  if (t >= 1071 && t <= 1137) {
    const sys = {107: 'GPS', 108: 'GLONASS', 109: 'Galileo', 110: 'SBAS', 111: 'QZSS', 112: 'BeiDou', 113: 'NavIC'};
    final s = sys[t ~/ 10];
    if (s != null) {
      return '$s MSM${t % 10}';
    }
  }
  const names = {
    1001: 'GPS L1 RTK',
    1002: 'GPS L1 RTK',
    1003: 'GPS L1/L2 RTK',
    1004: 'GPS L1/L2 RTK',
    1005: 'Station position',
    1006: 'Station position + height',
    1007: 'Antenna',
    1008: 'Antenna + serial',
    1009: 'GLONASS L1 RTK',
    1010: 'GLONASS L1 RTK',
    1011: 'GLONASS L1/L2 RTK',
    1012: 'GLONASS L1/L2 RTK',
    1013: 'System parameters',
    1019: 'GPS ephemeris',
    1020: 'GLONASS ephemeris',
    1033: 'Receiver and antenna',
    1041: 'NavIC ephemeris',
    1042: 'BeiDou ephemeris',
    1044: 'QZSS ephemeris',
    1045: 'Galileo F/NAV ephemeris',
    1046: 'Galileo I/NAV ephemeris',
    1230: 'GLONASS biases',
  };
  return names[t] ?? (t >= 4001 && t <= 4095 ? 'Proprietary' : '');
}

/// "1005 Station position x12" per type, by type number; [maxTypes] lines at most.
List<String> rtcmTypeLines(Object? types, {int maxTypes = 40}) {
  if (types is! Map) {
    return const [];
  }
  final e = <(int, int)>[];
  for (final x in types.entries) {
    final t = int.tryParse('${x.key}'), n = x.value;
    if (t != null && n is int) {
      e.add((t, n));
    }
  }
  e.sort((a, b) => a.$1.compareTo(b.$1));
  return [
    for (final (t, n) in e.take(maxTypes))
      '$t${rtcmName(t).isEmpty ? '' : ' ${rtcmName(t)}'} x$n'
  ];
}

int? _int(Object? v) => v is int ? v : (v is num ? v.round() : null);

/// The status block's corrections line, or null when there is nothing to say: corrections
/// off or not set up, or connected with data arriving.
String? correctionsLine({required bool on, required bool ready, required bool connected, Map<Object?, Object?> status = const {}}) {
  if (!on) {
    return null;
  }
  if (!ready) {
    return tr("Corrections: not set up - choose a caster and stream in Settings");
  }
  final reason = status['reason'];
  if (connected) {
    final last = _int(status['last_data_s']);
    if (last != null && last >= 10) {
      return tr("Corrections: connected, no data for {durationText}", {"durationText": durationText(last)});
    }
    return null;
  }
  if (reason is String && reason.isNotEmpty) {
    return tr("Corrections: not connected - {reason}", {"reason": trFrom(reason)});
  }
  return tr("Corrections: not connected yet");
}

/// The corrections source the running session uses, as the service's ntrip_status says it.
class SessionSource {
  final bool on, tls;
  final String type, host, mount;
  final int port;
  const SessionSource({required this.on, this.type = 'ntrip', this.host = '', this.port = -1, this.mount = '', this.tls = false});
}

/// null when the service did not say (no session yet, an older service).
SessionSource? sessionSource(Map<Object?, Object?> s) {
  final on = s['session_on'];
  if (on is! bool) {
    return null;
  }
  final type = s['type'], host = s['host'], port = s['port'], mount = s['mount'];
  if (!on || host is! String || port is! int) {
    return const SessionSource(on: false);
  }
  return SessionSource(on: true, type: type == 'tcp' ? 'tcp' : 'ntrip', host: host, port: port, mount: mount is String ? mount : '', tls: s['tls'] == true);
}

/// The settings no longer describe what the session streams: they were changed after it started
/// (they are read once, at the start), or it was started with other values (Tasker).
bool sourceDiffers(SessionSource s, {required bool on, required String type, required String host, required String port, required String mount, required bool tls}) {
  if (s.on != on) {
    return true;
  }
  if (!on) {
    return false;
  }
  return s.type != type || s.host != host.trim() || s.port != ntripPortOf(port) || s.tls != tls || (type != 'tcp' && s.mount != mount.trim());
}

/// The detail rows of the Corrections section: label and value, unknown as "-".
List<(String, String)> correctionsRows(Map<Object?, Object?> s, {required bool connected}) {
  final bytes = _int(s['bytes']), rate = _int(s['rate_bps']), up = _int(s['up_s']), last = _int(s['last_data_s']);
  return [
    (tr("Received"), bytes == null ? '-' : bytesText(bytes)),
    (tr("Rate"), connected && rate != null ? '$rate B/s' : '-'),
    (tr("Connected for"), connected && up != null ? durationText(up) : '-'),
    (tr("Last data"), last == null ? '-' : tr("{dur} ago", {"dur": durationText(last)})),
  ];
}

// ---- the stream map (WP19): streams placed by their sourcetable position, memory only

/// Markers on the stream map at most (a large caster lists a few thousand streams).
const int streamMapMax = 3000;

/// A stream with a usable position: casters write 0.00 / 0.00 when they give none.
bool streamPlaced(StreamRow r) {
  final la = r.lat, lo = r.lon;
  return la != null && lo != null && !(la == 0 && lo == 0) && la.abs() <= 90 && lo.abs() <= 180;
}

List<StreamRow> placedStreams(List<StreamRow> rows) => rows.where(streamPlaced).take(streamMapMax).toList();

/// The first view (south, west, north, east): around the position and its [near] nearest streams
/// when the position is known, else around every placed stream; null when nothing can be placed.
(double, double, double, double)? streamBounds(List<StreamRow> placed, (double, double)? ref, {int near = 5}) {
  final pts = <(double, double)>[];
  if (ref != null) {
    pts.add(ref);
    final byKm = [...placed]..sort((a, b) => distanceKm(ref.$1, ref.$2, a.lat!, a.lon!).compareTo(distanceKm(ref.$1, ref.$2, b.lat!, b.lon!)));
    pts.addAll(byKm.take(near).map((r) => (r.lat!, r.lon!)));
  } else {
    pts.addAll(placed.map((r) => (r.lat!, r.lon!)));
  }
  if (pts.isEmpty) return null;
  var s = 90.0, w = 180.0, n = -90.0, e = -180.0;
  for (final (la, lo) in pts) {
    s = min(s, la);
    n = max(n, la);
    w = min(w, lo);
    e = max(e, lo);
  }
  return (s, w, n, e);
}
