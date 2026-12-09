// Recorded tracks as map layers (WP12): our own recordings (location CSV, GPX, GeoJSON, KML, the
// receiver's NMEA) and such files from other apps, read into lines for the map. Streamed and
// bounded: a layer keeps at most [layerPointsMax] points (beyond that every other point is
// dropped and the step doubled, so the kept points stay evenly spread over the whole file), an
// XML tag, JSON token or text line longer than its cap is damaged; damaged content is skipped and
// counted, never a crash. Pure: bytes in, lines out. Layers are memory only and never logged.
import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:isolate';
import 'dart:typed_data';

import 'track_export.dart';

/// Points kept per layer: enough for a day at one fix every 5 s, a few MB of memory.
const int layerPointsMax = 20000;

/// Layers on the map at once.
const int layersMax = 10;

/// An XML tag, a JSON string / number or an NMEA line longer than this is damaged.
const int tokenMax = 4096;

/// JSON nesting deeper than this is not read (damaged).
const int jsonDepthMax = 64;

/// Numbers of one GeoJSON position (longitude, latitude, optional height and measure).
const int jsonPosMax = 4;

enum LayerFormat { csv, gpx, kml, geojson, nmea }

String layerFormatLabel(LayerFormat f) => switch (f) {
      LayerFormat.csv => "CSV",
      LayerFormat.gpx => "GPX",
      LayerFormat.kml => "KML",
      LayerFormat.geojson => "GeoJSON",
      LayerFormat.nmea => "NMEA",
    };

/// The format by the file name, else by its first bytes; null = not a track this app reads.
LayerFormat? layerFormatOf(String name, List<int> head) {
  final n = name.toLowerCase();
  if (n.endsWith(".gpx")) return LayerFormat.gpx;
  if (n.endsWith(".kml")) return LayerFormat.kml;
  if (n.endsWith(".geojson") || n.endsWith(".json")) return LayerFormat.geojson;
  if (n.endsWith(".nmea") || n.endsWith(".nma")) return LayerFormat.nmea;
  if (n.endsWith(".csv")) return LayerFormat.csv;
  if (head.length >= 2 && head[0] == 0x50 && head[1] == 0x4B) return null; // a zip (KMZ): not read
  final s = latin1.decode(head.length > 1024 ? head.sublist(0, 1024) : head, allowInvalid: true).trimLeft();
  final t = s.startsWith("﻿") ? s.substring(1) : s;
  if (t.contains("<gpx")) return LayerFormat.gpx;
  if (t.contains("<kml")) return LayerFormat.kml;
  if (t.startsWith("{")) return LayerFormat.geojson;
  if (t.startsWith("\$") || t.startsWith("#")) return LayerFormat.nmea;
  if (csvHeader(t.split("\n").first) != null) return LayerFormat.csv;
  return null;
}

/// What a read keeps: points in runs (one run = one line on the map), thinned evenly.
class LayerAcc {
  final int cap;
  int stride = 1;
  int seen = 0; // usable points read
  int skipped = 0; // damaged rows, tags, positions
  int _run = 0;
  bool _runOpen = false;
  final List<int> runs = [];
  final List<int> index = [];
  final List<double> lats = [], lons = [];
  LayerAcc([this.cap = layerPointsMax]);
  bool get thinned => stride > 1;
}

/// A position: kept when it falls on the current step.
void accPoint(LayerAcc a, double lat, double lon) {
  if (!lat.isFinite || !lon.isFinite || lat.abs() > 90 || lon.abs() > 180) {
    a.skipped++;
    return;
  }
  if (!a._runOpen) {
    a._run++;
    a._runOpen = true;
  }
  final i = a.seen++;
  if (i % a.stride != 0) {
    return;
  }
  a.runs.add(a._run);
  a.index.add(i);
  a.lats.add(lat);
  a.lons.add(lon);
  if (a.lats.length > a.cap) {
    _thin(a);
  }
}

