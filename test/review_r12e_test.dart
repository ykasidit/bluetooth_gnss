// Review round R12, reviewer E (road trip with a Bluetooth Classic receiver, English and
// Japanese, over the parts reviewer A did not reach). Real widgets over the fake Java side; one
// test per finding (R12-En), each failing on 077e4cb.
import 'dart:async';
import 'dart:io';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/compass.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/connect_screen_connecting.dart';
import 'package:bluetooth_gnss/gnss_view.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/ntrip_logic.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart';
import 'package:bluetooth_gnss/recording_view.dart';
import 'package:bluetooth_gnss/corrections_view.dart';
import 'package:bluetooth_gnss/session_plot.dart';
import 'package:bluetooth_gnss/trip_view.dart';
import 'package:bluetooth_gnss/ui_logic.dart' show SendState;
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

void main() {
  late FakePlatform fp;
  late Directory tmp;

  Future<void> start(WidgetTester tester, {Size size = const Size(360, 640), Map<String, Object> prefs = const {}}) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    connectStatus.value = "";
    lastEnd.value = ("", 0);
    sessionReceiverName.value = "";
    sessionSeen = false;
    granted_perm = false;
    mockStatusReset();
    compassResetForTest();
    ntripStatus.value = const {};
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    final dir = Directory.systemTemp.createTempSync("r12e");
    tmp = dir;
    addTearDown(() => dir.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/app_trace.txt")..writeAsStringSync("");
    app.log_dir = tmp.path;
    await initPrefs({"target_bdaddr": glo, "source": "bt", "len_unit": "metric", ...prefs});
    await app.prefService.setDefaultValues(app.appDefaults);
    compassPrefsLoad(app.prefService);
    fp.bdMap = {glo: "Garmin GLO 2"};
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  Widget inApp(Widget home) => PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home));

  Future<void> end(WidgetTester tester) async {
    await setAppLang(langEn);
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
    connectState.value = ConnectState.Loading;
    sendStateNotifier.value = (SendState.waiting, 0);
    skyCompass.value = false;
    ntripStatus.value = const {};
    compassResetForTest();
    await app.prefService.set("len_unit", "metric");
  }

  // R12-E1: with "US survey feet" chosen the Trip section's Distance stayed in international
  // feet under the word "ft", beside an Ascent in "ftUS": the unit the person chose was not the
  // one shown.
  testWidgets('R12-E1: Trip distance is in the chosen feet: US survey feet say ftUS', (tester) async {
    await start(tester, size: const Size(400, 900), prefs: {"len_unit": "us_ft", "speed_unit": "kmh"});
    sessionPlotReset();
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pump();
    await tester.pumpWidget(inApp(const Scaffold(body: SingleChildScrollView(child: TripSection()))));
    await tester.pump();
    final t0 = DateTime.utc(2026, 12, 9, 1).millisecondsSinceEpoch;
    for (var i = 0; i <= 20; i++) {
      // 10 m/s due north: 200 m = 656 ft either foot
      fp.send({"ANY_rmc_ts": t0 + i * 1000, "lat": 13.0 + i * 10 / 111194.9, "lon": 100.0, "speed_m_s": 10.0, "accuracy_h_m": 1.0});
    }
    await tester.pump();
    await tester.pump();
    Readout row(String title) => tester.widget<Readout>(find.ancestor(of: find.text(title), matching: find.byType(Readout)).first);
    expect(row("Ascent").unit, "ftUS", reason: "premise: the other lengths of the card");
    expect(row("Distance").value, "656");
    expect(row("Distance").unit, "ftUS", reason: "the distance is in the unit chosen, and says so");
    await app.prefService.set("len_unit", "feet");
    await tester.pumpWidget(inApp(const Scaffold(body: SingleChildScrollView(child: TripSection(key: ValueKey("again"))))));
    await tester.pump();
    expect(row("Distance").unit, "ft", reason: "international feet are unchanged");
    sessionPlotReset();
    await end(tester);
  });

  // R12-E2: the stream chooser (list and map) and the RTK check's base distance were in km
  // whatever length unit was chosen; the Trip section's rule is miles for any feet unit.
  testWidgets('R12-E2: stream distances and the base distance are in miles when feet are chosen', (tester) async {
    await start(tester, size: const Size(360, 640), prefs: {"len_unit": "feet"});
    const rows = [StreamRow("NEAR", "Bangkok", "RTCM 3.2", "", "GPS", "NET", "THA", 13.8, 100.5, 11.1)];
    Future<void> open() async {
      await tester.pumpWidget(inApp(Builder(
          builder: (context) =>
              TextButton(onPressed: () => showStreamChooser(context, rows, ref: (13.7, 100.5)), child: const Text("open")))));
      await tester.tap(find.text("open"));
      await tester.pumpAndSettle();
    }

    await open();
    expect(find.textContaining("6.9 mi"), findsOneWidget, reason: "feet chosen: 11.1 km is 6.9 mi");
    expect(find.textContaining(" km"), findsNothing);
    await tester.pumpWidget(const SizedBox());
    await app.prefService.set("len_unit", "metric");
    await open();
    expect(find.textContaining("11 km"), findsOneWidget, reason: "metric is unchanged");
    await tester.pumpWidget(const SizedBox());
    // the RTK check's far-base hint, through the real section
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await app.prefService.set("use_ntrip", true);
    await app.prefService.set("disable_ntrip", false);
    isNtripConnected.value = true;
    addTearDown(() => isNtripConnected.value = false);
    ntripStatus.value = const {"connected": true, "last_data_s": 1, "up_s": 100, "base_lat": 13.0, "base_lon": 100.0};
    for (final (unit, want) in const [("metric", "The base station is 48 km away"), ("us_ft", "The base station is 30 mi away")]) {
      await app.prefService.set("len_unit", unit);
      await tester.pumpWidget(inApp(Scaffold(body: SingleChildScrollView(child: RtkHints(key: ValueKey(unit))))));
      fp.send({"ANY_fix_quality": 5, "fix_quality": 5, "lat": 13.0 + 48.3 / 111.1949, "lon": 100.0});
      sendStateNotifier.value = (SendState.sending, 0.2);
      await tester.pump();
      await tester.pump();
      expect(find.byKey(const ValueKey("rtk_hint_far")), findsOneWidget, reason: "premise ($unit)");
      expect(find.text(want), findsOneWidget, reason: unit);
    }
    await app.prefService.set("use_ntrip", false);
    await end(tester);
  });

  // R12-E3: a corrections file (_rtcm.bin) chosen alone for "Show selected on map" was refused
  // as "The raw receiver data file is not a track": it is not the raw receiver data file.
  testWidgets('R12-E3: a corrections file is refused for the map in its own words, English and Japanese', (tester) async {
    await start(tester, size: const Size(360, 2000));
    File("${tmp.path}/2026-12-08_00-52-05_rtcm.bin").writeAsStringSync("x");
    File("${tmp.path}/2026-12-08_00-52-05_rx.txt").writeAsStringSync("x");
    for (final lang in [langEn, langJa]) {
      await setAppLang(lang);
      await tester.pumpWidget(inApp(RecordedFilesScreen(key: ValueKey(lang))));
      await settleIo(tester);
      await tester.tap(find.text("2026-12-08_00-52-05_rtcm.bin"));
      await tester.pump();
      await tester.tap(find.byTooltip(trIn(lang, "Show selected on map")));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));
      final raw = trIn(lang, "The raw receiver data file is not a track. Choose a CSV, GPX, GeoJSON, KML or NMEA file.");
      expect(find.text(raw), findsNothing, reason: "$lang: a corrections file is not the raw receiver data file");
      final own = trIn(lang, "A corrections data file is not a track. Choose a CSV, GPX, GeoJSON, KML or NMEA file.");
      expect(find.text(own), findsOneWidget, reason: lang);
      if (lang == langJa) {
        expect(own, isNot(contains("corrections")), reason: "in Japanese");
      }
      await tester.pumpWidget(const SizedBox());
      await tester.pump(const Duration(seconds: 5));
    }
    // the raw file keeps its own words
    await setAppLang(langEn);
    await tester.pumpWidget(inApp(const RecordedFilesScreen()));
    await settleIo(tester);
    await tester.tap(find.text("2026-12-08_00-52-05_rx.txt"));
    await tester.pump();
    await tester.tap(find.byTooltip("Show selected on map"));
    await tester.pump();
    expect(find.text("The raw receiver data file is not a track. Choose a CSV, GPX, GeoJSON, KML or NMEA file."), findsOneWidget);
    await end(tester);
  });

  // R12-E4: the app's name in the main AppBar was cut to "Blu..." while connected (the fix
  // badge, Disconnect and Map take the row); it now takes two lines and shrinks, never an ellipsis.
  testWidgets('R12-E4: the main title is whole at 360 px while connected, also at text 1.5', (tester) async {
    for (final scale in [1.0, 1.5]) {
      await start(tester);
      tester.platformDispatcher.textScaleFactorTestValue = scale;
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
      fp.btConnected = true;
      await tester.pumpWidget(const app.App());
      await checkConnectState();
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      expect(connectState.value, ConnectState.Connected, reason: "premise");
      fp.send({"ANY_fix_quality": 4, "fix_quality": 4});
      sendStateNotifier.value = (SendState.sending, 0.2);
      await tester.pump();
      await tester.pump();
      expect(find.text("RTK FIX"), findsOneWidget, reason: "premise: the badge is in the row");
      final title = find.descendant(of: find.byType(AppBar), matching: find.textContaining("Bluetooth"));
      expect(title, findsOneWidget);
      final para = tester.renderObject<RenderParagraph>(find.descendant(of: title, matching: find.byType(RichText)));
      expect(para.text.toPlainText().replaceAll("\n", " "), "Bluetooth GNSS");
      expect(para.size.width + 0.5, greaterThanOrEqualTo(para.getMaxIntrinsicWidth(double.infinity)),
          reason: "text $scale: the title has the width its words need (no ellipsis)");
      final shown = tester.getRect(title);
      final bar = tester.getRect(find.byType(AppBar));
      expect(shown.top, greaterThanOrEqualTo(bar.top));
      expect(shown.bottom, lessThanOrEqualTo(bar.bottom + 0.5));
      expect(shown.right, lessThanOrEqualTo(tester.getRect(find.text("RTK FIX")).left), reason: "not under the badge");
      expect(shown.height, greaterThanOrEqualTo(12),
          reason: "still readable: the test font's square glyphs leave 57 px beside the badge (a phone's font: two lines at full size)");
      expect(tester.takeException(), isNull);
      fp.btConnected = false;
      await tester.pumpWidget(const SizedBox());
      for (var i = 0; i < 3; i++) {
        await checkConnectState();
      }
      await end(tester);
    }
  });

  // R12-E5: "turned with the phone" kept the rotation sensor running and the sky plot
  // rebuilding 10 times a second while another page (the full-screen map for the drive, Settings,
  // the Log) covered the main screen: the sensor is to run only while its view is shown.
  testWidgets('R12-E5: the compass is released while another page covers the sky view', (tester) async {
    await start(tester, size: const Size(400, 900), prefs: {prefSkyCompass: true});
    var listens = 0, cancels = 0;
    final m = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    m.setMockStreamHandler(compassEvents, MockStreamHandler.inline(onListen: (a, s) => listens++, onCancel: (a) => cancels++));
    addTearDown(() => m.setMockStreamHandler(compassEvents, null));
    satsInView.value = parseSats([
      {"sys": "GP", "prn": 5, "el": 0, "az": 90, "cn0": 41, "used": true},
    ])!;
    satsStale.value = false;
    await tester.pumpWidget(inApp(const Scaffold(body: SingleChildScrollView(child: SkySection()))));
    await tester.pump();
    expect(listens, 1, reason: "premise: shown, so held");
    expect(cancels, 0);
    final nav = tester.state<NavigatorState>(find.byType(Navigator));
    unawaited(nav.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text("another page")))));
    await tester.pumpAndSettle();
    expect(find.text("another page"), findsOneWidget);
    expect(cancels, 1, reason: "covered by another page: the sensor stops");
    nav.pop();
    await tester.pumpAndSettle();
    expect(listens, 2, reason: "shown again: held again");
    await tester.pumpWidget(const SizedBox());
    await tester.pump();
    expect(cancels, 2);
    await end(tester);
  });

  // R12-E6: the caster kept over a lost receiver link (WP14) was told only by rows of the
  // Corrections section, which is on the Connected screen: a lost link shows the Connecting
  // screen, so nobody could see that corrections were still held, or for how long.
  testWidgets('R12-E6: the Connecting screen says the caster is kept while the receiver is away', (tester) async {
    await start(tester);
    for (final lang in [langEn, langJa]) {
      await setAppLang(lang);
      ntripStatus.value = const {};
      await tester.pumpWidget(inApp(Scaffold(body: ConnectScreenConnecting(key: ValueKey(lang)))));
      await tester.pump();
      expect(find.byKey(const ValueKey("connecting_caster_kept")), findsNothing, reason: "nothing without a kept caster");
      ntripStatus.value = const {"connected": true, "kept_away_s": 42, "dropped_away_bytes": 2400};
      await tester.pump();
      final line = find.byKey(const ValueKey("connecting_caster_kept"));
      expect(line, findsOneWidget, reason: lang);
      final text = tester.widget<Text>(line).data!;
      expect(text, contains("10"), reason: "the limit is told: $text");
      if (lang == langEn) {
        expect(text, "Corrections: the caster stays connected for up to 10 min while the receiver is away.");
      } else {
        expect(text, isNot(contains("caster")), reason: "in Japanese: $text");
      }
      ntripStatus.value = const {"kept_away_s": "x"};
      await tester.pump();
      expect(find.byKey(const ValueKey("connecting_caster_kept")), findsNothing, reason: "a malformed value shows nothing");
      expect(tester.takeException(), isNull);
    }
    await end(tester);
  });
}
