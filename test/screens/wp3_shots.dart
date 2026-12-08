// Alarms (WP3) screenshots: the active-alarm row (two alarms, one coming and going; then
// silenced) and Settings > Alarms with the RTK preset, at three sizes and text 1.5.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/alarm_logic.dart';
import 'package:bluetooth_gnss/alarm_view.dart';
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/main.dart' as app;
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import '../support/fake_platform.dart';

Future<void> wp3Shots(WidgetTester tester, String outDir) async {
  final fp = FakePlatform()..install();
  addTearDown(fp.uninstall);
  final rtk = alarmPresets.firstWhere((p) => p.id == "rtk");
  await initPrefs({...alarmDefaults, ...rtk.values, "time_ref": "utc"});
  final now = DateTime.now().millisecondsSinceEpoch;
  final active = [
    {"id": "rtk_lost", "text": "RTK fixed lost", "since_ms": now - 94000, "flaps": 0, "flapping": false},
    {"id": "corr_age", "text": "Corrections older than 10 s", "since_ms": now - 610000, "flaps": 7, "flapping": true},
  ];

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

    fp.alarmStatusMap = {"active": active, "silenced": false};
    await pollAlarms();
    await tester.pumpWidget(wrap(Scaffold(
        appBar: AppBar(title: const Text("Bluetooth GNSS")),
        body: ListView(children: const [
          AlarmRow(),
          ListTile(title: Text("Status"), subtitle: Text("(the rest of the main screen)")),
        ]))));
    await shot("wp3_alarm_row");
    fp.alarmStatusMap = {"active": active, "silenced": true};
    await pollAlarms();
    await shot("wp3_alarm_row_silenced");

    await tester.pumpWidget(wrap(Scaffold(
        appBar: AppBar(title: const Text("Settings")),
        body: const SingleChildScrollView(child: AlarmSettings()))));
    await shot("wp3_settings");
    await tester.scrollUntilVisible(find.text("Repeat while it lasts"), 200);
    await shot("wp3_settings_end");
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
  }
  alarmStatus.value = AlarmStatus.none;
  tester.platformDispatcher.clearTextScaleFactorTestValue();
  tester.view.reset();
}
