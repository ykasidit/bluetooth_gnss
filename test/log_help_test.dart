// Log page and Help (owner, 2026-12-08): the log file goes out whole and gzipped (.txt.gz),
// selected lines can be shared again, Help names the real screens and opens the battery page.
// UX10-3 and UX10-4 are the UX review round 10 findings, copied unchanged.
import 'dart:io';
import 'dart:math';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/help_screen.dart';
import 'package:bluetooth_gnss/log_share.dart';
import 'package:bluetooth_gnss/log_viewer.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';
import 'package:xterm/xterm.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";
const shareChannel = MethodChannel("dev.fluttercommunity.plus/share");

/// Trace-like text: varied lines, so it compresses like the real file, not like zeros.
void writeTrace(File f, int bytes) {
  final r = Random(7);
  final out = f.openSync(mode: FileMode.write);
  final sb = StringBuffer();
  var n = 0;
  while (n < bytes) {
    sb.clear();
    for (var i = 0; i < 2000; i++) {
      sb.write("12-08 10:${(i % 60).toString().padLeft(2, "0")}:${r.nextInt(60)}.${r.nextInt(1000)} D:btgnss: "
          "watch: rx ${r.nextInt(100000)} B, parser ok ${r.nextInt(9999)} gsv ${r.nextInt(400)} hb fixes sent ${r.nextInt(1 << 20)}\n");
    }
    final b = sb.toString().codeUnits;
    final take = min(b.length, bytes - n);
    out.writeFromSync(b, 0, take);
    n += take;
  }
  out.closeSync();
}

