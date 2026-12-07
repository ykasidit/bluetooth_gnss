// Review round "log 3" of the trace-log work (commit 4b1b5d1), Dart side: cases where a state
// that keeps changing or an error whose text keeps changing floods the trace, and where the
// Log page's Report flow fails the person. Each test FAILS on 4b1b5d1. Production code is not
// changed here.
import 'dart:io';
import 'dart:ui';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/log_viewer.dart';
import 'package:bluetooth_gnss/main.dart' as app;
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
    tmp = Directory.systemTemp.createTempSync("review_log3");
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

  /// Real file IO and channel answers of the Log page need real time between pumps.
  Future<void> settle(WidgetTester tester, [int n = 6]) async {
    for (var i = 0; i < n; i++) {
      await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 20)));
      await tester.pump(const Duration(milliseconds: 600));
    }
  }

  // L3-D1  lib/channels.dart:19-26 (_setSend: one dlog per change of the send state) with
  // lib/ui_logic.dart:132 (sending under 3 s of age, stale from 3 s) and channels.dart:88-101
  // (mockStatusTick, the 2 s clock tick, ages the state).
  // Scenario: a receiver that sends a fix every 5 s (a logger or tracker in its power-saving
  // rate, a u-blox set to a 5000 ms measurement rate to save battery, a marine instrument
  // bridge). Each fix makes the state "sending"; the tick 4 s later makes it "stale"; the
  // next fix "sending" again. L2-D2 logs every change, so this receiver - working exactly as
  // set - writes two trace lines per fix for as long as the app is open: 34560 lines a day,
  // and the Log page's 10000 lines hold less than 7 hours of nothing else. A state that
  // alternates is one line per change plus a count, like any repeating thing.
  testWidgets('L3-D1 a receiver with a 5 s fix interval does not write two "send state" lines per fix', (tester) async {
    await start();
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pump();
    final before = dlogs().length;
    final seen = <SendState>[];
    void l() => seen.add(sendStateNotifier.value.$1);
    sendStateNotifier.addListener(l);
    addTearDown(() => sendStateNotifier.removeListener(l));
    const fixes = 20; // 100 s of this receiver
    for (var i = 0; i < fixes; i++) {
      final now = DateTime.now().millisecondsSinceEpoch;
      fp.send({"GN_RMC_count": i + 1, "GN_GGA_count": i + 1, "status": "Active", "mock_location_set_ts": now, "mock_location_system_ts": now});
      await tester.pump(const Duration(milliseconds: 20));
      mockStatusTick(now + 4000); // the 2 s check, 4 s after this fix; the next fix comes at 5 s
      await tester.pump(const Duration(milliseconds: 20));
    }
    await tester.pump(const Duration(milliseconds: 100));
    expect(seen.where((s) => s == SendState.stale).length, greaterThanOrEqualTo(fixes - 1),
        reason: "premise: the screen's state goes sending -> stale -> sending with each fix: ${seen.take(6).toList()}");
    final n = dlogs().skip(before).where((x) => x.contains("send state:")).length;
    expect(n, lessThanOrEqualTo(6), reason: "$n 'send state' trace lines for $fixes fixes 5 s apart (${n * 17280 ~/ fixes} lines a day)");
  });

  // L3-D2  lib/app_log.dart:38-54 (errorLogText: the key is the error's first line, numbers
  // and all; past errorKindsMax 64 keys the whole table is cleared).
  // Scenario: an error thrown for each engine event (10 a second at 10 Hz) or each frame,
  // whose first line names the value at hand - Dart's own texts do: "RangeError (index):
  // Invalid value: Not in inclusive range 0..31: 47", "Invalid argument(s): 12.5", a State's
  // "#a3f2c" hash. L1-D1/D2 made a repeating error one line plus a count, but only when its
  // text is identical each time; when the number changes, every occurrence is a new key (and
  // each 65th new key forgets all counts), so each one is written in full with its 8 stack
  // lines - the flood L1 fixed, back. Rust got this fix in L2-R1 (digits_masked); the Dart
  // limiter did not. Through the real handler installErrorLogging() installs.
  testWidgets('L3-D2 a repeating error whose text carries a changing number is not written in full each time', (tester) async {
    await start();
    final framework = FlutterError.onError;
    final prev = PlatformDispatcher.instance.onError;
    PlatformDispatcher.instance.onError = (e, s) => true;
    installErrorLogging();
    addTearDown(() {
      FlutterError.onError = framework;
      PlatformDispatcher.instance.onError = prev;
    });
    final handler = PlatformDispatcher.instance.onError!;
    final before = dlogs().length;
    const errors = 1000; // 100 s at 10 events a second
    for (var i = 0; i < errors; i++) {
      handler(RangeError.range(32 + (i * 7) % 500, 0, 31, "index"), StackTrace.current);
    }
    await tester.pump(const Duration(milliseconds: 100));
    final lines = dlogs().skip(before).where((x) => x.contains("RangeError")).toList();
    expect(lines, isNotEmpty, reason: "premise: the error is in the trace");
    expect(lines.length, lessThanOrEqualTo(30),
        reason: "${lines.length} trace entries (each with its stack) for $errors errors that differ only in one number; the first: ${lines.first.split("\n").first}");
  });

  const header = [
    "2026-12-06 10:00:00.000:I:start: === com.clearevo.bluetooth_gnss 2026.12.061 (202612061) process start (app) ===",
    "2026-12-06 10:00:00.001:I:start: device: samsung SM-X200 (samsung), Android 14 API 34",
    "2026-12-06 10:00:00.002:I:start: permissions: nearby yes, location yes, notifications no",
  ];

  // L3-D3  lib/log_viewer.dart:313-338 (_confirmClear: _allLines.clear(); the start header the
  // page held is dropped with it) and :373 (issueUrl(version, _allLines, header: _fileHeader):
  // _fileHeader is only read at open, and only when the file is over 1 MB) - with Java
  // Log.clearTraceFile (Log.java:84-99), which empties the file and, unlike the size-cap
  // restart L1 fixed (:262-270), does not write the start header back.
  // Scenario: the natural way to make a clean report - Log page > Delete the log, reproduce
  // the problem, Mark problem, Report > Open a GitHub issue. From the delete on, for the rest
  // of the process's life (days on a car tablet), neither the file nor the page has a start
  // header: the issue arrives without the app's device, Android version and permissions -
  // the facts the header exists for ("Log: start header and last N lines").
  testWidgets('L3-D3 an issue made after "Delete the log" still carries the start header', (tester) async {
    await start();
    phone(tester, const Size(400, 900));
    fp.traceFile!.writeAsStringSync("${header.join("\n")}\n2026-12-06 10:00:01.000:D:btgnss: onStartCommand\n");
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
    await settle(tester);
    await tester.tap(find.byTooltip("Delete the log"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    await tester.tap(find.text("Delete"));
    await settle(tester);
    expect(fp.calls["clear_trace_file"], 1, reason: "premise: the log was deleted");
    await tester.tap(find.text("Mark problem"));
    await settle(tester);
    await tester.tap(find.text("Report"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    await tester.tap(find.text("Open a GitHub issue"));
    await settle(tester, 10);
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
    expect(url, isNotNull, reason: "premise: the issue link was opened");
    final body = Uri.decodeComponent(url!.split("&body=")[1]);
    expect(body, contains(markLine), reason: "premise: the lines written after the delete are in the issue");
    expect(body, isNot(contains("onStartCommand")), reason: "premise: the deleted lines are gone");
    expect(body, contains("SM-X200"),
        reason: "the issue made after Delete the log has no start header (device, Android, permissions); its log block:\n${body.split("```")[1]}");
  });

  // L3-D4  lib/log_viewer.dart:381-384 (_report: `await Share.shareXFiles(...)` with nothing
  // around it; its result is not read either).
  // Scenario: Report > "Send the log file" - the fallback the page itself names when the
  // browser cannot be opened ("Use Send the log file instead"). Android's share can fail:
  // share_plus answers with a PlatformException when the share sheet cannot be shown (its
  // FileProvider refuses the file, no app takes text/plain on a kiosk tablet, an earlier
  // share never came back: "prior share-sheet did not call back"). The exception leaves
  // _report as an unhandled async error: nothing appears on screen, the person believes the
  // log was sent or simply cannot send it, and the last way to report has failed in silence.
  testWidgets('L3-D4 a log file that could not be shared tells the person', (tester) async {
    await start();
    phone(tester, const Size(400, 900));
    fp.traceFile!.writeAsStringSync("${header.join("\n")}\n");
    final m = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    const share = MethodChannel("dev.fluttercommunity.plus/share");
    final asked = <String>[];
    m.setMockMethodCallHandler(share, (call) async {
      asked.add(call.method);
      throw PlatformException(code: "Share failed", message: "Failed to find configured root that contains the file");
    });
    addTearDown(() => m.setMockMethodCallHandler(share, null));
    await tester.pumpWidget(inApp(Scaffold(appBar: AppBar(title: const Text("Log")), body: LogViewerXtermPage(filePath: fp.traceFile!.path))));
    await settle(tester);
    await tester.tap(find.text("Report"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    await tester.tap(find.text("Send the log file"));
    await settle(tester, 10);
    final uncaught = tester.takeException(); // what the app's error handler would get instead of the person
    final told = find.byType(SnackBar).evaluate().isNotEmpty ||
        find.textContaining(RegExp("could not|Could not|failed|Failed")).evaluate().isNotEmpty ||
        fp.toasts.any((t) => t.toLowerCase().contains("could not") || t.toLowerCase().contains("fail"));
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
    tester.takeException();
    expect(asked, isNotEmpty, reason: "premise: the share was asked of Android");
    expect(told, isTrue, reason: "the share failed (${asked.join(",")}) and nothing told the person; the error went unhandled: $uncaught");
  });
}
