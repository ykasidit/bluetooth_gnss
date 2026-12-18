// Review round R39 (second phone trace): while a Bluetooth Classic connect tries longer because
// Bluetooth audio is connected (the service's session_info "bt_audio_retry"), the Connecting
// screen says so; never otherwise. The end reason's audio note has its Japanese.
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/recording_logic.dart';
import 'package:bluetooth_gnss/ui_logic.dart' show SendState;
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";
const warnKey = ValueKey("connecting_bt_audio");

void main() {
  late FakePlatform fp;

  Future<void> start(WidgetTester tester) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    sessionReceiverName.value = "";
    sessionSeen = false;
    sessionRecording.value = RecState.off;
    sessionAudioRetry.value = false;
    granted_perm = false;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": glo});
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
    tester.view.physicalSize = const Size(360, 640);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  Future<void> tick(WidgetTester tester) async {
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  testWidgets('R39: the Connecting screen warns only while the connect tries longer for Bluetooth audio', (tester) async {
    await start(tester);
    for (final lang in [langEn, langJa]) {
      await setAppLang(lang);
      await tester.pumpWidget(app.App(key: ValueKey(lang)));
      await tick(tester);
      fp.connecting = true;
      fp.sessionInfo = {"reconnect_secs": 15, "recording": false, "rec_paused": false, "bt_audio_retry": false};
      await tick(tester);
      expect(connectState.value, ConnectState.Connecting, reason: "premise");
      expect(find.byKey(warnKey), findsNothing, reason: "no audio: no warning ($lang)");

      fp.sessionInfo = {"reconnect_secs": 15, "recording": false, "rec_paused": false, "bt_audio_retry": true};
      await tick(tester);
      expect(find.byKey(warnKey), findsOneWidget, reason: lang);
      final text = tester.widget<Text>(find.byKey(warnKey)).data!;
      if (lang == langEn) {
        expect(text, "Bluetooth audio is connected - trying longer, it can make connecting slow");
      } else {
        expect(text, "Bluetooth オーディオ接続中のため長めに試行します (接続が遅くなることがあります)");
      }
      expect(tester.takeException(), isNull, reason: "fits 360 px ($lang)");

      // garbage, an old service without the key, no service: nothing, no throw
      for (final info in <Map<String, Object?>?>[
        {"bt_audio_retry": "yes"},
        {"reconnect_secs": 15},
        null,
      ]) {
        fp.sessionInfo = info;
        await tick(tester);
        expect(find.byKey(warnKey), findsNothing, reason: "$info");
      }

      // the warning does not outlive the Connecting state
      fp.sessionInfo = {"bt_audio_retry": true};
      await tick(tester);
      expect(sessionAudioRetry.value, isTrue);
      fp.connecting = false;
      await tick(tester);
      expect(sessionAudioRetry.value, isFalse, reason: "the connect ended");
      expect(find.byKey(warnKey), findsNothing);
    }
    await setAppLang(langEn);
    await tester.pumpWidget(const SizedBox());
  });

  test('R39: the service texts with the audio note have their Japanese', () {
    const fail = "Could not reach your receiver. Is it switched on and near this device? This device is also connected to Bluetooth audio,"
        " which can make a receiver take several tries to connect.";
    final ja = trFromIn(langJa, fail);
    expect(ja, isNot(fail));
    expect(ja, startsWith("受信機"));
    expect(ja, contains("Bluetooth オーディオ"));
    expect(trFromIn(langJa, "Could not reach your receiver. Is it switched on and near this device?"), isNot(contains("オーディオ")),
        reason: "the plain reason keeps its own words");
    expect(trFromIn(langJa, "Try 4 - Bluetooth audio is connected, trying longer: it can make connecting slow"),
        "試行 4 - Bluetooth オーディオ接続中のため長めに試行します (接続が遅くなることがあります)");
    expect(trFromIn(langJa, "Try 2 of 3"), "試行 2 / 3");
    expect(trFromIn(langEn, fail), fail);
  });

  // R39-3, from the trace: the app was in the background (no event reaches a paused engine),
  // the link then dropped, and the session's end was written as "send state: locations reach
  // the screen again (waiting)" - no location had reached it.
  testWidgets('R39-3: a session that ends while no location reached the screen is not "locations reach the screen again"', (tester) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    mockStatusReset();
    final fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    final tmp = Directory.systemTemp.createTempSync("r39");
    addTearDown(() => tmp.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/dlog.txt")..writeAsStringSync("");
    await initPrefs({});
    List<String> lines() =>
        fp.traceFile!.readAsStringSync().split("D:btgnss_ui: ").skip(1).map((x) => x.trim()).where((x) => x.startsWith("send state:")).toList();
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pump();
    final t0 = DateTime.now().millisecondsSinceEpoch;
    fp.send({"GN_RMC_count": 1, "GN_GGA_count": 1, "status": "Active", "mock_location_set_ts": t0, "mock_location_system_ts": t0});
    await tester.pump(const Duration(milliseconds: 10));
    for (var s = 2; s <= 60; s += 2) {
      mockStatusTick(t0 + s * 1000);
      await tester.pump(const Duration(milliseconds: 1));
    }
    expect(lines(), hasLength(1), reason: "premise: ${lines()}");
    expect(lines()[0], startsWith("send state: no location reached the screen for 3"));
    mockStatusReset(); // the link dropped: the session is over
    await tester.pump(const Duration(milliseconds: 10));
    expect(sendStateNotifier.value.$1, SendState.waiting, reason: "premise");
    expect(lines(), hasLength(2), reason: "${lines()}");
    expect(lines()[1], isNot(contains("reach the screen again")), reason: "none did");
    expect(lines()[1], "send state: back to waiting, no location reached the screen again");
    // and a location that does come back is still said, once
    mockStatusReset();
    await tester.pump(const Duration(milliseconds: 10));
    expect(lines(), hasLength(2), reason: "nothing per reset: ${lines()}");
  });
}
