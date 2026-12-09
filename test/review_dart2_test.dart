// Dart review round 2: one failing test per finding (D2-n). Production code is not changed here.
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/const.dart';
import 'package:bluetooth_gnss/log_viewer.dart';
import 'package:bluetooth_gnss/main.dart' as app;
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';
import 'package:xterm/xterm.dart';

import 'support/fake_platform.dart';

const devA = "00:11:22:33:44:55";
const devB = "66:77:88:99:AA:BB";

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
  final d = Directory.systemTemp.createTempSync("btgnss_d2");
  addTearDown(() => d.deleteSync(recursive: true));
  return d;
}

Terminal terminalOf(WidgetTester tester) => tester.widget<TerminalView>(find.byType(TerminalView)).terminal;

void main() {
  late FakePlatform fp;

  Future<void> start() async {
    resetGlobals();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({...expAllOn, "target_bdaddr": devA});
  }

  // D2-1 connect.dart:85 (connect() reads target_bdaddr itself) / connect.dart:266-279 (a tick in
  // Connecting or Connected returns before getSelectedBdSummary()). The device card and isQstarz are
  // only written by an idle tick, every 2 s: a Connect tap within 2 s of choosing another receiver
  // in Settings connects to the new one while the card names the old one for the whole session.
  testWidgets('D2-1 Connect right after choosing another receiver: the card names the connected one', (tester) async {
    await start();
    bigSurface(tester);
    fp.bdMap = {devA: "Garmin GLO 2", devB: "QSTARZ BL-1000GT"};
    await checkConnectState(); // the 2 s tick, idle
    expect(connectState.value, ConnectState.ReadyToConnect, reason: connectStatus.value);
    expect(connectSelectedDevice.value, contains("Garmin GLO 2"));
    await app.prefService.set("target_bdaddr", devB); // Settings tab: the dropdown
    await onConnectTap(() async => null); // Connect tab: the button, before the next tick
    expect(fp.lastConnectArgs!["bdaddr"], devB);
    await checkConnectState();
    expect(connectState.value, ConnectState.Connecting);
    fp.connecting = false;
    fp.btConnected = true;
    await checkConnectState();
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tester.pump();
    for (var i = 0; i < 5; i++) {
      await checkConnectState(); // the session goes on
    }
    await tester.pump();
    await expandAll(tester);
    final shown = connectSelectedDevice.value;
    final qstarzRows = find.text("G-sensor X").evaluate().isNotEmpty;
    await tester.pumpWidget(const SizedBox());
    expect(connectState.value, ConnectState.Connected);
    expect(shown, contains("QSTARZ BL-1000GT"), reason: "connected to $devB, the Connected card says: $shown");
    expect(qstarzRows, isTrue, reason: "a Qstarz receiver gets the NMEA rows");
  });

  // D2-2 log_viewer.dart:128-130: with Follow off a new line goes to _allLines only; turning Follow
  // on again does not write what arrived meanwhile, so the view has a silent hole in the log.
  testWidgets('D2-2 log viewer: lines that arrive while Follow is off are shown when it is on again', (tester) async {
    await start();
    bigSurface(tester);
    final f = File("${tmpDir().path}/app_trace.txt")..writeAsStringSync("");
    await tester.pumpWidget(inApp(LogViewerXtermPage(filePath: f.path)));
    await settleIo(tester);
    f.writeAsStringSync("line before pause\n", mode: FileMode.append, flush: true);
    await tester.pump(const Duration(milliseconds: 500));
    await settleIo(tester);
    expect(terminalOf(tester).buffer.getText(), contains("line before pause"));
    await tester.tap(find.byIcon(Icons.vertical_align_bottom)); // Follow off: read without the view moving
    await tester.pump();
    f.writeAsStringSync("rfcomm link lost while paused\n", mode: FileMode.append, flush: true);
    await tester.pump(const Duration(milliseconds: 500));
    await settleIo(tester);
    await tester.tap(find.byIcon(Icons.pause_outlined)); // Follow on
    await tester.pump(const Duration(milliseconds: 400));
    f.writeAsStringSync("line after pause\n", mode: FileMode.append, flush: true);
    await tester.pump(const Duration(milliseconds: 500));
    await settleIo(tester);
    final text = terminalOf(tester).buffer.getText();
    await tester.pumpWidget(const SizedBox());
    expect(text, contains("line after pause"));
    expect(text, contains("rfcomm link lost while paused"),
        reason: "the view shows the lines before and after the pause, not the one between");
  });

  // D2-3 utils_ui.dart:122-126: setMock() puts speed_m_s/speed_kmh/alt/hdop as doubles that are NaN
  // when the receiver did not send them (RMC-only receiver, empty speed field); null is 'No data',
  // NaN is printed.
  testWidgets('D2-3 a value the receiver did not send is not shown as NaN', (tester) async {
    await start();
    bigSurface(tester);
    final sub = initEventChannels();
    await tester.pumpWidget(inApp(const ConnectScreenConnected()));
    final now = DateTime.now().millisecondsSinceEpoch;
    final ev = JavaSide().event(100, now, now);
    // bluetooth_gnss_service.setMock() for an RMC without speed, from a receiver without GGA/GSA
    ev["speed_m_s"] = double.nan;
    ev["speed_kmh"] = double.nan;
    ev["speed_mph"] = double.nan;
    ev["hdop"] = double.nan;
    ev["mock_location_set_alt"] = double.nan;
    fp.send(ev);
    await tester.pump(const Duration(milliseconds: 100));
    await expandAll(tester);
    final shown = {
      for (final t in const ['Speed (km/h)', 'Speed (mph)', 'Speed (m/s)', 'HDOP', 'Sent: alt (m)']) t: rowValue(tester, t),
    };
    await tester.pumpWidget(const SizedBox());
    await sub.cancel().timeout(const Duration(milliseconds: 1), onTimeout: () {});
    final nan = shown.entries.where((e) => e.value.contains("NaN")).map((e) => e.key).toList();
    expect(nan, isEmpty, reason: "rows that print NaN: $nan");
  });
}
