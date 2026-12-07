// Review round "log 15" of the trace-log work (commit 2b57c35), Dart side. Read for this
// round: the 2 s state check's channel calls (connect.dart, home.dart, mock_guide.dart),
// app_log.dart, and the L14 fix in log_viewer.dart (_pollAppend's header tracking, Delete,
// a file restarted at its cap). No finding met the round's bar; the tests below PASS and
// record what was checked. Production code is not changed.
import 'dart:io';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/log_viewer.dart';
import 'package:bluetooth_gnss/main.dart' as app;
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
    tmp = Directory.systemTemp.createTempSync("review_log15");
    addTearDown(() => tmp.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/dlog.txt")..writeAsStringSync("");
    await initPrefs(prefs);
  }

  Widget inApp(Widget home) =>
      PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home, navigatorObservers: [PageLogger()]));

  Future<void> settle(WidgetTester tester, [int n = 6]) async {
    for (var i = 0; i < n; i++) {
      await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 20)));
      await tester.pump(const Duration(milliseconds: 600));
    }
  }

  List<String> header(String day, String version, String who) => [
        "$day 07:30:00.000:I:start: === com.clearevo.bluetooth_gnss $version process start ($who), tz Asia/Tokyo, locale ja_JP ===",
        "$day 07:30:00.001:I:start: device: Amazon KFTRWI (Amazon), Android 9 API 28, patch 2023-05-01, ABI arm64-v8a",
        "$day 07:30:00.002:I:start: permissions: nearby yes, location yes, notifications yes",
        "$day 07:30:00.003:I:start: mock location app is this app: yes",
      ];

  String steady(String tag, int i) => "2026-12-06 10:00:00.000:D:btgnss: hb: $tag up ${i}m, fixes ${i * 600}";

  // Checked (PASSES): the Log page is open while the trace file is restarted at its cap
  // (Java cuts it in place and writes the process start header again) and the service then
  // writes more than the page's 10000 lines. An issue opened afterwards carries the header
  // written after the cut, once, and the newest lines; nothing of the file before the cut.
  testWidgets('L15 checked: a file restarted at its cap under the open Log page keeps one current start header', (tester) async {
    await start();
    tester.view.physicalSize = const Size(400, 900);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final m = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    const launcherAndroid = BasicMessageChannel<Object?>("dev.flutter.pigeon.url_launcher_android.UrlLauncherApi.launchUrl", StandardMessageCodec());
    String? url;
    m.setMockDecodedMessageHandler<Object?>(launcherAndroid, (msg) async {
      url = (msg as List<Object?>).whereType<String>().first;
      return [true];
    });
    addTearDown(() => m.setMockDecodedMessageHandler<Object?>(launcherAndroid, null));
    const launcher = MethodChannel("plugins.flutter.io/url_launcher");
    m.setMockMethodCallHandler(launcher, (call) async {
      if (call.method == "launch") {
        url = (call.arguments as Map<Object?, Object?>)["url"] as String?;
      }
      return true;
    });
    addTearDown(() => m.setMockMethodCallHandler(launcher, null));

    final b = StringBuffer();
    header("2026-11-10", "2026.11.101 (202611101)", "app").forEach(b.writeln);
    for (var i = 0; i < 9000; i++) {
      b.writeln(steady("old", i));
    }
    fp.traceFile!.writeAsStringSync(b.toString());
    final oldLen = fp.traceFile!.lengthSync();
    await tester.pumpWidget(inApp(Scaffold(appBar: AppBar(title: const Text("Log")), body: LogViewerXtermPage(filePath: fp.traceFile!.path))));
    await settle(tester, 12);

    // the cut: a shorter file that begins with the header again
    final c = StringBuffer();
    header("2026-12-06", "2026.12.061 (202612061)", "service").forEach(c.writeln);
    for (var i = 0; i < 300; i++) {
      c.writeln(steady("new", i));
    }
    fp.traceFile!.writeAsStringSync(c.toString());
    expect(fp.traceFile!.lengthSync(), lessThan(oldLen), reason: "premise: the file is shorter than where the page had read to");
    await settle(tester, 8);
    // then more than the page keeps, in steps as the service writes them
    for (var step = 0; step < 4; step++) {
      final d = StringBuffer();
      for (var i = 0; i < 3000; i++) {
        d.writeln(steady("new", 300 + step * 3000 + i));
      }
      fp.traceFile!.writeAsStringSync(d.toString(), mode: FileMode.append);
      await settle(tester, 6);
    }

    await tester.tap(find.text("Report"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    await tester.tap(find.text("Open a GitHub issue"));
    await settle(tester, 10);
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
    expect(url, isNotNull, reason: "premise: the issue link was opened");
    final block = Uri.decodeComponent(url!.split("&body=")[1]).split("```")[1];
    expect(block, contains("hb: new up 12299m"), reason: "the newest line is in the issue");
    final headerLines = block.split("\n").where((l) => l.contains(":start: ")).toList();
    expect(headerLines.join("\n"), allOf(contains("2026.12.061"), contains("device: Amazon KFTRWI"), contains("permissions: nearby yes")),
        reason: "the header written after the cut is in the issue");
    expect(headerLines.where((l) => l.contains(" process start ")).length, 1, reason: "one start header: ${headerLines.join(" | ")}");
    expect(block, isNot(contains("2026.11.101")), reason: "nothing of the file before the cut");
    expect(block, isNot(contains("hb: old")), reason: "nothing of the file before the cut");
  });

  // Checked (PASSES): pure rules of the page's reads.
  test('L15 checked: where the next read starts, and which header a list of lines gives', () {
    expect(nextReadStart(500, 90000000), 0, reason: "a file shorter than the read position was cut: read from its start");
    expect(nextReadStart(90000000, 90000000), 90000000);
    expect(firstReadStart(logTailBytes), 0);
    expect(firstReadStart(logTailBytes + 7), 7);
    final lines = [...header("2026-11-10", "2026.11.101 (202611101)", "app"), steady("x", 1)];
    expect(startHeader(lines).length, 4);
    expect(startHeader([steady("x", 1), steady("x", 2)]), isEmpty, reason: "no header in the lines: none invented");
  });
}
