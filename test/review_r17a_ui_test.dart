// Review round R17, reviewer A: Settings and the corrections dialogs at 360 px, text 1.5
// (findings R17-A2 .. A6). Real widgets over the fake Java side; each test fails on e2bbacf.
import 'dart:io';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart' show NtripProfileBar, ensureProfiles;
import 'package:bluetooth_gnss/recording_logic.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
import 'package:bluetooth_gnss/text_fit.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';
import 'support/shot_helpers.dart';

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

/// Whether a text under [f] is laid out with fewer lines than it needs (its end is not shown).
bool cut(WidgetTester tester, Finder f) {
  for (final p in paragraphs(tester, f)) {
    final tp = TextPainter(text: p.text, textDirection: TextDirection.ltr, textScaler: p.textScaler, maxLines: p.maxLines)
      ..layout(maxWidth: p.size.width);
    final over = tp.didExceedMaxLines;
    tp.dispose();
    if (over) {
      return true;
    }
  }
  return false;
}

/// How many lines the one text under [f] takes.
int lines(WidgetTester tester, Finder f) {
  final p = paragraphs(tester, f).single;
  final tp = TextPainter(text: p.text, textDirection: TextDirection.ltr, textScaler: p.textScaler)..layout(maxWidth: p.size.width + 0.5);
  final n = tp.computeLineMetrics().length;
  tp.dispose();
  return n;
}

