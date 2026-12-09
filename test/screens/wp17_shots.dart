// WP17 screenshots in English and Japanese at 360x640 and 1280x720, text 1.3: the output
// settings' NTRIP server / local caster and UDP / Bluetooth sections with their experimental
// features off (greyed, the way to turn them on) and on (filled in), the u-blox base section
// with its confirmation, and the Septentrio page with its confirmation and an accepted result.
// Called from screens_test.dart (SCREENS_OUT).
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/experimental.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/output_settings.dart';
import 'package:bluetooth_gnss/rx_data_logic.dart';
import 'package:bluetooth_gnss/septentrio_view.dart';
import 'package:bluetooth_gnss/ublox_base_view.dart';
import 'package:bluetooth_gnss/ublox_cfg.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import '../support/fake_platform.dart';
import 'wp10_shots.dart' show loadCjkFont;

Future<void> wp17Shots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  final mono = File("/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf");
  if (mono.existsSync()) {
    final fl = FontLoader("monospace")..addFont(Future.value(ByteData.sublistView(mono.readAsBytesSync())));
    await tester.runAsync(fl.load);
  }
  for (final lang in const [langEn, langJa]) {
    for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
      final fp = FakePlatform()..install();
      fp.btConnected = true;
      paramMap.clear();
      connectState.value = ConnectState.Connected;
      await initPrefs({prefAppLang: lang});
      for (final k in expPrefKeys) {
        await app.prefService.remove(k);
      }
      await app.prefService.setDefaultValues(app.appDefaults);
      await setAppLang(lang);
      tester.view.physicalSize = Size(w * 2, h * 2);
      tester.view.devicePixelRatio = 2;
      tester.platformDispatcher.textScaleFactorTestValue = 1.3;
      final tag = "${lang}_${w.round()}x${h.round()}_text1.3";
      final key = GlobalKey();

      Future<void> shot(String name) async {
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 400));
        await tester.runAsync(() async {
          final img = await captureImage(find.byKey(key).evaluate().single);
          final bd = await img.toByteData(format: ui.ImageByteFormat.png);
          File("$outDir/wp17_${name}_$tag.png").writeAsBytesSync(bd!.buffer.asUint8List());
          img.dispose();
        });
      }

      Future<void> show(Widget body) async {
        await tester.pumpWidget(RepaintBoundary(
            key: key,
            child: PrefService(
                service: app.prefService,
                child: MaterialApp(theme: themeFor("navy"), home: Scaffold(appBar: AppBar(title: Text(tr("Output to other apps"))), body: body)))));
        await tester.pump();
      }

      Future<void> setAll(Map<String, Object> m) async {
        for (final e in m.entries) {
          final v = e.value;
          if (v is bool) await app.prefService.set<bool>(e.key, v);
          if (v is String) await app.prefService.set<String>(e.key, v);
        }
        await tester.pump();
      }

      // 1. output settings, features off: the NTRIP server section greyed, with the way to turn it on
      await show(const SingleChildScrollView(child: OutputSettings()));
      final srvOff = find.byKey(const ValueKey('exp_out_udp_bt_off'));
      await tester.ensureVisible(srvOff);
      await shot("outputs_off");

      // 2. on, filled in (example values, not a real caster)
      await setAll({...expAllOn, "ntrip_srv_on": true, "ntrip_srv_host": "caster.example", "ntrip_srv_mount": "BASE1", "caster_on": true, "udp_out_on": true});
      await tester.ensureVisible(find.byKey(const ValueKey('udp_out_on')));
      await shot("outputs_on_udp");
      await tester.ensureVisible(find.byKey(const ValueKey('caster_lan')));
      await shot("outputs_on_server");

      // 3. u-blox base section (Gen 9): the survey-in confirmation with its bytes
      fp.rxOnSend = (d) => fp.rxLine("ubx", "UBX ACK-ACK", ubxHex(ubxFrame(clsAck, idAckAck, [d[2], d[3]])));
      await show(const SingleChildScrollView(child: Padding(padding: EdgeInsets.all(8), child: UbloxBaseSection(gen: UbxGen.valset, port: UbxPort.uart1))));
      await shot("ublox_base");
      await tester.ensureVisible(find.byKey(const ValueKey('svin_start')));
      await tester.tap(find.byKey(const ValueKey('svin_start')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      await shot("ublox_base_confirm");
      await tester.tap(find.widgetWithText(FilledButton, tr("Send")));
      for (var i = 0; i < 30; i++) {
        await tester.pump(const Duration(milliseconds: 100));
      }
      expect(find.byType(AlertDialog), findsNothing);
      await shot("ublox_base_result");

      // 4. Septentrio page: off, the confirmation with the exact text, an accepted result
      fp.rxOnSend = (d) => fp.rxLine("nmea", "?", "\$R: ${String.fromCharCodes(d).trim()}");
      await setAll({"exp_septentrio": false});
      await tester.pumpWidget(RepaintBoundary(
          key: key,
          child: PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: const SeptentrioScreen()))));
      await tester.pump();
      await shot("septentrio_off");
      await setAll({"exp_septentrio": true});
      await tester.tap(find.byKey(const ValueKey('sept_rover')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      await shot("septentrio_confirm");
      await tester.tap(find.widgetWithText(FilledButton, tr("Send")));
      for (var i = 0; i < 30; i++) {
        await tester.pump(const Duration(milliseconds: 100));
      }
      await shot("septentrio_result");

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
