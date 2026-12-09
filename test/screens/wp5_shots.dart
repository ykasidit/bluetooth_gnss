// Track recording (WP5) screenshots: the recording line, Settings > Recording, Recorded files
// with its format sheet, at three sizes and text 1.5.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/recording_view.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import '../support/fake_platform.dart';

Future<void> wp5Shots(WidgetTester tester, String outDir) async {
  final tmp = Directory.systemTemp.createTempSync("btgnss_wp5");
  addTearDown(() => tmp.deleteSync(recursive: true));
  final fp = FakePlatform()..install();
  addTearDown(fp.uninstall);
  fp.traceFile = File("${tmp.path}/app_trace.txt")..writeAsStringSync("");
  app.log_dir = tmp.path;
  await initPrefs({"log_bt_rx": true, "rec_interval_s": 5, "rec_min_speed_kmh": 0, "rec_max_file_mb": 0, "rec_space_mb": 2000, "track_speed": true, "track_accuracy": true});
  fp.btConnected = true;
  for (final (name, n) in const [
    ("2026-12-06_08-12-40_location.csv", 2400000),
    ("2026-12-06_08-12-40_rx.txt", 31000000),
    ("2026-12-07_17-03-02_location.csv", 880000),
    ("2026-12-07_17-03-02_rx.txt", 9200000),
    ("2026-12-08_00-52-05_location.csv", 45678),
    ("2026-12-08_00-52-05_rx.txt", 123456),
  ]) {
    final raf = File("${tmp.path}/$name").openSync(mode: FileMode.write);
    raf.truncateSync(n);
    raf.closeSync();
  }
  for (final k in ["logfile_rx", "logfile_rx_n_bytes", "logfile_location", "logfile_location_n_bytes", "logfile_paused"]) {
    paramMapSubscribe(k);
  }
  paramMap["logfile_rx"]!.value = "2026-12-08_00-52-05_rx.txt";
  paramMap["logfile_rx_n_bytes"]!.value = 123456;
  paramMap["logfile_location"]!.value = "2026-12-08_00-52-05_location.csv";
  paramMap["logfile_location_n_bytes"]!.value = 45678;

  for (final (w, h, scale) in const [(360.0, 640.0, 1.0), (640.0, 360.0, 1.0), (1280.0, 720.0, 1.0), (360.0, 640.0, 1.5)]) {
    tester.view.physicalSize = Size(w * 2, h * 2);
    tester.view.devicePixelRatio = 2;
    tester.platformDispatcher.textScaleFactorTestValue = scale;
    final key = GlobalKey();
    final tag = "${w.round()}x${h.round()}${scale == 1.0 ? "" : "_text1.5"}";
    Future<void> shot(String name) async {
      await tester.pump();
      await tester.runAsync(() async {
        final img = await captureImage(find.byKey(key).evaluate().single);
        final bd = await img.toByteData(format: ui.ImageByteFormat.png);
        File("$outDir/${name}_$tag.png").writeAsBytesSync(bd!.buffer.asUint8List());
        img.dispose();
      });
    }

    Widget wrap(Widget home) => RepaintBoundary(
        key: key,
        child: PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home)));

    paramMap["logfile_paused"]!.value = null;
    await tester.pumpWidget(wrap(Scaffold(
        appBar: AppBar(title: const Text("Bluetooth GNSS")),
        body: ListView(children: const [RecordingCard()]))));
    await shot("wp5_card");
    paramMap["logfile_paused"]!.value = true;
    await shot("wp5_card_paused");

    await tester.pumpWidget(wrap(Scaffold(
        appBar: AppBar(title: const Text("Settings")),
        body: const SingleChildScrollView(child: RecordingSettings()))));
    await shot("wp5_settings");

    await tester.pumpWidget(wrap(const RecordedFilesScreen()));
    for (var i = 0; i < 50 && find.byType(Checkbox).evaluate().length < 2; i++) {
      await settleIo(tester, 2); // the folder is read with real IO
    }
    await shot("wp5_files");
    await tester.tap(find.byType(Checkbox).at(0));
    await tester.tap(find.byType(Checkbox).at(1));
    await tester.pump();
    await shot("wp5_files_selected");
    await tester.tap(find.byTooltip("Share selected"));
    await tester.pumpAndSettle();
    await shot("wp5_format_sheet");
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
  }
  tester.platformDispatcher.clearTextScaleFactorTestValue();
  tester.view.reset();
}