void _thin(LayerAcc a) {
  final s2 = a.stride * 2;
  var w = 0;
  for (var r = 0; r < a.index.length; r++) {
    if (a.index[r] % s2 == 0) {
      a.runs[w] = a.runs[r];
      a.index[w] = a.index[r];
      a.lats[w] = a.lats[r];
      a.lons[w] = a.lons[r];
      w++;
    }
  }
  a.runs.length = w;
  a.index.length = w;
  a.lats.length = w;
  a.lons.length = w;
  a.stride = s2;
}

/// The line ends: the next point starts a new one.
void accBreak(LayerAcc a) => a._runOpen = false;

void accDamaged(LayerAcc a) => a.skipped++;

/// The kept points, a list of (lat, lon) pairs per line.
class LayerData {
  final List<Float64List> lines; // lat0, lon0, lat1, lon1, ...
  final int points, kept, skipped;
  final bool thinned;
  const LayerData(this.lines, this.points, this.kept, this.skipped, this.thinned);
  static const empty = LayerData([], 0, 0, 0, false);
}

LayerData accResult(LayerAcc a) {
  final lines = <Float64List>[];
  var i = 0;
  while (i < a.lats.length) {
    var j = i;
    while (j < a.lats.length && a.runs[j] == a.runs[i]) {
      j++;
    }
    final l = Float64List((j - i) * 2);
    for (var k = i; k < j; k++) {
      l[(k - i) * 2] = a.lats[k];
      l[(k - i) * 2 + 1] = a.lons[k];
    }
    lines.add(l);
    i = j;
  }
  return LayerData(lines, a.seen, a.lats.length, a.skipped, a.thinned);
}

// ---- XML (GPX, KML): tags and the text of <coordinates> / <gx:coord> ----

class XmlScan {
  final bool kml;
  final StringBuffer tag = StringBuffer();
  final StringBuffer text = StringBuffer(); // a coordinate token
  bool inTag = false, tagLong = false;
  int textMode = 0; // 0 none, 1 <coordinates>, 2 <gx:coord>
  bool textLong = false;
  XmlScan(this.kml);
}

final RegExp _attrLat = RegExp(r'''\slat\s*=\s*["']([^"']*)["']''');
final RegExp _attrLon = RegExp(r'''\slon\s*=\s*["']([^"']*)["']''');

String _tagName(String t) {
  final m = RegExp(r'^/?\s*([A-Za-z_][\w.:-]*)').firstMatch(t);
  if (m == null) return "";
  final n = m.group(1)!;
  final c = n.indexOf(":");
  // gx:coord / gx:Track keep their prefix; others are compared without it
  return n.startsWith("gx:") ? n : (c >= 0 ? n.substring(c + 1) : n);
}

void _xmlTag(XmlScan s, LayerAcc a, String t) {
  if (t.startsWith("!") || t.startsWith("?")) {
    return; // comment, CDATA, declaration
  }
  final close = t.startsWith("/");
  final name = _tagName(t);
  if (!s.kml) {
    if (name == "trkpt" || name == "rtept" || name == "wpt") {
      if (close) return;
      final la = _attrLat.firstMatch(t), lo = _attrLon.firstMatch(t);
      final lat = la == null ? null : double.tryParse(la.group(1)!.trim());
      final lon = lo == null ? null : double.tryParse(lo.group(1)!.trim());
      if (name == "wpt") accBreak(a);
      if (lat == null || lon == null) {
        accDamaged(a);
      } else {
        accPoint(a, lat, lon);
      }
      if (name == "wpt") accBreak(a);
    } else if (name == "trkseg" || name == "trk" || name == "rte") {
      accBreak(a);
    }
    return;
  }
  if (name == "coordinates" || name == "gx:coord") {
    _kmlToken(s, a); // text before the tag ends a token
    if (close) {
      if (name == "coordinates") accBreak(a);
      s.textMode = 0;
    } else if (!t.endsWith("/")) {
      s.textMode = name == "coordinates" ? 1 : 2;
      if (name == "coordinates") accBreak(a);
    }
  } else if (name == "Track" || name == "gx:Track" || name == "Placemark" || name == "LineString") {
    accBreak(a);
  }
}

