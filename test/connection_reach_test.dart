// Connection reach (Dec 2026, WP8): reconnect interval / give-up, open an app after connecting,
// the DEMO replay, the Bluetooth LE scan and the USB chip / port choice - pure rules, then the
// real picker, checklist, connect() and screens over the fake Java side.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/ui_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const keys = [
  "source", "target_bdaddr", "usb_device_name", "usb_vendor_id", "usb_product_id", "usb_product_name", "usb_baud",
  "usb_port", "tcp_host", "tcp_port", "demo_uri", "demo_name", "demo_mock", "ble_scan_addr", "ble_scan_name",
  "open_app", "open_app_label", "reconnect_interval_secs", "reconnect_max_tries",
];

void main() {
  group('pure rules', () {
    test('reconnect interval and give-up: only the offered values, else today\'s 15 s / never', () {
      expect(reconnectSecsOf(null), 15);
      expect(reconnectSecsOf(5), 5);
      expect(reconnectSecsOf("60"), 60);
      for (final bad in [0, 7, -15, "x", 3600, 15.5]) {
        expect(reconnectSecsOf(bad), 15, reason: "$bad");
      }
      expect(giveUpOf(null), 0);
      expect(giveUpOf(10), 10);
      expect(giveUpOf(11), 0);
      expect(giveUpOf("abc"), 0);
      expect(reconnectLostText(30), "Link lost. Trying again every 30 seconds.");
      expect(reconnectSubtitle(5, 0), contains("every 5 seconds until you disconnect"));
      expect(reconnectSubtitle(60, 3), contains("gives up after 3 tries"));
      expect(giveUpLabel(0), "Never");
    });

    test('DEMO: named DEMO everywhere, the bundled track by default, not sent unless turned on', () {
      expect(sourceOf("demo"), "demo");
      expect(sourceIds.contains("demo"), isFalse, reason: "not a tab beside the real sources");
      expect(demoName(null, null), "DEMO replay (bundled track)");
      expect(demoName("content://x/y", "drive.nmea"), "DEMO replay (drive.nmea)");
      expect(demoName("content://x/y", ""), "DEMO replay (a file you chose)");
      expect(streamName("demo", {}), startsWith("DEMO"));
      expect(sourceArgs("demo", {}), {"source": "demo", "demo_uri": "", "demo_mock": false});
      expect(sourceArgs("demo", {"demo_mock": "true"})["demo_mock"], false, reason: "only a real true turns it on");
      expect(sourceArgs("demo", {"demo_mock": true})["demo_mock"], true);
      expect(connectingAdvice("demo"), contains("DEMO"));
      expect(demoSessionOf("bt", true), "");
      expect(demoSessionOf("demo", null), "local");
      expect(demoSessionOf("demo", true), "sent");
      expect(demoBannerText("local"), startsWith("DEMO"));
      expect(demoBannerText("sent"), contains("SENT"));
    });

    test('DEMO send state: shown here only is its own state, not a fault', () {
      final now = 1000000;
      expect(sendState({"mock_demo_not_sent": true, "mock_location_set_ts": 0}, now).$1, SendState.demoLocal);
      expect(sendState({"status": "Invalid", "mock_demo_not_sent": true}, now).$1, SendState.noFix);
      expect(sendState({"mock_location_set_ts": 0}, now).$1, SendState.notSent, reason: "a real receiver not taken stays a fault");
      expect(sendStateTitle(SendState.demoLocal), startsWith("DEMO"));
      expect(sendStateDetail(SendState.demoLocal, 0), contains("Settings > DEMO replay"));
      expect(mockStatusFor({"mock_demo_not_sent": true, "mock_location_set_ts": 0}, now), startsWith("DEMO"));
    });

    test('BLE scan result: named likely receivers not already paired, UART service first, strongest first', () {
      final r = {
        "devices": [
          {"addr": "A1", "name": "Some Speaker", "nus": false, "rssi": -40}, // not a receiver
          {"addr": "A2", "name": "GNSS 200", "nus": false, "rssi": -70},
          {"addr": "A3", "name": "QSTARZ BL-818", "nus": true, "rssi": -80},
          {"addr": "A4", "name": "Thing", "nus": true, "rssi": -60}, // unknown name but a UART service
          {"addr": "A5", "name": "GNSS paired", "nus": true, "rssi": -30}, // already in the paired list
          {"addr": "A6", "name": "  ", "nus": true, "rssi": -30},
          {"addr": 7, "name": "GPS"},
          "junk",
        ],
      };
      final (l, p) = bleScanResult(r, {"A5"});
      expect(l.map((d) => d.addr).toList(), ["A4", "A3", "A2"]);
      expect(p, isNull);
      expect(bleScanResult({"devices": [], "problem": "Bluetooth is off."}, {}).$2, "Bluetooth is off.");
      expect(bleScanResult(null, {}).$1, isEmpty);
      expect(bleScanResult({"devices": "x"}, {}).$1, isEmpty);
    });

    test('USB line: the chip by name and the port count', () {
      expect(usbDeviceSubtitle({"chip": "cdc", "ports": 1}), "USB serial (standard CDC)");
      expect(usbDeviceSubtitle({"chip": "ftdi", "ports": 1}), "USB serial (FTDI)");
      expect(usbDeviceSubtitle({"chip": "cp210x", "ports": 2}), "USB serial (Silicon Labs CP210x), 2 ports");
      expect(usbDeviceSubtitle({"chip": "ch34x", "ports": 1}), contains("CH340"));
      expect(usbDeviceSubtitle({"chip": "pl2303", "ports": 1}), contains("PL2303"));
      expect(usbDeviceSubtitle({"chip": "generic", "ports": 1}), contains("may not work"));
      expect(usbDeviceSubtitle({"chip": "generic", "ports": 0}), contains("can drive"));
      expect(usbDeviceSubtitle({"cdc": true}), "USB serial (standard CDC)", reason: "an older service without chip");
      final a = sourceArgs("usb", {"usb_device_name": "d", "usb_port": "1"});
      expect(a["usb_port"], "1");
      expect(sourceArgs("usb", {"usb_device_name": "d"})["usb_port"], "0");
    });
  });

  late FakePlatform fp;
  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    granted_perm = false;
    mockStatusReset();
    demoSession.value = "";
    connectSelectedDevice.value = loadingSelectedDevice;
    sessionReceiverName.value = "";
    sessionSeen = false;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({...expAllOn, ...prefs}); // these tests are of the experimental features themselves (WP13)
    for (final k in keys) {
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

  Future<void> tick(WidgetTester tester) async {
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  testWidgets('DEMO: chosen in the picker, needs no receiver and no mock setting, connects as DEMO, shown as DEMO',
      (tester) async {
    await start();
    tall(tester);
    fp.mockApp = false; // not the mock location app: a DEMO shown here only does not need it
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    await tester.tap(find.text("Choose"));
    await tester.pumpAndSettle();
    await tester.scrollUntilVisible(find.text("Try a DEMO (no receiver)"), 200, scrollable: find.byType(Scrollable).last);
    await tester.tap(find.text("Try a DEMO (no receiver)"));
    await tester.pumpAndSettle();
    expect(app.prefService.get<String>("source"), "demo");
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "${checklist.value.map((r) => r.title)}");
    expect(checklist.value.any((r) => r.id == CheckId.mock), isFalse, reason: "${checklist.value.map((r) => "${r.id} ${r.mark} ${r.title}")}");
    await tester.tap(find.textContaining("Connect to DEMO replay (bundled track)"));
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.lastConnectArgs?["source"], "demo");
    expect(fp.lastConnectArgs?["demo_uri"], "");
    expect(fp.lastConnectArgs?["demo_mock"], false);
    expect(demoSession.value, "local");
    // the service reports the link up and a fix it did not send
    fp.connecting = false;
    fp.btConnected = true;
    await tick(tester);
    final sub = initEventChannels(); // as HomeScreen does
    addTearDown(sub.cancel);
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.send({"lat": 51.47, "lon": -0.001, "mock_location_set_ts": 0, "mock_demo_not_sent": true});
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(sendStateNotifier.value.$1, SendState.demoLocal, reason: "at $now");
    await tester.pumpWidget(inApp(const SingleChildScrollView(child: SendStatusBlock())));
    await tester.pump();
    expect(find.text("DEMO - positions from a recorded file, shown here only"), findsOneWidget);
    expect(find.text("DEMO - shown here only, nothing is sent"), findsOneWidget);
    fp.btConnected = false;
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('DEMO with sending turned on: the mock location setting is needed again', (tester) async {
    await start({"source": "demo", "demo_mock": true});
    tall(tester);
    fp.mockApp = false;
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    expect(connectState.value, ConnectState.PendingRequirements);
    expect(checklist.value.any((r) => r.id == CheckId.mock && r.mark == CheckMark.todo), isTrue);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('DEMO settings: sending to other apps asks first; Cancel keeps it off', (tester) async {
    await start();
    tall(tester);
    await tester.pumpWidget(inApp(const SingleChildScrollView(child: DemoSettings())));
    await tester.pump();
    expect(find.textContaining("Off: the DEMO is shown in Bluetooth GNSS only."), findsOneWidget);
    await tester.tap(find.byType(Switch));
    await tester.pumpAndSettle();
    expect(find.text(demoMockWarning), findsOneWidget);
    await tester.tap(find.text("Cancel"));
    await tester.pumpAndSettle();
    expect(app.prefService.get<Object>("demo_mock"), isNot(true));
    await tester.tap(find.byType(Switch));
    await tester.pumpAndSettle();
    await tester.tap(find.text("Send them"));
    await tester.pumpAndSettle();
    expect(app.prefService.get<Object>("demo_mock"), true);
    expect(find.textContaining("On: other apps get the recorded positions"), findsOneWidget);
    // a file of the person's own
    fp.demoPick = {"uri": "content://docs/drive.nmea", "name": "drive.nmea"};
    await tester.tap(find.text("Change"));
    await tester.pumpAndSettle();
    await tester.tap(find.textContaining("An NMEA file on this device"));
    await tester.pumpAndSettle();
    expect(app.prefService.get<String>("demo_uri"), "content://docs/drive.nmea");
    expect(find.textContaining("DEMO replay (drive.nmea)"), findsOneWidget);
    // cancelled picker: unchanged
    fp.demoPick = null;
    await tester.tap(find.text("Change"));
    await tester.pumpAndSettle();
    await tester.tap(find.textContaining("An NMEA file on this device"));
    await tester.pumpAndSettle();
    expect(app.prefService.get<String>("demo_uri"), "content://docs/drive.nmea");
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('BLE scan: a receiver that is not paired is chosen, checked and connected as Bluetooth LE', (tester) async {
    await start();
    tall(tester);
    fp.bdMap = {"00:11:22:33:44:55": "SIM GNSS"};
    fp.bleScanAnswer = {
      "devices": [
        {"addr": "C0:FF:EE:00:00:01", "name": "GNSS LE 1", "nus": true, "rssi": -60},
        {"addr": "C0:FF:EE:00:00:02", "name": "Headphones", "nus": false, "rssi": -40},
      ],
    };
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    await tester.tap(find.text("Choose"));
    await tester.pumpAndSettle();
    await tester.scrollUntilVisible(find.text("Scan for Bluetooth LE receivers"), 200, scrollable: find.byType(Scrollable).last);
    await tester.tap(find.text("Scan for Bluetooth LE receivers"));
    await tester.pumpAndSettle();
    expect(find.text("Headphones"), findsNothing);
    await tester.scrollUntilVisible(find.text("GNSS LE 1"), 200, scrollable: find.byType(Scrollable).last);
    await tester.tap(find.text("GNSS LE 1"));
    await tester.pumpAndSettle();
    expect(app.prefService.get<String>("target_bdaddr"), "C0:FF:EE:00:00:01");
    expect(app.prefService.get<String>("source"), "bt");
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "${checklist.value.map((r) => "${r.title} ${r.detail}")}");
    expect(find.textContaining("Connect to GNSS LE 1"), findsOneWidget);
    await tester.tap(find.textContaining("Connect to GNSS LE 1"));
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.lastConnectArgs?["bt_le"], true);
    expect(fp.lastConnectArgs?["bt_name"], "GNSS LE 1");
    expect(fp.lastConnectArgs?["bdaddr"], "C0:FF:EE:00:00:01");
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('BLE scan: the problem is said plainly, a paired receiver connects as before', (tester) async {
    await start({"target_bdaddr": "00:11:22:33:44:55", "ble_scan_addr": "C0:FF:EE:00:00:01", "ble_scan_name": "GNSS LE 1"});
    tall(tester);
    fp.bdMap = {"00:11:22:33:44:55": "SIM GNSS"};
    fp.bleScanAnswer = {"devices": <Object?>[], "problem": "Allow Nearby devices for Bluetooth GNSS to scan."};
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    await tester.tap(find.text("Change").first);
    await tester.pumpAndSettle();
    await tester.scrollUntilVisible(find.text("Scan for Bluetooth LE receivers"), 200, scrollable: find.byType(Scrollable).last);
    await tester.tap(find.text("Scan for Bluetooth LE receivers"));
    await tester.pumpAndSettle();
    expect(find.text("Allow Nearby devices for Bluetooth GNSS to scan."), findsOneWidget);
    Navigator.of(tester.element(find.text("Scan for Bluetooth LE receivers"))).pop();
    await tester.pumpAndSettle();
    await tester.tap(find.textContaining("Connect to SIM GNSS"));
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.lastConnectArgs?["bt_le"], false, reason: "a paired receiver: Android decides the transport as before");
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('USB: a device with two ports asks which one; the port goes to the service', (tester) async {
    await start();
    tall(tester);
    fp.usbDevices = [
      {"name": "/dev/bus/usb/001/004", "vendor_id": 4292, "product_id": 60016, "product_name": "Dual GNSS",
        "has_permission": true, "cdc": false, "chip": "cp210x", "ports": 2},
    ];
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    await tester.tap(find.text("Choose"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("USB"));
    await tester.pumpAndSettle();
    expect(find.text("USB serial (Silicon Labs CP210x), 2 ports"), findsOneWidget);
    await tester.tap(find.text("Dual GNSS"));
    await tester.pumpAndSettle();
    expect(find.text("Which port sends the NMEA data?"), findsOneWidget);
    await tester.tap(find.text("Port 2"));
    await tester.pumpAndSettle();
    expect(app.prefService.get<String>("usb_port"), "1");
    await tick(tester);
    await tester.tap(find.textContaining("Connect to Dual GNSS"));
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.lastConnectArgs?["usb_port"], "1");
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('USB: dismissing the port question saves nothing', (tester) async {
    await start();
    tall(tester);
    fp.usbDevices = [
      {"name": "/dev/bus/usb/001/004", "vendor_id": 1027, "product_id": 24592, "product_name": "FT2232",
        "has_permission": true, "cdc": false, "chip": "ftdi", "ports": 2},
    ];
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    await tester.tap(find.text("Choose"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("USB"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("FT2232"));
    await tester.pumpAndSettle();
    await tester.tapAt(const Offset(5, 5)); // outside the dialog
    await tester.pumpAndSettle();
    expect(app.prefService.get<String>("source"), isNull);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('reconnect: the interval and give-up go to the service and the waiting text follows them', (tester) async {
    await start({"target_bdaddr": "00:11:22:33:44:55", "reconnect": true, "reconnect_interval_secs": 30,
      "reconnect_max_tries": 10, "open_app": "net.osmand"});
    tall(tester);
    fp.bdMap = {"00:11:22:33:44:55": "SIM GNSS"};
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    await tester.tap(find.textContaining("Connect to SIM GNSS"));
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.lastConnectArgs?["reconnect_interval_secs"], 30);
    expect(fp.lastConnectArgs?["reconnect_max_tries"], 10);
    expect(fp.lastConnectArgs?["open_app"], "net.osmand");
    fp.connecting = false;
    fp.autoReconnecting = true;
    await tick(tester);
    expect(connectStatus.value, "Link lost. Trying again every 30 seconds.");
    expect(find.text("Link lost. Trying again every 30 seconds."), findsOneWidget);
    fp.autoReconnecting = false;
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('reconnect: without the new settings everything is as before (15 s, never give up, no app)', (tester) async {
    await start({"target_bdaddr": "00:11:22:33:44:55"});
    await app.prefService.remove("reconnect_interval_secs");
    await app.prefService.remove("reconnect_max_tries");
    tall(tester);
    fp.bdMap = {"00:11:22:33:44:55": "SIM GNSS"};
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    await tester.tap(find.textContaining("Connect to SIM GNSS"));
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.lastConnectArgs?["reconnect_interval_secs"], 15);
    expect(fp.lastConnectArgs?["reconnect_max_tries"], 0);
    expect(fp.lastConnectArgs?.containsKey("open_app"), isFalse);
    fp.connecting = false;
    fp.autoReconnecting = true;
    await tick(tester);
    expect(connectStatus.value, "Link lost. Trying again every 15 seconds.");
    fp.autoReconnecting = false;
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('settings: the reconnect subtitle follows the choices; an app is chosen from the launchable ones',
      (tester) async {
    await start({"reconnect_interval_secs": 5, "reconnect_max_tries": 0});
    tall(tester);
    fp.launchableApps = [
      {"package": "net.osmand", "label": "OsmAnd"},
      {"package": "com.google.android.apps.maps", "label": "Maps"},
    ];
    await tester.pumpWidget(inApp(const SingleChildScrollView(child: ReachSettings())));
    await tester.pump();
    expect(find.text("Tries again every 5 seconds until you disconnect"), findsOneWidget);
    await app.prefService.set("reconnect_max_tries", 3);
    await tester.pump();
    expect(find.text("Tries again every 5 seconds, gives up after 3 tries in a row"), findsOneWidget);
    await tester.tap(find.text("Choose"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("OsmAnd"));
    await tester.pumpAndSettle();
    expect(app.prefService.get<String>("open_app"), "net.osmand");
    expect(find.textContaining("OsmAnd. Opened once"), findsOneWidget);
    await tester.tap(find.text("Choose"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("None"));
    await tester.pumpAndSettle();
    expect(app.prefService.get<String>("open_app"), "");
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('DEMO banner only while connected', (tester) async {
    await start();
    demoSession.value = "sent";
    isBtConnected.value = false;
    await tester.pumpWidget(inApp(const DemoBanner()));
    expect(find.textContaining("DEMO"), findsNothing);
    isBtConnected.value = true;
    await tester.pump();
    expect(find.text("DEMO - positions from a recorded file, SENT to other apps"), findsOneWidget);
    isBtConnected.value = false;
    demoSession.value = "";
    await tester.pumpWidget(const SizedBox());
  });
}
