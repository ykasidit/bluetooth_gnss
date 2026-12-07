// Review round "log 4" of the trace-log work (commit ed3e356), Dart side. Each test FAILS on
// ed3e356 at its last expectation. Production code is not changed here.
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
import 'package:flutter_test/flutter_test.dart';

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
    tmp = Directory.systemTemp.createTempSync("review_log4");
    addTearDown(() => tmp.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/dlog.txt")..writeAsStringSync("");
    await initPrefs(prefs);
  }

  /// Every dlog line of the test, as the fake Java side wrote it.
  List<String> dlogs() => fp.traceFile!.readAsStringSync().split("D:btgnss_ui: ").skip(1).toList();

  // L4-D1  lib/channels.dart:23-30 (_logSend: only "stale" under staleLogSecs is held back;
  // every other change of the send state is one dlog line) with ui_logic.dart:119-120 (a void
  // RMC is noFix) and channels.dart:190-198 (the engine-event handler, per RMC).
  // Scenario: a receiver at the edge of a fix - the car tablet parked in a garage or under a
  // roof, a receiver on a window sill: RMC status goes A, V, A, V for as long as it stays
  // there (hours, for the parked car). L3-D1 stopped the sending / stale pair of a slow
  // receiver; this pair is the same flood through the same function: "send state: sending ->
  // noFix" and "send state: noFix -> sending" on every flip, up to one line a second at 1 Hz
  // (the Java side writes its own "position:" pair for each flip too, test_review_log4 J5).
  // A state that alternates is one line per change plus a count, like any repeating thing.
  testWidgets('L4-D1 a fix that comes and goes does not write a "send state" line per flip', (tester) async {
    await start();
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pump();
    final before = dlogs().length;
    final seen = <SendState>[];
    void l() => seen.add(sendStateNotifier.value.$1);
    sendStateNotifier.addListener(l);
    addTearDown(() => sendStateNotifier.removeListener(l));
    const secs = 120; // two minutes at 1 Hz, the status flipping every 3 s
    for (var i = 0; i < secs; i++) {
      final now = DateTime.now().millisecondsSinceEpoch;
      final ok = (i ~/ 3).isEven;
      fp.send({
        "GN_RMC_count": i + 1,
        "GN_GGA_count": i + 1,
        "status": ok ? "Active" : "Invalid",
        if (ok) "mock_location_set_ts": now,
        if (ok) "mock_location_system_ts": now,
      });
      await tester.pump(const Duration(milliseconds: 10));
    }
    await tester.pump(const Duration(milliseconds: 100));
    expect(seen.where((s) => s == SendState.noFix).length, greaterThanOrEqualTo(secs ~/ 6 - 1),
        reason: "premise: the screen's state goes sending -> noFix -> sending with the receiver: ${seen.take(6).toList()}");
    final n = dlogs().skip(before).where((x) => x.contains("send state:")).length;
    expect(n, lessThanOrEqualTo(8),
        reason: "$n 'send state' trace lines in $secs s of a fix that comes and goes every 3 s (${n * 86400 ~/ secs} lines a day)");
  });
}
