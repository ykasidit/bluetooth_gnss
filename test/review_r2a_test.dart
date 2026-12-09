// Review round 2, competitor parity and the UI as a person sees it (Dec 2026).
// Each test failed on ef95b62 first.
import 'dart:io';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/coord_format.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/recording_view.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

void main() {
  late FakePlatform fp;
  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    mockStatusReset();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs(prefs);
    await app.prefService.setDefaultValues(app.appDefaults);
  }

  tearDown(() {
    langPref.value = langAuto;
    langActive.value = langEn;
  });

  void oneLine(WidgetTester tester, Finder f, String what) {
    final p = tester.renderObject<RenderParagraph>(f);
    expect(p.size.width + 0.5, greaterThanOrEqualTo(p.getMaxIntrinsicWidth(double.infinity)), reason: '$what wraps');
  }

  Widget phone(Widget child, {double w = 360, double scale = 1.0}) => PrefService(
      service: app.prefService,
      child: MaterialApp(
          theme: themeFor("navy"),
          builder: (c, kid) => MediaQuery(data: MediaQuery.of(c).copyWith(textScaler: TextScaler.linear(scale)), child: kid!),
          home: Scaffold(body: Center(child: SizedBox(width: w - 24, child: child)))));

  // R2-A3: the unit column was a fixed 44 px: with large text "mph" was drawn "mp" / "h",
  // "km/h" as "km/" / "h" and "knots" as "kno" / "ts" (Position > Speed on every screen size)
  testWidgets('R2-A3 a readout unit is one line at every text size', (tester) async {
    await start();
    for (final scale in const [1.0, 1.3, 1.5]) {
      for (final unit in const ["mph", "km/h", "knots", "deg", "min", "ft", "Hz", "W"]) {
        await tester.pumpWidget(phone(Readout("Speed", "129.1", unit: unit), scale: scale));
        oneLine(tester, find.text(unit), 'unit "$unit" at text $scale');
        oneLine(tester, find.text("129.1"), 'the value beside "$unit" at text $scale');
        expect(tester.takeException(), isNull);
      }
    }
    // units of different lengths still end their values on one column
    await tester.pumpWidget(
        phone(const Column(children: [Readout("Speed", "29.1", unit: "mph"), Readout("Altitude", "29.1", unit: "m")]), scale: 1.5));
    final rights = tester.renderObjectList<RenderParagraph>(find.text("29.1")).map((p) => p.localToGlobal(p.size.topRight(Offset.zero)).dx).toList();
    expect(rights[0], closeTo(rights[1], 0.01));
    await tester.pumpWidget(const SizedBox());
  });

  group('recorded files', () {
    late Directory dir;
    setUp(() {
      dir = Directory.systemTemp.createTempSync("btgnss_r2a");
      app.log_dir = dir.path;
    });
    tearDown(() => dir.deleteSync(recursive: true));

    Future<void> open(WidgetTester tester, double w, double scale) async {
      tester.view.physicalSize = Size(w, 800);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
      await tester.pumpWidget(PrefService(
          service: app.prefService,
          child: MaterialApp(
              theme: themeFor("navy"),
              builder: (c, kid) => MediaQuery(data: MediaQuery.of(c).copyWith(textScaler: TextScaler.linear(scale)), child: kid!),
              home: const RecordedFilesScreen())));
      await settleIo(tester);
    }

    // R2-A4: on a 360 px phone the name was drawn "2026-12-07_10-00-00_loc" / "ation.csv" in a
    // large style. R13-A4: one line by shrinking made it a few px high at text 1.5, so the name
    // is body text that wraps: whole, at the size the person chose
    testWidgets('R2-A4 a recorded file name is whole and at its own size on a narrow phone', (tester) async {
      await start({"log_bt_rx": true});
      const names = ["2026-12-07_10-00-00_location.csv", "2026-12-07_10-00-00_rx.txt"];
      for (final n in names) {
        File("${dir.path}/$n").writeAsStringSync("x\n");
      }
      for (final scale in const [1.0, 1.5]) {
        await open(tester, 360, scale);
        for (final n in names) {
          expect(find.text(n), findsOneWidget);
          final p = tester.renderObject<RenderParagraph>(find.text(n));
          expect(p.didExceedMaxLines, isFalse, reason: '"$n" at text $scale');
          expect(find.ancestor(of: find.text(n), matching: find.byType(FittedBox)), findsNothing);
        }
        expect(tester.takeException(), isNull);
        await tester.pumpWidget(const SizedBox());
      }
    });

    // R2-A6: two texts on this page were built outside tr() and stayed English in Japanese
    testWidgets('R2-A6 the recorded files page has no English left with Japanese chosen', (tester) async {
      await start({"log_bt_rx": true});
      File("${dir.path}/2026-12-08_00-52-05_location.csv").writeAsStringSync("x\n");
      paramMapSubscribe("logfile_location");
      paramMap["logfile_location"]!.value = "2026-12-08_00-52-05_location.csv";
      langActive.value = langJa;
      await open(tester, 412, 1.0);
      await tester.tap(find.byType(Checkbox).first);
      await tester.pump();
      final shown = find.byType(Text).evaluate().map((e) => (e.widget as Text).data ?? '').join("\n");
      await tester.pumpWidget(const SizedBox());
      paramMap["logfile_location"]!.value = "none";
      expect(shown, isNot(contains("selected")));
      expect(shown, isNot(contains("recording now")));
    });
  });

  // R2-A5: with an RTK fix (accuracy 0.014 m from the receiver's GST) the big Accuracy tile
  // read "0.0 m": one decimal, and an accuracy is never zero
  test('R2-A5 a glance length keeps the digits that matter', () {
    expect(lenGlance(0.014, LenUnit.metric), ("0.014", "m"));
    expect(lenGlance(0.014, LenUnit.feet), ("0.046", "ft"));
    expect(lenGlance(0.25, LenUnit.metric), ("0.25", "m"));
    expect(lenGlance(0.96, LenUnit.metric), ("0.96", "m"));
    expect(lenGlance(0.999, LenUnit.metric), ("1.0", "m"));
    expect(lenGlance(3.24, LenUnit.metric), ("3.2", "m"));
    expect(lenGlance(1234.56, LenUnit.metric), ("1234.6", "m"));
    expect(lenGlance(-12.34, LenUnit.metric), ("-12.3", "m"));
    // unknown stays unknown, and nothing below a millimetre is claimed
    expect(lenGlance(null, LenUnit.metric), ("-", "m"));
    expect(lenGlance(double.nan, LenUnit.feet), ("-", "ft"));
    expect(lenGlance("x", LenUnit.metric), ("-", "m"));
    expect(lenGlance(0.0, LenUnit.metric), ("0.0", "m"));
    expect(lenGlance(0.0004, LenUnit.metric), ("0.000", "m"));
  });

  testWidgets('R2-A5 the Accuracy tile of an RTK fix does not read 0.0', (tester) async {
    await start();
    for (final (unit, want) in const [("metric", "0.014"), ("feet", "0.046")]) {
      await app.prefService.set('len_unit', unit);
      await tester.pumpWidget(phone(const SingleChildScrollView(child: GlanceGrid())));
      paramMap["mock_location_set_accuracy"]!.value = 0.014;
      paramMap["ANY_alt"]!.value = 35.27;
      await tester.pump();
      final shown = find.byType(RichText).evaluate().map((e) => (e.widget as RichText).text.toPlainText()).toList();
      await tester.pumpWidget(const SizedBox());
      expect(shown.any((s) => s.startsWith("$want ")), isTrue, reason: '$unit: $shown');
      expect(shown.any((s) => s.startsWith("0.0 ")), isFalse, reason: '$unit: $shown');
      // the altitude keeps its one decimal
      expect(shown.any((s) => s.startsWith(unit == "metric" ? "35.3 " : "115.7 ")), isTrue, reason: '$unit: $shown');
    }
    await app.prefService.set('len_unit', 'metric');
  });
}
