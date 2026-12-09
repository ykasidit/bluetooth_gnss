// Track recording (WP5), pure: the options sent to the service (Java track_rules reads them),
// which files of the logs folder are recordings, their list and the texts the screens show.
// No widgets, no IO.
import 'package:pref/pref.dart';

import 'track_export.dart';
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

/// The connect args for the recording options; anything not offered is 0 (off).
Map<String, Object?> recArgs(BasePrefService p) => {
      "rec_interval_s": _pick(p.get<Object>('rec_interval_s'), recIntervals),
      "rec_min_speed_kmh": _pick(p.get<Object>('rec_min_speed_kmh'), recMinSpeeds),
      "rec_max_file_mb": _pick(p.get<Object>('rec_max_file_mb'), recMaxFileMbs),
      "rec_space_mb": _pick(p.get<Object>('rec_space_mb'), recSpaceMbs),
    };

String intervalLabel(int s) => s == 0 ? tr("Every fix") : tr("Every {s} s", {"s": s});
String minSpeedLabel(int k) => k == 0 ? tr("Off") : "$k km/h";
String maxFileLabel(int mb) => mb == 0 ? tr("No limit") : tr("{mb} MB, then a new file", {"mb": mb});
String spaceLabel(int mb) => mb == 0 ? tr("No limit (stops under 200 MB free)") : tr("{MB}, oldest deleted first", {"MB": mb >= 1000 ? "${mb ~/ 1000} GB" : "$mb MB"});

enum RecKind { positions, raw, corrections }

final RegExp _recorded = RegExp(r"^\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}(_\d+)?_(rx\.txt|location\.csv|rtcm\.bin)$");

/// The recordings the service writes (`<stamp>_location.csv`, `<stamp>_rx.txt`, and the
/// corrections data `<stamp>_rtcm.bin`, WP14); null for the trace and anything else in the folder.
RecKind? recordedKind(String name) {
  final m = _recorded.firstMatch(name);
  if (m == null) {
    return null;
  }
  return switch (m.group(2)) {
    "location.csv" => RecKind.positions,
    "rtcm.bin" => RecKind.corrections,
    _ => RecKind.raw,
  };
}

String recKindLabel(RecKind k) => switch (k) {
      RecKind.positions => tr("Positions (CSV)"),
      RecKind.raw => tr("Receiver data (raw)"),
      RecKind.corrections => tr("Corrections data (RTCM)"),
    };

/// The share sheet's type for a recording.
String recMime(RecKind k) => switch (k) {
      RecKind.positions => "text/csv",
      RecKind.raw => "text/plain",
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

/// From the service's event keys: logfile_location is there only while a recording is open.
RecState recState(Object? location, Object? paused) {
  if (!_named(location)) {
    return RecState.off;
  }
  return paused == true ? RecState.paused : RecState.on;
}

/// The card's state: the position events' own keys, else (no position yet on this link) the
/// session's word.
RecState cardRecState(Object? location, Object? paused, RecState session) => _named(location) ? recState(location, paused) : session;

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

String recDetail(RecState s, Object? locBytes, Object? rxBytes) {
  if (s == RecState.off) {
    return tr("Positions and receiver data are saved only while recording is on.");
  }
  final loc = locBytes is int ? sizeText(locBytes) : "-";
  final rx = rxBytes is int ? sizeText(rxBytes) : "-";
  return tr("Positions {loc}, receiver data {rx}{resume}", {"loc": loc, "rx": rx, "resume": s == RecState.paused ? tr(". Nothing is saved until you resume.") : ""});
}

/// The shared file's name: the recording's own name with the format's extension; several
/// recordings in one file are named by the newest of them.
String exportName(List<String> srcNames, TrackFormat f) {
  final ext = trackFormatExt(f);
  final first = srcNames.isEmpty ? "track" : srcNames.first.replaceFirst(RegExp(r"_location\.csv$"), "");
  return srcNames.length > 1 ? "${first}_and_${srcNames.length - 1}_more.$ext" : "$first.$ext";
}

/// The result told after a share.
String exportResultText(int points, int segments, int skipped) {
  final p = tr("{points} point{s} in {segments} segment{s2}", {"points": points, "s": points == 1 ? "" : "s", "segments": segments, "s2": segments == 1 ? "" : "s"});
  return skipped > 0 ? tr("{p}; {skipped} damaged row{s} skipped", {"p": p, "skipped": skipped, "s": skipped == 1 ? "" : "s"}) : p;
}
