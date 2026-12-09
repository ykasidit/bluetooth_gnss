// WP12 map layers: the readers for GPX, KML, GeoJSON, NMEA and our CSV (positive and damaged
// input), the even thinning under the point cap, the format by name or first bytes, bounded
// memory on hostile files, and a file read in its isolate.
import 'dart:convert';
import 'dart:io';
import 'dart:math';

import 'package:bluetooth_gnss/track_layers.dart';
import 'package:flutter_test/flutter_test.dart';

Stream<List<int>> chunks(List<int> bytes, {int size = 7}) async* {
  for (var i = 0; i < bytes.length; i += size) {
    yield bytes.sublist(i, min(i + size, bytes.length));
  }
}

Future<LayerData> rd(String text, LayerFormat f, {int size = 7, int cap = layerPointsMax}) =>
    readLayer(chunks(utf8.encode(text), size: size), f, cap: cap);

String f9(double v) => v.toStringAsFixed(9);

// as track_writers.java writes them: segments of [n] points
String javaGpx(List<int> segs) {
  final b = StringBuffer('<?xml version="1.0" encoding="UTF-8"?>\n<gpx version="1.1" creator="Bluetooth GNSS" '
      'xmlns="http://www.topografix.com/GPX/1/1" xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v2">\n'
      '<metadata><name>t &amp; u</name></metadata>\n<trk>\n<name>t</name>\n');
  var k = 0;
  for (final n in segs) {
    b.write("<trkseg>\n");
    for (var i = 0; i < n; i++, k++) {
      b.write('<trkpt lat="${f9(13.7 + k * 1e-5)}" lon="${f9(100.5 + k * 1e-5)}"><ele>5.000</ele>'
          '<time>2026-12-08T00:00:0${k % 10}.000Z</time><extensions><gpxtpx:TrackPointExtension><gpxtpx:speed>1.5'
          '</gpxtpx:speed></gpxtpx:TrackPointExtension></extensions></trkpt>\n');
    }
    b.write("</trkseg>\n");
  }
  b.write("</trk>\n</gpx>\n");
  return b.toString();
}

String javaGeojson(List<int> segs) {
  final b = StringBuffer('{"type":"FeatureCollection","name":"t \\"q\\" [x]","features":[\n');
  var k = 0;
  for (var s = 0; s < segs.length; s++) {
    b.write('${s == 0 ? "" : ","}{"type":"Feature","properties":{"segment":${s + 1},"start":"2026-12-08T00:00:00.000Z"},'
        '"geometry":{"coordinates":[\n');
    for (var i = 0; i < segs[s]; i++, k++) {
      b.write('${i == 0 ? "" : ","}[${f9(100.5 + k * 1e-5)},${f9(13.7 + k * 1e-5)},-1.250]\n');
    }
    b.write('],"type":"${segs[s] >= 2 ? "LineString" : "MultiPoint"}"}}\n');
  }
  b.write("]}\n");
  return b.toString();
}

String javaKml(List<int> segs) {
  final b = StringBuffer('<?xml version="1.0" encoding="UTF-8"?>\n<kml xmlns="http://www.opengis.net/kml/2.2">\n<Document>\n'
      '<name>t</name>\n<Style id="track"><LineStyle><color>ff0000ff</color><width>3</width></LineStyle></Style>\n');
  var k = 0;
  for (var s = 0; s < segs.length; s++) {
    b.write('<Placemark>\n<name>Segment ${s + 1}</name>\n<TimeSpan><begin>2026-12-08T00:00:00.000Z</begin></TimeSpan>\n'
        '<styleUrl>#track</styleUrl>\n<LineString>\n<tessellate>1</tessellate>\n<coordinates>\n');
    for (var i = 0; i < segs[s]; i++, k++) {
      b.write('${f9(100.5 + k * 1e-5)},${f9(13.7 + k * 1e-5)}${k.isEven ? ",5.000" : ""}\n');
    }
    b.write("</coordinates>\n</LineString>\n</Placemark>\n");
  }
  b.write("</Document>\n</kml>\n");
  return b.toString();
}

