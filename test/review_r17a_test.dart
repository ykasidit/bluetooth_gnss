// Review round R17, reviewer A (UI and truthful text). Real widgets over the fake Java side;
// one test per finding (R17-An), each failing on e2bbacf.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/status_logic.dart';
import 'package:bluetooth_gnss/text_fit.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

void main() {
  late FakePlatform fp;
  Future<void> start(WidgetTester tester, String lang) async {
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
    tester.view.physicalSize = const Size(412, 6000);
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

  Finder dateUsed() => find.byWidgetPredicate((w) => w is PhraseText && w.parts.join() == tr("Date used"));

  // R17-A1: a receiver past its GPS week rollover gives a date 1024 weeks back. Since R16-C2 the
  // service corrects it in the time it sends to Android and writes to the recordings
  // (bluetooth_gnss_service.setMock, gnss_time.eras_behind) and tells the app with the event
  // key gnss_week_rollover. The Position section still showed only the receiver's own date
  // (ANY_rmc_ts: 2007-04-25 for 2026-12-09) and said nothing: the date on screen was not the
  // date in the person's recording or in the app they navigate with, with no word why.
  for (final lang in const [langEn, langJa]) {
    testWidgets('R17-A1 $lang: a corrected GPS week rollover is said beside the receiver\'s date', (tester) async {
      await start(tester, lang);
      final java = JavaSide();
      final trueMs = DateTime.utc(2026, 12, 9, 8, 12, 40).millisecondsSinceEpoch;
      final rxMs = trueMs - gpsEraMs; // what the receiver says: 2007-04-25
      final now = DateTime.now().millisecondsSinceEpoch;
      fp.btConnected = true;
      await tester.pumpWidget(const app.App());
      await tick(tester);
      await send(tester, java.event(100, rxMs, now)..addAll({"gnss_week_rollover": 1, "mock_location_gnss_ts": trueMs}));
      await tick(tester);
      var s = texts(find.byType(PositionSection));
      expect(s, contains("2007-04-25"), reason: "premise: the receiver's own date is shown as it came");
      expect(s, contains("2026-12-09"), reason: "the date the app sends and records is not on screen");
      expect(find.byKey(const ValueKey("week_rollover_note")), findsOneWidget, reason: "nothing says why the two dates differ");
      expect(dateUsed(), findsOneWidget);
      expect(s, contains("1024"));
      // a later fix without the key (the receiver's date is right again): the note leaves
      await send(tester, java.event(101, trueMs + 1000, now + 1000));
      s = texts(find.byType(PositionSection));
      final gone = dateUsed().evaluate().isEmpty;
      await done(tester);
      expect(s, isNot(contains("2007-04-25")));
      expect(find.byKey(const ValueKey("week_rollover_note")), findsNothing);
      expect(gone, isTrue);
    });
  }

  test('R17-A1: the correction is taken only as the service sends it', () {
    const t = 1177488760000; // 2007-04-25
    expect(rolloverCorrectedMs(t, 1), t + gpsEraMs);
    expect(rolloverCorrectedMs(t, 2), t + 2 * gpsEraMs);
    expect(gpsEraMs, 619315200000, reason: "Java gnss_time.ERA_MS");
    // none, or anything the service never sends: no second date
    for (final Object? bad in [null, 0, -1, 3, 1.0, "1", true, double.nan, <int>[1]]) {
      expect(rolloverCorrectedMs(t, bad), isNull, reason: "$bad");
    }
    for (final Object? noTime in [null, 0, -5, "x", 1.5]) {
      expect(rolloverCorrectedMs(noTime, 1), isNull, reason: "$noTime");
    }
  });
}
