// WP17: the idle line with "Send positions to Android" off counts the experimental outputs (UDP /
// Bluetooth NMEA, NTRIP server / local caster) only while their experimental switch is on, as the
// service starts them (Java out_extra.wanted, test_wp17_outputs has the same table).
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_options_logic.dart';
import 'package:bluetooth_gnss/output_extra.dart';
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
const rtcmLine =
    "Sending to Android is turned off in Settings: apps that use Android's location get no position from this app. The NTRIP server or local caster is on: while connected it sends the receiver's correction data.";

void main() {
  test("idle line: outputs a session would start (same table as Java test_wp17_outputs)", () {
    final cases = <(Map<String, Object?>, bool, bool)>[
      ({}, false, false),
      ({"udp_out_on": true}, true, false),
      ({"udp_out_on": true, "udp_out_port": "80"}, false, false),
      ({"udp_out_on": true, "udp_out_host": "http://x/"}, false, false),
      ({"bt_out_on": true}, true, false),
      ({"bt_out_on": true, "nmea_out_sentences": ""}, false, false),
      ({"caster_on": true}, false, true),
      ({"caster_on": true, "caster_port": "0x835"}, false, false),
      ({"ntrip_srv_on": true}, false, false),
      ({"ntrip_srv_on": true, "ntrip_srv_host": "caster.example", "ntrip_srv_mount": "M1", "ntrip_srv_pass": "p", "ntrip_srv_user": "u"}, false, true),
      ({"ntrip_srv_on": true, "ntrip_srv_host": "caster.example", "ntrip_srv_mount": "M1", "ntrip_srv_pass": "p", "ntrip_srv_user": "a:b"}, false, false),
      (
        {"ntrip_srv_on": true, "ntrip_srv_host": "caster.example", "ntrip_srv_mount": "M1", "ntrip_srv_pass": "p q", "ntrip_srv_version": "1"},
        false,
        false
      ),
    ];
    for (final (a, nmea, rtcm) in cases) {
      expect(nmeaOutWanted(a, udpBt: true), nmea, reason: "$a");
      expect(rtcmOutWanted(a, allowed: true), rtcm, reason: "$a");
      expect(nmeaOutWanted(a), false, reason: "switch off: $a");
      expect(rtcmOutWanted(a, allowed: false), false, reason: "switch off: $a");
    }
    // the TCP output still counts without any experimental switch
    expect(nmeaOutWanted({"nmea_out_server": true, "nmea_out_port": "10110"}), true);
    expect(idleSendKind("", false, rtcmOut: true), "rtcm");
    expect(idleSendKind("", false, nmeaOut: true, rtcmOut: true), "nmea");
    expect(idleSendKind("", true, rtcmOut: true), "sends");
    expect(idleSendKind("local", false, rtcmOut: true), "demo", reason: "no output for a DEMO shown here only");
    expect(idleNoSendText("rtcm"), rtcmLine);
  });

  testWidgets("idle line: UDP / Bluetooth and the local caster count only with their experimental switch on", (tester) async {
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
      "nmea_out_server": false,
      "nmea_out_client": false,
      "bt_out_on": true,
      "caster_on": false,
      "exp_on": false,
    });
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
    tester.view.physicalSize = const Size(1000, 3000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    Future<void> tick() async {
      await checkConnectState();
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
    }

    await tester.pumpWidget(const app.App());
    await tick();
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise");
    expect(find.text(noPositionLine), findsOneWidget, reason: "Bluetooth output on but its experimental switch off: the service starts nothing");

    await app.prefService.set("exp_on", true);
    await app.prefService.set("exp_out_udp_bt", true);
    await tick();
    expect(find.text(nmeaLine), findsOneWidget, reason: "the Bluetooth output sends the receiver's sentences");

    await app.prefService.set("bt_out_on", false);
    await app.prefService.set("caster_on", true);
    await tick();
    expect(find.text(noPositionLine), findsOneWidget, reason: "caster on, its experimental switch off");

    await app.prefService.set("exp_ntrip_server", true);
    await tick();
    expect(find.text(rtcmLine), findsOneWidget);

    await app.prefService.set("exp_on", false);
    await tick();
    expect(find.text(noPositionLine), findsOneWidget, reason: "the master switch turns both off");

    await tester.pumpWidget(const SizedBox());
    for (final k in ["exp_on", "exp_out_udp_bt", "exp_ntrip_server", "caster_on", "bt_out_on"]) {
      await app.prefService.set(k, false);
    }
    await app.prefService.set("mock_send", true);
    await checkConnectState();
  });
}
