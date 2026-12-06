// Dart review round 4: one failing test per finding (D4-n). Production code is not changed here.
import 'dart:async';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/const.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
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

  // D4-1 connect_screen_connected.dart:325-326. The "GGA count" / "RMC count" rows read
  // GN_GGA_count / GN_RMC_count. The Rust parser counts per talker (nmea_parser.rs:447-448
  // inc_param(talker_id, "<sentence>_count")), so a receiver that talks $GPRMC/$GPGGA (GPS-only
  // and older receivers) sends GP_RMC_count / GP_GGA_count and both rows stay blank for the
  // whole session, while the fix itself is shown.
  testWidgets('D4-1 a GP-talker receiver: the GGA/RMC count rows show the counts the service sends', (tester) async {
    await start();
    bigSurface(tester);
    final sub = initEventChannels();
    await tester.pumpWidget(inApp(const ConnectScreenConnected()));
    final js = JavaSide();
    final now = DateTime.now().millisecondsSinceEpoch;
    for (var i = 0; i < 5; i++) {
      final ev = js.event(100.0 + i, now + i * 1000, now + i * 1000);
      // the same state from $GPGGA/$GPGSA/$GPRMC/$GPVTG: the talker is in the key
      for (final k in ev.keys.where((k) => k.startsWith("GN_")).toList()) {
        ev["GP_${k.substring(3)}"] = ev.remove(k);
      }
      fp.send(ev);
      await tester.pump(const Duration(milliseconds: 100));
    }
    await expandAll(tester);
    final lat = rowValue(tester, "Latitude");
    final gga = rowValue(tester, "GGA count"), rmc = rowValue(tester, "RMC count");
    unawaited(sub.cancel());
    await tester.pumpWidget(const SizedBox());
    expect(lat, isNot(""), reason: "the events reached the screen");
    expect(rmc, "5", reason: "5 \$GPRMC were parsed (GP_RMC_count: 5); the row shows '$rmc'");
    expect(gga, "5", reason: "5 \$GPGGA were parsed (GP_GGA_count: 5); the row shows '$gga'");
  });

  // D4-2 map_screen.dart:67-71. A pan sets follow = false without setState, so the Follow button
  // keeps the "following" icon (gps_fixed) while the map no longer follows the receiver. Nothing
  // else rebuilds MapScreen (HomeScreen keeps the one instance), so it stays wrong until tapped.
  testWidgets('D4-2 map: after a pan the Follow button shows that following is off', (tester) async {
    await start();
    bigSurface(tester);
    await tester.pumpWidget(inApp(const MapScreen()));
    await tester.pump(const Duration(milliseconds: 100));
    final before = find.byIcon(Icons.my_location).evaluate().isNotEmpty;
    await tester.drag(find.byType(FlutterMap), const Offset(200, 100));
    await tester.pump(const Duration(milliseconds: 500));
    final follow = tester.state<MapScreenState>(find.byType(MapScreen)).follow;
    final saysFollowing = find.byIcon(Icons.my_location).evaluate().isNotEmpty;
    await tester.pumpWidget(const SizedBox());
    expect(before, isTrue, reason: "Follow is on at the start");
    expect(follow, isFalse, reason: "the pan turned Follow off");
    expect(saysFollowing, isFalse, reason: "Follow is off but the button still shows gps_fixed");
  });
}
