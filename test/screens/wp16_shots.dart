// WP16 screenshots, through the real App in English and Japanese on a phone and a tablet with
// text 1.3: the receiver picker's Serial port source (two ports listed), and Settings >
// Corrections with a USB serial radio chosen. Experimental features on.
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
import 'package:bluetooth_gnss/usb_radio_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/shot_helpers.dart';
import '../support/fake_platform.dart';
import 'wp10_shots.dart' show loadCjkFont;

const _glo = "00:11:22:33:44:55";

Future<void> wp16Shots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final tmp = Directory.systemTemp.createTempSync("btgnss_wp16");
  addTearDown(() => tmp.deleteSync(recursive: true));
  app.log_dir = tmp.path;
  final rootKey = GlobalKey();
  for (final lang in const [langEn, langJa]) {
    for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
      tester.platformDispatcher.textScaleFactorTestValue = double.parse(shotText);
      final fp = FakePlatform()..install();
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      await initPrefs({
        "source": "bt", "target_bdaddr": _glo, prefAppLang: lang, ...expAllOn,
        corrSrcKey: corrSrcRadio, radioNameKey: "/dev/bus/usb/001/005", radioVidKey: "1027", radioPidKey: "24577",
        radioProductKey: "FT232R USB UART", radioBaudKey: "38400",
      });
      await app.prefService.setDefaultValues(app.appDefaults);
      fp.bdMap = {_glo: "Garmin GLO 2"};
      fp.serialPorts = [
        {"path": "/dev/ttyMT1", "open_to_apps": false},
        {"path": "/dev/ttyS1", "open_to_apps": true},
      ];
      await setAppLang(lang);
      await tellServiceExperimental(app.prefService);
      tester.view.physicalSize = Size(w * 2, h * 2);
      tester.view.devicePixelRatio = 2;
      final tag = "${lang}_${w.round()}x${h.round()}_text$shotText";

      Future<void> shot(String name) async {
        await tester.pump();
        final el = find.byKey(rootKey).evaluate().single;
        await tester.runAsync(() async {
          final img = await captureImage(el);
          final bd = await img.toByteData(format: ui.ImageByteFormat.png);
          File("$outDir/wp16_${name}_$tag.png").writeAsBytesSync(bd!.buffer.asUint8List());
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

      // 1. the receiver picker, Serial port
      showModalBottomSheet<String>(
        context: tester.element(find.byType(Scaffold).first),
        isScrollControlled: true,
        showDragHandle: true,
        builder: (context) => const ReceiverPicker(),
      ).ignore();
      await wait();
      await tester.tap(find.text(tr("Serial port")).first);
      await wait();
      await tester.pump(const Duration(milliseconds: 400));
      expect(find.byKey(const ValueKey("serial_use")), findsOneWidget);
      await shot("picker_serial");
      nav.pop();
      await wait();

      // 2. Settings > Corrections with the radio chosen
      nav.push(MaterialPageRoute<void>(builder: (_) => Scaffold(appBar: AppBar(title: Text(tr("Settings"))), body: const SettingsScreen()))).ignore();
      await wait();
      final list = find.descendant(of: find.byType(SettingsScreen), matching: find.byType(Scrollable)).first;
      final radio = find.byKey(const ValueKey("usb_radio_on"));
      await tester.scrollUntilVisible(radio, 200, scrollable: list);
      await tester.ensureVisible(radio);
      await tester.drag(list, Offset(0, w < 400 ? 120 : 60));
      await wait();
      expect(find.byKey(const ValueKey("usb_radio_choose")), findsOneWidget);
      await shot("settings_radio");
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