void _kmlToken(XmlScan s, LayerAcc a) {
  if (s.textLong) {
    accDamaged(a);
  } else if (s.text.isNotEmpty) {
    final t = s.text.toString();
    final parts = s.textMode == 2 ? t.trim().split(RegExp(r"\s+")) : t.split(",");
    final lon = parts.isNotEmpty ? double.tryParse(parts[0]) : null;
    final lat = parts.length > 1 ? double.tryParse(parts[1]) : null;
    if (lat == null || lon == null || parts.length > 3) {
      accDamaged(a);
    } else {
      accPoint(a, lat, lon);
    }
  }
  s.text.clear();
  s.textLong = false;
}

void xmlFeed(XmlScan s, LayerAcc a, String chunk) {
  for (var i = 0; i < chunk.length; i++) {
    final c = chunk.codeUnitAt(i);
    if (s.inTag) {
      if (c == 0x3E) { // >
        final t = s.tag.toString();
        // a comment can hold '>': it ends at "-->"
        if (t.startsWith("!--") && !t.endsWith("--")) {
          if (!s.tagLong) _addBounded(s, c);
          continue;
        }
        s.inTag = false;
        if (s.tagLong) {
          accDamaged(a);
        } else {
          _xmlTag(s, a, t.trim());
        }
        s.tag.clear();
        s.tagLong = false;
      } else if (!s.tagLong) {
        _addBounded(s, c);
      }
      continue;
    }
    if (c == 0x3C) { // <
      s.inTag = true;
      continue;
    }
    if (s.textMode == 0) {
      continue;
    }
    final ws = c == 0x20 || c == 0x0A || c == 0x0D || c == 0x09;
    if (s.textMode == 1 && ws) {
      _kmlToken(s, a);
    } else if (s.text.length >= 200) {
      s.textLong = true;
    } else {
      s.text.writeCharCode(c);
    }
  }
}

void _addBounded(XmlScan s, int c) {
  if (s.tag.length >= tokenMax) {
    s.tagLong = true;
    s.tag.clear();
  } else {
    s.tag.writeCharCode(c);
  }
}

void xmlEnd(XmlScan s, LayerAcc a) {
  if (s.inTag || s.textMode != 0) {
    accDamaged(a); // the file ends inside a tag or a coordinates list: torn
  }
}

// ---- GeoJSON: the numbers inside every "coordinates" value ----

class JsonScan {
  final List<int> stack = []; // 0 object, 1 array
  final List<bool> expectKey = [];
  final List<String?> lastKey = [];
  final List<String?> objType = [];
  // inside "coordinates": per open array, its numbers and whether it held arrays
  int coordBase = -1; // stack depth of the "coordinates" array, -1 = not inside
  bool multiPoint = false;
  final List<List<double>> nums = [];
  final List<bool> holdsArrays = [];
  int str = 0; // 0 none, 1 in string, 2 after a backslash, 3..6 \u digits
  bool strIsKey = false;
  final StringBuffer sb = StringBuffer();
  bool sbLong = false;
  final StringBuffer num = StringBuffer();
  int tooDeep = 0;
}

bool _inCoords(JsonScan s) => s.coordBase >= 0;

void _jsonValueDone(JsonScan s) {
  if (s.stack.isNotEmpty && s.stack.last == 0) {
    s.expectKey[s.expectKey.length - 1] = true;
  }
}

void _numEnd(JsonScan s, LayerAcc a) {
  if (s.num.isEmpty) return;
  final v = s.num.length > 40 ? null : double.tryParse(s.num.toString());
  s.num.clear();
  if (_inCoords(s) && s.nums.isNotEmpty && s.nums.last.length <= jsonPosMax) {
    // a position is 2 to 4 numbers: one more marks the array as not a position, the rest of a
    // flat array of any length is not kept (R13-B2)
    s.nums.last.add(v ?? double.nan); // a damaged number damages its position once
  }
  _jsonValueDone(s);
}

