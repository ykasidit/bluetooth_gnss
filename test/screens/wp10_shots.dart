// Language (WP10) screenshots: the real App in Japanese at a small phone, on its side and a
// tablet, text at 1.5: setup checklist, mock guide, connected screen, menu, Settings, Log.
// Overflow anywhere fails the test (Flutter reports it as an exception).
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/settings_screen.dart';
import 'package:bluetooth_gnss/text_fit.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/fake_platform.dart';
import '../support/shot_helpers.dart';

const _glo = "00:11:22:33:44:55";

/// A CJK font under the name the app falls back to (lib/l10n.dart cjkFallback); the test
/// machine has IPAGothic, a phone has Noto Sans CJK JP.
Future<void> loadCjkFont(WidgetTester tester) async {
  const path = "/usr/share/fonts/opentype/ipafont-gothic/ipag.ttf";
  if (!File(path).existsSync()) return;
  final fl = FontLoader(cjkFallback.first)..addFont(Future.value(ByteData.sublistView(File(path).readAsBytesSync())));
  await tester.runAsync(fl.load);
}

Future<void> wp10Shots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  tester.platformDispatcher.textScaleFactorTestValue = 1.5;
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final rootKey = GlobalKey();
  for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
    final tmp = Directory.systemTemp.createTempSync("btgnss_wp10");
    final fp = FakePlatform()..install();
    fp.traceFile = File("${tmp.path}/app_trace.txt")..writeAsStringSync("2026-12-08 10:00:00.000 trace: start\n");
    app.log_dir = tmp.path;
    await initPrefs({"target_bdaddr": _glo, prefAppLang: langJa});
    await app.prefService.setDefaultValues(app.appDefaults);
    await app.migrateNtripSwitch(app.prefService);
    fp.bdMap = {_glo: "Garmin GLO 2"};
    fp.permissionsMissing = ["android.permission.BLUETOOTH_CONNECT"];
    fp.mockApp = false;
    fp.devOptions = false;
    fp.deviceInfo = {"manufacturer": "Google", "brand": "google", "model": "Pixel 8", "release": "16", "sdk": 36, "props": <String, String>{}};
    await setAppLang(langJa);
    tester.view.physicalSize = Size(w * 2, h * 2);
    tester.view.devicePixelRatio = 2;
    final size = "${w.round()}x${h.round()}";

    Future<void> shot(String name) async {
      await tester.pump();
      final el = find.byKey(rootKey).evaluate().single;
      await tester.runAsync(() async {
        final img = await captureImage(el);
        final bd = await img.toByteData(format: ui.ImageByteFormat.png);
        File("$outDir/wp10_${name}_${size}_text1.5.png").writeAsBytesSync(bd!.buffer.asUint8List());
        img.dispose();
      });
    }

    Future<void> wait(double secs) async {
      for (var i = 0; i < (secs * 4).round(); i++) {
        await tester.pump(const Duration(milliseconds: 250));
      }
      await settleIo(tester, 2);
    }

    Future<void> tap(Finder f) async {
      await tester.ensureVisible(f.first);
      await tester.pump();
      await tester.tap(f.first);
      await wait(1);
    }

    Future<void> menu(String en) async {
      final nav = tester.state<NavigatorState>(find.byType(Navigator).first);
      if (nav.canPop()) {
        nav.pop();
        await wait(0.5);
      }
      final label = tr(en);
      if (find.byType(Drawer).evaluate().isEmpty || find.text(label).hitTestable().evaluate().isEmpty) {
        tester.state<ScaffoldState>(find.byType(Scaffold).first).openDrawer();
        await wait(0.5);
      }
      final list = find.descendant(of: find.byType(Drawer), matching: find.byType(Scrollable));
      if (find.text(label).evaluate().isEmpty && list.evaluate().isNotEmpty) {
        await tester.scrollUntilVisible(find.text(label), 100, scrollable: list.first);
      }
      await tap(find.text(label));
    }

    await tester.pumpWidget(RepaintBoundary(key: rootKey, child: const app.App()));
    await wait(3);
    await shot("setup_checklist");
    fp.permissionsMissing = [];
    await wait(3);
    await shot("setup_mock_app");

    await tap(find.text(tr("Show me how")));
    await wait(1);
    await shot("mock_guide");
    await tester.drag(find.byType(Scrollable).last, const Offset(0, -2000));
    await wait(1);
    await shot("mock_guide_bottom");
    tester.state<NavigatorState>(find.byType(Navigator).first).pop();
    await wait(1);

    fp.mockApp = true;
    fp.devOptions = true;
    await wait(3);
    await shot("ready");
    await tap(find.text(tr("Connect to {name}", {"name": "Garmin GLO 2"})));
    fp.connecting = false;
    fp.btConnected = true;
    await wait(3);
    final js = JavaSide()..sendSats = true;
    final t0 = DateTime.now().millisecondsSinceEpoch;
    for (var i = 0; i < 4; i++) {
      fp.send(js.event(100.0 + i, t0 + i * 1000, DateTime.now().millisecondsSinceEpoch));
      await tester.pump(const Duration(milliseconds: 250));
    }
    await shot("connected");
    await tester.drag(find.byType(Scrollable).first, const Offset(0, -1200));
    await wait(0.5);
    await shot("connected_lower");

    if (find.byType(Drawer).evaluate().isEmpty) {
      tester.state<ScaffoldState>(find.byType(Scaffold).first).openDrawer();
      await wait(0.5);
    }
    await shot("menu");
    await menu("Settings");
    await shot("settings");
    final settingsList = find.descendant(of: find.byType(SettingsScreen), matching: find.byType(Scrollable)).first;
    await scrollTo(tester, find.byWidgetPredicate((w) => w is PhraseText && w.parts.join() == tr("Keep the screen on while connected")), scrollable: settingsList);
    await wait(0.5);
    await shot("settings_language");
    await menu("Log");
    await wait(1);
    await shot("log");

    tester.state<NavigatorState>(find.byType(Navigator).first).pop();
    await wait(0.5);
    await tester.pumpWidget(const SizedBox());
    await settleIo(tester, 4);
    connectState.value = ConnectState.Loading;
    mockStatusReset();
    fp.uninstall();
    tmp.deleteSync(recursive: true);
  }
  langPref.value = langAuto; // no channel left to tell: the fake platform is gone
  applyLang(const ["en"]);
  tester.view.reset();
}
