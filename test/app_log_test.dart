// Trace log coverage on the Dart side (Dec 2026, owner: "the log must point out what went
// wrong"). Each test simulates one Dart-side failure and checks the trace (Java's Log, through
// dlog) says what happened. All failed before lib/app_log.dart.
import 'dart:async';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:flutter/foundation.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

class Boom extends StatelessWidget {
  const Boom({super.key});
  @override
  Widget build(BuildContext context) => throw StateError("satellite list index 58");
}

void main() {
  late FakePlatform fp;

  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    mockStatusReset();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs(prefs);
  }

  String logged(FakePlatform fp) => fp.dlogTail.join("\n");

  // D1: an exception in a widget's build showed the red/grey error box on the person's screen
  // and went to the debug console only: the shared trace had no line. Now it names the
  // exception, the widget being built and the first frames.
  testWidgets('D1 a build error is in the trace with the widget that failed', (tester) async {
    await start();
    final framework = FlutterError.onError;
    installErrorLogging();
    addTearDown(() => FlutterError.onError = framework);
    await tester.pumpWidget(const MaterialApp(home: Boom()));
    final e = tester.takeException(); // the framework's own report still ran
    expect(e, isA<StateError>());
    final s = logged(fp);
    expect(s, contains("FLUTTER ERROR"));
    expect(s, contains("satellite list index 58"));
    expect(s, contains("Boom"));
    expect(s, contains("app_log_test.dart"), reason: "a stack frame: $s");
  });

  // D2: an async error nobody awaited (a channel call in a Timer, a Future without catch) ended
  // in the zone's default handler: logcat only. Now the dispatcher's handler logs it with its
  // stack and reports it handled (the app keeps running).
  testWidgets('D2 an uncaught async error is in the trace', (tester) async {
    await start();
    final prev = PlatformDispatcher.instance.onError;
    installErrorLogging();
    addTearDown(() => PlatformDispatcher.instance.onError = prev);
    final handler = PlatformDispatcher.instance.onError;
    expect(handler, isNotNull);
    final handled = handler!(StateError("ntrip sourcetable row 3 has 2 fields"), StackTrace.current);
    await tester.pump();
    expect(handled, isTrue);
    final s = logged(fp);
    expect(s, contains("DART UNCAUGHT"));
    expect(s, contains("ntrip sourcetable row 3 has 2 fields"));
    expect(s, contains("app_log_test.dart"));
  });

  // D3: the screen's connection state is what the person sees; its changes were not logged, so
  // "the app said Connecting for ever" had nothing to compare with the service's lines. Now each
  // change is one line (old -> new), nothing while it stays.
  testWidgets('D3 each connection state change is one line, steady states none', (tester) async {
    await start({"target_bdaddr": "00:11:22:33:44:55"});
    fp.bdMap = {"00:11:22:33:44:55": "GLO 2"};
    Future<void> tick() async {
      await checkConnectState();
      await tester.pump(const Duration(milliseconds: 300));
    }

    await tick();
    fp.connecting = true;
    await tick();
    fp.connecting = false;
    fp.btConnected = true;
    for (var i = 0; i < 5; i++) {
      await tick();
    }
    fp.btConnected = false;
    await tick();
    await tick();
    final lines = fp.dlogTail.where((l) => l.startsWith("ui state:")).toList();
    expect(lines, [
      "ui state: Loading -> ReadyToConnect",
      "ui state: ReadyToConnect -> Connecting",
      "ui state: Connecting -> Connected",
      "ui state: Connected -> ReadyToConnect",
    ]);
  });

  // D4: a setting the person changed was not in the trace, so "it worked until I changed
  // something" could not be checked. Now each change is logged, and secrets (caster password
  // and user, a reference position, a network receiver's host) only as set or empty.
  test('D4 settings changes are logged, secrets masked', () {
    expect(settingLogText("reconnect", true), "setting: reconnect = true");
    expect(settingLogText("speed_unit", "kmh"), "setting: speed_unit = kmh");
    for (final k in ["ntrip_pass", "ntrip_user", "ref_lat_lon", "tcp_host", "target_bdaddr", "log_bt_rx_log_uri"]) {
      expect(settingLogText(k, "secret-13.7,100.5"), "setting: $k = (set)");
      expect(settingLogText(k, ""), "setting: $k = (empty)");
    }
    expect(settingLogText("mock_lat_offset_meters", "12.5"), "setting: mock_lat_offset_meters = 12.5");
  });

  // D5: dlog called invokeMethod without handling its Future: with no Java side (a test, the
  // engine detaching) the MissingPluginException became an uncaught async error - which the new
  // handler would log through dlog again. It must fail quietly.
  testWidgets('D5 dlog without a Java side throws nothing', (tester) async {
    await start();
    fp.uninstall();
    final errors = <Object>[];
    await runZonedGuarded(() async {
      dlog("no listener");
      await tester.pump();
    }, (e, s) => errors.add(e));
    expect(errors, isEmpty);
    fp.install();
  });

  // the prefs listener: one line per real change
  testWidgets('D4b the prefs listener logs a change once', (tester) async {
    await start({"reconnect": false});
    final sub = logSettingChanges(app.prefService, app.appDefaults.keys);
    addTearDown(sub);
    await app.prefService.set("reconnect", true);
    await app.prefService.set("ntrip_pass", "hunter2");
    await tester.pump();
    final s = logged(fp);
    expect(s, contains("setting: reconnect = true"));
    expect(s, contains("setting: ntrip_pass = (set)"));
    expect(s, isNot(contains("hunter2")));
  });

  test('stack lines are bounded', () {
    expect(stackLines(StackTrace.current, 2).split("\n").length, lessThanOrEqualTo(2));
    expect(stackLines(null, 8), "");
    expect(kDebugMode || !kDebugMode, isTrue);
  });
}
