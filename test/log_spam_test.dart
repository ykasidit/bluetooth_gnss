// Log-spam round L23, Dart side. Each test FAILS on 492fca6 at its last expectation.
// D1: the send state was written on both sides (Java "position: ..." and Dart "send state:
// A -> B") - Java keeps it, Dart writes only what Java cannot see (no location reached the
// screen). D4: a failure on the 2 s poll or per engine event was a full line (with its
// stack) every time.
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

void main() {
  late FakePlatform fp;
  late Directory tmp;

  Future<void> start() async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    mockStatusReset();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    tmp = Directory.systemTemp.createTempSync("log_spam");
    addTearDown(() => tmp.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/dlog.txt")..writeAsStringSync("");
    await initPrefs({});
  }

  List<String> dlogs() => fp.traceFile!.readAsStringSync().split("D:btgnss_ui: ").skip(1).map((x) => x.trim()).toList();

  void fix(bool ok) {
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.send({
      "GN_RMC_count": 1,
      "GN_GGA_count": 1,
      "status": ok ? "Active" : "Invalid",
      if (ok) "mock_location_set_ts": now,
      if (ok) "mock_location_system_ts": now,
    });
  }

  testWidgets('L23-D1 the send state Java already tells is not written again by Dart', (tester) async {
    await start();
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pump();
    final before = dlogs().length;
    final seen = <SendState>{};
    void l() => seen.add(sendStateNotifier.value.$1);
    sendStateNotifier.addListener(l);
    addTearDown(() => sendStateNotifier.removeListener(l));
    // a link comes up, the fix comes and goes every 3 s for two minutes, the link goes
    for (var i = 0; i < 120; i++) {
      fix((i ~/ 3).isEven);
      await tester.pump(const Duration(milliseconds: 10));
    }
    mockStatusReset();
    await tester.pump(const Duration(milliseconds: 10));
    expect(seen, containsAll([SendState.sending, SendState.noFix, SendState.waiting]), reason: "premise: $seen");
    final lines = dlogs().skip(before).where((x) => x.startsWith("send state:")).toList();
    expect(lines, isEmpty, reason: "Java's note_fix_state writes these changes; Dart wrote them again: $lines");
  });

  testWidgets('L23-D1b no location reaching the screen is still written, once, and its end', (tester) async {
    await start();
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pump();
    fix(true);
    await tester.pump(const Duration(milliseconds: 10));
    final up = dlogs().length;
    final t0 = DateTime.now().millisecondsSinceEpoch;
    for (var s = 2; s <= 60; s += 2) {
      mockStatusTick(t0 + s * 1000);
      await tester.pump(const Duration(milliseconds: 1));
    }
    fix(true);
    await tester.pump(const Duration(milliseconds: 10));
    final lines = dlogs().skip(up).where((x) => x.startsWith("send state:")).toList();
    expect(lines.length, 2, reason: "$lines");
    expect(lines[0], startsWith("send state: no location reached the screen for 3"));
    expect(lines[1], "send state: locations reach the screen again (sending)");
    mockStatusReset();
    await tester.pump(const Duration(milliseconds: 10));
  });

  testWidgets('L23-D4 a check that fails on every 2 s poll is written once, then counted', (tester) async {
    await start();
    fp.failing.addAll({"is_bt_connected", "is_location_enabled", "get_bd_map"});
    final before = dlogs().length;
    const polls = 50; // 100 s of the 2 s check
    for (var k = 0; k < polls; k++) {
      await tester.runAsync(checkConnectState);
    }
    final lines = dlogs().skip(before).toList();
    final bt = lines.where((x) => x.contains("is_bt_connected")).toList();
    final loc = lines.where((x) => x.contains("is_location_enabled")).toList();
    final bd = lines.where((x) => x.contains("get_bd_map")).toList();
    expect(fp.calls["is_bt_connected"] ?? 0, greaterThanOrEqualTo(polls), reason: "premise: asked per poll");
    // the full text once, then "(seen 10 times)" at most
    expect(bt.length, lessThanOrEqualTo(2), reason: "$bt");
    expect(loc.length, lessThanOrEqualTo(2), reason: "$loc");
    expect(bd.length, lessThanOrEqualTo(3), reason: "${bd.length} get_bd_map lines");
    expect(bt.length + loc.length + bd.length, greaterThan(0), reason: "the failure is still told: $lines");
  });
}
