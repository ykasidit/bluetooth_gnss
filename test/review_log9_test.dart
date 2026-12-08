// Review round "log 9" of the trace-log work (commit f5dbaca), Dart side: no finding.
// f5dbaca changed no Dart code. "L9 checked" PASSES on f5dbaca and records what the Dart
// side adds to the scenario of the Java finding test_review_log9 l9_j1 (a link that comes
// up after a night of quiet retries and has the fix state of last evening's short link).
// Production code is not changed here.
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
    tmp = Directory.systemTemp.createTempSync("review_log9");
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

  // Checked on f5dbaca (PASSES). While the app's screen is alive (its engine attached to
  // the service), every link that comes up writes "send state: waiting -> sending" with its
  // first fix taken by Android, however long the retries before it lasted and whatever the
  // service kept from an earlier link: the Dart side resets its send state when the link
  // leaves Connected. So l9_j1's missing "position:" line costs the trace its only word on
  // the fix when no screen is attached (a session started at boot or by another app, the
  // app's task swiped away while the service runs on) - with the screen alive this line
  // stands in for it. One line, no position.
  testWidgets('L9 checked: with the screen alive, a link that comes up after long retries writes its send state once',
      (tester) async {
    await start();
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pump();

    // last evening: connected, fixes sent, then the link dropped and the loop retries
    fp.btConnected = true;
    await tester.runAsync(checkConnectState);
    expect(connectState.value, ConnectState.Connected);
    for (var k = 0; k < 5; k++) {
      fix();
      await tester.pump(const Duration(milliseconds: 10));
    }
    expect(sendStateNotifier.value.$1, SendState.sending, reason: "premise: last evening's link sent fixes");
    fp.btConnected = false;
    fp.autoReconnecting = true;
    // the night: many checks while the loop waits and tries
    for (var k = 0; k < 40; k++) {
      fp.connecting = k % 4 == 3;
      await tester.runAsync(checkConnectState);
      expect(connectState.value, ConnectState.Connecting, reason: "premise: still a session");
    }
    await tester.pump(const Duration(milliseconds: 20));
    final before = dlogs().length;

    // the morning: the link comes up and holds
    fp.connecting = false;
    fp.btConnected = true;
    await tester.runAsync(checkConnectState);
    expect(connectState.value, ConnectState.Connected);
    for (var k = 0; k < 50; k++) {
      fix();
      await tester.pump(const Duration(milliseconds: 10));
      if (k % 10 == 9) await tester.runAsync(checkConnectState);
    }
    final morning = dlogs().skip(before).toList();
    // L23: the fix state is the service's line (it writes it again after a retry over FIX_KEEP_NS, L9)
    expect(morning, ["ui state: Connecting -> Connected"], reason: "the link's change, once: $morning");
    expect(dlogs().any((x) => x.contains("48.1") || x.contains("11.5")), isFalse, reason: "no position");
  });
}
