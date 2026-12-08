// Review round R3, reviewer B (Dart/Flutter correctness and privacy).
import 'dart:async';
import 'dart:math' as math;

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:bluetooth_gnss/session_plot.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";
const lat0 = 13.75, lon0 = 100.5;
const mLat = 1 / (earthRadiusM * math.pi / 180);

void main() {
  late FakePlatform fp;
  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    connectSelectedDevice.value = loadingSelectedDevice;
    lastEnd.value = ("", 0);
    mockStatusReset();
    sessionPlotReset();
    sessionReceiverName.value = "";
    sessionSeen = false;
    demoSession.value = "";
    isBtConnected.value = false;
    mapExternalDevPos.value = null;
    mapExternalDevPosOri.value = null;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": glo, ...prefs});
  }

  Map<String, Object?> fix(JavaSide js, double lat, double lon, int gnssMs) {
    final m = js.event(100, gnssMs, gnssMs);
    m["mock_location_base_lat"] = lat;
    m["mock_location_base_lon"] = lon;
    m["mock_location_base_alt"] = 20.0;
    m["alt_type"] = "ellipsoidal";
    m["lat"] = lat;
    m["lon"] = lon;
    return m;
  }

  Future<void> done(WidgetTester tester, StreamSubscription<dynamic> sub) async {
    fp.btConnected = false;
    isBtConnected.value = false;
    mapExternalDevPos.value = null;
    demoSession.value = "";
    unawaited(sub.cancel());
    await tester.pumpWidget(const SizedBox());
  }

  // R3-B1  map_screen.dart _onPos: the map saves the first position of a connection as the
  // "Reference lat,lon" setting (the place the stream list is sorted from). A DEMO session
  // replays a recorded file: its position is not where the person is, yet it replaced the
  // reference position the person typed or the last real receiver gave.
  Future<String> refAfterFirstFix(WidgetTester tester, String demo) async {
    await start({"ref_lat_lon": "35.6812362,139.7671248", "source": demo.isEmpty ? "bt" : "demo"});
    tester.view.physicalSize = const Size(412, 892);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    fp.demoSession = demo;
    fp.btConnected = true;
    final sub = initEventChannels();
    await checkConnectState();
    expect(connectState.value, ConnectState.Connected);
    expect(demoSession.value, demo, reason: 'premise: the session says what it is');
    await tester.pumpWidget(PrefService(service: app.prefService, child: const MaterialApp(home: MapPage())));
    final js = JavaSide();
    fp.send(fix(js, lat0, lon0, 1000000));
    await tester.pump(const Duration(milliseconds: 300));
    await tester.pump(const Duration(milliseconds: 300));
    expect(mapExternalDevPos.value, isNotNull, reason: 'premise: the fix reached the map');
    final ref = (app.prefService.get<String>('ref_lat_lon') ?? "").toString();
    await done(tester, sub);
    return ref;
  }

  testWidgets('R3-B1: a DEMO replay does not replace the reference position', (tester) async {
    expect(await refAfterFirstFix(tester, "local"), "35.6812362,139.7671248");
  });

  testWidgets('R3-B1: a DEMO replay sent to Android does not replace it either', (tester) async {
    expect(await refAfterFirstFix(tester, "sent"), "35.6812362,139.7671248");
  });

  testWidgets('R3-B1 (other side): a real receiver still updates the reference position', (tester) async {
    expect(await refAfterFirstFix(tester, ""), "13.7500000,100.5000000");
  });

  // R3-B2  connect.dart _checkConnectStateOnce: "a session this app has not seen yet" was
  // "the session's receiver name is empty". A receiver without a name (a paired device that
  // reports none, the paired list not readable, a Tasker start whose config names another
  // receiver than the settings) keeps it empty, so every 2 s check took the session for a new
  // one: the track and the position scatter were wiped every 2 s and demo_session was asked
  // again each time.
  testWidgets('R3-B2: a receiver without a name keeps its track and samples between checks', (tester) async {
    await start();
    fp.bdMap = {glo: ""};
    fp.btConnected = true;
    final sub = initEventChannels();
    await checkConnectState();
    expect(connectState.value, ConnectState.Connected);
    expect(sessionReceiverName.value, "", reason: 'premise: no name for this receiver');
    final asked = fp.calls["demo_session"] ?? 0;
    final js = JavaSide();
    var ms = 3000000;
    for (var i = 0; i < 10; i++) {
      fp.send(fix(js, lat0 + i * 2 * mLat, lon0, ms += 1000));
    }
    await tester.pump(const Duration(milliseconds: 100));
    expect(sessionTrack.pts.length, 10, reason: 'premise: the fixes are in the track');
    await checkConnectState();
    await checkConnectState();
    final track = sessionTrack.pts.length, samples = sessionSamples.length;
    final askedAgain = (fp.calls["demo_session"] ?? 0) - asked;
    // other side: the next session still starts empty
    fp.btConnected = false;
    await checkConnectState();
    fp.btConnected = true;
    await checkConnectState();
    final afterNew = sessionTrack.pts.length;
    await done(tester, sub);
    expect(track, 10, reason: 'the 2 s check wiped the track of the running session');
    expect(samples, 10);
    expect(askedAgain, 0, reason: 'the session is asked what it is once');
    expect(afterNew, 0, reason: 'a new session starts with an empty track');
  });
}
