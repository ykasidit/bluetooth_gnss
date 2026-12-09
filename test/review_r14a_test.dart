// Review round R14, reviewer A (layout and truthful text for a road-trip user, English and
// Japanese): the leftovers of R9-A to R13-A. Real widgets over the fake Java side; one test per
// finding (R14-An), each failing on 4f359e4.
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/alarm_view.dart';
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/corrections_view.dart';
import 'package:bluetooth_gnss/experimental.dart';
import 'package:bluetooth_gnss/gnss_view.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_base.dart';
import 'package:bluetooth_gnss/ntrip_logic.dart';
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart';
import 'package:bluetooth_gnss/output_settings.dart';
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
import 'package:bluetooth_gnss/settings_transfer.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";
const _rows = [
  'STR;BKK1;Bangkok;RTCM 3.2;1005(10),1077(1);2;GPS+GLO+GAL;NET;THA;13.75;100.50;0;0;x;none;B;N;5000;',
];

/// A paragraph that does not show its whole text (an ellipsis or a cut line).
bool isCut(RenderParagraph p) {
  if (p.didExceedMaxLines) return true;
  if (p.overflow != TextOverflow.ellipsis && p.softWrap) return false;
  final tp = TextPainter(text: p.text, textDirection: TextDirection.ltr, textScaler: p.textScaler, maxLines: 1)..layout();
  final cut = tp.width > p.size.width + 0.5 && p.size.height < tp.height * 1.5;
  tp.dispose();
  return cut;
}

Iterable<RenderParagraph> paragraphsIn(WidgetTester tester, Finder of) =>
    tester.renderObjectList<RenderParagraph>(find.descendant(of: of, matching: find.byType(RichText)));

