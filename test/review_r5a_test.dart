// Review round R5, reviewer A: the owner's road trip, what a person sees. The real App and
// the real Settings page over the fake Java side.
import 'package:bluetooth_gnss/alarm_logic.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/recording_logic.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

void main() {
  late FakePlatform fp;
  final js = JavaSide();
  var simT = 100.0;

  Future<void> start(WidgetTester tester, Map<String, Object> prefs, {Size size = const Size(1000, 3000)}) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    sessionReceiverName.value = "";
    sessionSeen = false;
    sessionRecording.value = RecState.off;
    granted_perm = false;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": glo, "len_unit": "metric", ...prefs});
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
    tester.view.physicalSize = size;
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

  Future<void> fixes(WidgetTester tester, int n, {Map<String, Object?> extra = const {}}) async {
    for (var i = 0; i < n; i++) {
      final now = DateTime.now().millisecondsSinceEpoch;
      fp.send({...js.event(simT, now, now), ...extra});
      simT += 0.1;
      await tester.pump(const Duration(milliseconds: 100));
    }
  }

  Future<void> end(WidgetTester tester) async {
    fp.btConnected = false;
    fp.autoReconnecting = false;
    fp.connecting = false;
    await setAppLang(langEn);
    await tester.pumpWidget(const SizedBox());
  }

  Object? Function(String) getter(Map<String, Object?> m) => (k) => m[k];

  test('R5-A4: the length unit goes to the service with the alarm settings, and is not an alarm', () {
    final m = alarmArgs(getter({...alarmDefaults, "alarm_acc_cm": 100, "len_unit": "feet"}));
    expect(m["alarm_feet"], true);
    expect(m["alarm_acc_m"], 1.0, reason: "the threshold itself stays metres");
    expect(alarmsOn(m), 1, reason: "the unit is not an alarm");
    expect(alarmArgs(getter({...alarmDefaults, "len_unit": "metric"}))["alarm_feet"], false);
    expect(alarmArgs(getter(alarmDefaults))["alarm_feet"], false);
    expect(alarmArgs(getter({...alarmDefaults, "len_unit": 7}))["alarm_feet"], false, reason: "garbage = metres");
    expect(alarmsOn(alarmArgs(getter({...alarmDefaults, "len_unit": "feet"}))), 0);
    // a preset is the same preset in feet
    for (final p in alarmPresets) {
      expect(presetMatching(getter({...alarmDefaults, ...p.values, "len_unit": "feet"})), p.id);
    }
    // the service's words in feet, in Japanese
    expect(trFromIn(langJa, "Accuracy worse than 3.3 ft"), isNot(contains("Accuracy")));
    expect(trFromIn(langJa, "Accuracy worse than 3.3 ft"), contains("3.3 ft"));
    expect(trFromIn(langEn, "Accuracy worse than 3.3 ft"), "Accuracy worse than 3.3 ft");
  });

  testWidgets('R5-A4: Settings > Look: choosing Feet tells the running service at once', (tester) async {
    await start(tester, {"alarm_acc_cm": 100, "alarm_link": true}, size: const Size(1600, 3000));
    await tester.pumpWidget(PrefService(service: app.prefService, child: const MaterialApp(home: Scaffold(body: SettingsScreen()))));
    await tester.pump();
    expect(fp.calls["set_alarms"] ?? 0, 0, reason: "premise: opening Settings sends nothing");
    final row = find.text("Heights and accuracy in");
    await tester.ensureVisible(row);
    await tester.pump();
    await tester.tap(find.text("Metres").last);
    await tester.pumpAndSettle();
    await tester.tap(find.text("Feet").last);
    await tester.pumpAndSettle();
    expect(app.prefService.get('len_unit'), "feet", reason: "premise: the unit was chosen");
    final sent = fp.lastArgs["set_alarms"];
    expect(sent, isA<Map<Object?, Object?>>(), reason: "the alarm notification would go on in metres until the next connect");
    final m = sent as Map<Object?, Object?>;
    expect(m["alarm_feet"], true);
    expect(m["alarm_acc_m"], 1.0);
    expect(m["alarm_link"], true);
    await tester.tap(find.text("Feet").last);
    await tester.pumpAndSettle();
    await tester.tap(find.text("Metres").last);
    await tester.pumpAndSettle();
    expect((fp.lastArgs["set_alarms"] as Map<Object?, Object?>)["alarm_feet"], false);
    await end(tester);
  });

  testWidgets('R5-A5: link back after a loss: the card says Recording before the first position', (tester) async {
    // The service keeps the recording open over a lost link and writes again at the first fix;
    // the card's event keys come with a position, so a receiver that is back but has no fix yet
    // (a tunnel, a GGA-only or silent receiver) showed "Not recording" and a Record button.
    await start(tester, {"autoreconnect": true, "reconnect": true, "log_bt_rx": true});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    fp.btConnected = true;
    fp.sessionInfo = {"reconnect_secs": 15, "recording": true, "rec_paused": false};
    await tick(tester);
    const rec = {"logfile_location": "t_location.csv", "logfile_location_n_bytes": 46000, "logfile_rx": "t_rx.txt", "logfile_rx_n_bytes": 123000, "logfile_paused": false};
    await fixes(tester, 5, extra: rec);
    await tick(tester);
    expect(find.text("Recording"), findsOneWidget, reason: "premise: recording on the connected screen");

    fp.btConnected = false;
    fp.autoReconnecting = true;
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting, reason: "premise: link lost, trying again");

    fp.autoReconnecting = false;
    fp.btConnected = true; // back, no position yet
    await tick(tester);
    expect(connectState.value, ConnectState.Connected);
    expect(find.text("Not recording"), findsNothing, reason: "the session's recording is open in the service");
    expect(find.text("Recording"), findsOneWidget);
    expect(find.widgetWithText(FilledButton, "Record"), findsNothing);
    expect(find.text("Stop"), findsOneWidget);
    expect(find.byKey(const ValueKey("connecting_recording")), findsNothing, reason: "the Connecting screen's line is not on this screen");

    // paused before the loss: said so
    fp.sessionInfo = {"reconnect_secs": 15, "recording": true, "rec_paused": true};
    await tick(tester);
    expect(find.text("Recording paused"), findsOneWidget);

    // Stop is believed at once, not at the next 2 s check
    fp.sessionInfo = {"reconnect_secs": 15, "recording": true, "rec_paused": false};
    await tick(tester);
    await tester.tap(find.text("Stop"));
    await tester.pump();
    await tester.pump();
    expect(fp.rxLogOn, false);
    expect(find.text("Not recording"), findsOneWidget);
    fp.sessionInfo = {"reconnect_secs": 15, "recording": false, "rec_paused": false};
    await tick(tester);
    expect(find.text("Not recording"), findsOneWidget);

    // the first position's own keys win again
    await fixes(tester, 2, extra: rec);
    expect(find.text("Recording"), findsOneWidget);
    await end(tester);
  });

  testWidgets('R5-A5: not recording, an old service or garbage: "Not recording" as before', (tester) async {
    await start(tester, {"log_bt_rx": false});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    fp.btConnected = true;
    for (final info in <Map<String, Object?>?>[
      {"reconnect_secs": 15, "recording": false, "rec_paused": false},
      null,
      {"recording": "yes"},
    ]) {
      fp.sessionInfo = info;
      await tick(tester);
      expect(find.text("Not recording"), findsOneWidget, reason: "$info");
      expect(find.widgetWithText(FilledButton, "Record"), findsOneWidget);
    }
    await end(tester);
  });
}
