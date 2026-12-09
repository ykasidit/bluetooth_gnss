// WP16 (Dec 2026), all behind the experimental gate: device serial ports as a receiver source,
// RaceBox receivers, u-blox receivers without NMEA (the service's counts-only pvt_off event) and
// corrections from a USB serial radio. Pure rules against the service's own (Java sources read
// here), then the picker, Settings, Connect and the status block over the fake Java side. The
// service side is test_serial_port / test_binary_position / test_usb_radio.
import 'dart:async';
import 'dart:io';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/experimental.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/receiver_picker.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
import 'package:bluetooth_gnss/usb_radio_logic.dart';
import 'package:bluetooth_gnss/usb_radio_settings.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const _java = "android/app/src/main/java/com/clearevo/libbluetooth_gnss_service";
const _keys = [
  "source", "target_bdaddr", "serial_path", "serial_baud", "usb_device_name", "usb_vendor_id", "usb_product_id", "usb_product_name",
  ...radioPrefKeys, "ble_scan_addr", "ble_scan_name",
];

void main() {
  group('pure rules', () {
    test('a serial port path is taken by the same rule as the service (Java serial_port.path_ok)', () {
      const good = ["/dev/ttyS0", "/dev/ttyS1", "/dev/ttyUSB0", "/dev/ttyMT1", "/dev/ttyHS0", "/dev/ttyACM0", "/dev/tty_gps", "/dev/ttyAMA-0.1"];
      const bad = [
        "", "/dev/tty", "/dev/ttyS0;x", "/dev/ttyS0\$x", "/dev/ttyS0 x", "/dev/../dev/ttyS0", "/dev/tty..", "/dev/ttyS0/x",
        "/dev/sda", "/sdcard/ttyS0", "dev/ttyS0", "/dev/ttyé", "/dev/ttyS0\n",
      ];
      for (final p in good) {
        expect(serialPathOk(p), isTrue, reason: p);
      }
      for (final p in bad) {
        expect(serialPathOk(p), isFalse, reason: p);
      }
      expect(serialPathOk("/dev/tty${"a" * 56}"), isTrue, reason: "64 characters");
      expect(serialPathOk("/dev/tty${"a" * 57}"), isFalse, reason: "65 characters");
      // the Java rule's own words: letters, digits, _ - . after /dev/, at most 64, no ".."
      final j = File("$_java/serial_port.java").readAsStringSync();
      expect(j, contains('p.length() > 64'));
      expect(j, contains("c == '_' || c == '-' || c == '.'"));
    });

    test('the speeds offered are the service\'s list', () {
      final j = File("$_java/serial_port.java").readAsStringSync();
      final m = RegExp(r'BAUDS = Collections\.unmodifiableList\(Arrays\.asList\(([0-9, ]+)\)\)').firstMatch(j)!;
      expect(serialBauds, m.group(1)!.split(",").map((s) => int.parse(s.trim())).toList());
      expect(serialBauds.contains(defaultSerialBaud), isTrue);
    });

    test('serial source: args, name, advice and the experimental feature', () {
      final p = {"serial_path": " /dev/ttyS1 ", "serial_baud": ""};
      expect(sourceArgs("serial", p), {"source": "serial", "serial_path": "/dev/ttyS1", "serial_baud": "9600"});
      expect(streamName("serial", p), "/dev/ttyS1");
      expect(streamName("serial", {"serial_path": "/dev/ttyS1;reboot"}), "", reason: "not a usable choice");
      expect(streamName("serial", const {}), "");
      expect(connectingAdvice("serial"), contains("serial port"));
      expect(expFeatureOfSource("serial"), "serial_port");
      expect(sourceOf("serial"), "serial");
      final java = File("$_java/experimental.java").readAsStringSync();
      expect(java, contains("SOURCE_SERIAL.equals(source)"));
      expect(File("$_java/bluetooth_gnss_service.java").readAsStringSync(), contains('SOURCE_SERIAL = "serial"'));
    });

    test('a RaceBox is found by name, as the service does; it needs its own feature', () {
      expect(isRaceBoxName("RaceBox Mini 1234567890"), isTrue);
      expect(isRaceBoxName("  racebox micro"), isTrue);
      expect(isRaceBoxName("RACEBOX"), isTrue);
      expect(isRaceBoxName("Garmin GLO 2"), isFalse);
      expect(isRaceBoxName("My RaceBox"), isFalse, reason: "the advertised name starts with it");
      expect(isRaceBoxName(""), isFalse);
      final j = File("$_java/pvt_rules.java").readAsStringSync();
      expect(j, contains('startsWith("racebox")'));
      bool all(String id) => true;
      bool none(String id) => false;
      bool bleOnly(String id) => id == "ble";
      expect(expOffForBt(name: "RaceBox Mini 1", ble: true, allowed: none), "ble", reason: "the link first");
      expect(expOffForBt(name: "RaceBox Mini 1", ble: true, allowed: bleOnly), "racebox");
      expect(expOffForBt(name: "RaceBox Mini 1", ble: true, allowed: all), isNull);
      expect(expOffForBt(name: "Garmin GLO 2", ble: false, allowed: none), isNull, reason: "Bluetooth Classic is not experimental");
    });

    test('USB radio: args only when chosen, never the receiver\'s own device', () {
      Object? Function(String) g(Map<String, Object?> m) => (k) => m[k];
      expect(corrArgs(g(const {})), isEmpty, reason: "NTRIP as before");
      expect(corrArgs(g({corrSrcKey: "ntrip", radioNameKey: "/dev/bus/usb/001/005"})), isEmpty);
      final chosen = {corrSrcKey: corrSrcRadio, radioNameKey: "/dev/bus/usb/001/005", radioVidKey: "1027", radioPidKey: "24577", radioProductKey: "Radio"};
      expect(corrArgs(g(chosen)), {
        corrSrcKey: corrSrcRadio, radioNameKey: "/dev/bus/usb/001/005", radioVidKey: "1027", radioPidKey: "24577",
        radioBaudKey: "$defaultRadioBaud", radioPortKey: "0",
      });
      expect(radioChosen(g(chosen)), isTrue);
      expect(radioChosen(g({corrSrcKey: corrSrcRadio})), isFalse, reason: "no device named");
      final devs = [
        {"name": "/dev/bus/usb/001/004", "vendor_id": 1027, "product_id": 24577, "has_permission": true}, // the receiver
        {"name": "/dev/bus/usb/001/005", "vendor_id": 1027, "product_id": 24577, "has_permission": false}, // the radio, same chip
      ];
      expect(findRadioDevice(devs, g(chosen), "/dev/bus/usb/001/004")?["name"], "/dev/bus/usb/001/005");
      expect(findRadioDevice([devs.first], g(chosen), "/dev/bus/usb/001/004"), isNull, reason: "the receiver is never the radio");
      expect(findRadioDevice([devs.first], g({corrSrcKey: corrSrcRadio}), ""), isNull, reason: "never 'the only device'");
      expect(findRadioDevice(devs, g({corrSrcKey: corrSrcRadio, radioNameKey: "/dev/bus/usb/001/005"}), "")?["name"], "/dev/bus/usb/001/005");
      expect(radioLabel(g(chosen)), "Radio");
      expect(radioLabel(g(const {})), "");
      expect(radioSession({"corr_source": "usb_radio"}), isTrue);
      expect(radioSession(const {}), isFalse);
    });

    test('the radio\'s arg names and reasons are the service\'s, each with Japanese', () {
      final j = File("$_java/usb_radio.java").readAsStringSync();
      for (final (k, v) in [("ARG_SRC", corrSrcKey), ("SRC_USB_RADIO", corrSrcRadio), ("ARG_NAME", radioNameKey), ("ARG_VID", radioVidKey),
        ("ARG_PID", radioPidKey), ("ARG_BAUD", radioBaudKey), ("ARG_PORT", radioPortKey)]) {
        expect(j, contains('$k = "$v"'), reason: k);
      }
      final whys = [for (final m in RegExp(r'WHY_[A-Z_]+ = "((?:[^"\\]|\\.)*)"').allMatches(j)) m.group(1)!.replaceAll(r'\"', '"')];
      expect(whys.length, 7);
      expect(radioWhys, whys);
      for (final w in radioWhys) {
        expect(jaText.containsKey(w), isTrue, reason: w);
      }
    });

    test('a binary-only receiver whose feature is off is told how to turn it on', () {
      expect(pvtOffDetail("ubx_only"), contains('"u-blox receivers without NMEA"'));
      expect(pvtOffDetail("racebox"), contains('"RaceBox receivers"'));
      langActive.value = langJa;
      addTearDown(() => langActive.value = langEn);
      expect(pvtOffDetail("ubx_only"), contains("「NMEA を送らない u-blox 受信機」"));
    });

    test('PointPerfect is not built and says why', () {
      final f = expFeature("pointperfect")!;
      expect(f.built, isFalse);
      expect(f.why, contains("switched off PointPerfect over MQTT"));
      expect(expShown.contains(f), isFalse);
    });

    test('every new setting is masked or harmless; the device nodes are masked', () {
      final j = File("$_java/bluetooth_gnss_service.java").readAsStringSync();
      expect(j, contains('"usb_device_name", serial_port.ARG_PATH, usb_radio.ARG_NAME'));
    });
  });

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
    await initPrefs(prefs);
    for (final k in [...expPrefKeys, ..._keys]) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
    fp.bdMap = {};
  }

  Widget inApp(Widget child) =>
      PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: Scaffold(body: child)));
  void tall(WidgetTester tester) {
    tester.view.physicalSize = const Size(1000, 3000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  group('serial port source', () {
    testWidgets('off: the segment cannot be chosen and the picker says why', (tester) async {
      await start();
      tall(tester);
      await tester.pumpWidget(inApp(const ReceiverPicker()));
      await tester.pumpAndSettle();
      final seg = tester.widget<SegmentedButton<String>>(find.byType(SegmentedButton<String>));
      expect(seg.segments.firstWhere((s) => s.value == "serial").enabled, isFalse);
      expect(find.textContaining("Serial port receivers are experimental"), findsOneWidget);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('on: the ports are listed with whether apps may open them; a bad path is refused, a good one saved', (tester) async {
      await start(expAllOn);
      tall(tester);
      fp.serialPorts = [
        {"path": "/dev/ttyS1", "open_to_apps": false},
        {"path": "/dev/ttyMT2", "open_to_apps": true},
      ];
      String? picked;
      await tester.pumpWidget(inApp(Builder(
          builder: (context) => TextButton(onPressed: () async => picked = await pickReceiver(context), child: const Text("open")))));
      await tester.tap(find.text("open"));
      await tester.pumpAndSettle();
      await tester.tap(find.text("Serial port").first);
      await tester.pumpAndSettle();
      expect(find.widgetWithText(ListTile, "/dev/ttyS1"), findsOneWidget);
      expect(find.text("Not open to apps on this device"), findsOneWidget);
      expect(find.text("Apps may open it"), findsOneWidget);
      await tester.enterText(find.byKey(const ValueKey("serial_path")), "/dev/ttyS1;reboot");
      await tester.tap(find.byKey(const ValueKey("serial_use")));
      await tester.pumpAndSettle();
      expect(find.textContaining("Enter a port such as"), findsOneWidget);
      expect(app.prefService.get("serial_path"), isNull, reason: "nothing saved");
      await tester.tap(find.text("/dev/ttyMT2"));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const ValueKey("serial_use")));
      await tester.pumpAndSettle();
      expect(picked, "serial");
      expect(app.prefService.get("source"), "serial");
      expect(app.prefService.get("serial_path"), "/dev/ttyMT2");
      expect(app.prefService.get("serial_baud"), "9600");
      expect(fp.dlogTail.any((l) => l.contains("/dev/tty")), isFalse, reason: "the path is not in the trace");
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('Connect: off says why and starts nothing; on sends the path and speed', (tester) async {
      await start({"source": "serial", "serial_path": "/dev/ttyS1", "serial_baud": "115200"});
      tall(tester);
      await tester.pumpWidget(inApp(const ConnectScreen()));
      await checkConnectState();
      await tester.pump();
      await tester.tap(find.textContaining("Connect to /dev/ttyS1"));
      await tester.pump(const Duration(milliseconds: 300));
      expect(fp.connectCalls, 0);
      expect(connectStatus.value, expRefusalText("serial_port"));
      await tester.pumpWidget(const SizedBox());
      await start({"source": "serial", "serial_path": "/dev/ttyS1", "serial_baud": "115200", ...expAllOn});
      tall(tester);
      await tester.pumpWidget(inApp(const ConnectScreen()));
      await checkConnectState();
      await tester.pump();
      await tester.tap(find.textContaining("Connect to /dev/ttyS1"));
      await tester.pump(const Duration(milliseconds: 300));
      expect(fp.connectCalls, 1);
      expect(fp.lastConnectArgs?["source"], "serial");
      expect(fp.lastConnectArgs?["serial_path"], "/dev/ttyS1");
      expect(fp.lastConnectArgs?["serial_baud"], "115200");
      expect(fp.lastConnectArgs?.containsKey(corrSrcKey), isFalse, reason: "no radio chosen: NTRIP as before");
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('RaceBox', () {
    testWidgets('a paired or scanned RaceBox is greyed out while its feature is off, with the way to turn it on', (tester) async {
      await start({"exp_on": true, "exp_ble": true});
      tall(tester);
      fp.bdMap = {"C0:FF:EE:00:00:02": "RaceBox Mini 1234567890"};
      fp.bdType = {"C0:FF:EE:00:00:02": 2};
      fp.bleScanAnswer = {
        "devices": [
          {"addr": "C0:FF:EE:00:00:03", "name": "RaceBox Micro 9", "nus": true, "rssi": -60},
        ]
      };
      await tester.pumpWidget(inApp(const ReceiverPicker()));
      await tester.pumpAndSettle();
      final paired = tester.widget<ListTile>(find.widgetWithText(ListTile, "RaceBox Mini 1234567890"));
      expect(paired.enabled, isFalse);
      expect(paired.onTap, isNull);
      await tester.tap(find.text("Scan for Bluetooth LE receivers"));
      await tester.pumpAndSettle();
      final scanned = tester.widget<ListTile>(find.widgetWithText(ListTile, "RaceBox Micro 9"));
      expect(scanned.enabled, isFalse);
      expect(find.textContaining("RaceBox: experimental, turned off"), findsNWidgets(2));
      expect(await expOffFor("bt", "C0:FF:EE:00:00:02"), "racebox");
      await tester.pumpWidget(const SizedBox());
      await start({...expAllOn});
      fp.bdMap = {"C0:FF:EE:00:00:02": "RaceBox Mini 1234567890"};
      fp.bdType = {"C0:FF:EE:00:00:02": 2};
      tall(tester);
      await tester.pumpWidget(inApp(const ReceiverPicker()));
      await tester.pumpAndSettle();
      expect(tester.widget<ListTile>(find.widgetWithText(ListTile, "RaceBox Mini 1234567890")).enabled, isTrue);
      expect(await expOffFor("bt", "C0:FF:EE:00:00:02"), isNull);
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('binary position, feature off', () {
    testWidgets('the counts-only pvt_off event says which switch to turn on; it ages out like "no RMC"', (tester) async {
      await start({"target_bdaddr": "00:11:22:33:44:55"});
      tall(tester);
      final sub = initEventChannels();
      fp.btConnected = true;
      await tester.pumpWidget(inApp(const ConnectScreen()));
      await checkConnectState();
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      fp.send({"gga_only": true, "pvt_off": "ubx_only"});
      await tester.pump(const Duration(milliseconds: 100));
      expect(sendStateNotifier.value.$1, SendState.noRmc);
      expect(pvtOffFeature.value, "ubx_only");
      expect(find.text(pvtOffDetail("ubx_only")), findsOneWidget);
      expect(find.textContaining("Position data (GGA) arrives"), findsNothing);
      // a plain GGA-only receiver afterwards gets its own advice back
      fp.send({"GP_GGA_count": 3, "gga_only": true});
      await tester.pump(const Duration(milliseconds: 100));
      expect(pvtOffFeature.value, "");
      fp.send({"gga_only": true, "pvt_off": "ubx_only"});
      await tester.pump(const Duration(milliseconds: 100));
      mockStatusTick(DateTime.now().millisecondsSinceEpoch + 300000);
      await tester.pump();
      expect(sendStateNotifier.value.$1, SendState.waiting);
      expect(pvtOffFeature.value, "", reason: "no event for 5 minutes: the verdict is gone");
      fp.btConnected = false;
      isBtConnected.value = false;
      unawaited(sub.cancel());
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('USB serial radio', () {
    testWidgets('off: greyed out with the way to turn it on; on: the switch and the radio choice', (tester) async {
      await start();
      tall(tester);
      await tester.pumpWidget(inApp(const SingleChildScrollView(child: UsbRadioSettings())));
      await tester.pump();
      expect(tester.widget<ListTile>(find.byKey(const ValueKey("usb_radio_off"))).enabled, isFalse);
      expect(find.text(expOffHint), findsOneWidget);
      await tester.pumpWidget(const SizedBox());

      await start({...expAllOn, "source": "usb", "usb_device_name": "/dev/bus/usb/001/004"});
      tall(tester);
      fp.usbDevices = [
        {"name": "/dev/bus/usb/001/004", "vendor_id": 5446, "product_id": 425, "product_name": "u-blox GNSS receiver", "has_permission": true},
        {"name": "/dev/bus/usb/001/005", "vendor_id": 1027, "product_id": 24577, "product_name": "FT232R radio", "has_permission": false},
      ];
      await tester.pumpWidget(inApp(const SingleChildScrollView(child: UsbRadioSettings())));
      await tester.pump();
      expect(find.byKey(const ValueKey("usb_radio_choose")), findsNothing);
      await tester.tap(find.byKey(const ValueKey("usb_radio_on")));
      await tester.pumpAndSettle();
      expect(app.prefService.get(corrSrcKey), corrSrcRadio);
      expect(find.text("No radio chosen yet: corrections will not start"), findsOneWidget);
      await tester.tap(find.byKey(const ValueKey("usb_radio_choose")));
      await tester.pumpAndSettle();
      final rx = tester.widget<ListTile>(find.widgetWithText(ListTile, "u-blox GNSS receiver"));
      expect(rx.enabled, isFalse, reason: "the receiver cannot be its own radio");
      await tester.tap(find.text("FT232R radio"));
      await tester.pumpAndSettle();
      expect(fp.calls["request_usb_permission"], 1);
      expect(app.prefService.get(radioNameKey), "/dev/bus/usb/001/005");
      expect(app.prefService.get(radioVidKey), "1027");
      expect(find.text("FT232R radio"), findsOneWidget, reason: "the choice is named");
      expect(fp.dlogTail.any((l) => l.contains("/dev/bus")), isFalse);
      await tester.tap(find.byKey(const ValueKey("usb_radio_on")));
      await tester.pumpAndSettle();
      expect(app.prefService.get(corrSrcKey), "ntrip");
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('Connect sends the radio, asks Android again for a replugged radio, and never stops the receiver for it', (tester) async {
      final radio = {corrSrcKey: corrSrcRadio, radioNameKey: "/dev/bus/usb/001/005", radioVidKey: "1027", radioPidKey: "24577", radioProductKey: "FT232R radio"};
      await start({...expAllOn, "target_bdaddr": "00:11:22:33:44:55", ...radio});
      fp.bdMap = {"00:11:22:33:44:55": "Garmin GLO 2"};
      // replugged: a new bus name, no permission yet
      fp.usbDevices = [
        {"name": "/dev/bus/usb/001/009", "vendor_id": 1027, "product_id": 24577, "product_name": "FT232R radio", "has_permission": false},
      ];
      tall(tester);
      await tester.pumpWidget(inApp(const ConnectScreen()));
      await checkConnectState();
      await tester.pump();
      await tester.tap(find.textContaining("Connect to Garmin GLO 2"));
      await tester.pump(const Duration(milliseconds: 300));
      expect(fp.calls["request_usb_permission"], 1);
      expect(fp.connectCalls, 1);
      expect(fp.lastConnectArgs?[corrSrcKey], corrSrcRadio);
      expect(fp.lastConnectArgs?[radioNameKey], "/dev/bus/usb/001/009");
      await tester.pumpWidget(const SizedBox());

      // the radio is missing: the receiver still connects, the service says why
      await start({...expAllOn, "target_bdaddr": "00:11:22:33:44:55", ...radio});
      fp.bdMap = {"00:11:22:33:44:55": "Garmin GLO 2"};
      tall(tester);
      await tester.pumpWidget(inApp(const ConnectScreen()));
      await checkConnectState();
      await tester.pump();
      await tester.tap(find.textContaining("Connect to Garmin GLO 2"));
      await tester.pump(const Duration(milliseconds: 300));
      expect(fp.connectCalls, 1);
      expect(fp.calls["request_usb_permission"], isNull);
      expect(fp.lastConnectArgs?[corrSrcKey], corrSrcRadio, reason: "the service refuses it with a reason on screen");
      await tester.pumpWidget(const SizedBox());
    });

    test('the radio\'s reasons show in Japanese through trFrom', () {
      langActive.value = langJa;
      addTearDown(() => langActive.value = langEn);
      for (final w in radioWhys) {
        expect(trFrom(w), isNot(w), reason: w);
      }
      expect(usbDeviceSubtitle(const {"vendor_id": 1027, "product_id": 24577}), isNotEmpty);
    });

    // merge with WP14: the Corrections section showed the caster's rows (and caster advice)
    // over a session whose corrections come from the radio
    testWidgets('Corrections section: the radio\'s status, no caster rows; the stream summary and RTK check from the radio\'s RTCM', (tester) async {
      await start({...expAllOn, "use_ntrip": true, "disable_ntrip": false, "ntrip_host": "caster.example", "ntrip_port": "2101",
        "ntrip_mountpoint": "MP", corrSrcKey: corrSrcRadio, radioNameKey: "/dev/bus/usb/001/005", radioVidKey: "1027", radioProductKey: "FT232R radio"});
      tall(tester);
      fp.btConnected = true;
      fp.ntripConnected = true;
      // what the service's ntrip_status gives for a radio session: the shared stats, no caster keys
      fp.ntripStatusExtra = {
        "corr_source": corrSrcRadio,
        "bytes": 4096, "rate_bps": 200, "up_s": 30, "last_data_s": 0.5,
        "types": {"1077": 30, "1005": 1},
        "systems": {"GPS": {"bands": ["L1", "L2"], "msm": 7}},
      };
      addTearDown(() => ntripStatus.value = const {});
      await tester.pumpWidget(inApp(Builder(builder: (c) => ListView(children: connectedRows(c)))));
      await checkConnectState();
      await tester.pump();
      await tester.scrollUntilVisible(find.byType(CorrectionsSection), 300);
      await tester.pump();
      String corr() => find
          .descendant(of: find.byType(CorrectionsSection), matching: find.byType(Text))
          .evaluate()
          .map((e) => (e.widget as Text).data ?? '')
          .join('\n');
      final c = corr();
      for (final no in ["caster.example", "Caster", "Stream", "Profile", "MP"]) {
        expect(c.split('\n'), isNot(contains(no)), reason: "no caster row while the radio is the source: $no");
      }
      expect(c, isNot(contains("caster.example")));
      expect(c, contains("USB serial radio: FT232R radio"));
      expect(c, contains("Systems and bands in the stream"), reason: "the summary reads the shared RTCM stats");
      expect(c, contains("1077 GPS MSM7 x30"));

      // the radio goes quiet: the RTK check speaks of the radio, not a caster
      fp.ntripStatusExtra = {...fp.ntripStatusExtra, "last_data_s": 12.0};
      await checkConnectState();
      await tester.pump();
      expect(find.byKey(const ValueKey("rtk_hint_stale")), findsOneWidget);
      expect(find.textContaining("The radio sends nothing for"), findsOneWidget);
      expect(find.textContaining("caster"), findsNothing);

      // the radio unplugged: its reason, and radio advice
      fp.ntripConnected = false;
      fp.ntripReason = radioWhys[1];
      await checkConnectState();
      await tester.pump();
      expect(find.byKey(const ValueKey("rtk_hint_none")), findsOneWidget);
      expect(find.text("Check that the radio is plugged in and allowed, and that it receives the base."), findsOneWidget);
      expect(find.text(radioWhys[1]), findsWidgets);
      expect(find.textContaining("caster"), findsNothing);
      fp.btConnected = false;
      isBtConnected.value = false;
      await tester.pumpWidget(const SizedBox());
    });
  });
}
