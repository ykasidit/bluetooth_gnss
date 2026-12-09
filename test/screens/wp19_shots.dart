// WP19 screenshots, through the real App in English and Japanese on a phone and a tablet with
// text 1.3: the base map choice (with the own tile address editor open), the NTRIP stream chooser
// on its map with a stream picked, and Settings > Settings file with the export question.
// The Quick Settings tile and the home-screen widget are Android views: no Flutter screenshot.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_base.dart';
import 'package:bluetooth_gnss/map_base_logic.dart';
import 'package:bluetooth_gnss/ntrip_logic.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/fake_platform.dart';
import 'wp10_shots.dart' show loadCjkFont;

const _glo = "00:11:22:33:44:55";

StreamRow _row(String m, double lat, double lon, String country) =>
    StreamRow(m, m.toLowerCase(), "RTCM 3.2", "", "GPS+GLO", "net", country, lat, lon, null);

Future<void> wp19Shots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final tmp = Directory.systemTemp.createTempSync("btgnss_wp19");
  addTearDown(() => tmp.deleteSync(recursive: true));
  app.log_dir = tmp.path;
  final rootKey = GlobalKey();
  final rows = [
    _row("BASE1", 13.75, 100.50, "THA"),
    _row("BASE2", 13.95, 100.62, "THA"),
    _row("BASE3", 13.60, 100.35, "THA"),
    _row("NOPOS", 0, 0, "THA"),
  ];
  for (final lang in const [langEn, langJa]) {
    for (final (w, h) in const [(360.0, 640.0), (1280.0, 720.0)]) {
      tester.platformDispatcher.textScaleFactorTestValue = 1.3;
      final fp = FakePlatform()..install();
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      await initPrefs({"source": "bt", "target_bdaddr": _glo, prefAppLang: lang});
      for (final k in const [prefMapBase, prefMapCustomUrl, prefMapCustomCredit, prefMapFileUri, prefMapFileName]) {
        await app.prefService.remove(k);
      }
      mapBaseReset();
      fp.bdMap = {_glo: "Garmin GLO 2"};
      await setAppLang(lang);
      tester.view.physicalSize = Size(w * 2, h * 2);
      tester.view.devicePixelRatio = 2;
      final tag = "${lang}_${w.round()}x${h.round()}_text1.3";

      Future<void> shot(String name) async {
        await tester.pump();
        final el = find.byKey(rootKey).evaluate().single;
        await tester.runAsync(() async {
          final img = await captureImage(el);
          final bd = await img.toByteData(format: ui.ImageByteFormat.png);
          File("$outDir/wp19_${name}_$tag.png").writeAsBytesSync(bd!.buffer.asUint8List());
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
      final nav = tester.state<NavigatorState>(find.byType(Navigator).first);

      // 1. the base map choice, as in the map's layers sheet, with the USGS imagery chosen
      await setMapBase(app.prefService, baseUsgs);
      nav.push(MaterialPageRoute<void>(
          builder: (_) => Scaffold(
              appBar: AppBar(title: Text(tr("Map"))), body: const SingleChildScrollView(child: BaseMapSection())))).ignore();
      await wait();
      expect(find.byKey(const ValueKey("map_base_$baseUsgs")), findsOneWidget);
      await shot("base_map");

      // 2. the own tile address editor
      await setMapBase(app.prefService, baseCustom);
      await wait();
      await tester.ensureVisible(find.byKey(const ValueKey("map_custom_edit")));
      await tester.tap(find.byKey(const ValueKey("map_custom_edit")));
      await wait();
      expect(find.byKey(const ValueKey("map_custom_url")), findsOneWidget);
      await shot("custom_address");
      nav.pop();
      await wait();
      nav.pop();
      await wait();

      // 3. the stream chooser on its map, a stream picked
      showStreamChooser(tester.element(find.byType(Scaffold).first), rows, ref: (13.7, 100.5)).ignore();
      await wait();
      await tester.tap(find.byKey(const ValueKey('stream_view_toggle')));
      await wait();
      await tester.tap(find.byKey(const ValueKey("stream_pin_BASE1")));
      await wait();
      expect(find.byKey(const ValueKey("stream_map_picked")), findsOneWidget);
      await shot("stream_map");
      nav.pop();
      await wait();

      // 4. Settings > Settings file, then the export question
      nav.push(MaterialPageRoute<void>(builder: (_) => Scaffold(appBar: AppBar(title: Text(tr("Settings"))), body: const SettingsScreen()))).ignore();
      await wait();
      final list = find.descendant(of: find.byType(SettingsScreen), matching: find.byType(Scrollable)).first;
      final exportButton = find.byKey(const ValueKey("settings_export"));
      // scrollUntilVisible lost the list on the longer page (WP20): drag until it is built
      for (var i = 0; i < 80 && exportButton.evaluate().isEmpty; i++) {
        await tester.drag(list, const Offset(0, -200), warnIfMissed: false);
        await tester.pump();
      }
      await tester.ensureVisible(exportButton);
      await tester.drag(list, const Offset(0, -150)); // both buttons and the managed-settings line on screen
      await wait();
      await shot("settings_file");
      await tester.ensureVisible(exportButton);
      await tester.tap(exportButton);
      await wait();
      expect(find.byKey(const ValueKey("export_private")), findsOneWidget);
      await shot("export_question");
      nav.pop();
      await wait();
      nav.pop();
      await wait();

      await tester.pumpWidget(const SizedBox());
      await tester.pump(const Duration(seconds: 1));
      connectState.value = ConnectState.Loading;
      fp.uninstall();
    }
  }
  langPref.value = langAuto; // no channel left to tell: the fake platform is gone
  applyLang(const ["en"]);
  tester.platformDispatcher.clearTextScaleFactorTestValue();
  tester.view.reset();
}
