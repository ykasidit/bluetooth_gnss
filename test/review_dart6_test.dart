// Dart review round 6: one failing test per finding (D6-n). Production code is not changed here.
import 'dart:async';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/const.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const bdaddr = "00:11:22:33:44:55";

void resetGlobals() {
  paramMap.clear();
  connectState.value = ConnectState.Loading;
  connectStatus.value = "Loading status...";
  connectSelectedDevice.value = "Loading selected device...";
  isBtConnected.value = false;
  isQstarz.value = false;
  isBtConnThreadConnecting.value = false;
  isNtripConnected.value = false;
  ntripPacketsCount.value = 0;
  mockLocationSetStatus.value = waitingDev;
  mapExternalDevPos.value = null;
  mapExternalDevPosOri.value = null;
  granted_perm = false;
}

Widget inApp(Widget child) =>
    PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: child)));

void main() {
  late FakePlatform fp;

  Future<void> start([Map<String, Object> prefs = const {}]) async {
    resetGlobals();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": bdaddr, ...prefs});
  }

  // D6-1 map_screen.dart:47-62 with connect.dart:157 (connect() clears paramMap and the
  // "sent" line, not the map positions). The R5 gate is isBtConnected only. A new session
  // that is connected but has had no fix yet (cold start, indoors: a void RMC carries no
  // mock_location_base_*) still shows the receiver marker of the LAST session, and the Map
  // tab says "Connected - long tap to update offsets". The long press then saves
  // offset = tap - last session's position and sends it with setLiveArgs to the live
  // service: every location of this session goes to other apps shifted by the distance
  // between the old marker and the tap (the app stays alive for days on a car tablet, so the
  // old marker can be from another town).
  testWidgets('D6-1 map: a long press in a new session before its first fix does not change the mock offsets',
      (tester) async {
    await start({"mock_lat_offset_meters": "0.0", "mock_lon_offset_meters": "0.0"});
    tester.view.physicalSize = const Size(1600, 1200);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final sub = initEventChannels();
    await tester.pumpWidget(inApp(const MapScreen()));

    // session 1: connected, one fix, then disconnected
    fp.btConnected = true;
    await checkConnectState();
    fp.send({
      "lat": 13.7,
      "lon": 100.5,
      "mock_location_base_lat": 13.7,
      "mock_location_base_lon": 100.5,
      "mock_location_set_ts": 1700000000000,
      "mock_location_system_ts": 1700000000000,
    });
    await tester.pump(const Duration(milliseconds: 100));
    await disconnect();
    await checkConnectState();
    await tester.pump(const Duration(milliseconds: 100));
    expect(connectState.value, ConnectState.ReadyToConnect);

    // session 2: the user taps Connect, the link comes up, the receiver has no fix yet
    await connect();
    fp.connecting = false;
    fp.btConnected = true;
    await checkConnectState();
    fp.send({"status": "Invalid", "GN_RMC_count": 1});
    await tester.pump(const Duration(milliseconds: 100));
    await tester.pump(const Duration(milliseconds: 100));
    expect(connectState.value, ConnectState.Connected);
    // UX4-5: with a void fix the map says its marker is the last known one (the guard below is the point)
    final saysLongTap = find.textContaining('Long press the map to move the position').evaluate().isNotEmpty ||
        find.textContaining('Last known position').evaluate().isNotEmpty ||
        find.textContaining("Waiting for the receiver's position").evaluate().isNotEmpty;
    final staleMarker = mapExternalDevPosOri.value;

    await tester.longPressAt(const Offset(300, 300));
    await tester.pump(const Duration(milliseconds: 500));
    await tester.pump(const Duration(milliseconds: 500));
    // the user confirms the dialog, if one is offered: the guard must hold even then
    final move = find.widgetWithText(FilledButton, 'Move it');
    if (move.evaluate().isNotEmpty) {
      await tester.tap(move);
      await tester.pump(const Duration(milliseconds: 500));
    }
    final lat = app.prefService.get<String>('mock_lat_offset_meters');
    final lon = app.prefService.get<String>('mock_lon_offset_meters');
    final live = fp.calls["setLiveArgs"] ?? 0;
    unawaited(sub.cancel()); // completes at the next pump
    await tester.pumpWidget(const SizedBox());
    expect(saysLongTap, isTrue, reason: "the map says what its marker is in the new session");
    expect([lat, lon, live], ["0.0", "0.0", 0],
        reason: "this session has sent no position (marker still the last session's: $staleMarker), "
            "yet the long press saved offsets lat $lat m, lon $lon m and sent setLiveArgs $live "
            "time(s) to the live service: ${fp.lastLiveArgs}");
  });
}
