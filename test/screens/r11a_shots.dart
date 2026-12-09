// Review round R11-A screenshots, through the real App in English and Japanese at three sizes
// with text 1.5: a test offset field with a refused text before and after Clear, the map's
// long-press question with "Send positions to Android" off, the map's hint for a DEMO replay
// shown here only, and the Receiver data page while the recording is paused.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart' show demoSession;
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/rx_data_logic.dart';
import 'package:bluetooth_gnss/rx_data_screen.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';

import '../support/fake_platform.dart';
import '../support/shot_helpers.dart';
import 'wp10_shots.dart' show loadCjkFont;

const _glo = "00:11:22:33:44:55";

Future<void> r11aShots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final tmp = Directory.systemTemp.createTempSync("btgnss_r11a");
  addTearDown(() => tmp.deleteSync(recursive: true));
  app.log_dir = tmp.path;
  final rootKey = GlobalKey();
  for (final lang in const [langEn, langJa]) {
    for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
      tester.platformDispatcher.textScaleFactorTestValue = 1.5;
      final fp = FakePlatform()..install();
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      await initPrefs({
        "source": "bt", "target_bdaddr": _glo, prefAppLang: lang, "mock_send": false, "demo_mock": false, "log_bt_rx": true,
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
          File("$outDir/r11a_${name}_$tag.png").writeAsBytesSync(bd!.buffer.asUint8List());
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

      // 1. Settings: a refused text in an offset field, then Clear
      nav.push(MaterialPageRoute<void>(builder: (_) => Scaffold(appBar: AppBar(title: Text(tr("Settings"))), body: const SettingsScreen()))).ignore();
      await wait();
      final list = find.descendant(of: find.byType(SettingsScreen), matching: find.byType(Scrollable)).first;
      await scrollTo(tester, find.text(tr("Advanced settings")), scrollable: list);
      await tester.ensureVisible(find.text(tr("Advanced settings")));
      await wait();
      await tester.tap(find.text(tr("Advanced settings")));
      await wait();
      final label = tr("Latitude offset (meters)");
      await tester.ensureVisible(find.text(label));
      await wait();
      Finder field() => find.ancestor(of: find.text(label), matching: find.byType(TextField));
      await tester.enterText(field(), "1,5");
      await wait();
      expect(find.text(tr("Numbers with fractions only")), findsOneWidget);
      await shot("offset_refused");
      await tester.tap(find.descendant(of: field(), matching: find.byTooltip(tr("Clear"))));
      await wait();
      expect(find.text(tr("Numbers with fractions only")), findsNothing, reason: "Clear replaces a refused text");
      await shot("offset_cleared");
      nav.pop();
      await wait();

      // 2. the map, sending off: the long-press question
      fp.btConnected = true;
      isBtConnected.value = true;
      const ori = LatLng(35.6586, 139.7454);
      mapExternalDevPos.value = ori;
      mapExternalDevPosOri.value = ori;
      nav.push(MaterialPageRoute<void>(builder: (_) => const MapPage())).ignore();
      await wait();
      await tester.longPressAt(tester.getCenter(find.byType(MapScreen)) + const Offset(60, 40));
      await wait();
      expect(find.byType(AlertDialog), findsOneWidget);
      expect(find.textContaining(lang == langJa ? "すべてのアプリ" : "Every app"), findsNothing);
      await shot("map_offset_send_off");
      await tester.tap(find.text(tr("Cancel")));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      expect(find.byType(Dialog), findsNothing);

      // 3. the map, a DEMO replay shown here only: no long press offered
      sessionSeen = true;
      demoSession.value = "local";
      await wait();
      expect(find.text(tr("DEMO replay shown here only: a test offset does not move it")), findsOneWidget);
      await shot("map_demo_local");
      demoSession.value = "";
      sessionSeen = false;
      nav.pop();
      await wait();

      // 4. Receiver data while the recording is paused
      nav.push(MaterialPageRoute<void>(builder: (_) => const ReceiverDataScreen())).ignore();
      await tester.pump();
      await tester.pump(const Duration(milliseconds: rxPollMs));
      paramMapSubscribe("logfile_paused");
      paramMap["logfile_rx"]!.value = "2026-12-08_10-00-00_rx.txt";
      paramMap["logfile_rx_n_bytes"]!.value = 52000;
      paramMap["logfile_paused"]!.value = true;
      await wait();
      final paused = find.textContaining(lang == langJa ? "一時停止中:" : "Paused:");
      expect(paused, findsOneWidget);
      await tester.ensureVisible(paused);
      await wait();
      await shot("rx_data_paused");
      nav.pop();
      await wait();

      await tester.pumpWidget(const SizedBox());
      await tester.pump(const Duration(seconds: 1));
      isBtConnected.value = false;
      mapExternalDevPos.value = null;
      mapExternalDevPosOri.value = null;
      connectState.value = ConnectState.Loading;
      fp.uninstall();
    }
  }
  langPref.value = langAuto; // no channel left to tell: the fake platform is gone
  applyLang(const ["en"]);
  tester.platformDispatcher.clearTextScaleFactorTestValue();
  tester.view.reset();
}
