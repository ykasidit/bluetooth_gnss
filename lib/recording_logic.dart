// Track recording (WP5), pure: the options sent to the service (Java track_rules reads them),
// which files of the logs folder are recordings, their list and the texts the screens show.
// No widgets, no IO.
import 'package:pref/pref.dart';

import 'track_export.dart';
import 'track_layers.dart';
import 'l10n.dart';

/// "Every fix" and the offered intervals in seconds (Java track_rules.INTERVALS_S).
const List<int> recIntervals = [0, 1, 2, 5, 10, 30, 60];
const List<int> recMinSpeeds = [0, 2, 5, 10, 20, 50]; // km/h, 0 = off
const List<int> recMaxFileMbs = [0, 10, 50, 100, 500, 1000]; // 0 = no limit
const List<int> recSpaceMbs = [0, 200, 500, 1000, 2000, 5000, 10000]; // 0 = no cap

int _pick(Object? v, List<int> offered) {
  final n = v is int ? v : int.tryParse("${v ?? ""}");
  return n != null && offered.contains(n) ? n : 0;
}

/// The files a recording writes (WP12), one switch each under 'log_bt_rx', with their defaults
/// (Java track_files.from_args): the location CSV and the raw log as before, the rest off.
const Map<String, bool> recFileTypes = {
  "rec_csv": true,
  "rec_raw": true,
  "rec_gpx": false,
  "rec_geojson": false,
  "rec_kml": false,
  "rec_nmea": false,
};

bool _on(BasePrefService p, String k) {
  final v = p.get<Object>(k);
  return v is bool ? v : recFileTypes[k]!;
}

/// The file switches as sent to the service.
Map<String, bool> recTypes(BasePrefService p) => {for (final k in recFileTypes.keys) k: _on(p, k)};

/// Some file is switched on: with none, recording on records nothing.
bool recAnyType(Map<String, bool> types) => types.values.any((v) => v);

/// Neither the location CSV nor a GPX / KML file: a recording cannot be shared as GPX or KML.
bool recNoShareable(Map<String, bool> t) => t["rec_csv"] != true && t["rec_gpx"] != true && t["rec_kml"] != true;

/// The connect args for the recording options; anything not offered is 0 (off).
Map<String, Object?> recArgs(BasePrefService p) => {
      "rec_interval_s": _pick(p.get<Object>('rec_interval_s'), recIntervals),
      "rec_min_speed_kmh": _pick(p.get<Object>('rec_min_speed_kmh'), recMinSpeeds),
      "rec_max_file_mb": _pick(p.get<Object>('rec_max_file_mb'), recMaxFileMbs),
      "rec_space_mb": _pick(p.get<Object>('rec_space_mb'), recSpaceMbs),
      ...recTypes(p),
      "track_speed": p.get<Object>('track_speed') != false,
      "track_accuracy": p.get<Object>('track_accuracy') != false,
    };

String intervalLabel(int s) => s == 0 ? tr("Every fix") : tr("Every {s} s", {"s": s});
String minSpeedLabel(int k) => k == 0 ? tr("Off") : "$k km/h";
String maxFileLabel(int mb) => mb == 0 ? tr("No limit") : tr("{mb} MB, then a new file", {"mb": mb});
String spaceLabel(int mb) => mb == 0 ? tr("No limit (stops under 200 MB free)") : tr("{MB}, oldest deleted first", {"MB": mb >= 1000 ? "${mb ~/ 1000} GB" : "$mb MB"});

enum RecKind { positions, raw, gpx, geojson, kml, nmea, corrections }

const Map<String, RecKind> _suffixKind = {
  "location.csv": RecKind.positions,
  "rx.txt": RecKind.raw,
  "track.gpx": RecKind.gpx,
  "track.geojson": RecKind.geojson,
  "track.kml": RecKind.kml,
  "receiver.nmea": RecKind.nmea,
  "rtcm.bin": RecKind.corrections,
};

final RegExp _recorded = RegExp(r"^\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}(_\d+)?_(rx\.txt|location\.csv|track\.gpx|track\.geojson|track\.kml|receiver\.nmea|rtcm\.bin)$");

