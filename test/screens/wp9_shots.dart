// Screenshots of the WP9 u-blox card: Gen 9 (port choice) and legacy, the confirmation with
// the exact bytes, and an accepted result, at 360x640, 640x360 and 1280x720 with text at 1.5.
// Called from screens_test.dart (SCREENS_OUT).
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/rx_data_logic.dart';
import 'package:bluetooth_gnss/ublox_card.dart';
import 'package:bluetooth_gnss/ublox_cfg.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import '../support/fake_platform.dart';
import '../support/shot_helpers.dart';

Future<void> wp9Shots(WidgetTester tester, String outDir) async {
  final fp = FakePlatform()..install();
  addTearDown(fp.uninstall);
  await initPrefs(expAllOn); // the card's writes are experimental (WP13)
  addTearDown(() => expPrefsClear(app.prefService));
  fp.btConnected = true;
  fp.rxOnSend = (d) => fp.rxLine("ubx", "UBX ACK-ACK", ubxHex(ubxFrame(clsAck, idAckAck, [d[2], d[3]])));
  final mono = File("/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf");
  if (mono.existsSync()) {
    final fl = FontLoader("monospace")..addFont(Future.value(ByteData.sublistView(mono.readAsBytesSync())));
    await tester.runAsync(fl.load);
  }
  for (final (gen, info) in const [
    ("gen9", {"rx_model": "ZED-F9P", "rx_fw": "HPG 1.32", "rx_hw": "00190000", "rx_protver": "27.31", "rx_rate_hz": 1.0}),
    ("legacy", {"rx_model": "NEO-M8N-0", "rx_fw": "SPG 3.01", "rx_hw": "00080000", "rx_protver": "18.00", "rx_rate_hz": 1.0}),
  ]) {
    for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
      paramMap.clear();
      for (final e in info.entries) {
        paramMapSubscribe(e.key);
        paramMap[e.key]!.value = e.value;
      }
      tester.view.physicalSize = Size(w * 2, h * 2);
      tester.view.devicePixelRatio = 2;
      tester.platformDispatcher.textScaleFactorTestValue = 1.5;
      final key = GlobalKey();
      Future<void> shot(String name) async {
        await tester.pump();
        await tester.runAsync(() async {
          final img = await captureImage(find.byKey(key).evaluate().single);
          final bd = await img.toByteData(format: ui.ImageByteFormat.png);
          File("$outDir/wp9_${gen}_${name}_${w.round()}x${h.round()}.png").writeAsBytesSync(bd!.buffer.asUint8List());
          img.dispose();
        });
      }

      await tester.pumpWidget(RepaintBoundary(
          key: key,
          child: PrefService(
              service: app.prefService,
              child: MaterialApp(
                  theme: themeFor("navy"),
                  home: const Scaffold(body: SingleChildScrollView(child: UbloxCard()))))));
      await tester.pump();
      await shot("card");
      final b = find.text("5 Hz");
      await tester.ensureVisible(b);
      await tester.tap(b);
      await tester.pumpAndSettle();
      await shot("confirm");
      await tester.tap(find.widgetWithText(FilledButton, "Send"));
      for (var i = 0; i < 10; i++) {
        await tester.pump(const Duration(milliseconds: 150));
      }
      await tester.ensureVisible(find.textContaining("accepted by the receiver"));
      await tester.pump();
      await shot("result");
      await tester.pumpWidget(const SizedBox());
      await tester.pump(const Duration(seconds: 1));
    }
  }
  tester.platformDispatcher.clearTextScaleFactorTestValue();
  tester.view.reset();
}
