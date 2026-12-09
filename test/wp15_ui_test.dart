// WP15 on screen, over the fake Java side: the fix badge in every page's AppBar, per-band
// signal bars, the sky plot and the map turned by the phone's compass (a fake compass event
// channel), the trip figures fed through the real engine-event handler, and a tapped UBX line
// on the Receiver data page showing its decoded fields (never written to the trace).
import 'dart:io';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/compass.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/fix_badge.dart';
import 'package:bluetooth_gnss/gnss_view.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/rx_data_logic.dart';
import 'package:bluetooth_gnss/rx_data_screen.dart';
import 'package:bluetooth_gnss/session_plot.dart';
import 'package:bluetooth_gnss/ui_logic.dart' show SendState;
import 'package:bluetooth_gnss/trip_view.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const navPvt = "B5 62 01 07 5C 00 28 E2 2A 0C E6 07 02 08 08 29 3B 37 15 00 00 00 D0 7F 05 00 05 03 EA 1F 4E 10 "
    "BA 14 95 DB 1C 13 C6 19 01 00 72 D5 00 00 AD 02 00 00 E4 01 00 00 00 00 00 00 00 00 00 00 00 00 "
    "00 00 00 00 00 00 3E B7 BA 01 0A 00 00 00 CD C1 1E 00 0F 27 00 00 22 9E 45 33 00 00 00 00 00 00 "
    "00 00 12 71";

