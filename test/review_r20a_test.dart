// Review round R20, reviewer A (truthful text and screens). Real widgets over the fake Java
// side; one test per finding (R20-An), each failing on b2d4d34.
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart' show demoSession;
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/mock_options_logic.dart' show prefMockSend;
import 'package:bluetooth_gnss/ui_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

void main() {
  late FakePlatform fp;

  Future<void> start(WidgetTester tester, {Size size = const Size(412, 6000)}) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    granted_perm = false;
    mockStatusReset();
    sessionReceiverName.value = "";
    sessionSeen = false;
    sessionMock.value = null;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    fp.bdMap = {glo: "Garmin GLO 2"};
    await initPrefs({"target_bdaddr": glo, "source": "bt", prefAppLang: langEn});
    for (final k in const ["log_bt_rx", "use_ntrip", "time_ref", "coord_format", "len_unit", prefMockSend, "demo_mock"]) {
      await app.prefService.remove(k);
    }
    await setAppLang(langEn);
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1.0;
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
    demoSession.value = "";
    sessionSeen = false;
    sessionMock.value = null;
    await app.prefService.remove(prefMockSend);
    await tester.pumpWidget(const SizedBox());
  }

  /// Every text of the open layers sheet.
  Future<String> layersText(WidgetTester tester) async {
    await tester.pumpWidget(PrefService(service: app.prefService, child: const MaterialApp(home: Scaffold(body: MapScreen()))));
    await tester.pump(const Duration(milliseconds: 300));
    await tester.tap(find.byTooltip(tr("Map layers")));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    final sheet = find.byType(BottomSheet);
    expect(sheet, findsOneWidget, reason: "premise: the layers sheet is open");
    return tester.widgetList<Text>(find.descendant(of: sheet, matching: find.byType(Text))).map((t) => t.data ?? "").join("\n");
  }

  void session(String demo) {
    fp.btConnected = true;
    isBtConnected.value = true;
    demoSession.value = demo;
    sessionSeen = true;
    mapExternalDevPos.value = const LatLng(35.0, 139.0);
    posBySys.value = const {"GN": LatLng(35.0, 139.0), "GP": LatLng(35.00001, 139.0)};
  }

  // R20-A1: the layers sheet said "Radius = the accuracy sent to Android" and "Apps still get
  // the receiver's combined position" for a session that sends no app anything.
  testWidgets('R20-A1: the layers sheet claims nothing sent for a DEMO replay shown here only', (tester) async {
    await start(tester, size: const Size(412, 900));
    session("local");
    sendStateNotifier.value = (SendState.demoLocal, 0);
    final text = await layersText(tester);
    await done(tester);
    expect(text, contains("GPS"), reason: "premise: the systems line is shown");
    expect(text, isNot(contains("sent to Android")), reason: "nothing of a DEMO replay shown here only is sent to Android");
    expect(text, isNot(contains("Apps still get")), reason: "apps get no position from this replay");
  });

  testWidgets('R20-A1: nor with "Send positions to Android" off', (tester) async {
    await start(tester, size: const Size(412, 900));
    await app.prefService.set(prefMockSend, false);
    session("");
    sendStateNotifier.value = (SendState.off, 0);
    final text = await layersText(tester);
    await done(tester);
    expect(text, contains("GPS"), reason: "premise");
    expect(text, isNot(contains("sent to Android")));
    expect(text, isNot(contains("Apps still get")));
  });

  testWidgets('R20-A1: a session that sends keeps both sentences (also a DEMO sent to other apps)', (tester) async {
    for (final demo in const ["", "sent"]) {
      await start(tester, size: const Size(412, 900));
      session(demo);
      sendStateNotifier.value = (SendState.sending, 0);
      final text = await layersText(tester);
      await done(tester);
      expect(text, contains("Radius = the accuracy sent to Android"), reason: "demo '$demo'");
      expect(text, contains("Apps still get the receiver's combined position"), reason: "demo '$demo'");
    }
  });

  // R20-A2: a DEMO replay that shows nothing yet said "the receiver may not be sending NMEA
  // data" - there is no receiver in a replay.
  test('R20-A2: the waiting advice of a DEMO replay names the file, not a receiver', () {
    final demo = sendStateDetail(SendState.waiting, 0, source: demoSourceId);
    expect(demo, isNot(contains("receiver")), reason: demo);
    expect(demo, contains("DEMO"));
    // the others keep theirs
    expect(sendStateDetail(SendState.waiting, 0, source: "bt"), contains("the receiver may not be sending NMEA data"));
    expect(sendStateDetail(SendState.waiting, 0, source: "usb"), contains("baud rate"));
    expect(sendStateDetail(SendState.waiting, 0, source: "tcp"), contains("the receiver may not be sending NMEA data"));
  });

  // R20-A3: with "Send positions to Android" off the service still stamps the fix
  // (mock_location_system_ts / gnss_ts, alt_type, mock_location_bearing_src; set time 0). The
  // Sent to Android section then said "Altitude sent: Ellipsoidal (WGS84)", "Bearing sent
  // from: Receiver's course (moving)" and a "System Time at Mock" beside "Sent: ... Not sent".
  testWidgets('R20-A3: no "sent" readout for a fix that was not sent', (tester) async {
    await start(tester);
    final java = JavaSide();
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.btConnected = true;
    await tester.pumpWidget(const app.App());
    await tick(tester);
    Map<String, Object?> ev(int i) => java.event(100.0 + i, now + 1000 * i, now + 1000 * i)..["mock_location_bearing_src"] = "course";
    await send(tester, ev(0));
    await expandAll(tester);
    await send(tester, ev(1));
    const titles = ["Altitude sent", "Bearing sent from", "System Time at Mock", "GNSS Time at Mock"];
    final before = {for (final t in titles) t: rowValue(tester, t)};
    final off = ev(2);
    off["mock_location_set_ts"] = 0;
    off["mock_send_off"] = true;
    await send(tester, off);
    final after = {for (final t in titles) t: rowValue(tester, t)};
    // sending again: the values come back
    await send(tester, ev(3));
    final again = {for (final t in titles) t: rowValue(tester, t)};
    await done(tester);
    expect(before["Altitude sent"], "Ellipsoidal (WGS84)", reason: "premise: a sent fix names its altitude");
    expect(before["Bearing sent from"], isNot("Not sent"), reason: "premise");
    expect(before["System Time at Mock"], contains(":"), reason: "premise: a sent fix shows its time");
    for (final t in titles) {
      expect(after[t], "Not sent", reason: "$t shows \"${after[t]}\" for a fix that was not sent");
      expect(again[t], before[t] == again[t] || t.contains("Time") ? again[t] : before[t], reason: "$t after sending again");
      expect(again[t], isNot("Not sent"), reason: "$t after sending again");
    }
  });

  // R20-A4: "Check that your map app follows ... If it stays, that app is not using the mock
  // location" was offered while this app sends no app a position: the map app cannot follow,
  // and for another reason than the card gives.
  testWidgets('R20-A4: the walk-away check is offered only by a session that sends', (tester) async {
    await start(tester);
    final java = JavaSide();
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.btConnected = true;
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await send(tester, java.event(100, now, now));
    final card = find.text("Check that your map app follows");
    final sending = card.evaluate().length;
    final off = java.event(101, now + 1000, now + 1000);
    off["mock_location_set_ts"] = 0;
    off["mock_send_off"] = true;
    await send(tester, off);
    final whenOff = card.evaluate().length;
    final demo = java.event(102, now + 2000, now + 2000);
    demo["mock_location_set_ts"] = 0;
    demo["mock_demo_not_sent"] = true;
    await send(tester, demo);
    final whenDemo = card.evaluate().length;
    await send(tester, java.event(103, now + 3000, now + 3000));
    final back = card.evaluate().length;
    await done(tester);
    expect(sending, 1, reason: "premise: a session that sends offers the check");
    expect(whenOff, 0, reason: "offered with Send positions to Android off");
    expect(whenDemo, 0, reason: "offered for a DEMO replay shown here only");
    expect(back, 1, reason: "back when positions are sent again");
  });

  // R20-A6: the README (linked from Help > Troubleshooting) and the store text told the person
  // to open the "Map tab" / "Log tab"; the app has a menu and one main screen, no tabs.
  test('R20-A6: the README and the store text name no tab', () {
    for (final f in const ["README.md", "fastlane/metadata/android/en-US/full_description.txt"]) {
      final s = File(f).readAsStringSync();
      for (final m in RegExp(r"[^\n.]*\b(Map|Log|Settings|Connect|Messages)\*{0,2} tab\b[^\n.]*").allMatches(s)) {
        fail("$f names a tab the app does not have: ${m.group(0)!.trim()}");
      }
      expect(s, contains("Full-screen map"), reason: "$f: the map is opened from the menu, by its name there");
    }
    expect(tr("Full-screen map"), "Full-screen map"); // the menu row's own words (lib/home.dart)
  });
}
