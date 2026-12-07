// Review round "log 7" of the trace-log work (commit bb85557), Dart side: no finding.
// bb85557 changed no Dart code. "L7 checked" PASSES on bb85557 and records what the Dart
// side writes in the two scenarios the Java findings of this round are about
// (test_review_log7 l7_j1, l7_j2). Production code is not changed here.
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
    tmp = Directory.systemTemp.createTempSync("review_log7");
    addTearDown(() => tmp.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/dlog.txt")..writeAsStringSync("");
    await initPrefs(prefs);
  }

  List<String> dlogs() => fp.traceFile!.readAsStringSync().split("D:btgnss_ui: ").skip(1).map((x) => x.trim()).toList();

  var seq = 0;
  // a fix as the service sends it, position included (the trace must never show it)
  void fix() {
    final now = DateTime.now().millisecondsSinceEpoch;
    seq++;
    fp.send({
      "GN_RMC_count": seq,
      "GN_GGA_count": seq,
      "lat": 48.1173012,
      "lon": 11.5166987,
      "status": "Active",
      "mock_location_set_ts": now,
      "mock_location_system_ts": now,
    });
  }

  // Checked and found right on bb85557 (PASSES).
  // (a) L7-J1's scenario: with auto-reconnect on, the receiver takes the connection and
  //     drops it again on every pass of the service's loop. The app's 2 s check sees the
  //     link up, fixes arrive, the link is gone. The Dart side writes the four changes of a
  //     pass and nothing else: "ui state: Connecting -> Connected", "send state: waiting ->
  //     sending", "send state: sending -> waiting", "ui state: Connected -> Connecting".
  //     That is the rule as written (round L4: "a change to or from waiting is always
  //     written"), four short lines against the service's 28 per pass; no line per check,
  //     per fix or per try, and no position. Noted in the round's report: if the Java side
  //     starts counting such passes, these four become the larger share (23,040 a day).
  // (b) The receiver stays off afterwards: 100 more checks (200 s) write nothing.
  // (c) L7-J2's scenario: the link stays up and the fixes stop for 20 s out of every 25.
  //     The send state goes stale only after staleLogSecs (30 s) without a fix, so a 20 s
  //     hole writes nothing here: on a link with such holes the service's watch loop is the
  //     only part of the app that could say so.
  testWidgets('L7 checked: a link that comes and goes writes its four changes per pass, holes under 30 s none', (tester) async {
    await start();
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pump();

    // the session starts: connecting
    fp.connecting = true;
    await tester.runAsync(checkConnectState);
    expect(connectState.value, ConnectState.Connecting);

    const passes = 20;
    final perPass = <int>[];
    var lastPass = <String>[];
    for (var p = 0; p < passes; p++) {
      final before = dlogs().length;
      // the try connects
      fp.connecting = false;
      fp.btConnected = true;
      await tester.runAsync(checkConnectState);
      expect(connectState.value, ConnectState.Connected, reason: "premise: pass $p is up");
      for (var k = 0; k < 5; k++) {
        fix();
        await tester.pump(const Duration(milliseconds: 10));
      }
      expect(sendStateNotifier.value.$1, SendState.sending, reason: "premise: pass $p sends fixes");
      await tester.runAsync(checkConnectState); // a check while up
      // the receiver drops it; the loop waits for its next pass, then tries
      fp.btConnected = false;
      fp.autoReconnecting = true;
      for (var k = 0; k < 6; k++) {
        fp.connecting = k == 5;
        await tester.runAsync(checkConnectState);
        expect(connectState.value, ConnectState.Connecting, reason: "premise: pass $p is down, still a session");
      }
      await tester.pump(const Duration(milliseconds: 20));
      lastPass = dlogs().skip(before).toList();
      perPass.add(lastPass.length);
    }
    expect(perPass.skip(10).every((n) => n == 4), isTrue, reason: "(a) four changes a pass, no more: $perPass; the last: $lastPass");
    expect(lastPass[0], "ui state: Connecting -> Connected");
    expect(lastPass[1], "send state: waiting -> sending");
    expect(lastPass.sublist(2).toSet(), {"send state: sending -> waiting", "ui state: Connected -> Connecting"});
    expect(dlogs().any((x) => x.contains("48.1") || x.contains("11.5")), isFalse, reason: "(a) no position");

    // (b) off for good
    final off = dlogs().length;
    fp.connecting = false;
    for (var k = 0; k < 100; k++) {
      fp.connecting = k % 8 == 7; // a try every 15 s
      await tester.runAsync(checkConnectState);
    }
    expect(dlogs().skip(off).toList(), isEmpty, reason: "(b) the receiver is off: nothing per check or per try");

    // (c) the link is up for good; the fixes come with a hole
    fp.connecting = false;
    fp.btConnected = true;
    await tester.runAsync(checkConnectState);
    fix();
    await tester.pump(const Duration(milliseconds: 10));
    final up = dlogs().length;
    final t0 = DateTime.now().millisecondsSinceEpoch;
    // the 2 s clock tick through a 20 s hole (the clock is passed in: no waiting)
    for (var s = 2; s <= 20; s += 2) {
      mockStatusTick(t0 + s * 1000);
      await tester.pump(const Duration(milliseconds: 1));
    }
    expect(dlogs().skip(up).toList(), isEmpty, reason: "(c) a 20 s hole writes nothing on the Dart side");
    mockStatusTick(t0 + 40 * 1000);
    await tester.pump(const Duration(milliseconds: 10));
    expect(dlogs().skip(up).where((x) => x.startsWith("send state: sending -> stale")).length, 1,
        reason: "(c) guard: 40 s without a fix is written once: ${dlogs().skip(up).toList()}");
    mockStatusReset();
    await tester.pump(const Duration(milliseconds: 10));
  });
}