void main() {
  late FakePlatform fp;
  late Directory tmp;
  MockStreamHandlerEventSink? compassSink;
  var compassListens = 0, compassCancels = 0;

  Future<void> start() async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    mockStatusReset();
    compassResetForTest();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    tmp = Directory.systemTemp.createTempSync("wp15");
    addTearDown(() => tmp.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/dlog.txt")..writeAsStringSync("");
    app.log_dir = tmp.path;
    await initPrefs();
    await app.prefService.setDefaultValues(app.appDefaults);
    compassPrefsLoad(app.prefService);
    compassListens = compassCancels = 0;
    compassSink = null;
    final m = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    m.setMockStreamHandler(
        compassEvents,
        MockStreamHandler.inline(onListen: (args, sink) {
          compassListens++;
          compassSink = sink;
        }, onCancel: (args) {
          compassCancels++;
          compassSink = null;
        }));
    addTearDown(() => m.setMockStreamHandler(compassEvents, null));
  }

  Widget inApp(Widget home) => PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home));

  void phone(WidgetTester tester, Size size, {double textScale = 1.0}) {
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1;
    tester.platformDispatcher.textScaleFactorTestValue = textScale;
    addTearDown(tester.view.reset);
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  }

  Future<void> end(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
    connectState.value = ConnectState.Loading;
    sendStateNotifier.value = (SendState.waiting, 0);
    skyCompass.value = false;
    mapCompass.value = false;
    compassResetForTest();
  }

  String trace() => fp.traceFile!.readAsStringSync();

  testWidgets("fix badge: in the AppBar while connected, short word, spoken in full, fits 360 px at text 1.5", (tester) async {
    await start();
    phone(tester, const Size(360, 640), textScale: 1.5);
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pump();
    await tester.pumpWidget(inApp(Scaffold(appBar: AppBar(title: const Text("Position scatter"), actions: const [FixBadge()]))));
    await tester.pump();
    expect(find.text("RTK FIX"), findsNothing, reason: "nothing before a session");
    connectState.value = ConnectState.Connected;
    await tester.pump();
    fp.send({"ANY_fix_quality": 4, "fix_quality": 4});
    sendStateNotifier.value = (SendState.sending, 0.2);
    await tester.pump();
    await tester.pump();
    expect(find.text("RTK FIX"), findsOneWidget);
    expect(tester.takeException(), isNull);
    final sem = tester.getSemantics(find.ancestor(of: find.text("RTK FIX"), matching: find.byType(Semantics)).first);
    expect(sem.label, "Fix: RTK fixed");
    fp.send({"ANY_fix_quality": 5, "fix_quality": 5});
    await tester.pump();
    await tester.pump();
    expect(find.text("FLOAT"), findsOneWidget);
    sendStateNotifier.value = (SendState.stale, 12);
    await tester.pump();
    expect(tester.getSemantics(find.ancestor(of: find.text("FLOAT"), matching: find.byType(Semantics)).first).label, contains("last known"));
    connectState.value = ConnectState.ReadyToConnect;
    await tester.pump();
    expect(find.text("FLOAT"), findsNothing, reason: "gone when the session ends");
    await end(tester);
  });

  test("every page's AppBar carries the fix badge (the stream chooser and QR are full-screen dialogs)", () {
    for (final f in Directory("lib").listSync().whereType<File>().where((f) => f.path.endsWith(".dart"))) {
      final s = f.readAsStringSync();
      final bars = "AppBar(".allMatches(s).length;
      if (bars == 0 || f.path.endsWith("ntrip_settings.dart")) {
        continue;
      }
      expect("FixBadge()".allMatches(s).length, bars, reason: f.path);
    }
  });

  testWidgets("signal bars: one bar per band with its name; a receiver without signal ids keeps one bar", (tester) async {
    await start();
    phone(tester, const Size(360, 640));
    final banded = parseSats([
      {
        "sys": "GP",
        "prn": 5,
        "el": 40,
        "az": 120,
        "cn0": 41,
        "used": true,
        "sigs": [
          [1, 44],
          [7, 41]
        ]
      },
      {
        "sys": "GA",
        "prn": 12,
        "el": 30,
        "az": 200,
        "cn0": 38,
        "used": true,
        "sigs": [
          [7, 38],
          [2, 36]
        ]
      },
    ])!;
    await tester.pumpWidget(inApp(Scaffold(body: SingleChildScrollView(child: SignalBars(banded)))));
    await tester.pump();
    for (final b in ["L1", "L5", "E1", "E5b"]) {
      expect(find.text(b), findsOneWidget, reason: b);
    }
    expect(find.text("44"), findsOneWidget);
    expect(find.text("36"), findsOneWidget);
    expect(tester.takeException(), isNull);
    final plain = parseSats([
      {"sys": "GP", "prn": 5, "el": 40, "az": 120, "cn0": 41, "used": true},
    ])!;
    await tester.pumpWidget(inApp(Scaffold(body: SingleChildScrollView(child: SignalBars(plain)))));
    await tester.pump();
    expect(find.text("L1"), findsNothing);
    expect(find.text("41"), findsOneWidget);
    await end(tester);
  });

  testWidgets("sky plot: north up by default; the compass option turns it, holds the sensor only while shown", (tester) async {
    await start();
    phone(tester, const Size(400, 900));
    satsInView.value = parseSats([
      {"sys": "GP", "prn": 5, "el": 0, "az": 90, "cn0": 41, "used": true},
    ])!;
    satsStale.value = false;
    await tester.pumpWidget(inApp(const Scaffold(body: SingleChildScrollView(child: SkySection()))));
    await tester.pump();
    expect(compassListens, 0, reason: "the sensor is off by default");
    Offset sat() => tester.getCenter(find.text("5"));
    Offset mid() => tester.getCenter(find.byType(SkyPlot));
    expect(sat().dx - mid().dx, greaterThan(50), reason: "east on the right, north up");
    await tester.tap(find.byKey(const ValueKey("sky_compass")));
    await tester.pump();
    expect(app.prefService.get(prefSkyCompass), isTrue);
    expect(compassListens, 1);
    expect(find.text("Compass: waiting for the phone's sensor."), findsOneWidget);
    compassSink!.success({"az_mag": 90.0, "acc": 3});
    await tester.pump();
    expect(find.textContaining("top of the screen 90 degrees from magnetic north"), findsOneWidget,
        reason: "no position: magnetic, and said so");
    expect(mid().dy - sat().dy, greaterThan(50), reason: "facing east: the east satellite is at the top");
    expect((sat().dx - mid().dx).abs(), lessThan(2));
    expect(find.bySemanticsLabel(RegExp("turned with the phone, top 90 degrees")), findsOneWidget);
    expect(find.bySemanticsLabel(RegExp("north up")), findsNothing);
    compassSink!.success({"az_mag": 90.0, "acc": 0});
    await tester.pump();
    expect(find.textContaining("inaccurate"), findsOneWidget);
    expect(trace(), isNot(contains("az_mag")));
    await tester.tap(find.byKey(const ValueKey("sky_compass")));
    await tester.pump();
    expect(compassCancels, 1, reason: "back to north up: the sensor stops");
    expect(sat().dx - mid().dx, greaterThan(50));
    await tester.tap(find.byKey(const ValueKey("sky_compass")));
    await tester.pump();
    expect(compassListens, 2);
    await tester.pumpWidget(const SizedBox());
    await tester.pump();
    expect(compassCancels, 2, reason: "the page went: the sensor stops");
    await end(tester);
  });

  testWidgets("sky plot: a phone without the sensor says so and stays north up", (tester) async {
    await start();
    phone(tester, const Size(400, 900));
    satsInView.value = parseSats([
      {"sys": "GP", "prn": 5, "el": 0, "az": 90, "cn0": 41, "used": true},
    ])!;
    satsStale.value = false;
    skyCompass.value = true;
    await tester.pumpWidget(inApp(const Scaffold(body: SingleChildScrollView(child: SkySection()))));
    await tester.pump();
    expect(compassListens, 1);
    compassSink!.success({"none": true});
    await tester.pump();
    await tester.pump();
    expect(find.text("This phone has no compass sensor: shown north up."), findsOneWidget);
    expect(tester.getCenter(find.text("5")).dx - tester.getCenter(find.byType(SkyPlot)).dx, greaterThan(50));
    await end(tester);
  });

  testWidgets("map: heading up by compass from Map layers, off by default; North up turns it off", (tester) async {
    await start();
    phone(tester, const Size(400, 800));
    await tester.pumpWidget(inApp(const Scaffold(body: MapScreen())));
    await tester.pump(const Duration(milliseconds: 300));
    expect(compassListens, 0);
    await tester.tap(find.byTooltip("Map layers"));
    await tester.pump(const Duration(milliseconds: 500));
    await tester.ensureVisible(find.byKey(const ValueKey("map_compass_tile")));
    await tester.pump(const Duration(milliseconds: 300));
    await tester.tap(find.byKey(const ValueKey("map_compass_tile")));
    await tester.pump(const Duration(milliseconds: 300));
    expect(app.prefService.get(prefMapCompass), isTrue);
    expect(compassListens, 1);
    await tester.tapAt(const Offset(200, 50)); // close the sheet
    await tester.pump(const Duration(milliseconds: 500));
    compassSink!.success({"az_mag": 90.0, "acc": 3});
    await tester.pump(const Duration(milliseconds: 100));
    final st = tester.state<MapScreenState>(find.byType(MapScreen));
    expect(st.mapController.camera.rotation, closeTo(-90, 0.01));
    expect(find.byKey(const ValueKey("map_compass_note")), findsOneWidget);
    compassSink!.success({"az_mag": 90.4, "acc": 3});
    await tester.pump(const Duration(milliseconds: 100));
    expect(st.mapController.camera.rotation, closeTo(-90, 0.01), reason: "under a degree: no redraw");
    await tester.pump(const Duration(milliseconds: 300));
    await tester.tap(find.byTooltip("North up"));
    await tester.pump(const Duration(milliseconds: 300));
    expect(mapCompass.value, isFalse);
    expect(app.prefService.get(prefMapCompass), isFalse);
    expect(st.mapController.camera.rotation, 0);
    expect(compassCancels, 1);
    await end(tester);
  });

  testWidgets("trip: figures from engine events through the real handler; reset; a new session starts at zero", (tester) async {
    await start();
    phone(tester, const Size(400, 900));
    sessionPlotReset();
    await app.prefService.set("speed_unit", "kmh");
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pump();
    await tester.pumpWidget(inApp(const Scaffold(body: SingleChildScrollView(child: TripSection()))));
    await tester.pump();
    final t0 = DateTime.utc(2026, 12, 9, 1).millisecondsSinceEpoch;
    for (var i = 0; i <= 60; i++) {
      // 10 m/s due north, 1 m accuracy: 600 m in a minute
      fp.send({"ANY_rmc_ts": t0 + i * 1000, "lat": 13.0 + i * 10 / 111194.9, "lon": 100.0, "speed_m_s": 10.0, "accuracy_h_m": 1.0});
    }
    await tester.pump();
    await tester.pump();
    expect(rowValue(tester, "Distance"), contains("600"));
    expect(rowValue(tester, "Session time"), contains("01:00"));
    expect(rowValue(tester, "Maximum speed"), contains("36.0"));
    expect(trace(), isNot(contains("13.0")), reason: "positions never reach the trace");
    await tester.tap(find.byTooltip("Start the trip figures again"));
    await tester.pump();
    expect(rowValue(tester, "Distance"), contains("0"));
    expect(rowValue(tester, "Session time"), contains("00:00"));
    for (var i = 61; i <= 70; i++) {
      fp.send({"ANY_rmc_ts": t0 + i * 1000, "lat": 13.0 + i * 10 / 111194.9, "lon": 100.0, "speed_m_s": 10.0, "accuracy_h_m": 1.0});
    }
    await tester.pump();
    await tester.pump();
    expect(rowValue(tester, "Distance"), contains("90"));
    sessionPlotReset(); // what connect() does for a new session
    await tester.pump();
    expect(rowValue(tester, "Distance"), "0");
    expect(rowValue(tester, "Maximum speed"), "-");
    await end(tester);
  });

  testWidgets("Receiver data: a tapped UBX line shows its fields; nothing decoded reaches the trace", (tester) async {
    await start();
    phone(tester, const Size(400, 900));
    fp.btConnected = true;
    await tester.pumpWidget(inApp(const ReceiverDataScreen()));
    fp.rxLine("ubx", "UBX NAV-PVT", navPvt);
    for (var i = 0; i < 3; i++) {
      await tester.pump(const Duration(milliseconds: rxPollMs));
    }
    expect(find.textContaining("(+36 bytes)"), findsOneWidget, reason: "the line shows 64 bytes");
    await tester.tap(find.textContaining("(+36 bytes)"));
    await tester.pump(const Duration(milliseconds: 400));
    expect(find.byType(AlertDialog), findsOneWidget);
    expect(find.textContaining("lat  32.0658325 deg", findRichText: true), findsOneWidget);
    expect(find.textContaining("Checksum  OK", findRichText: true), findsOneWidget);
    expect(trace(), isNot(contains("32.0658")));
    expect(trace(), isNot(contains("34.7738")));
    await tester.tap(find.text("Close"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    expect(find.byType(Dialog), findsNothing);
    await end(tester);
  });
}
