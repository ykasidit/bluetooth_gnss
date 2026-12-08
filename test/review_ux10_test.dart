// UX review round 10 (Dec 2026: what the app is still worse at than origin/master and than the
// other receiver-bridge apps): one failing test per checkable gap (UX10-n). This file holds UX10-2.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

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
    await tester.pumpWidget(const app.App());
    await tick(tester);
    final now = DateTime.now().millisecondsSinceEpoch;
    final ev = JavaSide().event(100, now, now);
    ev.addAll(extra);
    fp.send(ev);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    await tick(tester);
  }

  // UX10-2 connect_screen_connected.dart:334-344 and :470-476. master listed the log files and
  // their sizes in the always-open "Live status" card of the Connect tab (origin/master
  // connect_screen_connected.dart:323-330 via getStatRows, :150): a person who switched on
  // "location CSV and received payload logging" saw at a glance that the file grows. Now the
  // rows are inside the folded "Sent to Android (advanced)" card and nothing else on the main
  // screen says that a recording is running. Drogger GPS shows "logging status" in its header.
  testWidgets('UX10-2 with logging on, the connected screen shows that a log is being written', (tester) async {
    await start({"target_bdaddr": glo, "log_bt_rx": true});
    size(tester, 412, 6000); // tall: every card of the main screen is built
    await connected(tester, extra: {
      "logfile_folder": "/storage/emulated/0/Android/data/x/files",
      "logfile_rx": "2026-12-08_00-52-05_rx_log.txt",
      "logfile_rx_n_bytes": 123456,
      "logfile_location": "2026-12-08_00-52-05_location.csv",
      "logfile_location_n_bytes": 45678,
    });
    final seen = find.byType(Text).evaluate().map((e) => (e.widget as Text).data ?? "").join("\n");
    await done(tester);
    expect(seen, anyOf(contains("123456"), contains("rx_log"), contains("Rx log"), contains("Recording"), contains("Logging")),
        reason: "nothing on the unfolded main screen says a log is being written");
  });
}
