// Review round R10-A screenshots: the Settings parts touched in R10, through the real App in
// English and Japanese at three sizes with text 1.5: the NMEA output's sentence switches (GLL
// has its Japanese label) and a test offset typed digit by digit (the field keeps the focus).
// Overflow anywhere fails the test.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/settings_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/fake_platform.dart';
import '../support/shot_helpers.dart';
import 'wp10_shots.dart' show loadCjkFont;

const _glo = "00:11:22:33:44:55";

Future<void> r10aShots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final rootKey = GlobalKey();
  for (final lang in const [langEn, langJa]) {
    for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
      tester.platformDispatcher.textScaleFactorTestValue = 1.5;
      final fp = FakePlatform()..install();
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      await initPrefs({
        "source": "bt", "target_bdaddr": _glo, prefAppLang: lang, "mock_send": true, "demo_mock": false,
        "nmea_out_server": true, "nmea_out_client": false,
        "mock_lat_offset_meters": "0.0", "mock_lon_offset_meters": "0.0", "mock_alt_offset_meters": "0.0",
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
          File("$outDir/r10a_${name}_$tag.png").writeAsBytesSync(bd!.buffer.asUint8List());
          img.dispose();
        });
      }

      Future<void> wait() async {
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 400));
      }

      await tester.pumpWidget(RepaintBoundary(key: rootKey, child: const app.App()));
      await checkConnectState();
      await wait();
      // as the menu's Settings item (home.dart); the side menu at 1280 builds its items lazily
      final nav = tester.state<NavigatorState>(find.byType(Navigator).first);
      final page = nav.push(MaterialPageRoute<void>(builder: (_) => Scaffold(appBar: AppBar(title: Text(tr("Settings"))), body: const SettingsScreen())));
      page.ignore();
      await wait();
      final list = find.descendant(of: find.byType(SettingsScreen), matching: find.byType(Scrollable)).first;

      await scrollTo(tester, find.text(tr("Sentences to send")), scrollable: list);
      await tester.ensureVisible(find.text(tr("Sentences to send")));
      await wait();
      await tester.tap(find.text(tr("Sentences to send")));
      await wait();
      await tester.ensureVisible(find.text(tr("GLL - position")));
      await wait();
      expect(find.text(tr("GLL - position")), findsOneWidget);
      await shot("output_sentences");

      await scrollTo(tester, find.text(tr("Advanced settings")), scrollable: list);
      await tester.ensureVisible(find.text(tr("Advanced settings")));
      await wait();
      await tester.tap(find.text(tr("Advanced settings")));
      await wait();
      final label = tr("Latitude offset (meters)");
      await tester.ensureVisible(find.text(label));
      await wait();
      Finder field() => find.ancestor(of: find.text(label), matching: find.byType(TextField));
      await tester.tap(field());
      await wait();
      for (final typed in const ["1", "12", "12.", "12.5"]) {
        await tester.enterText(field(), typed);
        await wait();
        expect(tester.testTextInput.hasAnyClients, true, reason: "the keyboard stays open after '$typed'");
      }
      expect(app.prefService.get<Object>("mock_lat_offset_meters"), "12.5");
      await shot("offset_typed");

      nav.pop();
      await wait();
      await tester.pumpWidget(const SizedBox());
      await app.prefService.set("mock_lat_offset_meters", "0.0");
      await app.prefService.set("nmea_out_server", false);
      connectState.value = ConnectState.Loading;
      fp.uninstall();
    }
  }
  langPref.value = langAuto; // no channel left to tell: the fake platform is gone
  applyLang(const ["en"]);
  tester.platformDispatcher.clearTextScaleFactorTestValue();
  tester.view.reset();
}
