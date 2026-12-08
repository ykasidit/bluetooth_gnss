// Review round R8, reviewer B: the session state in connect.dart as it stands after R7 (`held`
// over the start gap, a reason ends the grace), every path once. The real App over the fake
// Java side.
import 'dart:async';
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
const gloName = "Garmin GLO 2";
const lost = "Lost the connection to Garmin GLO 2";

List<String> shownTexts(WidgetTester tester) =>
    {for (final e in find.byType(RichText, skipOffstage: false).evaluate()) (e.widget as RichText).text.toPlainText()}.toList();

void main() {
  late FakePlatform fp;
  late Directory dir;
  setUp(() {
    dir = Directory.systemTemp.createTempSync("r8b");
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
    fp.bdMap = {glo: gloName};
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
    fp.hold = null;
    fp.btConnected = false;
    fp.connecting = false;
    fp.autoReconnecting = false;
    fp.lastEndReason = "";
    await tester.pumpWidget(const SizedBox());
    for (var i = 0; i < 5; i++) {
      await checkConnectState(); // back to idle for the next test
    }
  }

  Future<void> tapConnect(WidgetTester tester) async {
    await tester.tap(find.text("Connect to $gloName"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    expect(connectState.value, ConnectState.Connecting, reason: "premise (R6-A2)");
  }

  String trace() => fp.traceFile!.readAsStringSync();

  testWidgets('R8-B: the last session\'s reason, re-read by a check in flight at the tap, does not end the new start', (tester) async {
    // The idle screen shows why the last session ended. A check asks Java for that reason,
    // the person taps Connect (connect() clears it on both sides), then the check's answer
    // arrives with the old reason. The next check, in the start gap, must not take it for
    // this start's end.
    await start(tester);
    fp.lastEndReason = lost;
    fp.lastEndTs = 5;
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(find.text(lost), findsOneWidget, reason: "premise, shown: ${shownTexts(tester)}");

    final late = Completer<void>();
    var held = 0;
    Map<String, Object?>? old;
    fp.hold = (m) {
      if (m == "get_last_end" && held++ == 0) {
        old = {"reason": fp.lastEndReason, "ts": fp.lastEndTs}; // what Java read before the clear
        return late.future;
      }
      return null;
    };
    final check = checkConnectState();
    await tester.pump();
    expect(held, 1, reason: "premise: the check waits for the reason");
    final c = connect();
    await tester.pump();
    expect(fp.lastEndReason, "", reason: "premise: connect() cleared the service's reason");
    fp.lastEndReason = old!["reason"]! as String; // the held call answers what it read
    fp.lastEndTs = old!["ts"]! as int;
    late.complete();
    await check;
    fp.lastEndReason = "";
    fp.lastEndTs = 0;
    await c;
    await tester.pump();
    expect(lastEnd.value.$1, lost, reason: "premise: the late answer put the old reason back in the app");
    expect(fp.connectCalls, 1);
    expect(connectState.value, ConnectState.Connecting);

    fp.connecting = false; // the start gap
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting, reason: "the old reason is not this start's");
    expect(sessionSeen, isTrue);
    expect(lastEnd.value.$1, "", reason: "the service has none");
    expect(find.text("Connecting to $gloName..."), findsOneWidget);
    fp.connecting = true;
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting);
    await end(tester);
  });

  testWidgets('R8-B: one held check, then the start fails with its reason: idle at once, reason shown, logged once', (tester) async {
    await start(tester);
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await tapConnect(tester);
    fp.connecting = false;
    await tick(tester); // gap
    expect(connectState.value, ConnectState.Connecting);
    fp.lastEndReason = "Could not connect to $gloName";
    fp.lastEndTs = 9;
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    expect(sessionSeen, isFalse);
    expect(sessionReceiverName.value, "");
    expect(find.text("Could not connect to $gloName"), findsOneWidget);
    expect(find.text("Connect to $gloName"), findsOneWidget);
    // a second Connect is taken: nothing of the first start is left
    await tapConnect(tester);
    expect(fp.connectCalls, 2);
    expect(lastEnd.value.$1, "", reason: "connect() cleared the first start's reason");
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting);
    expect("ui state: ReadyToConnect -> Connecting".allMatches(trace()).length, 2, reason: trace());
    expect("ui state: Connecting -> ReadyToConnect".allMatches(trace()).length, 1, reason: trace());
    await end(tester);
  });

  testWidgets('R8-B: a held check writes no state change, and no grace is left once the service has the session', (tester) async {
    await start(tester);
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await tapConnect(tester);
    fp.connecting = false;
    await tick(tester);
    await tick(tester);
    expect(trace(), isNot(contains("Connecting -> ")), reason: "no state change in the gap");
    fp.connecting = true;
    await tick(tester); // the service has it: the grace is over
    fp.connecting = false; // the try ended
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "no grace left from the start");
    expect(sessionSeen, isFalse);
    await end(tester);
  });

  testWidgets('R8-B: link lost with auto-reconnect is Connecting then Connected again; without it, idle with the reason', (tester) async {
    await start(tester);
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await tapConnect(tester);
    fp.connecting = false;
    fp.btConnected = true;
    await tick(tester);
    expect(connectState.value, ConnectState.Connected);
    expect(sessionReceiverName.value, gloName);

    // with auto-reconnect: between two tries
    fp.btConnected = false;
    fp.autoReconnecting = true;
    fp.lastEndReason = lost;
    fp.lastEndTs = 3;
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting);
    expect(sessionSeen, isTrue);
    expect(find.text("Connecting to $gloName..."), findsOneWidget, reason: "shown: ${shownTexts(tester)}");
    expect(find.text("Cancel"), findsOneWidget);
    fp.btConnected = true;
    fp.lastEndReason = ""; // the service clears it at link-up (on_rfcomm_connected)
    await tick(tester);
    expect(connectState.value, ConnectState.Connected);
    expect(lastEnd.value.$1, "", reason: "linked again: the drop is old news");

    // without: the session is over
    fp.btConnected = false;
    fp.autoReconnecting = false;
    fp.lastEndReason = lost;
    fp.lastEndTs = 4;
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    expect(sessionSeen, isFalse);
    expect(find.text(lost), findsOneWidget, reason: "shown: ${shownTexts(tester)}");
    expect(find.text("Connect to $gloName"), findsOneWidget);
    await end(tester);
  });

  testWidgets('R8-B: a session the service started, and the app opened on a running one, follow the service', (tester) async {
    await start(tester);
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    fp.connecting = true; // Tasker / boot
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting);
    expect(find.text("Cancel"), findsOneWidget);
    expect(fp.connectCalls, 0);
    fp.connecting = false;
    fp.btConnected = true;
    await tick(tester);
    expect(connectState.value, ConnectState.Connected);
    expect(sessionSeen, isTrue);
    expect(sessionReceiverName.value, gloName);
    // the person's Disconnect: idle at the next check, no reason
    await disconnect();
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    expect(sessionSeen, isFalse);
    expect(lastEnd.value.$1, "");
    await end(tester);

    // the app opened (Loading) on a session that is already connected
    await start(tester);
    fp.btConnected = true;
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(connectState.value, ConnectState.Connected);
    expect(sessionSeen, isTrue);
    expect(sessionReceiverName.value, gloName);
    await end(tester);
  });

  testWidgets('R8-B: Cancel in the gap while a check is in flight: idle at the next check, and the next Connect has its full grace', (tester) async {
    await start(tester);
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await tapConnect(tester);
    fp.connecting = false;
    final late = Completer<void>();
    var held = 0;
    fp.hold = (m) => m == "battery_optimization_ignored" && held++ == 0 ? late.future : null;
    final check = checkConnectState();
    await tester.pump();
    expect(held, 1, reason: "premise");
    // Cancel; disconnect() waits for the check in flight (R8-A3), so the held answer comes after the tap.
    final cancel = disconnect();
    await tester.pump();
    late.complete();
    await cancel;
    await check;
    await tester.pump();
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    expect(sessionSeen, isFalse);

    await tapConnect(tester);
    fp.connecting = false;
    for (var i = 0; i < startGraceChecks; i++) {
      await tick(tester);
      expect(connectState.value, ConnectState.Connecting, reason: "check ${i + 1}");
    }
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    await end(tester);
  });
}
