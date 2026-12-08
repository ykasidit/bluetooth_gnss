// Review round R11, reviewer A (road trip: what a person sees). Real pages over the fake Java
// side; one test per finding (R11-An), each failing on 14cb232.
import 'dart:io';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart' show demoSession;
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart';
import 'package:bluetooth_gnss/rx_data_logic.dart';
import 'package:bluetooth_gnss/rx_data_screen.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";
const _rows = [
  'STR;BKK1;Bangkok;RTCM 3.2;1005(10),1077(1);2;GPS+GLO+GAL;NET;THA;13.75;100.50;0;0;x;none;B;N;5000;',
];

void main() {
  late FakePlatform fp;

  Future<void> start(Map<String, Object> prefs) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    mockStatusReset();
    sessionReceiverName.value = "";
    sessionSeen = false;
    demoSession.value = "";
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": glo, "source": "bt", ...prefs});
    for (final k in [...profilePrefs.values, profilesKey, activeKey, 'use_ntrip', 'disable_ntrip', 'mock_send', 'demo_mock',
      'mock_lat_offset_meters', 'mock_lon_offset_meters', 'mock_alt_offset_meters', 'mock_timestamp_offset_secs', 'log_bt_rx']) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
  }

  Widget inApp(Widget home, {bool scaffold = true}) => PrefService(
      service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: scaffold ? Scaffold(body: home) : home));

  void size(WidgetTester tester, double w, double h) {
    tester.view.physicalSize = Size(w, h);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  Future<void> settings(WidgetTester tester) async {
    size(tester, 900, 16000);
    await tester.pumpWidget(inApp(const SettingsScreen()));
    await tester.pump(const Duration(milliseconds: 300));
    await expandAll(tester);
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> end(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
    langActive.value = langEn;
    isBtConnected.value = false;
    mapExternalDevPos.value = null;
    mapExternalDevPosOri.value = null;
    demoSession.value = "";
    sessionSeen = false;
  }

  Finder field(String label) => find.ancestor(of: find.text(label), matching: find.byType(TextField));
  String shown(WidgetTester tester, String label) =>
      tester.widget<EditableText>(find.descendant(of: field(label), matching: find.byType(EditableText))).controller.text;

  testWidgets('R11-A1: Clear empties a test offset field that holds a text it could not save', (tester) async {
    // R10-A1 builds the field anew only when the STORED value changed. A text the validator
    // refuses ("", "-", "1,5" from a comma keyboard) is never stored, so with 0.0 stored the
    // Clear button changed nothing: the refused text and its error stayed, tap after tap.
    await start({});
    await settings(tester);
    const label = "Latitude offset (meters)";
    expect(field(label), findsOneWidget, reason: "premise");
    expect(shown(tester, label), "0.0", reason: "premise: no offset");
    await tester.enterText(field(label), "1,5");
    await tester.pump();
    expect(find.text("Numbers with fractions only"), findsOneWidget, reason: "premise: the field refuses the text");
    expect(app.prefService.get<Object>("mock_lat_offset_meters"), "0.0", reason: "premise: and nothing was saved");
    await tester.tap(find.descendant(of: field(label), matching: find.byTooltip("Clear")));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    final text = shown(tester, label);
    final err = find.text("Numbers with fractions only").evaluate().length;
    await end(tester);
    expect(text, "0.0", reason: "Clear left the refused text in the field");
    expect(err, 0, reason: "and its error");
  });

  testWidgets('R11-A1: Reset all position offsets also empties a field that holds a refused text', (tester) async {
    await start({});
    await settings(tester);
    const label = "Longitude offset (meters)";
    await tester.enterText(field(label), "-");
    await tester.pump();
    expect(find.text("Numbers with fractions only"), findsOneWidget, reason: "premise");
    await tester.tap(find.text("Reset all position offsets"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    final text = shown(tester, label);
    await end(tester);
    expect(text, "0.0", reason: "the button left the refused text in the field");
  });

  testWidgets('R11-A1 keeps R10-A1: typing still keeps the keyboard, and one field does not rebuild another', (tester) async {
    await start({});
    await settings(tester);
    const lat = "Latitude offset (meters)", lon = "Longitude offset (meters)";
    await tester.enterText(field(lon), "x"); // refused, stays in the field
    await tester.pump();
    await tester.tap(field(lat));
    await tester.pump();
    await tester.enterText(field(lat), "2");
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    final focus = tester.widget<EditableText>(find.descendant(of: field(lat), matching: find.byType(EditableText))).focusNode.hasFocus;
    final other = shown(tester, lon);
    await tester.enterText(field(lat), "0.0");
    await tester.pump(const Duration(milliseconds: 300));
    await end(tester);
    expect(focus, true, reason: "the field lost the focus after one digit");
    expect(other, "x", reason: "typing in one offset field replaced what another one held");
  });

  Future<String> longPressDialog(WidgetTester tester) async {
    size(tester, 412, 892);
    fp.btConnected = true;
    isBtConnected.value = true;
    const ori = LatLng(35.0, 139.0);
    mapExternalDevPos.value = ori;
    mapExternalDevPosOri.value = ori;
    await tester.pumpWidget(inApp(const MapPage(), scaffold: false));
    await tester.pump(const Duration(milliseconds: 300));
    await tester.longPressAt(tester.getCenter(find.byType(MapScreen)) + const Offset(100, 60));
    await tester.pump(const Duration(milliseconds: 400));
    final d = find.byType(AlertDialog);
    if (d.evaluate().isEmpty) {
      return "";
    }
    return find.descendant(of: d, matching: find.byType(Text)).evaluate().map((e) => (e.widget as Text).data ?? "").join("\n");
  }

  String hintOf(WidgetTester tester) => find
      .byType(Text)
      .evaluate()
      .map((e) => (e.widget as Text).data ?? "")
      .where((t) => t.contains("Long press") || t.contains("長押し"))
      .join("\n");

  testWidgets('R11-A2: with "Send positions to Android" off the map does not promise the offset to every app', (tester) async {
    // The banner (R4-A1) says "shown and recorded here"; the long-press question still said
    // "Every app will get a position ..." though no app gets any.
    await start({"mock_send": false});
    final text = await longPressDialog(tester);
    expect(text, contains("Move the position for testing?"), reason: "premise: the long press asks");
    await tester.tap(find.text("Cancel"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    await end(tester);
    expect(text, isNot(contains("Every app will get")), reason: "sending is off: no app gets a position");
    expect(text, contains("shown and recorded here"), reason: "what the offset still moves");
  });

  testWidgets('R11-A2: sending on - the question is as before', (tester) async {
    await start({});
    final text = await longPressDialog(tester);
    await tester.tap(find.text("Cancel"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    await end(tester);
    expect(text, contains("Every app will get a position"));
  });

  for (final lang in [langEn, langJa]) {
    testWidgets('R11-A2: a DEMO replay shown here only offers no long-press offset ($lang)', (tester) async {
      // The service applies no offset to such a replay (R6-A1): the hint offered one, the
      // question promised it to every app, and after "Move it" nothing on the map moved.
      await start({"source": "demo", "demo_mock": false});
      langActive.value = lang;
      sessionSeen = true;
      demoSession.value = "local";
      final text = await longPressDialog(tester);
      final hint = hintOf(tester);
      final lat = app.prefService.get<Object>("mock_lat_offset_meters");
      await end(tester);
      expect(hint, "", reason: "the map offers a long press that does nothing for this replay");
      expect(text, "", reason: "and asks to move a position the service does not move");
      expect("$lat", "0.0");
    });
  }

  testWidgets('R11-A3: the Receiver data page does not say "Saving to" while the recording is paused', (tester) async {
    // Pause on the main screen's recording card stops the raw log as well (the card says
    // "Nothing is saved until you resume"); this page went on saying "Saving to FILE".
    await start({"log_bt_rx": true});
    final tmp = Directory.systemTemp.createTempSync("r11a");
    addTearDown(() => tmp.deleteSync(recursive: true));
    app.log_dir = tmp.path;
    size(tester, 400, 1400);
    fp.btConnected = true;
    await tester.pumpWidget(inApp(const ReceiverDataScreen(), scaffold: false));
    await tester.pump(const Duration(milliseconds: rxPollMs));
    paramMap["logfile_rx"]!.value = "2026-12-08_10-00-00_rx.txt";
    paramMap["logfile_rx_n_bytes"]!.value = 52000;
    await tester.pump();
    expect(find.textContaining("Saving to 2026-12-08_10-00-00_rx.txt (52 kB)"), findsOneWidget, reason: "premise: recording");
    paramMapSubscribe("logfile_paused");
    paramMap["logfile_paused"]!.value = true; // the engine event after Pause
    await tester.pump();
    final saving = find.textContaining("Saving to 2026-12-08").evaluate().length;
    final paused = find.textContaining("Paused").evaluate().length;
    paramMap["logfile_paused"]!.value = false;
    await tester.pump();
    final again = find.textContaining("Saving to 2026-12-08").evaluate().length;
    await end(tester);
    expect(saving, 0, reason: "the page says it is saving while the recording is paused");
    expect(paused, 1, reason: "and does not say it is paused");
    expect(again, 1, reason: "after Resume it saves again");
  });

  test('R11-A4: a shared link brings back the profile it was made from (TLS and name of a TCP stream, no TLS on 443)', () {
    // The service uses TLS for a raw TCP stream too; its link was "tcp://host:port" only, so the
    // person who scanned it got a profile that cannot connect. A caster on 443 without TLS came
    // back with TLS on.
    NtripProfile back(NtripProfile p) => parseNtripUrl(ntripUrlOf(p, withPassword: true))!.copyWith(id: p.id);
    const tcpTls = NtripProfile(id: 3, name: "Base on the roof", type: typeTcp, host: "base.example", port: "9000", tls: true);
    expect(back(tcpTls).tls, true, reason: "TLS of a TCP stream is lost in its link: ${ntripUrlOf(tcpTls)}");
    expect(back(tcpTls).name, "Base on the roof", reason: "the name of a TCP stream is lost in its link");
    const plain443 = NtripProfile(id: 4, host: "caster.example", port: "443", tls: false, mount: "MP", user: "u", pass: "p");
    expect(back(plain443).tls, false, reason: "a caster on 443 without TLS comes back with TLS: ${ntripUrlOf(plain443)}");
    // unchanged: what links looked like before, and other people's links
    const tcp = NtripProfile(id: 5, type: typeTcp, host: "base.example", port: "9000");
    expect(ntripUrlOf(tcp), "tcp://base.example:9000");
    expect(parseNtripUrl("ntrip://caster.example:443/MP")!.tls, true, reason: "443 without a tls key is still TLS");
    expect(parseNtripUrl("tcp://base.example:9000/MP"), isNull, reason: "a raw stream has no mountpoint");
    expect(parseNtripUrl("tcp://base.example:9000?tls=1")!.tls, true);
    const full = NtripProfile(id: 6, name: "VRS", host: "caster.example", port: "2101", tls: true, version: "2", mount: "A/B", user: "j@x", pass: "p:w");
    expect(back(full), full.copyWith(gga: true));
  });

  testWidgets('R11-A5: the Test result of one caster does not stay under another profile', (tester) async {
    // "OK, the caster lists 1 streams" was still shown after switching to a profile whose
    // caster was never asked.
    await start({'use_ntrip': true, 'disable_ntrip': false, 'ntrip_host': 'first.example', 'ntrip_port': '2101', 'ntrip_mountpoint': 'MP1'});
    await ensureProfiles(app.prefService);
    await settings(tester);
    await tester.tap(find.widgetWithText(OutlinedButton, 'Test'));
    await tester.pump();
    fp.sendSettings({'callback_src': 'get_mountpoint_list', 'callback_payload': _rows});
    await tester.pump(const Duration(milliseconds: 100));
    await tester.pump(const Duration(milliseconds: 100));
    expect(find.text("OK, the caster lists 1 streams"), findsOneWidget, reason: "premise: the first caster's result");
    await tester.tap(find.widgetWithText(OutlinedButton, 'New'));
    await tester.pumpAndSettle();
    expect(app.prefService.get('ntrip_host'), '', reason: "premise: a new, empty profile is shown");
    final stale = find.text("OK, the caster lists 1 streams").evaluate().length;
    await end(tester);
    expect(stale, 0, reason: "the first caster's result is shown under the new profile");
  });
}
