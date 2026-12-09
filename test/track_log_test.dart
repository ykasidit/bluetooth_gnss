// Track recording (WP5): reading the location CSV (damaged rows skipped and counted, unknown values
// left out), GPX 1.1 / 1.0 and KML output (well-formed, escaped, UTC times, segments), bounded
// memory on a big file, the isolate export and its cancel, the recording options and texts, the
// main screen's recording line and the Recorded files page through real widgets, and the privacy
// rule: the trace never gets a file name or a position.
import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/recording_logic.dart';
import 'package:bluetooth_gnss/recording_view.dart';
import 'package:bluetooth_gnss/track_export.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const header = "time,lat,lon,alt,gnss_time,hdop,vdop,accuracy,vaccuracy,n_sats,speed_m_s,bearing,segment";

// as bluetooth_gnss_service.csv_line writes it
String row(int i, {int seg = 1, String alt = "545.4", String speed = "2.5", String course = "84.4", double lat = 48.1173}) {
  final t = DateTime.utc(2026, 12, 8, 0, 52, 5).add(Duration(milliseconds: 100 * i));
  final g = isoUtc(t);
  return "${g.substring(0, 10)} ${g.substring(11, 23)},${lat + i * 1e-6},11.5166667,$alt,$g,0.9,1.2,3.0,5.0,8,$speed,$course,$seg";
}

Future<(List<TrackPoint>, TrackStats)> read(String text, {int chunk = 7}) async {
  final bytes = utf8.encode(text);
  final st = TrackStats();
  Stream<List<int>> chunks() async* {
    for (var i = 0; i < bytes.length; i += chunk) {
      yield bytes.sublist(i, i + chunk > bytes.length ? bytes.length : i + chunk);
    }
  }

  final pts = await readTrackPoints(chunks(), st).toList();
  return (pts, st);
}

String write(TrackFormat f, List<TrackPoint> pts, {TrackOptions o = const TrackOptions(), String name = "t"}) {
  final b = StringBuffer();
  final w = TrackWriter(f, o, b)..begin(name);
  w.startTrack(name);
  pts.forEach(w.point);
  w.endTrack();
  w.end();
  return b.toString();
}

/// Well-formed XML (tags balanced and nested, attributes quoted, no raw & or <): enough for
/// what the writer emits; returns the element names in document order.
List<String> wellFormed(String xml) {
  expect(xml.startsWith('<?xml version="1.0" encoding="UTF-8"?>\n'), isTrue);
  final body = xml.substring(xml.indexOf("?>") + 2);
  final stack = <String>[];
  final names = <String>[];
  final tag = RegExp(r'<(/?)([A-Za-z][\w:.-]*)((?:\s+[\w:.-]+="[^"<&]*")*)\s*(/?)>');
  var pos = 0;
  for (final m in tag.allMatches(body)) {
    final text = body.substring(pos, m.start);
    expect(text.contains("<"), isFalse, reason: "stray < before ${m.group(0)}");
    expect(RegExp(r"&(?!(amp|lt|gt|quot|apos);)").hasMatch(text), isFalse, reason: "raw & in $text");
    pos = m.end;
    if (m.group(1) == "/") {
      expect(stack.isNotEmpty ? stack.removeLast() : null, m.group(2), reason: "misnested at ${m.group(0)}");
    } else {
      names.add(m.group(2)!);
      if (m.group(4) != "/") {
        stack.add(m.group(2)!);
      }
    }
  }
  expect(body.substring(pos).trim(), "");
  expect(stack, isEmpty);
  return names;
}

