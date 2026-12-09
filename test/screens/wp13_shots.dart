// WP13 screenshots, through the real App in English and Japanese on a phone and a tablet with
// text 1.3: Settings > Experimental features off (every feature greyed out) and on (the master
// and one feature ticked), and the receiver picker while the features are off.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/experimental.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/receiver_picker.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/fake_platform.dart';
import '../support/shot_helpers.dart';
import 'wp10_shots.dart' show loadCjkFont;

const _glo = "00:11:22:33:44:55";

Future<void> wp13Shots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final tmp = Directory.systemTemp.createTempSync("btgnss_wp13");
  addTearDown(() => tmp.deleteSync(recursive: true));
  app.log_dir = tmp.path;
  final rootKey = GlobalKey();
  for (final lang in const [langEn, langJa]) {
    for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
      tester.platformDispatcher.textScaleFactorTestValue = double.parse(shotText);
      final fp = FakePlatform()..install();
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      await initPrefs({"source": "bt", "target_bdaddr": _glo, prefAppLang: lang});
      for (final k in expPrefKeys) {
        await app.prefService.remove(k);
      }
      await app.prefService.setDefaultValues(app.appDefaults);
      fp.bdMap = {_glo: "Garmin GLO 2", "C0:FF:EE:00:00:01": "LE GNSS"};
      fp.bdType = {"C0:FF:EE:00:00:01": 2};
      await setAppLang(lang);
      tester.view.physicalSize = Size(w * 2, h * 2);
      tester.view.devicePixelRatio = 2;
      final tag = "${lang}_${w.round()}x${h.round()}_text$shotText";

      Future<void> shot(String name) async {
        await tester.pump();
        final el = find.byKey(rootKey).evaluate().single;
        await tester.runAsync(() async {
          final img = await captureImage(el);
          final bd = await img.toByteData(format: ui.ImageByteFormat.png);
          File("$outDir/wp13_${name}_$tag.png").writeAsBytesSync(bd!.buffer.asUint8List());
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

      // 1. Settings > Experimental features, off
      nav.push(MaterialPageRoute<void>(builder: (_) => Scaffold(appBar: AppBar(title: Text(tr("Settings"))), body: const SettingsScreen()))).ignore();
      await wait();
      final list = find.descendant(of: find.byType(SettingsScreen), matching: find.byType(Scrollable)).first;
      final master = find.byKey(const ValueKey("exp_on"));
      await scrollTo(tester, master, scrollable: list);
      await tester.ensureVisible(master);
      await tester.drag(list, Offset(0, w < 400 ? 330 : 120)); // the section's title and note above the switch
      await wait();
      expect(tester.widget<CheckboxListTile>(find.byKey(const ValueKey("exp_usb"))).enabled, isFalse);
      await shot("settings_off");

      // 2. on: the master and USB ticked
      await tester.ensureVisible(master);
      await wait();
      await tester.tap(master);
      await wait();
      await tester.ensureVisible(find.byKey(const ValueKey("exp_usb")));
      await wait();
      await tester.tap(find.byKey(const ValueKey("exp_usb")));
      await wait();
      await tester.ensureVisible(master);
      await tester.drag(list, Offset(0, w < 400 ? 330 : 120));
      await wait();
      expect(expAllowed("usb", app.prefService), isTrue);
      await shot("settings_on");
      await turnOffAllExperimental(app.prefService);
      await wait();
      nav.pop();
      await wait();

      // 3. the receiver picker while the features are off
      showModalBottomSheet<String>(
        context: tester.element(find.byType(Scaffold).first),
        isScrollControlled: true,
        showDragHandle: true,
        builder: (context) => const ReceiverPicker(),
      ).ignore();
      await wait();
      await tester.pump(const Duration(milliseconds: 400));
      expect(find.byKey(const ValueKey("exp_sources_off")), findsOneWidget);
      await shot("picker_off");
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
