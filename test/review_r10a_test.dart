// Review round R10, reviewer A (road trip: what a person sees). The real Settings page over
// the fake Java side.
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/output_settings.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

void main() {
  late FakePlatform fp;

  Future<void> settings(WidgetTester tester, Map<String, Object> prefs) async {
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": glo, "source": "bt", ...prefs});
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
    tester.view.physicalSize = const Size(900, 16000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(PrefService(
        service: app.prefService,
        child: const MaterialApp(home: Scaffold(body: SettingsScreen()))));
    await tester.pump(const Duration(milliseconds: 300));
    await expandAll(tester);
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> end(WidgetTester tester, List<String> keys) async {
    await tester.pumpWidget(const SizedBox());
    for (final k in keys) {
      await app.prefService.remove(k);
    }
    await app.prefService.setDefaultValues(app.appDefaults);
    langActive.value = langEn;
  }

  Finder field(String label) => find.ancestor(of: find.text(label), matching: find.byType(TextField));

  testWidgets('R10-A1: a test offset can be typed in one go - the field keeps the keyboard after each digit', (tester) async {
    // Each valid keystroke is saved and sent to the service (setLiveArgs), which bumped the
    // timestamp the field's key was made of: the field was built anew and lost the focus, so
    // "12.5" took a tap on the field before every character.
    await settings(tester, {});
    final f = field("Latitude offset (meters)");
    expect(f, findsOneWidget, reason: "premise");
    await tester.tap(f);
    await tester.pump();
    expect(tester.widget<TextField>(f).focusNode?.hasFocus ?? tester.testTextInput.hasAnyClients, true, reason: "premise: the tap opened the keyboard");
    await tester.enterText(f, "1");
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(app.prefService.get<Object>("mock_lat_offset_meters"), "1", reason: "premise: the digit was saved");
    expect(fp.calls["setLiveArgs"] ?? 0, greaterThan(0), reason: "premise: and sent to the service");
    expect(tester.testTextInput.hasAnyClients, true, reason: "the keyboard closed after one digit");
    expect(tester.widget<EditableText>(find.descendant(of: field("Latitude offset (meters)"), matching: find.byType(EditableText))).focusNode.hasFocus, true,
        reason: "the field lost the focus after one digit");
    // the Clear button still empties the field to 0.0 (why the key was there)
    await tester.tap(find.descendant(of: field("Latitude offset (meters)"), matching: find.byTooltip("Clear")));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(app.prefService.get<Object>("mock_lat_offset_meters"), "0.0");
    expect(tester.widget<EditableText>(find.descendant(of: field("Latitude offset (meters)"), matching: find.byType(EditableText))).controller.text, "0.0",
        reason: "Clear shows in the field");
    await end(tester, ["mock_lat_offset_meters"]);
  });

  test('R10-A2: every NMEA sentence switch has its Japanese label', () {
    addTearDown(() => langActive.value = langEn);
    langActive.value = langEn;
    final en = nmeaOutKinds;
    langActive.value = langJa;
    final ja = nmeaOutKinds;
    for (var i = 0; i < en.length; i++) {
      final (k, label) = ja[i];
      expect(label, isNot(en[i].$2), reason: "$k is shown in English in the Japanese settings");
      if (k != "OTHER") {
        expect(label.startsWith("$k - "), true, reason: "the sentence's name stays: $label");
      }
    }
  });
}
