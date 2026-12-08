// UX review round 5 (Dec 2026: what rounds 3-4 changed): one failing test per finding (UX5-n).
// Production code is not changed here.
import 'dart:async';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";
const srcKeys = ["source", "target_bdaddr", "usb_device_name", "usb_vendor_id", "usb_product_id", "usb_product_name", "usb_baud", "tcp_host", "tcp_port"];

void main() {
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
    for (final k in srcKeys) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
  }

  Widget inLook(Widget child) =>
      PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: Scaffold(body: child)));

  void size(WidgetTester tester, double w, double h) {
    tester.view.physicalSize = Size(w, h);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  Future<void> tick(WidgetTester tester) async {
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> done(WidgetTester tester, [StreamSubscription<dynamic>? sub]) async {
    fp.btConnected = false;
    fp.connecting = false;
    fp.autoReconnecting = false;
    isBtConnected.value = false;
    mapExternalDevPos.value = null;
    mapExternalDevPosOri.value = null;
    posBySys.value = const {};
    if (sub != null) {
      unawaited(sub.cancel()); // awaiting it hangs under the fake clock
    }
    await tester.pumpWidget(const SizedBox());
  }

  // The receiver chosen in the picker (receiver_picker.dart:217-219 saves name, vendor, product).
  const saved = {
    "usb_device_name": "/dev/bus/usb/001/004", "usb_vendor_id": "5446", "usb_product_id": "425",
    "usb_product_name": "u-blox GNSS receiver", "usb_baud": "115200",
  };

  // UX5-1a lib/ui_logic.dart:364 (findUsbDevice, last line). The saved receiver has a vendor
  // and product id; it is unplugged and one other USB device is attached (a hub's card reader,
  // a 4G stick, a keyboard). "Else the only device attached" takes it as the receiver. The
  // service's own rule (usb_serial_conn.find_device) takes the only device only when nothing
  // was named at all.
  test('UX5-1a USB: another device is not taken for the saved receiver because it is the only one attached', () {
    final d = findUsbDevice([
      {"name": "/dev/bus/usb/001/009", "vendor_id": 1423, "product_id": 25479, "product_name": "USB Storage", "has_permission": false},
    ], saved);
    expect(d, isNull,
        reason: "saved receiver 5446:425, attached only 1423:25479 '${d?["product_name"]}': it was returned as the receiver");
  });

  // UX5-1b lib/ui_logic.dart:350-354. Android's device name is the bus address
  // (/dev/bus/usb/001/004) and is handed out again: after the receiver is unplugged, the next
  // device plugged in can get the same name. The name is matched before the ids, so a device
  // with another vendor/product is taken although the saved ids say it is not the receiver.
  test('UX5-1b USB: a device that got the old bus name but has other ids is not the saved receiver', () {
    final d = findUsbDevice([
      {"name": "/dev/bus/usb/001/004", "vendor_id": 1423, "product_id": 25479, "product_name": "USB Storage", "has_permission": false},
      {"name": "/dev/bus/usb/001/005", "vendor_id": 5446, "product_id": 425, "product_name": "u-blox GNSS receiver", "has_permission": false},
    ], saved);
    expect(d?["product_name"], "u-blox GNSS receiver",
        reason: "saved 5446:425; the device now named /dev/bus/usb/001/004 is 1423:25479, and the receiver itself is attached as 001/005");
  });

  // UX5-1c lib/connect.dart:212-223 on top of 1a: Connect asks Android's permission for the
  // other device, saves its name as the receiver's and starts the service on it. Before round 3
  // the service found nothing and the session ended with "Could not reach ... Is it plugged in?".
  testWidgets('UX5-1c USB: Connect with the receiver unplugged does not ask permission for another device', (tester) async {
    await start({"source": "usb", ...saved});
    size(tester, 412, 3000);
    fp.usbDevices = [
      {"name": "/dev/bus/usb/001/009", "vendor_id": 1423, "product_id": 25479, "product_name": "USB Storage", "has_permission": false, "cdc": false},
    ];
    await tester.pumpWidget(inLook(const ConnectScreen()));
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    await tester.tap(find.textContaining("Connect to u-blox GNSS receiver"));
    await tester.pump(const Duration(milliseconds: 300));
    final asked = fp.calls["request_usb_permission"] ?? 0;
    final name = app.prefService.get("usb_device_name");
    final connects = fp.connectCalls;
    await done(tester);
    expect(asked, 0, reason: "Android's USB access dialog was shown for 'USB Storage', a device that is not the receiver");
    expect(name, "/dev/bus/usb/001/004", reason: "the saved receiver's name was overwritten with the other device's");
    expect(connects, 0, reason: "the service was started on the other device");
  });

  // UX5-3 lib/channels.dart:78-90 (mockStatusTick) with :212-214. "The receiver sends no RMC"
  // is set from an event and never looked at again: mockStatusTick returns at once while no
  // mock event was seen, so the verdict "Position data (GGA) arrives ..." stays on screen after
  // the data stopped (receiver switched off behind a serial bridge that keeps its link up).
  // House rule: a status that depends on age is re-evaluated by the clock.
  testWidgets('UX5-3 "GGA arrives, no RMC" does not stay once nothing arrives any more', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 3000);
    final sub = initEventChannels();
    fp.btConnected = true;
    await tester.pumpWidget(inLook(const ConnectScreen()));
    await tick(tester);
    for (var n = 1; n <= 5; n++) {
      fp.send({"GP_GGA_count": n, "gga_only": true}); // the service's counts-only event
      await tester.pump(const Duration(milliseconds: 100));
    }
    expect(sendStateNotifier.value.$1, SendState.noRmc);
    // five minutes without one event; the 2 s check's clock tick
    mockStatusTick(DateTime.now().millisecondsSinceEpoch + 300000);
    await tester.pump();
    final st = sendStateNotifier.value.$1;
    final says = find.textContaining("Position data (GGA) arrives").evaluate().length;
    await done(tester, sub);
    expect(st, isNot(SendState.noRmc), reason: "no event for 5 minutes, the state is still $st");
    expect(says, 0, reason: "the screen still says that GGA arrives");
  });

  // UX5-4 lib/connect.dart:229-232 with :384-386. Round 4 made connect() put every paramMap
  // value back to "none". A session that does not start in Dart's connect() (the service's
  // auto-reconnect after a link loss, Tasker's bluetooth.CONNECT, the boot autostart) gets
  // mockStatusReset() only: marker, satellites and send state are cleared, the values are not.
  // The folded rows (Receiver details, Sent to Android) are not dimmed, so the last link's
  // "Sent: lat", fix quality and counts stand there as this link's.
  testWidgets('UX5-4 a session the service started itself does not show the last link\'s values', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 3000);
    final sub = initEventChannels();
    fp.btConnected = true;
    await tester.pumpWidget(inLook(const ConnectScreen()));
    await tick(tester);
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.send({
      "lat": 13.7, "lon": 100.5, "mock_location_set_ts": now, "mock_location_system_ts": now, "mock_location_set_lat": 13.7,
      "mock_location_set_lon": 100.5, "ANY_fix_quality": "Rtk", "n_sats": 14, "GN_GGA_count": 900, "GN_RMC_count": 900,
    });
    await tester.pump(const Duration(milliseconds: 100));
    expect(paramMap["mock_location_set_lat"]?.value, 13.7);
    fp.btConnected = false; // link lost; the service waits for its next try
    fp.autoReconnecting = true;
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting);
    fp.autoReconnecting = false;
    fp.btConnected = true; // linked again, not one byte received yet
    await tick(tester);
    expect(connectState.value, ConnectState.Connected);
    expect(sendStateNotifier.value.$1, SendState.waiting);
    final old = {
      for (final k in ["mock_location_set_lat", "ANY_fix_quality", "n_sats", "ALL_GGA_count"])
        if (paramMap[k]?.value != null && paramMap[k]!.value != '') k: paramMap[k]!.value
    };
    await done(tester, sub);
    expect(old, isEmpty, reason: "new link, state 'waiting for data', and these values of the lost link are still shown");
  });
}
