// Experimental features (WP13): one registry in Dart and Java, Settings > Experimental features
// (off by default, children greyed out while the master is off, "Turn off all"), and the gate
// at every entry point the app has: the receiver picker, Connect and the u-blox card. The
// service's own refusal (Tasker, boot, last_connect_dev.json) is test_experimental.java.
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/experimental.dart';
import 'package:bluetooth_gnss/text_fit.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/receiver_picker.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
import 'package:bluetooth_gnss/ublox_card.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const _javaFile = "android/app/src/main/java/com/clearevo/libbluetooth_gnss_service/experimental.java";

/// (id, name, why, tested, built) from each language's registry list.
List<(String, String, String, bool, bool)> _dartEntries() {
  final s = File("lib/experimental.dart").readAsStringSync();
  return [
    for (final m in RegExp(r'ExpFeature\("([^"]*)", "([^"]*)", "([^"]*)", tested: (true|false), built: (true|false)\)').allMatches(s))
      (m.group(1)!, m.group(2)!, m.group(3)!, m.group(4) == "true", m.group(5) == "true")
  ];
}

List<(String, String, String, bool, bool)> _javaEntries() {
  final s = File(_javaFile).readAsStringSync();
  return [
    for (final m in RegExp(r'new feature\("([^"]*)", "([^"]*)", "([^"]*)", (true|false), (true|false)\)').allMatches(s))
      (m.group(1)!, m.group(2)!, m.group(3)!, m.group(4) == "true", m.group(5) == "true")
  ];
}

