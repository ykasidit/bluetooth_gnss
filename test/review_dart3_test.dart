// Dart review round 3: one failing test per finding (D3-n). Production code is not changed here.
import 'dart:async';
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/const.dart';
import 'package:bluetooth_gnss/home.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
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

void bigSurface(WidgetTester tester) {
  tester.view.physicalSize = const Size(1600, 1200);
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.reset);
}

Directory tmpDir() {
  final d = Directory.systemTemp.createTempSync("btgnss_d3");
  addTearDown(() => d.deleteSync(recursive: true));
  return d;
}

void main() {
  late FakePlatform fp;

  Future<void> start([Map<String, Object> prefs = const {}]) async {
    resetGlobals();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": bdaddr, ...prefs});
  }

  // D3-1 connect_screen_connected.dart:254-273. A receiver named QSTARZ* gets its own rows, all
  // keyed "QSTARZ_<field>". The service sends the Rust packet as it is (on_read_object:
  // jsonToMap(object), keys fix_status_matched, hdop, battery_percent, ...); the Java code that
  // added the QSTARZ_ prefix went with commit 8ae27f9 (Oct 2025). So every Qstarz row stays
  // blank for the whole session, and the NMEA rows (speed, sats, HDOP) are not shown instead.
  testWidgets('D3-1 Qstarz receiver: the device rows show what the service sends', (tester) async {
    await start();
    bigSurface(tester);
    isQstarz.value = true; // getSelectedBdSummary(): the name starts with QSTARZ
    final sub = initEventChannels();
    await tester.pumpWidget(inApp(const ConnectScreenConnected()));
    final now = DateTime.now().millisecondsSinceEpoch;
    // bluetooth_gnss_service.on_read_object(), Qstarz branch: the packet (the sample in its
    // comment) plus what setMock() adds for a 3D fix
    fp.send({
      "fix_status": 3,
      "fix_status_matched": "3D",
      "rcr": 84,
      "millisecond": 700,
      "latitude": 6.41639016,
      "longitude": 101.37057211,
      "timestamp_s": 1726303552,
      "float_speed_kmh": 0.2592799961566925,
      "float_height_m": 27.68000030517578,
      "heading_degrees": 100.06999969482422,
      "g_sensor_x": -0.17578125,
      "g_sensor_y": 0.2578125,
      "g_sensor_z": 0.93359375,
      "max_snr": 22,
      "hdop": 1.850000023841858,
      "vdop": 0.9700000286102295,
      "satellite_count_view": 20,
      "satellite_count_used": 4,
      "fix_quality": 1,
      "fix_quality_matched": "GPS fix (SPS)",
      "battery_percent": 100,
      "mock_location_system_ts": now,
      "mock_location_set_ts": now,
      "lat": 6.41639016,
      "lon": 101.37057211,
    });
    await tester.pump(const Duration(milliseconds: 100));
    await expandAll(tester);
    final shown = {
      for (final t in const ["Fix status", "Fix quality", "HDOP", "N Satellites in view", "Battery (%)", "Float speed (km/h)"])
        t: rowValue(tester, t),
    };
    final lat = rowValue(tester, "Latitude");
    unawaited(sub.cancel());
    await tester.pumpWidget(const SizedBox());
    expect(lat, "6.4163902", reason: "the event reached the screen");
    expect(shown["Fix status"], "3D", reason: "the Qstarz rows show: $shown");
    expect(shown["Fix quality"], "GPS fix (SPS)", reason: "the Qstarz rows show: $shown");
    expect(shown["HDOP"], "1.85", reason: "the Qstarz rows show: $shown");
    expect(shown["N Satellites in view"], "20", reason: "the Qstarz rows show: $shown");
    expect(shown["Battery (%)"], "100", reason: "the Qstarz rows show: $shown");
    expect(shown["Float speed (km/h)"], "0.26", reason: "the Qstarz rows show: $shown");
  });

  // D3-2 settings_screen.dart:133 dlog('last_pos_valid: $lastPosValid $lastLat $lastLon').
  // ref_lat_lon is written by the Map tab at the first fix of each connection (map_screen.dart:96),
  // so "List streams" with "Sort by nearest" (the default) writes the user's position, 7 decimals,
  // to app_trace.txt - the file users share. House rule: no position in the trace log.
  testWidgets('D3-2 List streams: the reference position is not written to the trace file', (tester) async {
    await start({"ref_lat_lon": "35.6812362,139.7671248", "list_nearest_streams_first": true});
    bigSurface(tester);
    final trace = File("${tmpDir().path}/app_trace.txt")..writeAsStringSync("");
    fp.traceFile = trace;
    await app.prefService.set('use_ntrip', true);
    await tester.pumpWidget(inApp(const SettingsScreen()));
    await tester.pump();
    fp.sendSettings({
      "callback_src": "get_mountpoint_list",
      "callback_payload": [
        "STR;GOOD1;Bangkok;RTCM 3.2;1005(10);2;GPS+GLO;SNIP;THA;13.75;100.50;1;0;sNTRIP;none;B;N;0;",
        "STR;GOOD2;Chiba;RTCM 3.2;1005(10);2;GPS+GLO;SNIP;JPN;35.60;140.10;1;0;sNTRIP;none;B;N;0;",
      ],
    });
    await tester.pump(const Duration(milliseconds: 100));
    await tester.pump(const Duration(milliseconds: 100));
    final dialog = find.text('Choose a stream:').evaluate().isNotEmpty;
    await tester.pumpWidget(const SizedBox());
    expect(dialog, isTrue, reason: "the stream list was offered");
    final leaks = trace.readAsLinesSync().where((l) => l.contains("35.68") || l.contains("139.76")).toList();
    expect(leaks, isEmpty, reason: "app_trace.txt has the position: ${leaks.isEmpty ? '' : leaks.first}");
  });

  // D3-3 map_screen.dart:92-98. At the first fix of a connection the (hidden) Map tab saves
  // ref_lat_lon and calls setLiveArgs() to refresh the Settings field - which also sends the
  // offsets of the app's own settings to the service. A session started by Tasker's
  // bluetooth.CONNECT with a "config" override of the mock offsets (BT_MOCK_ARGS; the intent
  // goes to the Activity, so this UI is running) loses the override after its first fix.
  testWidgets('D3-3 the first fix does not replace the offsets the session was started with', (tester) async {
    await start({"mock_lat_offset_meters": "0.0", "mock_lon_offset_meters": "0.0"});
    bigSurface(tester);
    final dir = tmpDir();
    File("${dir.path}/app_trace.txt").writeAsStringSync("");
    app.log_dir = dir.path;
    fp.btConnected = true; // connected by Tasker with config {"mock_lat_offset_meters": 25}
    await tester.pumpWidget(inApp(const HomeScreen()));
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    final js = JavaSide();
    final now = DateTime.now().millisecondsSinceEpoch;
    for (var i = 0; i < 3; i++) {
      final ev = js.event(100.0 + i, now + i * 1000, now + i * 1000);
      ev["mock_lat_offset_meters"] = 25.0; // what the service applies and reports
      fp.send(ev);
      await tester.pump(const Duration(milliseconds: 100));
      await tester.pump(const Duration(milliseconds: 100));
    }
    final live = fp.lastLiveArgs;
    final n = fp.calls["setLiveArgs"] ?? 0;
    await tester.pumpWidget(const SizedBox());
    expect(n, 0,
        reason: "the service mocks with a 25 m latitude offset; after the first fix Dart sent setLiveArgs $live");
  });
}
