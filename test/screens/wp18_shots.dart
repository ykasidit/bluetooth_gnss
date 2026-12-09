// WP18 screenshots, English and Japanese at three sizes with text 1.5: Settings > Recording's
// "Record only good positions", the Recorded files page's per-file menu, the rename dialog, the
// RINEX dialog, and the datum and geoid model settings with the datum confirmation.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/datum_settings.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/recording_view.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import '../support/fake_platform.dart';
import '../support/shot_helpers.dart';
import '../support/rec_menu.dart';
import 'wp10_shots.dart' show loadCjkFont;

Future<void> _waitText(WidgetTester tester, String t) async {
  for (var i = 0; i < 50 && find.text(t).evaluate().isEmpty; i++) {
    await settleIo(tester, 2);
  }
  await tester.pumpAndSettle();
}

Future<void> _close(WidgetTester tester) async {
  await tester.tap(find.text(tr("Cancel")).last);
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 400));
  expect(find.byType(Dialog), findsNothing);
}

Future<void> wp18Shots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final tmp = Directory.systemTemp.createTempSync("btgnss_wp18");
  addTearDown(() => tmp.deleteSync(recursive: true));
  app.log_dir = tmp.path;
  const now = "2026-12-08_00-52-05", old = "2026-12-07_17-03-02";
  File("${tmp.path}/${now}_location.csv").writeAsStringSync("x\n");
  File("${tmp.path}/${now}_rx.txt").writeAsBytesSync(List.filled(9200, 36));
  File("${tmp.path}/${old}_North field_location.csv").writeAsStringSync("x\n");
  File("${tmp.path}/${old}_North field_rx.txt").writeAsBytesSync(List.filled(4100, 36));
  for (final lang in const [langEn, langJa]) {
    for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
      tester.platformDispatcher.textScaleFactorTestValue = 1.5;
      final fp = FakePlatform()..install();
      fp.traceFile = File("${tmp.path}/app_trace.txt")..writeAsStringSync("");
      paramMap.clear();
      await initPrefs({prefAppLang: lang, "log_bt_rx": true, "len_unit": "metric", "rec_gate_acc_cm": 50, "rec_gate_fix": "float", "rec_gate_age_s": 0});
      await app.prefService.setDefaultValues(app.appDefaults);
      await app.prefService.set("mock_datum", "off");
      await setAppLang(lang);
      tester.view.physicalSize = Size(w * 2, h * 2);
      tester.view.devicePixelRatio = 2;
      final tag = "${lang}_${w.round()}x${h.round()}_text1.5";
      final key = GlobalKey();

      Future<void> shot(String name) async {
        await tester.pump();
        await tester.runAsync(() async {
          final img = await captureImage(find.byKey(key).evaluate().single);
          final bd = await img.toByteData(format: ui.ImageByteFormat.png);
          File("$outDir/wp18_${name}_$tag.png").writeAsBytesSync(bd!.buffer.asUint8List());
          img.dispose();
        });
      }

      Widget wrap(Widget home) => RepaintBoundary(
          key: key, child: PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home)));

      // 1. Settings > Recording: the quality gate
      await tester.pumpWidget(wrap(Scaffold(appBar: AppBar(title: Text(tr("Settings"))), body: const SingleChildScrollView(child: RecordingSettings()))));
      await tester.pump();
      await tester.ensureVisible(find.text(tr("Record only good positions")));
      await tester.pumpAndSettle();
      await shot("gate_settings");
      await tester.ensureVisible(find.text(tr("Correction age")));
      await tester.pumpAndSettle();
      await shot("gate_settings_end");

      // 2. Recorded files: one menu per file, the rename dialog, the RINEX dialog
      await tester.pumpWidget(wrap(const RecordedFilesScreen()));
      await pumpUntilFound(tester, find.byKey(const ValueKey("rec_menu_${now}_rx.txt")));
      await settleIo(tester, 2);
      await shot("recorded_files");
      await openRecMenu(tester, "${now}_rx.txt");
      await shot("file_menu");
      await tester.tap(recMenuItem(tr("Rename")));
      await tester.pumpAndSettle();
      await _waitText(tester, tr("Rename the recording"));
      await shot("rename");
      await _close(tester);
      await recMenuChoose(tester, "${now}_rx.txt", tr("Make a RINEX file"));
      await shot("rinex");
      await _close(tester);

      // 3. datum and geoid model settings, then the datum confirmation
      await tester.pumpWidget(wrap(Scaffold(
          appBar: AppBar(title: Text(tr("Settings"))), body: const SingleChildScrollView(child: Column(children: [DatumSettings(), GeoidSettings()])))));
      await settleIo(tester);
      await tester.pumpAndSettle();
      await shot("datum_geoid");
      await tester.tap(find.byKey(const ValueKey("mock_datum_menu")));
      await tester.pumpAndSettle();
      await tester.tap(find.text("ETRF2020").last);
      await tester.pumpAndSettle();
      await shot("datum_confirm");
      await _close(tester);

      await tester.pumpWidget(const SizedBox());
      await tester.pump(const Duration(seconds: 1));
      fp.uninstall();
    }
  }
  langPref.value = langAuto; // no channel left to tell: the fake platform is gone
  applyLang(const ["en"]);
  tester.platformDispatcher.clearTextScaleFactorTestValue();
  tester.view.reset();
}
