// Review round "log 18" of the trace-log work (commit 136b0f1), Dart side. Read for this
// round: the settings / connect / disconnect flows and their dlog lines (settings_screen.dart,
// connect.dart, receiver_picker.dart, app_log.dart), the app lifecycle lines, and what a
// change of the window (rotation) writes. No finding met the round's bar on the Dart side; the
// tests below PASS and record what was checked. Production code is not changed.
import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/settings_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

void main() {
  late FakePlatform fp;

  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({...expAllOn, ...prefs}); // these tests are of the experimental features themselves (WP13)
  }

  Widget inApp(Widget child) => PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: child)));

  // Checked (PASSES): the person types their caster account, password and host
  // (fresh install: no reference position yet). Each keystroke is one "setting: key = (set)"
  // line (per-keystroke lines are accepted); nothing typed reaches the trace.
  testWidgets('L18 checked: typed caster fields are saved and logged as (set) only', (tester) async {
    await start({"use_ntrip": true, "disable_ntrip": false, "ntrip_host": "igs-ip.net", "ntrip_port": "2101", "ntrip_user": "", "ntrip_pass": "", "ntrip_mountpoint": "", "ref_lat_lon": ""});
    final remove = logSettingChanges(app.prefService, app.appDefaults.keys);
    addTearDown(remove);
    tester.view.physicalSize = const Size(1000, 4000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(inApp(const SettingsScreen()));
    await tester.pump();
    final all = <String>[];
    Future<void> type(String label, String text, String key) async {
      final f = find.widgetWithText(TextFormField, label);
      expect(f, findsOneWidget, reason: label);
      final before = fp.dlogCount;
      await tester.enterText(f, text);
      await tester.pump();
      expect(app.prefService.get<String>(key), text, reason: "$key is saved");
      expect(fp.dlogCount - before, 1, reason: "one line for one change of $key: ${fp.dlogTail}");
      all.addAll(fp.dlogTail);
    }

    await type("User", "jane.roe@example.org", "ntrip_user");
    await type("Password", "hunter2-secret", "ntrip_pass");
    await type("Caster host", "rtk.roe-farm.example.org", "ntrip_host");
    final s = all.join("\n");
    for (final w in ["jane", "roe", "hunter2", "example.org"]) {
      expect(s, isNot(contains(w)), reason: w);
    }
    expect(s, contains("setting: ntrip_user = (set)"));
    expect(s, contains("setting: ntrip_pass = (set)"));
    expect(s, contains("setting: ntrip_host = (set)"));
    await tester.pumpWidget(const SizedBox());
  });

  // Checked (PASSES): Connect on a network receiver (a host on the person's own network), the
  // service answers; then Disconnect. The Dart lines say the steps and the source, never the
  // host, and the settings the picker stored are "(set)".
  testWidgets('L18 checked: connect and disconnect on a network receiver name no host', (tester) async {
    await start({"source": "tcp", "tcp_host": "", "tcp_port": "", "use_ntrip": false, "disable_ntrip": true});
    final remove = logSettingChanges(app.prefService, app.appDefaults.keys);
    addTearDown(remove);
    await app.prefService.set("tcp_host", "gps.roe-farm.lan");
    await app.prefService.set("tcp_port", "2947");
    isBtConnected.value = false;
    isBtConnThreadConnecting.value = false;
    await tester.runAsync(() async {
      await connect();
      await disconnect();
    });
    await tester.pump();
    expect(fp.connectCalls, 1);
    expect(fp.disconnectCalls, 1);
    expect(fp.lastConnectArgs?["tcp_host"], "gps.roe-farm.lan", reason: "the service gets the host");
    final s = fp.dlogTail.join("\n");
    expect(s, contains("connect: start"));
    expect(s, contains("connect: service answered connecting (source tcp)"));
    expect(s, contains("setting: tcp_host = (set)"));
    expect(s, isNot(contains("roe-farm")));
    // 7: Disconnect runs its check at once (R8-A3), so that check's once-per-change lines are here
    expect(fp.dlogCount, lessThanOrEqualTo(7), reason: s);
  });

  // Checked (PASSES): the app goes to the background and comes back 50 times (a car tablet's
  // screen going off and on, the person switching to their map app), and the window changes
  // size 50 times (rotation, split screen). One "app: <state>" line per state change (at most
  // 3 each way), nothing for a size change.
  testWidgets('L18 checked: background / foreground is one line per state, rotation writes nothing', (tester) async {
    await start();
    final lc = LifecycleLogger();
    WidgetsBinding.instance.addObserver(lc);
    addTearDown(() => WidgetsBinding.instance.removeObserver(lc));
    await tester.pumpWidget(inApp(const Text("x")));
    final before = fp.dlogCount;
    for (var i = 0; i < 50; i++) {
      for (final st in [AppLifecycleState.inactive, AppLifecycleState.hidden, AppLifecycleState.paused, AppLifecycleState.hidden, AppLifecycleState.inactive, AppLifecycleState.resumed]) {
        tester.binding.handleAppLifecycleStateChanged(st);
      }
      await tester.pump();
    }
    expect(fp.dlogCount - before, 300, reason: "six state changes per cycle: ${fp.dlogTail}");
    expect(fp.dlogTail.every((l) => RegExp(r"^app: (inactive|hidden|paused|resumed)$").hasMatch(l)), isTrue, reason: "${fp.dlogTail}");
    final mid = fp.dlogCount;
    addTearDown(tester.view.reset);
    for (var i = 0; i < 50; i++) {
      tester.view.physicalSize = i.isEven ? const Size(1280, 720) : const Size(720, 1280);
      await tester.pump();
    }
    expect(fp.dlogCount - mid, 0, reason: "a rotation is not a trace line: ${fp.dlogTail}");
    await tester.pumpWidget(const SizedBox());
  });
}