void main() {
  group("CSV rows", () {
    final h = csvHeader(header)!;
    test("a good row and its values", () {
      final p = csvRow(row(0), h)!;
      expect(p.time, DateTime.utc(2026, 12, 8, 0, 52, 5));
      expect(p.time.isUtc, isTrue);
      expect(p.lat, 48.1173);
      expect(p.alt, 545.4);
      expect(p.sats, 8);
      expect(p.speed, 2.5);
      expect(p.course, 84.4);
      expect(p.accH, 3.0);
      expect(p.segment, 1);
    });
    test("unknown values stay unknown, never 0", () {
      final p = csvRow(row(0, alt: "NaN", speed: "NaN", course: "NaN"), h)!;
      expect(p.alt, isNull);
      expect(p.speed, isNull);
      expect(p.course, isNull);
      final z = csvRow(row(0).replaceFirst(",0.9,1.2,3.0,5.0,8,", ",NaN,0.0,NaN,Infinity,0,"), h)!;
      expect([z.hdop, z.vdop, z.accH, z.accV, z.sats], [null, null, null, null, null]);
      expect(csvRow(row(0, course: "360.0"), h)!.course, 0.0);
      expect(csvRow(row(0, course: "361"), h)!.course, isNull);
      expect(csvRow(row(0, speed: "-1"), h)!.speed, isNull);
    });
    test("damaged rows are refused", () {
      final good = row(3);
      for (final bad in [
        good.substring(0, good.length - 10), // torn
        "$good,1", // a field too many
        good.replaceFirst("2026-12-08T", "2026-12-08 "), // not the UTC form
        good.replaceFirst(RegExp(r"\.\d{3}Z"), ".123"), // no Z
        good.replaceFirst("48.1173", "91.0"),
        good.replaceFirst("11.5166667", "-180.5"),
        good.replaceFirst("48.1173", "abc"),
        good.replaceFirst(RegExp(r",1$"), ",0"), // segment
        good.replaceFirst(RegExp(r",1$"), ",x"),
        "",
        ",,,,,,,,,,,,",
      ]) {
        expect(csvRow(bad, h), isNull, reason: bad);
      }
    });
    test("a file from before the segment column", () {
      final old = csvHeader(header.replaceFirst(",segment", ""))!;
      final p = csvRow(row(0).replaceFirst(RegExp(r",1$"), ""), old)!;
      expect(p.segment, 1);
      expect(csvHeader("a,b,c"), isNull);
    });
  });

  group("reading a file", () {
    test("in any chunking, torn last line skipped, a last line without newline kept", () async {
      final text = "$header\n${row(0)}\n${row(1)}\ngarbage\n${row(2, seg: 2)}\n${row(3, seg: 2).substring(0, 30)}";
      for (final c in [1, 2, 7, 64, 100000]) {
        final (pts, st) = await read(text, chunk: c);
        expect(pts.map((p) => p.segment), [1, 1, 2], reason: "chunk $c");
        expect(st.skipped, 2, reason: "chunk $c");
      }
      final (pts, st) = await read("$header\n${row(0)}");
      expect(pts.length, 1);
      expect(st.skipped, 0);
    });
    test("an over-long line is skipped whole, the next row read", () async {
      final long = "x" * (maxCsvLine * 3);
      for (final c in [5, 1000, 100000]) {
        final (pts, st) = await read("$header\n$long\n${row(0)}\n$long", chunk: c);
        expect(pts.length, 1, reason: "chunk $c");
        expect(st.skipped, 2, reason: "chunk $c");
      }
    });
    test("not a location CSV: nothing read, every line counted", () async {
      final (pts, st) = await read("\$GPRMC,123519,A,4807.038,N\nhello\n");
      expect(pts, isEmpty);
      expect(st.skipped, 2);
      final (e, s2) = await read("");
      expect(e, isEmpty);
      expect(s2.skipped, 0);
    });
  });

  group("writers", () {
    final pts = [
      csvRow(row(0), csvHeader(header)!)!,
      csvRow(row(1, alt: "NaN", speed: "NaN"), csvHeader(header)!)!,
      csvRow(row(2, seg: 2), csvHeader(header)!)!,
      csvRow(row(3, seg: 2), csvHeader(header)!)!,
    ];
    test("GPX 1.1: segments, ele only when known, Garmin speed/course, escaped name", () {
      final x = write(TrackFormat.gpx11, pts, name: "a<b>&\"c'");
      final names = wellFormed(x);
      expect(names.where((n) => n == "trkseg").length, 2);
      expect(names.where((n) => n == "trkpt").length, 4);
      expect(names.where((n) => n == "ele").length, 3);
      expect(x, contains('<name>a&lt;b&gt;&amp;&quot;c&apos;</name>'));
      expect(x, contains('xmlns="http://www.topografix.com/GPX/1/1"'));
      expect(x, contains('<trkpt lat="48.1173" lon="11.5166667"><ele>545.4</ele><time>2026-12-08T00:52:05.000Z</time><sat>8</sat>'
          '<hdop>0.9</hdop><vdop>1.2</vdop><extensions><gpxtpx:TrackPointExtension><gpxtpx:speed>2.5</gpxtpx:speed>'
          '<gpxtpx:course>84.4</gpxtpx:course></gpxtpx:TrackPointExtension><bgnss:hacc>3</bgnss:hacc><bgnss:vacc>5</bgnss:vacc>'
          '</extensions></trkpt>'));
      expect(x, contains('<time>2026-12-08T00:52:05.100Z</time>'));
      expect(x, isNot(contains("NaN")));
      expect(x, isNot(contains("speed>0<")));
      final bare = write(TrackFormat.gpx11, pts, o: const TrackOptions(speed: false, accuracy: false));
      wellFormed(bare);
      expect(bare, isNot(contains("extensions")));
      expect(bare, isNot(contains("hdop")));
    });
    test("GPX 1.0: course and speed in the schema's order", () {
      final x = write(TrackFormat.gpx10, pts);
      wellFormed(x);
      expect(x, contains('version="1.0"'));
      expect(x, contains("<ele>545.4</ele><time>2026-12-08T00:52:05.000Z</time><course>84.4</course><speed>2.5</speed><sat>8</sat>"));
      expect(x, isNot(contains("extensions")));
    });
    test("KML: a line per run, clampToGround without height, a single point as Point", () {
      final x = write(TrackFormat.kml, pts);
      final names = wellFormed(x);
      expect(names.where((n) => n == "LineString").length, 1); // points 2-3 (segment 2)
      expect(names.where((n) => n == "Point").length, 2); // point 0 (height), point 1 (none)
      expect(x, contains("<altitudeMode>clampToGround</altitudeMode><coordinates>11.5166667,48.117301</coordinates>"));
      expect(x, contains("11.5166667,48.117302,545.4\n11.5166667,48.117303,545.4\n</coordinates>"));
      expect(x, isNot(contains("NaN")));
    });
    test("no points: still a valid document", () {
      for (final f in [TrackFormat.gpx11, TrackFormat.gpx10, TrackFormat.kml]) {
        wellFormed(write(f, const []));
      }
    });
    test("numbers never in exponent form", () {
      expect(dec(1e-7, 9), "0.0000001");
      expect(dec(-0.0000000001, 9), "0");
      expect(dec(12.5, 3), "12.5");
      expect(dec(100.0, 3), "100");
      expect(isoUtc(DateTime.utc(33, 1, 2, 3, 4, 5, 6)), "0033-01-02T03:04:05.006Z");
    });
  });

  group("export to a file", () {
    late Directory tmp;
    setUp(() => tmp = Directory.systemTemp.createTempSync("track"));
    tearDown(() => tmp.deleteSync(recursive: true));

    test("several recordings, one track each; a big file in bounded memory", () async {
      final a = File("${tmp.path}/2026-12-08_00-52-05_location.csv")..writeAsStringSync("$header\n${row(0)}\n${row(1)}\n");
      // ~45 MB, written in pieces
      final big = File("${tmp.path}/2026-12-09_00-00-00_location.csv");
      final s = big.openWrite()..write("$header\n");
      const n = 300000;
      for (var i = 0; i < n; i++) {
        s.write("${row(i, seg: 1 + i ~/ 100000)}\n");
        if (i % 10000 == 0) {
          await s.flush();
        }
      }
      s.write(row(n).substring(0, 20)); // torn by a kill
      await s.close();
      final rss0 = ProcessInfo.currentRss;
      var maxRss = rss0;
      final dst = "${tmp.path}/out.gpx";
      final st = await exportTrack([a.path, big.path], dst, TrackFormat.gpx11, const TrackOptions(), "x",
          onProgress: (_) => maxRss = ProcessInfo.currentRss > maxRss ? ProcessInfo.currentRss : maxRss);
      expect(st.points, n + 2);
      expect(st.segments, 1 + 3);
      expect(st.skipped, 1);
      expect(maxRss - rss0, lessThan(120 << 20), reason: "memory grew with the file");
      final out = File(dst);
      expect(out.lengthSync(), greaterThan(big.lengthSync()));
      // the head and tail are well-formed pieces
      final text = out.readAsStringSync();
      expect(RegExp("<trk>").allMatches(text).length, 2);
      expect(RegExp("<trkseg>").allMatches(text).length, 4);
      expect(text.endsWith("</trkseg>\n</trk>\n</gpx>\n"), isTrue);
    }, timeout: const Timeout(Duration(minutes: 3)));

    test("in an isolate; a cancel deletes the half-made file", () async {
      final src = File("${tmp.path}/2026-12-08_00-52-05_location.csv");
      final s = src.openWrite()..write("$header\n");
      for (var i = 0; i < 50000; i++) {
        s.write("${row(i)}\n");
      }
      await s.close();
      final dst = "${tmp.path}/out.kml";
      final job = exportInIsolate([src.path], dst, TrackFormat.kml, const TrackOptions(), "x");
      final st = await job.done;
      expect(st.points, 50000);
      wellFormed(File(dst).readAsStringSync());
      final dst2 = "${tmp.path}/out2.gpx";
      final job2 = exportInIsolate([src.path], dst2, TrackFormat.gpx10, const TrackOptions(), "x");
      job2.cancel();
      await expectLater(job2.done, throwsA(isA<Object>()));
      expect(File(dst2).existsSync(), isFalse);
      // a source that is gone
      await expectLater(exportTrack(["${tmp.path}/missing.csv"], "${tmp.path}/o.gpx", TrackFormat.gpx11, const TrackOptions(), "x"),
          throwsA(isA<FileSystemException>()));
      expect(File("${tmp.path}/o.gpx").existsSync(), isFalse);
    });
  });

  group("recording logic", () {
    test("options: offered values only", () async {
      await initPrefs({"rec_interval_s": 5, "rec_min_speed_kmh": 7, "rec_max_file_mb": 100, "rec_space_mb": 2000});
      expect({for (final e in recArgs(app.prefService).entries) if (e.value is int) e.key: e.value},
          {"rec_interval_s": 5, "rec_min_speed_kmh": 0, "rec_max_file_mb": 100, "rec_space_mb": 2000});
      await initPrefs({"rec_interval_s": 0, "rec_min_speed_kmh": 0, "rec_max_file_mb": 0, "rec_space_mb": 0});
      expect({for (final v in recArgs(app.prefService).values) if (v is int) v}, {0});
    });
    test("which files are recordings, newest first", () {
      final t = DateTime(2026);
      final l = recordedFiles([
        ("app_trace.txt", "/x/app_trace.txt", 5, t),
        ("2026-12-08_00-52-05_location.csv", "/x/a", 10, t),
        ("2026-12-09_10-00-00_rx.txt", "/x/b", 20, t),
        ("2026-12-09_10-00-00_2_rx.txt", "/x/c", 20, t),
        ("last_run.txt", "/x/d", 1, t),
        ("bluetooth_gnss_log_1_20261208-0052.txt.gz", "/x/e", 1, t),
      ]);
      expect(l.map((f) => f.name), ["2026-12-09_10-00-00_rx.txt", "2026-12-09_10-00-00_2_rx.txt", "2026-12-08_00-52-05_location.csv"]);
      expect(l.last.kind, RecKind.positions);
      expect(l.first.kind, RecKind.raw);
    });
    test("texts", () {
      expect(sizeText(999), "999 B");
      expect(sizeText(2500), "2.5 kB");
      expect(sizeText(45678), "46 kB");
      expect(sizeText(12345678), "12.3 MB");
      expect(sizeText(2500000000), "2.50 GB");
      expect(recState(null, null), RecState.off);
      expect(recState("none", null), RecState.off); // mockStatusReset
      expect(recState("a.csv", null), RecState.on);
      expect(recState("a.csv", true), RecState.paused);
      expect(recDetail(RecState.on, 45678, 123456), "Positions 46 kB, receiver data 123 kB");
      expect(recDetail(RecState.on, null, "x"), "Positions -, receiver data -");
      expect(exportName(["2026-12-08_00-52-05_location.csv"], TrackFormat.gpx11), "2026-12-08_00-52-05.gpx");
      expect(exportName(["2026-12-09_00-00-00_location.csv", "2026-12-08_00-52-05_location.csv"], TrackFormat.kml),
          "2026-12-09_00-00-00_and_1_more.kml");
      expect(exportResultText(1, 1, 0), "1 point in 1 segment");
      expect(exportResultText(10, 2, 3), "10 points in 2 segments; 3 damaged rows skipped");
    });
  });

  group("screens", () {
    late FakePlatform fp;
    late Directory dir;
    setUp(() {
      dir = Directory.systemTemp.createTempSync("reclog");
    });
    tearDown(() => dir.deleteSync(recursive: true));

    Future<void> start(WidgetTester tester, Map<String, Object> prefs) async {
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      lastEnd.value = ("", 0);
      granted_perm = false;
      mockStatusReset();
      connectSelectedDevice.value = loadingSelectedDevice;
      fp = FakePlatform()..install();
      addTearDown(fp.uninstall);
      fp.bdMap = {"00:11:22:33:44:55": "Garmin GLO 2"};
      fp.traceFile = File("${dir.path}/app_trace.txt")..writeAsStringSync("");
      app.log_dir = dir.path;
      await initPrefs(prefs);
      tester.view.physicalSize = const Size(412, 6000);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
    }

    Future<void> connected(WidgetTester tester, Map<String, Object?> extra) async {
      fp.btConnected = true;
      await tester.pumpWidget(const app.App());
      await checkConnectState();
      await tester.pump(const Duration(milliseconds: 300));
      final now = DateTime.now().millisecondsSinceEpoch;
      fp.send(JavaSide().event(100, now, now)..addAll(extra));
      await tester.pump(const Duration(milliseconds: 300));
      await checkConnectState();
      await tester.pump(const Duration(milliseconds: 300));
    }

    Future<void> done(WidgetTester tester) async {
      fp.btConnected = false;
      isBtConnected.value = false;
      await tester.pumpWidget(const SizedBox());
    }

    const recording = {
      "logfile_rx": "2026-12-08_00-52-05_rx.txt",
      "logfile_rx_n_bytes": 123456,
      "logfile_location": "2026-12-08_00-52-05_location.csv",
      "logfile_location_n_bytes": 45678,
    };

    testWidgets("the recording line: Record, Pause, Resume, Stop through the service", (tester) async {
      await start(tester, {"log_bt_rx": false, "target_bdaddr": "00:11:22:33:44:55"});
      await connected(tester, const {});
      expect(find.byType(RecordingCard), findsOneWidget);
      expect(find.text("Not recording"), findsOneWidget);
      // under the glance grid, above the details
      expect(tester.getTopLeft(find.byType(RecordingCard)).dy, greaterThan(tester.getTopLeft(find.byType(GlanceGrid)).dy));
      await tester.tap(find.text("Record"));
      await tester.pump();
      expect(fp.rxLogOn, isTrue);
      expect(app.prefService.get('log_bt_rx'), isTrue);
      fp.send(JavaSide().event(101, DateTime.now().millisecondsSinceEpoch, DateTime.now().millisecondsSinceEpoch)..addAll(recording));
      await tester.pump(const Duration(milliseconds: 300));
      expect(find.text("Recording"), findsOneWidget);
      expect(find.text("Positions 46 kB, receiver data 123 kB"), findsOneWidget);
      await tester.tap(find.text("Pause"));
      await tester.pump();
      expect(fp.recPaused, isTrue);
      expect(find.text("Recording paused"), findsOneWidget);
      await tester.tap(find.text("Resume"));
      await tester.pump();
      expect(fp.recPaused, isFalse);
      expect(find.text("Recording"), findsOneWidget);
      await tester.tap(find.text("Stop"));
      await tester.pump();
      expect(fp.rxLogOn, isFalse);
      expect(app.prefService.get('log_bt_rx'), isFalse);
      expect(find.text("Not recording"), findsOneWidget);
      // the service stopped: a fix without the file keys keeps it off
      fp.send(JavaSide().event(102, DateTime.now().millisecondsSinceEpoch, DateTime.now().millisecondsSinceEpoch));
      await tester.pump(const Duration(milliseconds: 300));
      expect(find.text("Not recording"), findsOneWidget);
      await done(tester);
    });

    testWidgets("Recorded files: list with size and date, the open file kept, delete, select all", (tester) async {
      await start(tester, {"log_bt_rx": true});
      File("${dir.path}/2026-12-07_10-00-00_location.csv").writeAsStringSync("$header\n${row(0)}\n");
      File("${dir.path}/2026-12-07_10-00-00_rx.txt").writeAsBytesSync(List.filled(2500, 65));
      File("${dir.path}/2026-12-08_00-52-05_location.csv").writeAsStringSync("$header\n");
      paramMapSubscribe("logfile_location");
      paramMap["logfile_location"]!.value = "2026-12-08_00-52-05_location.csv"; // being recorded
      await tester.pumpWidget(PrefService(service: app.prefService, child: const MaterialApp(home: RecordedFilesScreen())));
      await settleIo(tester);
      expect(find.text("2026-12-07_10-00-00_rx.txt"), findsOneWidget);
      expect(find.text("app_trace.txt"), findsNothing);
      expect(find.textContaining("Receiver data (raw), 2.5 kB\n2026-"), findsOneWidget);
      expect(find.textContaining("recording now"), findsOneWidget);
      expect(find.textContaining("3 files"), findsOneWidget);
      // the open file's Delete is off
      final openTile = find.ancestor(of: find.text("2026-12-08_00-52-05_location.csv"), matching: find.byType(ListTile));
      final del = tester.widget<IconButton>(find.descendant(of: openTile, matching: find.widgetWithIcon(IconButton, Icons.delete_outline)));
      expect(del.onPressed, isNull);
      // delete one
      final rawTile = find.ancestor(of: find.text("2026-12-07_10-00-00_rx.txt"), matching: find.byType(ListTile));
      await tester.tap(find.descendant(of: rawTile, matching: find.byTooltip("Delete")));
      await tester.pumpAndSettle();
      expect(find.text("Delete this file?"), findsOneWidget);
      await tester.tap(find.text("Delete").last);
      await tester.pump();
      await settleIo(tester);
      expect(File("${dir.path}/2026-12-07_10-00-00_rx.txt").existsSync(), isFalse);
      expect(find.text("2026-12-07_10-00-00_rx.txt"), findsNothing);
      // select all, then delete: the open file stays
      await tester.tap(find.byTooltip("Select all"));
      await tester.pump();
      expect(find.text("2 selected"), findsOneWidget);
      await tester.tap(find.byTooltip("Delete selected"));
      await tester.pumpAndSettle();
      expect(find.textContaining("The file being recorded is kept."), findsOneWidget);
      await tester.tap(find.text("Delete").last);
      await tester.pump();
      await settleIo(tester);
      expect(File("${dir.path}/2026-12-08_00-52-05_location.csv").existsSync(), isTrue);
      expect(File("${dir.path}/2026-12-07_10-00-00_location.csv").existsSync(), isFalse);
      expect(File("${dir.path}/app_trace.txt").existsSync(), isTrue);
      // share asks for the format first
      await tester.tap(find.byTooltip("Share"));
      await tester.pumpAndSettle();
      for (final f in TrackFormat.values) {
        expect(find.text(trackFormatLabel(f)), findsOneWidget);
      }
      await tester.tapAt(const Offset(10, 10)); // dismissed: nothing shared
      await tester.pumpAndSettle();
      // privacy: the trace has counts, no names
      final trace = fp.traceFile!.readAsStringSync();
      expect(trace, contains("recorded files: deleted 1 of 1 files"));
      for (final v in ["2026-12-07", "2026-12-08", "_location", "_rx", "48.117"]) {
        expect(trace.contains(v), isFalse, reason: "$v in the trace: $trace");
      }
      await tester.pumpWidget(const SizedBox());
      fp.uninstall();
    });

    testWidgets("Settings has the Recording options and the switch moved there", (tester) async {
      await start(tester, {});
      await tester.pumpWidget(PrefService(service: app.prefService, child: const MaterialApp(home: Scaffold(body: SingleChildScrollView(child: RecordingSettings())))));
      await tester.pump();
      for (final t in ["Save a log of positions and receiver data", "Position every", "Only when moving faster than", "Largest file",
        "Space for recordings", "Recorded files"]) {
        expect(find.text(t), findsOneWidget, reason: t);
      }
      await tester.pumpWidget(const SizedBox());
    });
  });
}
