// Review round R19, reviewer B (Dart app state and the Java / Dart event contract).
// R19-B1 / R19-B2 are fixed in Java and Rust (test_review_r19b.java, pvt_fix_tests.rs); here
// is the screen's half through the real channel handler: with the keys those fixes add, a
// Qstarz or binary-position session has its track, trip, scatter samples, time and height.
// Then every pushed page, pushed and popped many times over a running session: nothing is
// left listening, polling or ticking.
import 'dart:async';
import 'dart:io';

import 'package:bluetooth_gnss/alarm_view.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/compass.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/help_screen.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/log_viewer.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_base.dart';
import 'package:bluetooth_gnss/map_layers.dart';
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/mock_guide.dart';
import 'package:bluetooth_gnss/mock_options.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart';
import 'package:bluetooth_gnss/output_settings.dart';
import 'package:bluetooth_gnss/plot_screen.dart';
import 'package:bluetooth_gnss/recording_view.dart';
import 'package:bluetooth_gnss/rx_data_screen.dart';
import 'package:bluetooth_gnss/septentrio_view.dart';
import 'package:bluetooth_gnss/session_plot.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
import 'package:bluetooth_gnss/settings_transfer.dart';
import 'package:bluetooth_gnss/trip_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";
const cycles = int.fromEnvironment("R19B_CYCLES", defaultValue: 1000);

// every app-wide notifier a page may listen to (lib/: top-level ValueNotifiers)
Map<String, Listenable> globals() => {
      "alarmStatus": alarmStatus,
      "alarmClock": alarmClock,
      "sendStateNotifier": sendStateNotifier,
      "pvtOffFeature": pvtOffFeature,
      "satsInView": satsInView,
      "satsStale": satsStale,
      "posBySys": posBySys,
      "skyCompass": skyCompass,
      "mapCompass": mapCompass,
      "compassShown": compassShown,
      "connectState": connectState,
      "connectStatus": connectStatus,
      "connectSelectedDevice": connectSelectedDevice,
      "isBtConnected": isBtConnected,
      "setLiveArgsTs": setLiveArgsTs,
      "isQstarz": isQstarz,
      "isBtConnThreadConnecting": isBtConnThreadConnecting,
      "mockLocationSetStatus": mockLocationSetStatus,
      "isNtripConnected": isNtripConnected,
      "ntripPacketsCount": ntripPacketsCount,
      "ntripStatus": ntripStatus,
      "ntripImport": ntripImport,
      "bdMapNotifier": bdMapNotifier,
      "checklist": checklist,
      "permissionsMissing": permissionsMissing,
      "pairedDevices": pairedDevices,
      "lastEnd": lastEnd,
      "selectedReceiverName": selectedReceiverName,
      "sessionReceiverName": sessionReceiverName,
      "idleSend": idleSend,
      "sessionRecording": sessionRecording,
      "linkedRecording": linkedRecording,
      "sessionRecFiles": sessionRecFiles,
      "sessionMock": sessionMock,
      "demoSession": demoSession,
      "langPref": langPref,
      "langActive": langActive,
      "themeId": app.themeId,
      "fontId": app.fontId,
      "mapBase": mapBase,
      "mapCustomUrl": mapCustomUrl,
      "mapCustomCredit": mapCustomCredit,
      "mapFileState": mapFileState,
      "mapLayers": mapLayers,
      "mapLayerFit": mapLayerFit,
      "trackImport": trackImport,
      "mapInternalDevPos": mapInternalDevPos,
      "mapExternalDevPos": mapExternalDevPos,
      "mapExternalDevPosOri": mapExternalDevPosOri,
      "showSystemPositions": showSystemPositions,
      "showAccuracy": showAccuracy,
      "mockHeldKmh": mockHeldKmh,
      "ntripFieldsGen": ntripFieldsGen,
      "plotWindowS": plotWindowS,
      "plotFixedOnly": plotFixedOnly,
      "tripVersion": tripVersion,
      "trackVersion": trackVersion,
      "samplesVersion": samplesVersion,
      "showTrack": showTrack,
      "showStoredPoints": showStoredPoints,
      "storedPoints": storedPoints,
      "managedSet": managedSet,
      "settingsGen": settingsGen,
    };

// ignore: invalid_use_of_protected_member, invalid_use_of_visible_for_testing_member -- the leak check itself
bool listened(Listenable l) => (l as ChangeNotifier).hasListeners;

