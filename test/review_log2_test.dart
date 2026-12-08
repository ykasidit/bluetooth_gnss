// Review round "log 2" of the trace-log work (commit ca580d6), Dart side: failure cases where
// the trace says nothing about what the person saw, where a repeating failure writes a line
// per item, and where "Mark problem, then Report" fails the person. Each test FAILS on ca580d6.
// Production code is not changed here.
import 'dart:io';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/log_viewer.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/settings_screen.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

void main() {
  late FakePlatform fp;
  late Directory tmp;

  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    mockStatusReset();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    tmp = Directory.systemTemp.createTempSync("review_log2");
    addTearDown(() => tmp.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/dlog.txt")..writeAsStringSync("");
    await initPrefs(prefs);
  }

  /// Every dlog line of the test, as the fake Java side wrote it.
  List<String> dlogs() => fp.traceFile!.readAsStringSync().split("D:btgnss_ui: ").skip(1).toList();

  Widget inApp(Widget home) =>
      PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home, navigatorObservers: [PageLogger()]));

  void phone(WidgetTester tester, Size size) {
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  // L2-D1  lib/channels.dart:19-25 (_setSend) and :213-216 / :176-183 (the engine-event handler
  // sets the send state; no dlog), lib/connect.dart:386-388 (only the connection state is
  // logged, "ui state: A -> B").
  // Scenario: a receiver that sends GGA but no RMC. The status block - the first thing on the
  // connected screen - turns to "The receiver sends no RMC sentence - nothing is sent". The
  // person reports "connected, but my map app has no position". The trace says "ui state:
  // Connecting -> Connected" and nothing else from Dart: the verdict the person was shown, the
  // one fact that answers the report, is not in it. CLAUDE.md lists "the connection state the
  // person sees" as covered; the send state is the other half of what they see.
  testWidgets('L2-D1 the "no RMC - nothing is sent" verdict the person sees is in the trace', (tester) async {
    await start();
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pump();
    final before = dlogs().length;
    for (var n = 1; n <= 5; n++) {
      fp.send({"GP_GGA_count": n, "gga_only": true}); // the service's counts-only event, through the real handler
      await tester.pump(const Duration(milliseconds: 100));
    }
    expect(sendStateNotifier.value.$1, SendState.noRmc, reason: "premise: the screen shows the no-RMC verdict");
    final lines = dlogs().skip(before).toList();
    // L23: the service writes this verdict (GGA without RMC, once per change: Java test_review_log2);
    // Dart writing it again was the same change twice in the trace.
    expect(lines.where((l) => l.startsWith("send state:")), isEmpty,
        reason: "the screen says \"${sendStateTitle(SendState.noRmc)}\"; Java tells it, the Dart lines since: $lines");
  });

  // L2-D2  the same code, the other verdicts: lib/ui_logic.dart:115-133 (sendState) ->
  // lib/channels.dart:176-183.
  // Scenario: (a) the receiver has no fix (status "Invalid"): the screen says "Receiver has no
  // fix - nothing is sent"; (b) Android does not take the position (mock_location_set_ts 0:
  // the app is no longer the mock location app, or the provider refused): "No valid position
  // yet - nothing is sent ... Check that Bluetooth GNSS is the mock location app"; (c) later
  // the position is sent. Three changes of what other apps get; none reaches the trace, so a
  // log cannot show WHEN sending stopped or that it ever started. One line per change is the
  // house rule for a state.
  testWidgets('L2-D2 changes of what is sent to other apps (no fix / not taken / sending) are in the trace', (tester) async {
    await start();
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pump();
    final before = dlogs().length;
    final seen = <SendState>[];
    void l() => seen.add(sendStateNotifier.value.$1);
    sendStateNotifier.addListener(l);
    addTearDown(() => sendStateNotifier.removeListener(l));
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.send({"GN_RMC_count": 1, "GN_GGA_count": 1, "status": "Invalid", "lat": 13.0, "lon": 100.0});
    await tester.pump(const Duration(milliseconds: 100));
    fp.send({"GN_RMC_count": 2, "GN_GGA_count": 2, "status": "Active", "mock_location_set_ts": 0});
    await tester.pump(const Duration(milliseconds: 100));
    fp.send({"GN_RMC_count": 3, "GN_GGA_count": 3, "status": "Active", "mock_location_set_ts": now, "mock_location_system_ts": now});
    await tester.pump(const Duration(milliseconds: 100));
    expect(seen.toSet().length, greaterThanOrEqualTo(2), reason: "premise: the screen's send state changed: $seen");
    final lines = dlogs().skip(before).toList();
    // L23: no fix / not taken / sent are written by the service (note_fix_state); Dart does not repeat them
    expect(lines.where((l) => l.startsWith("send state:")), isEmpty, reason: "the screen went through $seen; Java tells it: $lines");
  });

  // L2-D3  lib/log_viewer.dart:62-82 (issueUrl: the start header, then as many of the LAST
  // lines as fit in 6000 encoded characters) with :29-30 (markLine) and :278-281 (_mark).
  // Scenario: the page's own instruction - "When something goes wrong, tap Mark problem, then
  // Report". The person marks the moment (map app lost the position while driving), and
  // reports at the next stop, some minutes and a reconnect or two later. The issue carries
  // only the tail: about 40 lines. The mark and the lines just before it - the reason Mark
  // exists - are not in the issue, and nothing tells the person so.
  test('L2-D3 an issue made after "Mark problem" carries the marked moment', () {
    final lines = [
      "2026-12-06 10:00:00.000:I:start: === com.clearevo.bluetooth_gnss 2026.12.061 (202612061) process start (app) ===",
      "2026-12-06 10:00:00.001:I:start: device: Google Pixel 8 (google), Android 16 API 36",
      for (var i = 0; i < 300; i++) "2026-12-06 10:0${i ~/ 60}:${(i % 60).toString().padLeft(2, "0")}.000:D:btgnss: step $i",
      "2026-12-06 10:20:00.000:D:btgnss: link: no data from the receiver for 5 s (link still up)",
      "2026-12-06 10:20:03.000:D:btgnss_ui: $markLine",
      // the drive goes on: reconnects, heartbeats, pages opened
      for (var i = 0; i < 200; i++) "2026-12-06 10:2${1 + i ~/ 60}:${(i % 60).toString().padLeft(2, "0")}.000:D:btgnss: auto-reconnect thread - step $i of the next tries",
      "2026-12-06 10:30:00.000:D:btgnss_ui: page: open LogPage",
      "2026-12-06 10:30:05.000:D:btgnss_ui: log: report via github",
    ];
    final url = issueUrl("2026.12.061+202612061", lines);
    final body = Uri.decodeComponent(url.split("&body=")[1]);
    expect(body, contains("report via github"), reason: "premise: the end of the log is there");
    expect(body, contains(markLine), reason: "the person tapped Mark problem 200 lines before Report: the mark is not in the issue");
    expect(body, contains("no data from the receiver"), reason: "the line just before the mark - what went wrong - is not in the issue");
  });

  // L2-D4  lib/settings_screen.dart:156-164 (per stream row: double.parse of its lat / lon,
  // catch -> dlog('parse lat/lon exception: $e')).
  // Scenario: choosing a stream with "nearest first" on a caster whose rows have no position
  // (empty lat/lon fields are common on small and private casters; some write "N/A"). One
  // trace line per row - 900 lines for one tap - and each carries the exception's text, i.e.
  // the row's own field. L1-D9 made the list itself a count; this loop under it still writes
  // per row. A repeating failure is one line plus a count.
  testWidgets('L2-D4 stream rows without a position are one trace line, not one per row', (tester) async {
    await start({"ntrip_host": "caster.example", "ntrip_port": "2101", "use_ntrip": true, "list_nearest_streams_first": true, "ref_lat_lon": "18.7953,98.9986"});
    phone(tester, const Size(400, 900));
    await tester.pumpWidget(inApp(const Scaffold(body: SettingsScreen())));
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.settingsSink, isNotNull, reason: "premise: the settings screen listens");
    final before = dlogs().length;
    fp.settingsSink!.success(<String, Object?>{
      "callback_src": "get_mountpoint_list",
      "callback_payload": [for (var i = 0; i < 900; i++) "STR;MOUNT$i;City $i;RTCM 3.2;1004(1),1005(5);2;GPS+GLO;SNIP;THA;;;1;0;sNTRIP;none;B;N;0;"],
      "callback_error": "",
    });
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    final lines = dlogs().skip(before).toList();
    final perRow = lines.where((l) => l.contains("parse lat/lon exception")).length;
    await tester.pumpWidget(const SizedBox());
    expect(lines, isNotEmpty, reason: "premise: the callback is logged");
    expect(perRow, lessThanOrEqualTo(3), reason: "$perRow 'parse lat/lon exception' lines for one stream list of 900 rows (${lines.length} lines in all)");
  });

  // L2-D5  lib/log_viewer.dart:341-349 (_report: launchUrl false -> a SnackBar only).
  // Scenario: Report > "Open a GitHub issue" on a tablet without a browser that takes the
  // link (Fire tablets with the browser disabled, a kiosk car tablet). The person sees
  // "Could not open the browser", then sends the file instead. In that file the trace says
  // "log: report via github" and nothing more: that the report could not be opened - a
  // failure of the Report flow itself, on the largest user group's devices - is not written.
  testWidgets('L2-D5 a GitHub issue that could not be opened is in the trace', (tester) async {
    await start();
    phone(tester, const Size(400, 900));
    final m = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    const launcher = MethodChannel("plugins.flutter.io/url_launcher");
    const launcherAndroid = BasicMessageChannel<Object?>("dev.flutter.pigeon.url_launcher_android.UrlLauncherApi.launchUrl", StandardMessageCodec());
    final asked = <String>[];
    m.setMockMethodCallHandler(launcher, (call) async {
      asked.add(call.method);
      return false; // no app took the link
    });
    addTearDown(() => m.setMockMethodCallHandler(launcher, null));
    m.setMockDecodedMessageHandler<Object?>(launcherAndroid, (msg) async => [false]);
    addTearDown(() => m.setMockDecodedMessageHandler<Object?>(launcherAndroid, null));
    await tester.pumpWidget(inApp(Scaffold(appBar: AppBar(title: const Text("Log")), body: LogViewerXtermPage(filePath: fp.traceFile!.path))));
    await tester.pump(const Duration(milliseconds: 300));
    await tester.tap(find.text("Report"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    await tester.tap(find.text("Open a GitHub issue"));
    for (var i = 0; i < 10; i++) {
      await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 20)));
      await tester.pump(const Duration(milliseconds: 200));
    }
    final shown = find.textContaining("Could not open the browser").evaluate().isNotEmpty;
    final lines = dlogs();
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
    expect(lines.any((l) => l.contains("report via github")), isTrue, reason: "premise: the choice is logged: $lines");
    expect(shown, isTrue, reason: "premise: the person was told the browser did not open (launcher calls: $asked)");
    expect(lines.any((l) {
      final t = l.toLowerCase();
      return t.contains("could not open") || t.contains("not opened") || t.contains("failed");
    }), isTrue, reason: "the issue could not be opened and the trace only says: ${lines.where((l) => l.contains("report")).toList()}");
  });
}
