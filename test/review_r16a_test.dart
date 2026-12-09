// Review round R16, reviewer A (UI and truthful text, English and Japanese). Real widgets over
// the fake Java side; one test per finding (R16-An), each failing on 76fcacf.
import 'dart:io';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/gnss_view.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_layers.dart';
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/mock_options.dart';
import 'package:bluetooth_gnss/recording_view.dart';
import 'package:bluetooth_gnss/text_fit.dart';
import 'package:bluetooth_gnss/ui_logic.dart' show SendState;
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';
import 'support/shot_helpers.dart';

/// Where the lines of the text under [title] start, as offsets into the whole text. The text
/// is one paragraph or several side by side in a Wrap (a new paragraph may start a line).
List<int> lineStarts(WidgetTester tester, Finder title) {
  final out = <int>[];
  var at = 0;
  for (final p in tester.renderObjectList<RenderParagraph>(find.descendant(of: title, matching: find.byType(RichText)))) {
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

/// The widget that shows [whole]: one Text, or a PhraseText of its pieces.
Finder shown(String whole) => find.byWidgetPredicate((w) => (w is Text && w.data == whole) || (w is PhraseText && w.parts.join() == whole));

/// The offsets a line of [phrases] may start at: a phrase's start, or after a blank.
Set<int> allowedStarts(List<String> phrases) {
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
  return ok;
}

void main() {
  Widget inApp(Widget home) => PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home));

  Future<FakePlatform> phone(WidgetTester tester, String lang, double text, {double width = 360}) async {
    final fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    final tmp = Directory.systemTemp.createTempSync("r16a");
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

  void expectPhraseBreaks(WidgetTester tester, List<String> phrases, {String lead = ""}) {
    final whole = lead + phrases.join();
    final f = shown(whole);
    expect(f, findsOneWidget, reason: "premise: \"$whole\" is on screen");
    final starts = lineStarts(tester, f);
    final ok = allowedStarts([lead + phrases.first, ...phrases.skip(1)]);
    expect(starts.where((s) => !ok.contains(s)), isEmpty,
        reason: "\"$whole\" breaks inside a phrase (line starts $starts, phrases start at $ok)");
  }

  // R16-A1: Japanese has no spaces, so a row title that does not fit one line broke after any
  // character: at 360 px with text 1.5 the checklist's step 4 read "4. 仮の現在地情報アプ" over
  // "リ", the layers sheet "衛星システム別の位" over "置" and "端末のコンパスで回" over "転",
  // the base map "オフライン地図ファイ" over "ル". They break between phrases now (jaPhrases).
  testWidgets('R16-A1: the checklist\'s mock-location step breaks between phrases (JA, 360 px, text 1.5)', (tester) async {
    final fp = await phone(tester, langJa, 1.5);
    fp.bdMap = {"00:11:22:33:44:55": "Garmin GLO 2"};
    fp.mockApp = false;
    await tester.pumpWidget(const app.App());
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expectPhraseBreaks(tester, const ["仮の現在地情報", "アプリ"], lead: "4. ");
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
  });

  // the first-run card's heading read "受信機を選択してくださ" over "い。"
  testWidgets('R16-A1: the first-run heading breaks between phrases (JA, 360 px, text 1.5)', (tester) async {
    final fp = await phone(tester, langJa, 1.5);
    await app.prefService.remove("target_bdaddr");
    fp.bdMap = {"00:11:22:33:44:55": "Garmin GLO 2"};
    await tester.pumpWidget(const app.App());
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expectPhraseBreaks(tester, const ["受信機を", "選択して", "ください。"]);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
  });

  // the offer after the first good session read "端末の起動時に接" over "続"
  testWidgets('R16-A1: the automatic-connection rows break between phrases (JA, 360 px, text 1.5)', (tester) async {
    await phone(tester, langJa, 1.5);
    await app.prefService.set("auto_offer_done", false);
    final before = sendStateNotifier.value;
    sendStateNotifier.value = (SendState.sending, before.$2);
    addTearDown(() => sendStateNotifier.value = before);
    await tester.pumpWidget(inApp(Scaffold(
        body: ListView(padding: const EdgeInsets.all(8), children: const [AutoConnectOffer()]))));
    await tester.pump(const Duration(milliseconds: 300));
    expectPhraseBreaks(tester, const ["端末の起動時に", "接続"]);
    expectPhraseBreaks(tester, const ["接続が切れたら", "再接続"]);
    expect(tester.takeException(), isNull);
  });

  testWidgets('R16-A1: the layers sheet\'s switch and base map titles break between phrases (JA, 360 px, text 1.5)', (tester) async {
    await phone(tester, langJa, 1.5);
    await tester.pumpWidget(inApp(const MapPage()));
    await tester.pump(const Duration(milliseconds: 300));
    await tester.tap(find.byTooltip(tr("Map layers")));
    await settleIo(tester, 6);
    final sheet = find.byType(Scrollable).last;
    for (final phrases in const [
      ["衛星システム別の", "位置"],
      ["端末のコンパスで", "回転"],
      ["オフライン", "地図ファイル"],
    ]) {
      await scrollTo(tester, shown(phrases.join()), scrollable: sheet);
      expectPhraseBreaks(tester, phrases);
    }
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
  });

  // the readout label "UTC の日付" beside its value read "UTC の日" over "付" (a short value
  // here: the test font's square glyphs leave the label that width)
  testWidgets('R16-A1: a readout label breaks between phrases (JA, text 1.5, every width)', (tester) async {
    await phone(tester, langJa, 1.5);
    Future<List<int>> startsAt(double w) async {
      await tester.pumpWidget(inApp(Scaffold(body: Align(alignment: Alignment.topLeft, child: SizedBox(width: w, child: Readout(tr("UTC date"), "9"))))));
      final f = shown("UTC の日付");
      expect(f, findsOneWidget);
      return lineStarts(tester, f);
    }

    var wrapped = 0;
    final alone = <double>[];
    for (var w = 198.0; w <= 330; w += 3) {
      final starts = await startsAt(w);
      if (starts.length > 1) wrapped++;
      if (starts.contains("UTC の日付".length - 1)) alone.add(w);
    }
    expect(alone, isEmpty, reason: "the last character is alone on a line at these widths");
    for (var w = 198.0; w <= 330; w += 3) {
      final starts = await startsAt(w);
      expect(starts.where((s) => !allowedStarts(const ["UTC ", "の日付"]).contains(s)), isEmpty, reason: "at $w px the label's lines start at $starts");
    }
    expect(wrapped, greaterThan(0), reason: "premise: the label wraps at some of the widths");
    expect(tester.takeException(), isNull);
  });

  // R16-A2: with files selected the title "1 selected" stood beside the fix badge and four
  // actions: at 360 px with text 1.5 it was shrunk to under half its size. The selection's
  // actions have their own row now.
  for (final lang in const [langEn, langJa]) {
    testWidgets('R16-A2 $lang: "N selected" keeps its size beside the fix badge at 360 px, text 1.5', (tester) async {
      final fp = await phone(tester, lang, 1.5);
      fp.btConnected = true;
      await tester.pumpWidget(const app.App());
      await checkConnectState();
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      expect(connectState.value, ConnectState.Connected, reason: "premise");
      fp.send({"ANY_fix_quality": 4, "fix_quality": 4});
      await tester.pump();
      const name = "2026-12-09_08-12-40_location.csv";
      File("${app.log_dir}/$name").writeAsStringSync("x\n");
      await tester.pumpWidget(inApp(const RecordedFilesScreen()));
      await pumpUntilFound(tester, find.byType(PopupMenuButton<String>));
      await tester.tap(find.byType(Checkbox).first);
      await tester.pump();
      final title = find.descendant(of: find.byType(AppBar), matching: find.text(tr("{n} selected", {"n": 1})));
      expect(title, findsOneWidget, reason: "premise: one file is selected");
      expect(find.descendant(of: find.byType(AppBar), matching: find.text("RTK FIX")), findsOneWidget, reason: "premise: the badge is in the row");
      final p = tester.renderObject<RenderParagraph>(find.descendant(of: title, matching: find.byType(RichText)));
      final scale = p.getTransformTo(null).storage[0];
      expect(scale, greaterThanOrEqualTo(0.8), reason: "the count is drawn at ${(scale * 100).round()} % of its size");
      // the four actions are still there, inside the bar and the screen
      final bar = tester.getRect(find.byType(AppBar));
      for (final tip in ["Show selected on map", "Share selected", "Delete selected", "Clear selection"]) {
        final r = tester.getRect(find.byTooltip(tr(tip)));
        expect(r.left >= 0 && r.right <= 360.5 && r.top >= bar.top - 0.5 && r.bottom <= bar.bottom + 0.5, isTrue, reason: "$tip at $r, bar $bar");
      }
      await tester.tap(find.byTooltip(tr("Clear selection")));
      await tester.pump();
      expect(find.byTooltip(tr("Refresh")), findsOneWidget);
      expect(tester.takeException(), isNull);
      fp.btConnected = false;
      await tester.pumpWidget(const SizedBox());
      for (var i = 0; i < 3; i++) {
        await checkConnectState();
      }
      await tester.pump(const Duration(seconds: 1));
    });
  }

  // R16-A3: a recording's name has no place a line may break (no blank; "-" before a digit and
  // "_" are none), so it was cut wherever the line ended: on a 360 px phone at the default text
  // size "2026-12-09_08-12-40_location.cs" over "v", in the map's layers sheet "..._tr" over
  // "ack.gpx". It wraps before an underscore now.
  // the text as it is laid out (a break mark is not part of the name that is found or read out)
  List<String> nameLines(WidgetTester tester, String name) {
    final p = tester.renderObject<RenderParagraph>(find.descendant(of: find.text(name), matching: find.byType(RichText)));
    final raw = p.text.toPlainText(includeSemanticsLabels: false);
    final tp = TextPainter(text: p.text, textDirection: TextDirection.ltr, textScaler: p.textScaler)..layout(maxWidth: p.size.width);
    final lines = <String>[];
    for (var i = 0; i < raw.length;) {
      final b = tp.getLineBoundary(TextPosition(offset: i));
      lines.add(raw.substring(b.start, b.end).replaceAll("\u200B", ""));
      i = b.end > i ? b.end : i + 1;
    }
    tp.dispose();
    return lines.where((l) => l.isNotEmpty).toList();
  }

  bool breaksOnlyBeforeUnderscore(WidgetTester tester, String name) {
    final lines = nameLines(tester, name);
    return lines.join() == name && lines.skip(1).every((l) => l.startsWith("_"));
  }

  // the test font's glyphs are squares: at text 1.5 "_location.csv" alone is wider than the row
  for (final text in const [1.0, 1.3]) {
    testWidgets('R16-A3: a recorded file\'s name wraps before an underscore, not inside a word (360 px, text $text)', (tester) async {
      await phone(tester, langEn, text);
      const names = ["2026-12-09_08-12-40_location.csv", "2026-12-09_08-12-40_track.gpx", "2026-12-09_08-12-40_rx.txt"];
      for (final n in names) {
        File("${app.log_dir}/$n").writeAsStringSync("x\n");
      }
      await tester.pumpWidget(inApp(const RecordedFilesScreen()));
      await pumpUntilFound(tester, find.byType(PopupMenuButton<String>));
      for (final n in names) {
        await scrollTo(tester, find.text(n)); // found as it is written
        expect(find.text(n), findsOneWidget);
        expect(breaksOnlyBeforeUnderscore(tester, n), isTrue, reason: "$n is shown as ${nameLines(tester, n)}");
      }
      // the layers sheet's rows
      await tester.pumpWidget(inApp(const Scaffold(body: SingleChildScrollView(child: LayerFilesSection()))));
      await pumpUntilFound(tester, find.text(names[1]));
      // (larger letters here: with the test font the parts fit only at 1.0)
      for (final n in text == 1.0 ? names.take(2) : const <String>[]) {
        expect(breaksOnlyBeforeUnderscore(tester, n), isTrue, reason: "layers sheet: $n is shown as ${nameLines(tester, n)}");
      }
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox());
      await tester.pump(const Duration(seconds: 1));
    });
  }

  // R16-A4: the held line read the stored "Send positions to Android" switch. A session Tasker
  // started with {"mock_send": false, "mock_hold_kmh": 3} sends nothing, yet the line said
  // "other apps get the stop position" (the banners beside it read the session since R15-B2).
  testWidgets('R16-A4: the held line follows the running session\'s send switch', (tester) async {
    await phone(tester, langEn, 1.0);
    await app.prefService.set("mock_send", true);
    addTearDown(() => sessionMock.value = null);
    addTearDown(() => mockHeldKmh.value = 0);
    mockHeldFrom({"mock_held": true, "mock_hold_kmh": 3});
    await tester.pumpWidget(inApp(const Scaffold(body: HeldLine())));
    expect(find.textContaining("other apps get the stop position"), findsOneWidget, reason: "premise: the settings' session sends");
    sessionMock.value = {"mock_send": false, "mock_hold_kmh": 3};
    await tester.pump();
    expect(find.textContaining("other apps get the stop position"), findsNothing, reason: "this session sends nothing to other apps");
    expect(find.textContaining("the stop position is shown and recorded"), findsOneWidget);
    // the other way: the settings say off, the session sends
    await app.prefService.set("mock_send", false);
    sessionMock.value = {"mock_send": true, "mock_hold_kmh": 3};
    await tester.pump();
    expect(find.textContaining("other apps get the stop position"), findsOneWidget);
    // no session's word: the setting
    sessionMock.value = null;
    await tester.pump();
    expect(find.textContaining("the stop position is shown and recorded"), findsOneWidget);
  });

  // R16-A5: the per-system positions on the map were moved by "sent minus receiver". With a
  // datum transformation on, the sent position also carries the datum shift (the service puts
  // it into mock_location_set_lat/lon only; "lat"/"lon", the marker, stay WGS84), so the
  // GPS-only / GLONASS-only squares stood a datum shift (OSGB36: over 100 m) away from the marker.
  test('R16-A5: per-system positions follow the marker, not the datum-transformed sent position', () {
    const base = LatLng(51.5, -0.12);
    const offLat = 0.0002, offLon = 0.0003; // a test offset: the marker carries it
    const datumLat = -0.0005, datumLon = 0.0016; // WGS84 -> OSGB36 near London, about
    final by = {"GP": const LatLng(51.50001, -0.12001), "GL": const LatLng(51.49999, -0.11999)};
    // the event as bluetooth_gnss_service.setMock builds it
    final ev = <String, Object?>{
      "mock_location_base_lat": base.latitude,
      "mock_location_base_lon": base.longitude,
      "lat": base.latitude + offLat,
      "lon": base.longitude + offLon,
      "mock_datum": "osgb36",
      "mock_location_set_lat": base.latitude + offLat + datumLat,
      "mock_location_set_lon": base.longitude + offLon + datumLon,
    };
    final out = shiftPosBySys(by, ev);
    expect(out["GP"]!.latitude, closeTo(51.50001 + offLat, 1e-9), reason: "moved by the datum shift too");
    expect(out["GP"]!.longitude, closeTo(-0.12001 + offLon, 1e-9));
    expect(out["GL"]!.latitude, closeTo(51.49999 + offLat, 1e-9));
    // without a datum nothing changes: the offset the marker carries
    final plain = {...ev}
      ..remove("mock_datum")
      ..["mock_location_set_lat"] = base.latitude + offLat
      ..["mock_location_set_lon"] = base.longitude + offLon;
    expect(shiftPosBySys(by, plain)["GP"]!.latitude, closeTo(51.50001 + offLat, 1e-9));
    // a datum and no offset: the squares stay where the receiver put them
    final still = {...ev, "lat": base.latitude, "lon": base.longitude};
    expect(shiftPosBySys(by, still), by);
    // garbage: a datum event without the shown position moves nothing, never throws
    expect(shiftPosBySys(by, {...ev, "lat": "x", "lon": null}), by);
    expect(shiftPosBySys(by, {"mock_datum": 5}), by);
  });
  // R16-A6: the sky plot's N / E / S / W letters stood at a fixed distance from the rim, made
  // for the default text size: at text 1.5 "S" was cut by the plot's lower edge, "N" by its
  // upper edge, and all four stood on the rim.
  testWidgets('R16-A6: the sky plot\'s compass letters are whole and outside the rim at text 1.5', (tester) async {
    await phone(tester, langEn, 1.5);
    // a satellite on the horizon due north is centred on the rim
    await tester.pumpWidget(inApp(const Scaffold(body: SkyPlot([Sat("GP", 7, 0, 0, 40, true)]))));
    await tester.pump();
    final box = tester.getRect(find.descendant(of: find.byType(SkyPlot), matching: find.byType(Stack)));
    final c = box.center;
    final r = c.dy - tester.getCenter(find.text("7")).dy;
    expect(r, greaterThan(100), reason: "premise: the rim's radius");
    final rects = {for (final t in const ["N", "E", "S", "W"]) t: tester.getRect(find.text(t))};
    for (final MapEntry(key: t, value: rect) in rects.entries) {
      expect(rect.height, greaterThanOrEqualTo(18), reason: "\"$t\" has less than its line's height");
      expect(rect.top >= box.top && rect.bottom <= box.bottom && rect.left >= box.left && rect.right <= box.right, isTrue,
          reason: "\"$t\" at $rect is cut by the plot's edge $box");
    }
    expect(rects["N"]!.bottom, lessThanOrEqualTo(c.dy - r), reason: "N stands on the rim");
    expect(rects["S"]!.top, greaterThanOrEqualTo(c.dy + r), reason: "S stands on the rim");
    expect(rects["W"]!.right, lessThanOrEqualTo(c.dx - r), reason: "W stands on the rim");
    expect(rects["E"]!.left, greaterThanOrEqualTo(c.dx + r), reason: "E stands on the rim");
    expect(tester.takeException(), isNull);
  });
}
