// Review round R9, reviewer A: the owner's road trip, what a person sees. The real App over
// the fake Java side.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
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

List<String> shownTexts(WidgetTester tester) =>
    {for (final e in find.byType(RichText, skipOffstage: false).evaluate()) (e.widget as RichText).text.toPlainText()}.toList();

void main() {
  late FakePlatform fp;
  final js = JavaSide();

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

  testWidgets('R9-A1: a refusal about one receiver is not shown over another receiver chosen after it', (tester) async {
    // "The USB receiver is not plugged in." was held for refusalHoldChecks checks whatever was
    // chosen meanwhile: after Change > Bluetooth the card said it above "Connect to Garmin GLO 2".
    await start(tester, usbPrefs);
    fp.usbDevices = [];
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise: ${connectStatus.value}");
    await tester.tap(find.textContaining("Connect to u-blox GNSS receiver"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.connectCalls, 0, reason: "premise: the service was not started");
    await tick(tester);
    expect(find.text("The USB receiver is not plugged in."), findsOneWidget, reason: "premise (R8-A1): held past a check; shown: ${shownTexts(tester)}");
    // the person taps Change and picks the paired Bluetooth receiver (what the picker saves)
    await app.prefService.set("source", "bt");
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise");
    expect(find.text("Connect to Garmin GLO 2"), findsOneWidget, reason: "premise: the button is for the new receiver");
    expect(find.text("The USB receiver is not plugged in."), findsNothing, reason: "the refusal was about the USB receiver, not this one");
    expect(find.text("Ready to connect"), findsOneWidget, reason: "shown: ${shownTexts(tester)}");
    // and it does not come back when the USB receiver is chosen again
    await app.prefService.set("source", "usb");
    await tick(tester);
    expect(find.text("The USB receiver is not plugged in."), findsNothing);
    expect(find.text("Ready to connect"), findsOneWidget);
    await end(tester);
  });

  testWidgets('R9-A1: the same receiver: the refusal stays for its checks as before (R8-A1)', (tester) async {
    await start(tester, usbPrefs);
    fp.usbDevices = [];
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await tester.tap(find.textContaining("Connect to u-blox GNSS receiver"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    for (var i = 0; i < refusalHoldChecks - 1; i++) {
      await tick(tester);
      expect(find.text("The USB receiver is not plugged in."), findsOneWidget, reason: "check ${i + 1}");
    }
    await tick(tester);
    expect(find.text("Ready to connect"), findsOneWidget);
    await end(tester);
  });

  testWidgets('R9-A1: another Bluetooth receiver chosen after a refused start', (tester) async {
    await start(tester, {});
    fp.bdMap = {glo: "Garmin GLO 2", "66:77:88:99:AA:BB": "Bad Elf GPS Pro"};
    await tester.pumpWidget(const app.App());
    await tick(tester);
    fp.failing.add("connect");
    await tester.tap(find.text("Connect to Garmin GLO 2"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    fp.failing.remove("connect");
    await tick(tester);
    expect(shownTexts(tester).where((t) => t.contains("Could not start the connection")), isNotEmpty, reason: "premise (R8-A1)");
    await app.prefService.set("target_bdaddr", "66:77:88:99:AA:BB");
    await tick(tester);
    expect(find.text("Connect to Bad Elf GPS Pro"), findsOneWidget, reason: "premise");
    expect(shownTexts(tester).where((t) => t.contains("Could not start the connection")), isEmpty, reason: "that start was for the other receiver");
    await app.prefService.set("target_bdaddr", glo);
    await end(tester);
  });
}
