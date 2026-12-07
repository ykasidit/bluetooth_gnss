// Review round "log 5" of the trace-log work (commit a73d317), Dart side: the send-state
// flap rule of round L4 (lib/channels.dart _logSend). L5-D1 FAILS on a73d317 at its last
// expectation; "L5 checked" passes and records what was checked. Production code is not
// changed here.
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
    tmp = Directory.systemTemp.createTempSync("review_log5");
    addTearDown(() => tmp.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/dlog.txt")..writeAsStringSync("");
    await initPrefs(prefs);
  }

  /// Every dlog line of the test, as the fake Java side wrote it.
  List<String> dlogs() => fp.traceFile!.readAsStringSync().split("D:btgnss_ui: ").skip(1).toList();

  void fix(int i, {required bool valid, bool taken = true}) {
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.send({
      "GN_RMC_count": i + 1,
      "GN_GGA_count": i + 1,
      "status": valid ? "Active" : "Invalid",
      if (valid) "mock_location_set_ts": taken ? now : 0,
      if (valid) "mock_location_system_ts": taken ? now : 0,
    });
  }

  // L5-D1  lib/channels.dart:30-53 (_logSend: a change under sendSteadySecs after the last
  // one is a "flap" and is written only as the 1st, 10th, 100th...; the state the flapping
  // ENDS in is never written: _logSend returns at once while the state stays, :31).
  // Scenario: the car tablet leaves a car park. The fix comes and goes for some seconds
  // (sending / noFix), then the receiver has a steady fix - but Android no longer takes it
  // (the mock-location app was changed in Developer options, a provider vanished): notSent,
  // for as long as the drive lasts. That change came under 30 s after the last flip, so it
  // is flap number 6: counted, not written. The screen says "NOT SENT"; the trace's last
  // word is "send state: comes and goes ..., changes so far: 1; now: send state: noFix ->
  // sending", and the report the person files says the location was being sent. The same
  // holds for any state the flapping settles in (noFix for hours after "now: ... sending").
  // The Java side has the same hole (test_review_log5 l5_j1), so neither line exists.
  testWidgets('L5-D1 the send state a flapping fix settles in reaches the trace', (tester) async {
    await start();
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pump();
    final before = dlogs().length;
    var i = 0;
    // the fix comes and goes, three events per state (as fast as the test can: all under 30 s)
    for (final valid in [true, false, true, false, true, false, true]) {
      for (var k = 0; k < 3; k++) {
        fix(i++, valid: valid);
        await tester.pump(const Duration(milliseconds: 10));
      }
    }
    expect(sendStateNotifier.value.$1, SendState.sending, reason: "premise: the flapping ends with a fix that is sent");
    // from here a steady fix that Android does not take, 1 Hz, with the app's 2 s clock tick
    const holdSecs = 33; // longer than sendSteadySecs: a state that held this long is no flap
    for (var s = 0; s < holdSecs; s++) {
      fix(i++, valid: true, taken: false);
      await tester.pump(const Duration(milliseconds: 10));
      if (s.isOdd) {
        mockStatusTick(DateTime.now().millisecondsSinceEpoch);
      }
      await tester.runAsync(() => Future<void>.delayed(const Duration(seconds: 1)));
    }
    await tester.pump(const Duration(milliseconds: 100));
    expect(sendStateNotifier.value.$1, SendState.notSent, reason: "premise: the screen shows that nothing is sent");
    final lines = dlogs().skip(before).where((x) => x.contains("send state:")).map((x) => x.trim()).toList();
    expect(lines.any((x) => x.contains("comes and goes")), isTrue, reason: "premise: the flapping was counted: $lines");
    expect(lines.any((x) => x.contains(SendState.notSent.name)), isTrue,
        reason: "$holdSecs s in 'notSent' (it goes on for the whole drive) and no trace line names it; the 'send state' lines: $lines");
  });

  // Checked and found right on a73d317 (PASSES): a link coming or going is never counted
  // away. During flapping, "waiting" (link lost, mockStatusReset) and the first state after
  // it are both written; and a state that held a long time is written when it changes.
  testWidgets('L5 checked: waiting and the state after it are written in the middle of flapping', (tester) async {
    await start();
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pump();
    final before = dlogs().length;
    var i = 0;
    for (final valid in [true, false, true, false, true, false]) {
      fix(i++, valid: valid);
      await tester.pump(const Duration(milliseconds: 10));
    }
    mockStatusReset(); // the link is lost
    await tester.pump(const Duration(milliseconds: 10));
    fix(i++, valid: false); // the next link's first verdict
    await tester.pump(const Duration(milliseconds: 10));
    fix(i++, valid: true);
    await tester.pump(const Duration(milliseconds: 100));
    final lines = dlogs().skip(before).where((x) => x.contains("send state:")).map((x) => x.trim()).toList();
    expect(lines.where((x) => x.contains("noFix -> waiting")).length, 1, reason: "$lines");
    expect(lines.where((x) => x.startsWith("send state: waiting -> noFix")).length, 1, reason: "$lines");
    expect(lines.where((x) => x.startsWith("send state: noFix -> sending")).length, 1, reason: "$lines");
  });
}
