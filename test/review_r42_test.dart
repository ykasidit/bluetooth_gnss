// Review round R42 (owner: every receiver family of the GSV request as an opt-out checkbox,
// all on by default, in a group folded under the switch): the table against gsv_ask.java, the
// defaults, the connect args, the settings file round trip, and the group itself in English
// and Japanese at 360 px, text 1.5.
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/saved_args.dart';
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/settings_labels.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const javaPath = 'android/app/src/main/java/com/clearevo/libbluetooth_gnss_service/gsv_ask.java';

Map<String, Object> allFamilies(bool v) => {for (final f in askGsvFamilies) askGsvFamilyPref(f.$1): v};

void main() {
  test('R42-1 the families are gsv_ask.java\'s, in its order; each is a stored, sent, travelling setting, on by default', () {
    final java = File(javaPath).readAsStringSync();
    final m = RegExp(r'String\[\] FAMILIES = \{([^}]*)\}').firstMatch(java)!;
    final ids = [for (final q in RegExp(r'"(\w+)"').allMatches(m.group(1)!)) q.group(1)!];
    expect([for (final f in askGsvFamilies) f.$1], ids);
    expect(ids.length, 11);
    final restrictions = File('android/app/src/main/res/xml/app_restrictions.xml').readAsStringSync();
    for (final (id, name, note) in askGsvFamilies) {
      final k = askGsvFamilyPref(id);
      expect(k, "ask_gsv_$id");
      expect(java.contains('"$k"'), isTrue, reason: "$k is a connect arg in Java");
      expect(app.appDefaults[k], isTrue, reason: "$k on by default");
      expect(settingSpecs.containsKey(k), isTrue, reason: k);
      expect(settingTitles[k], (askGsvGroupTitle, name), reason: k);
      expect(restrictions.contains('android:key="$k" android:restrictionType="bool"'), isTrue, reason: k);
      expect(secretSettings.contains(k), isFalse);
      expect(jaText[note], isNotNull, reason: "Japanese for $id's note");
      expect(note.toLowerCase().contains("works"), isFalse, reason: "no promise");
    }
    for (final en in [askGsvGroupTitle, askGsvNote, "{n} of {total} ticked", "Not used while the request above is off"]) {
      expect(jaText[en], isNotNull, reason: en);
    }
  });

  test('R42-2 what a row says besides GSV matches the command (the texts of gsv_ask.java)', () {
    final java = File(javaPath).readAsStringSync();
    String note(String id) => askGsvFamilies.firstWhere((f) => f.$1 == id).$3;
    // the whole-list command says it may turn on other sentences; the kept ones say so
    expect(java.contains('"PMTK314,1,1,1,1,1,"'), isTrue);
    expect(note("mtk").contains("may also turn on other sentences"), isTrue);
    expect(note("mtk").contains("may keep it while its backup battery lasts"), isTrue);
    expect(java.contains('"PSRF103,03,00,01,01"'), isTrue);
    expect(note("sirf").contains("keeps it after power-off"), isTrue);
    expect(java.contains('"PAIR062,3,1"'), isTrue);
    expect(note("airoha").contains("may keep it after power-off"), isTrue);
    expect(java.contains('"PGRMO,GPGSV,1"'), isTrue);
    expect(note("garmin").contains("GPS 18x manual"), isTrue);
    expect(note("garmin").contains("may keep it"), isTrue);
    expect(note("skytraq").contains("binary"), isTrue);
    for (final id in ["ublox", "hemisphere", "quectel", "unicore", "casic", "st"]) {
      expect(note(id), "Asks for GSV only. Not saved by this command.", reason: id);
    }
    // Holux (owner): named only where the source read lists that chip for Holux models, with
    // the source, and never as "works"
    for (final id in ["mtk", "sirf"]) {
      expect(note(id).contains("The OpenStreetMap wiki lists"), isTrue, reason: id);
      expect(note(id).contains("Holux"), isTrue, reason: id);
      expect(jaText[note(id)]!.contains("Holux"), isTrue);
    }
    expect(java.contains('OpenStreetMap wiki page "Holux"'), isTrue);
    for (final f in askGsvFamilies) {
      if (f.$1 != "mtk" && f.$1 != "sirf") expect(f.$3.contains("Holux"), isFalse, reason: f.$1);
    }
    // never sent, whatever is ticked
    final code = java.substring(java.indexOf("public static List<byte[]> commands(long gap_ns, int off)"));
    for (final bad in ["SAVE", "PAIR513", "PCAS00", "PMTK251", "PSRF100", "PSTMCFGMSGL", "JSAVE"]) {
      expect(code.contains(bad), isFalse, reason: bad);
    }
  });

  test('R42-1 connect args: every family, true unless unticked; the saved args carry them too', () async {
    await initPrefs({askGsvPref: true, ...allFamilies(true)});
    final p = app.prefService;
    var a = reachArgs(p);
    for (final f in askGsvFamilies) {
      expect(a[askGsvFamilyPref(f.$1)], isTrue, reason: f.$1);
    }
    await p.set(askGsvFamilyPref("mtk"), false);
    await p.set(askGsvFamilyPref("sirf"), false);
    a = reachArgs(p);
    expect(a["ask_gsv_mtk"], isFalse);
    expect(a["ask_gsv_sirf"], isFalse);
    expect(a["ask_gsv_ublox"], isTrue);
    expect(a[askGsvPref], isTrue);
    expect(askGsvFamiliesOn(p), 9);
    final saved = settingsConnectArgs(p, "");
    expect(saved["ask_gsv_mtk"], isFalse, reason: "Tasker / boot starts follow Settings");
    expect(saved["ask_gsv_st"], isTrue);
    await initPrefs(allFamilies(true));
  });

  test('R42-1 settings file: the choices travel and come back; a wrong type refuses the file', () async {
    await initPrefs({askGsvPref: true, ...allFamilies(true), "ask_gsv_garmin": false, "ask_gsv_casic": false});
    final p = app.prefService;
    final text = settingsExportText((k) => p.get<Object>(k), private: false);
    final doc = jsonDecode(text) as Map<String, Object?>;
    final s = doc["settings"]! as Map<String, Object?>;
    for (final f in askGsvFamilies) {
      expect(s[askGsvFamilyPref(f.$1)], f.$1 != "garmin" && f.$1 != "casic", reason: f.$1);
    }
    final back = settingsImport(text);
    expect(back.ok, isTrue, reason: "${back.refused.map((e) => e.key)}");
    expect(back.values["ask_gsv_garmin"], isFalse);
    expect(back.values["ask_gsv_casic"], isFalse);
    expect(back.values["ask_gsv_mtk"], isTrue);
    for (final bad in <Object>["false", 0, 1.5, <Object>[]]) {
      final r = settingsImport(jsonEncode({"app": settingsFileApp, "kind": settingsFileKind, "version": 1, "settings": {"ask_gsv_mtk": bad}}));
      expect(r.ok, isFalse, reason: "$bad");
      expect(r.values, isEmpty);
    }
    expect(settingsImport(jsonEncode({"app": settingsFileApp, "kind": settingsFileKind, "version": 1, "settings": {"ask_gsv_nobody": false}})).ok, isFalse);
    await initPrefs(allFamilies(true));
  });

  for (final lang in [langEn, langJa]) {
    testWidgets('R42-1 the group: folded, opens, a row unticks, greyed while the request is off ($lang, 360 px, text 1.5)', (tester) async {
      await initPrefs({askGsvPref: true, ...allFamilies(true)});
      final fp = FakePlatform()..install();
      addTearDown(fp.uninstall);
      tester.view.physicalSize = const Size(360, 640);
      tester.view.devicePixelRatio = 1.0;
      tester.platformDispatcher.textScaleFactorTestValue = 1.5;
      addTearDown(tester.view.reset);
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
      langActive.value = lang;
      addTearDown(() => langActive.value = langEn);
      final p = app.prefService;
      await tester.pumpWidget(PrefService(
          service: p, child: const MaterialApp(home: Scaffold(body: SingleChildScrollView(child: ReachSettings())))));
      await tester.pump();
      final group = find.byKey(const ValueKey('ask_gsv_families'));
      expect(group, findsOneWidget);
      // directly under the switch: the switch's note, then the group
      final sw = find.ancestor(of: find.text(tr(askGsvNote)), matching: find.byType(PrefSwitch));
      expect(sw, findsOneWidget);
      expect(tester.getTopLeft(group).dy, greaterThanOrEqualTo(tester.getBottomLeft(sw).dy - 0.5));
      expect(find.text(tr(askGsvGroupTitle)), findsOneWidget);
      expect(find.text(tr("{n} of {total} ticked", {"n": 11, "total": 11})), findsOneWidget);
      // folded by default: no family row is built
      expect(find.descendant(of: group, matching: find.byType(PrefCheckbox)), findsNothing);
      expect(find.text("MediaTek (MTK)"), findsNothing);
      await tester.ensureVisible(find.text(tr(askGsvGroupTitle)));
      await tester.tap(find.text(tr(askGsvGroupTitle)));
      await tester.pumpAndSettle();
      expect(find.descendant(of: group, matching: find.byType(PrefCheckbox)), findsNWidgets(11));
      for (final (id, name, note) in askGsvFamilies) {
        final row = find.byKey(ValueKey('ask_gsv_family_$id'));
        expect(find.descendant(of: row, matching: find.text(name)), findsOneWidget, reason: name);
        expect(find.descendant(of: row, matching: find.text(tr(note))), findsOneWidget, reason: id);
        expect(tester.widget<Checkbox>(find.descendant(of: row, matching: find.byType(Checkbox))).value, isTrue, reason: id);
        expect(tester.widget<Checkbox>(find.descendant(of: row, matching: find.byType(Checkbox))).onChanged, isNotNull);
        // nothing wider than the screen, nothing cut
        final r = tester.getRect(row);
        expect(r.left >= 0 && r.right <= 360.5, isTrue, reason: "$id $r");
        for (final t in tester.widgetList<Text>(find.descendant(of: row, matching: find.byType(Text)))) {
          expect(t.overflow == TextOverflow.ellipsis || t.maxLines == 1, isFalse, reason: "$id: ${t.data}");
        }
      }
      expect(tester.takeException(), isNull);
      // untick one
      final mtk = find.byKey(const ValueKey('ask_gsv_family_mtk'));
      await tester.ensureVisible(mtk);
      await tester.tap(find.descendant(of: mtk, matching: find.byType(Checkbox)));
      await tester.pumpAndSettle();
      expect(p.get<Object>("ask_gsv_mtk"), isFalse);
      expect(reachArgs(p)["ask_gsv_mtk"], isFalse);
      expect(find.text(tr("{n} of {total} ticked", {"n": 10, "total": 11})), findsOneWidget);
      // the request off: every row greyed, its tick kept, the group still open to read
      await p.set(askGsvPref, false);
      await tester.pumpAndSettle();
      expect(find.text(tr("Not used while the request above is off")), findsOneWidget);
      expect(find.descendant(of: group, matching: find.byType(PrefCheckbox)), findsNWidgets(11));
      for (final (id, _, _) in askGsvFamilies) {
        final row = find.byKey(ValueKey('ask_gsv_family_$id'));
        final box = tester.widget<Checkbox>(find.descendant(of: row, matching: find.byType(Checkbox)));
        expect(box.onChanged, isNull, reason: "$id greyed");
        expect(box.value, id != "mtk", reason: "$id keeps its tick");
      }
      final st = find.byKey(const ValueKey('ask_gsv_family_st'));
      await tester.ensureVisible(st);
      await tester.tap(st, warnIfMissed: false);
      await tester.pumpAndSettle();
      expect(p.get<Object>("ask_gsv_st"), isTrue, reason: "a greyed row takes no tap");
      // on again: the rows work again
      await p.set(askGsvPref, true);
      await tester.pumpAndSettle();
      expect(tester.widget<Checkbox>(find.descendant(of: st, matching: find.byType(Checkbox))).onChanged, isNotNull);
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox());
      await initPrefs({askGsvPref: true, ...allFamilies(true)});
    });
  }
}