void main() {
  group('registry', () {
    test('Dart and Java list the same features with the same words and flags', () {
      final d = _dartEntries(), j = _javaEntries();
      expect(d.length, expFeatures.length, reason: "premise: every Dart entry was read");
      expect(d.length, greaterThanOrEqualTo(10));
      expect(j, d, reason: "lib/experimental.dart and experimental.java must be equal: a promotion flips both");
    });

    test('the refusal is the same sentence in both languages', () {
      final java = File(_javaFile).readAsStringSync();
      final t = expRefusalText("usb");
      expect(t, "Not connected: this receiver needs an experimental feature that is turned off (USB receivers). Turn it on in Settings > Experimental features.");
      final (a, b) = (t.substring(0, t.indexOf("(") + 1), t.substring(t.indexOf(")")));
      expect(java.contains('"$a"'), isTrue, reason: a);
      expect(java.contains('"$b"'), isTrue, reason: b);
    });

    test('what exists now is listed; reserved names are not', () {
      expect(expShown.map((f) => f.id), ["ble", "usb", "tcp", "ublox", "racebox", "ubx_only", "usb_radio", "serial_port", "out_udp_bt", "ntrip_server", "ublox_base", "septentrio"]);
      for (final id in ["pointperfect"]) {
        expect(expFeature(id)?.built, isFalse, reason: "$id is reserved until it is built");
      }
      // features the owner can test with a Bluetooth Classic receiver and a phone are not here
      for (final id in ["alarms", "recording", "map", "ntrip", "mock", "demo", "nmea_out", "gpx"]) {
        expect(expFeature(id), isNull, reason: id);
      }
      expect(expPrefKeys, ["exp_on", "exp_ble", "exp_usb", "exp_tcp", "exp_ublox", "exp_racebox", "exp_ubx_only", "exp_usb_radio", "exp_serial_port",
          "exp_out_udp_bt", "exp_ntrip_server", "exp_ublox_base", "exp_septentrio"]);
    });

    test('every listed name, reason and refusal has Japanese', () {
      for (final f in expShown) {
        expect(jaText.containsKey(f.name), isTrue, reason: f.name);
        expect(jaText.containsKey(f.why), isTrue, reason: f.why);
        expect(jaText.containsKey(expRefusalText(f.id)), isTrue, reason: expRefusalText(f.id));
      }
    });

    test('no reason claims more than "not yet tested"', () {
      for (final f in expShown) {
        expect(f.why, contains("Not yet tested by the developer"), reason: f.id);
        for (final w in ["works with", "supports all", "certified", "tested with many", "verified"]) {
          expect(f.why.toLowerCase().contains(w), isFalse, reason: "${f.id}: $w");
        }
      }
    });
  });

  group('pure rules', () {
    test('a feature is allowed only with the master and its own switch on', () {
      expect(expAllowedOf("usb", true, true), isTrue);
      expect(expAllowedOf("usb", null, null), isFalse, reason: "never set: off by default");
      expect(expAllowedOf("usb", false, true), isFalse, reason: "the master off overrides the feature");
      expect(expAllowedOf("usb", true, false), isFalse);
      expect(expAllowedOf("usb", "true", 1), isFalse, reason: "only a real true counts");
      expect(expAllowedOf("bt_classic", null, null), isTrue, reason: "not experimental");
    });

    test('expOnIds names only features switched on, and none while the master is off', () {
      final prefs = {"exp_usb": true, "exp_ble": false, "exp_tcp": true, "exp_racebox": true, "exp_pointperfect": true};
      expect(expOnIds(true, (k) => prefs[k]), ["usb", "tcp", "racebox"], reason: "reserved ids never go out");
      expect(expOnIds(false, (k) => prefs[k]), isEmpty);
    });

    test('which feature a receiver choice needs', () {
      expect(expFeatureOfSource("usb"), "usb");
      expect(expFeatureOfSource("tcp"), "tcp");
      expect(expFeatureOfSource("demo"), isNull);
      expect(expFeatureOfSource("bt"), isNull);
      expect(expFeatureOfSource("bt", ble: true), "ble");
      expect(usesBle(name: "Garmin GLO 2", btType: 1, scanned: false), isFalse);
      expect(usesBle(name: "Garmin GLO 2", btType: 3, scanned: false), isFalse, reason: "dual mode uses RFCOMM");
      expect(usesBle(name: "Some LE thing", btType: 2, scanned: false), isTrue);
      expect(usesBle(name: "QSTARZ BT-Q1000XT", btType: 1, scanned: false), isTrue, reason: "the service connects Qstarz over BLE");
      expect(usesBle(name: "", btType: 0, scanned: true), isTrue);
    });

    test('the trace line has ids and on/off only', () {
      expect(expLogLine(true, ["usb"]), "experimental: on, features on: usb");
      expect(expLogLine(false, []), "experimental: off, features on: none");
    });
  });

  late FakePlatform fp;
  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    granted_perm = false;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs(prefs);
    for (final k in [...expPrefKeys, "source", "target_bdaddr", "tcp_host", "tcp_port", "ble_scan_addr", "ble_scan_name"]) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
    fp.bdMap = {};
  }

  Widget inApp(Widget child) => PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: child)));
  void tall(WidgetTester tester) {
    tester.view.physicalSize = const Size(1000, 3000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  CheckboxListTile box(WidgetTester tester, String key) => tester.widget<CheckboxListTile>(find.byKey(ValueKey(key)));

  group('Settings > Experimental features', () {
    testWidgets('off by default: every feature is shown greyed out, nothing can be ticked', (tester) async {
      await start();
      tall(tester);
      await tester.pumpWidget(inApp(const SingleChildScrollView(child: ExperimentalSettings())));
      await tester.pump();
      expect(find.textContaining("have not been tested by the developer on real devices"), findsOneWidget);
      expect(box(tester, "exp_on").value, isFalse);
      for (final f in expShown) {
        final b = box(tester, "exp_${f.id}");
        expect(b.enabled, isFalse, reason: "${f.id} greyed out while the master is off");
        expect(b.onChanged, isNull);
        expect(find.text(f.name), findsOneWidget, reason: "people see what exists");
        expect(find.text(f.why), findsOneWidget);
      }
      expect(find.text("u-blox PointPerfect corrections"), findsNothing, reason: "not built");
      await tester.tap(find.byKey(const ValueKey("exp_usb")));
      await tester.pump();
      expect(app.prefService.get("exp_usb"), isNull, reason: "a greyed-out row does nothing");
      expect(tester.widget<OutlinedButton>(find.byKey(const ValueKey("exp_off_all"))).onPressed, isNull, reason: "nothing to turn off");
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('master on enables the rows; a ticked feature is sent to the service with its id', (tester) async {
      await start();
      tall(tester);
      await tester.pumpWidget(inApp(const SingleChildScrollView(child: ExperimentalSettings())));
      await tester.pump();
      await tester.tap(find.byKey(const ValueKey("exp_on")));
      await tester.pumpAndSettle();
      expect(app.prefService.get("exp_on"), isTrue);
      expect(fp.experimental, {"on": true, "ids": <Object?>[]});
      expect(box(tester, "exp_usb").enabled, isTrue);
      await tester.tap(find.byKey(const ValueKey("exp_usb")));
      await tester.pumpAndSettle();
      expect(app.prefService.get("exp_usb"), isTrue);
      expect(fp.experimental, {"on": true, "ids": ["usb"]});
      expect(expAllowed("usb", app.prefService), isTrue);
      expect(expAllowed("tcp", app.prefService), isFalse, reason: "each feature has its own switch");
      // the master off: the feature keeps its tick but is off
      await tester.tap(find.byKey(const ValueKey("exp_on")));
      await tester.pumpAndSettle();
      expect(expAllowed("usb", app.prefService), isFalse);
      expect(fp.experimental, {"on": false, "ids": <Object?>[]});
      expect(box(tester, "exp_usb").enabled, isFalse);
      expect(box(tester, "exp_usb").value, isTrue);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('"Turn off all" switches everything off, says so and writes one line of ids', (tester) async {
      await start({...expAllOn});
      tall(tester);
      await tester.pumpWidget(inApp(const SingleChildScrollView(child: ExperimentalSettings())));
      await tester.pump();
      await tester.tap(find.byKey(const ValueKey("exp_off_all")));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));
      for (final k in expPrefKeys) {
        expect(app.prefService.get(k), isFalse, reason: k);
      }
      expect(find.text("All experimental features are turned off."), findsOneWidget);
      expect(fp.experimental, {"on": false, "ids": <Object?>[]});
      expect(fp.dlogTail.where((l) => l.startsWith("experimental: all turned off")).length, 1);
      expect(fp.dlogTail.firstWhere((l) => l.startsWith("experimental:")), "experimental: all turned off (12 features were on)");
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('the section is in Settings, in Japanese too', (tester) async {
      await start();
      tester.view.physicalSize = const Size(1600, 9000);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
      langActive.value = langJa;
      addTearDown(() => langActive.value = langEn);
      await tester.pumpWidget(inApp(const SettingsScreen()));
      await tester.pump();
      // R13-A2 / A6: these two are drawn as phrases that wrap between words
      Finder phrase(String t) => find.byWidgetPredicate((w) => w is PhraseText && w.parts.join() == t);
      expect(phrase("試験的な機能"), findsWidgets);
      expect(phrase("試験的な機能をすべてオフにする"), findsOneWidget);
      expect(find.text("USB 受信機"), findsOneWidget);
      expect(find.textContaining("開発者がまだ実機でテストしていません"), findsOneWidget);
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('the picker and Connect', () {
    testWidgets('off: USB and Network cannot be chosen, the BLE scan and an LE receiver are greyed out, with the way to turn them on',
        (tester) async {
      await start({"source": "tcp", "tcp_host": "10.0.0.2", "tcp_port": "5017"});
      tall(tester);
      fp.bdMap = {"00:11:22:33:44:55": "Garmin GLO 2", "C0:FF:EE:00:00:01": "LE GNSS"};
      fp.bdType = {"C0:FF:EE:00:00:01": 2};
      await tester.pumpWidget(inApp(const ReceiverPicker()));
      await tester.pumpAndSettle();
      expect(find.text("Garmin GLO 2"), findsOneWidget, reason: "a saved Network choice that is off opens on Bluetooth");
      bool on(String id) => tester.widget<ChoiceChip>(find.byKey(ValueKey("source_$id"))).onSelected != null;
      expect({for (final id in const ["bt", "usb", "tcp", "serial"]) id: on(id)}, {"bt": true, "usb": false, "tcp": false, "serial": false});
      expect(find.byKey(const ValueKey("exp_sources_off")), findsOneWidget);
      expect(find.byKey(const ValueKey("exp_ble_scan_off")), findsOneWidget);
      expect(find.text("Scan for Bluetooth LE receivers"), findsOneWidget);
      expect(tester.widget<ListTile>(find.byKey(const ValueKey("exp_ble_scan_off"))).enabled, isFalse);
      final le = tester.widget<ListTile>(find.widgetWithText(ListTile, "LE GNSS"));
      expect(le.enabled, isFalse);
      expect(le.onTap, isNull);
      expect(find.textContaining("Bluetooth LE: experimental, turned off"), findsOneWidget);
      expect(tester.widget<ListTile>(find.widgetWithText(ListTile, "Garmin GLO 2")).enabled, isTrue, reason: "Bluetooth Classic is not experimental");
      await tester.tap(find.text("USB"));
      await tester.pumpAndSettle();
      expect(find.text("Garmin GLO 2"), findsOneWidget, reason: "a disabled segment is not selected");
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('on: every source and the scan are there as before', (tester) async {
      await start({...expAllOn});
      tall(tester);
      fp.bdMap = {"C0:FF:EE:00:00:01": "LE GNSS"};
      fp.bdType = {"C0:FF:EE:00:00:01": 2};
      await tester.pumpWidget(inApp(const ReceiverPicker()));
      await tester.pumpAndSettle();
      expect(tester.widgetList<ChoiceChip>(find.byType(ChoiceChip)).every((c) => c.onSelected != null), isTrue);
      expect(find.byKey(const ValueKey("exp_sources_off")), findsNothing);
      expect(find.byKey(const ValueKey("exp_ble_scan_off")), findsNothing);
      expect(tester.widget<ListTile>(find.widgetWithText(ListTile, "LE GNSS")).enabled, isTrue);
      await tester.pumpWidget(const SizedBox());
    });

    Future<void> connectRefusedFor(WidgetTester tester, Map<String, Object> prefs, String label, String id) async {
      await start(prefs);
      tall(tester);
      await tester.pumpWidget(inApp(const ConnectScreen()));
      await checkConnectState();
      await tester.pump();
      await tester.tap(find.textContaining("Connect to $label"));
      await tester.pump(const Duration(milliseconds: 300));
      expect(fp.connectCalls, 0, reason: "the service is not started for a feature that is off");
      expect(connectStatus.value, expRefusalText(id));
      expect(find.text(expRefusalText(id)), findsOneWidget);
      expect(fp.dlogTail.any((l) => l == "connect: experimental feature $id is turned off"), isTrue);
      await tester.pumpWidget(const SizedBox());
    }

    testWidgets('a saved Network receiver with the feature off: Connect says why and starts nothing', (tester) async {
      await connectRefusedFor(tester, {"source": "tcp", "tcp_host": "10.0.0.2", "tcp_port": "5017"}, "10.0.0.2:5017", "tcp");
    });

    testWidgets('a saved Bluetooth LE receiver (from the scan) with the feature off: refused the same way', (tester) async {
      await connectRefusedFor(tester, {"source": "bt", "target_bdaddr": "C0:FF:EE:00:00:01", "ble_scan_addr": "C0:FF:EE:00:00:01",
        "ble_scan_name": "LE GNSS"}, "LE GNSS", "ble");
    });

    testWidgets('with the feature on the same receiver connects; a Classic receiver never needs it', (tester) async {
      await start({"source": "tcp", "tcp_host": "10.0.0.2", "tcp_port": "5017", "exp_on": true, "exp_tcp": true});
      tall(tester);
      await tester.pumpWidget(inApp(const ConnectScreen()));
      await checkConnectState();
      await tester.pump();
      await tester.tap(find.textContaining("Connect to 10.0.0.2:5017"));
      await tester.pump(const Duration(milliseconds: 300));
      expect(fp.connectCalls, 1);
      await tester.pumpWidget(const SizedBox());
      await start({"source": "bt", "target_bdaddr": "00:11:22:33:44:55"});
      fp.bdMap = {"00:11:22:33:44:55": "Garmin GLO 2"};
      expect(await expOffFor("bt", "00:11:22:33:44:55"), isNull);
      fp.bdMap = {"00:11:22:33:44:56": "QSTARZ BT-Q818XT"};
      expect(await expOffFor("bt", "00:11:22:33:44:56"), "ble", reason: "Qstarz connects over Bluetooth LE");
      expect(await expOffFor("demo", ""), isNull, reason: "DEMO is not experimental");
    });

    testWidgets('the end reason from the service (Tasker, boot) shows in Japanese', (tester) async {
      langActive.value = langJa;
      addTearDown(() => langActive.value = langEn);
      expect(trFrom(expRefusalText("usb")), "未接続: この受信機には、オフになっている試験的な機能 (USB 受信機) が必要です。設定 > 試験的な機能 でオンにしてください。");
    });
  });

  group('u-blox card', () {
    testWidgets('off: the receiver is named, no write is offered; on: the writes are back', (tester) async {
      await start();
      tall(tester);
      paramMap["rx_model"] = ValueNotifier<dynamic>("NEO-M8N-0");
      paramMap["rx_protver"] = ValueNotifier<dynamic>("18.00");
      paramMap["rx_fw"] = ValueNotifier<dynamic>("SPG 3.01");
      paramMap["rx_hw"] = ValueNotifier<dynamic>("00080000");
      await tester.pumpWidget(inApp(const SingleChildScrollView(child: UbloxCard())));
      await tester.pump();
      expect(find.byKey(const ValueKey("exp_ublox_off")), findsOneWidget);
      expect(find.text("5 Hz"), findsNothing);
      expect(find.text("Save to flash"), findsNothing);
      await setExpSwitch(app.prefService, "exp_on", true);
      await setExpSwitch(app.prefService, "exp_ublox", true);
      await tester.pump();
      expect(find.byKey(const ValueKey("exp_ublox_off")), findsNothing);
      expect(find.text("Save to flash"), findsOneWidget);
      await tester.pumpWidget(const SizedBox());
    });
  });
}