/// The recordings the service writes (`<stamp>_location.csv`, `_rx.txt`, `_track.gpx`,
/// `_track.geojson`, `_track.kml`, `_receiver.nmea`, and the corrections data `_rtcm.bin`, WP14);
/// null for the trace and anything else.
RecKind? recordedKind(String name) {
  final m = _recorded.firstMatch(name);
  return m == null ? null : _suffixKind[m.group(2)];
}

String recKindLabel(RecKind k) => switch (k) {
      RecKind.positions => tr("Positions (CSV)"),
      RecKind.raw => tr("Receiver data (raw)"),
      RecKind.gpx => tr("Track (GPX)"),
      RecKind.geojson => tr("Track (GeoJSON)"),
      RecKind.kml => tr("Track (KML)"),
      RecKind.nmea => tr("Receiver NMEA"),
      RecKind.corrections => tr("Corrections data (RTCM)"),
    };

/// The short name of a file kind on the recording card.
String recKindShort(RecKind k) => switch (k) {
      RecKind.positions => "CSV",
      RecKind.raw => tr("raw"),
      RecKind.gpx => "GPX",
      RecKind.geojson => "GeoJSON",
      RecKind.kml => "KML",
      RecKind.nmea => "NMEA",
      RecKind.corrections => "RTCM",
    };

/// A kind the map draws, as a layer format; null for the raw log and the corrections data (any bytes).
LayerFormat? recLayerFormat(RecKind k) => switch (k) {
      RecKind.positions => LayerFormat.csv,
      RecKind.raw => null,
      RecKind.gpx => LayerFormat.gpx,
      RecKind.geojson => LayerFormat.geojson,
      RecKind.kml => LayerFormat.kml,
      RecKind.nmea => LayerFormat.nmea,
      RecKind.corrections => null,
    };

String recKindMime(RecKind k) => switch (k) {
      RecKind.positions => "text/csv",
      RecKind.raw => "text/plain",
      RecKind.gpx => "application/gpx+xml",
      RecKind.geojson => "application/geo+json",
      RecKind.kml => "application/vnd.google-earth.kml+xml",
      RecKind.nmea => "text/plain",
      RecKind.corrections => "application/octet-stream",
    };

class RecFile {
  final String name, path;
  final int bytes;
  final DateTime modified;
  final RecKind kind;
  const RecFile(this.name, this.path, this.bytes, this.modified, this.kind);
}

/// Recordings only, newest first (by name: the stamp is the start time; then the modification).
List<RecFile> recordedFiles(Iterable<(String name, String path, int bytes, DateTime modified)> entries) {
  final l = <RecFile>[];
  for (final (name, path, bytes, modified) in entries) {
    final k = recordedKind(name);
    if (k != null) {
      l.add(RecFile(name, path, bytes, modified, k));
    }
  }
  l.sort((a, b) {
    final c = b.name.compareTo(a.name);
    return c != 0 ? c : b.modified.compareTo(a.modified);
  });
  return l;
}

String sizeText(int bytes) {
  if (bytes < 1000) {
    return "$bytes B";
  }
  if (bytes < 10000) {
    return "${(bytes / 1000).toStringAsFixed(1)} kB";
  }
  if (bytes < 1000000) {
    return "${(bytes / 1000).round()} kB";
  }
  if (bytes < 1000000000) {
    return "${(bytes / 1000000).toStringAsFixed(1)} MB";
  }
  return "${(bytes / 1000000000).toStringAsFixed(2)} GB";
}

String _two(int v) => v.toString().padLeft(2, "0");

/// Local date and time to the minute: 2026-12-08 07:52
String localStamp(DateTime t) {
  final l = t.toLocal();
  return "${l.year}-${_two(l.month)}-${_two(l.day)} ${_two(l.hour)}:${_two(l.minute)}";
}

enum RecState { off, on, paused }

bool _named(Object? v) => v is String && v.isNotEmpty && v != "none";

bool _open(Object? location, Object? files) => _named(location) || (files is List && files.any(_named));

