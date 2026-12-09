// WP20 screenshots, through the real App in English and Japanese on a phone and a tablet with
// text 1.3: Settings > Settings file with "Load from a link", the link dialog refusing an http
// link, and the confirmation naming what a fetched file would change (a fake fetch).
import 'dart:convert';
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/settings_link.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/fake_platform.dart';
import 'wp10_shots.dart' show loadCjkFont;

Future<void> wp20Shots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final rootKey = GlobalKey();
  final file = jsonEncode({
    "app": settingsFileApp,
    "kind": settingsFileKind,
    "version": 1,
    "settings": {"speed_unit": "kmh", "reconnect": true, "reconnect_interval_secs": 30, "ntrip_pass": "x"},
  });
  for (final lang in const [langEn, langJa]) {
    for (final (w, h) in const [(360.0, 640.0), (1280.0, 720.0)]) {
      tester.platformDispatcher.textScaleFactorTestValue = 1.3;
      final fp = FakePlatform()..install();
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      await initPrefs({"source": "bt", prefAppLang: lang, "speed_unit": "auto", "reconnect_interval_secs": 15});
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
          File("$outDir/wp20_${name}_$tag.png").writeAsBytesSync(bd!.buffer.asUint8List());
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

      // 1. Settings > Settings file with the three buttons
      nav.push(MaterialPageRoute<void>(builder: (_) => Scaffold(appBar: AppBar(title: Text(tr("Settings"))), body: const SettingsScreen()))).ignore();
      await wait();
      final list = find.descendant(of: find.byType(SettingsScreen), matching: find.byType(Scrollable)).first;
      final linkButton = find.byKey(const ValueKey("settings_link"));
      for (var i = 0; i < 80 && linkButton.evaluate().isEmpty; i++) {
        await tester.drag(list, const Offset(0, -200), warnIfMissed: false);
        await tester.pump();
      }
      await tester.ensureVisible(linkButton);
      await tester.drag(list, const Offset(0, -150));
      await wait();
      await shot("settings_file");

      // 2. the link dialog refusing an http link
      await tester.ensureVisible(linkButton);
      await tester.tap(linkButton);
      await wait();
      await tester.enterText(find.byKey(const ValueKey("settings_link_field")), "http://example.com/settings.json");
      await tester.tap(find.byKey(const ValueKey("settings_link_go")));
      await wait();
      expect(find.text(tr("Only https links are loaded.")), findsOneWidget);
      await shot("link_refused");
      nav.pop();
      await wait();

      // 3. the confirmation naming the changes of a fetched file
      loadSettingsFromLink(tester.element(find.byType(SettingsScreen)), fetch: (u, c) async => SettingsFetch.ok(file)).ignore();
      await wait();
      await tester.enterText(find.byKey(const ValueKey("settings_link_field")), "https://example.com/settings.json");
      await tester.tap(find.byKey(const ValueKey("settings_link_go")));
      await wait();
      await wait();
      expect(find.byKey(const ValueKey("import_go")), findsOneWidget);
      await shot("link_confirm");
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
  langPref.value = langAuto;
  applyLang(const ["en"]);
  tester.platformDispatcher.clearTextScaleFactorTestValue();
  tester.view.reset();
}
