// Mock location options (WP7) screenshots: Settings > Sent to Android, the antenna and hold
// confirmations, the banner, the off / held status block and the battery checklist row,
// at three sizes and text 1.5.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_options.dart';
import 'package:bluetooth_gnss/mock_options_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import '../support/fake_platform.dart';

Future<void> wp7Shots(WidgetTester tester, String outDir) async {
  final fp = FakePlatform()..install();
  addTearDown(fp.uninstall);
  await initPrefs({"source": "bt", "target_bdaddr": "AA:BB:CC:DD:EE:01"});
  await app.prefService.setDefaultValues(app.appDefaults);
  fp.bdMap = {"AA:BB:CC:DD:EE:01": "GNSS 200"};
  final sub = initEventChannels();
  addTearDown(sub.cancel);

  for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
    tester.view.physicalSize = Size(w * 2, h * 2);
    tester.view.devicePixelRatio = 2;
    final key = GlobalKey();
    Future<void> shot(String name) async {
      await tester.pump();
      await tester.runAsync(() async {
        final img = await captureImage(find.byKey(key).evaluate().single);
        final bd = await img.toByteData(format: ui.ImageByteFormat.png);
        File("$outDir/${name}_${w.round()}x${h.round()}_text1.5.png").writeAsBytesSync(bd!.buffer.asUint8List());
        img.dispose();
      });
    }

    Future<void> io([int n = 6]) => settleIo(tester, n);
    Widget wrap(Widget home) => PrefService(
        service: app.prefService,
        child: RepaintBoundary(
            key: key,
            child: MaterialApp(
                theme: themeFor("navy"),
                builder: (c, child) =>
                    MediaQuery(data: MediaQuery.of(c).copyWith(textScaler: const TextScaler.linear(1.5)), child: child!),
                home: home)));

    await app.prefService.set(prefMockAntennaH, "0.0");
    await app.prefService.set(prefMockHoldKmh, 0);
    await app.prefService.set(prefMockSend, true);
    setLiveArgsTs.value = DateTime.timestamp();
    await tester.pumpWidget(wrap(Scaffold(
        appBar: AppBar(title: const Text("Settings")),
        body: const SingleChildScrollView(child: Column(children: [MockOptionsBanner(), MockOptionsSettings()])))));
    await io();
    await shot("wp7_settings");

    await tester.ensureVisible(find.byKey(const ValueKey("mock_antenna_tile")));
    await io(2);
    await tester.tap(find.byKey(const ValueKey("mock_antenna_tile")));
    await io();
    await tester.enterText(find.byKey(const ValueKey("antenna_height_field")), "1.8");
    await io();
    await tester.pump(const Duration(milliseconds: 400));
    await shot("wp7_antenna_dialog");
    await tester.tap(find.text("Apply"));
    await io();
    await tester.pump(const Duration(milliseconds: 400));
    await shot("wp7_antenna_confirm");
    await tester.tap(find.text("Subtract"));
    await io();
    await tester.pump(const Duration(milliseconds: 400));

    await tester.ensureVisible(find.byKey(const ValueKey("mock_hold_tile")));
    await tester.tap(find.byKey(const ValueKey("mock_hold_tile")));
    await io();
    await tester.pump(const Duration(milliseconds: 400));
    await tester.tap(find.text("Below 2 km/h"));
    await io();
    await tester.pump(const Duration(milliseconds: 400));
    await shot("wp7_hold_confirm");
    await tester.tap(find.text("Hold"));
    await io();
    await tester.pump(const Duration(milliseconds: 400));
    await tester.drag(find.byType(SingleChildScrollView), const Offset(0, 3000));
    await io(2);
    await shot("wp7_settings_banner");

    final now = DateTime.now().millisecondsSinceEpoch;
    await tester.pumpWidget(wrap(const Scaffold(body: SingleChildScrollView(child: Column(children: [MockOptionsBanner(), SendStatusBlock()])))));
    fp.send({"lat": 51.4779, "lon": -0.0015, "mock_location_set_ts": now, "mock_location_system_ts": now, "mock_held": true, "mock_hold_kmh": 2});
    await io();
    await shot("wp7_status_held");
    fp.send({"lat": 51.4779, "lon": -0.0015, "mock_location_set_ts": 0, "mock_send_off": true, "mock_held": false});
    await io();
    await shot("wp7_status_off");

    await app.prefService.set(prefMockAntennaH, "0.0");
    await app.prefService.set(prefMockHoldKmh, 0);
    setLiveArgsTs.value = DateTime.timestamp();
    fp.batteryIgnored = false;
    connectState.value = ConnectState.Loading;
    await tester.pumpWidget(wrap(const Scaffold(body: ConnectScreen())));
    await checkConnectState();
    await io();
    final bat = find.text("Open battery settings");
    if (bat.evaluate().isNotEmpty) {
      await tester.ensureVisible(bat);
      await io(2);
    }
    await shot("wp7_checklist_battery");
    fp.batteryIgnored = true;
    await tester.pumpWidget(const SizedBox());
    await io(4);
  }
  mockStatusReset();
  tester.view.reset();
}