/// From the service's event keys: logfile_location (the CSV) or logfile_files (every file, WP12)
/// is there only while a recording is open.
RecState recState(Object? location, Object? paused, [Object? files]) {
  if (!_open(location, files)) {
    return RecState.off;
  }
  return paused == true ? RecState.paused : RecState.on;
}

/// The card's state: the position events' own keys, else (no position yet on this link) the
/// session's word.
RecState cardRecState(Object? location, Object? paused, RecState session, [Object? files]) =>
    _open(location, files) ? recState(location, paused, files) : session;

/// The open files from the event keys (WP12): names and sizes, in the service's order; anything
/// not a name is skipped, a size that is not a number is unknown.
List<(String, int?)> recOpenFiles(Object? names, Object? sizes) {
  if (names is! List) {
    return const [];
  }
  final out = <(String, int?)>[];
  for (var i = 0; i < names.length; i++) {
    final n = names[i];
    if (!_named(n)) {
      continue;
    }
    final b = sizes is List && i < sizes.length && sizes[i] is int ? sizes[i] as int : null;
    out.add((n as String, b));
  }
  return out;
}

/// From the service's session_info while not connected: the recording kept over a lost link.
RecState sessionRecOf(Object? info) {
  if (info is! Map || info["recording"] != true) {
    return RecState.off;
  }
  return info["rec_paused"] == true ? RecState.paused : RecState.on;
}

/// The names of the files the running session is writing, from session_info (R6-B2): the event
/// keys come only with a position. Empty when it is not recording; anything not a name is skipped.
Set<String> sessionRecFilesOf(Object? info) {
  if (info is! Map || info["recording"] != true) {
    return const {};
  }
  final l = info["rec_files"];
  return l is List ? {for (final n in l) if (n is String && n.isNotEmpty) n} : const {};
}

/// The Connecting screen's line; null = nothing to say.
String? connectingRecText(RecState s) => switch (s) {
      RecState.off => null,
      RecState.on => tr("Recording is on. Positions are saved again when the receiver is connected."),
      RecState.paused => tr("Recording is paused."),
    };

String recTitle(RecState s) => switch (s) {
      RecState.off => tr("Not recording"),
      RecState.on => tr("Recording"),
      RecState.paused => tr("Recording paused"),
    };

/// The card's detail; with the open files known (WP12) each is listed by kind and size.
String recDetail(RecState s, Object? locBytes, Object? rxBytes, [List<(String, int?)> files = const []]) {
  if (s == RecState.off) {
    return tr("Positions and receiver data are saved only while recording is on.");
  }
  if (files.isNotEmpty) {
    final parts = [for (final (n, b) in files) "${recKindShort(recordedKind(n) ?? RecKind.raw)} ${b == null ? "-" : sizeText(b)}"];
    return "${parts.join(", ")}${s == RecState.paused ? tr(". Nothing is saved until you resume.") : ""}";
  }
  final loc = locBytes is int ? sizeText(locBytes) : "-";
  final rx = rxBytes is int ? sizeText(rxBytes) : "-";
  return tr("Positions {loc}, receiver data {rx}{resume}", {"loc": loc, "rx": rx, "resume": s == RecState.paused ? tr(". Nothing is saved until you resume.") : ""});
}

/// The shared file's name: the recording's own name with the format's extension; several
/// recordings in one file are named by the newest of them.
String exportName(List<String> srcNames, TrackFormat f) {
  final ext = trackFormatExt(f);
  final first = srcNames.isEmpty ? "track" : srcNames.first.replaceFirst(RegExp(r"_(location\.csv|track\.gpx|track\.geojson|track\.kml)$"), "");
  return srcNames.length > 1 ? "${first}_and_${srcNames.length - 1}_more.$ext" : "$first.$ext";
}

/// The result told after a share.
String exportResultText(int points, int segments, int skipped) {
  final p = tr("{points} point{s} in {segments} segment{s2}", {"points": points, "s": points == 1 ? "" : "s", "segments": segments, "s2": segments == 1 ? "" : "s"});
  return skipped > 0 ? tr("{p}; {skipped} damaged row{s} skipped", {"p": p, "skipped": skipped, "s": skipped == 1 ? "" : "s"}) : p;
}
