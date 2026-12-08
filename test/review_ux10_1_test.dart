// UX review round 10 (Dec 2026: what the app is still worse at than origin/master and than the
// other receiver-bridge apps): one failing test per checkable gap (UX10-n).
// This file keeps UX10-1 (WP1 NTRIP parity); UX10-2 is in review_ux10_test.dart.

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";
final rootKey = GlobalKey();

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

  void size(WidgetTester tester, double w, double h) {
    tester.view.physicalSize = Size(w, h);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  Future<void> tick(WidgetTester tester) async {
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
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

  /// The real app, connected and sending fixes.
  Future<void> connected(WidgetTester tester, {Map<String, Object?> extra = const {}}) async {
    fp.btConnected = true;
    await tester.pumpWidget(RepaintBoundary(key: rootKey, child: const app.App()));
    await tick(tester);
    final now = DateTime.now().millisecondsSinceEpoch;
    final ev = JavaSide().event(100, now, now);
    ev.addAll(extra);
    fp.send(ev);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    await tick(tester);
  }

  String allText(WidgetTester tester, Finder within) => find
      .descendant(of: within, matching: find.byType(Text))
      .evaluate()
      .map((e) => (e.widget as Text).data ?? (e.widget as Text).textSpan?.toPlainText() ?? "")
      .join("\n");

  // UX10-1 connect_screen_connected.dart:59-101 (SendStatusBlock) and :289-313 with
  // ui_logic.dart:234-246. An RTK user (u-blox F9P + NTRIP) who switched corrections on and
  // filled in the caster sees a green "Sending location to your apps" at the top while the
  // caster link is down: the only trace is "State: Not connected" five cards further down
  // (below Position, Signal levels, Sky view and the map), with no reason (wrong password,
  // unknown mountpoint, no internet, base offline are all "Not connected"; the reason is only
  // in the Log). master showed the same bare "NTRIP Not Connected" (connect_screen_connected
  // .dart:162-165), so this is a gap against GNSS Master ("Correction Input: Connected" on its
  // Status page) and RTK Position ("age of corrections"), not a regression.
  testWidgets('UX10-1 corrections switched on but not connected is said in the status block', (tester) async {
    await start({
      "target_bdaddr": glo,
      "use_ntrip": true,
      "disable_ntrip": false,
      "ntrip_host": "caster.example.org",
      "ntrip_port": "2101",
      "ntrip_mountpoint": "NEAR",
    });
    size(tester, 412, 892);
    fp.ntripConnected = false;
    await connected(tester);
    final status = allText(tester, find.byType(SendStatusBlock));
    await expandAll(tester);
    final corr = allText(tester, find.byType(CorrectionsSection));
    await done(tester);
    expect(corr, contains("Not connected"), reason: "premise: corrections are on, set up, and the caster link is down");
    expect(status.toLowerCase(), anyOf(contains("correction"), contains("ntrip"), contains("rtk")),
        reason: "the status block says only:\n$status");
  });
}
