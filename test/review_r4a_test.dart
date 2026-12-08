// Review round R4, reviewer A: the owner's road trip, what a person sees. The real App over
// the fake Java side.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_options_logic.dart';
import 'package:bluetooth_gnss/ntrip_logic.dart';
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
    await initPrefs({"target_bdaddr": glo, ...prefs});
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
    await setAppLang(langEn);
    await tester.pumpWidget(const SizedBox());
  }

  testWidgets('R4-A1: with "Send positions to Android" off no banner says a position is sent to other apps', (tester) async {
    // The service still applies the test offset, the antenna height and the hold to the position
    // it shows and records (setMock: lat/lon/alt of the event and the CSV row), but with the
    // switch off no provider and no broadcast gets it.
    await start(tester, {"mock_send": false, "mock_lat_offset_meters": "250.0", "mock_antenna_height_m": "1.80", "mock_hold_kmh": 3});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    fp.btConnected = true;
    await tick(tester);
    // the service's event with the switch off: nothing taken, held while stopped
    await fixes(tester, 5, extra: {"mock_location_set_ts": 0, "mock_send_off": true, "mock_held": true, "mock_hold_kmh": 3});
    await tick(tester);
    expect(find.text("Not sending to Android - turned off in Settings"), findsOneWidget, reason: "premise: the status block says off");
    final claims = [for (final t in shownTexts(tester)) if (t.contains("sent to other apps") || t.contains("other apps get the stop position")) t];
    expect(claims, isEmpty, reason: "nothing is sent while the switch is off");
    expect(find.text("A test offset moves the position shown and recorded here"), findsOneWidget);
    expect(find.textContaining("Antenna height 1.80 m is subtracted from the altitude shown and recorded here"), findsOneWidget);
    expect(find.textContaining("The position shown and recorded here is held while slower than 3 km/h"), findsOneWidget);
    expect(find.textContaining("the stop position is shown and recorded, not the live one"), findsOneWidget);
    await end(tester);
  });

  testWidgets('R4-A1: with the switch on the banners keep their words', (tester) async {
    await start(tester, {"mock_send": true, "mock_lat_offset_meters": "250.0", "mock_antenna_height_m": "1.80", "mock_hold_kmh": 3});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    fp.btConnected = true;
    await tick(tester);
    await fixes(tester, 5, extra: {"mock_held": true, "mock_hold_kmh": 3});
    await tick(tester);
    expect(find.text("A test offset moves the position sent to other apps"), findsOneWidget);
    expect(find.textContaining("Antenna height 1.80 m is subtracted from the altitude sent to other apps"), findsOneWidget);
    expect(find.textContaining("other apps get the stop position, not the live one"), findsOneWidget);
    expect(shownTexts(tester).where((t) => t.contains("shown and recorded here")), isEmpty);
    await end(tester);
  });

  test('R4-A1: the off wordings, pure and in Japanese', () {
    Object? get(String k) => {prefMockSend: false, prefMockAntennaH: "2.0", prefMockHoldKmh: 5}[k];
    expect(mockShiftNotices(get), hasLength(2));
    expect(mockShiftNotices(get).join(), isNot(contains("other apps")));
    expect(mockShiftNotices((k) => k == prefMockSend ? false : null), isEmpty, reason: "nothing set: no banner");
    expect(offsetNotice(null), contains("sent to other apps"), reason: "unset = on, the default");
    expect(offsetNotice("garbage"), contains("sent to other apps"));
    expect(heldText(3, send: false), isNot(contains("other apps")));
    expect(heldText(3), contains("other apps get the stop position"));
    for (final en in [
      "A test offset moves the position shown and recorded here",
      "Antenna height {h} m is subtracted from the altitude shown and recorded here",
      "The position shown and recorded here is held while slower than {k} km/h",
      "Held while stopped{h}: the stop position is shown and recorded, not the live one.",
      "Recording is on. Positions are saved again when the receiver is connected.",
      "Recording is paused.",
    ]) {
      expect(jaText[en], isNotNull, reason: en);
      expect(jaText[en], isNot(contains("他のアプリ")), reason: en);
    }
  });

  testWidgets('R4-A2: link lost with auto-reconnect: the Connecting screen says the recording goes on', (tester) async {
    // The service keeps the session's files open over a lost link (track_rules.keep_files_on_close)
    // and writes again when the link is back. The Connecting screen has no RecordingCard and the
    // event keys it reads are reset with the link: nothing said the recording was still on.
    await start(tester, {"autoreconnect": true, "reconnect": true, "log_bt_rx": true});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    fp.btConnected = true;
    await tick(tester);
    const rec = {"logfile_location": "t_location.csv", "logfile_location_n_bytes": 46000, "logfile_rx": "t_rx.txt", "logfile_rx_n_bytes": 123000, "logfile_paused": false};
    await fixes(tester, 5, extra: rec);
    await tick(tester);
    expect(find.text("Recording"), findsOneWidget, reason: "premise: recording on the connected screen");
    expect(find.byKey(const ValueKey("connecting_recording")), findsNothing);

    fp.btConnected = false;
    fp.autoReconnecting = true;
    fp.sessionInfo = {"reconnect_secs": 15, "recording": true, "rec_paused": false};
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting);
    expect(find.textContaining("Link lost. Trying again every"), findsOneWidget);
    expect(find.text("Recording is on. Positions are saved again when the receiver is connected."), findsOneWidget,
        reason: "the recording is still open in the service and the Connecting screen says nothing about it");

    // a try in flight (the connect thread): the same line
    fp.autoReconnecting = false;
    fp.connecting = true;
    await tick(tester);
    expect(find.byKey(const ValueKey("connecting_recording")), findsOneWidget);

    // paused by the person before the loss
    fp.sessionInfo = {"reconnect_secs": 15, "recording": true, "rec_paused": true};
    await tick(tester);
    expect(find.text("Recording is paused."), findsOneWidget);

    // not recording: nothing; an old service without the call, or garbage: nothing, no throw
    for (final info in <Map<String, Object?>?>[
      {"reconnect_secs": 15, "recording": false, "rec_paused": false},
      null,
      {"recording": "yes"},
    ]) {
      fp.sessionInfo = info;
      await tick(tester);
      expect(find.byKey(const ValueKey("connecting_recording")), findsNothing, reason: "$info");
    }

    // back: the card speaks again, the line is gone
    fp.sessionInfo = {"reconnect_secs": 15, "recording": true, "rec_paused": false};
    await tick(tester);
    expect(find.byKey(const ValueKey("connecting_recording")), findsOneWidget);
    fp.connecting = false;
    fp.btConnected = true;
    await tick(tester);
    expect(find.byKey(const ValueKey("connecting_recording")), findsNothing);
    expect(sessionRecording.value, RecState.off);
    await end(tester);
  });

  testWidgets('R4-A3: "Trying again every N seconds" is the running session\'s interval, not the setting\'s', (tester) async {
    // The session was started with 15 s (reach_args reads it once at the start). The person
    // then chose 60 s in Settings ("applies from the next connection") or the session came
    // from Tasker / boot with other saved args: the service still retries every 15 s.
    await start(tester, {"autoreconnect": true, "reconnect": true, "reconnect_interval_secs": 15});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    fp.btConnected = true;
    await tick(tester);
    await fixes(tester, 3);
    await app.prefService.set("reconnect_interval_secs", 60);
    fp.btConnected = false;
    fp.autoReconnecting = true;
    fp.sessionInfo = {"reconnect_secs": 15, "recording": false, "rec_paused": false};
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting);
    expect(find.text("Link lost. Trying again every 15 seconds."), findsOneWidget,
        reason: "shown: ${shownTexts(tester).where((t) => t.contains("Link lost")).toList()}");
    await end(tester);
  });

  test('R4-A3: the interval rule: the session\'s when offered, else the setting\'s, else the default', () {
    expect(sessionReconnectSecs({"reconnect_secs": 5}, 60), 5);
    expect(sessionReconnectSecs(null, 60), 60, reason: "a service without the call");
    expect(sessionReconnectSecs({"reconnect_secs": 0}, 30), 30);
    expect(sessionReconnectSecs({"reconnect_secs": "15"}, 30), 30);
    expect(sessionReconnectSecs({"reconnect_secs": 7}, null), 15);
    expect(sessionReconnectSecs("garbage", "garbage"), 15);
    expect(sessionRecOf({"recording": true}), RecState.on);
    expect(sessionRecOf({"recording": true, "rec_paused": true}), RecState.paused);
    expect(sessionRecOf({"rec_paused": true}), RecState.off);
    expect(sessionRecOf(7), RecState.off);
    expect(connectingRecText(RecState.off), isNull);
    expect(trFromIn(langJa, "Link lost. Trying again every 15 seconds."), isNot(contains("Link lost")));
  });

  testWidgets('R4-A5: corrections settings changed while connected: the screen names the stream in use', (tester) async {
    // The service reads the corrections source once, at the start of a session. Further along
    // the road the person picks the next base's profile in Settings; the old stream goes on,
    // and the Corrections section showed "Connected, N packets" beside the NEW caster and stream.
    await start(tester, {"use_ntrip": true, "disable_ntrip": false, "ntrip_host": "caster.example.org", "ntrip_port": "2101", "ntrip_mountpoint": "BKK1"});
    for (final k in [profilesKey, activeKey]) {
      await app.prefService.remove(k);
    }
    await ensureProfiles(app.prefService);
    await tester.pumpWidget(const app.App());
    await tick(tester);
    fp.btConnected = true;
    fp.ntripConnected = true;
    fp.ntripCount = 412;
    fp.ntripStatusExtra = {"bytes": 179100, "rate_bps": 612, "up_s": 754, "last_data_s": 1, "type": "ntrip",
      "session_on": true, "host": "caster.example.org", "port": 2101, "mount": "BKK1", "tls": false};
    await tick(tester);
    await fixes(tester, 5);
    await tick(tester);
    await expandAll(tester);
    await fixes(tester, 1);
    expect(rowValue(tester, "Stream"), "BKK1");
    expect(rowValue(tester, "Caster"), "caster.example.org:2101");
    expect(find.byKey(const ValueKey("corrections_settings_differ")), findsNothing, reason: "same as the settings: no notice");
    expect(find.text("Profile"), findsOneWidget);

    // the next base, chosen in Settings while connected
    await app.prefService.set("ntrip_mountpoint", "CNX2");
    await app.prefService.set("ntrip_host", "north.example.org");
    await tick(tester);
    await fixes(tester, 1);
    expect(rowValue(tester, "State"), "Connected, 412 packets received", reason: "premise: the old stream still flows");
    expect(rowValue(tester, "Stream"), "BKK1", reason: "the stream the packets come from, not the one chosen for next time");
    expect(rowValue(tester, "Caster"), "caster.example.org:2101");
    expect(find.byKey(const ValueKey("corrections_settings_differ")), findsOneWidget);

    // corrections switched off in Settings while the stream flows: still the session's
    await app.prefService.set("use_ntrip", false);
    await app.prefService.set("disable_ntrip", true);
    await tick(tester);
    await fixes(tester, 1);
    expect(rowValue(tester, "Stream"), "BKK1");
    expect(find.byKey(const ValueKey("corrections_settings_differ")), findsOneWidget);
    // ... and when that stream then drops, the status block still says so
    fp.ntripConnected = false;
    fp.ntripReason = "The caster closed the stream";
    await tick(tester);
    await fixes(tester, 1);
    expect(find.textContaining("Corrections: not connected - The caster closed the stream"), findsOneWidget);
    await end(tester);
  });

  testWidgets('R4-A5: corrections switched on in Settings while connected without them: not "not connected yet" for good', (tester) async {
    await start(tester, {"use_ntrip": false, "disable_ntrip": true});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    fp.btConnected = true;
    fp.ntripStatusExtra = {"type": "ntrip", "session_on": false};
    await tick(tester);
    await fixes(tester, 5);
    await app.prefService.set("use_ntrip", true);
    await app.prefService.set("disable_ntrip", false);
    await app.prefService.set("ntrip_host", "caster.example.org");
    await app.prefService.set("ntrip_port", "2101");
    await app.prefService.set("ntrip_mountpoint", "BKK1");
    await tester.pumpWidget(const SizedBox()); // back from Settings: the screen is built again
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await fixes(tester, 2);
    await tick(tester);
    await expandAll(tester);
    await fixes(tester, 1);
    expect(shownTexts(tester).where((t) => t.startsWith("Corrections: not connected")), isEmpty,
        reason: "this session has no corrections: it will never connect, the line would stay for the whole drive");
    expect(rowValue(tester, "State"), "Off");
    expect(find.byKey(const ValueKey("corrections_settings_differ")), findsOneWidget);
    await end(tester);
  });

  test('R4-A5: session source rules: garbage and an older service change nothing', () {
    expect(sessionSource(const {}), isNull);
    expect(sessionSource(const {"session_on": "yes"}), isNull);
    expect(sessionSource(const {"session_on": true})!.on, isFalse, reason: "on without a host is not a source");
    expect(sessionSource(const {"session_on": true, "host": 7, "port": "x"})!.on, isFalse);
    final s = sessionSource(const {"session_on": true, "type": "ntrip", "host": "h", "port": 2101, "mount": "M", "tls": false})!;
    bool d({bool on = true, String type = "ntrip", String host = "h", String port = "2101", String mount = "M", bool tls = false}) =>
        sourceDiffers(s, on: on, type: type, host: host, port: port, mount: mount, tls: tls);
    expect(d(), isFalse);
    expect(d(host: " h ", port: "2101 ", mount: " M"), isFalse, reason: "the service trims too");
    expect(d(mount: "N"), isTrue);
    expect(d(port: "2102"), isTrue);
    expect(d(port: "abc"), isTrue);
    expect(d(tls: true), isTrue);
    expect(d(on: false), isTrue);
    expect(d(type: "tcp"), isTrue);
    const off = SessionSource(on: false);
    expect(sourceDiffers(off, on: false, type: "ntrip", host: "x", port: "1", mount: "y", tls: true), isFalse, reason: "both off: nothing to say");
    final tcp = sessionSource(const {"session_on": true, "type": "tcp", "host": "h", "port": 9000, "mount": "", "tls": false})!;
    expect(sourceDiffers(tcp, on: true, type: "tcp", host: "h", port: "9000", mount: "LEFTOVER", tls: false), isFalse, reason: "a TCP source has no stream name");
    expect(jaText["The corrections settings differ from this connection's. They apply from the next connection."], isNotNull);
  });
}
