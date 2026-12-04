// Dart review round 5: one failing test per finding (D5-n). Production code is not changed here.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/const.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';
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

void bigSurface(WidgetTester tester) {
  tester.view.physicalSize = const Size(1600, 1200);
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.reset);
}

void main() {
  late FakePlatform fp;

  Future<void> start([Map<String, Object> prefs = const {}]) async {
    resetGlobals();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": bdaddr, ...prefs});
  }

  // D5-1 map_screen.dart:46-66. The long press that sets the mock offsets is not tied to a
  // session: the Map tab says "Not connected" (the "long tap to update offsets" hint is shown
  // only while connected), but onLongPress still takes the receiver marker left from the last
  // session (mapExternalDevPosOri is not cleared at disconnect), saves
  // mock_lat/lon_offset_meters = tap - that old position, and calls setLiveArgs (MainActivity is
  // bound to the service while the app is open, so it succeeds). connect() sends the saved
  // offsets (connect.dart:181-184), so every location of the NEXT session goes to other apps
  // shifted by the distance between the old marker and the place pressed (any distance: the
  // map can be panned and zoomed out), until the fields are cleared in Settings.
  testWidgets('D5-1 map: a long press while not connected does not change the mock offsets', (tester) async {
    await start({"mock_lat_offset_meters": "0.0", "mock_lon_offset_meters": "0.0"});
    bigSurface(tester);
    // the last session ended here; its marker stays on the map
    mapExternalDevPos.value = const LatLng(13.7, 100.5);
    mapExternalDevPosOri.value = const LatLng(13.7, 100.5);
    isBtConnected.value = false;
    await tester.pumpWidget(inApp(const MapScreen()));
    await tester.pump(const Duration(milliseconds: 100));
    await tester.pump(const Duration(milliseconds: 100));
    final saysNotConnected = find.text('Not connected').evaluate().isNotEmpty;
    await tester.longPressAt(const Offset(300, 300));
    await tester.pump(const Duration(milliseconds: 500));
    await tester.pump(const Duration(milliseconds: 500));
    final lat = app.prefService.get<String>('mock_lat_offset_meters');
    final lon = app.prefService.get<String>('mock_lon_offset_meters');
    final live = fp.calls["setLiveArgs"] ?? 0;
    await tester.pumpWidget(const SizedBox());
    expect(saysNotConnected, isTrue, reason: "the map says there is no session");
    expect([lat, lon, live], ["0.0", "0.0", 0],
        reason: "not connected, yet the long press saved offsets lat $lat m, lon $lon m for the next "
            "session and sent setLiveArgs $live time(s): ${fp.lastLiveArgs}");
  });
}
