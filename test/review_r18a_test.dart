// Review round R18, reviewer A (UI and truthful text, English and Japanese). Real widgets over
// the fake Java side; one test per finding (R18-An), each failing on 2fd8344.
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/mock_guide.dart';
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart' show NtripProfileBar, ensureProfiles;
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
import 'package:bluetooth_gnss/settings_transfer.dart';
import 'package:bluetooth_gnss/status_logic.dart';
import 'package:bluetooth_gnss/text_fit.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';
import 'support/shot_helpers.dart';

const glo = "00:11:22:33:44:55";

/// The widget that shows [whole]: one Text, or a PhraseText of its pieces.
Finder shown(String whole) => find.byWidgetPredicate((w) => (w is Text && w.data == whole) || (w is PhraseText && w.parts.join() == whole));

List<RenderParagraph> paragraphs(WidgetTester tester, Finder f) =>
    tester.renderObjectList<RenderParagraph>(find.descendant(of: f, matching: find.byType(RichText), matchRoot: true)).toList();

/// Where the lines of the text under [title] start, as offsets into the whole text.
List<int> lineStarts(WidgetTester tester, Finder title) {
  final out = <int>[];
  var at = 0;
  for (final p in paragraphs(tester, title)) {
    final s = p.text.toPlainText();
    final tp = TextPainter(text: p.text, textDirection: TextDirection.ltr, textScaler: p.textScaler)..layout(maxWidth: p.size.width);
    for (var i = 0; i < s.length; i++) {
      final start = tp.getLineBoundary(TextPosition(offset: i)).start;
      if (!out.contains(at + start)) {
        out.add(at + start);
      }
    }
    tp.dispose();
    at += s.length;
  }
  return out;
}

void expectPhraseBreaks(WidgetTester tester, List<String> phrases, {Finder? within}) {
  final whole = phrases.join();
  final f = within == null ? shown(whole) : find.descendant(of: within, matching: shown(whole));
  expect(f, findsWidgets, reason: "premise: \"$whole\" is on screen");
  final starts = lineStarts(tester, f.first);
  final ok = <int>{0};
  var at = 0;
  for (final ph in phrases) {
    ok.add(at);
    for (var i = 0; i < ph.length; i++) {
      if (ph[i] == " ") {
        ok.add(at + i + 1);
      }
    }
    at += ph.length;
  }
  expect(starts.where((s) => !ok.contains(s)), isEmpty,
      reason: "\"$whole\" breaks inside a phrase (line starts $starts, phrases start at $ok)");
}

