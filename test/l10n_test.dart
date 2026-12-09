// WP10 language and access: the Japanese table is complete and keeps every placeholder, no
// user-visible English is left outside tr(), the trace stays English ASCII in Japanese, the
// language switches live, and TalkBack gets one sentence for each drawing and grouped row.
import 'dart:io';

import 'package:bluetooth_gnss/a11y_text.dart';
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/const.dart';
import 'package:bluetooth_gnss/gnss_view.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/oem_guides.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';
import 'support/l10n_scan.dart';

/// Every tr("...") key in lib/, with adjacent literals joined and escapes decoded.
Map<String, String> trKeys() {
  final out = <String, String>{};
  for (final f in Directory("lib").listSync(recursive: true).whereType<File>()) {
    if (!f.path.endsWith(".dart") || f.path.contains("/src/rust/")) {
      continue;
    }
    final s = f.readAsStringSync();
    for (final m in RegExp(r'(?<![A-Za-z0-9_.])(?:tr|toastTr)\(\s*').allMatches(s)) {
      var i = m.end;
      if (i >= s.length || (s[i] != '"' && s[i] != "'")) {
        continue;
      }
      final b = StringBuffer();
      while (true) {
        final (v, end) = _readLiteral(s, i);
        b.write(v);
        var j = end;
        while (j < s.length && " \n\t".contains(s[j])) {
          j++;
        }
        if (j < s.length && (s[j] == '"' || s[j] == "'")) {
          i = j;
          continue;
        }
        break;
      }
      out[b.toString()] = f.path;
    }
  }
  return out;
}

(String, int) _readLiteral(String s, int i) {
  final q = s[i];
  i++;
  final b = StringBuffer();
  while (s[i] != q) {
    if (s[i] == r'\') {
      final n = s[i + 1];
      if (n == 'u') {
        b.writeCharCode(int.parse(s.substring(i + 2, i + 6), radix: 16));
        i += 6;
        continue;
      }
      b.write(n == 'n' ? '\n' : n);
      i += 2;
      continue;
    }
    b.write(s[i]);
    i++;
  }
  return (b.toString(), i + 1);
}

/// Placeholders a Japanese text may leave out: English plural endings ("file{s}").
bool _pluralOnly(String name) => RegExp(r'^s\d*$').hasMatch(name);

