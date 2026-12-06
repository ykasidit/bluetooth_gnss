// Review round "log 1" of the trace-log work (commit d0c5d61), Dart side: failure cases where
// the trace says too much, nothing or points at nothing, where personal information still
// reaches it, and where the new Log page / Report fails the person. Each test FAILS on d0c5d61.
// Production code is not changed here.
import 'dart:io';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/home.dart';
import 'package:bluetooth_gnss/log_viewer.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/settings_screen.dart';
import 'package:flutter/foundation.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

/// The app's real fonts (as test/screens/screens_test.dart): the test font makes every glyph a
/// square, which would overstate how much room text needs.
Future<void> loadFonts(WidgetTester tester) async {
  final root = Platform.environment['FLUTTER_ROOT'] ?? "/opt/sdk/flutter";
  for (final (family, file) in [
    ("Roboto", "$root/bin/cache/artifacts/material_fonts/Roboto-Regular.ttf"),
    ("Roboto", "$root/bin/cache/artifacts/material_fonts/Roboto-Medium.ttf"),
    ("MaterialIcons", "$root/bin/cache/artifacts/material_fonts/MaterialIcons-Regular.otf"),
    ("B612", "assets/fonts/B612-Regular.ttf"),
    ("B612", "assets/fonts/B612-Bold.ttf"),
  ]) {
    final fl = FontLoader(family)..addFont(Future.value(ByteData.sublistView(File(file).readAsBytesSync())));
    await tester.runAsync(fl.load);
  }
}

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
    tmp = Directory.systemTemp.createTempSync("review_log1");
    addTearDown(() => tmp.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/dlog.txt")..writeAsStringSync("");
    await initPrefs(prefs);
  }

  /// Every dlog line of the test, as the fake Java side wrote it.
  List<String> dlogs() => fp.traceFile!.readAsStringSync().split("D:btgnss_ui: ").skip(1).toList();

  Widget inApp(Widget home) =>
      PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home, navigatorObservers: [PageLogger()]));

  void phone(WidgetTester tester, Size size, {double textScale = 1.0, double keyboard = 0}) {
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1;
    tester.platformDispatcher.textScaleFactorTestValue = textScale;
    if (keyboard > 0) {
      tester.view.viewInsets = FakeViewPadding(bottom: keyboard);
    }
    addTearDown(tester.view.reset);
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  }

  // L1-D1  lib/app_log.dart:36-40 (installErrorLogging: FlutterError.onError -> dlog, every time).
  // Scenario: a layout that overflows or a build that throws on a screen that rebuilds with the
  // receiver's data (10 Hz) - the framework reports the same error on every frame. Each report
  // is a dlog of up to 9 lines: 200 frames (20 s) = 200 entries, a day = millions of lines; the
  // 100 MB trace restarts, the start header and the first (useful) occurrence are gone, and the
  // Log page's 10000 lines hold nothing else. House rule: a repeating failure is one line per
  // change plus a count.
  testWidgets('L1-D1 a framework error that repeats every frame is not logged every frame', (tester) async {
    await start();
    final framework = FlutterError.onError;
    final dispatcher = PlatformDispatcher.instance.onError;
    final d = FlutterErrorDetails(
        exception: FlutterError("A RenderFlex overflowed by 12 pixels on the right."),
        library: "rendering library",
        context: ErrorDescription("during layout"),
        stack: StackTrace.current);
    // the framework's own report: this test's error is expected, anything else goes on
    FlutterError.onError = (x) {
      if (!identical(x.exception, d.exception)) {
        framework?.call(x);
      }
    };
    installErrorLogging();
    for (var i = 0; i < 200; i++) {
      FlutterError.onError!(d);
    }
    FlutterError.onError = framework;
    PlatformDispatcher.instance.onError = dispatcher;
    await tester.pump();
    final n = dlogs().where((l) => l.startsWith("FLUTTER ERROR")).length;
    expect(n, greaterThan(0), reason: "premise: the error is logged");
    expect(n, lessThanOrEqualTo(5), reason: "the same framework error 200 times wrote $n trace entries");
  });

  // L1-D2  lib/app_log.dart:42-46 (PlatformDispatcher.onError -> dlog, every time).
  // Scenario: the engine-event handler (or a 2 s check) throws on every event after some state
  // went wrong: an uncaught async error per event, 10 a second, each logged with 8 stack lines.
  // Same flood as L1-D1, from the other handler.
  testWidgets('L1-D2 an uncaught error that repeats per event is not logged per event', (tester) async {
    await start();
    final prev = PlatformDispatcher.instance.onError;
    PlatformDispatcher.instance.onError = (e, s) => true;
    installErrorLogging();
    addTearDown(() => PlatformDispatcher.instance.onError = prev);
    final st = StackTrace.current;
    for (var i = 0; i < 200; i++) {
      PlatformDispatcher.instance.onError!(StateError("type 'Null' is not a subtype of type 'double'"), st);
    }
    await tester.pump();
    final n = dlogs().where((l) => l.startsWith("DART UNCAUGHT")).length;
    expect(n, greaterThan(0), reason: "premise: the error is logged");
    expect(n, lessThanOrEqualTo(5), reason: "the same uncaught error 200 times wrote $n trace entries");
  });

  // L1-D3  lib/home.dart:89 (_push names the route page.runtimeType) with :108-113 (Log and
  // Settings are both pushed wrapped in a Scaffold) and lib/app_log.dart:93-99 (PageLogger).
  // Scenario: the owner reads a shared log to see what the person did before the problem. The
  // two pages people open most are both logged as "page: open Scaffold": the trace cannot tell
  // "opened Settings and changed something" from "opened the Log".
  testWidgets('L1-D3 the trace names the page that was opened', (tester) async {
    await start();
    app.log_dir = tmp.path;
    phone(tester, const Size(400, 900));
    await tester.pumpWidget(inApp(const HomeScreen()));
    await tester.pump(const Duration(milliseconds: 300));
    await openMenuItem(tester, "Settings");
    await openMenuItem(tester, "Log");
    final pages = dlogs().where((l) => l.startsWith("page: open")).map((l) => l.trim()).where((l) => l != "page: open /").toList();
    expect(pages.length, 2, reason: "premise: two pages opened: ${dlogs()}");
    expect(pages[0], isNot(pages[1]), reason: "Settings and Log are the same line in the trace: $pages");
    expect(pages[0].toLowerCase(), contains("settings"), reason: "$pages");
    expect(pages[1].toLowerCase(), contains("log"), reason: "$pages");
    await tester.pumpWidget(const SizedBox());
  });

  // L1-D4  lib/app_log.dart:50-52 (secretSettings has tcp_host but not ntrip_host /
  // ntrip_mountpoint) with lib/main.dart:35 (ntrip_host is in appDefaults, so its changes are
  // logged in full by logSettingChanges).
  // Scenario: a person with their own base station types its address (a box on their network,
  // or their home dyndns name) and their own mountpoint name: both go to the trace as typed.
  // The network receiver's host is masked for exactly this reason; the caster's is not. (A
  // public caster's name is useful in a report - the owner may prefer a rule that masks private
  // addresses only; as written "no host on the person's network" does not hold.)
  test('L1-D4 a caster on the person\'s own network is not named in the trace', () {
    expect(settingLogText("tcp_host", "192.168.1.50"), isNot(contains("192.168")), reason: "premise");
    expect(settingLogText("ntrip_host", "192.168.1.20"), isNot(contains("192.168.1.20")));
    expect(settingLogText("ntrip_host", "somchai-base.dyndns.example"), isNot(contains("somchai")));
    expect(settingLogText("ntrip_mountpoint", "SOMCHAI_FARM_F9P"), isNot(contains("SOMCHAI")));
  });

  // L1-D5  lib/log_viewer.dart:59-66 (issueUrl: the tail loop stops at the first line that does
  // not fit) with lib/settings_screen.dart:62 and :104 (the whole caster stream list in ONE
  // dlog line, twice; MainActivity.java:148 a third time).
  // Scenario: "Test" of the caster or choosing a stream, something looks wrong, the person taps
  // Report > GitHub issue. The stream list lines are far longer than the 6000-character budget:
  // the loop meets one, cannot fit it, and stops - the issue carries only the lines AFTER the
  // dump (here 2), although 5900 characters of room are left for the lines before it, which
  // hold what happened.
  test('L1-D5 one oversized log line does not empty the issue', () {
    final lines = [
      "2026-12-06 10:00:00.000:I:start: === com.clearevo.bluetooth_gnss 2026.12.061 (202612061) process start (app) ===",
      "2026-12-06 10:00:00.001:I:start: device: Google Pixel 8 (google), Android 16 API 36",
      for (var i = 0; i < 40; i++) "2026-12-06 10:00:0${i % 10}.000:D:btgnss: step $i",
      "2026-12-06 10:01:00.000:D:btgnss_ui: ui state: Connecting -> Connected",
      "2026-12-06 10:01:01.000:D:btgnss: link: no data from the receiver for 5 s (link still up)",
      "2026-12-06 10:01:02.000:D:btgnss_ui: mount_point_str_list: [${List.generate(900, (i) => "MOUNT$i;City $i;RTCM 3.2;1004(1),1005(5);2;GPS+GLO;SNIP;THA;13.00;100.00;1;0;sNTRIP;none;B;N;0;").join(", ")}]",
      "2026-12-06 10:01:03.000:D:btgnss_ui: toast: OK, the caster lists 900 streams",
      "2026-12-06 10:01:09.000:D:btgnss_ui: $markLine",
    ];
    final url = issueUrl("2026.12.061+202612061", lines);
    final body = Uri.decodeComponent(url.split("&body=")[1]);
    expect(url.length, lessThan(issueBodyMax + 300));
    expect(body, contains(markLine), reason: "premise: the end of the log is there");
    expect(body, contains("no data from the receiver"), reason: "the line before the oversized one - what went wrong - is not in the issue (${body.length} chars used of $issueBodyMax)");
  });

  // L1-D6  lib/log_viewer.dart:49-55 (issueUrl takes the start header from the lines the page
  // holds) with :21-22 (the page reads the file's last 1 MB) and :99-112 (keeps 10000 lines).
  // Scenario: the app's main use - a tablet in a car, a session of days. The process start
  // header (app version line, device, Android, permissions, mock location app) is more than
  // 10000 lines / 1 MB back, or gone after the trace file restarted at its cap. The GitHub
  // issue then has no device and no Android version: the first thing the owner has to ask for.
  test('L1-D6 an issue from a long session still says which device and Android', () {
    final file = [
      "2026-12-01 08:00:00.000:I:start: === com.clearevo.bluetooth_gnss 2026.12.061 (202612061) process start (service), tz Asia/Tokyo, locale ja_JP ===",
      "2026-12-01 08:00:00.001:I:start: device: Amazon KFTRWI (Amazon), Android 9 API 28, patch 2023-05-01, ABI arm64-v8a",
      "2026-12-01 08:00:00.002:I:start: permissions: fine yes coarse yes",
      for (var i = 0; i < 12000; i++) "2026-12-0${1 + i ~/ 2500} 10:00:00.000:D:btgnss: hb: service up ${i}m, link up",
    ];
    // what the Log page holds of it: its last 10000 lines (_allLines cap), and the start header
    // it read from the head of the file at open (fix: the page keeps it apart)
    final held = file.sublist(file.length - 10000);
    final body = Uri.decodeComponent(issueUrl("2026.12.061+202612061", held, header: startHeader(file.take(40).toList())).split("&body=")[1]);
    expect(body, contains("hb: service up 11999m"), reason: "premise: the tail is there");
    expect(body, anyOf(contains("KFTRWI"), contains("Android 9")), reason: "no device / Android line in the issue: $body");
  });

  // L1-D7  lib/log_viewer.dart:327-352 (build: purpose text + action Wrap + search row are
  // fixed-height children of a Column above the Expanded terminal; nothing scrolls).
  // Scenario: the phone on its side (640x360, a car mount) with the keyboard open to type in
  // Search: the three fixed blocks need 50 px more than is left and the Column overflows
  // (yellow/black stripes over the page that is meant for reporting problems). Upright at
  // 360x640 it fits at text size 1.0 and overflows (by 3 px) from text size 1.3. By L1-D1 each
  // such layout also writes a FLUTTER ERROR entry into the very log being shown. Measured with
  // the app's real fonts (B612), not the test font.
  for (final c in [
    ("640x360 (on its side) with the keyboard open", const Size(640, 360), 1.0, 200.0),
    ("360x640, text size 1.3, keyboard open", const Size(360, 640), 1.3, 280.0),
  ]) {
    testWidgets('L1-D7 the Log page fits ${c.$1}', (tester) async {
      await start();
      await loadFonts(tester);
      phone(tester, c.$2, textScale: c.$3, keyboard: c.$4);
      await tester.pumpWidget(inApp(Scaffold(appBar: AppBar(title: const Text("Log")), body: LogViewerXtermPage(filePath: "${tmp.path}/app_trace.txt"))));
      await tester.pump(const Duration(milliseconds: 300));
      final e = tester.takeException();
      await tester.pumpWidget(const SizedBox());
      expect(e, isNull, reason: "the Log page does not fit ${c.$1}");
    });
  }

  // L1-D8  lib/log_viewer.dart:288-313 (_report: showModalBottomSheet without
  // isScrollControlled, a Column that cannot scroll).
  // Scenario: the phone on its side (car mount, 640x360) or large text: a modal sheet may use
  // 9/16 of the screen height; the title, the privacy note and the two choices with their
  // subtitles need more. The sheet overflows and "Send the log file" - the choice that needs
  // no GitHub account - is cut off or off screen.
  for (final c in [
    ("640x360 (on its side)", const Size(640, 360), 1.0),
    ("360x640 with text size 1.3", const Size(360, 640), 1.3),
  ]) {
    testWidgets('L1-D8 the Report sheet fits ${c.$1}', (tester) async {
      await start();
      await loadFonts(tester);
      phone(tester, c.$2, textScale: c.$3);
      await tester.pumpWidget(inApp(Scaffold(appBar: AppBar(title: const Text("Log")), body: LogViewerXtermPage(filePath: "${tmp.path}/app_trace.txt"))));
      await tester.pump(const Duration(milliseconds: 300));
      expect(tester.takeException(), isNull, reason: "premise: the page itself fits ${c.$1}");
      await tester.tap(find.text("Report"));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 500));
      final e = tester.takeException();
      final file = find.text("Send the log file");
      final shown = file.evaluate().isNotEmpty && tester.getRect(file).bottom <= c.$2.height;
      await tester.pumpWidget(const SizedBox());
      expect(e, isNull, reason: "the Report sheet overflows at ${c.$1}");
      expect(shown, isTrue, reason: "'Send the log file' is not on screen at ${c.$1}");
    });
  }

  // L1-D9  lib/settings_screen.dart:62 ("settings got callback event: $eventMap"), :104
  // ("mount_point_str_list: $mountPointStrList") and :196 (a dlog inside the stream dialog's
  // builder, once per stream).
  // Scenario: one tap on the stream list of a public caster with ~900 streams writes the whole
  // sourcetable into the always-on trace twice in single lines of ~100 KB, plus one line per
  // stream from the dialog's builder: ~900 lines and ~200 KB per tap. It buries the session's
  // lines in the Log page, breaks the issue link (L1-D5), and a private caster's own stream
  // names and base positions go with it.
  testWidgets('L1-D9 choosing a caster stream does not dump the stream list into the trace', (tester) async {
    await start({"ntrip_host": "caster.example", "ntrip_port": "2101", "use_ntrip": true});
    phone(tester, const Size(400, 900));
    await tester.pumpWidget(inApp(const Scaffold(body: SettingsScreen())));
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.settingsSink, isNotNull, reason: "premise: the settings screen listens");
    final before = dlogs().length;
    fp.settingsSink!.success(<String, Object?>{
      "callback_src": "get_mountpoint_list",
      "callback_payload": [for (var i = 0; i < 900; i++) "STR;MOUNT$i;City $i;RTCM 3.2;1004(1),1005(5);2;GPS+GLO;SNIP;THA;13.00;100.00;1;0;sNTRIP;none;B;N;0;"],
      "callback_error": "",
    });
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    final lines = dlogs().skip(before).toList();
    final longest = lines.fold<int>(0, (a, l) => l.length > a ? l.length : a);
    await tester.pumpWidget(const SizedBox());
    expect(lines, isNotEmpty, reason: "premise: the callback is logged");
    expect(longest, lessThan(2000), reason: "one trace line of $longest characters");
    expect(lines.length, lessThan(30), reason: "${lines.length} trace lines for one stream list");
  });
}
