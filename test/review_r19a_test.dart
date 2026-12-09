// Review round R19, reviewer A (UI and truthful text, English and Japanese). Real widgets over
// the fake Java side; one test per finding (R19-An), each failing on 7f08fe9.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/compass.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart' show demoSession;
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/status_logic.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

const sentTitles = [
  "Sent: time",
  "Sent: lat (deg)",
  "Sent: lon (deg)",
  "Sent: accuracy (m)",
  "Sent: vertical accuracy (m)",
  "Sent: alt (m)",
  "Sent: bearing (deg)",
];

void main() {
  late FakePlatform fp;

  Future<void> start(WidgetTester tester, String lang, {Size size = const Size(412, 6000), double text = 1.0}) async {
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
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    tester.platformDispatcher.textScaleFactorTestValue = text;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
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
    demoSession.value = "";
    sessionSeen = false;
    await tester.pumpWidget(const SizedBox());
  }

  test('R19-A1: "nothing was sent" is read from the event\'s set time', () {
    expect(nothingSent(0), isTrue);
    expect(nothingSent(-1), isTrue);
    expect(nothingSent(1765000000000), isFalse);
    // unknown (no event yet, the reset value, garbage) is not "not sent": the row says "No data"
    expect(nothingSent(null), isFalse);
    expect(nothingSent("none"), isFalse);
    expect(nothingSent(double.nan), isFalse);
  });

  // R19-A1: an event whose fix was not sent carries mock_location_set_ts 0 (setMock: an
  // unmocked DEMO, "Send positions to Android" off, no provider took it). The "Sent to Android"
  // rows then said "Sent: time 1970-01-01 ..." and, with sending off, a "Sent:" latitude,
  // longitude, altitude and accuracy for a fix no app received.
  testWidgets('R19-A1: the "Sent:" rows of a fix that was not sent say so', (tester) async {
    await start(tester, langEn);
    final java = JavaSide();
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.btConnected = true;
    await tester.pumpWidget(const app.App());
    await tick(tester);
    // positive: a sent fix shows its values
    await send(tester, java.event(100, now, now));
    await expandAll(tester);
    await send(tester, java.event(101, now + 1000, now + 1000));
    final sentBefore = {for (final t in sentTitles) t: rowValue(tester, t)};
    // "Send positions to Android" off: the service still puts the set values, with set time 0
    final off = java.event(102, now + 2000, now + 2000);
    expect(off["mock_location_set_lat"], isA<double>(), reason: "premise");
    off["mock_location_set_ts"] = 0;
    off["mock_send_off"] = true;
    await send(tester, off);
    final after = {for (final t in sentTitles) t: rowValue(tester, t)};
    final glance = find.text("1970-01-01 00:00:00.000").evaluate().length +
        find.textContaining("1970-01-0").evaluate().length +
        find.textContaining("1969-12-3").evaluate().length;
    await done(tester);
    expect(sentBefore["Sent: time"], isNot(startsWith("19")), reason: "premise: a sent fix shows its time (a year, not 1969 / 1970)");
    expect(sentBefore["Sent: lat (deg)"], contains("."), reason: "a sent fix keeps its values");
    expect(glance, 0, reason: "the epoch is shown as the time a fix was sent");
    for (final t in sentTitles) {
      expect(after[t], "Not sent", reason: "$t shows \"${after[t]}\" for a fix that was not sent");
    }
  });

  // R19-A2: the map's hint was two lines at most, ended with an ellipsis: at 360 px with large
  // text "DEMO replay shown here only: a test offset does not ..." lost what it says.
  for (final lang in [langEn, langJa]) {
    testWidgets('R19-A2: the map hint is shown whole (360 px, text 1.5, $lang)', (tester) async {
      await start(tester, lang, size: const Size(360, 640), text: 1.5);
      fp.btConnected = true;
      isBtConnected.value = true;
      demoSession.value = "local";
      sessionSeen = true;
      sendStateNotifier.value = (SendState.demoLocal, 0);
      mapExternalDevPos.value = const LatLng(35.0, 139.0);
      await tester.pumpWidget(const MaterialApp(home: MapScreen()));
      await tester.pump(const Duration(milliseconds: 300));
      final whole = tr("DEMO replay shown here only: a test offset does not move it");
      final f = find.text(whole);
      expect(f, findsOneWidget, reason: "premise: the DEMO hint is on the map");
      final p = tester.renderObject<RenderParagraph>(find.descendant(of: f, matching: find.byType(RichText), matchRoot: true).first);
      final cut = p.didExceedMaxLines;
      final w = tester.widget<Text>(f);
      await done(tester);
      expect(cut, isFalse, reason: "the hint ends in an ellipsis");
      expect(w.overflow, isNot(TextOverflow.ellipsis));
    });

    // the same cut: the compass note under it was three lines at most with an ellipsis; its
    // longest form lost "The phone reports its compass as inaccurate."
    testWidgets('R19-A2: the compass note on the map is shown whole (360 px, text 1.5, $lang)', (tester) async {
      await start(tester, lang, size: const Size(360, 640), text: 1.5);
      fp.btConnected = true;
      isBtConnected.value = true;
      mapExternalDevPos.value = const LatLng(35.0, 139.0);
      await tester.pumpWidget(const MaterialApp(home: Scaffold(body: MapScreen())));
      await tester.pump(const Duration(milliseconds: 300));
      mapCompass.value = true;
      await tester.pump(const Duration(milliseconds: 300));
      compassShown.value = const CompassShown(123, lowAccuracy: true);
      await tester.pump(const Duration(milliseconds: 300));
      final f = find.descendant(of: find.byKey(const ValueKey("map_compass_note")), matching: find.byType(RichText));
      expect(f, findsOneWidget, reason: "premise: the note is on the map");
      final p = tester.renderObject<RenderParagraph>(f);
      final cut = p.didExceedMaxLines;
      final text = p.text.toPlainText();
      mapCompass.value = false;
      compassShown.value = null;
      await done(tester);
      expect(text, contains(tr("The phone reports its compass as inaccurate.")), reason: "premise");
      expect(cut, isFalse, reason: "the note ends in an ellipsis");
    });
  }
}
