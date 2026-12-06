// Dart review round 1: one failing test per finding (D1-n). Production code is not changed here.
import 'dart:async';
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/const.dart';
import 'package:bluetooth_gnss/home.dart';
import 'package:bluetooth_gnss/log_viewer.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/settings_screen.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';
import 'package:xterm/xterm.dart';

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
  granted_perm = false;
}

Widget inApp(Widget child) =>
    PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: child)));

void bigSurface(WidgetTester tester) {
  // the test font is 1 em wide per glyph: give the rows room so only real overflows show
  tester.view.physicalSize = const Size(1600, 1200);
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.reset);
}

Directory tmpDir() {
  final d = Directory.systemTemp.createTempSync("btgnss_d1");
  addTearDown(() => d.deleteSync(recursive: true));
  return d;
}

Terminal terminalOf(WidgetTester tester) => tester.widget<TerminalView>(find.byType(TerminalView)).terminal;

int occurrences(String hay, String needle) => needle.allMatches(hay).length;

void main() {
  late FakePlatform fp;

  // inside the test body: flutter_test binds the channel fakes to the calling zone
  Future<void> start() async {
    resetGlobals();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": bdaddr});
  }

  // D1-1 channels.dart:92-105. Many receivers repeat the last position in a void RMC ("V").
  // The service then calls no setMock(), so the event has lat/lon but no mock_location_base_*:
  // the cast throws and every event writes an exception with a stack trace to the trace file.
  testWidgets('D1-1 void RMC that still carries a position: nothing is logged per event', (tester) async {
    await start();
    final sub = initEventChannels();
    final js = JavaSide();
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.send(js.event(6 * 3600 - 0.1, now, now)); // the last valid fix before the tunnel
    await tester.pump(const Duration(milliseconds: 100));
    final before = fp.dlogCount;
    for (var i = 0; i < 100; i++) {
      final ev = js.event(6 * 3600 + i / 10, now + i * 100, now + i * 100);
      expect(ev["status"], "Invalid");
      expect(ev["lat"], isA<double>());
      expect(ev.containsKey("mock_location_base_lat"), isFalse);
      fp.send(ev);
      await tester.pump(const Duration(milliseconds: 100));
    }
    final logged = fp.dlogCount - before;
    unawaited(sub.cancel()); // awaiting it hangs under the test's fake clock
    expect(logged, lessThanOrEqualTo(1),
        reason: "10 s of void RMCs at 10 Hz wrote $logged trace lines; the last: ${fp.dlogTail.isEmpty ? '' : fp.dlogTail.last.split('\n').first}");
  });

  // D1-2 log_viewer.dart:111 (_visibleLines.add): never trimmed, never read.
  testWidgets('D1-2 log viewer: every buffer stays bounded while the trace file grows', (tester) async {
    await start();
    bigSurface(tester);
    final f = File("${tmpDir().path}/app_trace.txt")..writeAsStringSync("");
    await tester.pumpWidget(inApp(LogViewerXtermPage(filePath: f.path)));
    await settleIo(tester);
    const maxLines = 10000;
    var n = 0;
    for (var chunk = 0; chunk < 6; chunk++) {
      final b = StringBuffer();
      for (var i = 0; i < maxLines ~/ 2; i++) {
        b.writeln("2026-12-04 10:00:00.000:D:btgnss: line ${n++}");
      }
      f.writeAsStringSync(b.toString(), mode: FileMode.append, flush: true);
      await tester.pump(const Duration(milliseconds: 500));
      await settleIo(tester);
    }
    expect(terminalOf(tester).buffer.getText(), contains("line ${n - 1}"));
    final lens = listFieldLengths("_LogViewerXtermPageState");
    final termLines = terminalOf(tester).buffer.lines.length;
    await tester.pumpWidget(const SizedBox());
    expect(lens.keys, containsAll(["_allLines"]));
    expect(termLines, lessThanOrEqualTo(maxLines + 200));
    for (final e in lens.entries) {
      expect(e.value, lessThanOrEqualTo(maxLines), reason: "${e.key} holds ${e.value} lines after $n were appended");
    }
  });

  // D1-3 connect_screen_connected.dart:163 (isNtripConnected.value read once at build).
  testWidgets('D1-3 connected screen follows the NTRIP link', (tester) async {
    await start();
    await app.prefService.set("ntrip_host", "caster.example.org");
    await app.prefService.set("ntrip_port", "2101");
    await app.prefService.set("ntrip_mountpoint", "TEST0");
    bigSurface(tester);
    await tester.pumpWidget(inApp(const ConnectScreenConnected()));
    expect(rowValue(tester, "State"), "Not connected");
    isNtripConnected.value = true; // checkConnectState() sets it every 2 s
    await tester.pump(const Duration(seconds: 2));
    expect(rowValue(tester, "State"), "Connected, waiting for data", reason: "the card still says 'Not connected'");
  });

  // D1-4 connect.dart:255-258: the connected branch returns before the device summary is read.
  // Back closes the activity (and the Dart isolate) while the service stays connected; so does
  // autostart at boot or a Tasker connect before the app was ever opened.
  testWidgets('D1-4 app opened while the service is already connected: device name and Qstarz rows', (tester) async {
    await start();
    bigSurface(tester);
    fp.bdMap = {bdaddr: "QSTARZ BL-1000GT"};
    fp.btConnected = true;
    await checkConnectState();
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tester.pump();
    expect(connectState.value, ConnectState.Connected);
    expect(find.text("Loading selected device..."), findsNothing,
        reason: "the connected card shows 'Loading selected device...' for the whole session");
    expect(find.textContaining("QSTARZ BL-1000GT"), findsWidgets);
    await expandAll(tester);
    expect(find.text("G-sensor X"), findsOneWidget, reason: "a Qstarz receiver gets the NMEA rows");
  });

  // D1-5a channels.dart:82-87: the line is only recomputed when an event arrives.
  testWidgets('D1-5a "Location sent" does not stay green when the events stop', (tester) async {
    await start();
    bigSurface(tester);
    final dir = tmpDir();
    File("${dir.path}/app_trace.txt").writeAsStringSync(""); // the Messages tab's file: not written in this test
    app.log_dir = dir.path;
    fp.btConnected = true;
    await tester.pumpWidget(inApp(const HomeScreen()));
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    final js = JavaSide();
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.send(js.event(100, now, now));
    await tester.pump(const Duration(milliseconds: 100));
    await expandAll(tester);
    String line() => tester.widget<Text>(find.textContaining("ocation sent")).data!;
    expect(line(), startsWith(okMark));
    // the receiver goes silent (the RFCOMM link is still up): 4 s of the real clock, 6 s of timers
    await tester.runAsync(() => Future<void>.delayed(const Duration(seconds: 4)));
    for (var i = 0; i < 3; i++) {
      await tester.pump(const Duration(seconds: 2));
    }
    final shown = line();
    await tester.pumpWidget(const SizedBox());
    expect(shown, isNot(startsWith(okMark)), reason: "4 s after the last fix the screen still says: $shown");
  });

  // D1-5b channels.dart:44-57: the age is taken from mock_location_set_ts, which carries the
  // user's "Live location timestamp offset (secs)" setting; the send time is mock_location_system_ts.
  test('D1-5b a timestamp offset of -5 s is not "expired"', () {
    const now = 1765000000000;
    final s = mockStatusFor({
      "status": "Autonomous",
      "mock_location_system_ts": now - 20,
      "mock_timestamp_offset_secs": -5.0,
      "mock_location_set_ts": now - 20 - 5000,
    }, now);
    expect(s, startsWith(okMark), reason: "a fix sent 20 ms ago is shown as: $s");
  });

  // D1-6 log_viewer.dart:73-75: setState every 300 ms for the Copy button, tab shown or not.
  testWidgets('D1-6 idle log viewer does not rebuild 3 times a second', (tester) async {
    await start();
    bigSurface(tester);
    final f = File("${tmpDir().path}/app_trace.txt")..writeAsStringSync("one line\n");
    await tester.pumpWidget(inApp(LogViewerXtermPage(filePath: f.path)));
    await settleIo(tester);
    final counts = await countRebuilds(() async {
      for (var i = 0; i < 600; i++) {
        await tester.pump(const Duration(milliseconds: 100)); // one minute, nothing happens
      }
    });
    await tester.pumpWidget(const SizedBox());
    final n = counts["LogViewerXtermPage"] ?? 0;
    final all = counts.values.fold(0, (a, b) => a + b);
    expect(n, lessThanOrEqualTo(5), reason: "$n rebuilds of the page ($all component rebuilds) in an idle minute");
  });

  // D1-7 log_viewer.dart:88-91: Timer.periodic starts a poll while the previous one still waits
  // for the file (slow storage, or the UI thread was busy for one interval).
  testWidgets('D1-7 log viewer: a slow poll is not overlapped by the next one', (tester) async {
    await start();
    bigSurface(tester);
    final f = File("${tmpDir().path}/app_trace.txt")..writeAsStringSync("");
    await tester.pumpWidget(inApp(LogViewerXtermPage(filePath: f.path)));
    await settleIo(tester);
    f.writeAsStringSync("first unique line\nsecond unique line\n", mode: FileMode.append, flush: true);
    await tester.pump(const Duration(milliseconds: 500)); // poll A starts, its file call is pending
    await tester.pump(const Duration(milliseconds: 500)); // poll B starts
    await settleIo(tester);
    final text = terminalOf(tester).buffer.getText();
    final ex = tester.takeException();
    await tester.pumpWidget(const SizedBox());
    expect(ex, isNull, reason: "overlapping polls threw: $ex");
    expect(occurrences(text, "first unique line"), 1, reason: "the line is shown ${occurrences(text, "first unique line")} times");
  });

  // D1-8 log_viewer.dart:151-161: "\x1B[2J" clears the screen, not the scrollback.
  testWidgets('D1-8 log viewer: search and Filter rebuild the view without old copies', (tester) async {
    await start();
    bigSurface(tester);
    final f = File("${tmpDir().path}/app_trace.txt")..writeAsStringSync("");
    await tester.pumpWidget(inApp(LogViewerXtermPage(filePath: f.path)));
    await settleIo(tester);
    final b = StringBuffer();
    for (var i = 0; i < 400; i++) {
      b.writeln(i % 2 == 0 ? "row $i. alpha" : "row $i. beta");
    }
    f.writeAsStringSync(b.toString(), mode: FileMode.append, flush: true);
    await tester.pump(const Duration(milliseconds: 500));
    await settleIo(tester);
    expect(occurrences(terminalOf(tester).buffer.getText(), "row 7. beta"), 1);
    await tester.enterText(find.byType(TextField), "beta");
    await tester.pump();
    final afterSearch = terminalOf(tester).buffer.getText();
    await tester.tap(find.byIcon(Icons.filter_alt_outlined)); // Filter
    await tester.pump();
    final afterFilter = terminalOf(tester).buffer.getText();
    await tester.pumpWidget(const SizedBox());
    expect(occurrences(afterSearch, "row 7. "), 1, reason: "after a search each old line is in the view ${occurrences(afterSearch, "row 7. ")} times");
    expect(occurrences(afterFilter, "alpha"), 0, reason: "Filter on 'beta' still shows ${occurrences(afterFilter, "alpha")} 'alpha' lines");
  });

  // D1-9 settings_screen.dart:103-108: "parts.length > 4" guards parts[8] and parts[9].
  testWidgets('D1-9 a short STR row in the sourcetable does not lose the whole stream list', (tester) async {
    await start();
    bigSurface(tester);
    await app.prefService.set('use_ntrip', true);
    await tester.pumpWidget(inApp(const SettingsScreen()));
    await tester.pump();
    fp.sendSettings({
      "callback_src": "get_mountpoint_list",
      "callback_payload": [
        "STR;GOOD1;Bangkok;RTCM 3.2;1005(10);2;GPS+GLO;SNIP;THA;13.75;100.50;1;0;sNTRIP;none;B;N;0;",
        "STR;SHORT;x;y;z;w",
      ],
    });
    await tester.pump(const Duration(milliseconds: 100));
    await tester.pump(const Duration(milliseconds: 100));
    final ex = tester.takeException();
    final dialog = find.text('Choose a stream:').evaluate().isNotEmpty;
    await tester.pumpWidget(const SizedBox());
    expect(ex, isNull, reason: "the listener threw: $ex");
    expect(dialog, isTrue, reason: "no stream list was offered");
  });

  // D1-10 connect_screen_connected.dart:93-97: the status Text sits in a Row without Flexible.
  testWidgets('D1-10 the status line fits a 360 dp phone', (tester) async {
    await start();
    final root = Platform.environment['FLUTTER_ROOT'];
    final font = File("$root/bin/cache/artifacts/material_fonts/Roboto-Regular.ttf");
    if (root == null || !font.existsSync()) {
      markTestSkipped("no Roboto in the SDK cache");
      return;
    }
    final fl = FontLoader("Roboto")..addFont(Future.value(ByteData.sublistView(font.readAsBytesSync())));
    await tester.runAsync(fl.load);
    tester.view.physicalSize = const Size(360, 2400);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    mockLocationSetStatus.value = mockStatusFor({"status": "Invalid"}, 0)!;
    sendStateNotifier.value = (SendState.noFix, 0);
    await tester.pumpWidget(PrefService(
        service: app.prefService,
        child: MaterialApp(theme: ThemeData.light(useMaterial3: true), home: const Scaffold(body: ConnectScreenConnected()))));
    final ex = tester.takeException();
    final w = tester.getSize(find.textContaining("Receiver has no fix").first).width;
    expect(ex, isNull, reason: "status text is $w px wide on a 360 px screen: ${ex.toString().split('\n').first}");
  });
}
