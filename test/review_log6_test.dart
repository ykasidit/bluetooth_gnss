// Review round "log 6" of the trace-log work (commit 91b66e5), Dart side: no finding.
// "L6 checked" PASSES on 91b66e5 and records what was checked in lib/channels.dart _logSend
// after rounds L4/L5 (flap counting and the settle line). Production code is not changed
// here. Not testable without a clock seam, so only noted in the round's report: _logSend
// measures its 30 s with DateTime.now() (wall clock), the Java side with System.nanoTime().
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
    tmp = Directory.systemTemp.createTempSync("review_log6");
    addTearDown(() => tmp.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/dlog.txt")..writeAsStringSync("");
    await initPrefs(prefs);
  }

  /// Every dlog line of the test, as the fake Java side wrote it.
  List<String> dlogs() => fp.traceFile!.readAsStringSync().split("D:btgnss_ui: ").skip(1).toList();

  // a fix as the service sends it, position included (the trace must never show it)
  void fix(int i, {required bool valid, bool taken = true}) {
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.send({
      "GN_RMC_count": i + 1,
      "GN_GGA_count": i + 1,
      "lat": 48.1173012,
      "lon": 11.5166987,
      "status": valid ? "Active" : "Invalid",
      if (valid) "mock_location_set_ts": taken ? now : 0,
      if (valid) "mock_location_system_ts": taken ? now : 0,
    });
  }

  // Checked and found right on 91b66e5 (PASSES), one drive from start to link loss:
  // (a) 25 counted flips (sending / noFix every few events) write the 1st and the 10th only,
  //     and no send-state line carries the position the events held;
  // (b) the state the flapping ends in (notSent, itself a counted flip) is written exactly
  //     once after sendSteadySecs, and the seconds after it write nothing more;
  // (c) the link loss is written as itself ("notSent -> waiting"), and the mockStatusReset
  //     of every later auto-reconnect try (connect.dart:376, every 2 s check while the link
  //     is down) adds no line.
  testWidgets('L6 checked: counted flips, one settle line, quiet while the link is down', (tester) async {
    await start();
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pump();
    final before = dlogs().length;
    List<String> sendLines() =>
        dlogs().skip(before).where((x) => x.contains("send state:")).map((x) => x.trim()).toList();
    var i = 0;
    // (a) 27 states: two plain changes from "waiting", then 25 flips
    for (var n = 0; n < 27; n++) {
      for (var k = 0; k < 2; k++) {
        fix(i++, valid: n.isEven);
        await tester.pump(const Duration(milliseconds: 10));
      }
    }
    expect(sendStateNotifier.value.$1, SendState.sending, reason: "premise: the flapping ends on a sent fix");
    await tester.pump(const Duration(milliseconds: 100));
    var lines = sendLines();
    expect(lines.where((x) => x.startsWith("send state: waiting -> sending")).length, 1, reason: "$lines");
    expect(lines.where((x) => x.startsWith("send state: sending -> noFix")).length, 1, reason: "$lines");
    final counted = lines.where((x) => x.contains("comes and goes")).toList();
    expect(counted.length, 2, reason: "25 flips are the 1st and the 10th line only: $lines");
    expect(counted[1], contains("changes so far: 10"));
    expect(lines.length, 4, reason: "$lines");
    expect(lines.any((x) => x.contains("48.1") || x.contains("11.5")), isFalse, reason: "no position: $lines");

    // (b) a steady fix Android does not take, 1 Hz, with the app's 2 s clock tick
    const holdSecs = 36;
    for (var s = 0; s < holdSecs; s++) {
      fix(i++, valid: true, taken: false);
      await tester.pump(const Duration(milliseconds: 10));
      if (s.isOdd) {
        mockStatusTick(DateTime.now().millisecondsSinceEpoch);
      }
      await tester.runAsync(() => Future<void>.delayed(const Duration(seconds: 1)));
    }
    await tester.pump(const Duration(milliseconds: 100));
    lines = sendLines();
    final settled = lines.where((x) => x.startsWith("send state: notSent (steady for")).toList();
    expect(settled.length, 1, reason: "the settled state, once: $lines");
    expect(lines.length, 5, reason: "nothing else in $holdSecs steady seconds: $lines");

    // (c) the link is lost; auto-reconnect keeps trying
    mockStatusReset();
    await tester.pump(const Duration(milliseconds: 10));
    for (var n = 0; n < 5; n++) {
      mockStatusReset();
      mockStatusTick(DateTime.now().millisecondsSinceEpoch);
      await tester.pump(const Duration(milliseconds: 10));
    }
    await tester.pump(const Duration(milliseconds: 100));
    lines = sendLines();
    expect(lines.where((x) => x.startsWith("send state: notSent -> waiting")).length, 1, reason: "$lines");
    expect(lines.length, 6, reason: "the tries after the loss add nothing: $lines");
  });
}
