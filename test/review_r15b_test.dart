// Review round R15, reviewer B (Dart logic, state and privacy).
//
// R15-B2: a Tasker "config" (bluetooth.CONNECT) can start a session with a test offset, an
// antenna height, a hold, a datum or "Send positions to Android" off that the stored settings
// do not have. The offset / antenna / hold / datum banners read the stored settings, so every
// app got a position moved by 250 m while the screen showed no banner (CLAUDE.md: the banner
// stays while any offset is non-zero). The service now names the session's own values in
// session_info ("mock") and the banners read those first. Fails on c5cfe1c: no banner.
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

Map<String, Object?> sessionOf(Map<String, Object?> mock) => {
      "reconnect_secs": 15,
      "recording": false,
      "rec_paused": false,
      "rec_files": <Object?>[],
      "mock": {
        "mock_send": true,
        "mock_antenna_height_m": 0.0,
        "mock_hold_kmh": 0,
        "mock_lat_offset_meters": 0.0,
        "mock_lon_offset_meters": 0.0,
        "mock_alt_offset_meters": 0.0,
        "mock_datum": "off",
        ...mock,
      },
    };

void main() {
  late FakePlatform fp;
  final js = JavaSide();
  var simT = 100.0;

  Future<void> start(WidgetTester tester, Map<String, Object> prefs) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    sessionReceiverName.value = "";
    sessionSeen = false;
    sessionRecording.value = RecState.off;
    granted_perm = false;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": glo, ...prefs});
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
    tester.view.physicalSize = const Size(1000, 3000);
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
    fp.sessionInfo = null;
    await tick(tester);
    await tester.pumpWidget(const SizedBox());
  }

  const zero = {"mock_send": true, "mock_lat_offset_meters": "0.0", "mock_lon_offset_meters": "0.0", "mock_alt_offset_meters": "0.0", "mock_antenna_height_m": "0.0", "mock_hold_kmh": 0, "mock_datum": "off"};

  testWidgets('R15-B2 a session Tasker started with an offset, antenna height, hold and datum shows its banners', (tester) async {
    await start(tester, zero);
    await tester.pumpWidget(const app.App());
    await tick(tester);
    // Tasker: bluetooth.CONNECT with config {"mock_lat_offset_meters": "250", ...}; the stored settings say none
    fp.sessionInfo = sessionOf({"mock_lat_offset_meters": 250.0, "mock_antenna_height_m": 1.8, "mock_hold_kmh": 3, "mock_datum": "etrf2014"});
    fp.btConnected = true;
    await tick(tester);
    await fixes(tester, 5);
    await tick(tester);
    expect(find.textContaining("Sending location"), findsWidgets, reason: "premise: connected and sending");
    expect(find.text("A test offset moves the position sent to other apps"), findsOneWidget,
        reason: "every app gets a position 250 m off: the banner must say so whatever the stored settings hold");
    expect(find.textContaining("Antenna height 1.80 m is subtracted from the altitude sent to other apps"), findsOneWidget);
    expect(find.textContaining("The position sent to other apps is held while slower than 3 km/h"), findsOneWidget);
    expect(find.textContaining("The position sent to other apps is transformed to"), findsOneWidget);

    // "Remove offset" sends the stored settings (all zero) to the service: the session then is
    // as the settings say, and the banner goes at once (not at the next 2 s check)
    await tester.tap(find.text("Remove offset"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    expect(fp.lastLiveArgs?["mock_lat_offset_meters"], 0.0);
    expect(find.textContaining("A test offset moves"), findsNothing);
    expect(shownTexts(tester).where((t) => t.contains("Antenna height")), isEmpty, reason: "setLiveArgs sent every stored value");
    // the service answers with what it now runs
    fp.sessionInfo = sessionOf({});
    await tick(tester);
    expect(find.textContaining("A test offset moves"), findsNothing);
    await end(tester);
  });

  testWidgets('R15-B2 the other way: Tasker started without the stored offset, and with sending off', (tester) async {
    await start(tester, {...zero, "mock_lat_offset_meters": "250.0"});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(find.text("A test offset moves the position sent to other apps"), findsOneWidget, reason: "premise: idle, the settings' offset is announced");
    // config {"mock_lat_offset_meters": "0", "mock_alt_offset_meters": "12", "mock_send": false}
    fp.sessionInfo = sessionOf({"mock_alt_offset_meters": 12.0, "mock_send": false});
    fp.btConnected = true;
    await tick(tester);
    await fixes(tester, 3);
    await tick(tester);
    expect(find.text("A test offset moves the position shown and recorded here"), findsOneWidget,
        reason: "this session sends nothing: the banner must not say a position is sent to other apps");
    expect(shownTexts(tester).where((t) => t.contains("A test offset moves the position sent to other apps")), isEmpty);
    // the session ends: the banner is about the settings again
    await end(tester);
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(find.text("A test offset moves the position sent to other apps"), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
  });

  // R15-B3: R14-A14 made the link hints read the session's source, but for a session this app
  // did not start itself (Tasker, tile, widget, boot, or the app reopened on it) that source
  // was read from the settings when the session was first seen. The saved receiver is the last
  // Connect tap's: Settings may hold another source since. Fails on c5cfe1c: "usb".
  testWidgets('R15-B3 the hints of a session the service started are about its own link', (tester) async {
    await start(tester, {...zero, "source": "usb", "usb_device_name": "/dev/bus/usb/001/002"});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(sourceShown(app.prefService.get('source')), "usb", reason: "premise: idle, the settings' source");
    fp.sessionInfo = {...sessionOf({}), "source": "bt"}; // the tile connected the saved Bluetooth receiver
    fp.btConnected = true;
    await tick(tester);
    expect(sourceShown(app.prefService.get('source')), "bt", reason: "the running link is Bluetooth: no USB cable advice");
    // garbage or an older Java side: as before, never a throw
    for (final Object? bad in <Object?>[7, "", "warp-drive", null]) {
      fp.sessionInfo = {...sessionOf({}), "source": bad};
      await tick(tester);
      expect(sourceShown(app.prefService.get('source')), "bt", reason: "$bad");
    }
    await end(tester);
    expect(sourceShown(app.prefService.get('source')), "usb", reason: "no session: the settings' again");
  });

  testWidgets('R15-B2 an older or damaged answer falls back to the settings, never throws', (tester) async {
    await start(tester, {...zero, "mock_alt_offset_meters": "5.0"});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    for (final Object? bad in <Object?>[
      null,
      "text",
      {"mock": "text"},
      {"mock": <Object?, Object?>{7: 1}},
      {"mock": <Object?, Object?>{"mock_lat_offset_meters": "garbage", "mock_hold_kmh": "x", "mock_antenna_height_m": <Object?>[], "mock_datum": 5, "mock_send": "no"}},
    ]) {
      fp.sessionInfo = bad is Map ? {"reconnect_secs": 15, "recording": false, ...bad.cast<String, Object?>()} : null;
      fp.btConnected = true;
      await tick(tester);
      expect(tester.takeException(), isNull, reason: "$bad");
      expect(find.textContaining("A test offset moves the position"), findsOneWidget, reason: "$bad: the settings' altitude offset stays announced");
      expect(shownTexts(tester).where((t) => t.contains("Antenna height") || t.contains("held while slower")), isEmpty, reason: "$bad");
    }
    await end(tester);
  });
}
