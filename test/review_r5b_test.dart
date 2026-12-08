// Review round R5, reviewer B: Dart correctness and privacy of what round R4 added.
// The real App over the fake Java side.
import 'dart:async';
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart';
import 'package:bluetooth_gnss/recording_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

List<String> shownTexts(WidgetTester tester) =>
    {for (final e in find.byType(RichText, skipOffstage: false).evaluate()) (e.widget as RichText).text.toPlainText()}.toList();

void main() {
  late FakePlatform fp;
  final js = JavaSide();
  var simT = 100.0;

  Future<void> start(WidgetTester tester, Map<String, Object> prefs) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    sessionReceiverName.value = "";
    sessionSeen = false;
    sessionRecording.value = RecState.off;
    ntripStatus.value = const {};
    granted_perm = false;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": glo, ...prefs});
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
    tester.view.physicalSize = const Size(1000, 3000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    js.reset();
    js.sendSats = true;
  }

  Future<void> tick(WidgetTester tester) async {
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> fixes(WidgetTester tester, int n) async {
    for (var i = 0; i < n; i++) {
      final now = DateTime.now().millisecondsSinceEpoch;
      fp.send(js.event(simT, now, now));
      simT += 0.1;
      await tester.pump(const Duration(milliseconds: 100));
    }
  }

  Future<void> end(WidgetTester tester) async {
    fp.hold = null;
    fp.btConnected = false;
    fp.connecting = false;
    fp.autoReconnecting = false;
    await setAppLang(langEn);
    await tester.pumpWidget(const SizedBox());
  }

  testWidgets('R5-B1: a 2 s check in flight at the Connect tap does not take the session\'s receiver name away', (tester) async {
    // The check asked Java before the tap (it read "not connecting") and gets its last answer
    // after connect() named the session: it then cleared the name and sessionSeen, and the
    // Connecting screen said "your receiver" for the whole try (15 s for Bluetooth LE).
    await start(tester, {});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise");

    final late = Completer<void>();
    var held = 0;
    fp.hold = (m) => m == "battery_optimization_ignored" && held++ == 0 ? late.future : null;
    final check = checkConnectState(); // the timer's check, stuck on its last question
    await tester.pump();
    expect(held, 1, reason: "premise: the check is waiting on Java");
    await connect(); // the person's tap
    expect(sessionReceiverName.value, "Garmin GLO 2", reason: "premise: connect() names the session");
    expect(fp.connecting, isTrue);
    late.complete();
    await check;
    await tester.pump();
    expect(sessionSeen, isTrue, reason: "the check that started before the tap is about the time before the session");
    expect(sessionReceiverName.value, "Garmin GLO 2");

    await tick(tester);
    expect(connectState.value, ConnectState.Connecting);
    expect(find.text("Connecting to Garmin GLO 2..."), findsOneWidget, reason: "shown: ${shownTexts(tester).where((t) => t.contains("Connecting")).toList()}");
    await end(tester);
  });

  testWidgets('R5-B1: a check that starts after the session ended still clears it', (tester) async {
    await start(tester, {});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await connect();
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting);
    expect(sessionSeen, isTrue);
    fp.connecting = false; // the try failed, no auto-reconnect
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    expect(sessionSeen, isFalse);
    expect(sessionReceiverName.value, "");
    await end(tester);
  });

  testWidgets('R5-B2: corrections on but not set up: the status block still says so while connected', (tester) async {
    // The person switched corrections on and typed a caster, but chose no stream. The session
    // runs without corrections (the service: session_on false, as for "switched off"), and
    // since R4 the status block took that as "off" and said nothing.
    await start(tester, {"use_ntrip": true, "disable_ntrip": false, "ntrip_host": "caster.example.org", "ntrip_port": "2101", "ntrip_mountpoint": ""});
    for (final k in [profilesKey, activeKey]) {
      await app.prefService.remove(k);
    }
    await ensureProfiles(app.prefService);
    await tester.pumpWidget(const app.App());
    await tick(tester);
    fp.btConnected = true;
    fp.ntripStatusExtra = {"type": "ntrip", "session_on": false};
    await tick(tester);
    await fixes(tester, 5);
    await tick(tester);
    expect(find.textContaining("Corrections: not set up - choose a caster and stream in Settings"), findsOneWidget,
        reason: "shown: ${shownTexts(tester).where((t) => t.contains("Corrections")).toList()}");

    // switched off in Settings: nothing to say (R4-A5 keeps its meaning)
    await app.prefService.set("use_ntrip", false);
    await app.prefService.set("disable_ntrip", true);
    await tester.pumpWidget(const SizedBox());
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await fixes(tester, 2);
    expect(shownTexts(tester).where((t) => t.startsWith("Corrections: not")), isEmpty);
    await end(tester);
  });

  testWidgets('R5-B checked: the session\'s caster, port and stream (ntrip_status) never reach the trace', (tester) async {
    // Screen only: shown in the Corrections section, with the settings changed while connected,
    // with Java failing the poll, in Japanese, over a lost link and a disconnect.
    await start(tester, {"use_ntrip": true, "disable_ntrip": false, "ntrip_host": "rtk.myfarm.example", "ntrip_port": "21017", "ntrip_mountpoint": "BARN7X"});
    for (final k in [profilesKey, activeKey]) {
      await app.prefService.remove(k);
    }
    await ensureProfiles(app.prefService);
    final tmp = Directory.systemTemp.createTempSync("r5b");
    addTearDown(() => tmp.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/app_trace.txt")..writeAsStringSync("");
    await tester.pumpWidget(const app.App());
    await tick(tester);
    fp.btConnected = true;
    fp.ntripConnected = true;
    fp.ntripStatusExtra = {"type": "ntrip", "session_on": true, "host": "rtk.myfarm.example", "port": 21017, "mount": "BARN7X", "tls": false, "last_data_s": 1};
    await tick(tester);
    await fixes(tester, 3);
    await expandAll(tester);
    await fixes(tester, 1);
    expect(rowValue(tester, "Caster"), "rtk.myfarm.example:21017", reason: "premise: on screen");
    await app.prefService.set("ntrip_mountpoint", "OTHER9Q");
    await app.prefService.set("ntrip_host", "next.myfarm.example");
    await tick(tester);
    await fixes(tester, 1);
    expect(find.byKey(const ValueKey("corrections_settings_differ")), findsOneWidget, reason: "premise");
    await setAppLang(langJa);
    await tick(tester);
    await setAppLang(langEn);
    fp.ntripConnected = false;
    fp.ntripReason = "The caster closed the stream";
    await tick(tester);
    fp.failing.addAll(["ntrip_status", "session_info"]);
    await tick(tester);
    fp.btConnected = false;
    fp.autoReconnecting = true;
    await tick(tester);
    fp.failing.clear();
    await tick(tester);
    await disconnect();
    await tick(tester);
    await tester.pump(const Duration(milliseconds: 100));
    final trace = fp.traceFile!.readAsStringSync();
    expect(trace, contains("ui state:"), reason: "premise: the trace was written");
    expect(trace, contains("ntrip_status failed"), reason: "premise: the failing poll is in it");
    for (final secret in ["myfarm", "21017", "BARN7X", "OTHER9Q"]) {
      expect(trace, isNot(contains(secret)), reason: secret);
    }
    await end(tester);
  });
}