void _open(JsonScan s, LayerAcc a, int kind) {
  final key = s.stack.isNotEmpty && s.stack.last == 0 ? s.lastKey.last : null;
  final parentType = s.stack.isNotEmpty && s.stack.last == 0 ? s.objType.last : null;
  if (s.tooDeep > 0 || s.stack.length >= jsonDepthMax) {
    s.tooDeep++;
    if (s.tooDeep == 1) accDamaged(a);
    return;
  }
  if (_inCoords(s) && s.holdsArrays.isNotEmpty) {
    s.holdsArrays[s.holdsArrays.length - 1] = true;
  }
  s.stack.add(kind);
  s.expectKey.add(kind == 0);
  s.lastKey.add(null);
  s.objType.add(null);
  if (kind == 1 && !_inCoords(s) && key == "coordinates") {
    s.coordBase = s.stack.length;
    s.multiPoint = parentType == "MultiPoint";
    accBreak(a);
  }
  if (_inCoords(s) && kind == 1) {
    s.nums.add([]);
    s.holdsArrays.add(false);
  }
}

void _close(JsonScan s, LayerAcc a, int kind) {
  if (s.tooDeep > 0) {
    s.tooDeep--;
    return;
  }
  if (s.stack.isEmpty || s.stack.last != kind) {
    accDamaged(a);
    return;
  }
  if (_inCoords(s) && kind == 1) {
    final ns = s.nums.removeLast();
    final arrays = s.holdsArrays.removeLast();
    if (!arrays) {
      if (ns.length >= 2 && ns.length <= jsonPosMax) {
        if (s.multiPoint) accBreak(a);
        accPoint(a, ns[1], ns[0]);
        if (s.multiPoint) accBreak(a);
      } else {
        accDamaged(a);
      }
      if (s.stack.length == s.coordBase) accBreak(a); // a Point
    } else {
      accBreak(a); // the end of a line or ring
    }
    if (s.stack.length == s.coordBase) {
      s.coordBase = -1;
    }
  }
  s.stack.removeLast();
  s.expectKey.removeLast();
  s.lastKey.removeLast();
  s.objType.removeLast();
  _jsonValueDone(s);
}

void jsonFeed(JsonScan s, LayerAcc a, String chunk) {
  for (var i = 0; i < chunk.length; i++) {
    final c = chunk.codeUnitAt(i);
    if (s.str != 0) {
      if (s.str >= 3) {
        s.str = s.str == 6 ? 1 : s.str + 1;
        continue;
      }
      if (s.str == 2) {
        s.str = c == 0x75 ? 3 : 1; // \uXXXX
        continue;
      }
      if (c == 0x5C) {
        s.str = 2;
      } else if (c == 0x22) {
        s.str = 0;
        final v = s.sbLong ? null : s.sb.toString();
        s.sb.clear();
        s.sbLong = false;
        if (s.strIsKey) {
          if (s.lastKey.isNotEmpty) s.lastKey[s.lastKey.length - 1] = v;
        } else {
          if (s.stack.isNotEmpty && s.stack.last == 0 && s.lastKey.last == "type") {
            s.objType[s.objType.length - 1] = v;
          }
          _jsonValueDone(s);
        }
      } else if (s.sb.length < 64) {
        s.sb.writeCharCode(c);
      } else {
        s.sbLong = true; // not a key or type we look for
      }
      continue;
    }
    if ((c >= 0x30 && c <= 0x39) || c == 0x2D || c == 0x2B || c == 0x2E || c == 0x65 || c == 0x45) {
      if (s.num.length <= 40) s.num.writeCharCode(c);
      continue;
    }
    _numEnd(s, a);
    switch (c) {
      case 0x22:
        s.str = 1;
        s.strIsKey = s.stack.isNotEmpty && s.stack.last == 0 && s.expectKey.last;
      case 0x7B:
        _open(s, a, 0);
      case 0x5B:
        _open(s, a, 1);
      case 0x7D:
        _close(s, a, 0);
      case 0x5D:
        _close(s, a, 1);
      case 0x3A: // :
        if (s.expectKey.isNotEmpty) s.expectKey[s.expectKey.length - 1] = false;
      case 0x2C: // ,
        if (s.stack.isNotEmpty && s.stack.last == 0) s.expectKey[s.expectKey.length - 1] = true;
      default:
        // whitespace, true / false / null letters
        if ((c >= 0x61 && c <= 0x7A) && s.stack.isNotEmpty && s.stack.last == 0) {
          // a literal value ends at the next ',' or '}'
        }
    }
  }
}

