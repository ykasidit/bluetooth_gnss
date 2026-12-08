// Review round R4, reviewer B (Dart correctness and privacy, Dec 2026): one failing test per
// finding (R4-Bn), then the fix.
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/corrections_view.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_guide.dart';
import 'package:bluetooth_gnss/oem_guides.dart';
import 'package:bluetooth_gnss/plot_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

void main() {
  late FakePlatform fp;

  Future<void> start() async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    granted_perm = false;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs(const {});
  }

  Widget inApp(Widget child) =>
      PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: Scaffold(body: child)));

  void tall(WidgetTester tester) {
    tester.view.physicalSize = const Size(1000, 4000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  tearDown(() {
    langPref.value = langAuto;
    langActive.value = langEn;
    ntripStatus.value = const {};
    isNtripConnected.value = false;
  });

  // R4-B1 mock_guide.dart (footer) with oem_guides.dart genericGuide (fromMaker defaults to
  // true). A phone whose maker is not listed gets Google's Android steps (sources: Android
  // Developers, AOSP) under "These steps are from the maker's own help pages." Its maker's
  // pages were never read. The HMD guide, with the same single source, is fromMaker: false.
  testWidgets('R4-B1 an unlisted maker: the footer does not say the steps are from the maker\'s own pages', (tester) async {
    await start();
    tall(tester);
    fp.devOptions = false;
    fp.mockApp = false;
    fp.deviceInfo = {"manufacturer": "asus", "brand": "asus", "model": "ASUS_AI2401", "release": "15", "sdk": 35};
    await tester.pumpWidget(inApp(const MockGuideScreen()));
    await tester.pump();
    await tester.pump();
    expect(find.text("Steps for most Android phones"), findsOneWidget, reason: "premise: the generic guide");
    final claimed = find.textContaining("from the maker's own help pages").evaluate().length;
    final google = find.textContaining("Google's Android pages").evaluate().length;
    await tester.pumpWidget(const SizedBox());
    expect(claimed, 0, reason: "the generic steps are Google's (developer.android.com, AOSP), not this phone's maker's");
    expect(google, 1, reason: "the footer names where the steps are from");
    // a Pixel keeps the maker line: Google is its maker
    fp.deviceInfo = {"manufacturer": "Google", "brand": "google", "model": "Pixel 8", "release": "16", "sdk": 36};
    await tester.pumpWidget(inApp(const MockGuideScreen()));
    await tester.pump();
    await tester.pump();
    final pixel = find.textContaining("from the maker's own help pages").evaluate().length;
    await tester.pumpWidget(const SizedBox());
    expect(pixel, 1);
  });

  // R4-B2 corrections_view.dart (CorrectionsDetails, the "Why" row): the service's reason is
  // English (ntrip_reason.java). The status block's line shows it through trFrom, the
  // Corrections section showed it raw: Japanese selected, the same reason in two languages.
  testWidgets('R4-B2 the Corrections section\'s reason is in the chosen language, like the status line', (tester) async {
    await start();
    tall(tester);
    const reason = "The caster refused the user name or password";
    expect(trFromIn(langJa, reason), isNot(reason), reason: "premise: the table has this reason");
    langActive.value = langJa;
    isNtripConnected.value = false;
    ntripStatus.value = const {"reason": reason};
    await tester.pumpWidget(inApp(const SingleChildScrollView(child: CorrectionsDetails())));
    await tester.pump();
    final raw = find.text(reason).evaluate().length;
    final ja = find.text(trFromIn(langJa, reason)).evaluate().length;
    await tester.pumpWidget(const SizedBox());
    expect(raw, 0, reason: "the reason is shown in English while Japanese is selected");
    expect(ja, 1);
  });

  // R4-B3 mock_guide.dart shows `tr(n)` for each guide's alsoTry / notes sentence and
  // `tr(g.name)`; the l10n test reads only tr("literal") keys, so a sentence without a
  // Japanese entry passes it and is shown in English (Amazon Fire tablets, Samsung, ...: 30
  // sentences; the Japanese makers' ones were there, except one of Sharp's).
  test('R4-B3 every sentence the guide shows through tr(variable) has Japanese', () {
    final missing = <String>[];
    for (final g in oemGuides) {
      for (final s in [...g.alsoTry, ...g.notes]) {
        if (!jaText.containsKey(s)) {
          missing.add("${g.id}: $s");
        }
      }
      // a name with a common word in it ("tablet", "most phones"); brand names stay
      if (RegExp(r'\b(tablet|phones)\b').hasMatch(g.name) && !jaText.containsKey(g.name)) {
        missing.add("${g.id} name: ${g.name}");
      }
    }
    for (final n in fixNames) {
      // "DGNSS", "PPS" are the same in every language
      if (RegExp(r'[a-z]{2,}').hasMatch(n) && !jaText.containsKey(n)) {
        missing.add("fix name: $n");
      }
    }
    expect(missing, isEmpty, reason: "add these to lib/l10n_ja.dart");
    // menu labels inside a translated sentence stay as the maker's English guide gives them
    for (final g in oemGuides) {
      for (final s in [...g.alsoTry, ...g.notes]) {
        expect(placeholders(jaText[s] ?? ""), isEmpty, reason: s);
      }
    }
  });
}
