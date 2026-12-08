// Review round R7, reviewer A: the owner's road trip, what a person sees. The real App over
// the fake Java side.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_options.dart';
import 'package:bluetooth_gnss/recording_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

List<String> shownTexts(WidgetTester tester) =>
    {for (final e in find.byType(RichText, skipOffstage: false).evaluate()) (e.widget as RichText).text.toPlainText()}.toList();

void main() {
  late FakePlatform fp;

  Future<void> start(WidgetTester tester, Map<String, Object> prefs, {Size size = const Size(1000, 3000)}) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    sessionReceiverName.value = "";
    sessionSeen = false;
    demoSession.value = "";
    sessionRecording.value = RecState.off;
    granted_perm = false;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": glo, ...prefs});
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  Future<void> tick(WidgetTester tester) async {
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> end(WidgetTester tester) async {
    fp.btConnected = false;
    fp.autoReconnecting = false;
    fp.connecting = false;
    await setAppLang(langEn);
    await tester.pumpWidget(const SizedBox());
    for (var i = 0; i < 5; i++) {
      await checkConnectState(); // back to idle for the next test
    }
    demoSession.value = "";
    sessionSeen = false;
  }

  Future<void> tapConnect(WidgetTester tester) async {
    await tester.tap(find.text("Connect to Garmin GLO 2"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    expect(fp.connectCalls, 1, reason: "premise: the service took the connect");
    expect(connectState.value, ConnectState.Connecting, reason: "premise (R6-A2)");
  }

  testWidgets('R7-A1: a check before the service has its connect thread does not put the idle screen back', (tester) async {
    // R6-A2 shows Connecting at the tap; R6-B1 keeps the session through the first checks that
    // still read "no session" (Java answers "connect" before onStartCommand ran). Merged, such a
    // check kept the session's name but wrote the idle state: Connecting -> the idle screen with
    // its Connect button for 2 s -> Connecting again, and a tap on that button is refused with
    // "Already connecting".
    await start(tester, {});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise");
    await tapConnect(tester);
    fp.connecting = false; // the service has not started its connect thread yet
    await tick(tester);
    expect(sessionSeen, isTrue, reason: "premise (R6-B1)");
    expect(connectState.value, ConnectState.Connecting, reason: "the start is still under way");
    expect(find.text("Connect to Garmin GLO 2"), findsNothing, reason: "no Connect button to tap a second time");
    expect(find.text("Connecting to Garmin GLO 2..."), findsOneWidget);
    expect(find.text("Cancel"), findsOneWidget);
    fp.connecting = true; // onStartCommand ran
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting);
    expect(fp.connectCalls, 1);
    await end(tester);
  });

  testWidgets('R7-A1: a start the service never took up is back on the idle screen after the grace, with its reason', (tester) async {
    await start(tester, {});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await tapConnect(tester);
    fp.connecting = false; // the service never took the start up
    for (var i = 0; i < startGraceChecks; i++) {
      await tick(tester);
    }
    expect(connectState.value, ConnectState.Connecting, reason: "premise: the grace");
    // a reason ends a grace at once (R7-B1); here it comes only after the grace ran out
    fp.lastEndReason = "Could not connect to Garmin GLO 2";
    fp.lastEndTs = 1;
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "not Connecting for ever");
    expect(sessionSeen, isFalse);
    expect(find.text("Connect to Garmin GLO 2"), findsOneWidget);
    expect(find.text("Could not connect to Garmin GLO 2"), findsOneWidget, reason: "shown: ${shownTexts(tester)}");
    await end(tester);
  });

  testWidgets('R7-A1: Cancel during the grace is the idle screen at the next check', (tester) async {
    await start(tester, {});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await tapConnect(tester);
    fp.connecting = false; // not started yet
    await tester.tap(find.text("Cancel"));
    await tester.pump();
    expect(fp.disconnectCalls, 1);
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "the person's stop ends the grace");
    expect(sessionSeen, isFalse);
    expect(find.text("Connect to Garmin GLO 2"), findsOneWidget);
    await end(tester);
  });

  testWidgets('R7-A1: a connect refused at once leaves no grace: the next checks follow the service', (tester) async {
    await start(tester, {});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    fp.failing.add("connect");
    await tester.tap(find.text("Connect to Garmin GLO 2"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    fp.failing.remove("connect");
    expect(connectState.value, ConnectState.ReadyToConnect);
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    expect(sessionSeen, isFalse);
    await end(tester);
  });

  testWidgets('R7-A2: the antenna / hold banner has no Latin full stop between its Japanese lines', (tester) async {
    // The lines were joined with ".\n": the first Japanese sentence ended in a Latin "." and the
    // last line had none (also in English: one line with a full stop, one without).
    await start(tester, {"mock_antenna_height_m": "1.80", "mock_hold_kmh": 3});
    for (final lang in [langJa, langEn]) {
      await setAppLang(lang);
      await tester.pumpWidget(PrefService(
          service: app.prefService,
          child: MaterialApp(key: ValueKey(lang), home: const Scaffold(body: SingleChildScrollView(child: MockOptionsBanner())))));
      await tester.pump();
      final banner = shownTexts(tester).where((t) => t.contains("1.80")).toList();
      expect(banner, hasLength(1), reason: "premise: the banner with both lines, shown: ${shownTexts(tester)}");
      final lines = banner.single.split("\n");
      expect(lines, hasLength(2), reason: "premise: antenna and hold");
      for (final l in lines) {
        expect(l.endsWith("."), isFalse, reason: "$lang: '$l'");
      }
      if (lang == langJa) {
        expect(banner.single.replaceAll("1.80", ""), isNot(contains(".")), reason: banner.single);
      }
    }
    await end(tester);
  });
}