void jsonEnd(JsonScan s, LayerAcc a) {
  _numEnd(s, a);
  if (s.stack.isNotEmpty || s.str != 0) {
    accDamaged(a); // torn: the points read so far stay
  }
}

// ---- NMEA: GGA / RMC / GLL / GNS positions, one per epoch ----

class NmeaScan {
  final BytesBuilder line = BytesBuilder(copy: false);
  bool long = false;
  String lastTime = "";
}

int _hex(int c) {
  if (c >= 0x30 && c <= 0x39) return c - 0x30;
  if (c >= 0x41 && c <= 0x46) return c - 0x41 + 10;
  if (c >= 0x61 && c <= 0x66) return c - 0x61 + 10;
  return -1;
}

/// "$...*hh" with a matching checksum: the fields, else null.
List<String>? nmeaFields(String l) {
  final t = l.trim();
  if (t.length < 9 || t.codeUnitAt(0) != 0x24 || t.codeUnitAt(t.length - 3) != 0x2A) {
    return null;
  }
  final h1 = _hex(t.codeUnitAt(t.length - 2)), h2 = _hex(t.codeUnitAt(t.length - 1));
  if (h1 < 0 || h2 < 0) return null;
  var x = 0;
  for (var i = 1; i < t.length - 3; i++) {
    x ^= t.codeUnitAt(i);
  }
  if (x != (h1 << 4 | h2)) return null;
  return t.substring(1, t.length - 3).split(",");
}

double? _deg(String v, String h, int degDigits) {
  if (v.length < degDigits + 2 || !(h == "N" || h == "S" || h == "E" || h == "W")) return null;
  final d = int.tryParse(v.substring(0, degDigits));
  final m = double.tryParse(v.substring(degDigits));
  if (d == null || m == null || m < 0 || m >= 60) return null;
  final r = d + m / 60;
  return h == "S" || h == "W" ? -r : r;
}

void _nmeaLine(NmeaScan s, LayerAcc a, String l) {
  if (l.trim().isEmpty) return;
  if (l.startsWith("# Bluetooth GNSS:")) {
    accBreak(a); // our marker: link lost / back, paused / resumed
    return;
  }
  final f = nmeaFields(l);
  if (f == null) {
    if (l.trimLeft().startsWith("\$")) accDamaged(a); // other lines (comments, binary): not ours to count
    return;
  }
  final id = f[0].length >= 3 ? f[0].substring(f[0].length - 3) : "";
  String? time;
  double? lat, lon;
  switch (id) {
    case "GGA" when f.length >= 7:
      if ((int.tryParse(f[6]) ?? 0) == 0) return; // no fix
      time = f[1];
      lat = _deg(f[2], f[3], 2);
      lon = _deg(f[4], f[5], 3);
    case "RMC" when f.length >= 7:
      if (f[2] != "A") return;
      time = f[1];
      lat = _deg(f[3], f[4], 2);
      lon = _deg(f[5], f[6], 3);
    case "GLL" when f.length >= 7:
      if (f[6] != "A") return;
      time = f[5];
      lat = _deg(f[1], f[2], 2);
      lon = _deg(f[3], f[4], 3);
    case "GNS" when f.length >= 7:
      if (f[6].isEmpty || f[6].split("").every((c) => c == "N")) return;
      time = f[1];
      lat = _deg(f[2], f[3], 2);
      lon = _deg(f[4], f[5], 3);
    default:
      return; // satellites, DOP, proprietary: no position
  }
  if (lat == null || lon == null) {
    accDamaged(a);
    return;
  }
  if (time.isNotEmpty && time == s.lastTime) {
    return; // the same epoch from another sentence
  }
  s.lastTime = time;
  accPoint(a, lat, lon);
}

