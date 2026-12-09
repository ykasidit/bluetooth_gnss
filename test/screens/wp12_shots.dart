// WP12 screenshots, English and Japanese at three sizes with text 1.5: Settings > Recording with
// one checkbox per file, the recording card listing every open file, the Recorded files page with
// GPX / GeoJSON / NMEA files, the map with two recordings as layers and its layer sheet.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_layers.dart';
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/recording_logic.dart';
import 'package:bluetooth_gnss/recording_view.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import '../support/fake_platform.dart';
import 'wp10_shots.dart' show loadCjkFont;

String _gpx(int n, double lat, double lon, double turn) {
  final b = StringBuffer('<?xml version="1.0" encoding="UTF-8"?>\n<gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">\n<trk>\n<trkseg>\n');
  for (var i = 0; i < n; i++) {
    b.write('<trkpt lat="${(lat + i * 2e-5).toStringAsFixed(9)}" lon="${(lon + i * 1e-5 + (i * turn) * (i * turn) * 1e-5).toStringAsFixed(9)}"></trkpt>\n');
  }
  b.write("</trkseg>\n</trk>\n</gpx>\n");
  return b.toString();
}

String _geojson(int n, double lat, double lon) {
  final pts = [for (var i = 0; i < n; i++) "[${(lon + i * 2e-5).toStringAsFixed(9)},${(lat + (i % 40) * 1e-5 + i * 5e-6).toStringAsFixed(9)}]"];
  return '{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"segment":1},"geometry":{"coordinates":[${pts.join(",")}],"type":"LineString"}}]}\n';
}

Future<void> wp12Shots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final tmp = Directory.systemTemp.createTempSync("btgnss_wp12");
  addTearDown(() => tmp.deleteSync(recursive: true));
  app.log_dir = tmp.path;
  const now = "2026-12-08_00-52-05";
  File("${tmp.path}/${now}_track.gpx").writeAsStringSync(_gpx(300, 35.6586, 139.7454, 0.02));
  File("${tmp.path}/${now}_receiver.nmea").writeAsStringSync("");
  File("${tmp.path}/2026-12-07_17-03-02_track.geojson").writeAsStringSync(_geojson(300, 35.6590, 139.7440));
  File("${tmp.path}/2026-12-07_17-03-02_track.gpx").writeAsStringSync(_gpx(300, 35.6590, 139.7440, 0));
  File("${tmp.path}/2026-12-07_17-03-02_rx.txt").writeAsBytesSync(List.filled(9200, 36));
  for (final lang in const [langEn, langJa]) {
    for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
      tester.platformDispatcher.textScaleFactorTestValue = 1.5;
      final fp = FakePlatform()..install();
      fp.traceFile = File("${tmp.path}/app_trace.txt")..writeAsStringSync("");
      paramMap.clear();
      await initPrefs({prefAppLang: lang, "log_bt_rx": true, ...recFileTypes, "rec_csv": false, "rec_gpx": true, "rec_nmea": true});
      await app.prefService.setDefaultValues(app.appDefaults);
      await setAppLang(lang);
      fp.btConnected = true;
      for (final k in ["logfile_files", "logfile_files_n_bytes", "logfile_paused"]) {
        paramMapSubscribe(k);
      }
      paramMap["logfile_files"]!.value = ["${now}_rx.txt", "${now}_track.gpx", "${now}_receiver.nmea"];
      paramMap["logfile_files_n_bytes"]!.value = [123456, 45678, 98765];
      tester.view.physicalSize = Size(w * 2, h * 2);
      tester.view.devicePixelRatio = 2;
      final tag = "${lang}_${w.round()}x${h.round()}_text1.5";
      final key = GlobalKey();

      Future<void> shot(String name) async {
        await tester.pump();
        await tester.runAsync(() async {
          final img = await captureImage(find.byKey(key).evaluate().single);
          final bd = await img.toByteData(format: ui.ImageByteFormat.png);
          File("$outDir/wp12_${name}_$tag.png").writeAsBytesSync(bd!.buffer.asUint8List());
          img.dispose();
        });
      }

      Widget wrap(Widget home) => RepaintBoundary(
          key: key, child: PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home)));

      // 1. Settings > Recording: the file types under the switch
      await tester.pumpWidget(wrap(Scaffold(appBar: AppBar(title: Text(tr("Settings"))), body: const SingleChildScrollView(child: RecordingSettings()))));
      await tester.pump();
      await tester.ensureVisible(find.text(tr("Files a recording writes")));
      await tester.pumpAndSettle();
      await shot("settings_types");
      await tester.ensureVisible(find.text(tr("NMEA sentences")));
      await tester.pumpAndSettle();
      await shot("settings_types_end");

      // 2. the recording card: every open file
      await tester.pumpWidget(wrap(Scaffold(appBar: AppBar(title: const Text("Bluetooth GNSS")), body: ListView(children: const [RecordingCard()]))));
      await shot("card");

      // 3. Recorded files
      await tester.pumpWidget(wrap(const RecordedFilesScreen()));
      await settleIo(tester);
      await shot("recorded_files");

      // 4. the map with two recordings as layers, then its layer sheet
      mapLayers.value = const [];
      await tester.pumpWidget(wrap(const MapPage()));
      await tester.runAsync(() async {
        await addLayer("${tmp.path}/${now}_track.gpx", "${now}_track.gpx", recorded: true);
        await addLayer("${tmp.path}/2026-12-07_17-03-02_track.geojson", "2026-12-07_17-03-02_track.geojson", recorded: true);
      });
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      await shot("map_two_layers");
      await tester.tap(find.byTooltip(tr("Map layers")));
      await tester.pumpAndSettle();
      await settleIo(tester);
      await tester.ensureVisible(find.text(tr("Recorded tracks")));
      await tester.pumpAndSettle();
      await shot("layer_sheet");
      await tester.ensureVisible(find.text(tr("Open a file")));
      await tester.pumpAndSettle();
      await shot("layer_sheet_end");

      await tester.pumpWidget(const SizedBox());
      await tester.pump(const Duration(seconds: 1));
      mapLayers.value = const [];
      mapLayerFit.value = null;
      paramMap["logfile_files"]!.value = null;
      fp.uninstall();
    }
  }
  langPref.value = langAuto; // no channel left to tell: the fake platform is gone
  applyLang(const ["en"]);
  tester.platformDispatcher.clearTextScaleFactorTestValue();
  tester.view.reset();
}