void main() {
  tearDown(() {
    langPref.value = langAuto;
    langActive.value = langEn;
  });

  test('every tr() key has Japanese, with the same placeholders', () {
    final keys = trKeys();
    expect(keys.length, greaterThan(800));
    final missing = [for (final k in keys.keys) if (!jaText.containsKey(k)) "${keys[k]}: $k"];
    expect(missing, isEmpty, reason: "add these to lib/l10n_ja.dart");
    for (final e in jaText.entries) {
      final en = placeholders(e.key).toSet(), ja = placeholders(e.value).toSet();
      expect(ja.difference(en), isEmpty, reason: "Japanese has a placeholder English lacks: ${e.key}");
      expect(en.difference(ja).where((n) => !_pluralOnly(n)), isEmpty, reason: "Japanese drops a placeholder: ${e.key}");
      expect(e.value.trim(), isNotEmpty, reason: e.key);
    }
  });

  test('texts made elsewhere are in the table, and Java shows the same words', () {
    for (final k in jaFromElsewhere) {
      expect(jaText.containsKey(k), isTrue, reason: k);
      expect(placeholders(k), isNotEmpty, reason: "an exact text needs no pattern: $k");
    }
    final java = File("android/app/src/main/java/com/clearevo/libbluetooth_gnss_service/ui_text_ja.java").readAsStringSync();
    String unq(String s) => s.replaceAll(r'\"', '"').replaceAll(r'\n', '\n').replaceAll(r'\\', r'\');
    final pairs = RegExp(r'\{"((?:[^"\\]|\\.)*)", "((?:[^"\\]|\\.)*)"\},').allMatches(java).toList();
    expect(pairs.length, greaterThan(80));
    for (final m in pairs) {
      final en = unq(m.group(1)!), ja = unq(m.group(2)!);
      expect(jaText[en], ja, reason: "Java and Dart differ for: $en");
    }
  });

  test('no user-visible English literal outside tr()', () {
    // Text("..."), tooltip:, labelText:, hintText:, helperText:, label:, semanticLabel:, content:
    final re = RegExp(r'''(?:\bText\(|tooltip:\s*|labelText:\s*|hintText:\s*|helperText:\s*|\blabel:\s*|semanticLabel:\s*|semanticsLabel:\s*|content:\s*|message:\s*)\s*(?:const\s+)?["']([^"']*[A-Za-z]{3,}[^"']*)["']''');
    const allowed = {
      'Bluetooth GNSS', // the app's name
      'Translations are machine-assisted - corrections welcome.', // shown in both languages on purpose
      'ntrip://user@host:2101/STREAM', // a URL form
      'mph', // a unit
      'https://', // a URL form
    };
    final found = <String>[];
    for (final f in Directory("lib").listSync(recursive: true).whereType<File>()) {
      if (!f.path.endsWith(".dart") || f.path.contains("/src/rust/") || f.path.endsWith("main_batray.dart")) {
        continue;
      }
      final lines = f.readAsLinesSync();
      for (var i = 0; i < lines.length; i++) {
        for (final m in re.allMatches(lines[i])) {
          final lit = m.group(1)!;
          // texts built only from values ("$n. ${r.title}") carry no English words of their own
          final words = lit.replaceAll(RegExp(r'\$\{[^}]*\}|\$[A-Za-z_]\w*'), '');
          if (!RegExp(r'[A-Za-z]{3,}').hasMatch(words) || allowed.contains(lit)) {
            continue;
          }
          found.add("${f.path}:${i + 1}: $lit");
        }
      }
    }
    expect(found, isEmpty);
    // R3-A1: the same question asked of the source's structure, not of one line: literals inside
    // interpolations, after `? :`, on continuation lines, in tr() arguments, beside a tr() text
    // and passed to a function that elsewhere takes a tr() text (test/support/l10n_scan.dart)
    final seen = [for (final v in visibleLiteralsOutsideTr()) if (!allowed.contains(v.text)) "$v"];
    expect(seen, isEmpty, reason: "wrap these in tr() and add them to lib/l10n_ja.dart");
  });

  test('the choice resolves: automatic follows the phone, else English', () {
    expect(resolveLang(langAuto, ["ja"]), langJa);
    expect(resolveLang(langAuto, ["de", "ja"]), langJa);
    expect(resolveLang(langAuto, ["en", "ja"]), langEn);
    expect(resolveLang(langAuto, ["fr"]), langEn);
    expect(resolveLang(langAuto, []), langEn);
    expect(resolveLang(langEn, ["ja"]), langEn);
    expect(resolveLang(langJa, ["en"]), langJa);
    expect(resolveLang("xx", ["ja"]), langJa); // an unknown stored value is automatic
    expect(langPrefOf("ja"), langJa);
    expect(langPrefOf(3), langAuto);
    expect(langPrefOf(null), langAuto);
  });

  test('keep the screen on: on while connected unless turned off (the old behaviour is the default)', () {
    expect(screenOnWanted(true, null), isTrue);
    expect(screenOnWanted(true, true), isTrue);
    expect(screenOnWanted(true, false), isFalse);
    expect(screenOnWanted(false, true), isFalse);
    expect(screenOnWanted(false, null), isFalse);
    expect(app.appDefaults[prefKeepScreenOn], isTrue);
    expect(app.appDefaults[prefAppLang], langAuto);
  });

  test('tr: English as written, Japanese from the table, a missing key stays English', () {
    expect(trIn(langEn, "Connect to {name}", {"name": "GLO"}), "Connect to GLO");
    expect(trIn(langJa, "Connect to {name}", {"name": "GLO"}), "GLO に接続");
    expect(trIn(langJa, "Not in the table {x}", {"x": 1}), "Not in the table 1");
    expect(trIn(langJa, "Disconnect"), "切断");
  });

  test('trFrom: the state and the service stay English, the screen shows Japanese', () {
    expect(trFromIn(langEn, "OK - location sent 0.4 s ago"), "OK - location sent 0.4 s ago");
    expect(trFromIn(langJa, "$okMark - location sent 0.4 s ago"), "OK - 0.4 秒前に位置を送信");
    expect(trFromIn(langJa, "$errorMark - location sent 3.2 s ago (expired)"), "未送信 - 位置の送信は 3.2 秒前 (期限切れ)");
    expect(trFromIn(langJa, "Lost the connection to Garmin GLO 2. Is it still switched on and in range?"),
        "Garmin GLO 2 との接続が切れました。電源が入っていて、通信できる範囲にありますか?");
    // the receiver's label inside a sentence is translated one level
    expect(trFromIn(langJa, "Could not reach your receiver. Is it plugged in?"), "受信機 に接続できませんでした。接続されていますか?");
    expect(trFromIn(langJa, "Receiver link lost"), "受信機の接続切れ");
    expect(trFromIn(langJa, "Accuracy worse than 0.05 m"), "精度が 0.05 m より悪い");
    expect(trFromIn(langJa, loadingSelectedDevice), "選択したデバイスを読み込み中...");
    expect(trFromIn(langJa, waitingDev), "データなし");
    for (final sdk in [26, 29, 31, 36]) {
      expect(trFromIn(langJa, mockWhere(sdk)), isNot(mockWhere(sdk)), reason: "sdk $sdk");
      expect(trFromIn(langJa, mockWhere(sdk)), contains("仮の現在地情報アプリを選択"));
    }
    expect(trFromIn(langJa, "something the table does not know"), "something the table does not know");
  });

  test('menu names are AOSP Japanese only where checked', () {
    langActive.value = langJa;
    expect(menuName("Developer options"), "開発者向けオプション");
    expect(menuName("Build number"), "ビルド番号");
    expect(menuName("Software information"), "Software information"); // a skin's label: not checked
    expect(menuNameKnown("Select mock location app"), isTrue);
    expect(menuNameKnown("Additional settings"), isFalse);
    // the bundled Japanese line for stock phones uses the same words
    for (final w in ["設定", "デバイス情報", "ビルド番号", "システム", "開発者向けオプション", "仮の現在地情報アプリを選択"]) {
      expect(oemGuides.firstWhere((g) => g.id == "sony").ja, contains(w));
    }
    langActive.value = langEn;
    expect(menuName("Developer options"), "Developer options");
  });

  test('TalkBack summaries: signal bars and sky plot as one sentence', () {
    const sats = [Sat("GP", 3, 40, 120, 44.6, true), Sat("GP", 7, 10, 300, 31, false), Sat("GL", 70, null, null, null, false)];
    expect(signalSummary(sats), "Signal levels: 1 of 3 satellites used in the fix, strongest 45 dB-Hz.");
    expect(signalSummary(const []), "Signal levels: no satellites yet.");
    expect(signalSummary(const [Sat("GP", 3, 40, 120, null, false)]), "Signal levels: 0 of 1 satellites used in the fix, no signal measured.");
    expect(skySummary(sats), "Sky view, north up: 2 satellites placed, 1 used in the fix.");
    expect(skySummary(const [Sat("GL", 70, null, null, 20, true)]), "Sky view: no satellite positions yet.");
    expect(checkRowSpoken(2, "Bluetooth on", "to do", "Turn on Bluetooth."), "Step 2: Bluetooth on, to do. Turn on Bluetooth.");
    langActive.value = langJa;
    expect(signalSummary(sats), "信号レベル: 3 機中 1 機を測位に使用、最大 45 dB-Hz。");
    expect(checkRowSpoken(1, "権限", "未完了", ""), "手順 1: 権限、未完了。");
  });

  testWidgets('drawings read as one node each, in both looks; Material guidelines pass', (tester) async {
    final handle = tester.ensureSemantics();
    const sats = [Sat("GP", 3, 40, 120, 44, true), Sat("GA", 11, 60, 30, 38, false)];
    for (final look in ["navy", "light"]) {
      await tester.pumpWidget(MaterialApp(
          theme: themeFor(look),
          home: Scaffold(body: ListView(children: const [SignalBars(sats), SkyPlot(sats)]))));
      expect(find.bySemanticsLabel(signalSummary(sats)), findsOneWidget);
      expect(find.bySemanticsLabel(skySummary(sats)), findsOneWidget);
      expect(find.bySemanticsLabel(RegExp(r'^GPS 3')), findsNothing, reason: "no node per bar or dot");
      await expectLater(tester, meetsGuideline(textContrastGuideline));
    }
    handle.dispose();
  });

  testWidgets('the language switches live, Japanese text and Material words, back to English', (tester) async {
    final fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({});
    final handle = tester.ensureSemantics();
    tester.view.physicalSize = const Size(1080, 2340);
    tester.view.devicePixelRatio = 2.625;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(const app.App());
    await checkConnectState();
    await tester.pump(const Duration(milliseconds: 300));
    expect(find.text("Setup"), findsOneWidget);
    await setAppLang(langJa);
    await tester.pump();
    expect(find.text("セットアップ"), findsOneWidget);
    expect(find.text("Setup"), findsNothing);
    expect(fp.appLang, langJa, reason: "the service words notifications the same way");
    final ctx = tester.element(find.text("セットアップ"));
    expect(MaterialLocalizations.of(ctx).backButtonTooltip, "戻る");
    for (final look in ["navy", "light"]) {
      app.themeId.value = look;
      await tester.pump();
      await expectLater(tester, meetsGuideline(androidTapTargetGuideline));
      await expectLater(tester, meetsGuideline(labeledTapTargetGuideline));
      await expectLater(tester, meetsGuideline(textContrastGuideline));
    }
    app.themeId.value = "navy";
    await setAppLang(langEn);
    await tester.pump();
    expect(find.text("Setup"), findsOneWidget);
    handle.dispose();
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('with Japanese chosen the trace and the Log stay English ASCII', (tester) async {
    final fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    final tmp = Directory.systemTemp.createTempSync("btgnss_l10n");
    addTearDown(() => tmp.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/app_trace.txt")..writeAsStringSync("");
    await initPrefs({});
    fp.permissionsMissing = ["android.permission.BLUETOOTH_CONNECT"];
    fp.mockApp = false;
    await setAppLang(langJa);
    await tester.pumpWidget(const app.App());
    for (var i = 0; i < 3; i++) {
      await checkConnectState();
      await tester.pump(const Duration(milliseconds: 300));
    }
    fp.permissionsMissing = [];
    fp.mockApp = true;
    fp.btConnected = true;
    await app.prefService.set("app_font", "plex"); // a settings change is logged
    for (var i = 0; i < 3; i++) {
      await checkConnectState();
      await tester.pump(const Duration(milliseconds: 300));
    }
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.send(JavaSide().event(100, now, now));
    await tester.pump(const Duration(milliseconds: 300));
    final trace = fp.traceFile!.readAsStringSync();
    expect(trace, isNotEmpty);
    final bad = [for (final l in trace.split("\n")) if (l.runes.any((r) => r > 126)) l];
    expect(bad, isEmpty, reason: "the trace is English ASCII in every language");
    expect(find.textContaining("受信機"), findsWidgets, reason: "the screen itself is Japanese");
    fp.btConnected = false;
    await tester.pumpWidget(const SizedBox());
  });
}
