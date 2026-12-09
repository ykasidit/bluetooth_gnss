// Review round R8, reviewer A: the owner's road trip, what a person sees. The real App over
// the fake Java side.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_options_logic.dart';
import 'package:bluetooth_gnss/recording_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";
const usbPrefs = <String, Object>{
  "source": "usb",
  "usb_device_name": "/dev/bus/usb/001/004",
  "usb_vendor_id": "5446",
  "usb_product_id": "425",
  "usb_product_name": "u-blox GNSS receiver",
};
const otherAppsLine = "Other apps get a position only while this app is connected.";

List<String> shownTexts(WidgetTester tester) =>
    {for (final e in find.byType(RichText, skipOffstage: false).evaluate()) (e.widget as RichText).text.toPlainText()}.toList();

void main() {
  late FakePlatform fp;
  final js = JavaSide();
  var simT = 100.0;

  Future<void> start(WidgetTester tester, Map<String, Object> prefs, {Size size = const Size(1000, 3000)}) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    connectStatus.value = "";
    lastEnd.value = ("", 0);
    sessionReceiverName.value = "";
    sessionSeen = false;
    demoSession.value = "";
    sessionRecording.value = RecState.off;
    granted_perm = false;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({...expAllOn, "target_bdaddr": glo, "source": "bt", "mock_send": true, "demo_mock": false, ...prefs});
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    js.reset();
  }

  Future<void> tick(WidgetTester tester) async {
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> fixes(WidgetTester tester, int n) async {
    for (var i = 0; i < n; i++) {
      final now = DateTime.now().millisecondsSinceEpoch;
      fp.send(js.event(simT, now, now));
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
    for (var i = 0; i < refusalHoldChecks + 2; i++) {
      await checkConnectState(); // back to idle for the next test
    }
    await app.prefService.set("source", "bt");
    await app.prefService.set("mock_send", true);
    demoSession.value = "";
    sessionSeen = false;
  }

  testWidgets('R8-A1: USB receiver not plugged in at Connect: the reason stays on screen past the next check', (tester) async {
    // The idle screen's catch wrote the reason into connectStatus; the next 2 s check wrote
    // "Ready to connect" over it: the tap seemed to do nothing, its reason shown for 0-2 s.
    await start(tester, usbPrefs);
    fp.usbDevices = [];
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise: ${connectStatus.value}");
    await tester.tap(find.textContaining("Connect to u-blox GNSS receiver"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.connectCalls, 0, reason: "premise: the service was not started");
    expect(find.text("The USB receiver is not plugged in."), findsOneWidget, reason: "premise: said at the tap; shown: ${shownTexts(tester)}");
    await tick(tester);
    expect(find.text("The USB receiver is not plugged in."), findsOneWidget, reason: "one check later (at most 2 s) the reason is gone");
    expect(find.text("Ready to connect"), findsNothing);
    await tick(tester);
    expect(find.text("The USB receiver is not plugged in."), findsOneWidget);
    // not for good: the cable may be in by now
    for (var i = 0; i < refusalHoldChecks; i++) {
      await tick(tester);
    }
    expect(find.text("The USB receiver is not plugged in."), findsNothing, reason: "an old refusal does not stay for ever");
    expect(find.text("Ready to connect"), findsOneWidget);
    await end(tester);
  });

  testWidgets('R8-A1: a start the service refused: "Could not start the connection" stays past the next check, in Japanese too', (tester) async {
    await start(tester, {});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    fp.failing.add("connect");
    await tester.tap(find.text("Connect to Garmin GLO 2"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    fp.failing.remove("connect");
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise");
    expect(shownTexts(tester).where((t) => t.contains("Could not start the connection")), isNotEmpty, reason: "premise (R6-A2)");
    await tick(tester);
    expect(shownTexts(tester).where((t) => t.contains("Could not start the connection")), isNotEmpty, reason: "gone at the next check");
    await setAppLang(langJa);
    await tick(tester);
    expect(shownTexts(tester).where((t) => t.contains("Could not start") || t.contains("Ready to connect")), isEmpty,
        reason: "shown in the chosen language: ${connectStatus.value}");
    expect(find.text(trFromIn(langJa, connectStatus.value)), findsOneWidget);
    await end(tester);
  });

  testWidgets('R8-A1: a refusal is over at the next tap that connects, and when the setup is no longer ready', (tester) async {
    await start(tester, usbPrefs);
    fp.usbDevices = [];
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await tester.tap(find.textContaining("Connect to u-blox GNSS receiver"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(find.text("The USB receiver is not plugged in."), findsOneWidget, reason: "premise");
    // the setup is no longer ready (mock location app unset): its own instruction is the status
    fp.mockApp = false;
    await tick(tester);
    expect(connectState.value, ConnectState.PendingRequirements);
    expect(find.text("Set Bluetooth GNSS as the mock location app."), findsOneWidget);
    fp.mockApp = true;
    await tick(tester);
    expect(find.text("Ready to connect"), findsOneWidget, reason: "the old refusal does not come back");
    // refused again, then plugged in: the tap connects and nothing of the refusal stays
    await tester.tap(find.textContaining("Connect to u-blox GNSS receiver"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(find.text("The USB receiver is not plugged in."), findsOneWidget, reason: "premise");
    fp.usbDevices = [
      {"name": "/dev/bus/usb/001/007", "vendor_id": 5446, "product_id": 425, "has_permission": true, "cdc": true},
    ];
    await tester.tap(find.textContaining("Connect to u-blox GNSS receiver"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.connectCalls, 1);
    expect(connectState.value, ConnectState.Connecting);
    expect(shownTexts(tester).where((t) => t.contains("not plugged in")), isEmpty);
    await tester.tap(find.text("Cancel"));
    await tester.pump();
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    expect(find.text("Ready to connect"), findsOneWidget, reason: "the refusal before the session does not come back after it");
    await end(tester);
  });

  testWidgets('R8-A2: the idle screen does not promise other apps a position the session will not send', (tester) async {
    // "Other apps get a position only while this app is connected." stood above the checklist
    // also with "Send positions to Android" off and for a DEMO replay shown here only: connected,
    // the status then says nothing is sent.
    await start(tester, {"mock_send": false});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise");
    expect(find.text(otherAppsLine), findsNothing, reason: "sending is off: connected or not, other apps get nothing");
    expect(find.text("Sending to Android is turned off in Settings: other apps get no position from this app."), findsOneWidget, reason: "said before connecting; shown: ${shownTexts(tester)}");

    await app.prefService.set("mock_send", true);
    await app.prefService.set("source", "demo");
    await tick(tester);
    await tester.pump();
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise");
    expect(find.text(otherAppsLine), findsNothing, reason: "a DEMO replay shown here only sends nothing");
    expect(find.text("DEMO replay shown here only: other apps get no position from it."), findsOneWidget, reason: "shown: ${shownTexts(tester)}");

    // a DEMO sent to other apps, and a real receiver with sending on: the line as before
    await app.prefService.set("demo_mock", true);
    await tick(tester);
    await tester.pump();
    expect(find.text(otherAppsLine), findsOneWidget);
    await app.prefService.set("demo_mock", false);
    await app.prefService.set("source", "bt");
    await tick(tester);
    await tester.pump();
    expect(find.text(otherAppsLine), findsOneWidget);
    expect(find.textContaining("turned off in Settings"), findsNothing);

    // Japanese
    expect(trIn(langJa, "Sending to Android is turned off in Settings: other apps get no position from this app.", const {}), isNot(contains("Sending")));
    expect(trIn(langJa, "DEMO replay shown here only: other apps get no position from it.", const {}), isNot(contains("replay")));
    // the rule
    expect(idleSendKind("", true), "sends");
    expect(idleSendKind("", null), "sends", reason: "never set = on");
    expect(idleSendKind("", false), "off");
    expect(idleSendKind("sent", true), "sends");
    expect(idleSendKind("sent", false), "off", reason: "a DEMO sent to other apps goes through the same switch");
    expect(idleSendKind("local", true), "demo");
    expect(idleSendKind("local", false), "demo");
    expect(idleSendKind("", "garbage"), "sends");
    expect(idleNoSendText("sends"), "");
    expect(idleNoSendText("x"), "");
    await end(tester);
  });

  testWidgets('R8-A3: after the Disconnect tap the screen no longer says "Sending location to your apps"', (tester) async {
    // disconnect() left the screen to the next 2 s check: until then the status block went on
    // saying "Sending location to your apps" with its Disconnect button over a closed session.
    await start(tester, {});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await connect();
    fp.connecting = false;
    fp.btConnected = true;
    await tick(tester);
    await fixes(tester, 5);
    await tick(tester);
    expect(find.text("Sending location to your apps"), findsOneWidget, reason: "premise");
    await tester.tap(find.byTooltip("Disconnect"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    expect(fp.disconnectCalls, 1, reason: "premise");
    expect(find.text("Sending location to your apps"), findsNothing, reason: "the service closed the session at the tap");
    expect(connectState.value, ConnectState.ReadyToConnect);
    expect(find.text("Connect to Garmin GLO 2"), findsOneWidget);
    await end(tester);
  });

  testWidgets('R8-A3: a Disconnect the service did not carry out leaves the screen with the service', (tester) async {
    await start(tester, {});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await connect();
    fp.connecting = false;
    fp.btConnected = true;
    await tick(tester);
    fp.failing.add("disconnect");
    await tester.tap(find.byTooltip("Disconnect"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    fp.failing.remove("disconnect");
    expect(connectState.value, ConnectState.Connected, reason: "the session is still there: so is its screen");
    expect(find.byTooltip("Disconnect"), findsOneWidget);
    await end(tester);
  });
}
