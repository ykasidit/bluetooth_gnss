// WP12 on screen: the file types a recording writes (one checkbox each under the recording
// switch, sent with the connect args and with Record), the card and the Recorded files page with
// every file of a recording, "every type off" said and nothing started, Show on map, the map's
// layer sheet with recordings and files from other apps, a file opened with the app, and the
// privacy rule (the trace gets kinds and counts, never a name or a position).
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_layers.dart';
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/recording_logic.dart';
import 'package:bluetooth_gnss/recording_view.dart';
import 'package:bluetooth_gnss/track_export.dart' show TrackFormat;
import 'package:bluetooth_gnss/track_layers.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';
import 'support/rec_menu.dart';

const stamp = "2026-12-08_00-52-05";

String gpx(int n, {double lat = 13.7}) {
  final b = StringBuffer('<?xml version="1.0" encoding="UTF-8"?>\n<gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">\n<trk>\n<trkseg>\n');
  for (var i = 0; i < n; i++) {
    b.write('<trkpt lat="${(lat + i * 1e-4).toStringAsFixed(9)}" lon="${(100.5 + i * 1e-4).toStringAsFixed(9)}"></trkpt>\n');
  }
  b.write("</trkseg>\n</trk>\n</gpx>\n");
  return b.toString();
}

String geojson(int n) {
  final pts = [for (var i = 0; i < n; i++) "[${100.6 + i * 1e-4},${13.6 + i * 1e-4}]"];
  return '{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"coordinates":[${pts.join(",")}],"type":"LineString"}}]}\n';
}

