// Receiver sources (Dec 2026): Bluetooth, and USB serial / Network (TCP) as beta, through the
// real picker, checklist and connect() over the fake Java side.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/ui_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const srcKeys = ["source", "target_bdaddr", "usb_device_name", "usb_vendor_id", "usb_product_id", "usb_product_name", "usb_baud", "tcp_host", "tcp_port"];

void main() {
  group('pure rules', () {
    test('tcpError: host and port as the service accepts them', () {
      expect(tcpError("192.168.4.1", "10110"), isNull);
      expect(tcpError("gnss.local", "2101"), isNull);
      expect(tcpError("fe80::1", "2101"), isNull, reason: "an IPv6 literal");
      expect(tcpError("", "2101"), isNotNull);
      expect(tcpError("host:2101", "2101"), isNotNull, reason: "the port goes in its own field");
      expect(tcpError("http://x", "80"), isNotNull);
      expect(tcpError("a b", "80"), isNotNull);
      expect(tcpError("x", "0"), isNotNull);
      expect(tcpError("x", "65536"), isNotNull);
      expect(tcpError("x", "port"), isNotNull);
    });
    test('findUsbDevice: same vendor/product (the name picks between two), else the name, else the only one when nothing is named', () {
      final a = {"name": "/dev/bus/usb/001/004", "vendor_id": 5446, "product_id": 425};
      final b = {"name": "/dev/bus/usb/001/009", "vendor_id": 4292, "product_id": 60000};
      expect(findUsbDevice([a, b], {"usb_device_name": "/dev/bus/usb/001/009"}), b);
      expect(findUsbDevice([a, b], {"usb_device_name": "/dev/bus/usb/001/002", "usb_vendor_id": "0x1546", "usb_product_id": "425"}), a);
      expect(findUsbDevice([a, b], {"usb_device_name": "/x", "usb_vendor_id": "1", "usb_product_id": "2"}), isNull);
      expect(findUsbDevice([b], {"usb_device_name": "/x"}), isNull); // a named receiver is not "whatever is attached"
      expect(findUsbDevice([b], {}), b);
      final a2 = {"name": "/dev/bus/usb/001/011", "vendor_id": 5446, "product_id": 425};
      expect(findUsbDevice([a, a2], {"usb_device_name": "/dev/bus/usb/001/011", "usb_vendor_id": "5446", "usb_product_id": "425"}), a2);
      expect(findUsbDevice([], {"usb_device_name": "/x"}), isNull);
      expect(findUsbDevice([{"name": null, "vendor_id": "junk"}, a], {"usb_vendor_id": "junk", "usb_product_id": ""}), isNull);
    });
    test('sourceOf: unknown or missing is Bluetooth', () {
      expect(sourceOf(null), "bt");
      expect(sourceOf("i2c"), "bt");
      expect(sourceOf("serial"), "serial"); // WP16
      expect(sourceOf(3), "bt");
      expect(sourceOf("usb"), "usb");
      expect(sourceOf("tcp"), "tcp");
    });
    test('streamName and sourceArgs', () {
      expect(streamName("tcp", {"tcp_host": " 10.0.0.2 ", "tcp_port": "5017"}), "10.0.0.2:5017");
      expect(streamName("tcp", {"tcp_host": "10.0.0.2", "tcp_port": ""}), "");
      expect(streamName("usb", {}), "");
      expect(streamName("usb", {"usb_device_name": "/dev/bus/usb/001/002"}), "USB receiver");
      expect(streamName("usb", {"usb_device_name": "/dev/bus/usb/001/002", "usb_product_name": "u-blox GNSS receiver"}),
          "u-blox GNSS receiver");
      expect(sourceArgs("bt", {"tcp_host": "x"}), {"source": "bt"});
      expect(sourceArgs("tcp", {"tcp_host": "10.0.0.2", "tcp_port": "5017"}),
          {"source": "tcp", "tcp_host": "10.0.0.2", "tcp_port": "5017"});
      final u = sourceArgs("usb", {"usb_device_name": "d", "usb_vendor_id": "5446", "usb_product_id": "425"});
      expect(u["usb_baud"], "$defaultUsbBaud", reason: "no baud chosen: the default");
      expect(u["source"], "usb");
      expect(betaSources, {"usb", "tcp", "serial"});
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
    await initPrefs({...expAllOn, ...prefs}); // these tests are of the experimental features themselves (WP13)
    for (final k in srcKeys) {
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

  testWidgets('Bluetooth off: a network receiver is set up, needs no Bluetooth, and connect sends its address',
      (tester) async {
    await start();
    tall(tester);
    fp.bluetoothOn = false;
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    expect(connectState.value, ConnectState.PendingRequirements);
    await tester.tap(find.text("Use USB or network"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("Network"));
    await tester.pumpAndSettle();
    expect(find.textContaining("Beta: new in this version"), findsOneWidget);
    await tester.enterText(find.widgetWithText(TextField, "Address"), "192.168.4.1:10110");
    await tester.enterText(find.widgetWithText(TextField, "Port"), "10110");
    await tester.tap(find.text("Use this receiver"));
    await tester.pumpAndSettle();
    expect(find.text("Enter the address without a port or path"), findsOneWidget, reason: "refused, the sheet stays");
    await tester.enterText(find.widgetWithText(TextField, "Address"), "192.168.4.1");
    await tester.tap(find.text("Use this receiver"));
    await tester.pumpAndSettle();
    expect(app.prefService.get<String>("source"), "tcp");
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "Bluetooth stays off: ${checklist.value.map((r) => r.title)}");
    expect(checklist.value.any((r) => r.id == CheckId.bluetooth), isFalse);
    expect(find.textContaining("Connect to 192.168.4.1:10110"), findsOneWidget);
    await tester.tap(find.textContaining("Connect to 192.168.4.1:10110"));
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.lastConnectArgs?["source"], "tcp");
    expect(fp.lastConnectArgs?["tcp_host"], "192.168.4.1");
    expect(fp.lastConnectArgs?["tcp_port"], "10110");
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('USB: a device without permission asks Android first, then is saved with the baud rate',
      (tester) async {
    await start();
    tall(tester);
    fp.usbDevices = [
      {"name": "/dev/bus/usb/001/004", "vendor_id": 5446, "product_id": 425, "product_name": "u-blox GNSS receiver",
        "has_permission": false, "cdc": true},
    ];
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    await tester.tap(find.text("Choose"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("USB"));
    await tester.pumpAndSettle();
    await tester.tap(find.byType(DropdownButtonFormField<String>));
    await tester.pumpAndSettle();
    await tester.tap(find.text("115200").last);
    await tester.pumpAndSettle();
    await tester.tap(find.text("u-blox GNSS receiver"));
    await tester.pumpAndSettle();
    expect(fp.calls["request_usb_permission"], 1);
    expect(app.prefService.get<String>("source"), "usb");
    expect(app.prefService.get<String>("usb_baud"), "115200");
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    expect(find.textContaining("Connect to u-blox GNSS receiver"), findsOneWidget);
    await tester.tap(find.textContaining("Connect to u-blox GNSS receiver"));
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.lastConnectArgs?["source"], "usb");
    expect(fp.lastConnectArgs?["usb_device_name"], "/dev/bus/usb/001/004");
    expect(fp.lastConnectArgs?["usb_vendor_id"], "5446");
    expect(fp.lastConnectArgs?["usb_baud"], "115200");
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('USB: refused in Android\'s dialog, nothing is saved', (tester) async {
    await start();
    tall(tester);
    fp.usbAllow = false;
    fp.usbDevices = [
      {"name": "/dev/bus/usb/001/004", "vendor_id": 4292, "product_id": 60000, "product_name": null,
        "has_permission": false, "cdc": false},
    ];
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    await tester.tap(find.text("Choose"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("USB"));
    await tester.pumpAndSettle();
    expect(find.textContaining("not a standard CDC device"), findsOneWidget);
    await tester.tap(find.text("USB device"));
    await tester.pumpAndSettle();
    expect(find.text("Android did not allow access to this device."), findsOneWidget);
    expect(app.prefService.get<String>("source"), isNull);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('USB: unplugged or refused at Connect: the service is not started, the status says why', (tester) async {
    await start({"source": "usb", "usb_device_name": "/dev/bus/usb/001/004", "usb_vendor_id": "5446", "usb_product_id": "425",
      "usb_product_name": "u-blox GNSS receiver"});
    tall(tester);
    fp.usbDevices = [];
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    await tester.tap(find.textContaining("Connect to u-blox GNSS receiver"));
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.connectCalls, 0);
    expect(connectStatus.value, contains("not plugged in"));
    fp.usbDevices = [
      {"name": "/dev/bus/usb/001/007", "vendor_id": 5446, "product_id": 425, "has_permission": false, "cdc": true},
    ];
    fp.usbAllow = false;
    await tick(tester);
    await tester.tap(find.textContaining("Connect to u-blox GNSS receiver"));
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.connectCalls, 0);
    expect(connectStatus.value, contains("did not allow"));
    fp.usbAllow = true;
    await tick(tester);
    await tester.tap(find.textContaining("Connect to u-blox GNSS receiver"));
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.connectCalls, 1);
    expect(fp.lastConnectArgs?["usb_device_name"], "/dev/bus/usb/001/007", reason: "the replugged device's new name");
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('choosing a Bluetooth receiver again switches the source back', (tester) async {
    await start({"source": "tcp", "tcp_host": "10.0.0.2", "tcp_port": "5017"});
    tall(tester);
    fp.bdMap = {"00:11:22:33:44:55": "Garmin GLO 2"};
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    expect(find.textContaining("Connect to 10.0.0.2:5017"), findsOneWidget);
    await tester.tap(find.text("Change"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("Bluetooth"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("Garmin GLO 2"));
    await tester.pumpAndSettle();
    expect(app.prefService.get<String>("source"), "bt");
    await tick(tester);
    expect(find.textContaining("Connect to Garmin GLO 2"), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
  });
}
