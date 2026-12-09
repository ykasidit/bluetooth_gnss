// Review round R13, reviewer A (layout and truthful text for a road-trip user, English and
// Japanese). Real widgets over the fake Java side at 360x640 with large text; one test per
// finding (R13-An), each failing on 3c6818b. The test font makes every glyph a square, so a
// width test is stricter than a phone.
import 'dart:convert';
import 'dart:io';
import 'dart:math';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/experimental.dart';
import 'package:bluetooth_gnss/gnss_view.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_base.dart';
import 'package:bluetooth_gnss/ntrip_logic.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart';
import 'package:bluetooth_gnss/receiver_picker.dart';
import 'package:bluetooth_gnss/recording_view.dart';
import 'package:bluetooth_gnss/rtk_diag.dart';
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
import 'package:bluetooth_gnss/settings_transfer.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';
import 'support/rec_menu.dart';
import 'support/shot_helpers.dart';

const glo = "00:11:22:33:44:55";

/// A paragraph that does not show its whole text (an ellipsis or a cut line).
bool isCut(RenderParagraph p) {
  if (p.didExceedMaxLines) return true;
  if (p.overflow != TextOverflow.ellipsis && p.softWrap) return false;
  final tp = TextPainter(text: p.text, textDirection: TextDirection.ltr, textScaler: p.textScaler, maxLines: 1)..layout();
  final cut = tp.width > p.size.width + 0.5 && p.size.height < tp.height * 1.5;
  tp.dispose();
  return cut;
}

/// How much smaller than its text size a widget is drawn (1 = as set; a FittedBox above it).
double shownScale(WidgetTester tester, Finder f) {
  final m = tester.renderObject(f).getTransformTo(null);
  return min(m.storage[0], m.storage[5]);
}

/// Characters on the last line of a paragraph (its whole text when it is one line).
int lastLineChars(RenderParagraph p) {
  final tp = TextPainter(text: p.text, textDirection: TextDirection.ltr, textScaler: p.textScaler)..layout(maxWidth: p.size.width);
  final n = p.text.toPlainText().length;
  final r = tp.getLineBoundary(TextPosition(offset: n - 1));
  tp.dispose();
  return r.end - r.start;
}

Iterable<RenderParagraph> paragraphsIn(WidgetTester tester, Finder of) =>
    tester.renderObjectList<RenderParagraph>(find.descendant(of: of, matching: find.byType(RichText)));