void main() {
  late FakePlatform fp;
  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    granted_perm = false;
    mockStatusReset();
    connectSelectedDevice.value = loadingSelectedDevice;
    sessionReceiverName.value = "";
    sessionSeen = false;
    selectedReceiverName.value = "";
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    fp.bdMap = {glo: "Garmin GLO 2"};
    await initPrefs(prefs);
    for (final k in const ["log_bt_rx", "use_ntrip", "disable_ntrip", "ntrip_host", "ntrip_port", "ntrip_mountpoint", "speed_unit"]) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
  }

  Widget inLook(Widget child, {bool scaffold = true}) => PrefService(
      service: app.prefService,
      child: MaterialApp(theme: themeFor("navy"), home: scaffold ? Scaffold(body: child) : child));

  void size(WidgetTester tester, double w, double h) {
    tester.view.physicalSize = Size(w, h);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  Future<void> done(WidgetTester tester) async {
    fp.btConnected = false;
    fp.connecting = false;
    isBtConnected.value = false;
    mapExternalDevPos.value = null;
    mapExternalDevPosOri.value = null;
    posBySys.value = const {};
    await tester.pumpWidget(const SizedBox());
  }

  // UX10-3 help_screen.dart:33 and :40. Help still sends the person to "the Connect tab";
  // the app has had no tabs since the instrument round (home.dart: one screen + drawer).
  testWidgets('UX10-3 Help does not point at a Connect tab that no longer exists', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 3000);
    await tester.pumpWidget(inLook(const HelpScreen(), scaffold: false));
    await tester.pump();
    final hits = find.textContaining("Connect tab").evaluate().map((e) => (e.widget as Text).data).toList();
    await done(tester);
    expect(hits, isEmpty, reason: "there is no tab named Connect");
  });

  // UX10-4 log_viewer.dart:496-530. master's log page could send the selected lines to another
  // app (origin/master log_viewer.dart:255-261, "Share selection"); now a selection can only be
  // copied, and the other route is the whole file.
  testWidgets('UX10-4 selected log lines can be shared, as on master', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 892);
    final tmp = Directory.systemTemp.createTempSync("ux10");
    addTearDown(() => tmp.deleteSync(recursive: true));
    final f = File("${tmp.path}/app_trace.txt")..writeAsStringSync("a\nb\n");
    await tester.pumpWidget(inLook(LogViewerXtermPage(filePath: f.path)));
    await settleIo(tester, 12);
    final copy = find.byTooltip("Copy selection").evaluate().length;
    final share = find.byTooltip("Share selection").evaluate().length;
    await settleIo(tester, 12); // the page's file read ends before it is disposed
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
    expect(copy, 1, reason: "premise: the log page is up");
    expect(share, 1, reason: "no Share selection button");
  });

  testWidgets('Share selection sends the selected lines as plain text', (tester) async {
    await start();
    size(tester, 412, 892);
    final tmp = Directory.systemTemp.createTempSync("share_sel");
    addTearDown(() => tmp.deleteSync(recursive: true));
    final f = File("${tmp.path}/app_trace.txt")..writeAsStringSync("first line\nsecond line\nthird line\n");
    final shared = <MethodCall>[];
    final m = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    m.setMockMethodCallHandler(shareChannel, (call) async {
      shared.add(call);
      return "dev.fluttercommunity.plus/share/success";
    });
    addTearDown(() => m.setMockMethodCallHandler(shareChannel, null));
    await tester.pumpWidget(inLook(LogViewerXtermPage(filePath: f.path)));
    await settleIo(tester, 12);
    final btn = find.byTooltip("Share selection");
    expect(tester.widget<IconButton>(find.ancestor(of: btn, matching: find.byType(IconButton))).onPressed, isNull,
        reason: "nothing selected: disabled, like Copy");
    final view = tester.widget<TerminalView>(find.byType(TerminalView));
    view.controller!.setSelection(view.terminal.buffer.createAnchor(0, 1), view.terminal.buffer.createAnchor(11, 1));
    await tester.pump();
    await tester.tap(btn);
    await tester.pump();
    await settleIo(tester, 4);
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
    expect(shared.map((c) => c.method), ["share"]);
    expect((shared.single.arguments as Map<Object?, Object?>)["text"], "second line");
  });

  testWidgets('Help: every step that needs a system page has a button, battery included', (tester) async {
    await start();
    size(tester, 412, 3000);
    await tester.pumpWidget(inLook(const HelpScreen(), scaffold: false));
    await tester.pump();
    final btn = find.widgetWithText(OutlinedButton, "Open battery optimization");
    expect(btn, findsOneWidget);
    await tester.tap(btn);
    await tester.pump();
    final text = find.byType(Text).evaluate().map((e) => (e.widget as Text).data ?? "").join("\n");
    await done(tester);
    expect(fp.opened, contains("open_battery_optimization_settings"));
    expect(text, contains("Choose receiver and connect"), reason: "the main button's own words");
    expect(text, contains("Sending location to your apps"), reason: "the status block's own words");
    expect(text, isNot(contains(RegExp(r"\btabs?\b"))), reason: "the app has no tabs");
  });

  group('gzip log file', () {
    late Directory tmp;
    setUp(() => tmp = Directory.systemTemp.createTempSync("log_gz"));
    tearDown(() => tmp.deleteSync(recursive: true));

    test('name, room check, failure text', () {
      expect(gzipLogName("2026.12.031+202612031", DateTime(2026, 12, 8, 9, 5)), "bluetooth_gnss_log_2026.12.031+202612031_20261208-0905.txt.gz");
      expect(gzipLogName("a/b c", DateTime(2026, 1, 2, 3, 4)), "bluetooth_gnss_log_a_b_c_20260102-0304.txt.gz");
      expect(gzipRoomOk(-1, 100 << 20), isTrue, reason: "unknown free space: the write reports its own failure");
      expect(gzipRoomOk(2 * gzipEstimate(100 << 20), 100 << 20), isTrue);
      expect(gzipRoomOk(2 * gzipEstimate(100 << 20) - 1, 100 << 20), isFalse);
      expect(gzipRoomOk(0, 0), isFalse, reason: "a full disk cannot take even the gzip header");
      expect(shareFailText(const FileSystemException("x", "/sdcard/secret/path", OSError("No space", 28))), "FileSystemException errno 28");
      expect(shareFailText(const FileSystemException("x", "/sdcard/secret/path")), "FileSystemException");
      expect(shareFailText(PlatformException(code: "c", message: "/data/user/0/x")), "PlatformException");
    });

    test('gunzips back to the exact bytes (empty, small, multi-chunk, a prefix)', () async {
      for (final n in [0, 1, 70000, 3 << 20]) {
        final src = File("${tmp.path}/t$n.txt");
        writeTrace(src, n);
        final dst = "${tmp.path}/t$n.txt.gz";
        final job = gzipInIsolate(src.path, dst, n);
        await job.done;
        expect(gzip.decode(File(dst).readAsBytesSync()), src.readAsBytesSync(), reason: "$n bytes");
      }
      // the file grows while it is packed: the share is the file as it was at the tap
      final src = File("${tmp.path}/grow.txt");
      writeTrace(src, 100000);
      final want = src.readAsBytesSync();
      src.writeAsStringSync("later line\n", mode: FileMode.append);
      await gzipFileTo(src.path, "${tmp.path}/grow.gz", want.length);
      expect(gzip.decode(File("${tmp.path}/grow.gz").readAsBytesSync()), want);
    });

    test('a missing or short source fails and leaves no file', () async {
      final dst = "${tmp.path}/x.gz";
      await expectLater(gzipInIsolate("${tmp.path}/none.txt", dst, 10).done, throwsA(isA<FileSystemException>()));
      expect(File(dst).existsSync(), isFalse);
      final src = File("${tmp.path}/short.txt")..writeAsStringSync("abc");
      await expectLater(gzipFileTo(src.path, dst, 10), throwsA(isA<FileSystemException>()));
      expect(File(dst).existsSync(), isFalse);
    });

    test('cancel stops the worker and deletes the partial file', () async {
      final src = File("${tmp.path}/big.txt");
      writeTrace(src, 40 << 20);
      final dst = "${tmp.path}/big.gz";
      var seen = 0;
      late void Function() cancel;
      final job = gzipInIsolate(src.path, dst, 40 << 20, onProgress: (d) {
        seen = d;
        if (d > (1 << 20)) cancel();
      });
      cancel = job.cancel;
      await expectLater(job.done, throwsA(isA<LogShareCancelled>()));
      expect(seen, lessThan(40 << 20), reason: "stopped before the end");
      expect(File(dst).existsSync(), isFalse);
    });

    test('the share folder keeps at most one file', () async {
      final old = Directory("${tmp.path}/$shareCacheDir")..createSync();
      File("${old.path}/stale1.txt.gz").writeAsStringSync("x");
      File("${old.path}/stale2.txt.gz").writeAsStringSync("x");
      final d = await freshShareDir(tmp.path);
      expect(d.listSync(), isEmpty);
      await clearShareDir(tmp.path);
      expect(d.existsSync(), isFalse);
      await clearShareDir(tmp.path); // nothing there: no throw
    });

    // The trace cap is 100 MB. Bound: 60 s here (a desktop took about 1-2 s; the bound only
    // catches a pathological slowdown such as a per-byte loop, not phone speed).
    test('100 MB trace: packed off the UI isolate within the bound, gunzips to the same bytes, about 7-15 %', () async {
      const n = 100 << 20;
      final src = File("${tmp.path}/app_trace.txt");
      writeTrace(src, n);
      final dst = "${tmp.path}/app_trace.txt.gz";
      var reports = 0;
      final sw = Stopwatch()..start();
      // the UI isolate keeps running while the worker packs: a timer here keeps firing
      var ticks = 0;
      final uiTick = Stream<void>.periodic(const Duration(milliseconds: 20)).listen((_) => ticks++);
      await gzipInIsolate(src.path, dst, n, onProgress: (_) => reports++).done;
      await uiTick.cancel();
      sw.stop();
      final gz = File(dst).lengthSync();
      // ignore: avoid_print -- the measured time goes to the test output for the report
      print("100 MB gzip: ${sw.elapsedMilliseconds} ms, ${(gz / n * 100).toStringAsFixed(1)} %, $ticks UI ticks, $reports progress reports");
      expect(sw.elapsed, lessThan(const Duration(seconds: 60)));
      expect(reports, greaterThan(10), reason: "progress reported along the way");
      expect(ticks, greaterThan(sw.elapsedMilliseconds ~/ 20 ~/ 4), reason: "the UI isolate was not blocked");
      expect(gz, lessThan(n ~/ 4));
      final back = gzip.decode(File(dst).readAsBytesSync());
      expect(back.length, n);
      expect(back, src.readAsBytesSync());
    }, timeout: const Timeout(Duration(minutes: 3)));
  });

  group('Log page: Send the log file', () {
    late Directory tmp;
    late File trace;
    final calls = <MethodCall>[];
    List<int>? sharedBytes;
    Object? shareError;

    Future<void> page(WidgetTester tester, int bytes) async {
      await start();
      size(tester, 400, 900);
      tmp = Directory.systemTemp.createTempSync("log_send");
      addTearDown(() => tmp.deleteSync(recursive: true));
      trace = File("${tmp.path}/app_trace.txt");
      writeTrace(trace, bytes);
      calls.clear();
      sharedBytes = null;
      shareError = null;
      final m = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      m.setMockMethodCallHandler(shareChannel, (call) async {
        calls.add(call);
        final args = call.arguments as Map<Object?, Object?>;
        if (call.method == "shareFiles") {
          sharedBytes = gzip.decode(File((args["paths"] as List<Object?>).single as String).readAsBytesSync());
        }
        if (shareError != null) {
          throw shareError!;
        }
        return "dev.fluttercommunity.plus/share/success";
      });
      addTearDown(() => m.setMockMethodCallHandler(shareChannel, null));
      await tester.pumpWidget(inLook(LogViewerXtermPage(filePath: trace.path)));
      await settleIo(tester, 12);
    }

    Future<void> tapSend(WidgetTester tester) async {
      await tester.tap(find.text("Report"));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 500));
      await tester.tap(find.text("Send the log file"));
      await tester.pump();
    }

    /// Pumps with real time between until [until] holds; true when the dialog was seen.
    Future<bool> run(WidgetTester tester, bool Function() until, {int rounds = 3000}) async {
      var sawDialog = false;
      for (var i = 0; i < rounds && !until(); i++) {
        await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 5)));
        await tester.pump();
        if (find.text("Preparing the log file").evaluate().isNotEmpty) {
          sawDialog = true;
        }
      }
      return sawDialog;
    }

    Future<void> close(WidgetTester tester) async {
      await settleIo(tester, 6);
      await tester.pumpWidget(const SizedBox());
      await tester.pump(const Duration(seconds: 1));
    }

    String dlogs() => fp.dlogTail.join("\n");

    testWidgets('the whole trace goes out as one .txt.gz; progress shown; the temp file removed after', (tester) async {
      await page(tester, 12 << 20);
      final want = trace.readAsBytesSync();
      final stale = Directory("${tmp.path}/$shareCacheDir")..createSync();
      File("${stale.path}/old.txt.gz").writeAsStringSync("x"); // a killed share's leftover
      await tapSend(tester);
      final saw = await run(tester, () => calls.isNotEmpty && find.text("Preparing the log file").evaluate().isEmpty);
      await settleIo(tester, 6);
      expect(saw, isTrue, reason: "the progress dialog was never shown");
      expect(find.byType(LinearProgressIndicator), findsNothing, reason: "the dialog closed");
      expect(calls.map((c) => c.method), ["shareFiles"]);
      final args = calls.single.arguments as Map<Object?, Object?>;
      final p = (args["paths"] as List<Object?>).single as String;
      expect(p, startsWith("${tmp.path}/$shareCacheDir/bluetooth_gnss_log_"));
      expect(p, endsWith(".txt.gz"));
      expect(args["mimeTypes"], ["application/gzip"]);
      expect(args["subject"], contains("gzip-compressed text"));
      expect(args["text"], contains(".txt.gz"));
      expect(sharedBytes!.length, want.length);
      expect(sharedBytes, want, reason: "gunzips to the trace as it was at the tap");
      expect(Directory("${tmp.path}/$shareCacheDir").existsSync(), isFalse, reason: "temp file and the stale one removed");
      await close(tester);
    });

    testWidgets('progress text counts up while packing', (tester) async {
      await page(tester, 40 << 20);
      await tapSend(tester);
      final texts = <String>{};
      for (var i = 0; i < 3000 && calls.isEmpty; i++) {
        await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 5)));
        await tester.pump();
        for (final e in find.textContaining("Compressing the log:").evaluate()) {
          texts.add((e.widget as Text).data!);
        }
      }
      expect(texts.length, greaterThan(1), reason: "the MB count moved: $texts");
      expect(texts.last, endsWith("of 40 MB"));
      await close(tester);
    });

    testWidgets('Cancel stops the packing: no share, no file left', (tester) async {
      await page(tester, 60 << 20);
      await tapSend(tester);
      await run(tester, () => find.text("Cancel").evaluate().isNotEmpty);
      await tester.tap(find.text("Cancel"));
      await run(tester, () => find.text("Preparing the log file").evaluate().isEmpty);
      await settleIo(tester, 6);
      expect(calls, isEmpty);
      expect(Directory("${tmp.path}/$shareCacheDir").existsSync(), isFalse);
      expect(dlogs(), contains("log: sending the log file cancelled"));
      await close(tester);
    });

    testWidgets('a share that fails is shown and logged once, without a path; the file is removed', (tester) async {
      await page(tester, 1 << 20);
      shareError = PlatformException(code: "Share failed", message: "Failed to find configured root that contains /data/x");
      for (var k = 0; k < 2; k++) {
        await tapSend(tester);
        await run(tester, () => calls.length > k && find.byType(SnackBar).evaluate().isNotEmpty);
        await settleIo(tester, 6);
        expect(find.textContaining("Could not send the log file"), findsOneWidget);
        expect(Directory("${tmp.path}/$shareCacheDir").existsSync(), isFalse);
        ScaffoldMessenger.of(tester.element(find.byType(LogViewerXtermPage))).removeCurrentSnackBar();
        await tester.pump();
      }
      final lines = fp.dlogTail.where((l) => l.contains("could not send the log file")).toList();
      expect(lines, hasLength(1), reason: "a repeat is counted, not written again: $lines");
      expect(lines.single, contains("at share: PlatformException"));
      expect(lines.single, isNot(contains("/data")));
      await close(tester);
    });

    testWidgets('not enough free space: said plainly, nothing packed or shared', (tester) async {
      await page(tester, 2 << 20);
      fp.freeBytes = 100 << 10;
      await tapSend(tester);
      await run(tester, () => find.byType(SnackBar).evaluate().isNotEmpty, rounds: 400);
      expect(find.textContaining("Not enough free space"), findsOneWidget);
      expect(calls, isEmpty);
      expect(Directory("${tmp.path}/$shareCacheDir").existsSync(), isFalse);
      expect(dlogs(), contains("log: not enough free space to pack the log"));
      await close(tester);
    });

    testWidgets('leaving the page while packing cancels and removes the file', (tester) async {
      await page(tester, 60 << 20);
      await tapSend(tester);
      await run(tester, () => find.text("Cancel").evaluate().isNotEmpty);
      await tester.pumpWidget(const SizedBox());
      for (var i = 0; i < 400 && !dlogs().contains("cancelled"); i++) {
        await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 5)));
        await tester.pump();
      }
      await settleIo(tester, 6);
      expect(calls, isEmpty);
      expect(Directory("${tmp.path}/$shareCacheDir").existsSync(), isFalse);
    });
  });
}
