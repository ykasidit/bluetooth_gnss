// Review round "log 14" of the trace-log work (commit b5e6a09), Dart side. Read for this round:
// the L13 fix in log_viewer.dart (lastHeaderBefore and where _initFile calls it), the Log
// page's first read / trim / Report flow, the 2 s state check's channel calls (home.dart,
// connect.dart). L14-D1 and L14-D2 FAIL on b5e6a09 at their last assertion; the "checked"
// test PASSES and records what was found right. Production code is not changed.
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
    tmp = Directory.systemTemp.createTempSync("review_log14");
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

  List<String> header(String day, String version, String who, String notif, String mockApp) => [
        "$day 07:30:00.000:I:start: === com.clearevo.bluetooth_gnss $version process start ($who), tz Asia/Tokyo, locale ja_JP ===",
        "$day 07:30:00.001:I:start: device: Amazon KFTRWI (Amazon), Android 9 API 28, patch 2023-05-01, ABI arm64-v8a",
        "$day 07:30:00.002:I:start: permissions: nearby yes, location yes, notifications $notif",
        "$day 07:30:00.003:I:start: mock location app is this app: $mockApp",
      ];

  // a steady session's lines at their real size: the heartbeat, a link coming and going
  // (about 60 bytes each; the page's 1 MB tail holds some 17000 of them, its list 10000)
  String steady(int i) => "2026-12-0${4 + i ~/ 5000} 10:00:00.000:D:btgnss: hb: up ${i}m, fixes ${i * 600}";

  // Opens the Log page on the trace file, taps Report > Open a GitHub issue, and returns the
  // log block of the issue it would open.
  Future<String> issueBlock(WidgetTester tester) async {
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
    await tester.pumpWidget(inApp(Scaffold(appBar: AppBar(title: const Text("Log")), body: LogViewerXtermPage(filePath: fp.traceFile!.path))));
    await settle(tester, 12);
    await tester.tap(find.text("Report"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    await tester.tap(find.text("Open a GitHub issue"));
    await settle(tester, 10);
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
    expect(url, isNotNull, reason: "premise: the issue link was opened");
    final body = Uri.decodeComponent(url!.split("&body=")[1]);
    return body.split("```")[1];
  }

  // L14-D1  lib/log_viewer.dart _initFile (:222-238): the L13 fix reads the start header from
  // the file only `if (tailStart > 0)`, i.e. when the file is over logTailBytes (1 MB). The
  // page's list keeps 10000 lines (_trimLines, :192). Lines of a steady session are about 60
  // bytes (heartbeat, link lost / connected again, fix state), so a file UNDER 1 MB holds up
  // to some 17000 of them: the first read takes the whole file, the trim drops its first
  // lines, the header with them, and nothing read it from the file.
  // Scenario: the app installed a few weeks ago on a car tablet, one process since the last
  // boot (the service runs for days), the trace at 700 KB / 12000 lines. The person opens
  // Log > Report > Open a GitHub issue: the issue has NO start header - no version line, no
  // device, no Android version, no permissions - the first things a developer needs.
  testWidgets('L14-D1 an issue from a file under 1 MB with over 10000 lines still has its start header', (tester) async {
    await start();
    final b = StringBuffer();
    header("2026-12-04", "2026.12.061 (202612061)", "service", "yes", "yes").forEach(b.writeln);
    for (var i = 0; i < 12000; i++) {
      b.writeln(steady(i));
    }
    fp.traceFile!.writeAsStringSync(b.toString());
    expect(fp.traceFile!.lengthSync(), lessThan(logTailBytes), reason: "premise: the whole file is the page's first read");
    final block = await issueBlock(tester);
    expect(block, contains("hb: up 11999m"), reason: "premise: the tail of the running process is in the issue");
    final headerLines = block.split("\n").where((l) => l.contains(":start: ")).join("\n");
    expect(headerLines, allOf(contains("2026.12.061"), contains("device: Amazon KFTRWI"), contains("permissions: nearby yes")),
        reason: "the issue carries no start header: the file's only one was in the first read, 12000 lines back,"
            " and the page keeps 10000. Header lines in the issue: '$headerLines'");
  });

  // L14-D2  the same gap with a file over 1 MB: lastHeaderBefore(scan, tailStart) looks only
  // BEFORE the tail. When the running process's header is inside the tail but more than
  // 10000 lines back, the trim drops it and the fallback is the last header before the
  // tail: the PREVIOUS process's.
  // Scenario: the L13 one, with realistic line lengths. The file starts with the first run
  // after install (older version, notifications not allowed, mock location app not chosen).
  // The app was updated and set up; the process running now has written 13000 short lines
  // (about 800 KB). The issue's start header is the old run's: the old version beside
  // "App <new version>", "mock location app is this app: no".
  testWidgets('L14-D2 the start header in an issue is the running process\'s when it is in the tail but over 10000 lines back', (tester) async {
    await start();
    final b = StringBuffer();
    header("2026-11-10", "2026.11.101 (202611101)", "app", "no", "no").forEach(b.writeln);
    final pad = "x" * 60;
    for (var i = 0; i < 4000; i++) {
      b.writeln("2026-11-10 08:00:00.000:D:btgnss: mock: waiting for the mock location app setting (first run line $i) $pad");
    }
    final before = b.length;
    header("2026-12-04", "2026.12.061 (202612061)", "service", "yes", "yes").forEach(b.writeln);
    for (var i = 0; i < 13000; i++) {
      b.writeln(steady(i));
    }
    fp.traceFile!.writeAsStringSync(b.toString());
    final len = fp.traceFile!.lengthSync();
    expect(len, greaterThan(logTailBytes), reason: "premise: the page opens on a tail");
    expect(before, greaterThan(firstReadStart(len)), reason: "premise: the running process's header is inside the tail");
    final block = await issueBlock(tester);
    expect(block, contains("hb: up 12999m"), reason: "premise: the tail of the running process is in the issue");
    expect(block, contains(" process start "), reason: "premise: the issue carries a start header");
    final headerLines = block.split("\n").where((l) => l.contains(":start: ")).join("\n");
    expect(headerLines, allOf(contains("2026.12.061"), contains("mock location app is this app: yes")),
        reason: "the issue's start header is not the one of the process that wrote its lines (2026.12.061, mock app yes)"
            " but the previous process's:\n$headerLines");
  });

  // Checked and found right (PASSES): lastHeaderBefore itself. A header whose " process
  // start " mark straddles a 1 MB chunk edge is found; a header that starts at or after
  // `end` is not taken (the one before it is); a file shorter than `end` (cut while the page
  // was open) gives the header it has, or none, without throwing; a file with no header
  // before `end` gives none.
  test('L14 checked: lastHeaderBefore at a chunk edge, at the tail edge and on a cut file', () async {
    final dir = Directory.systemTemp.createTempSync("review_log14_hdr");
    addTearDown(() => dir.deleteSync(recursive: true));
    final old = header("2026-11-10", "2026.11.101 (202611101)", "app", "no", "no");
    final cur = header("2026-12-04", "2026.12.061 (202612061)", "service", "yes", "yes");
    const chunk = 1024 * 1024;
    final line = "2026-12-04 10:00:00.000:D:btgnss: hb: up, fixes sent ${"y" * 40}\n";

    Future<List<String>> scan(File f, int end) async {
      final raf = await f.open();
      try {
        return await lastHeaderBefore(raf, end);
      } finally {
        await raf.close();
      }
    }

    // the mark of the current header straddles the edge between two chunks counted back
    // from `end`: every split point of the mark is tried
    for (var cut = 1; cut < " process start ".length; cut++) {
      final b = StringBuffer();
      old.forEach(b.writeln);
      while (b.length < 300000) {
        b.write(line);
      }
      final markAt = b.length + cur[0].indexOf(" process start ");
      cur.forEach(b.writeln);
      final end = markAt + cut + chunk; // so the first chunk [end - 1 MB, end) starts inside the mark
      while (b.length < end + 5000) {
        b.write(line);
      }
      final f = File("${dir.path}/edge_$cut.txt")..writeAsStringSync(b.toString());
      final h = await scan(f, end);
      expect(h.join("\n"), contains("2026.12.061"), reason: "mark split $cut bytes into the newer chunk: the header was missed");
      expect(h.length, 4);
    }

    // a header that begins at `end` belongs to the tail, not to "before"
    final b = StringBuffer();
    old.forEach(b.writeln);
    for (var i = 0; i < 200; i++) {
      b.write(line);
    }
    final end = b.length;
    cur.forEach(b.writeln);
    b.write(line);
    final f = File("${dir.path}/tail_edge.txt")..writeAsStringSync(b.toString());
    expect((await scan(f, end)).join("\n"), contains("2026.11.101"));
    expect((await scan(f, f.lengthSync())).join("\n"), contains("2026.12.061"));

    // the file was cut (Delete the log, or the cap) after `end` was taken
    final cutFile = File("${dir.path}/cut.txt")..writeAsStringSync("${cur.join("\n")}\n$line");
    expect((await scan(cutFile, 3 * chunk)).join("\n"), contains("2026.12.061"));
    final empty = File("${dir.path}/empty.txt")..writeAsStringSync("");
    expect(await scan(empty, 2 * chunk), isEmpty);

    // no header anywhere
    final none = File("${dir.path}/none.txt")..writeAsStringSync(line * 3000);
    expect(await scan(none, none.lengthSync()), isEmpty);
  });
}