void nmeaFeed(NmeaScan s, LayerAcc a, List<int> chunk) {
  var start = 0;
  for (var i = 0; i < chunk.length; i++) {
    if (chunk[i] != 0x0A) continue;
    if (!s.long && s.line.length + i - start <= tokenMax) {
      s.line.add(chunk.sublist(start, i));
      _nmeaLine(s, a, latin1.decode(s.line.takeBytes()));
    } else {
      s.line.clear();
      accDamaged(a);
    }
    s.long = false;
    start = i + 1;
  }
  if (start < chunk.length && !s.long) {
    if (s.line.length + chunk.length - start > tokenMax) {
      s.long = true;
      s.line.clear();
    } else {
      s.line.add(chunk.sublist(start));
    }
  }
}

void nmeaEnd(NmeaScan s, LayerAcc a) {
  if (s.long) {
    accDamaged(a);
  } else if (s.line.isNotEmpty) {
    _nmeaLine(s, a, latin1.decode(s.line.takeBytes())); // a torn last line fails its checksum
  }
}

/// One file's bytes as a layer. [cancelled] is asked between chunks.
Future<LayerData> readLayer(Stream<List<int>> bytes, LayerFormat f, {int cap = layerPointsMax, bool Function()? cancelled}) async {
  final a = LayerAcc(cap);
  switch (f) {
    case LayerFormat.csv:
      final st = TrackStats();
      var seg = -1;
      await for (final p in readTrackPoints(bytes, st)) {
        if (cancelled?.call() ?? false) break;
        if (p.segment != seg) {
          accBreak(a);
          seg = p.segment;
        }
        accPoint(a, p.lat, p.lon);
      }
      a.skipped += st.skipped;
    case LayerFormat.gpx || LayerFormat.kml:
      final s = XmlScan(f == LayerFormat.kml);
      await for (final c in bytes) {
        if (cancelled?.call() ?? false) break;
        xmlFeed(s, a, latin1.decode(c));
      }
      xmlEnd(s, a);
    case LayerFormat.geojson:
      final s = JsonScan();
      await for (final c in bytes) {
        if (cancelled?.call() ?? false) break;
        jsonFeed(s, a, latin1.decode(c));
      }
      jsonEnd(s, a);
    case LayerFormat.nmea:
      final s = NmeaScan();
      await for (final c in bytes) {
        if (cancelled?.call() ?? false) break;
        nmeaFeed(s, a, c);
      }
      nmeaEnd(s, a);
  }
  return accResult(a);
}

/// Why a file was not read, for the screen; null = read.
enum LayerRefusal { notTrack, unreadable }

/// A file as a layer, read in its own isolate; the format from its name or first bytes.
Future<(LayerData?, LayerFormat?, LayerRefusal?)> readLayerFile(String path, String name) async {
  try {
    final head = await _head(path);
    final f = layerFormatOf(name, head);
    if (f == null) {
      return (null, null, LayerRefusal.notTrack);
    }
    final d = await Isolate.run(() => readLayer(File(path).openRead(), f));
    return (d, f, null);
  } catch (_) {
    return (null, null, LayerRefusal.unreadable);
  }
}

Future<List<int>> _head(String path) async {
  final r = await File(path).open();
  try {
    return await r.read(1024);
  } finally {
    await r.close();
  }
}