void main() {
  late FakePlatform fp;
  late Directory tmp;

  Future<void> start(WidgetTester tester, {required String lang, double text = 1.5, Size size = const Size(360, 640), Map<String, Object> prefs = const {}}) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    final dir = Directory.systemTemp.createTempSync("r13a");
    tmp = dir;
    addTearDown(() => dir.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/app_trace.txt")..writeAsStringSync("");
    app.log_dir = tmp.path;
    await initPrefs({"target_bdaddr": glo, "source": "bt", "len_unit": "metric", prefAppLang: lang, ...prefs});
    for (final k in expPrefKeys) {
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

  Future<void> end(WidgetTester tester) async {
    await setAppLang(langEn);
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
    connectState.value = ConnectState.Loading;
  }

  // R13-A1: the receiver picker's four source choices were one SegmentedButton row whose labels
  // were scaled down to fit: at 360 px with text 1.3 "Network BETA" and "Serial port BETA" were
  // a few pixels high (smaller still in Japanese).
  for (final lang in const [langEn, langJa]) {
    testWidgets('R13-A1 $lang: the picker\'s source choices keep their text size at 360 px, text 1.3', (tester) async {
      await start(tester, lang: lang, text: 1.3);
      await tester.pumpWidget(inApp(const Scaffold(body: ReceiverPicker())));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      for (final id in sourceIds) {
        final label = find.text(sourceLabels[id]!);
        expect(label, findsOneWidget, reason: id);
        expect(shownScale(tester, label), greaterThan(0.99), reason: "${sourceLabels[id]} is drawn at its text size, not shrunk");
        expect(isCut(tester.renderObject<RenderParagraph>(label)), isFalse, reason: "${sourceLabels[id]} is whole");
        final r = tester.getRect(label);
        expect(r.left >= 0 && r.right <= 360, isTrue, reason: "${sourceLabels[id]} is on the screen: $r");
      }
      for (final beta in find.text(tr("BETA")).evaluate()) {
        final m = beta.renderObject!.getTransformTo(null);
        expect(m.storage[0], greaterThan(0.99), reason: "the BETA tag is not shrunk further");
      }
      expect(tester.takeException(), isNull);
      // an experimental source that is off cannot be chosen; Bluetooth can
      expect(find.byKey(const ValueKey("exp_sources_off")), findsOneWidget);
      await end(tester);
    });
  }

  testWidgets('R13-A1: a source that is on is chosen by a tap on its name', (tester) async {
    await start(tester, lang: langEn, text: 1.3, prefs: expAllOn);
    await tester.pumpWidget(inApp(const Scaffold(body: ReceiverPicker())));
    await tester.pump();
    await tester.tap(find.text("Serial port"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    expect(find.byType(SerialPicker), findsOneWidget);
    await tester.tap(find.text("Network"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    expect(find.byType(TcpPicker), findsOneWidget);
    await tester.tap(find.text("Bluetooth"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    expect(find.text("Garmin GLO 2"), findsOneWidget);
    await end(tester);
  });

  // R13-A2: a Settings section heading was one line ending in "...": "Experimental featu...".
  for (final lang in const [langEn, langJa]) {
    testWidgets('R13-A2 $lang: every Settings section heading is whole at 360 px, text 1.5', (tester) async {
      await start(tester, lang: lang);
      await tester.pumpWidget(inApp(Scaffold(appBar: AppBar(title: Text(tr("Settings"))), body: const SettingsScreen())));
      await tester.pump();
      final list = find.descendant(of: find.byType(SettingsScreen), matching: find.byType(Scrollable)).first;
      var seen = 0;
      final names = <String>{};
      final pos = tester.state<ScrollableState>(list).position;
      for (var i = 0; i < 400; i++) {
        for (final e in find.byType(PrefTitle).evaluate()) {
          final ps = paragraphsIn(tester, find.byWidget(e.widget)).toList();
          final text = ps.map((p) => p.text.toPlainText()).join();
          if (!names.add(text)) continue;
          seen++;
          for (final p in ps) {
            expect(isCut(p), isFalse, reason: "heading \"$text\" is cut");
          }
        }
        if (pos.pixels >= pos.maxScrollExtent - 0.5) break;
        pos.jumpTo(min(pos.pixels + 200, pos.maxScrollExtent));
        await tester.pump();
      }
      expect(seen, greaterThanOrEqualTo(10), reason: "$names");
      expect(names, contains(tr("Experimental features")));
      await end(tester);
    });
  }

  Future<void> recordedFiles(WidgetTester tester) async {
    const now = "2026-12-08_00-52-05", old = "2026-12-07_17-03-02";
    File("${tmp.path}/${now}_location.csv").writeAsStringSync("x\n");
    File("${tmp.path}/${now}_rx.txt").writeAsBytesSync(List.filled(9200, 36));
    File("${tmp.path}/${old}_North field_location.csv").writeAsStringSync("x\n");
    await tester.pumpWidget(inApp(const RecordedFilesScreen()));
    await pumpUntilFound(tester, find.byKey(const ValueKey("rec_menu_${now}_rx.txt")));
    await settleIo(tester, 2);
  }

  // R13-A3: the Recorded files page's title was cut ("記録したファ…") at text 1.5.
  for (final lang in const [langEn, langJa]) {
    testWidgets('R13-A3 $lang: the Recorded files title is whole at 360 px, text 1.5', (tester) async {
      await start(tester, lang: lang);
      await recordedFiles(tester);
      final title = find.descendant(of: find.byType(AppBar), matching: find.byWidgetPredicate((w) => w is Semantics && w.properties.header == true));
      final ps = paragraphsIn(tester, find.byType(AppBar)).where((p) => tr("Recorded files").contains(p.text.toPlainText()) && p.text.toPlainText().isNotEmpty).toList();
      expect(ps.map((p) => p.text.toPlainText()).join(), tr("Recorded files"), reason: "$title");
      for (final p in ps) {
        expect(isCut(p), isFalse, reason: "\"${p.text.toPlainText()}\" is cut");
        expect(min(p.getTransformTo(null).storage[0], p.getTransformTo(null).storage[5]), greaterThan(0.6), reason: "readable, not shrunk to a few px");
        if (ps.length == 1 && p.size.height > 60) expect(lastLineChars(p), greaterThan(1));
      }
      expect(tester.takeException(), isNull);
      await end(tester);
    });
  }

  // R13-A4: a recorded file's name was scaled down to one line: a renamed recording's name was
  // a few pixels high at text 1.5.
  testWidgets('R13-A4: a recorded file\'s name keeps its text size and is whole at 360 px, text 1.5', (tester) async {
    await start(tester, lang: langEn);
    await recordedFiles(tester);
    for (final name in const ["2026-12-08_00-52-05_rx.txt", "2026-12-07_17-03-02_North field_location.csv"]) {
      final f = find.text(name);
      await scrollTo(tester, f);
      expect(f, findsOneWidget);
      expect(shownScale(tester, f), greaterThan(0.99), reason: "$name is drawn at its text size");
      expect(isCut(tester.renderObject<RenderParagraph>(f)), isFalse, reason: "$name is whole");
      final r = tester.getRect(f);
      expect(r.left >= 0 && r.right <= 360, isTrue, reason: "$name is on the screen: $r");
    }
    expect(tester.takeException(), isNull);
    await end(tester);
  });

  // R13-A5: the custom tile source's second field had its label cut: "Credit shown on the ...".
  for (final lang in const [langEn, langJa]) {
    testWidgets('R13-A5 $lang: the credit field of "My own tile source" says what it is for, whole', (tester) async {
      await start(tester, lang: lang, text: 1.3);
      mapBaseLoad(app.prefService);
      await tester.pumpWidget(inApp(Scaffold(
          body: Builder(builder: (c) => TextButton(onPressed: () => editCustomSource(c, app.prefService), child: const Text("open"))))));
      await tester.tap(find.text("open"));
      await tester.pumpAndSettle();
      final label = find.text(tr("Credit shown on the map (the source's required attribution)"));
      expect(label, findsOneWidget);
      expect(isCut(tester.renderObject<RenderParagraph>(label)), isFalse);
      expect(shownScale(tester, label), greaterThan(0.7));
      expect(find.byKey(const ValueKey("map_custom_credit")), findsOneWidget);
      expect(tester.takeException(), isNull);
      await tester.tap(find.text(tr("Cancel")));
      await tester.pumpAndSettle();
      await end(tester);
    });
  }

  // R13-A6: the Japanese "Turn off all experimental features" button broke after any character
  // and left its last one alone on a line ("...オフにす / る").
  testWidgets('R13-A6 ja: the turn-off-all button never leaves one character alone on a line', (tester) async {
    for (final text in const [1.0, 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.8, 2.0]) {
      await start(tester, lang: langJa, text: text);
      await tester.pumpWidget(inApp(const Scaffold(body: SingleChildScrollView(child: ExperimentalSettings()))));
      await tester.pump();
      final b = find.byKey(const ValueKey("exp_off_all"));
      expect(b, findsOneWidget);
      final ps = paragraphsIn(tester, b).where((p) => p.text.toPlainText().trim().length > 1).toList();
      expect(ps.map((p) => p.text.toPlainText()).join(), tr("Turn off all experimental features"));
      for (final p in ps) {
        expect(isCut(p), isFalse, reason: "text $text");
        expect(lastLineChars(p), greaterThan(1), reason: "text $text: \"${p.text.toPlainText()}\" ends with one character alone on a line");
      }
      expect(tester.takeException(), isNull, reason: "text $text");
      await end(tester);
    }
  });

  // R13-A7: the import confirmation named each change by its stored key and value
  // ("reconnect_interval_secs: 15 -> 30"), in English whatever the language.
  for (final lang in const [langEn, langJa]) {
    testWidgets('R13-A7 $lang: the import confirmation names a change as Settings does', (tester) async {
      await start(tester, lang: lang, text: 1.3, prefs: {"speed_unit": "auto", "reconnect_interval_secs": 15, "ntrip_pass": "old", "mock_send": true, "disable_ntrip": true, "use_ntrip": false});
      final file = jsonEncode({
        "app": settingsFileApp,
        "kind": settingsFileKind,
        "version": settingsFileVersion,
        "private_included": true,
        "settings": {"speed_unit": "kmh", "reconnect_interval_secs": 30, "ntrip_pass": "NEW-PASS", "mock_send": false, "use_ntrip": true, "rec_gate_fix": "fixed", "alarm_nofix_s": 60},
      });
      await tester.pumpWidget(inApp(Scaffold(
          body: Builder(
              builder: (c) => TextButton(
                  onPressed: () => offerSettings(c, app.prefService, settingsImport(file), source: "file"), child: const Text("open"))))));
      await tester.tap(find.text("open"));
      await tester.pumpAndSettle();
      String shown(String key) => tester.widget<Text>(find.byKey(ValueKey("change_$key"))).data!;
      expect(shown("reconnect_interval_secs"), "${tr("Try again every")}: ${tr("{n} seconds", {"n": 15})} -> ${tr("{n} seconds", {"n": 30})}");
      expect(shown("speed_unit"), "${tr("Speed unit")}: ${tr("Automatic")} -> km/h");
      expect(shown("mock_send"), "${tr("Send positions to Android")}: ${tr("On")} -> ${tr("Off")}");
      expect(shown("use_ntrip"), "${tr("Use RTK corrections (NTRIP)")}: ${tr("Off")} -> ${tr("On")}");
      expect(shown("rec_gate_fix"), "${tr("Record only good positions")} > ${tr("Fix type at least")}: ${tr("Any fix")} -> ${tr("RTK fixed only")}");
      expect(shown("alarm_nofix_s"), endsWith("-> 1 min"));
      expect(shown("ntrip_pass"), "${tr("Corrections (RTK / NTRIP)")} > ${tr("Password")}: ${tr("(private value, not shown)")}");
      expect(find.textContaining("NEW-PASS"), findsNothing);
      for (final k in const ["reconnect_interval_secs", "speed_unit", "mock_send", "use_ntrip", "rec_gate_fix", "alarm_nofix_s", "ntrip_pass"]) {
        expect(find.textContaining(k), findsNothing, reason: "the stored key $k is not shown");
      }
      if (lang == langJa) {
        expect(shown("reconnect_interval_secs"), isNot(contains("Try again")), reason: "translated");
      }
      await tester.tap(find.text(tr("Cancel")));
      await tester.pumpAndSettle();
      await end(tester);
    });
  }

  // R13-A8: in the stream chooser's map a tapped stream stayed in the card under the map, with
  // its Choose button, after the search no longer listed it (its pin was gone).
  testWidgets('R13-A8: a picked stream the search no longer lists is not offered', (tester) async {
    await start(tester, lang: langEn, text: 1.0);
    mapBaseReset();
    StreamRow row(String m, double la, double lo, String c) => StreamRow(m, m, "RTCM 3.2", "", "GPS", "NET", c, la, lo, null);
    final rows = [row("BKK1", 13.75, 100.5, "THA"), row("CHIBA", 35.6, 140.1, "JPN")];
    String? got = "unset";
    await tester.pumpWidget(MaterialApp(
        home: Builder(
            builder: (c) => TextButton(onPressed: () async => got = await showStreamChooser(c, rows, ref: (13.7, 100.5)), child: const Text("open")))));
    await tester.tap(find.text("open"));
    await tester.pumpAndSettle();
    await tester.enterText(find.byKey(const ValueKey('stream_search')), 'tha');
    await tester.pump();
    await tester.tap(find.byKey(const ValueKey('stream_view_toggle')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    await tester.tap(find.byKey(const ValueKey("stream_pin_BKK1")));
    await tester.pump();
    expect(find.descendant(of: find.byKey(const ValueKey("stream_map_picked")), matching: find.text("BKK1")), findsOneWidget);
    await tester.enterText(find.byKey(const ValueKey('stream_search')), 'jpn');
    await tester.pump();
    expect(find.byKey(const ValueKey("stream_pin_BKK1")), findsNothing, reason: "premise: the search hides it");
    expect(find.byKey(const ValueKey("stream_map_picked")), findsNothing, reason: "a stream that is not listed is not offered");
    expect(find.byKey(const ValueKey("stream_map_choose")), findsNothing);
    // listed again: it is the picked one again
    await tester.enterText(find.byKey(const ValueKey('stream_search')), 'tha');
    await tester.pump();
    expect(find.descendant(of: find.byKey(const ValueKey("stream_map_picked")), matching: find.text("BKK1")), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey("stream_map_choose")));
    await tester.pumpAndSettle();
    expect(got, "BKK1");
    await end(tester);
  });

  // R13-A9: "Shared: 3 points in 1 segment" was said after the person closed Android's share
  // sheet without choosing an app.
  for (final answer in const ["dismissed", "success"]) {
    testWidgets('R13-A9: a share sheet that was $answer ${answer == "success" ? "says" : "does not say"} Shared', (tester) async {
      await start(tester, lang: langEn, text: 1.0);
      const stamp = "2026-12-08_00-52-05";
      const header = "time,lat,lon,alt,gnss_time,hdop,vdop,accuracy,vaccuracy,n_sats,speed_m_s,bearing,segment";
      String r(int i) => "2026-12-08 00:52:0$i.000,${48.1173 + i * 1e-5},11.5166667,545.4,2026-12-08T00:52:0$i.000Z,0.9,1.2,3.0,5.0,8,2.5,84.4,1";
      File("${tmp.path}/${stamp}_location.csv").writeAsStringSync("$header\n${r(1)}\n${r(2)}\n${r(3)}\n");
      final m = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      const share = MethodChannel("dev.fluttercommunity.plus/share");
      var asked = 0;
      m.setMockMethodCallHandler(share, (call) async {
        asked++;
        return answer == "dismissed" ? "" : "dev.fluttercommunity.plus/share/$answer"; // share_plus: "" = closed without a choice
      });
      addTearDown(() => m.setMockMethodCallHandler(share, null));
      await tester.pumpWidget(inApp(const RecordedFilesScreen()));
      await pumpUntilFound(tester, find.byKey(const ValueKey("rec_menu_${stamp}_location.csv")));
      await recMenuChoose(tester, "${stamp}_location.csv", "Share");
      await tester.tap(find.text("GPX 1.1"));
      await tester.pump();
      for (var i = 0; i < 400 && asked == 0; i++) {
        await settleIo(tester, 1);
      }
      await settleIo(tester, 4);
      expect(asked, 1, reason: "premise: the file was made and the share sheet asked for");
      if (answer == "success") {
        expect(find.text("Shared: 3 points in 1 segment"), findsOneWidget);
      } else {
        expect(find.textContaining("Shared"), findsNothing, reason: "nothing was shared");
        expect(find.text("Not shared: 3 points in 1 segment"), findsOneWidget, reason: "what was made, and that it did not go anywhere");
      }
      await tester.pump(const Duration(seconds: 10));
      await end(tester);
    });
  }

  // R13-A10: corrections not sent while the receiver was away were a raw byte count ("2500000 B").
  test('R13-A10: corrections dropped while the receiver is away are a size, not a raw byte count', () {
    List<(String, String)> rows(int n) => correctionsLinkRows({"kept_away_s": 42, "dropped_away_bytes": n}, connected: false);
    expect(rows(2500000), contains(("Not sent meanwhile", "2.5 MB")));
    expect(rows(1500), contains(("Not sent meanwhile", "1.5 kB")));
    expect(rows(900), contains(("Not sent meanwhile", "900 B")));
    expect(rows(0).any((r) => r.$1 == "Not sent meanwhile"), isFalse);
    expect(rows(-5).any((r) => r.$1 == "Not sent meanwhile"), isFalse);
  });

  // R13-A11: with per-band signals the bars draw every band's C/N0, but TalkBack's summary took
  // only the satellite's own value (the last GSV's band): "strongest 41 dB-Hz" under a 44 bar,
  // and "no signal measured" for a satellite whose levels came only per band.
  testWidgets('R13-A11: per-band bars - what is drawn and what TalkBack is told', (tester) async {
    await start(tester, lang: langEn, text: 1.0);
    final handle = tester.ensureSemantics();
    final sats = parseSats([
      {"sys": "GP", "prn": 5, "el": 40, "az": 120, "cn0": 41, "used": true, "sigs": [[1, 44], [7, 41]]},
      {"sys": "GA", "prn": 12, "el": 30, "az": 200, "cn0": 36, "used": true, "sigs": [[7, 38], [2, 36]]},
      {"sys": "GP", "prn": 9, "el": 10, "az": 10, "cn0": 33, "used": false, "sigs": [[9, 33]]}, // an id the GPS table lacks
      {"sys": "GL", "prn": 70, "el": 20, "az": 300, "cn0": 29, "used": false}, // no signal IDs for this one
      {"sys": "GB", "prn": 21, "el": 50, "az": 80, "used": true, "sigs": [[1, 47], [0, 12], [99, 12], ["x", 3], [5, 200]]}, // garbage pairs
    ])!;
    await tester.pumpWidget(inApp(Scaffold(body: SingleChildScrollView(child: SignalBars(sats)))));
    await tester.pump();
    expect(tester.takeException(), isNull);
    // drawn: a name and a level under every band's bar; an unknown id by its number, never a guess
    for (final b in const ["L1", "L5", "E1", "E5b", "S9", "B1I"]) {
      expect(find.text(b), findsOneWidget, reason: b);
    }
    for (final v in const ["44", "41", "38", "36", "47", "29"]) {
      expect(find.text(v), findsOneWidget, reason: v);
    }
    expect(find.text("33"), findsOneWidget);
    expect(find.text("12"), findsOneWidget, reason: "PRN 12 only: the refused pairs draw nothing");
    expect(find.text("200"), findsNothing);
    for (final prn in const ["5", "9", "70", "21"]) {
      expect(find.text(prn), findsOneWidget, reason: "satellite $prn");
    }
    // said: one summary, with the strongest level that is drawn and the bands by name
    final label = tester.getSemantics(find.byType(SignalBars)).label;
    expect(label, contains("strongest 47 dB-Hz"), reason: "the tallest bar is 47 (BeiDou B1I)");
    expect(label, contains("3 of 5 satellites used in the fix"));
    expect(label, contains("strongest 47 dB-Hz"), reason: "the tallest bar is 47 (BeiDou B1I)");
    expect(label, contains("bands L1, L5, S9, E5b, E1, B1I"));
    // only per-band levels: still a measured signal
    final only = parseSats([
      {"sys": "GP", "prn": 5, "used": true, "sigs": [[1, 44]]},
    ])!;
    await tester.pumpWidget(inApp(Scaffold(body: SingleChildScrollView(child: SignalBars(only)))));
    await tester.pump();
    final l2 = tester.getSemantics(find.byType(SignalBars)).label;
    expect(l2, contains("strongest 44 dB-Hz"));
    expect(l2, isNot(contains("no signal measured")));
    handle.dispose();
    await end(tester);
  });

  // R13-A12: a satellite number wider than its 22 px bar wrapped ("19" over "3" for QZSS 193,
  // SBAS 1xx) at large text and pushed the level under it out of the section.
  for (final banded in const [false, true]) {
    testWidgets('R13-A12: a three-digit satellite number is one line under its bar, text 1.5${banded ? ", per-band list" : ""}', (tester) async {
      await start(tester, lang: langEn, text: 1.5);
      final sats = parseSats([
        {"sys": "GQ", "prn": 193, "el": 80, "az": 180, "cn0": 45, "used": true},
        {"sys": "GP", "prn": 5, "el": 40, "az": 120, "cn0": 41, "used": true, if (banded) "sigs": [[1, 44], [7, 41]]},
      ])!;
      await tester.pumpWidget(inApp(Scaffold(body: SingleChildScrollView(child: SignalBars(sats)))));
      await tester.pump();
      expect(tester.getSize(find.text("193")).height, lessThan(30), reason: "one line (15 px text, 21 px line)");
      expect(tester.getSize(find.text("45")).height, lessThan(30));
      expect(tester.getRect(find.text("45")).bottom, lessThanOrEqualTo(tester.getRect(find.byType(SignalBars)).bottom), reason: "the level is inside the section");
      expect(tester.takeException(), isNull);
      await end(tester);
    });
  }

  // R13-A13: the u-blox confirmations list the bytes BEFORE Send; the Japanese said "the bytes
  // that were sent to the receiver" (送った), as if the write had already happened.
  test('R13-A13 ja: the bytes shown before Send are "to be sent", not "sent"', () {
    final ja = trIn(langJa, "Bytes sent to the receiver:");
    expect(ja, isNot(contains("送った")), reason: "nothing was sent yet when the dialog shows them");
    expect(ja, "受信機に送るバイト:");
    for (final f in const ["lib/ublox_card.dart", "lib/ublox_base_view.dart"]) {
      final src = File(f).readAsStringSync();
      final at = src.indexOf('tr("Bytes sent to the receiver:")');
      expect(at, greaterThan(0), reason: f);
      expect(src.indexOf('tr("Send")', at), greaterThan(at), reason: "$f: premise - the text is above the Send button");
    }
  });
}
