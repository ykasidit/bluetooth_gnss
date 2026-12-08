// Recorded tracks (WP5): the location CSV the service writes, read row by row, and written out as
// GPX 1.1, GPX 1.0 or KML 2.2. Streamed: memory does not grow with the file (a line is at most
// [maxCsvLine] bytes, output is flushed every [_flushChars]). A torn or damaged row is skipped and
// counted, a value the receiver did not send (NaN, empty) is left out, never written as 0.
// Pure except [exportTrack] / [exportInIsolate], which read and write files.
import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:isolate';
import 'dart:typed_data';

/// A CSV line longer than this is damaged (a row is about 150 bytes).
const int maxCsvLine = 1024;
const int _flushChars = 64 * 1024;

/// The CSV header the service writes (bluetooth_gnss_service.CSV_HEADER); files before Dec 2026
/// have no segment column.
const List<String> csvColumns = [
  "time", "lat", "lon", "alt", "gnss_time", "hdop", "vdop", "accuracy", "vaccuracy", "n_sats", "speed_m_s", "bearing", "segment",
];

class TrackPoint {
  final DateTime time; // UTC
  final double lat, lon;
  final double? alt, hdop, vdop, accH, accV, speed, course;
  final int? sats;
  final int segment;
  const TrackPoint(this.time, this.lat, this.lon,
      {this.alt, this.hdop, this.vdop, this.accH, this.accV, this.speed, this.course, this.sats, this.segment = 1});
}

/// Column positions from a header line; null when it lacks lat, lon or gnss_time.
Map<String, int>? csvHeader(String line) {
  final cols = line.trim().split(",");
  final m = <String, int>{for (var i = 0; i < cols.length; i++) cols[i].trim(): i};
  if (!m.containsKey("lat") || !m.containsKey("lon") || !m.containsKey("gnss_time")) {
    return null;
  }
  m["_n"] = cols.length;
  return m;
}

