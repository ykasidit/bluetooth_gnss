// Review round R6, reviewer A: the owner's road trip, what a person sees. The real App over
// the fake Java side.
import 'dart:async';

import 'package:bluetooth_gnss/banners.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_options_logic.dart';
import 'package:bluetooth_gnss/recording_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

List<String> shownTexts(WidgetTester tester) =>
    {for (final e in find.byType(RichText, skipOffstage: false).evaluate()) (e.widget as RichText).text.toPlainText()}.toList();

List<String> claims(WidgetTester tester) =>
    [for (final t in shownTexts(tester)) if (t.contains("sent to other apps") || t.contains("shown and recorded here")) t];

void main() {
  late FakePlatform fp;
  final js = JavaSide();
  var simT = 100.0;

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
    js.reset();
    js.sendSats = true;
  }

  Future<void> tick(WidgetTester tester) async {
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> fixes(WidgetTester tester, int n, {Map<String, Object?> extra = const {}}) async {
    for (var i = 0; i < n; i++) {
      final now = DateTime.now().millisecondsSinceEpoch;
      fp.send({...js.event(simT, now, now), ...extra});
      simT += 0.1;
      await tester.pump(const Duration(milliseconds: 100));
    }
  }

  Future<void> end(WidgetTester tester) async {
    fp.btConnected = false;
    fp.autoReconnecting = false;
    fp.connecting = false;
    await setAppLang(langEn);
    await tester.pumpWidget(const SizedBox());
    demoSession.value = "";
    sessionSeen = false;
  }

  const shiftPrefs = {"mock_lat_offset_meters": "250.0", "mock_antenna_height_m": "1.80", "mock_hold_kmh": 3};

  testWidgets('R6-A1: a DEMO replay shown here only: no banner says a position is sent to other apps', (tester) async {
    // The service's setMock returns before the offset, the antenna height and the hold for a
    // DEMO replay without "Send DEMO positions to other apps": nothing is sent, moved or held.
    // "Send positions to Android" is on (its default), so the banners said "sent to other apps".
    await start(tester, {"source": "demo", "demo_mock": false, "mock_send": true, ...shiftPrefs});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise");
    expect(find.byIcon(Icons.warning_amber), findsNWidgets(2), reason: "premise: both banners are up before connecting");
    // before connecting: the session this button starts sends nothing either
    expect(claims(tester), isEmpty, reason: "idle, DEMO shown here only");
    await connect();
    fp.connecting = false;
    fp.btConnected = true;
    fp.demoSession = "local";
    await tick(tester);
    await fixes(tester, 5, extra: {"mock_location_set_ts": 0, "mock_demo_not_sent": true});
    await tick(tester);
    expect(find.text("DEMO - positions from a recorded file, shown here only"), findsOneWidget, reason: "premise");
    expect(claims(tester), isEmpty, reason: "nothing is sent, and nothing is moved or held, in a DEMO shown here only");
    expect(find.text("A test offset is set. It does not move a DEMO replay shown here only"), findsOneWidget);
    expect(find.textContaining("Antenna height 1.80 m is set. It is not subtracted in a DEMO replay shown here only"), findsOneWidget);
    expect(find.textContaining("Hold below 3 km/h is set. A DEMO replay shown here only is not held"), findsOneWidget);
    await end(tester);
  });

  testWidgets('R6-A1: a DEMO replay sent to other apps, and a real receiver after a DEMO: the banners keep their words', (tester) async {
    await start(tester, {"source": "demo", "demo_mock": true, "mock_send": true, ...shiftPrefs});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await connect();
    fp.connecting = false;
    fp.btConnected = true;
    fp.demoSession = "sent";
    await tick(tester);
    await fixes(tester, 5);
    await tick(tester);
    expect(find.text("A test offset moves the position sent to other apps"), findsOneWidget);
    expect(find.textContaining("Antenna height 1.80 m is subtracted from the altitude sent to other apps"), findsOneWidget);
    // the session ends; a real receiver is chosen: the last session's DEMO does not stick
    fp.btConnected = false;
    demoSession.value = "local"; // as a DEMO shown here only leaves it
    await app.prefService.set("source", "bt");
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    await tester.pump();
    expect(find.text("A test offset moves the position sent to other apps"), findsOneWidget);
    await end(tester);
  });

  test('R6-A1: the wordings, pure and in Japanese', () {
    Object? get(String k) => {prefMockSend: true, prefMockAntennaH: "2.0", prefMockHoldKmh: 5}[k];
    expect(mockShiftNotices(get, demo: "local").join(), isNot(contains("other apps")));
    expect(mockShiftNotices(get, demo: "local"), hasLength(2));
    expect(mockShiftNotices(get, demo: "sent").join(), contains("sent to other apps"));
    expect(mockShiftNotices(get, demo: "garbage").join(), contains("sent to other apps"));
    expect(mockShiftNotices((k) => null, demo: "local"), isEmpty, reason: "nothing set: no banner");
    expect(offsetNotice(true, demo: "local"), isNot(contains("sent to other apps")));
    expect(offsetNotice(false, demo: "local"), isNot(contains("recorded here")));
    expect(offsetNotice(true), contains("sent to other apps"));
    expect(offsetNotice(false, demo: "sent"), contains("shown and recorded here"), reason: "the send switch still rules a DEMO that may be sent");
    for (final en in [
      "A test offset is set. It does not move a DEMO replay shown here only",
      "Antenna height {h} m is set. It is not subtracted in a DEMO replay shown here only",
      "Hold below {k} km/h is set. A DEMO replay shown here only is not held",
    ]) {
      expect(jaText[en], isNotNull, reason: en);
      expect(jaText[en], isNot(contains("他のアプリ")), reason: en);
    }
  });

  testWidgets('R6-A2: after the Connect tap the screen is the Connecting screen at once', (tester) async {
    // The service took the connect; the idle screen with its Connect button stayed until the
    // next 2 s check, and a second tap in that window put "Already connecting, please wait..."
    // in the status line.
    await start(tester, {});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise");
    await tester.tap(find.text("Connect to Garmin GLO 2"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100)); // well inside the 2 s of the next check
    await tester.pump(const Duration(milliseconds: 100));
    expect(fp.connectCalls, 1, reason: "premise: the service took the connect");
    expect(connectState.value, ConnectState.Connecting, reason: "the service is connecting and the idle screen is still up");
    expect(find.text("Connect to Garmin GLO 2"), findsNothing, reason: "no Connect button to tap a second time");
    expect(find.text("Cancel"), findsOneWidget, reason: "the way to stop it is on screen");
    expect(find.text("Connecting to Garmin GLO 2..."), findsOneWidget);
    expect(shownTexts(tester).where((t) => t.contains("Already connecting")), isEmpty);
    // the check that follows agrees
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting);
    expect(fp.connectCalls, 1);
    await end(tester);
  });

  testWidgets('R6-A2: a refused connect stays on the idle screen with its reason; a check in flight does not undo Connecting', (tester) async {
    await start(tester, {});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    fp.failing.add("connect");
    await tester.tap(find.text("Connect to Garmin GLO 2"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    expect(connectState.value, ConnectState.ReadyToConnect);
    expect(shownTexts(tester).where((t) => t.contains("Could not start the connection")), isNotEmpty);
    fp.failing.remove("connect");

    // a 2 s check that read "not connecting" before the tap ends after it
    final gate = Completer<void>();
    fp.hold = (m) => m == "is_auto_reconnecting" ? gate.future : null;
    final check = checkConnectState();
    await tester.pump(const Duration(milliseconds: 50));
    fp.hold = null;
    final tap = onConnectTap(() async => null);
    await tester.pump(const Duration(milliseconds: 50));
    expect(fp.connectCalls, 1, reason: "premise: the tap's connect ran while the older check waits");
    gate.complete();
    await check;
    await tap;
    await tester.pump();
    expect(connectState.value, ConnectState.Connecting, reason: "the older check read the service as it was before the tap");
    await end(tester);
  });
  testWidgets('R6-A4: the offset banner keeps its sentence readable on a small phone at text 1.5', (tester) async {
    // "Remove offset" sat beside the sentence (ListTile trailing): at 360 px and text 1.5 the
    // sentence was left a column that broke words in the middle ("po / sition", "re / corded").
    // Its neighbour, the antenna / hold banner, already has its button under the text.
    await start(tester, {"mock_send": false, "mock_lat_offset_meters": "250.0"}, size: const Size(360, 640));
    tester.platformDispatcher.textScaleFactorTestValue = 1.5;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    await tester.pumpWidget(const MaterialApp(home: Scaffold(body: SingleChildScrollView(child: OffsetBanner()))));
    await tester.pump();
    final sentence = find.text("A test offset moves the position shown and recorded here");
    expect(sentence, findsOneWidget);
    expect(find.text("Remove offset"), findsOneWidget);
    expect(tester.getSize(sentence).width, greaterThan(220), reason: "the sentence's column on a 360 px screen");
    expect(tester.takeException(), isNull);
    // the button still removes the offset
    await tester.tap(find.text("Remove offset"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    expect(app.prefService.get("mock_lat_offset_meters"), "0.0");
    expect(sentence, findsNothing);
    await tester.pumpWidget(const SizedBox());
  });
}