void main() {
  Widget inApp(Widget home) => PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home));

  Future<FakePlatform> phone(WidgetTester tester, String lang, {double width = 360, double height = 640}) async {
    final fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    final tmp = Directory.systemTemp.createTempSync("r17a");
    addTearDown(() => tmp.deleteSync(recursive: true));
    app.log_dir = tmp.path;
    await initPrefs({
      "target_bdaddr": "00:11:22:33:44:55", "source": "bt", prefAppLang: lang, ...expAllOn,
      "use_ntrip": true, "disable_ntrip": false, "ntrip_host": "caster.example.org", "ntrip_port": "2101",
      "ntrip_mountpoint": "TOKYO1", "ntrip_user": "me", "ntrip_pass": "secret", "log_bt_rx": true,
    });
    await app.prefService.setDefaultValues(app.appDefaults);
    for (final k in [profilesKey, activeKey, "app_theme", "rec_space_mb", "ref_lat_lon"]) {
      await app.prefService.remove(k);
    }
    await app.prefService.setDefaultValues(app.appDefaults);
    await ensureProfiles(app.prefService);
    addTearDown(() async {
      for (final k in [...expAllOn.keys, "use_ntrip", "disable_ntrip", "log_bt_rx", profilesKey, activeKey]) {
        await app.prefService.remove(k);
      }
    });
    await setAppLang(lang);
    addTearDown(() => setAppLang(langEn));
    tester.view.physicalSize = Size(width, height);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    tester.platformDispatcher.textScaleFactorTestValue = 1.5;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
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

  void expectPhraseBreaks(WidgetTester tester, List<String> phrases) {
    final whole = phrases.join();
    final f = shown(whole);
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

  // R17-A2: the chosen value of a dropdown is one 48 px row. "Dark navy (default)" and
  // "No limit (stops under 200 MB free)" took two lines at 360 px with text 1.5 and the second
  // was clipped: the person could not read which choice is set. They shrink on one line now,
  // as the coordinate format does (R1).
  for (final lang in const [langEn, langJa]) {
    testWidgets('R17-A2 $lang: the Look and Space-for-recordings choices are shown whole (360 px, text 1.5)', (tester) async {
      await phone(tester, lang);
      await settings(tester);
      for (final label in [themeLabels["navy"]!, spaceLabel(0)]) {
        final f = find.text(label);
        await scrollTo(tester, f);
        expect(lines(tester, f.first), 1, reason: "\"$label\" takes more lines than the dropdown's row shows");
      }
      expect(tester.takeException(), isNull);
      await leave(tester);
    });
  }

  // R17-A3: the receiver-accuracy field's explanation was limited to three lines and ended
  // "... (NMEA GS..." at text 1.5: the sentence that says when the number is used was cut.
  // R17-A6: "Reference position (lat, lon)" as the field's own label is one line and ended
  // "(lat, l...": it stands above the field now (the R13 rule for a long field label).
  testWidgets('R17-A3 / A6: the CEP explanation and the reference position label are shown whole (360 px, text 1.5)', (tester) async {
    await phone(tester, langEn);
    await settings(tester);
    for (final s in [
      tr("From the receiver's spec sheet. Used with HDOP when the receiver does not report its accuracy (NMEA GST or u-blox PUBX)."),
      tr("Reference position (lat, lon)"),
    ]) {
      final f = find.text(s);
      await scrollTo(tester, f);
      expect(cut(tester, f.first), isFalse, reason: "\"$s\" does not show its end");
    }
    expect(tester.takeException(), isNull);
    await leave(tester);
  });

  // R17-A4: the Share page of a corrections profile ended its title in an ellipsis
  // ('Share "caster.exa...'): which profile is being shared was not readable (R13 / R15: a
  // title wraps or scales, never an ellipsis).
  testWidgets('R17-A4: the Share page names its profile whole (360 px, text 1.5)', (tester) async {
    await phone(tester, langEn);
    await settings(tester);
    final share = find.widgetWithText(OutlinedButton, tr("Share"));
    await scrollTo(tester, share);
    await tester.tap(share.first);
    await settleIo(tester, 6);
    final title = find.descendant(
        of: find.byType(AppBar),
        matching: find.byWidgetPredicate((w) => w is RichText && w.text.toPlainText().contains("caster.example.org")));
    expect(title, findsOneWidget, reason: "premise: the Share page is open");
    expect(cut(tester, title), isFalse, reason: "the title ends in an ellipsis");
    expect(tester.takeException(), isNull);
    await leave(tester);
  });

  // R17-A5: Japanese row and dialog titles that broke before one last character at 360 px,
  // text 1.5 ("接続後にアプリを開" over "く", "Android に位置を送" over "る"): the R16-A1 rule,
  // on the screens that round did not open.
  testWidgets('R17-A5: Settings row titles break between phrases (JA, 360 px, text 1.5)', (tester) async {
    await phone(tester, langJa);
    await settings(tester);
    for (final phrases in const [
      ["接続後に", "アプリを開く"],
      ["Android に", "位置を送る"],
      ["近いストリームから", "表示"],
      ["NMEA Bluetooth ", "出力"],
      ["u-blox ", "ベース局の", "設定"],
      ["Septentrio ", "受信機の", "設定"],
    ]) {
      await scrollTo(tester, shown(phrases.join()));
      expectPhraseBreaks(tester, phrases);
    }
    // the profile chooser's title
    final change = find.descendant(of: find.byType(NtripProfileBar), matching: find.widgetWithText(TextButton, tr("Change")));
    await scrollTo(tester, change);
    await tester.ensureVisible(change.last);
    await tester.tap(change.last);
    await settleIo(tester, 6);
    final dlg = find.descendant(of: find.byType(SimpleDialog), matching: shown("補正プロファイル"));
    expect(dlg, findsOneWidget, reason: "premise: the profile chooser is open");
    final starts = lineStarts(tester, dlg);
    expect(starts.where((s) => s != 0 && s != 2), isEmpty, reason: "the dialog title breaks inside a word (line starts $starts)");
    expect(tester.takeException(), isNull);
    await leave(tester);
  });

  testWidgets('R17-A5: the "Date used" readout label breaks between phrases (JA, text 1.5)', (tester) async {
    await phone(tester, langJa);
    await tester.pumpWidget(inApp(Scaffold(
        body: Center(child: SizedBox(width: 180, child: Readout(tr("Date used"), "-"))))));
    await tester.pump();
    expectPhraseBreaks(tester, const ["使用する", "日付"]);
    await leave(tester);
  });

  // the side menu (280 px on a tablet): "このアプリについ" over "て"
  testWidgets('R17-A5: the side menu\'s rows break between phrases (JA, 1280x720, text 1.5)', (tester) async {
    final fp = await phone(tester, langJa, width: 1280, height: 720);
    fp.bdMap = {"00:11:22:33:44:55": "Garmin GLO 2"};
    await tester.pumpWidget(const app.App());
    await settleIo(tester, 6);
    final menu = find.byType(Scrollable).first;
    for (final phrases in const [
      ["このアプリに", "ついて"],
    ]) {
      await scrollTo(tester, shown(phrases.join()), scrollable: menu);
      expectPhraseBreaks(tester, phrases);
    }
    expect(tester.takeException(), isNull);
    await leave(tester);
  });
}
