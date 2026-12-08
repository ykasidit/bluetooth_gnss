// Review round R9, reviewer B: Dart correctness and privacy. The real App over the fake Java side.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_options_logic.dart';
import 'package:bluetooth_gnss/output_settings.dart';
import 'package:bluetooth_gnss/recording_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";
const noPositionLine = "Sending to Android is turned off in Settings: other apps get no position from this app.";
const nmeaLine =
    "Sending to Android is turned off in Settings: apps that use Android's location get no position from this app. The NMEA output is on: while connected it sends the receiver's sentences.";

List<String> shownTexts(WidgetTester tester) =>
    {for (final e in find.byType(RichText, skipOffstage: false).evaluate()) (e.widget as RichText).text.toPlainText()}.toList();

void main() {
  late FakePlatform fp;

  Future<void> start(WidgetTester tester, Map<String, Object> prefs) async {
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
    await initPrefs({
      "target_bdaddr": glo,
      "source": "bt",
      "mock_send": true,
      "demo_mock": false,
      "nmea_out_server": false,
      "nmea_out_client": false,
      "nmea_out_client_host": "",
      "nmea_out_port": "10110",
      ...prefs
    });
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
    await tester.pumpWidget(const SizedBox());
    for (final k in ["nmea_out_server", "nmea_out_client"]) {
      await app.prefService.set(k, false);
    }
    await app.prefService.set("nmea_out_client_host", "");
    await app.prefService.set("nmea_out_port", "10110");
    await app.prefService.set("source", "bt");
    await app.prefService.set("mock_send", true);
    await app.prefService.set("demo_mock", false);
    await checkConnectState();
  }

  testWidgets('R9-B1: with sending off and the NMEA output on, the idle screen does not say other apps get no position', (tester) async {
    // R8-A2's line for "Send positions to Android" off says "other apps get no position from this
    // app". The NMEA output has its own switch (WP6, R2-B, R3-A): the session Connect starts
    // sends the receiver's sentences - positions - to the apps that read it.
    await start(tester, {"mock_send": false, "nmea_out_server": true});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise");
    expect(outputArgs(app.prefService)["nmea_out_server"], true, reason: "premise: the session would start the output");
    expect(find.text(noPositionLine), findsNothing, reason: "the NMEA output will send positions; shown: ${shownTexts(tester)}");
    expect(find.text(nmeaLine), findsOneWidget, reason: "shown: ${shownTexts(tester)}");

    // the output switched off in Settings (no checklist row changes): the line follows at the next check
    await app.prefService.set("nmea_out_server", false);
    await tick(tester);
    expect(find.text(noPositionLine), findsOneWidget, reason: "nothing leaves the app now; shown: ${shownTexts(tester)}");
    expect(find.text(nmeaLine), findsNothing);

    // a client with a usable host is an output too; one without a host is not (Java from_args)
    await app.prefService.set("nmea_out_client", true);
    await tick(tester);
    expect(find.text(noPositionLine), findsOneWidget, reason: "no host: the client stays off");
    await app.prefService.set("nmea_out_client_host", "192.168.1.20");
    await tick(tester);
    expect(find.text(nmeaLine), findsOneWidget, reason: "shown: ${shownTexts(tester)}");

    // a DEMO replay shown here only: the service starts no output for it
    await app.prefService.set("source", "demo");
    await tick(tester);
    expect(find.text("DEMO replay shown here only: other apps get no position from it."), findsOneWidget, reason: "shown: ${shownTexts(tester)}");
    await end(tester);
  });

  test('R9-B1: the rule, as Java nmea_out_rules.from_args / any()', () {
    Map<String, Object?> a({Object? server = false, Object? port = "10110", Object? client = false, Object? host = "", Object? cport = "10110", Object? s = "GGA,RMC"}) =>
        {"nmea_out_server": server, "nmea_out_port": port, "nmea_out_client": client, "nmea_out_client_host": host, "nmea_out_client_port": cport, "nmea_out_sentences": s};
    expect(nmeaOutWanted(a()), false);
    expect(nmeaOutWanted(a(server: true)), true);
    expect(nmeaOutWanted(a(server: true, s: "")), false, reason: "no sentence chosen: nothing to send");
    expect(nmeaOutWanted(a(server: true, port: "80")), false, reason: "a port the service refuses");
    expect(nmeaOutWanted(a(server: true, port: "x")), false);
    expect(nmeaOutWanted(a(server: "garbage")), false);
    expect(nmeaOutWanted(a(client: true)), false, reason: "no host");
    expect(nmeaOutWanted(a(client: true, host: "http://x/")), false, reason: "a URL is not a host");
    expect(nmeaOutWanted(a(client: true, host: "pc.local")), true);
    expect(nmeaOutWanted(a(client: true, host: "pc.local", cport: "0")), false);
    expect(nmeaOutWanted(const {}), false);

    expect(idleSendKind("", false, nmeaOut: true), "nmea");
    expect(idleSendKind("sent", false, nmeaOut: true), "nmea", reason: "a DEMO sent to other apps goes out too");
    expect(idleSendKind("", false), "off");
    expect(idleSendKind("", true, nmeaOut: true), "sends");
    expect(idleSendKind("local", false, nmeaOut: true), "demo", reason: "no output for a DEMO shown here only");
    expect(idleNoSendText("nmea"), nmeaLine);
    expect(trIn(langJa, nmeaLine, const {}), isNot(contains("Sending")));
  });
}
