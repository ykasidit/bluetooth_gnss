// Review round "log 13" of the trace-log work (commit 5524747), Dart side. Read for this round:
// the Log page's open / Report / share flow (log_viewer.dart), the settings page's caster list
// and Test lines (settings_screen.dart), setting-change lines (app_log.dart), the USB / network
// source lines (connect.dart, channels.dart). L13-D1 FAILS on 5524747 at its last assertion;
// the "checked" test PASSES and records what was found right. Production code is not changed.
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
    tmp = Directory.systemTemp.createTempSync("review_log13");
    addTearDown(() => tmp.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/dlog.txt")..writeAsStringSync("");
    await initPrefs(prefs);
  }

  List<String> dlogs() => fp.traceFile!.readAsStringSync().split("D:btgnss_ui: ").skip(1).toList();

  Widget inApp(Widget home) =>
      PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home, navigatorObservers: [PageLogger()]));

  Future<void> settle(WidgetTester tester, [int n = 6]) async {
    for (var i = 0; i < n; i++) {
      await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 20)));
      await tester.pump(const Duration(milliseconds: 600));
    }
  }

  // L13-D1  lib/log_viewer.dart _initFile (:192-199): when the page opens on a tail (file over
  // logTailBytes 1 MB) it reads the start header from the file's FIRST 8 KB, and _report
  // (:387) hands it to issueUrl as the fallback when the held lines have no header.
  // The file is appended to by every process (Log.initTraceFile opens it in append mode; its
  // cap is 100 MB), so its first header belongs to the OLDEST process still in the file.
  // Scenario: a tablet in use for weeks. The file starts with the first run after install
  // (an older app version; mock location app not chosen yet, notifications not allowed). The
  // app was updated and set up since; the process running now started days ago and has
  // written more than 1 MB / 10000 lines (a multi-day session). The person taps Report >
  // Open a GitHub issue: the issue's "start header" is the first run's - the old version
  // (beside "App <new version>"), "mock location app: no" - and the developer chases a setup
  // problem that was solved weeks ago. The header of the process that wrote the lines is in
  // the file, just not in its first 8 KB.
  testWidgets('L13-D1 the start header in an issue is the one of the process that wrote the log', (tester) async {
    await start();
    tester.view.physicalSize = const Size(400, 900);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final b = StringBuffer();
    // the first run after install, weeks ago
    b.writeln("2026-11-10 08:00:00.000:I:start: === com.clearevo.bluetooth_gnss 2026.11.101 (202611101) process start (app), tz Asia/Tokyo, locale ja_JP ===");
    b.writeln("2026-11-10 08:00:00.001:I:start: device: Amazon KFTRWI (Amazon), Android 9 API 28, patch 2023-05-01, ABI arm64-v8a");
    b.writeln("2026-11-10 08:00:00.002:I:start: permissions: nearby yes, location yes, notifications no");
    b.writeln("2026-11-10 08:00:00.003:I:start: mock location app is this app: no");
    for (var i = 0; i < 300; i++) {
      b.writeln("2026-11-10 08:${(i ~/ 60).toString().padLeft(2, "0")}:00.000:D:btgnss: mock: waiting for the mock location app setting (first run line $i)");
    }
    // the process running now: after the update, set up
    b.writeln("2026-12-04 07:30:00.000:I:start: === com.clearevo.bluetooth_gnss 2026.12.061 (202612061) process start (service), tz Asia/Tokyo, locale ja_JP ===");
    b.writeln("2026-12-04 07:30:00.001:I:start: device: Amazon KFTRWI (Amazon), Android 9 API 28, patch 2023-05-01, ABI arm64-v8a");
    b.writeln("2026-12-04 07:30:00.002:I:start: permissions: nearby yes, location yes, notifications yes");
    b.writeln("2026-12-04 07:30:00.003:I:start: mock location app is this app: yes");
    // three days of it: more than the page's 1 MB tail and its 10000 lines
    final pad = "x" * 60;
    for (var i = 0; i < 12000; i++) {
      b.writeln("2026-12-0${4 + i ~/ 4000} 10:00:00.000:D:btgnss: hb: service up ${i}m, link up, fixes sent ${i * 600} $pad");
    }
    fp.traceFile!.writeAsStringSync(b.toString());
    expect(fp.traceFile!.lengthSync(), greaterThan(logTailBytes + 100000), reason: "premise: the current header is before the page's tail");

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
    final block = body.split("```")[1];
    expect(block, contains("hb: service up 11999m"), reason: "premise: the tail of the running process is in the issue");
    expect(block, contains(" process start "), reason: "premise: the issue carries a start header");
    final headerLines = block.split("\n").where((l) => l.contains(":start: ")).join("\n");
    expect(headerLines, allOf(contains("2026.12.061"), contains("mock location app is this app: yes")),
        reason: "the issue's start header is not the one of the process that wrote its lines (2026.12.061, started 2026-12-04, mock app yes)"
            " but the oldest one in the file:\n$headerLines");
  });

  // Checked and found right (PASSES): the settings a USB or network source, the caster and
  // the log folder add are logged as set / empty only, whichever way they change; a failure
  // text that names a host on the person's network keeps its numbers out of the repeat key.
  test('L13 checked: source, caster and folder settings are logged without their values', () async {
    await start();
    const values = {
      "tcp_host": "rtkbase.fritz.box",
      "usb_device_name": "/dev/bus/usb/001/004",
      "ntrip_host": "caster.kasama-farm.example",
      "ntrip_mountpoint": "KASAMA_BASE",
      "ntrip_user": "tanaka.h",
      "ntrip_pass": "hunter2secret",
      "ref_lat_lon": "36.3456789,140.4567891",
      "target_bdaddr": "00:1B:C1:07:AA:01",
      "log_bt_rx_log_uri": "content://com.android.externalstorage.documents/tree/primary%3ASurveyKasama",
    };
    final lines = <String>[];
    for (final e in values.entries) {
      lines.add(settingLogText(e.key, e.value));
      lines.add(settingLogText(e.key, ""));
      lines.add(settingLogText(e.key, null));
    }
    lines.add(settingLogText("tcp_port", 5015));
    lines.add(settingLogText("usb_baud", 115200));
    lines.add(settingLogText("source", "tcp"));
    final text = lines.join("\n");
    for (final v in values.values) {
      expect(text, isNot(contains(v)), reason: "a setting line holds the value $v");
    }
    expect(text, contains("setting: tcp_host = (set)"));
    expect(text, contains("setting: tcp_host = (empty)"));
    expect(text, contains("setting: source = tcp"), reason: "what is not personal stays readable");
    expect(text, contains("setting: tcp_port = 5015"));
    expect(dlogs(), isEmpty, reason: "building the texts wrote nothing");
  });
}