void main() {
  late FakePlatform fp;

  Future<void> start(WidgetTester tester, {String lang = langEn, double text = 1.0, Size size = const Size(900, 16000), Map<String, Object> prefs = const {}}) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    mockStatusReset();
    sessionReceiverName.value = "";
    sessionSeen = false;
    demoSession.value = "";
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    final dir = Directory.systemTemp.createTempSync("r14a");
    addTearDown(() => dir.deleteSync(recursive: true));
    fp.traceFile = File("${dir.path}/app_trace.txt")..writeAsStringSync("");
    app.log_dir = dir.path;
    await initPrefs({"target_bdaddr": glo, "source": "bt", "len_unit": "metric", prefAppLang: lang, ...prefs});
    for (final k in [...expPrefKeys, ...profilePrefs.values, profilesKey, activeKey, 'use_ntrip', 'disable_ntrip', 'mock_send', 'demo_mock',
      'nmea_out_server', 'nmea_out_client', 'nmea_out_client_host', for (final (k, _) in nmeaOutKinds) nmeaOutKindPref(k)]) {
      if (!prefs.containsKey(k)) await app.prefService.remove(k);
    }
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
    await setAppLang(lang);
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    tester.platformDispatcher.textScaleFactorTestValue = text;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  }

  Widget inApp(Widget home) => PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home));

  Future<void> settings(WidgetTester tester) async {
    await tester.pumpWidget(inApp(const Scaffold(body: SettingsScreen())));
    await tester.pump(const Duration(milliseconds: 300));
    await expandAll(tester);
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> end(WidgetTester tester) async {
    fp.btConnected = false;
    fp.connecting = false;
    await setAppLang(langEn);
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
    connectState.value = ConnectState.Loading;
    sessionSeen = false;
    sessionReceiverName.value = "";
  }

  // R14-A1: RTK corrections were 補正情報 on most screens and 補正データ on others (13 of 42
  // strings), also inside one sentence pair the person reads together.
  test('R14-A1 ja: corrections have one name', () {
    final other = jaText.entries.where((e) => e.value.contains("補正データ")).map((e) => e.key).toList();
    expect(other, isEmpty, reason: "補正情報 is the word used; these say 補正データ");
    final java = File("android/app/src/main/java/com/clearevo/libbluetooth_gnss_service/ui_text_ja.java").readAsStringSync();
    expect(java.contains("補正データ"), isFalse, reason: "notifications and alarms use the same word");
    expect(jaText.values.where((v) => v.contains("補正情報")).length, greaterThan(30), reason: "premise: the word is in use");
  });

  // R14-A2: a u-blox / Septentrio confirmation's title was the translated action plus a Latin
  // "?" glued on in code ("ローバーモード?"): not a question in Japanese.
  test('R14-A2: the question of a send confirmation is one translated sentence', () async {
    for (final f in const ["lib/ublox_card.dart", "lib/ublox_base_view.dart", "lib/septentrio_view.dart"]) {
      expect(File(f).readAsStringSync().contains(r'"${plan.title}?"'), isFalse, reason: "$f glues a ? to a translated title");
    }
    await setAppLang(langJa);
    final ja = tr("{title}?", {"title": "ローバーモード"});
    await setAppLang(langEn);
    expect(ja, isNot("ローバーモード?"));
    expect(ja, contains("ローバーモード"));
    expect(tr("{title}?", {"title": "Rover mode"}), "Rover mode?");
  });

  // R14-A3: GPS L2C-M and L2C-L (signal ids 5 and 6) are one band: two bars both named "L2"
  // stood under one satellite, while the hint says a bar is a band.
  testWidgets('R14-A3: two signal ids of one band are one bar, the stronger level', (tester) async {
    await start(tester, size: const Size(360, 640));
    final sats = parseSats([
      {"sys": "GP", "prn": 5, "el": 40, "az": 120, "cn0": 35, "used": true, "sigs": [[1, 44], [5, 30], [6, 35]]},
    ])!;
    await tester.pumpWidget(inApp(Scaffold(body: SingleChildScrollView(child: SignalBars(sats)))));
    await tester.pump();
    expect(find.text("L1"), findsOneWidget, reason: "premise");
    expect(find.text("L2"), findsOneWidget, reason: "one bar per band");
    expect(find.text("35"), findsOneWidget, reason: "the stronger of the band's two signals");
    expect(find.text("30"), findsNothing);
    expect(tester.takeException(), isNull);
    await end(tester);
  });

  // R14-A4: a file with one setting was "1 settings, 1 of them private" and "1 private settings".
  testWidgets('R14-A4: one setting is not "1 settings"', (tester) async {
    await start(tester, size: const Size(360, 640), prefs: {"ntrip_pass": "old"});
    final file = jsonEncode({
      "app": settingsFileApp, "kind": settingsFileKind, "version": settingsFileVersion, "private_included": true,
      "settings": {"ntrip_pass": "NEW-PASS"},
    });
    await tester.pumpWidget(inApp(Scaffold(
        body: Builder(
            builder: (c) => TextButton(onPressed: () => offerSettings(c, app.prefService, settingsImport(file), source: "file"), child: const Text("open"))))));
    await tester.tap(find.text("open"));
    await tester.pumpAndSettle();
    expect(find.textContaining("These would change (1)"), findsOneWidget, reason: "premise: the confirmation is up");
    expect(find.textContaining("1 settings"), findsNothing);
    expect(find.textContaining("1 private settings"), findsNothing);
    expect(find.textContaining("1 setting, a private one"), findsOneWidget);
    expect(find.textContaining("1 private setting ("), findsOneWidget);
    await tester.tap(find.text("Cancel"));
    await tester.pumpAndSettle();
    await end(tester);
  });

  // R14-A5: four stored keys have no page in Settings. A file (or a device manager) could set
  // them: `ble_gap_scan_mode: true` made the checklist say "EcoDroidGPS broadcast mode" with no
  // switch anywhere to see or undo it, and the confirmation named it "Setting without a page".
  test('R14-A5: a setting no page shows is not set by a file, exported or offered to a device manager', () {
    const keys = ['check_settings_location', 'ble_gap_scan_mode', 'ble_uart_mode', 'ble_qstarz_mode'];
    String fileOf(Map<String, Object> s) =>
        jsonEncode({"app": settingsFileApp, "kind": settingsFileKind, "version": settingsFileVersion, "private_included": false, "settings": s});
    for (final k in keys) {
      final r = settingsImport(fileOf({k: true, "speed_unit": "kmh"}));
      expect(r.ok, isFalse, reason: "$k has no page: a file that names it is refused whole");
      expect(r.refused.map((p) => p.key), contains(k));
    }
    expect(settingsImport(fileOf({"speed_unit": "kmh"})).ok, isTrue, reason: "premise: a file without them is taken");
    final out = settingsExport((k) => true, private: true)["settings"]! as Map<Object?, Object?>;
    final xml = File("android/app/src/main/res/xml/app_restrictions.xml").readAsStringSync();
    for (final k in keys) {
      expect(out.containsKey(k), isFalse, reason: "$k is not exported");
      expect(xml.contains('"$k"'), isFalse, reason: "$k is not offered to a device manager");
    }
  });

  // R14-A8 / R14-A9: with the second of two profiles active the row said "(1 of 2 saved)", and
  // Share on a profile without a host showed a link and QR code that Import refuses.
  testWidgets('R14-A8, R14-A9: the profile row counts the active profile; nothing to share without a host', (tester) async {
    await start(tester, prefs: {'use_ntrip': true, 'disable_ntrip': false, 'ntrip_host': 'first.example', 'ntrip_port': '2101', 'ntrip_mountpoint': 'MP1'});
    await ensureProfiles(app.prefService);
    await settings(tester);
    await tester.tap(find.widgetWithText(OutlinedButton, 'New'));
    await tester.pumpAndSettle();
    expect(app.prefService.get('ntrip_host'), '', reason: "premise: the new, second profile is shown");
    expect(find.textContaining("(2 of 2 saved)"), findsOneWidget, reason: "the second profile is the active one");
    expect(find.textContaining("(1 of 2 saved)"), findsNothing);
    await tester.tap(find.widgetWithText(OutlinedButton, 'Share'));
    await tester.pumpAndSettle();
    expect(parseNtripUrl(ntripUrlOf(activeProfile(app.prefService))), isNull, reason: "premise: Import refuses this profile's link");
    final offered = find.text("Share link").evaluate().length + find.textContaining("ntrip://").evaluate().length;
    final said = find.text("Nothing to share yet: enter the caster host and port first.").evaluate().length;
    await end(tester);
    expect(offered, 0, reason: "a link the import refuses is not offered");
    expect(said, 1);
  });

  // R14-A10: Test, then Choose stream before the caster answered: two answers, two choosers,
  // one on top of the other.
  testWidgets('R14-A10: two stream lists arriving open one chooser', (tester) async {
    await start(tester, prefs: {'use_ntrip': true, 'disable_ntrip': false, 'ntrip_host': 'first.example', 'ntrip_port': '2101'});
    await ensureProfiles(app.prefService);
    mapBaseReset();
    await settings(tester);
    await tester.tap(find.widgetWithText(OutlinedButton, 'Test'));
    await tester.pump();
    await tester.tap(find.text("Choose stream..."), warnIfMissed: false);
    await tester.pump();
    expect(fp.calls["get_mountpoint_list"], 2, reason: "premise: both asked the caster");
    fp.sendSettings({'callback_src': 'get_mountpoint_list', 'callback_payload': _rows});
    await tester.pump(const Duration(milliseconds: 100));
    fp.sendSettings({'callback_src': 'get_mountpoint_list', 'callback_payload': _rows});
    await tester.pump(const Duration(milliseconds: 100));
    await tester.pump(const Duration(milliseconds: 500));
    final choosers = find.byKey(const ValueKey('stream_search')).evaluate().length;
    await end(tester);
    expect(choosers, 1);
  });

  // R14-A11: Settings > Test offsets said the offset moves "the position sent to other apps"
  // while "Send positions to Android" was off.
  testWidgets('R14-A11: with sending off, Test offsets does not speak of a position sent to other apps', (tester) async {
    await start(tester, prefs: {'mock_send': false});
    await settings(tester);
    expect(find.text("Move the position sent to other apps, for testing only. A banner shows while any is set."), findsNothing);
    expect(find.text("Move the position shown and recorded here, for testing only. A banner shows while any is set."), findsOneWidget);
    await end(tester);
  });

  testWidgets('R14-A11: with sending on the words are as before', (tester) async {
    await start(tester, prefs: {'mock_send': true});
    await settings(tester);
    expect(find.text("Move the position sent to other apps, for testing only. A banner shows while any is set."), findsOneWidget);
    await end(tester);
  });

  // R14-A12: with feet chosen the accuracy alarm's field is in feet, but the preset's line
  // under the chips said "accuracy worse than 1 m".
  testWidgets('R14-A12: a preset\'s details name the accuracy in the chosen length unit', (tester) async {
    await start(tester, prefs: {'len_unit': 'feet'});
    await tester.pumpWidget(inApp(const Scaffold(body: SingleChildScrollView(child: AlarmSettings()))));
    await tester.pump();
    await tester.tap(find.byKey(const ValueKey('alarm_preset_submetre')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    final detail = find.textContaining("accuracy worse than");
    expect(detail, findsOneWidget, reason: "premise: the chosen preset's line");
    final text = tester.widget<Text>(detail).data!;
    expect(text, isNot(contains("worse than 1 m")), reason: text);
    expect(text, contains("ft"), reason: text);
    await end(tester);
    // metres stay metres
    await start(tester, prefs: {'len_unit': 'metric'});
    await tester.pumpWidget(inApp(const Scaffold(body: SingleChildScrollView(child: AlarmSettings()))));
    await tester.pump();
    await tester.tap(find.byKey(const ValueKey('alarm_preset_submetre')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(tester.widget<Text>(find.textContaining("accuracy worse than")).data, contains("worse than 1 m"));
    await end(tester);
  });

  // R14-A13: the NMEA TCP client switched on with no host, or an output with no sentence
  // chosen, sends nothing, and Settings showed a switch that is on and nothing else.
  testWidgets('R14-A13: an output that is on but sends nothing says so in Settings', (tester) async {
    await start(tester, size: const Size(600, 4000), prefs: {'nmea_out_client': true, 'nmea_out_client_host': ''});
    await tester.pumpWidget(inApp(const Scaffold(body: SingleChildScrollView(child: OutputSettings()))));
    await tester.pump();
    expect(find.text("NMEA TCP client"), findsOneWidget, reason: "premise");
    expect(find.text("No host entered: the client stays off until you enter one."), findsOneWidget);
    await app.prefService.set('nmea_out_client_host', '192.168.1.20');
    await tester.pump();
    expect(find.text("No host entered: the client stays off until you enter one."), findsNothing);
    expect(find.text("No sentence is chosen: nothing is sent."), findsNothing);
    for (final (k, _) in nmeaOutKinds) {
      await app.prefService.set(nmeaOutKindPref(k), false);
    }
    await tester.pump();
    expect(find.text("No sentence is chosen: nothing is sent."), findsOneWidget);
    await end(tester);
  });

  // R14-A14: the Connecting screen's advice followed the source in Settings, not the session's:
  // choosing the DEMO in the picker while the Bluetooth receiver was reconnecting made it say
  // "DEMO: replaying a recorded file, no receiver is needed."
  testWidgets('R14-A14: the Connecting advice is about the session\'s source', (tester) async {
    await start(tester, size: const Size(600, 1600));
    await tester.pumpWidget(const app.App());
    await checkConnectState();
    await tester.pump(const Duration(milliseconds: 300));
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise");
    await connect();
    fp.connecting = true;
    await checkConnectState();
    await tester.pump(const Duration(milliseconds: 300));
    const bt = "Make sure the receiver is switched on and near this device.";
    expect(find.text(bt), findsOneWidget, reason: "premise: connecting over Bluetooth");
    await app.prefService.set('source', 'demo');
    await checkConnectState();
    await tester.pump(const Duration(milliseconds: 300));
    final still = find.text(bt).evaluate().length;
    final demo = find.textContaining("DEMO: replaying a recorded file").evaluate().length;
    await end(tester);
    expect(demo, 0, reason: "the session is not a DEMO replay");
    expect(still, 1);
  });

  // R14-A15: at 360 px with text 1.5 the stream chooser's title ended in "..." ("Choose a
  // stre...", "ストリームを...") and so did its search field's label.
  for (final lang in const [langEn, langJa]) {
    testWidgets('R14-A15 $lang: the stream chooser\'s title and search words are whole at 360 px, text 1.5', (tester) async {
      await start(tester, lang: lang, text: 1.5, size: const Size(360, 640));
      mapBaseReset();
      final rows = [const StreamRow("BKK1", "BKK1", "RTCM 3.2", "", "GPS", "NET", "THA", 13.75, 100.5, null)];
      await tester.pumpWidget(inApp(Builder(
          builder: (c) => TextButton(onPressed: () => showStreamChooser(c, rows, ref: (13.7, 100.5)), child: const Text("open")))));
      await tester.tap(find.text("open"));
      await tester.pumpAndSettle();
      final bar = paragraphsIn(tester, find.byType(AppBar)).toList();
      final title = bar.map((p) => p.text.toPlainText()).join();
      expect(title.replaceAll(RegExp(r"\s"), ""), contains(tr("Choose a stream:").replaceAll(RegExp(r"\s"), "")), reason: "premise: the title");
      for (final p in bar) {
        expect(isCut(p), isFalse, reason: "title piece \"${p.text.toPlainText()}\" is cut");
        final r = MatrixUtils.transformRect(p.getTransformTo(null), Offset.zero & p.size);
        expect(r.top >= 0 && r.bottom <= tester.getRect(find.byType(AppBar)).bottom + 0.5, isTrue, reason: "the title is inside its bar: $r");
      }
      // the words that say what the field searches, wherever they are drawn
      final words = tester.renderObjectList<RenderParagraph>(find.byType(RichText)).where((p) => p.text.toPlainText() == tr("Search name, place, format, systems")).toList();
      expect(words, isNotEmpty, reason: "premise: the field says what it searches");
      for (final p in words) {
        expect(isCut(p), isFalse, reason: "search words \"${p.text.toPlainText()}\" are cut");
      }
      expect(tester.takeException(), isNull);
      await setAppLang(langEn);
      await tester.pumpWidget(const SizedBox());
      await tester.pump(const Duration(seconds: 1));
    });
  }
}
