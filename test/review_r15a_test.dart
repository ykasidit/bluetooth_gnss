// Review round R15, reviewer A (the owner's road trip: Bluetooth Classic receiver, recording,
// NTRIP client, the Navigation alarm preset, auto-reconnect, English and Japanese, phone and
// tablet). Real widgets over the fake Java side; one test per finding (R15-An), each failing
// on c5cfe1c.
import 'dart:io';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/home.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/log_viewer.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_guide.dart';
import 'package:bluetooth_gnss/recording_view.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';
import 'support/shot_helpers.dart';

void main() {
  Widget inApp(Widget home) => PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home));

  // R15-A1: leaving the Log page while its poll reads the trace file closed the file under the
  // read: RandomAccessFile.close() answers "An async operation is currently pending", nobody
  // took that error (an uncaught error in the trace) and the file stayed open.
  testWidgets('R15-A1: leaving the Log page during a read is not an uncaught error', (tester) async {
    final tmp = Directory.systemTemp.createTempSync("r15a");
    addTearDown(() => tmp.deleteSync(recursive: true));
    final fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({});
    final f = File("${tmp.path}/app_trace.txt")..writeAsStringSync("2026-12-09 08:12:01.000 line\n" * 20000);
    Object? seen;
    for (var k = 0; k < 5 && seen == null; k++) {
      await tester.pumpWidget(inApp(Scaffold(body: LogViewerXtermPage(filePath: f.path))));
      await settleIo(tester, 6); // the first read
      f.writeAsStringSync("2026-12-09 08:12:02.000 a new line\n" * 2000, mode: FileMode.append);
      await tester.pump(const Duration(milliseconds: 600)); // the poll starts; real IO moves only inside runAsync
      // let exactly k of the poll's file operations finish (length, setPosition, read): the
      // IO thread is done within the sleep, each event-loop turn then takes one completion
      await tester.runAsync(() async {
        for (var j = 0; j < k; j++) {
          sleep(const Duration(milliseconds: 3));
          await Future<void>.delayed(Duration.zero);
        }
      });
      await tester.pumpWidget(const SizedBox()); // the person goes back
      await settleIo(tester, 4);
      seen = tester.takeException();
    }
    expect(seen, isNull, reason: "the page was left while a read was pending");
  });

  Future<FakePlatform> phone(WidgetTester tester, String lang, double text, {double width = 360}) async {
    final fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    final tmp = Directory.systemTemp.createTempSync("r15a");
    addTearDown(() => tmp.deleteSync(recursive: true));
    app.log_dir = tmp.path;
    await initPrefs({"target_bdaddr": "00:11:22:33:44:55", "source": "bt", prefAppLang: lang});
    await app.prefService.setDefaultValues(app.appDefaults);
    await setAppLang(lang);
    tester.view.physicalSize = Size(width, 640);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    tester.platformDispatcher.textScaleFactorTestValue = text;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    addTearDown(() => connectState.value = ConnectState.Loading);
    addTearDown(() => setAppLang(langEn));
    return fp;
  }

  // the title's paragraphs in the AppBar: its pieces join to the whole title
  List<RenderParagraph> titleParts(WidgetTester tester, String title) => tester
      .renderObjectList<RenderParagraph>(find.descendant(of: find.byType(AppBar), matching: find.byType(RichText)))
      .where((p) => p.text.toPlainText().isNotEmpty && title.contains(p.text.toPlainText()))
      .toList();

  bool oneLineCut(RenderParagraph p) {
    if (p.didExceedMaxLines) return true;
    final tp = TextPainter(text: p.text, textDirection: TextDirection.ltr, textScaler: p.textScaler, maxLines: 1)..layout();
    final cut = tp.width > p.size.width + 0.5 && p.size.height < tp.height * 1.5;
    tp.dispose();
    return cut;
  }

  // R15-A2: the mock-location guide's title was a plain one-line Text: "Let Android use your re..."
  // at 360 px with the default text size, "Android が受信機..." in Japanese (R13-A: a title wraps).
  for (final (lang, text) in const [(langEn, 1.0), (langJa, 1.5)]) {
    testWidgets('R15-A2 $lang: the mock-location guide\'s title is whole at 360 px, text $text', (tester) async {
      await phone(tester, lang, text);
      connectState.value = ConnectState.ReadyToConnect;
      await tester.pumpWidget(inApp(const MockGuideScreen()));
      await tester.pump(const Duration(milliseconds: 300));
      final title = tr("Let Android use your receiver");
      final ps = titleParts(tester, title);
      expect(ps.map((p) => p.text.toPlainText()).join(), title);
      for (final p in ps) {
        expect(oneLineCut(p), isFalse, reason: "\"${p.text.toPlainText()}\" ends in an ellipsis");
      }
      final bar = tester.getRect(find.byType(AppBar));
      for (final e in find.descendant(of: find.byType(AppBar), matching: find.byType(RichText)).evaluate()) {
        final r = tester.getRect(find.byWidget(e.widget));
        expect(r.top, greaterThanOrEqualTo(bar.top - 0.5));
        expect(r.bottom, lessThanOrEqualTo(bar.bottom + 0.5));
      }
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox());
      await tester.pump(const Duration(seconds: 1));
    });
  }

  // R15-A3: the main title on two lines was scaled for its width only: where the two lines fit
  // the width but not the toolbar's height (a phone at text 1.5 while connecting: no fix badge),
  // "Bluetooth" lost its top under the status bar. The test font's glyphs are squares, so the
  // same case needs 440 px here.
  testWidgets('R15-A3: the main title on two lines stays inside the toolbar', (tester) async {
    await phone(tester, langEn, 1.5, width: 440);
    await tester.pumpWidget(inApp(Scaffold(
        appBar: AppBar(leading: const Icon(Icons.menu), title: const AppTitle(), actions: [
      IconButton(icon: const Icon(Icons.link_off), onPressed: () {}),
      IconButton(icon: const Icon(Icons.map_outlined), onPressed: () {}),
    ]))));
    final t = find.textContaining("Bluetooth");
    final para = tester.renderObject<RenderParagraph>(find.descendant(of: t, matching: find.byType(RichText)));
    expect(para.text.toPlainText(), "Bluetooth\nGNSS", reason: "premise: two lines");
    final bar = tester.getRect(find.byType(AppBar));
    final shown = tester.getRect(t);
    expect(shown.top, greaterThanOrEqualTo(bar.top), reason: "the first line is cut at the top");
    expect(shown.bottom, lessThanOrEqualTo(bar.bottom + 0.5));
    expect(tester.takeException(), isNull);
  });

  // R15-A4: on the Recorded files page while connected (the fix badge and two actions beside
  // the title) the title broke inside its words and was shrunk until the pieces fitted the
  // toolbar: "Record / ed / files", in Japanese four lines a few pixels high.
  for (final lang in const [langEn, langJa]) {
    testWidgets('R15-A4 $lang: the Recorded files title breaks only between its words while connected, text 1.5', (tester) async {
      final fp = await phone(tester, lang, 1.5);
      fp.btConnected = true;
      await tester.pumpWidget(const app.App());
      await checkConnectState();
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      expect(connectState.value, ConnectState.Connected, reason: "premise");
      fp.send({"ANY_fix_quality": 4, "fix_quality": 4});
      await tester.pump();
      File("${app.log_dir}/2026-12-09_08-12-40_location.csv").writeAsStringSync("x\n");
      await tester.pumpWidget(inApp(const RecordedFilesScreen()));
      await pumpUntilFound(tester, find.byType(PopupMenuButton<String>));
      expect(find.descendant(of: find.byType(AppBar), matching: find.text("RTK FIX")), findsOneWidget, reason: "premise: the badge is in the row");
      final title = tr("Recorded files");
      final ps = titleParts(tester, title);
      expect(ps.map((p) => p.text.toPlainText()).join(), title);
      for (final p in ps) {
        final words = p.text.toPlainText().split(" ");
        final tp = TextPainter(text: p.text, textDirection: TextDirection.ltr, textScaler: p.textScaler)..layout(maxWidth: p.size.width);
        final lines = tp.computeLineMetrics().length;
        tp.dispose();
        // Japanese: each piece is a phrase and stays one line; English: at most a line per word
        expect(lines, lessThanOrEqualTo(lang == langJa ? 1 : words.length), reason: "\"${p.text.toPlainText()}\" is broken inside a word");
      }
      expect(tester.takeException(), isNull);
      fp.btConnected = false;
      await tester.pumpWidget(const SizedBox());
      for (var i = 0; i < 3; i++) {
        await checkConnectState();
      }
      await tester.pump(const Duration(seconds: 1));
    });
  }

  // R15-A5: at 360 px with text 1.5 a value wider than its place was broken inside the number:
  // the longitude read "179.991757" with its last digit "1" on a line of its own.
  testWidgets('R15-A5: a number in a readout row is never broken across two lines', (tester) async {
    await phone(tester, langEn, 1.5);
    await tester.pumpWidget(inApp(const Scaffold(
        body: Padding(padding: EdgeInsets.all(24), child: Column(children: [Readout("Longitude", "179.9917571", unit: "W"), Readout("State", "Connected, 420 packets received")])))));
    final num = tester.renderObject<RenderParagraph>(find.descendant(of: find.text("179.9917571"), matching: find.byType(RichText)));
    final one = TextPainter(text: num.text, textDirection: TextDirection.ltr, textScaler: num.textScaler, maxLines: 1)..layout();
    expect(num.size.height, lessThan(one.height * 1.5), reason: "the number is on two lines");
    expect(num.size.width, greaterThanOrEqualTo(one.width - 0.5), reason: "the number is whole");
    final row = tester.getRect(find.byType(Readout).first);
    final shown = tester.getRect(find.text("179.9917571"));
    expect(shown.left, greaterThanOrEqualTo(tester.getRect(find.text("Longitude")).right - 0.5), reason: "not over its label");
    expect(shown.right, lessThanOrEqualTo(row.right + 0.5));
    expect(shown.height, greaterThanOrEqualTo(9), reason: "still readable with the test font's square glyphs (a phone's digits are about half as wide)");
    // a sentence still wraps between its words at its own size
    final words = tester.renderObject<RenderParagraph>(find.descendant(of: find.text("Connected, 420 packets received"), matching: find.byType(RichText)));
    expect(words.getTransformTo(null).storage[0], 1.0);
    one.dispose();
    // the glance tile: "Autonomous" was "Autono" over "mous"
    await tester.pumpWidget(inApp(const Scaffold(body: Center(child: SizedBox(width: 160, child: BigReadout("Fix", "Autonomous"))))));
    final big = tester.renderObject<RenderParagraph>(find.descendant(of: find.text("Autonomous"), matching: find.byType(RichText)));
    final bigOne = TextPainter(text: big.text, textDirection: TextDirection.ltr, textScaler: big.textScaler, maxLines: 1)..layout();
    expect(big.size.height, lessThan(bigOne.height * 1.5), reason: "the word is on two lines");
    expect(tester.getRect(find.text("Autonomous")).width, lessThanOrEqualTo(160));
    bigOne.dispose();
    expect(tester.takeException(), isNull);
  });
}