void main() {
  Widget inApp(Widget home) => PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home));

  Future<FakePlatform> phone(WidgetTester tester, String lang, double text) async {
    final fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    final tmp = Directory.systemTemp.createTempSync("r18a");
    addTearDown(() => tmp.deleteSync(recursive: true));
    app.log_dir = tmp.path;
    const on = {
      "use_ntrip": true, "disable_ntrip": false, "ntrip_host": "caster.example.org", "ntrip_port": "2101",
      "ntrip_mountpoint": "TOKYO1", "ntrip_user": "me", "ntrip_pass": "secret", "log_bt_rx": true,
      "ntrip_gga": true, "ntrip_srv_on": true, "caster_on": true, "nmea_out_server": true,
    };
    await initPrefs({"target_bdaddr": glo, "source": "bt", prefAppLang: lang, ...expAllOn, ...on});
    await app.prefService.setDefaultValues(app.appDefaults);
    for (final k in [profilesKey, activeKey, "app_theme", "rec_space_mb", "ref_lat_lon"]) {
      await app.prefService.remove(k);
    }
    await app.prefService.setDefaultValues(app.appDefaults);
    await ensureProfiles(app.prefService);
    addTearDown(() async {
      for (final k in [...expAllOn.keys, ...on.keys, profilesKey, activeKey]) {
        await app.prefService.remove(k);
      }
    });
    await setAppLang(lang);
    addTearDown(() => setAppLang(langEn));
    tester.view.physicalSize = const Size(360, 640);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    tester.platformDispatcher.textScaleFactorTestValue = text;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    addTearDown(() => connectState.value = ConnectState.Loading);
    return fp;
  }

  Future<void> settings(WidgetTester tester) async {
    await tester.pumpWidget(inApp(const Scaffold(body: SettingsScreen())));
    await settleIo(tester, 6);
  }

  Future<void> leave(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
  }

  // R18-A1: a DropdownButton gives each choice one 48 px row, in the button and in the open
  // list. R17-A2 shrank two long choices; every other dropdown still wrapped a long choice
  // into a second line the row cut at 360 px with text 1.5: "Automatic (phone language)",
  // "Automatic (2.0, else 1.0)" (the default NTRIP version), "1000 MB, then a new file",
  // "DGNSS, RTK float or RTK fixed" and their Japanese texts. Every choice goes through
  // choiceText now.
  test('R18-A1: every dropdown choice in lib/ is a choiceText', () {
    final bad = <String>[];
    for (final f in Directory("lib").listSync().whereType<File>().where((f) => f.path.endsWith(".dart"))) {
      // without block comments (an old commented-out picker in settings_screen.dart)
      final lines = f.readAsStringSync().replaceAllMapped(RegExp(r"/\*.*?\*/", dotAll: true), (m) => "\n" * "\n".allMatches(m[0]!).length).split("\n");
      for (final (i, l) in lines.indexed) {
        final code = l.trimLeft();
        if (code.startsWith("//") || !code.contains("DropdownMenuItem(")) {
          continue;
        }
        // the item and its child are on one line or the child is on the next lines
        final item = [l, ...lines.skip(i + 1).take(3)].join(" ");
        if (!item.contains("child: choiceText(")) {
          bad.add("${f.path}:${i + 1}");
        }
      }
    }
    expect(bad, isEmpty, reason: "a plain Text wraps into a second line that the 48 px row cuts");
  });

  for (final lang in const [langEn, langJa]) {
    testWidgets('R18-A1 $lang: every Settings dropdown shows each choice on one line (360 px, text 1.5)', (tester) async {
      await phone(tester, lang, 1.5);
      await app.prefService.set("corr_src", "ntrip");
      await settings(tester);
      final view = find.byType(Scrollable).first;
      final two = <String>{};
      var seen = 0;
      for (var i = 0; i < 400; i++) {
        for (final e in find.byWidgetPredicate((w) => w is DropdownButton, skipOffstage: false).evaluate()) {
          final hint = (e.widget as DropdownButton).hint;
          void visit(Element c) {
            if (identical(c.widget, hint)) {
              return; // the row's title: shown only without a value, never the case here
            }
            final ro = c.renderObject;
            if (c.widget is RichText && ro is RenderParagraph && ro.hasSize) {
              seen++;
              final tp = TextPainter(text: ro.text, textDirection: TextDirection.ltr, textScaler: ro.textScaler)
                ..layout(maxWidth: ro.size.width + 0.5);
              if (tp.computeLineMetrics().length > 1) {
                two.add(ro.text.toPlainText());
              }
              tp.dispose();
            }
            c.visitChildren(visit);
          }

          expect((e.widget as DropdownButton).value, isNotNull, reason: "premise: the dropdown shows a choice, not its hint");
          e.visitChildren(visit);
        }
        final p = tester.state<ScrollableState>(view).position;
        if (p.pixels >= p.maxScrollExtent - 0.5) {
          break;
        }
        p.jumpTo((p.pixels + 200).clamp(0, p.maxScrollExtent));
        await tester.pump();
      }
      expect(seen, greaterThan(60), reason: "premise: the dropdowns of the whole page were read");
      expect(two, isEmpty, reason: "these choices take two lines in a one-line row");
      expect(tester.takeException(), isNull);
      await leave(tester);
    });
  }

  group('connected', () {
    late FakePlatform fp;
    Future<void> start(WidgetTester tester, String lang, {Size size = const Size(412, 6000)}) async {
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      lastEnd.value = ("", 0);
      granted_perm = false;
      mockStatusReset();
      sessionReceiverName.value = "";
      sessionSeen = false;
      fp = FakePlatform()..install();
      addTearDown(fp.uninstall);
      fp.bdMap = {glo: "Garmin GLO 2"};
      await initPrefs({"target_bdaddr": glo, "source": "bt", prefAppLang: lang});
      for (final k in const ["log_bt_rx", "use_ntrip", "time_ref", "coord_format", "len_unit"]) {
        await app.prefService.remove(k);
      }
      await setAppLang(lang);
      addTearDown(() => setAppLang(langEn));
      tester.view.physicalSize = size;
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
    }

    Future<void> tick(WidgetTester tester) async {
      await checkConnectState();
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
    }

    Future<void> send(WidgetTester tester, Map<String, Object?> e) async {
      fp.send(e);
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
    }

    Future<void> done(WidgetTester tester) async {
      fp.btConnected = false;
      isBtConnected.value = false;
      mapExternalDevPos.value = null;
      mapExternalDevPosOri.value = null;
      posBySys.value = const {};
      await tester.pumpWidget(const SizedBox());
    }

    String texts(Finder within) => find
        .descendant(of: within, matching: find.byType(RichText))
        .evaluate()
        .map((e) => (e.widget as RichText).text.toPlainText())
        .join("\n");

    // R18-A2: the rollover note said "Where this app sends or records the receiver's time, it
    // uses the corrected date". The service corrects the time of the Location, the CSV / GPX /
    // GeoJSON / KML rows and the datum epoch (setMock: gnss_ts), but the receiver's own
    // sentences go out and are recorded as they came, with the old date: the NMEA output
    // (on_bt_rx), the raw and the NMEA recordings. The note names both sides now.
    for (final lang in const [langEn, langJa]) {
      testWidgets('R18-A2 $lang: the rollover note says what keeps the receiver\'s own date', (tester) async {
        await start(tester, lang);
        final java = JavaSide();
        final trueMs = DateTime.utc(2026, 12, 9, 8, 12, 40).millisecondsSinceEpoch;
        final now = DateTime.now().millisecondsSinceEpoch;
        fp.btConnected = true;
        await tester.pumpWidget(const app.App());
        await tick(tester);
        await send(tester, java.event(100, trueMs - gpsEraMs, now)..addAll({"gnss_week_rollover": 1, "mock_location_gnss_ts": trueMs}));
        await tick(tester);
        final note = find.byKey(const ValueKey("week_rollover_note"));
        expect(note, findsOneWidget, reason: "premise: the note is shown");
        final s = texts(note);
        await done(tester);
        expect(s, isNot(contains(lang == langEn ? "sends or records the receiver's time" : "送信または記録するとき")),
            reason: "the raw and NMEA recordings and the NMEA output keep the receiver's date");
        expect(s, contains("NMEA"), reason: "the note does not say that the receiver's own sentences keep its date");
        for (final kind in const ["CSV", "GPX", "GeoJSON", "KML"]) {
          expect(s, contains(kind), reason: "the note does not name the recordings that carry the corrected date");
        }
      });
    }

    // R18-A3: under "Sent to Android" the row for mock_location_base_ts was labelled "Receiver
    // time". The service fills it with the phone's clock while "Time from the phone's clock"
    // is on (the default; setMock: mock_base_ts = use_system_time ? system_ts : gnss_ts): a
    // receiver with a wrong date showed today's date as its own time.
    testWidgets('R18-A3: the time the offset is added to is not called the receiver\'s time', (tester) async {
      await start(tester, langEn);
      final java = JavaSide();
      final now = DateTime.now().millisecondsSinceEpoch;
      final rxMs = now - 3 * 3600 * 1000;
      fp.btConnected = true;
      await tester.pumpWidget(const app.App());
      await tick(tester);
      final e = java.event(100, rxMs, now);
      expect(e["mock_location_timestamp_use_system_time"], isTrue, reason: "premise: the default, the phone's clock");
      expect(e["mock_location_base_ts"], now, reason: "premise: the service then puts the phone's clock there");
      await send(tester, e);
      await expandAll(tester);
      await send(tester, java.event(101, rxMs + 1000, now + 1000));
      final label = find.text("Receiver time");
      final renamed = find.text("Time before the offset");
      final l = label.evaluate().length, r = renamed.evaluate().length;
      await done(tester);
      expect(l, 0, reason: "the phone's clock is shown as \"Receiver time\"");
      expect(r, 1);
    });

    // R18-A4: the state the screen shows all day, "アプリに位置情報を送信中", broke as
    // "...を送" over "信中" at 360 px with the default text size.
    testWidgets('R18-A4: the sending headline breaks between phrases (JA, 360 px, text 1.0)', (tester) async {
      await start(tester, langJa, size: const Size(360, 6000));
      final java = JavaSide();
      final now = DateTime.now().millisecondsSinceEpoch;
      fp.btConnected = true;
      await tester.pumpWidget(const app.App());
      await tick(tester);
      await send(tester, java.event(100, now, now));
      await tick(tester);
      expectPhraseBreaks(tester, const ["アプリに", "位置情報を", "送信中"]);
      await done(tester);
    });
  });

  // R18-A4: Japanese titles that broke inside a word or before one last character at 360 px
  // with the DEFAULT text size ("接続中は画面をオンのままにす" over "る", "...のログを保" over
  // "存", "...の補正情" over "報"): the R16-A1 / R17-A5 rule, which those rounds checked only
  // at text 1.5.
  testWidgets('R18-A4: Settings row titles break between phrases (JA, 360 px, text 1.0)', (tester) async {
    await phone(tester, langJa, 1.0);
    await settings(tester);
    for (final phrases in const [
      ["接続中は", "画面を", "オンのままにする"],
      ["位置と受信機の", "データの", "ログを保存"],
      ["ネットワーク上の", "他の端末を", "許可"],
      ["USB ", "シリアル", "無線機からの", "補正情報"],
      ["NTRIP ", "サーバーと", "ローカル", "キャスター"],
      ["NMEA を", "送らない ", "u-blox ", "受信機"],
    ]) {
      await scrollTo(tester, shown(phrases.join()));
      expectPhraseBreaks(tester, phrases);
    }
    // the Rename dialog of a corrections profile
    final rename = find.descendant(of: find.byType(NtripProfileBar), matching: find.widgetWithText(OutlinedButton, tr("Rename")));
    await scrollTo(tester, rename);
    await tester.ensureVisible(rename.first);
    await tester.tap(rename.first);
    await settleIo(tester, 6);
    expect(find.byType(AlertDialog), findsOneWidget, reason: "premise: the Rename dialog is open");
    expectPhraseBreaks(tester, const ["プロファイル", "名を", "変更"], within: find.byType(AlertDialog));
    expect(tester.takeException(), isNull);
    await leave(tester);
  });

  testWidgets('R18-A4: the import question breaks between phrases (JA, 360 px, text 1.0)', (tester) async {
    await phone(tester, langJa, 1.0);
    final file = jsonEncode({
      "app": settingsFileApp,
      "kind": settingsFileKind,
      "version": settingsFileVersion,
      "private_included": false,
      "settings": {"speed_unit": "kmh"},
    });
    await tester.pumpWidget(inApp(Scaffold(
        body: Builder(
            builder: (c) => TextButton(
                onPressed: () => offerSettings(c, app.prefService, settingsImport(file), source: "file"), child: const Text("open"))))));
    await tester.tap(find.text("open"));
    await tester.pumpAndSettle();
    expect(find.byType(AlertDialog), findsOneWidget, reason: "premise: the confirmation is open");
    expectPhraseBreaks(tester, const ["これらの", "設定を", "読み込みますか?"], within: find.byType(AlertDialog));
    await leave(tester);
  });

  testWidgets('R18-A4: the guide\'s first step title breaks between phrases (JA, 360 px, text 1.0)', (tester) async {
    await phone(tester, langJa, 1.0);
    connectState.value = ConnectState.ReadyToConnect;
    await tester.pumpWidget(inApp(const MockGuideScreen()));
    await tester.pump(const Duration(milliseconds: 300));
    expectPhraseBreaks(tester, const ["1. 開発者向けオプションを", "有効にする"]);
    await leave(tester);
  });

  // each new entry joins to its translation, or trPhrases falls back to the whole text
  test('R18-A4: the new phrase lists join to their Japanese texts', () {
    for (final en in const [
      "Keep the screen on while connected", "Save a log of positions and receiver data", "Allow other devices on the network",
      "Corrections from a USB serial radio", "NTRIP server and local caster", "u-blox receivers without NMEA", "Rename profile",
      "Import these settings?", "Sending location to your apps", "Unlock Developer options",
    ]) {
      expect(jaPhrases[en]?.join(), jaText[en], reason: en);
    }
  });
}