final RegExp _utc = RegExp(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$");

double? _num(List<String> c, Map<String, int> h, String k) {
  final i = h[k];
  if (i == null) {
    return null;
  }
  final v = double.tryParse(c[i].trim());
  return v == null || !v.isFinite ? null : v;
}

/// One row, or null when it is damaged (wrong field count, no time, position out of range).
TrackPoint? csvRow(String line, Map<String, int> h) {
  final c = line.trim().split(",");
  if (c.length != h["_n"]) {
    return null;
  }
  final t = c[h["gnss_time"]!].trim();
  final time = _utc.hasMatch(t) ? DateTime.tryParse(t) : null;
  final lat = _num(c, h, "lat"), lon = _num(c, h, "lon");
  if (time == null || lat == null || lon == null || lat.abs() > 90 || lon.abs() > 180) {
    return null;
  }
  var seg = 1;
  final si = h["segment"];
  if (si != null) {
    final s = int.tryParse(c[si].trim());
    if (s == null || s < 1) {
      return null;
    }
    seg = s;
  }
  double? pos(double? v) => v != null && v > 0 ? v : null;
  final speed = _num(c, h, "speed_m_s");
  final course = _num(c, h, "bearing");
  final sats = _num(c, h, "n_sats");
  return TrackPoint(time.toUtc(), lat, lon,
      alt: _num(c, h, "alt"),
      hdop: pos(_num(c, h, "hdop")),
      vdop: pos(_num(c, h, "vdop")),
      accH: pos(_num(c, h, "accuracy")),
      accV: pos(_num(c, h, "vaccuracy")),
      speed: speed != null && speed >= 0 ? speed : null,
      course: course != null && course >= 0 && course <= 360 ? course % 360 : null,
      sats: sats != null && sats >= 1 && sats == sats.roundToDouble() ? sats.toInt() : null, // 0 = none counted
      segment: seg);
}

/// What a read found.
class TrackStats {
  int points = 0, skipped = 0, segments = 0;
  @override
  String toString() => "$points points, $segments segments, $skipped damaged rows skipped";
}

/// The points of one location CSV, in file order; a damaged row (or an over-long line, or a file
/// without the header) is counted in [stats] and skipped. Memory: one line.
Stream<TrackPoint> readTrackPoints(Stream<List<int>> bytes, TrackStats stats) async* {
  Map<String, int>? header;
  var noHeader = false;
  final line = BytesBuilder(copy: false);
  var overlong = false;
  TrackPoint? take(String s) {
    if (s.trim().isEmpty) {
      return null;
    }
    if (header == null && !noHeader) {
      header = csvHeader(s);
      if (header == null) {
        noHeader = true; // not a location CSV: every row is damaged
        stats.skipped++;
      }
      return null;
    }
    final p = noHeader ? null : csvRow(s, header!);
    if (p == null) {
      stats.skipped++;
    }
    return p;
  }

  await for (final chunk in bytes) {
    var start = 0;
    for (var i = 0; i < chunk.length; i++) {
      if (chunk[i] != 10) {
        continue;
      }
      if (!overlong && line.length + i - start <= maxCsvLine) {
        line.add(chunk.sublist(start, i));
        final p = take(latin1.decode(line.takeBytes()));
        if (p != null) {
          yield p;
        }
      } else {
        line.clear();
        stats.skipped++;
      }
      overlong = false;
      start = i + 1;
    }
    if (start < chunk.length && !overlong) {
      if (line.length + chunk.length - start > maxCsvLine) {
        overlong = true;
        line.clear();
      } else {
        line.add(chunk.sublist(start));
      }
    }
  }
  if (overlong) {
    stats.skipped++;
  } else if (line.isNotEmpty) {
    // a last line without its newline: written, or torn by a kill mid-write
    final p = take(latin1.decode(line.takeBytes()));
    if (p != null) {
      yield p;
    }
  }
}

enum TrackFormat { gpx11, gpx10, kml, csv }

String trackFormatLabel(TrackFormat f) => switch (f) {
      TrackFormat.gpx11 => "GPX 1.1",
      TrackFormat.gpx10 => "GPX 1.0",
      TrackFormat.kml => "KML",
      TrackFormat.csv => "CSV (as recorded)",
    };

String trackFormatExt(TrackFormat f) => switch (f) {
      TrackFormat.gpx11 || TrackFormat.gpx10 => "gpx",
      TrackFormat.kml => "kml",
      TrackFormat.csv => "csv",
    };

String trackFormatMime(TrackFormat f) => switch (f) {
      TrackFormat.gpx11 || TrackFormat.gpx10 => "application/gpx+xml",
      TrackFormat.kml => "application/vnd.google-earth.kml+xml",
      TrackFormat.csv => "text/csv",
    };

/// What goes into each point besides position, height and time.
class TrackOptions {
  final bool speed; // speed and course
  final bool accuracy; // satellites, DOP, accuracy in metres
  const TrackOptions({this.speed = true, this.accuracy = true});
}

String xmlEscape(String s) => s
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&apos;")
    .replaceAll(RegExp(r"[\x00-\x08\x0B\x0C\x0E-\x1F]"), ""); // not allowed in XML 1.0 at all

/// A fixed-point decimal (xsd:decimal has no exponent: 1e-7 is not allowed), trailing zeros cut.
String dec(double v, int places) {
  var s = v.toStringAsFixed(places);
  if (s.contains(".")) {
    s = s.replaceFirst(RegExp(r"0+$"), "");
    if (s.endsWith(".")) {
      s = s.substring(0, s.length - 1);
    }
  }
  return s == "-0" ? "0" : s;
}

String _two(int v) => v.toString().padLeft(2, "0");

/// ISO 8601 UTC with milliseconds: 2026-12-08T00:52:05.123Z
String isoUtc(DateTime t) {
  final u = t.toUtc();
  return "${u.year.toString().padLeft(4, "0")}-${_two(u.month)}-${_two(u.day)}T${_two(u.hour)}:${_two(u.minute)}:${_two(u.second)}"
      ".${u.millisecond.toString().padLeft(3, "0")}Z";
}

const String _creator = "Bluetooth GNSS";
const String _bgnssNs = "https://github.com/ykasidit/bluetooth_gnss";

/// Writes one document from several tracks (one per recorded file), point by point.
/// [begin] once, then per track [startTrack], [point]s, [endTrack]; then [end].
class TrackWriter {
  final TrackFormat format;
  final TrackOptions opts;
  final StringSink out;
  int _seg = -1;
  bool _segOpen = false;
  // KML: a run of points with (or without) height; a LineString needs two points, one is a Point
  int _runN = 0;
  String _first = "";
  bool? _runAlt;
  TrackWriter(this.format, this.opts, this.out);

  void begin(String name) {
    out.write('<?xml version="1.0" encoding="UTF-8"?>\n');
    final n = xmlEscape(name);
    switch (format) {
      case TrackFormat.gpx11:
        out.write('<gpx version="1.1" creator="$_creator" xmlns="http://www.topografix.com/GPX/1/1"'
            ' xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"'
            ' xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v2" xmlns:bgnss="$_bgnssNs"'
            ' xsi:schemaLocation="http://www.topografix.com/GPX/1/1 http://www.topografix.com/GPX/1/1/gpx.xsd'
            ' http://www.garmin.com/xmlschemas/TrackPointExtension/v2 https://www8.garmin.com/xmlschemas/TrackPointExtensionv2.xsd">\n'
            '<metadata><name>$n</name></metadata>\n');
      case TrackFormat.gpx10:
        out.write('<gpx version="1.0" creator="$_creator" xmlns="http://www.topografix.com/GPX/1/0"'
            ' xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"'
            ' xsi:schemaLocation="http://www.topografix.com/GPX/1/0 http://www.topografix.com/GPX/1/0/gpx.xsd">\n'
            '<name>$n</name>\n');
      case TrackFormat.kml:
        out.write('<kml xmlns="http://www.opengis.net/kml/2.2">\n<Document>\n<name>$n</name>\n'
            '<Style id="track"><LineStyle><color>ff0000ff</color><width>3</width></LineStyle></Style>\n');
      case TrackFormat.csv:
        throw ArgumentError("CSV is shared as recorded");
    }
  }

  void startTrack(String name) {
    final n = xmlEscape(name);
    _seg = -1;
    if (format == TrackFormat.kml) {
      out.write('<Placemark>\n<name>$n</name>\n<styleUrl>#track</styleUrl>\n<MultiGeometry>\n');
    } else {
      out.write('<trk>\n<name>$n</name>\n');
    }
  }

  void point(TrackPoint p) {
    if (format == TrackFormat.kml) {
      _kmlPoint(p);
      return;
    }
    if (p.segment != _seg) {
      if (_segOpen) {
        out.write('</trkseg>\n');
      }
      out.write('<trkseg>\n');
      _segOpen = true;
      _seg = p.segment;
    }
    final b = StringBuffer('<trkpt lat="${dec(p.lat, 9)}" lon="${dec(p.lon, 9)}">');
    if (p.alt != null) {
      b.write('<ele>${dec(p.alt!, 3)}</ele>');
    }
    b.write('<time>${isoUtc(p.time)}</time>');
    if (format == TrackFormat.gpx10 && opts.speed) {
      if (p.course != null) {
        b.write('<course>${dec(p.course!, 2)}</course>');
      }
      if (p.speed != null) {
        b.write('<speed>${dec(p.speed!, 3)}</speed>');
      }
    }
    if (opts.accuracy) {
      if (p.sats != null) {
        b.write('<sat>${p.sats}</sat>');
      }
      if (p.hdop != null) {
        b.write('<hdop>${dec(p.hdop!, 2)}</hdop>');
      }
      if (p.vdop != null) {
        b.write('<vdop>${dec(p.vdop!, 2)}</vdop>');
      }
    }
    if (format == TrackFormat.gpx11) {
      final tpx = opts.speed && (p.speed != null || p.course != null);
      final acc = opts.accuracy && (p.accH != null || p.accV != null);
      if (tpx || acc) {
        b.write('<extensions>');
        if (tpx) {
          b.write('<gpxtpx:TrackPointExtension>');
          if (p.speed != null) {
            b.write('<gpxtpx:speed>${dec(p.speed!, 3)}</gpxtpx:speed>');
          }
          if (p.course != null) {
            b.write('<gpxtpx:course>${dec(p.course!, 2)}</gpxtpx:course>');
          }
          b.write('</gpxtpx:TrackPointExtension>');
        }
        if (acc) {
          if (p.accH != null) {
            b.write('<bgnss:hacc>${dec(p.accH!, 3)}</bgnss:hacc>');
          }
          if (p.accV != null) {
            b.write('<bgnss:vacc>${dec(p.accV!, 3)}</bgnss:vacc>');
          }
        }
        b.write('</extensions>');
      }
    }
    b.write('</trkpt>\n');
    out.write(b.toString());
  }

  void _kmlPoint(TrackPoint p) {
    final withAlt = p.alt != null;
    if (p.segment != _seg || withAlt != _runAlt) {
      _endRun();
      _seg = p.segment;
      _runAlt = withAlt;
    }
    final c = withAlt ? "${dec(p.lon, 9)},${dec(p.lat, 9)},${dec(p.alt!, 3)}" : "${dec(p.lon, 9)},${dec(p.lat, 9)}";
    if (_runN == 0) {
      _first = c;
    } else {
      if (_runN == 1) {
        out.write('<LineString><altitudeMode>${withAlt ? "absolute" : "clampToGround"}</altitudeMode><coordinates>\n$_first\n');
      }
      out.write('$c\n');
    }
    _runN++;
  }

  void _endRun() {
    if (_runN == 1) {
      out.write('<Point><altitudeMode>${_runAlt == true ? "absolute" : "clampToGround"}</altitudeMode>'
          '<coordinates>$_first</coordinates></Point>\n');
    } else if (_runN > 1) {
      out.write('</coordinates></LineString>\n');
    }
    _runN = 0;
    _runAlt = null;
  }

  void endTrack() {
    if (format == TrackFormat.kml) {
      _endRun();
      out.write('</MultiGeometry>\n</Placemark>\n');
    } else {
      if (_segOpen) {
        out.write('</trkseg>\n');
      }
      _segOpen = false;
      out.write('</trk>\n');
    }
    _seg = -1;
  }

  void end() {
    out.write(format == TrackFormat.kml ? '</Document>\n</kml>\n' : '</gpx>\n');
  }
}

/// [TrackWriter] output into a file sink, flushed in [_flushChars] pieces.
class _Buffered implements StringSink {
  final IOSink sink;
  final StringBuffer _b = StringBuffer();
  _Buffered(this.sink);
  @override
  void write(Object? o) => _b.write(o);
  @override
  void writeAll(Iterable<Object?> objects, [String separator = ""]) => _b.writeAll(objects, separator);
  @override
  void writeCharCode(int c) => _b.writeCharCode(c);
  @override
  void writeln([Object? o = ""]) => _b.writeln(o);
  bool get full => _b.length >= _flushChars;
  Future<void> flush() async {
    if (_b.isNotEmpty) {
      sink.write(_b.toString());
      _b.clear();
      await sink.flush();
    }
  }
}

class TrackExportCancelled implements Exception {
  const TrackExportCancelled();
  @override
  String toString() => "TrackExportCancelled";
}

/// The recorded CSVs [srcs] (one track each, in order) as one [format] file [dst]; a failure or
/// a cancel deletes [dst]. [onProgress] gets the bytes read so far.
Future<TrackStats> exportTrack(List<String> srcs, String dst, TrackFormat format, TrackOptions opts, String name,
    {void Function(int done)? onProgress, bool Function()? cancelled}) async {
  final stats = TrackStats();
  final sink = File(dst).openWrite();
  final out = _Buffered(sink);
  try {
    final w = TrackWriter(format, opts, out)..begin(name);
    var done = 0;
    for (final src in srcs) {
      w.startTrack(src.split(Platform.pathSeparator).last);
      var last = -1;
      final bytes = File(src).openRead().map((c) {
        done += c.length;
        return c;
      });
      await for (final p in readTrackPoints(bytes, stats)) {
        if (cancelled?.call() ?? false) {
          throw const TrackExportCancelled();
        }
        w.point(p);
        stats.points++;
        if (p.segment != last) {
          last = p.segment;
          stats.segments++;
        }
        if (out.full) {
          await out.flush();
          onProgress?.call(done);
        }
      }
      w.endTrack();
    }
    w.end();
    await out.flush();
    await sink.close();
    return stats;
  } catch (e) {
    try {
      await sink.close();
    } catch (_) {}
    try {
      await File(dst).delete();
    } catch (_) {}
    rethrow;
  }
}

/// [exportTrack] in its own isolate; [cancel] stops it at its next point.
({Future<TrackStats> done, void Function() cancel}) exportInIsolate(
    List<String> srcs, String dst, TrackFormat format, TrackOptions opts, String name,
    {void Function(int done)? onProgress}) {
  final fromWorker = ReceivePort();
  SendPort? toWorker;
  var cancelled = false;
  fromWorker.listen((m) {
    if (m is SendPort) {
      toWorker = m;
      if (cancelled) {
        m.send(true);
      }
    } else if (m is int) {
      onProgress?.call(m);
    }
  });
  Future<TrackStats> run() async {
    try {
      final r = await _spawn(srcs, dst, format.index, opts.speed, opts.accuracy, name, fromWorker.sendPort);
      return TrackStats()
        ..points = r[0]
        ..segments = r[1]
        ..skipped = r[2];
    } finally {
      fromWorker.close();
    }
  }

  return (
    done: run(),
    cancel: () {
      cancelled = true;
      toWorker?.send(true);
    }
  );
}

// top level: the closure sent to the isolate must not capture the ReceivePort (unsendable)
Future<List<int>> _spawn(List<String> srcs, String dst, int format, bool speed, bool acc, String name, SendPort reply) =>
    Isolate.run(() => _worker(srcs, dst, format, speed, acc, name, reply));

Future<List<int>> _worker(List<String> srcs, String dst, int format, bool speed, bool acc, String name, SendPort reply) async {
  final rx = ReceivePort();
  var stop = false;
  rx.listen((_) => stop = true);
  reply.send(rx.sendPort);
  try {
    final s = await exportTrack(srcs, dst, TrackFormat.values[format], TrackOptions(speed: speed, accuracy: acc), name,
        onProgress: reply.send, cancelled: () => stop);
    return [s.points, s.segments, s.skipped];
  } finally {
    rx.close();
  }
}
