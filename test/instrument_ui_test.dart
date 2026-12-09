// The instrument look (Dec 2026, owner): B612 / IBM Plex Sans / Roboto by their official names,
// fixed-width readouts, no emoji anywhere, one scrolling screen with a menu that jumps to sections.
import 'dart:io';

import 'package:flutter/services.dart';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/home.dart';
import 'package:bluetooth_gnss/main.dart' as app;
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';
import 'theme_test.dart' show contrast;

bool _isEmoji(int r) =>
    (r >= 0x1F000 && r <= 0x1FAFF) || (r >= 0x2600 && r <= 0x27BF) || r == 0xFE0F || (r >= 0x2B00 && r <= 0x2BFF);

void main() {
  Future<void> start() async {
    final fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({});
  }

  Widget inApp(Widget home) =>
      PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home));

  test('no emoji in the app sources (UI text or log lines)', () {
    final hits = <String>[];
    for (final f in Directory('lib').listSync(recursive: true).whereType<File>()) {
      if (!f.path.endsWith('.dart') || f.path.contains('/src/rust/')) {
        continue;
      }
      final lines = f.readAsLinesSync();
      for (var i = 0; i < lines.length; i++) {
        if (lines[i].runes.any(_isEmoji)) {
          hits.add("${f.path}:${i + 1}: ${lines[i].trim()}");
        }
      }
    }
    expect(hits, isEmpty);
  });

  test('three fonts by their official names, B612 by default, applied to the theme', () {
    expect(fontIds, ["b612", "plex", "roboto"]);
    expect([for (final f in fontIds) fontLabels[f]], ["B612", "IBM Plex Sans", "Roboto"]);
    expect(app.appDefaults['app_font'], defaultFontId);
    expect(defaultFontId, "b612");
    expect(themeFor("navy", "b612").textTheme.bodyMedium!.fontFamily, "B612");
    expect(themeFor("navy", "plex").textTheme.bodyMedium!.fontFamily, "IBM Plex Sans");
    for (final f in fontIds) {
      final it = themeFor("navy", f).extension<InstrumentText>()!;
      expect(it.value.fontFeatures, contains(const FontFeature.tabularFigures()),
          reason: "$f: readouts must not jitter at 10 Hz");
    }
    expect(themeFor("navy", "b612").extension<InstrumentText>()!.value.fontFamily, "B612");
    expect(themeFor("navy", "plex").extension<InstrumentText>()!.value.fontFamily, "IBM Plex Sans");
  });

  test('the bundled fonts and their licences ship with the app', () {
    final pub = File('pubspec.yaml').readAsStringSync();
    for (final f in ["B612-Regular.ttf", "IBMPlexSans-Regular.ttf",
        "B612-OFL.txt", "IBMPlex-OFL.txt"]) {
      expect(File('assets/fonts/$f').existsSync(), isTrue, reason: f);
      expect(pub.contains('assets/fonts/$f'), isTrue, reason: "$f in pubspec.yaml");
    }
  });

  testWidgets('values do not jitter: every digit is as wide as "0", "." and ":" are narrow', (tester) async {
    for (final (family, file) in const [("B612", "B612-Regular.ttf"), ("IBM Plex Sans", "IBMPlexSans-Regular.ttf")]) {
      final fl = FontLoader(family)..addFont(Future.value(ByteData.sublistView(File("assets/fonts/$file").readAsBytesSync())));
      await tester.runAsync(fl.load);
      double w(String s) {
        final tp = TextPainter(text: TextSpan(text: s, style: TextStyle(fontFamily: family, fontSize: 20)),
            textDirection: TextDirection.ltr)..layout();
        return tp.width;
      }

      final zero = w("0000000000");
      for (var d = 1; d <= 9; d++) {
        expect(w("$d" * 10), closeTo(zero, 0.01), reason: "$family digit $d");
      }
      expect(w(".") < zero / 10 * 0.8, isTrue, reason: "$family '.' is narrow");
      expect(w(":") < zero / 10 * 0.8, isTrue, reason: "$family ':' is narrow");
    }
  });

  test('system colours stand out from the card in both looks (3:1, a graphic)', () {
    for (final id in themeIds) {
      final th = themeFor(id);
      final sys = th.extension<SystemColors>()!;
      final card = th.cardTheme.color ?? th.colorScheme.surface;
      for (final e in sys.bySys.entries) {
        expect(contrast(e.value, card), greaterThanOrEqualTo(3.0), reason: "$id ${e.key}");
      }
    }
  });

  testWidgets('the menu lists the sections and the tools; no bottom tabs', (tester) async {
    await start();
    tester.view.physicalSize = const Size(400, 900);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(inApp(const HomeScreen()));
    await tester.pump(const Duration(milliseconds: 300));
    expect(find.byType(NavigationBar), findsNothing);
    expect(find.byType(BottomNavigationBar), findsNothing);
    await tester.tap(find.byTooltip("Open navigation menu"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    final drawerList = find.descendant(of: find.byType(Drawer), matching: find.byType(Scrollable));
    for (final t in ["Status", "Position", "Signal levels", "Sky view", "Trip", "Map", "Corrections (NTRIP)",
        "Full-screen map", "Log", "Settings", "Help", "About"]) {
      // the drawer builds its items lazily: the last ones only once scrolled to
      if (find.descendant(of: find.byType(Drawer), matching: find.text(t)).evaluate().isEmpty) {
        await tester.scrollUntilVisible(find.text(t), 100, scrollable: drawerList.first);
      }
      expect(find.descendant(of: find.byType(Drawer), matching: find.text(t)), findsWidgets, reason: t);
    }
    await tester.pumpWidget(const SizedBox());
  });

  test('satellite list goes old after satsStaleSecs without GSV, fresh again on the next list', () {
    mockStatusReset();
    satsTick(1000);
    expect(satsStale.value, isFalse, reason: "no list yet is not 'old'");
    satsAtMs = 1000;
    satsTick(1000 + satsStaleSecs * 1000);
    expect(satsStale.value, isFalse);
    satsTick(1001 + satsStaleSecs * 1000);
    expect(satsStale.value, isTrue);
    mockStatusTick(1001 + satsStaleSecs * 1000); // the 2 s state tick drives it even without a mock event
    expect(satsStale.value, isTrue);
    mockStatusReset();
    expect(satsStale.value, isFalse);
  });

  testWidgets('a wide screen keeps the menu open beside the page', (tester) async {
    await start();
    tester.view.physicalSize = const Size(1280, 800);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(inApp(const HomeScreen()));
    await tester.pump(const Duration(milliseconds: 300));
    expect(find.byTooltip("Open navigation menu"), findsNothing);
    expect(find.text("Sky view"), findsWidgets);
    await tester.pumpWidget(const SizedBox());
  });
}
