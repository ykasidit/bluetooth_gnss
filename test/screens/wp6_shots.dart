// Output to other apps (WP6) screenshots: Settings > Output to other apps with both switches on,
// the Output status page with clients and the extras, at three sizes and text 1.5.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/output_settings.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import '../support/fake_platform.dart';

Future<void> wp6Shots(WidgetTester tester, String outDir) async {
  final fp = FakePlatform()..install();
  addTearDown(fp.uninstall);
  await initPrefs({
    "nmea_out_server": true,
    "nmea_out_lan": false,
    "nmea_out_port": "10110",
    "nmea_out_client": true,
    "nmea_out_client_host": "192.168.1.20",
    "nmea_out_client_port": "10110",
  });
  fp.nmeaOutStatus = {
    "server": "listening", "port": 10110, "lan": false, "clients": 2, "client": "retrying", "client_port": 10110,
    "sentences": 48210, "dropped_bytes": 7340, "refused": 0,
    "extras": {
      "satellites": 24, "totalSatInView": "31", "pdop": "1.1", "hdop": "0.6", "vdop": "0.9", "diffAge": "1.2", "diffStatus": "4",
      "diffID": "1", "3drms": "0.021", "vrms": "0.018", "hrms": "0.011", "mslHeight": "12.346", "undulation": "-27.9",
      "receiverModel": "ZED-F9P", "mockProvider": "BluetoothGNSS", "utcTime": "120203.40",
    },
  };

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

    await tester.pumpWidget(wrap(Scaffold(
        appBar: AppBar(title: const Text("Settings")),
        body: const SingleChildScrollView(child: OutputSettings()))));
    await tester.pump();
    await shot("wp6_settings");
    await tester.tap(find.text("Sentences to send"));
    await tester.pumpAndSettle();
    await tester.scrollUntilVisible(find.text("Output status"), 200, scrollable: find.byType(Scrollable).first);
    await shot("wp6_settings_sentences");

    await tester.pumpWidget(wrap(const OutputStatusPage()));
    await tester.pump();
    await tester.pump();
    await shot("wp6_status");
    await tester.scrollUntilVisible(find.text("utcTime"), 200, scrollable: find.byType(Scrollable).first);
    await shot("wp6_status_extras");
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 3));
  }
  tester.platformDispatcher.clearTextScaleFactorTestValue();
  tester.view.reset();
}
