// Review round R7, reviewer B: the session state in connect.dart after R6 merged "Connecting at
// once" (R6-A2) with the start grace (R6-B1). The real App over the fake Java side.
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/recording_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

List<String> shownTexts(WidgetTester tester) =>
    {for (final e in find.byType(RichText, skipOffstage: false).evaluate()) (e.widget as RichText).text.toPlainText()}.toList();

void main() {
  late FakePlatform fp;
  late Directory dir;
  setUp(() {
    dir = Directory.systemTemp.createTempSync("r7b");
  });
  tearDown(() => dir.deleteSync(recursive: true));

  Future<void> start(WidgetTester tester) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    sessionReceiverName.value = "";
    sessionSeen = false;
    sessionRecording.value = RecState.off;
    linkedRecording.value = RecState.off;
    granted_perm = false;
    mockStatusReset();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    fp.traceFile = File("${dir.path}/app_trace.txt")..writeAsStringSync("");
    app.log_dir = dir.path;
    await initPrefs({"target_bdaddr": glo});
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
    tester.view.physicalSize = const Size(1000, 3000);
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
    fp.connecting = false;
    fp.autoReconnecting = false;
    fp.lastEndReason = "";
    await tester.pumpWidget(const SizedBox());
    for (var i = 0; i < 5; i++) {
      await checkConnectState(); // back to idle for the next test
    }
  }

  testWidgets('R7-B1: a check before the service has its connect thread keeps the Connecting screen', (tester) async {
    // connect() shows Connecting at once (R6-A2), and Java answers before the service has its
    // connect thread (R6-B1). A 2 s check in that gap kept the session's name but put the idle
    // screen back: Connect button again (a second tap = a second connect), Cancel gone, then
    // Connecting again at the next check.
    await start(tester);
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise");
    await tester.tap(find.text("Connect to Garmin GLO 2"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    expect(fp.connectCalls, 1, reason: "premise: the service took the connect");
    expect(connectState.value, ConnectState.Connecting, reason: "premise (R6-A2)");

    fp.connecting = false; // onStartCommand has not run yet
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting, reason: "the start is still on its way");
    expect(find.text("Connect to Garmin GLO 2"), findsNothing, reason: "no Connect button to tap a second time");
    expect(find.text("Cancel"), findsOneWidget);
    expect(find.text("Connecting to Garmin GLO 2..."), findsOneWidget, reason: "shown: ${shownTexts(tester)}");

    fp.connecting = true; // onStartCommand ran
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting);
    expect(fp.connectCalls, 1);
    await end(tester);
  });

  testWidgets('R7-B1: a start the service never took up is back on the idle screen after the grace', (tester) async {
    await start(tester);
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await connect();
    fp.connecting = false;
    for (var i = 0; i < startGraceChecks; i++) {
      await tick(tester);
      expect(connectState.value, ConnectState.Connecting, reason: "check ${i + 1} of the grace");
    }
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    expect(sessionSeen, isFalse);
    expect(find.text("Connect to Garmin GLO 2"), findsOneWidget);
    await end(tester);
  });

  testWidgets('R7-B1: a start that ended with a reason is not held; Cancel in the gap is the idle screen at the next check', (tester) async {
    await start(tester);
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await connect();
    fp.connecting = false;
    fp.lastEndReason = "Could not connect"; // the try ran and failed between two checks
    fp.lastEndTs = 1;
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "the session is over and said why");
    expect(sessionSeen, isFalse);
    expect(find.textContaining("Could not connect"), findsWidgets, reason: "shown: ${shownTexts(tester)}");

    fp.lastEndReason = "";
    await tick(tester);
    await connect();
    fp.connecting = false;
    await tester.pump();
    await tester.tap(find.text("Cancel"));
    await tester.pump();
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    expect(sessionSeen, isFalse);
    await end(tester);
  });
}
