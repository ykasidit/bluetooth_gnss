// Screenshots of WP15 in the real app over the fake Java side: the fix badge in the AppBar,
// per-band signal bars, the sky plot turned by a fake compass, the trip figures and a decoded
// UBX line on the Receiver data page, at 360x640, 640x360 and 1280x720 with text at 1.5, in
// English and Japanese. Called from screens_test.dart (SCREENS_OUT).
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/compass.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/gnss_view.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/rx_data_logic.dart';
import 'package:bluetooth_gnss/session_plot.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/fake_platform.dart';
import 'wp10_shots.dart' show loadCjkFont;

const _navPvt = "B5 62 01 07 5C 00 28 E2 2A 0C E6 07 02 08 08 29 3B 37 15 00 00 00 D0 7F 05 00 05 03 EA 1F 4E 10 "
    "BA 14 95 DB 1C 13 C6 19 01 00 72 D5 00 00 AD 02 00 00 E4 01 00 00 00 00 00 00 00 00 00 00 00 00 "
    "00 00 00 00 00 00 3E B7 BA 01 0A 00 00 00 CD C1 1E 00 0F 27 00 00 22 9E 45 33 00 00 00 00 00 00 "
    "00 00 12 71";

Future<void> wp15Shots(WidgetTester tester, String outDir) async {
  const glo = "00:11:22:33:44:55";
  await loadCjkFont(tester);
  final m = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  MockStreamHandlerEventSink? sink;
  m.setMockStreamHandler(
      compassEvents,
      MockStreamHandler.inline(onListen: (args, s) {
        sink = s;
      }, onCancel: (args) {
        sink = null;
      }));
  for (final lang in const [langEn, langJa]) {
    for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
      paramMap.clear();
      mockStatusReset();
      sessionPlotReset();
      compassResetForTest();
      connectState.value = ConnectState.Loading;
      final tmp = Directory.systemTemp.createTempSync("btgnss_wp15");
      final fp = FakePlatform()..install();
      fp.traceFile = File("${tmp.path}/app_trace.txt")..writeAsStringSync("");
      app.log_dir = tmp.path;
      fp.bdMap = {glo: "Garmin GLO 2"};
      await initPrefs(
          {"target_bdaddr": glo, prefAppLang: lang, "speed_unit": "kmh", "len_unit": "ft_in", "sky_compass": true});
      await app.prefService.setDefaultValues(app.appDefaults);
      compassPrefsLoad(app.prefService);
      await setAppLang(lang);
      tester.view.physicalSize = Size(w * 2, h * 2);
      tester.view.devicePixelRatio = 2;
      tester.platformDispatcher.textScaleFactorTestValue = 1.5;
      final key = GlobalKey();
      final size = "${w.round()}x${h.round()}";
      Future<void> shot(String name) async {
        await tester.pump();
        await tester.runAsync(() async {
          final img = await captureImage(find.byKey(key).evaluate().single);
          final bd = await img.toByteData(format: ui.ImageByteFormat.png);
          File("$outDir/wp15_${name}_${lang}_$size.png").writeAsBytesSync(bd!.buffer.asUint8List());
          img.dispose();
        });
      }

      Future<void> settle() async {
        for (var i = 0; i < 4; i++) {
          await tester.pump(const Duration(milliseconds: 250));
        }
      }

      fp.btConnected = true;
      await tester.pumpWidget(RepaintBoundary(key: key, child: const app.App()));
      await checkConnectState();
      await settle();
      final js = JavaSide();
      final t0 = DateTime.now().millisecondsSinceEpoch;
      var n = 0;
      Future<void> feed() async {
        final now = DateTime.now().millisecondsSinceEpoch;
        fp.send(js.event(100.0 + n, t0 + n * 1000, now)..addAll({"ANY_fix_quality": 4, "fix_quality": 4}));
        n++;
        await tester.pump(const Duration(milliseconds: 250));
      }

      for (var i = 0; i < 30; i++) {
        await feed();
      }
      satsInView.value = parseSats([
        for (final (sys, prn, el, az, a, b, sa, sb) in const [
          ("GP", 5, 60, 40, 44, 41, 1, 7),
          ("GP", 13, 30, 300, 39, 35, 1, 7),
          ("GA", 12, 45, 200, 38, 36, 7, 2),
          ("GB", 24, 20, 120, 42, 40, 1, 11),
          ("GL", 7, 15, 80, 33, 30, 1, 3),
        ])
          {
            "sys": sys,
            "prn": prn,
            "el": el,
            "az": az,
            "cn0": a,
            "used": true,
            "sigs": [
              [sa, a],
              [sb, b]
            ]
          },
      ])!;
      satsStale.value = false;
      await checkConnectState();
      await settle();
      await shot("top");
      await openMenuItem(tester, tr("Signal levels"));
      await settle();
      await shot("bands");
      await openMenuItem(tester, tr("Sky view"));
      await settle();
      sink?.success({"az_mag": 60.0, "acc": 3});
      await settle();
      await shot("sky_compass");
      await openMenuItem(tester, tr("Trip"));
      await feed();
      await settle();
      await shot("trip");
      // the drawer in Japanese at text 1.5 does not reach this item in a test; the dialog
      // shows field names and numbers, the same in both languages
      if (lang == langEn) {
        await openMenuItem(tester, tr("Receiver data"));
        await settle();
        fp.rxLine("ubx", "UBX NAV-PVT", _navPvt);
        for (var i = 0; i < 3; i++) {
          await tester.pump(const Duration(milliseconds: rxPollMs));
        }
        final line = find.textContaining("(+36 bytes)");
        if (line.evaluate().isNotEmpty) {
          await tester.ensureVisible(line.first);
          await tester.pump();
          await tester.tap(line.first);
          // the dialog route starts in the first frame; its fade runs in the next
          await tester.pump();
          await tester.pump(const Duration(milliseconds: 400));
          await shot("rx_decode");
        }
      }
      fp.btConnected = false;
      isBtConnected.value = false;
      await tester.pumpWidget(const SizedBox());
      await settle();
      await settleIo(tester, 4);
      connectState.value = ConnectState.Loading;
      mockStatusReset();
      fp.uninstall();
      tmp.deleteSync(recursive: true);
    }
  }
  m.setMockStreamHandler(compassEvents, null);
  // the sky compass is a global notifier and a pref: later shots must not hold a sensor no fake answers
  skyCompass.value = false;
  mapCompass.value = false;
  await app.prefService.remove(prefSkyCompass);
  await app.prefService.remove(prefMapCompass);
  langPref.value = langAuto; // no channel left to tell: the fake platform is gone
  applyLang(const ["en"]);
  tester.platformDispatcher.clearTextScaleFactorTestValue();
  tester.view.reset();
}