String nmea(String body) {
  var x = 0;
  for (final c in body.codeUnits) {
    x ^= c;
  }
  return "\$$body*${x.toRadixString(16).toUpperCase().padLeft(2, "0")}";
}

String gga(int s, {int q = 1, String lat = "1342.0000", String lon = "10030.0000"}) =>
    nmea("GPGGA,0000${s.toString().padLeft(2, "0")}.00,$lat,N,$lon,E,$q,08,0.9,5.0,M,-30.0,M,,");
String rmc(int s, {String st = "A"}) =>
    nmea("GNRMC,0000${s.toString().padLeft(2, "0")}.00,$st,1342.0000,N,10030.0000,E,0.0,0.0,081226,,,A");

List<int> lens(LayerData d) => [for (final l in d.lines) l.length ~/ 2];

void main() {
  group("formats as this app writes them", () {
    for (final (name, f, doc) in [
      ("GPX", LayerFormat.gpx, javaGpx),
      ("GeoJSON", LayerFormat.geojson, javaGeojson),
      ("KML", LayerFormat.kml, javaKml),
    ]) {
      test("$name: one line per segment, every point, nothing damaged", () async {
        for (final size in [1, 3, 64, 1 << 20]) {
          final d = await rd(doc([3, 1, 2]), f, size: size);
          expect(lens(d), [3, 1, 2], reason: "chunk $size");
          expect(d.points, 6);
          expect(d.skipped, 0);
          expect(d.thinned, isFalse);
          expect(d.lines[0][0], closeTo(13.7, 1e-9));
          expect(d.lines[0][1], closeTo(100.5, 1e-9));
          expect(d.lines[2][2], closeTo(13.7 + 5e-5, 1e-9));
        }
      });

      test("$name: cut at every byte, never a throw, never a point that was not written", () async {
        final whole = doc([2, 2]);
        var last = 0;
        for (var cut = 0; cut <= whole.length; cut++) {
          final d = await rd(whole.substring(0, cut), f, size: 5);
          expect(d.points, lessThanOrEqualTo(4));
          expect(d.points, greaterThanOrEqualTo(last - 1), reason: "cut $cut"); // a torn number may go
          last = d.points;
          for (final l in d.lines) {
            for (var i = 0; i < l.length; i += 2) {
              expect(l[i], inInclusiveRange(13.69, 13.71), reason: "cut $cut");
              expect(l[i + 1], inInclusiveRange(100.49, 100.51), reason: "cut $cut");
            }
          }
        }
        expect(last, 4);
      });

      test("$name: the format from the name and from the first bytes", () {
        final head = utf8.encode(doc([1]));
        expect(layerFormatOf("x_track.${name.toLowerCase()}", const []), f);
        expect(layerFormatOf("noname", head), f);
      });
    }
  });

  test("GPX from other apps: prefixes, routes, waypoints, self-closing points, comments", () async {
    const g = '''<?xml version="1.0"?><!-- made > by hand --><g:gpx xmlns:g="http://www.topografix.com/GPX/1/0">
<g:wpt lat='13.1' lon='100.1'><g:name>a &lt; b</g:name></g:wpt>
<g:rte><g:rtept lat="13.2" lon="100.2"/><g:rtept lat="13.3" lon="100.3"/></g:rte>
<g:trk><g:trkseg><g:trkpt lon="100.4" lat="13.4"></g:trkpt><g:trkpt lat="x" lon="100"></g:trkpt><g:trkpt lat="91" lon="0"/>
<g:trkpt lat="13.5" lon="100.5"/></g:trkseg></g:trk></g:gpx>''';
    final d = await rd(g, LayerFormat.gpx);
    expect(lens(d), [1, 2, 2]);
    expect(d.skipped, 2); // "x" and 91
    expect(d.lines[2][2], 13.5);
  });

  test("KML from other apps: gx:Track, MultiGeometry, a polygon, a tuple with too many values", () async {
    const k = '''<kml xmlns:gx="http://www.google.com/kml/ext/2.2"><Document>
<Placemark><gx:Track><when>2026</when><gx:coord>100.1 13.1 5</gx:coord><gx:coord>100.2 13.2 5</gx:coord></gx:Track></Placemark>
<Placemark><MultiGeometry><LineString><coordinates>100.3,13.3 100.4,13.4,1,9</coordinates></LineString>
<Point><coordinates>100.6,13.6</coordinates></Point></MultiGeometry></Placemark>
<Placemark><Polygon><outerBoundaryIs><LinearRing><coordinates>
 1,1 2,1 2,2 1,1 </coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark></Document></kml>''';
    final d = await rd(k, LayerFormat.kml, size: 3);
    expect(lens(d), [2, 1, 1, 4]);
    expect(d.skipped, 1);
    expect(d.lines[0][1], 100.1);
  });

  test("GeoJSON from other apps: Point, MultiLineString, Polygon, Geometry alone, escapes, nulls", () async {
    const j = '''{"type":"FeatureCollection","features":[
 {"type":"Feature","properties":{"n":"a \\" [1,2] \\u005b","coordinates":null,"b":true},"geometry":{"type":"Point","coordinates":[100.1,13.1]}},
 {"type":"Feature","properties":null,"geometry":{"type":"MultiLineString","coordinates":[[[100.2,13.2],[100.3,13.3]],[[100.4,13.4],[100.5,13.5,1e1]]]}},
 {"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[1,1],[2,1],[2,2],[1,1]]]}},
 {"type":"Feature","geometry":{"type":"MultiPoint","coordinates":[[3,3],[4,4]]}},
 {"type":"Feature","geometry":{"type":"LineString","coordinates":[[5,5],[6],[7,7,7,7,7],[8,"x"]]}}
]}''';
    final d = await rd(j, LayerFormat.geojson, size: 4);
    expect(lens(d), [1, 2, 2, 4, 1, 1, 1]);
    expect(d.skipped, 3); // [6], five values, "x" row
    final g = await rd('{"type":"LineString","coordinates":[[1,2],[3,4]]}', LayerFormat.geojson);
    expect(lens(g), [2]);
  });

  test("NMEA: one position per epoch, no-fix skipped, markers split lines, bad checksums counted", () async {
    final lines = [
      gga(1), rmc(1), // one epoch
      gga(2, q: 0), rmc(2, st: "V"), // no fix
      gga(3), nmea("GPGSV,1,1,00"), "# Bluetooth GNSS: link lost 2026-12-08T00:00:04Z",
      rmc(5), "${gga(6).substring(0, 20)}XX*00", gga(7, lat: "13x2.0"), gga(8),
      "junk line", rmc(9).substring(0, 30), // torn last line
    ];
    final d = await rd(lines.join("\r\n"), LayerFormat.nmea, size: 5);
    expect(lens(d), [2, 2]);
    expect(d.skipped, 3);
    expect(d.lines[0][0], closeTo(13.7, 1e-9));
    expect(d.lines[0][1], closeTo(100.5, 1e-9));
  });

  test("our CSV: segments are lines, damaged rows counted", () async {
    const h = "time,lat,lon,alt,gnss_time,hdop,vdop,accuracy,vaccuracy,n_sats,speed_m_s,bearing,segment";
    final rows = [
      h,
      "2026-12-08 00:00:00.000,13.1,100.1,5,2026-12-08T00:00:00.000Z,,,,,,,,1",
      "2026-12-08 00:00:01.000,13.2,100.2,5,2026-12-08T00:00:01.000Z,,,,,,,,1",
      "garbage",
      "2026-12-08 00:00:02.000,13.3,100.3,5,2026-12-08T00:00:02.000Z,,,,,,,,2",
    ];
    final d = await rd(rows.join("\n"), LayerFormat.csv);
    expect(lens(d), [2, 1]);
    expect(d.skipped, 1);
    expect(layerFormatOf("noname", utf8.encode(rows.join("\n"))), LayerFormat.csv);
  });

  test("not a track: a zip (KMZ), a picture, text", () {
    expect(layerFormatOf("a.kmz", [0x50, 0x4B, 3, 4]), isNull);
    expect(layerFormatOf("a", [0x89, 0x50, 0x4E, 0x47]), isNull);
    expect(layerFormatOf("notes.txt", utf8.encode("hello")), isNull);
    expect(layerFormatOf("a.json", const []), LayerFormat.geojson);
  });

  test("the point cap thins evenly over the whole file and keeps both ends' neighbourhood", () async {
    const n = 100003, cap = 1000;
    final a = LayerAcc(cap);
    for (var i = 0; i < n; i++) {
      if (i == 50000) accBreak(a);
      accPoint(a, i / n, 0);
    }
    final d = accResult(a);
    expect(d.points, n);
    expect(d.kept, inInclusiveRange(cap ~/ 2, cap));
    expect(d.thinned, isTrue);
    expect(d.lines.length, 2);
    final all = [for (final l in d.lines) for (var i = 0; i < l.length; i += 2) l[i]];
    final steps = {for (var i = 1; i < all.length; i++) ((all[i] - all[i - 1]) * n).round()};
    expect(steps.length, 1); // one step all along
    expect(all.first, 0);
    expect(all.last, greaterThan((n - steps.first) / n - 1e-9));
    // under the cap nothing is dropped
    final b = LayerAcc(cap);
    for (var i = 0; i < cap; i++) {
      accPoint(b, 0, i / 10);
    }
    expect(accResult(b).kept, cap);
  });

  test("hostile files stay bounded: a 2 MB tag, a 2 MB line, a 2 MB number, deep nesting", () async {
    final big = "a" * (2 << 20);
    final g = await rd('<gpx><trkpt lat="1" lon="1" x="$big"/><trkpt lat="2" lon="2"/></gpx>', LayerFormat.gpx, size: 65536);
    expect(lens(g), [1]);
    expect(g.skipped, 1);
    final k = await rd("<kml><coordinates>1,1 ${"9" * (2 << 20)},1 2,2</coordinates></kml>", LayerFormat.kml, size: 65536);
    expect(lens(k), [2]);
    expect(k.skipped, 1);
    final n = await rd("$big\n${gga(1)}\n", LayerFormat.nmea, size: 65536);
    expect(lens(n), [1]);
    expect(n.skipped, 1);
    final j = await rd('{"coordinates":[[1,1],[${"9" * (2 << 20)},1]],"x":${"[" * 100000}${"]" * 100000}}', LayerFormat.geojson,
        size: 65536);
    expect(lens(j), [1]);
    expect(j.skipped, 2); // the long number, the nesting
    final t = await rd('{"coordinates":[[1,1],[2,2]', LayerFormat.geojson);
    expect(lens(t), [2]);
    expect(t.skipped, 1); // torn
  });

  test("a file read in its own isolate; refused kinds say why", () async {
    final dir = await Directory.systemTemp.createTemp("wp12");
    try {
      final f = File("${dir.path}/x_track.geojson")..writeAsStringSync(javaGeojson([2, 3]));
      final (d, fmt, why) = await readLayerFile(f.path, "x_track.geojson");
      expect(why, isNull);
      expect(fmt, LayerFormat.geojson);
      expect(lens(d!), [2, 3]);
      final z = File("${dir.path}/a.kmz")..writeAsBytesSync([0x50, 0x4B, 3, 4, 0, 0]);
      expect((await readLayerFile(z.path, "a.kmz")).$3, LayerRefusal.notTrack);
      expect((await readLayerFile("${dir.path}/missing.gpx", "missing.gpx")).$3, LayerRefusal.unreadable);
    } finally {
      dir.deleteSync(recursive: true);
    }
  });
}
