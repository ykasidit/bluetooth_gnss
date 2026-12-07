// Review round "log 8" of the trace-log work (commit 0e92c67), Dart side: no finding.
// 0e92c67 changed no Dart code. "L8 checked" PASSES on 0e92c67 and records what the Dart
// side writes in the scenario round L7 made quiet on the Java side (a link that comes up
// and drops on every pass of the auto-reconnect loop). Production code is not changed here.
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
    tmp = Directory.systemTemp.createTempSync("review_log8");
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

  // Checked on 0e92c67 (PASSES); reported as an observation, not a finding.
  // Since round L7 the service counts a link that drops within a minute of coming up: its
  // passes write nothing on the Java side. The Dart side still writes the four changes of
  // each pass ("ui state: Connecting -> Connected", "send state: waiting -> sending",
  // "send state: sending -> waiting", "ui state: Connected -> Connecting"): by the rule as
  // written (round L4: "a change to or from waiting is always written"; the ui state is
  // logged on every change). At one pass every 15 s that is 23,040 lines a day, now the
  // whole of what such a night writes besides the watch loop's "link: ended | parser:"
  // line per link. No line per check, per fix or per try, and no position.
  testWidgets('L8 checked: a link that comes and goes still writes four Dart lines per pass, no position',
      (tester) async {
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
    expect(perPass.skip(10).every((n) => n == 4), isTrue,
        reason: "(a) four changes a pass, no more: $perPass; the last: $lastPass");
    expect(lastPass[0], "ui state: Connecting -> Connected");
    expect(lastPass[1], "send state: waiting -> sending");
    expect(lastPass.sublist(2).toSet(), {"send state: sending -> waiting", "ui state: Connected -> Connecting"});
    expect(dlogs().any((x) => x.contains("48.1") || x.contains("11.5")), isFalse, reason: "(a) no position");
  });
}
