// Review round R8-A screenshots: the idle screen's states changed in R8, through the real App in
// English and Japanese at three sizes with text 1.5: "Send positions to Android" off (no "only
// while connected" promise), a DEMO shown here only, and a refused Connect (USB receiver not
// plugged in) one check after the tap. Overflow anywhere fails the test.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/recording_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/fake_platform.dart';
import '../support/shot_helpers.dart';
import 'wp10_shots.dart' show loadCjkFont;

const _glo = "00:11:22:33:44:55";

Future<void> r8aShots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final rootKey = GlobalKey();
  for (final lang in const [langEn, langJa]) {
    for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
      tester.platformDispatcher.textScaleFactorTestValue = 1.5;
      final fp = FakePlatform()..install();
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      sessionSeen = false;
      sessionReceiverName.value = "";
      demoSession.value = "";
      sessionRecording.value = RecState.off;
      await initPrefs({
        ...expAllOn, // the refused USB Connect below is about the device, not the WP13 gate
        "source": "bt", "target_bdaddr": _glo, prefAppLang: lang, "mock_send": false, "demo_mock": false,
        "mock_lat_offset_meters": "0.0", "mock_lon_offset_meters": "0.0", "mock_alt_offset_meters": "0.0",
        "mock_antenna_height_m": "", "mock_hold_kmh": 0, "log_bt_rx": false,
        "usb_device_name": "/dev/bus/usb/001/004", "usb_vendor_id": "5446", "usb_product_id": "425", "usb_product_name": "u-blox GNSS receiver",
      });
      await app.prefService.setDefaultValues(app.appDefaults);
      fp.bdMap = {_glo: "Garmin GLO 2"};
      await setAppLang(lang);
      tester.view.physicalSize = Size(w * 2, h * 2);
      tester.view.devicePixelRatio = 2;
      final tag = "${lang}_${w.round()}x${h.round()}_text1.5";

      Future<void> shot(String name) async {
        await tester.pump();
        final el = find.byKey(rootKey).evaluate().single;
        await tester.runAsync(() async {
          final img = await captureImage(el);
          final bd = await img.toByteData(format: ui.ImageByteFormat.png);
          File("$outDir/r8a_${name}_$tag.png").writeAsBytesSync(bd!.buffer.asUint8List());
          img.dispose();
        });
      }

      Future<void> check() async {
        await checkConnectState();
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 300));
      }

      await tester.pumpWidget(RepaintBoundary(key: rootKey, child: const app.App()));
      await check();
      await check();
      expect(connectState.value, ConnectState.ReadyToConnect, reason: connectStatus.value);
      await shot("idle_send_off");

      await app.prefService.set("mock_send", true);
      await app.prefService.set("source", "demo");
      await check();
      await shot("idle_demo_local");

      // USB receiver not plugged in: the reason, one check after the tap
      await app.prefService.set("source", "usb");
      fp.usbDevices = [];
      await check();
      expect(connectState.value, ConnectState.ReadyToConnect, reason: connectStatus.value);
      try {
        await onConnectTap(() async => null);
      } catch (e) {
        connectRefused("$e"); // as the Connect button's handler
      }
      await check();
      expect(connectStatus.value, contains("not plugged in"));
      await shot("idle_refused_usb");

      await tester.pumpWidget(const SizedBox());
      for (var i = 0; i < refusalHoldChecks; i++) {
        await checkConnectState();
      }
      await app.prefService.set("source", "bt");
      connectState.value = ConnectState.Loading;
      sessionSeen = false;
      demoSession.value = "";
      fp.uninstall();
    }
  }
  await expPrefsClear(app.prefService);
  langPref.value = langAuto; // no channel left to tell: the fake platform is gone
  applyLang(const ["en"]);
  tester.platformDispatcher.clearTextScaleFactorTestValue();
  tester.view.reset();
}