void main() {
  group("logic", () {
    test("defaults: CSV and raw on, the rest off, sent with the connect args", () async {
      await initPrefs();
      for (final k in recFileTypes.keys) {
        await app.prefService.remove(k);
      }
      expect(recTypes(app.prefService), recFileTypes);
      final a = recArgs(app.prefService);
      for (final e in recFileTypes.entries) {
        expect(a[e.key], e.value, reason: e.key);
      }
      expect(a["track_speed"], isTrue);
      await initPrefs({"rec_csv": false, "rec_gpx": true, "rec_kml": "yes"});
      expect(recTypes(app.prefService)["rec_csv"], isFalse);
      expect(recTypes(app.prefService)["rec_gpx"], isTrue);
      expect(recTypes(app.prefService)["rec_kml"], isFalse, reason: "not a switch value: the default");
      // the app defaults match the logic's defaults (Java track_files.from_args has the same)
      for (final e in recFileTypes.entries) {
        expect(app.appDefaults[e.key], e.value, reason: e.key);
      }
    });

    test("any type, shareable", () {
      final none = {for (final k in recFileTypes.keys) k: false};
      expect(recAnyType(none), isFalse);
      expect(recNoShareable(none), isTrue);
      expect(recAnyType({...none, "rec_nmea": true}), isTrue);
      expect(recNoShareable({...none, "rec_nmea": true, "rec_geojson": true, "rec_raw": true}), isTrue);
      for (final k in ["rec_csv", "rec_gpx", "rec_kml"]) {
        expect(recNoShareable({...none, k: true}), isFalse, reason: k);
      }
    });

    test("every file of a recording is a recording; others are not", () {
      final kinds = {
        "${stamp}_location.csv": RecKind.positions,
        "${stamp}_rx.txt": RecKind.raw,
        "${stamp}_track.gpx": RecKind.gpx,
        "${stamp}_track.geojson": RecKind.geojson,
        "${stamp}_track.kml": RecKind.kml,
        "${stamp}_receiver.nmea": RecKind.nmea,
        "${stamp}_2_track.gpx": RecKind.gpx,
      };
      kinds.forEach((n, k) => expect(recordedKind(n), k, reason: n));
      for (final n in ["${stamp}_track.gpx.tmp", "x_track.gpx", "${stamp}_track.kmz", "${stamp}_receiver.txt", "app_trace.txt"]) {
        expect(recordedKind(n), isNull, reason: n);
      }
      expect(recLayerFormat(RecKind.raw), isNull);
      expect(recLayerFormat(RecKind.gpx), LayerFormat.gpx);
      expect(exportName(["${stamp}_track.gpx"], TrackFormat.kml), "$stamp.kml");
    });

    test("open files from the event: names and sizes, damaged entries skipped", () {
      expect(recOpenFiles(null, null), isEmpty);
      expect(recOpenFiles("x", [1]), isEmpty);
      expect(recOpenFiles(["a_track.gpx", 3, "", null, "b"], [10, 20]), [("a_track.gpx", 10), ("b", null)]);
      expect(recState(null, false, ["${stamp}_track.gpx"]), RecState.on);
      expect(recState(null, true, ["${stamp}_track.gpx"]), RecState.paused);
      expect(recState(null, false, const []), RecState.off);
      expect(recState(null, false, ["none"]), RecState.off);
      expect(cardRecState(null, false, RecState.off, ["${stamp}_track.gpx"]), RecState.on);
      expect(recDetail(RecState.on, null, null, [("${stamp}_track.gpx", 12000), ("${stamp}_receiver.nmea", null)]), "GPX 12 kB, NMEA -");
    });
  });

  group("screens", () {
    late FakePlatform fp;
    late Directory dir;
    setUp(() => dir = Directory.systemTemp.createTempSync("wp12"));
    tearDown(() {
      mapLayers.value = const [];
      mapLayerFit.value = null;
      dir.deleteSync(recursive: true);
    });

    Future<void> start(WidgetTester tester, Map<String, Object> prefs, {double w = 412, double h = 3000}) async {
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      mockStatusReset();
      fp = FakePlatform()..install();
      addTearDown(fp.uninstall);
      fp.traceFile = File("${dir.path}/app_trace.txt")..writeAsStringSync("");
      app.log_dir = dir.path;
      await initPrefs({...recFileTypes, ...prefs});
      tester.view.physicalSize = Size(w, h);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
    }

    Widget host(Widget child) => PrefService(service: app.prefService, child: MaterialApp(home: child));

    String trace() => fp.traceFile!.readAsStringSync();

    void noNames() {
      final t = trace();
      for (final v in [stamp, "_track", ".gpx", ".geojson", "13.7", "100.5", "walk"]) {
        expect(t.contains(v), isFalse, reason: "$v in the trace: $t");
      }
    }

    testWidgets("Settings: one checkbox per file under the switch; every type off is said", (tester) async {
      await start(tester, {"log_bt_rx": true});
      await tester.pumpWidget(host(const Scaffold(body: SingleChildScrollView(child: RecordingSettings()))));
      await tester.pump();
      for (final t in ["Files a recording writes", "Location CSV", "Raw receiver data", "GPX 1.1", "GeoJSON", "KML 2.2", "NMEA sentences"]) {
        expect(find.text(t), findsOneWidget, reason: t);
      }
      expect(find.textContaining("nothing would be saved"), findsNothing);
      // CSV off, raw on: no GPX / KML possible -> the hint
      await tester.tap(find.text("Location CSV"));
      await tester.pump();
      expect(app.prefService.get('rec_csv'), isFalse);
      expect(find.text("To share a recording as GPX or KML, switch on Location CSV, GPX or KML."), findsOneWidget);
      await tester.tap(find.text("GPX 1.1"));
      await tester.pump();
      expect(find.text("To share a recording as GPX or KML, switch on Location CSV, GPX or KML."), findsNothing);
      // every type off
      await tester.tap(find.text("GPX 1.1"));
      await tester.tap(find.text("Raw receiver data"));
      await tester.pump();
      expect(find.text(recNothingText()), findsOneWidget);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets("the card: Record with every type off starts nothing; with GPX only it sends the types and lists the file", (tester) async {
      await start(tester, {"log_bt_rx": false, for (final k in recFileTypes.keys) k: false});
      fp.btConnected = true;
      await tester.pumpWidget(host(const Scaffold(body: RecordingCard())));
      await tester.tap(find.text("Record"));
      await tester.pump();
      expect(fp.rxLogOn, isNull, reason: "nothing asked of the service");
      expect(app.prefService.get('log_bt_rx'), isFalse);
      expect(find.text(recNothingText()), findsOneWidget);
      await tester.pump(const Duration(seconds: 5));
      await app.prefService.set('rec_gpx', true);
      await tester.tap(find.text("Record"));
      await tester.pump();
      expect(fp.rxLogOn, isTrue);
      expect(fp.rxLogTypes, {...{for (final k in recFileTypes.keys) k: false}, "rec_gpx": true});
      // the service's event: no CSV, so no logfile_location; the files list says it records
      paramMapSubscribe("logfile_files");
      paramMapSubscribe("logfile_files_n_bytes");
      paramMap["logfile_files"]!.value = ["${stamp}_track.gpx"];
      paramMap["logfile_files_n_bytes"]!.value = [12000];
      await tester.pump();
      expect(find.text("Recording"), findsOneWidget);
      expect(find.text("GPX 12 kB"), findsOneWidget);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets("Recorded files: every kind listed, Show on map only for tracks, the open GPX kept, shared as it is", (tester) async {
      await start(tester, {});
      File("${dir.path}/${stamp}_track.gpx").writeAsStringSync(gpx(5));
      File("${dir.path}/${stamp}_rx.txt").writeAsStringSync("x");
      File("${dir.path}/${stamp}_receiver.nmea").writeAsStringSync("");
      paramMapSubscribe("logfile_files");
      paramMap["logfile_files"]!.value = ["${stamp}_receiver.nmea"];
      await tester.pumpWidget(host(const RecordedFilesScreen()));
      await settleIo(tester);
      expect(find.textContaining("Track (GPX), "), findsOneWidget);
      expect(find.textContaining("Receiver NMEA, "), findsOneWidget);
      expect(find.textContaining("Receiver data (raw), "), findsOneWidget);
      for (final (n, map) in [("${stamp}_track.gpx", true), ("${stamp}_receiver.nmea", true), ("${stamp}_rx.txt", false)]) {
        await openRecMenu(tester, n);
        expect(recMenuItem("Show on map"), map ? findsOneWidget : findsNothing, reason: "not for the raw log: $n");
        await tester.tapAt(const Offset(2, 2));
        await tester.pumpAndSettle();
      }
      expect(await recMenuEnabled(tester, "${stamp}_receiver.nmea", "Delete"), isFalse);
      // the GPX file: no format question, it is already GPX
      await openRecMenu(tester, "${stamp}_track.gpx");
      await tester.tap(recMenuItem("Share"));
      await tester.pump();
      expect(find.text("Share the positions as"), findsNothing);
      await tester.pumpWidget(const SizedBox());
      paramMap["logfile_files"]!.value = null;
    });

    testWidgets("Show on map: the layer is read and drawn on the map that opens", (tester) async {
      await start(tester, {}, h: 800);
      File("${dir.path}/${stamp}_track.gpx").writeAsStringSync(gpx(50));
      await tester.pumpWidget(host(const RecordedFilesScreen()));
      await settleIo(tester);
      await openRecMenu(tester, "${stamp}_track.gpx");
      await tester.tap(recMenuItem("Show on map"));
      await tester.pump();
      await settleIo(tester, 60);
      expect(find.byType(MapScreen), findsOneWidget);
      expect(mapLayers.value.length, 1);
      expect(mapLayers.value.single.data!.points, 50);
      expect(find.byType(PolylineLayer), findsWidgets);
      expect(trace(), contains("map layers: added a recorded GPX layer: 50 points, 50 kept, 0 damaged"));
      noNames();
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets("the layer sheet: recordings with a checkbox, two layers on, a file from another app, the cap", (tester) async {
      await start(tester, {}, h: 2400);
      File("${dir.path}/${stamp}_track.gpx").writeAsStringSync(gpx(20));
      File("${dir.path}/2026-12-07_10-00-00_track.geojson").writeAsStringSync(geojson(30));
      File("${dir.path}/2026-12-07_10-00-00_rx.txt").writeAsStringSync("x");
      final outside = File("${dir.path}/walk.gpx")..writeAsStringSync(gpx(7, lat: 13.8));
      await tester.pumpWidget(host(const MapPage()));
      await tester.tap(find.byTooltip("Map layers"));
      await tester.pumpAndSettle();
      await settleIo(tester);
      expect(find.text("Recorded tracks"), findsOneWidget);
      expect(find.text("${stamp}_track.gpx"), findsOneWidget);
      expect(find.text("2026-12-07_10-00-00_rx.txt"), findsNothing, reason: "the raw log is not a track");
      await tester.ensureVisible(find.text("${stamp}_track.gpx"));
      await tester.pumpAndSettle();
      await tester.tap(find.text("${stamp}_track.gpx"));
      await tester.pump();
      await settleIo(tester, 40);
      await tester.ensureVisible(find.text("2026-12-07_10-00-00_track.geojson"));
      await tester.pumpAndSettle();
      await tester.tap(find.text("2026-12-07_10-00-00_track.geojson"));
      await tester.pump();
      await settleIo(tester, 40);
      expect(mapLayers.value.map((l) => l.data?.points), [20, 30]);
      expect(find.textContaining("Track (GPX), "), findsOneWidget);
      expect(find.textContaining(", 20 points"), findsOneWidget);
      expect(find.textContaining(", 30 points"), findsOneWidget);
      // a file from another app, through the picker
      fp.trackPick = {"path": outside.path, "name": "walk.gpx"};
      await tester.ensureVisible(find.text("Open a file"));
      await tester.pumpAndSettle();
      await tester.tap(find.text("Open a file"));
      await tester.pump();
      await settleIo(tester, 40);
      expect(find.text("Files from other apps"), findsOneWidget);
      expect(find.text("walk.gpx"), findsOneWidget);
      expect(mapLayers.value.length, 3);
      // unticking removes it
      await tester.ensureVisible(find.text("walk.gpx"));
      await tester.pumpAndSettle();
      await tester.tap(find.text("walk.gpx"));
      await tester.pump();
      expect(mapLayers.value.length, 2);
      // too big, unreadable, not a track: said, nothing added
      fp.trackPick = {"error": "too_big"};
      await tester.tap(find.text("Open a file"));
      await tester.pump();
      await settleIo(tester);
      expect(find.text("The file is larger than 200 MB."), findsOneWidget);
      tester.state<ScaffoldMessengerState>(find.byType(ScaffoldMessenger)).clearSnackBars();
      await tester.pumpAndSettle();
      final txt = File("${dir.path}/notes.txt")..writeAsStringSync("hello");
      fp.trackPick = {"path": txt.path, "name": "notes.txt"};
      await tester.tap(find.text("Open a file"));
      await tester.pump();
      await settleIo(tester, 40);
      expect(find.textContaining("Not a track file this app reads"), findsOneWidget);
      expect(mapLayers.value.length, 2);
      noNames();
      await tester.pumpWidget(const SizedBox());
    });

    test("the layer cap", () async {
      final f = File("${Directory.systemTemp.createTempSync("wp12cap").path}/a.gpx")..writeAsStringSync(gpx(2));
      mapLayers.value = [for (var i = 0; i < layersMax; i++) MapLayer("/x$i", "x", false, i, LayerFormat.gpx, LayerData.empty)];
      expect(await addLayer(f.path, "a.gpx", recorded: false), "At most $layersMax layers on the map. Remove one first.");
      expect(mapLayers.value.length, layersMax);
      mapLayers.value = const [];
      expect(await addLayer(f.path, "a.gpx", recorded: false), isNull);
      expect(await addLayer(f.path, "a.gpx", recorded: false), isNull, reason: "already shown: nothing more");
      expect(mapLayers.value.length, 1);
      f.parent.deleteSync(recursive: true);
    });

    testWidgets("a file opened with the app: the 2 s poll takes it once and the map opens with it", (tester) async {
      await start(tester, {}, h: 800);
      final f = File("${dir.path}/route.geojson")..writeAsStringSync(geojson(4));
      await tester.pumpWidget(host(const TrackImportListener(child: Scaffold(body: Text("home")))));
      fp.trackImport = {"path": f.path, "name": "route.geojson"};
      await tester.runAsync(pollTrackImport);
      await tester.runAsync(pollTrackImport); // taken once
      await tester.pump();
      await settleIo(tester, 60);
      expect(find.byType(MapScreen), findsOneWidget);
      expect(mapLayers.value.single.name, "route.geojson");
      expect(mapLayers.value.single.recorded, isFalse);
      expect(fp.calls["take_track_import"], 2);
      expect(utf8.encode(trace()).length, greaterThan(0));
      expect(trace().contains("route"), isFalse);
      await tester.pumpWidget(const SizedBox());
    });
  });
}
