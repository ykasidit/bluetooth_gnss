// Review round R10, reviewer B: Dart correctness and privacy.
import 'dart:convert';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart' show demoSession;
import 'package:bluetooth_gnss/coord_format.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/output_settings.dart';
import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:bluetooth_gnss/recording_logic.dart';
import 'package:bluetooth_gnss/session_plot.dart';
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
  // What Java nmea_out_rules.port() answers (Long.parseLong of the trimmed text, 1024..65535):
  // a 0x prefix is a NumberFormatException there, so the switch is off.
  const javaPortOk = {
    "1024": true,
    "10110": true,
    " 65535 ": true,
    "+10110": true,
    "": false,
    "x": false,
    "1023": false,
    "65536": false,
    "-10110": false,
    "10 110": false,
    "1e4": false,
    "10110.0": false,
    "0x2776": false, // 10102 as hex
    "0X2776": false,
    "99999999999999999999": false,
  };

  test('R10-B1: a port is decimal digits only, as Java reads it', () {
    // int.tryParse takes "0x2776" as 10102: the Settings field showed no error, the idle line
    // said the NMEA output is on, and the service (Long.parseLong) started no output.
    for (final e in javaPortOk.entries) {
      expect(nmeaOutPort(e.key) != null, e.value, reason: "port '${e.key}'");
      expect(validateNmeaOutPort(e.key) == null, e.value, reason: "validator '${e.key}'");
      expect(nmeaOutWanted({"nmea_out_server": true, "nmea_out_port": e.key}), e.value, reason: "server '${e.key}'");
      expect(nmeaOutWanted({"nmea_out_client": true, "nmea_out_client_host": "pc.local", "nmea_out_client_port": e.key}), e.value,
          reason: "client '${e.key}'");
    }
    expect(nmeaOutPort(10110), 10110, reason: "an int stays a port");
    expect(nmeaOutPort(80), isNull);
    expect(nmeaOutPort(null), isNull);
  });

  testWidgets('R10-B1: the idle screen does not promise an NMEA output the service will not start', (tester) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    connectStatus.value = "";
    lastEnd.value = ("", 0);
    sessionReceiverName.value = "";
    sessionSeen = false;
    demoSession.value = "";
    sessionRecording.value = RecState.off;
    granted_perm = false;
    final fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({
      "target_bdaddr": glo,
      "source": "bt",
      "mock_send": false,
      "demo_mock": false,
      "nmea_out_server": true,
      "nmea_out_client": false,
      "nmea_out_client_host": "",
      "nmea_out_port": "0x2776",
    });
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
    tester.view.physicalSize = const Size(1000, 3000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(const app.App());
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise");
    expect(outputArgs(app.prefService)["nmea_out_port"], "0x2776", reason: "premise: what the service is sent");
    expect(find.text(nmeaLine), findsNothing, reason: "the service reads no port from 0x2776: no output; shown: ${shownTexts(tester)}");
    expect(find.text(noPositionLine), findsOneWidget, reason: "shown: ${shownTexts(tester)}");

    // a decimal port: the output starts, and the line says so
    await app.prefService.set("nmea_out_port", "10102");
    await checkConnectState();
    await tester.pump();
    expect(find.text(nmeaLine), findsOneWidget, reason: "shown: ${shownTexts(tester)}");

    await tester.pumpWidget(const SizedBox());
    await app.prefService.set("nmea_out_server", false);
    await app.prefService.set("nmea_out_port", "10110");
    await app.prefService.set("mock_send", true);
    await checkConnectState();
  });

  test('R10-B2: the host field refuses what the service refuses', () {
    // Java nmea_out_rules.host(): printable ASCII without blank, '/' or '@', at most 253; anything
    // else turns the client off. The field's check let other characters through (a full-width
    // address from a Japanese keyboard, a name with an umlaut): saved without an error, and the
    // client then silently never started.
    const javaHostOk = {
      "192.168.1.20": true,
      "pc.local": true,
      "fe80::1": true,
      "my-pc_2.lan": true,
      "http://x": false,
      "user@host": false,
      "a b": false,
      "host/path": false,
      "１９２．１６８．１．２０": false, // full-width 192.168.1.20
      "münchen.example": false,
      "pc\u007f": false,
      "a\u0001b": false,
    };
    for (final e in javaHostOk.entries) {
      expect(validateNmeaOutHost(e.key) == null, e.value, reason: "field '${e.key}'");
      expect(nmeaOutWanted({"nmea_out_client": true, "nmea_out_client_host": e.key, "nmea_out_client_port": "10110"}), e.value,
          reason: "session '${e.key}'");
    }
    expect(validateNmeaOutHost(""), isNull, reason: "empty: the client stays off, no error");
    expect(validateNmeaOutHost("  pc.local  "), isNull, reason: "trimmed before it is sent");
    expect(validateNmeaOutHost("a" * 254), isNotNull);
    expect(validateNmeaOutHost("a" * 253), isNull);
  });

  test('R10-B3: a stored point whose time is no date is left out, the others stay', () {
    // DateTime takes +-8.64e15 ms; a larger at_ms in the saved list (a damaged or edited
    // preferences file) threw a RangeError in the Position scatter page's build and in Share.
    const good = {"lat": 1.0, "lon": 2.0, "n": 3, "at_ms": 1796700000000};
    for (final bad in [9000000000000000000, -9000000000000000000, 8640000000000001]) {
      expect(storedFromJson({"lat": 1.0, "lon": 2.0, "n": 3, "at_ms": bad}), isNull, reason: "$bad");
    }
    final l = storedPointsParse(jsonEncode([
      good,
      {"lat": 1.0, "lon": 2.0, "n": 3, "at_ms": 9000000000000000000},
      good,
    ]));
    expect(l.length, 2);
    for (final p in l) {
      expect(dateText(p.atMs, TimeRef.utc), "2026-12-08");
      expect(() => timeOfDayText(p.atMs, TimeRef.local), returnsNormally);
    }
    expect(() => storedCsv(l), returnsNormally);
    // the edges DateTime takes still load
    expect(storedFromJson({"lat": 1.0, "lon": 2.0, "n": 3, "at_ms": 0}), isNotNull);
    final edge = storedFromJson({"lat": 1.0, "lon": 2.0, "n": 3, "at_ms": 8640000000000000});
    expect(edge, isNotNull);
    expect(() => storedCsv([edge!]), returnsNormally);
  });
}