List<String> stillListened() => [
      for (final e in globals().entries)
        if (listened(e.value)) e.key,
      for (final e in paramMap.entries)
        if (listened(e.value)) "paramMap[${e.key}]",
    ];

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
    await app.prefService.setDefaultValues(app.appDefaults);
  }

  Future<StreamSubscription<dynamic>> connected() async {
    fp.btConnected = true;
    final sub = initEventChannels();
    await checkConnectState();
    expect(connectState.value, ConnectState.Connected);
    return sub;
  }

  Future<void> done(WidgetTester tester, StreamSubscription<dynamic> sub) async {
    fp.btConnected = false;
    isBtConnected.value = false;
    mapExternalDevPos.value = null;
    unawaited(sub.cancel());
    await tester.pumpWidget(const SizedBox());
    for (var i = 0; i < 5; i++) {
      await checkConnectState();
    }
    sessionPlotReset();
  }

  // The event of a Qstarz fix as the service sends it (bluetooth_gnss_service.on_read_object,
  // the Qstarz branch: the packet's own keys, setMock's keys, put_status), with the two keys
  // R19-B1 adds when [fixed].
  Map<String, Object?> qstarz(int i, {required bool fixed}) {
    final ts = 1796774400000 + i * 1000;
    final lat = 13.75 + i * 0.0001;
    return {
      "fix_status": 3,
      "fix_quality": 1,
      "latitude": lat,
      "longitude": 100.5,
      "timestamp_s": ts ~/ 1000,
      "millisecond": 0,
      "float_height_m": 27.5,
      "float_speed_kmh": 40.0,
      "heading_degrees": 0.0,
      "hdop": 1.0,
      "satellite_count_used": 9,
      "lat": lat,
      "lon": 100.5,
      "mock_location_set_ts": DateTime.now().millisecondsSinceEpoch,
      "mock_location_system_ts": DateTime.now().millisecondsSinceEpoch,
      "mock_location_base_lat": lat,
      "mock_location_base_lon": 100.5,
      "mock_location_set_lat": lat,
      "mock_location_set_lon": 100.5,
      "mock_location_set_accuracy": 2.5,
      "speed_kmh": 40.0,
      "n_sats": 9,
      if (fixed) "ANY_rmc_ts": ts,
      if (fixed) "ANY_alt": 27.5,
    };
  }

  testWidgets('R19-B1 (screen side): a Qstarz session has its track, trip and height', (tester) async {
    await start();
    final sub = await connected();
    // paramMap keeps a key only while something on screen reads it
    await tester.pumpWidget(PrefService(service: app.prefService, child: const MaterialApp(home: Scaffold(body: SingleChildScrollView(child: Column(children: [GlanceGrid(), PositionSection()]))))));
    for (var i = 0; i < 20; i++) {
      fp.send(qstarz(i, fixed: true));
      await tester.pump(const Duration(milliseconds: 50));
    }
    expect(sessionTrack.pts.length, greaterThan(10), reason: "one track point per second of the receiver's time");
    expect(sessionSamples.length, 20);
    expect(tripFigures(sessionTrip).distanceM, closeTo(19 * 11.1, 3));
    expect(paramMap["ANY_alt"]?.value, 27.5, reason: "the Altitude tile's key");
    expect(paramMap["ANY_rmc_ts"]?.value, isA<int>());
    await done(tester, sub);
  });

  // the contract the fixes rest on: the fix time is ANY_rmc_ts and nothing else
  testWidgets('R19-B1 (contract): an event without ANY_rmc_ts feeds no track, trip or sample', (tester) async {
    await start();
    final sub = await connected();
    for (var i = 0; i < 20; i++) {
      fp.send(qstarz(i, fixed: false));
      await tester.pump(const Duration(milliseconds: 50));
    }
    expect(sessionTrack.pts.length, 0);
    expect(sessionSamples.length, 0);
    await done(tester, sub);
  });

  // R19-B2 (screen side): the state of a binary position (Rust pvt_state) as fix_from_params
  // hands it on; the height and PDOP are read under their ANY_ names.
  testWidgets('R19-B2 (screen side): a binary position shows its heights and PDOP, and unknown clears them', (tester) async {
    await start();
    final sub = await connected();
    Map<String, Object?> pvt(bool threeD) => {
          "pvt_keys_v": 1,
          "pvt_source": "nav_pvt",
          "status": "Valid",
          "ANY_fix_quality": "Gps",
          "ANY_rmc_ts": 1796774400000,
          "lat": 13.75,
          "lon": 100.5,
          "lat_ts": 1,
          if (threeD) ...{
            "alt": 49.0,
            "ellipsoidal_height": 20.0,
            "geoidal_height": -29.0,
            "pdop": 1.3,
            "ANY_alt": 49.0,
            "ANY_ellipsoidal_height": 20.0,
            "ANY_geoidal_height": -29.0,
            "ANY_pdop": 1.3,
          },
          "mock_location_set_ts": 0,
        };
    // the readers must exist for the keys to be kept: the screen's own section
    await tester.pumpWidget(PrefService(service: app.prefService, child: const MaterialApp(home: Scaffold(body: SingleChildScrollView(child: Column(children: [GlanceGrid(), PositionSection()]))))));
    fp.send(pvt(true));
    await tester.pump(const Duration(milliseconds: 100));
    for (final k in ["ANY_alt", "ANY_ellipsoidal_height", "ANY_geoidal_height", "ANY_pdop"]) {
      expect(paramMap[k]?.value, isA<double>(), reason: k);
    }
    // a 2D fix sends none of them: the screen must not keep the 3D fix's values
    fp.send(pvt(false));
    await tester.pump(const Duration(milliseconds: 100));
    for (final k in ["ANY_alt", "ANY_ellipsoidal_height", "ANY_geoidal_height", "ANY_pdop"]) {
      expect(paramMap[k]?.value, isNot(isA<double>()), reason: "$k after a fix without it");
    }
    await done(tester, sub);
  });

  // Item 3: every page the menu pushes, pushed and popped over a running session.
  final tmp = Directory.systemTemp.createTempSync("r19b");
  tearDownAll(() => tmp.deleteSync(recursive: true));
  final trace = File("${tmp.path}/app_trace.txt")..writeAsStringSync("2026-12-09 08:12:01.000 line\n" * 200);

  final pages = <String, Widget Function()>{
    "MapPage": () => const MapPage(),
    "LogPage": () => Scaffold(appBar: AppBar(title: const Text("Log")), body: LogViewerXtermPage(filePath: trace.path)),
    "PlotPage": () => const PlotPage(),
    "ReceiverDataPage": () => const ReceiverDataScreen(),
    "SeptentrioPage": () => const SeptentrioScreen(),
    "RecordedFilesPage": () => const RecordedFilesScreen(),
    "SettingsPage": () => Scaffold(appBar: AppBar(title: const Text("Settings")), body: const SettingsScreen()),
    "MockGuidePage": () => const MockGuideScreen(),
    "HelpPage": () => const HelpScreen(),
    "OutputStatusPage": () => const OutputStatusPage(),
  };

  for (final e in pages.entries) {
    testWidgets('${e.key} pushed and popped $cycles times leaves nothing behind', (tester) async {
      await start({"log_dir": tmp.path, ...expAllOn});
      tester.view.physicalSize = const Size(412, 892);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
      final sub = await connected();
      final nav = GlobalKey<NavigatorState>();
      await tester.pumpWidget(PrefService(service: app.prefService, child: MaterialApp(navigatorKey: nav, home: const Scaffold(body: Text("host")))));
      await tester.pump();
      expect(stillListened(), isEmpty, reason: "premise: the bare host listens to nothing");
      final js = JavaSide();
      var t = 1796774400000;
      Future<void> cycle(int i) async {
        unawaited(nav.currentState!.push(MaterialPageRoute<void>(builder: (_) => e.value())));
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 350));
        if (i % 50 == 0) {
          // now and then a fix arrives and the page's own file / channel work moves on
          t += 1000;
          fp.send(js.event(100.0 + i, t, t));
          await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 5)));
          await tester.pump(const Duration(milliseconds: 300));
        }
        nav.currentState!.pop();
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 350));
      }

      // warm up: lazily made notifiers and caches exist after the first visits
      for (var i = 0; i < 3; i++) {
        await cycle(i);
      }
      await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 20)));
      await tester.pump(const Duration(seconds: 1));
      final elements0 = tester.allElements.length;
      final params0 = paramMap.length;
      final open0 = fp.engineListens - fp.engineCancels;
      final tapOpen0 = fp.rxTapOpens - fp.rxTapCloses;
      for (var i = 3; i < cycles; i++) {
        await cycle(i);
      }
      await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 20)));
      await tester.pump(const Duration(seconds: 1));
      expect(find.text("host"), findsOneWidget);
      expect(stillListened(), isEmpty, reason: "a popped page still listens");
      expect(tester.allElements.length, elements0, reason: "elements left in the tree");
      expect(paramMap.length, params0, reason: "paramMap grows per visit");
      expect(fp.engineListens - fp.engineCancels, open0, reason: "an event subscription per visit");
      expect(fp.rxTapOpens - fp.rxTapCloses, tapOpen0, reason: "the receiver tap left open");
      expect(tester.binding.transientCallbackCount, 0, reason: "a ticker still runs");
      // nothing of a popped page still polls the service: 30 s with no page, no call
      final calls0 = fp.methodCalls;
      await tester.pump(const Duration(seconds: 30));
      expect(fp.methodCalls, calls0, reason: "a popped page still calls the service: ${fp.calls}");
      await done(tester, sub);
    }, timeout: const Timeout(Duration(minutes: 20)));
  }
}
