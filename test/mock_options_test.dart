// Mock location options (WP7): send switch, altitude reference, antenna height, phone / GNSS
// time, stationary hold, compass bearing, battery row - pure rules, then the real settings,
// checklist, connect() args and status block over the fake Java side.
import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_options.dart';
import 'package:bluetooth_gnss/mock_options_logic.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const keys = [prefMockSend, prefMockAltRef, prefMockAntennaH, prefMockHoldKmh, prefMockCompass, prefMockSystemTime, "source", "target_bdaddr"];

void main() {
  group('pure rules', () {
    test('args: absent prefs are the old behaviour', () {
      final a = mockOptArgs((k) => null);
      expect(a, {
        prefMockSend: true,
        prefMockAltRef: altEllipsoidal,
        prefMockAntennaH: 0.0,
        prefMockHoldKmh: 0,
        prefMockCompass: false,
        prefMockSystemTime: true,
        "mock_datum": "off", // WP18: no transformation, as before
        "mock_datum_custom": "",
        prefMockCourseFilter: 0,
      });
    });

    test('args: chosen values pass, garbage is the default', () {
      final p = <String, Object?>{
        prefMockSend: false, prefMockAltRef: altMsl, prefMockAntennaH: "1.8", prefMockHoldKmh: 3, prefMockCompass: true, prefMockSystemTime: false,
      };
      final a = mockOptArgs((k) => p[k]);
      expect(a[prefMockSend], false);
      expect(a[prefMockAltRef], altMsl);
      expect(a[prefMockAntennaH], 1.8);
      expect(a[prefMockHoldKmh], 3);
      expect(a[prefMockCompass], true);
      expect(a[prefMockSystemTime], false);
      final bad = <String, Object?>{
        prefMockSend: "false", prefMockAltRef: "geoid", prefMockAntennaH: "-2", prefMockHoldKmh: 4, prefMockCompass: "true", prefMockSystemTime: "no",
      };
      final b = mockOptArgs((k) => bad[k]);
      expect(b[prefMockSend], true, reason: "only a real false turns sending off");
      expect(b[prefMockAltRef], altEllipsoidal);
      expect(b[prefMockAntennaH], 0.0);
      expect(b[prefMockHoldKmh], 0);
      expect(b[prefMockCompass], false);
      expect(b[prefMockSystemTime], true);
      for (final v in [null, "", "x", "1,8", double.nan, double.infinity, 101, -0.1]) {
        expect(antennaHOf(v), 0, reason: "$v");
      }
      expect(antennaHOf(100), 100);
      expect(antennaHOf(" 2.5 "), 2.5);
    });

    test('typed antenna height: empty is none, a bad one is refused with a reason', () {
      expect(antennaHError(""), isNull);
      expect(antennaHError(null), isNull);
      expect(antennaHError("1.83"), isNull);
      expect(antennaHError("abc"), contains("number"));
      expect(antennaHError("-1"), contains("Between"));
      expect(antennaHError("250"), contains("Between"));
      expect(antennaHError("NaN"), contains("number"));
    });

    test('banner: only for options that move or freeze the sent position', () {
      expect(mockShiftNotices((k) => null), isEmpty);
      expect(mockShiftNotices((k) => k == prefMockCompass ? true : null), isEmpty, reason: "the compass moves no position");
      expect(mockShiftNotices((k) => k == prefMockSend ? false : null), isEmpty, reason: "the status block says off");
      final l = mockShiftNotices((k) => {prefMockAntennaH: "1.8", prefMockHoldKmh: 2}[k]);
      expect(l, hasLength(2));
      expect(l[0], contains("1.80 m"));
      expect(l[1], contains("slower than 2 km/h"));
    });

    test('altitude sent in words: says when ellipsoidal was wanted but not possible', () {
      expect(altSentText("ellipsoidal", altEllipsoidal), "Ellipsoidal (WGS84)");
      expect(altSentText("orthometric", altMsl), "Mean sea level");
      expect(altSentText("orthometric", altEllipsoidal), contains("no geoid separation"));
      expect(altSentText("", altEllipsoidal), "-");
      expect(altSentText(null, null), "-");
      expect(altRefHelp(altMsl), contains("WGS84 ellipsoidal"));
    });

    test('bearing source and held line', () {
      expect(bearingSrcText("course"), contains("course"));
      expect(bearingSrcText("compass"), contains("compass"));
      expect(bearingSrcText("none"), "-");
      expect(bearingSrcText(null), "-");
      expect(heldText(2), contains("below 2 km/h"));
      expect(heldText(7), isNot(contains("km/h")), reason: "not an offered speed: no number made up");
    });

    test('send off is its own state, not a fault; a held fix says so on the sent line', () {
      final now = 1000000;
      expect(sendState({"mock_send_off": true, "mock_location_set_ts": 0}, now).$1, SendState.off);
      expect(sendState({"status": "Invalid", "mock_send_off": true}, now).$1, SendState.noFix);
      expect(sendState({"mock_demo_not_sent": true, "mock_send_off": true}, now).$1, SendState.demoLocal);
      expect(sendStateTitle(SendState.off), contains("turned off in Settings"));
      expect(sendStateDetail(SendState.off, 0), contains("Send positions to Android"));
      expect(mockStatusFor({"mock_send_off": true, "mock_location_set_ts": 0}, now), startsWith("OFF"));
      expect(mockStatusFor({"mock_location_set_ts": now, "mock_location_system_ts": now, "mock_held": true}, now), contains("held while stopped"));
      expect(mockStatusFor({"mock_location_set_ts": now, "mock_location_system_ts": now, "mock_held": false}, now), isNot(contains("held")));
    });

    test('held notifier: from the event, cleared when the key says not held', () {
      mockHeldFrom({"mock_held": true, "mock_hold_kmh": 3});
      expect(mockHeldKmh.value, 3);
      mockHeldFrom({"mock_held": false, "mock_hold_kmh": 3});
      expect(mockHeldKmh.value, 0);
      mockHeldFrom({"mock_held": true}); // speed not known: still held
      expect(mockHeldKmh.value, 1);
      mockHeldFrom({"mock_held": "true"});
      expect(mockHeldKmh.value, 0);
    });

    test('battery row: optional, done when Android does not restrict us', () {
      expect(batteryRow(true).mark, CheckMark.done);
      expect(batteryRow(false).mark, CheckMark.todo);
      expect(batteryRow(null).mark, CheckMark.todo, reason: "unknown: shown as a step to check");
      expect(batteryRow(false).detail, contains("Connect works without it"));
    });

    test('settings log: the antenna height is masked, the switches are plain', () {
      expect(settingLogText(prefMockAntennaH, "1.83"), "setting: $prefMockAntennaH = (set)");
      expect(settingLogText(prefMockHoldKmh, 2), "setting: $prefMockHoldKmh = 2");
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
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs(prefs);
    for (final k in keys) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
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

  testWidgets('connect and live args carry the options (the service reads the same names)', (tester) async {
    await start({"source": "bt", "target_bdaddr": "AA:BB:CC:DD:EE:01", prefMockSend: false, prefMockAltRef: altMsl,
      prefMockAntennaH: "1.8", prefMockHoldKmh: 2, prefMockCompass: true, prefMockSystemTime: false});
    fp.bdMap = {"AA:BB:CC:DD:EE:01": "GNSS 200"};
    await connect();
    final a = fp.lastConnectArgs!;
    expect(a[prefMockSend], false);
    expect(a[prefMockAltRef], altMsl);
    expect(a[prefMockAntennaH], 1.8);
    expect(a[prefMockHoldKmh], 2);
    expect(a[prefMockCompass], true);
    expect(a[prefMockSystemTime], false, reason: "the time switch is no longer fixed on");
    await setLiveArgs();
    expect(fp.lastLiveArgs![prefMockSend], false);
    expect(fp.lastLiveArgs![prefMockSystemTime], false);
  });

  testWidgets('checklist: battery row is optional and opens Android\'s list; send off needs no mock app', (tester) async {
    await start({"source": "bt", "target_bdaddr": "AA:BB:CC:DD:EE:01"});
    tall(tester);
    fp.bdMap = {"AA:BB:CC:DD:EE:01": "GNSS 200"};
    fp.batteryIgnored = false;
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "the battery row never blocks Connect");
    final b = checklist.value.firstWhere((r) => r.id == CheckId.battery);
    expect(b.mark, CheckMark.todo);
    await tester.tap(find.text("Open battery settings"));
    await tester.pump();
    expect(fp.opened, contains("open_battery_optimization_settings"));
    expect(fp.opened, isNot(contains("request_ignore_battery_optimizations")));

    fp.batteryIgnored = true;
    await tick(tester);
    expect(checklist.value.firstWhere((r) => r.id == CheckId.battery).mark, CheckMark.done);
    fp.batteryIgnored = null; // the call fails: a step to check, never a crash
    await tick(tester);
    expect(checklist.value.firstWhere((r) => r.id == CheckId.battery).mark, CheckMark.todo);

    // not the mock location app: blocked while sending is on ...
    fp.mockApp = false;
    await tick(tester);
    expect(connectState.value, ConnectState.PendingRequirements);
    // ... connect and watch with sending off
    await app.prefService.set(prefMockSend, false);
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "${checklist.value.map((r) => "${r.id} ${r.mark}")}");
    expect(checklist.value.any((r) => r.id == CheckId.mock), isFalse);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('status block: off, and a held position, are said in words', (tester) async {
    await start();
    tall(tester);
    final sub = initEventChannels();
    addTearDown(sub.cancel);
    await tester.pumpWidget(inApp(const SingleChildScrollView(child: SendStatusBlock())));
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.send({"lat": 51.47, "lon": -0.001, "mock_location_set_ts": 0, "mock_send_off": true, "mock_held": false});
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    expect(sendStateNotifier.value.$1, SendState.off);
    expect(find.text("Not sending to Android - turned off in Settings"), findsOneWidget);
    fp.send({"lat": 51.47, "lon": -0.001, "mock_location_set_ts": now, "mock_location_system_ts": now, "mock_held": true, "mock_hold_kmh": 2});
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    expect(sendStateNotifier.value.$1, SendState.sending);
    expect(find.textContaining("Held while stopped (below 2 km/h)"), findsOneWidget);
    fp.send({"lat": 51.48, "lon": -0.001, "mock_location_set_ts": now, "mock_location_system_ts": now, "mock_held": false, "mock_hold_kmh": 2});
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    expect(find.textContaining("Held while stopped"), findsNothing, reason: "moving again: the line goes");
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('antenna height: applied only after a confirmation, then a banner until turned off', (tester) async {
    await start();
    tall(tester);
    await tester.pumpWidget(inApp(const SingleChildScrollView(child: Column(children: [MockOptionsBanner(), MockOptionsSettings()]))));
    await tester.pump();
    expect(find.byType(Card), findsNothing, reason: "no banner without an option set");
    await tester.tap(find.byKey(const ValueKey("mock_antenna_tile")));
    await tester.pumpAndSettle();
    await tester.enterText(find.byKey(const ValueKey("antenna_height_field")), "abc");
    await tester.tap(find.text("Apply"));
    await tester.pumpAndSettle();
    expect(find.text("A number of metres, for example 1.8"), findsOneWidget, reason: "refused, the dialog stays");
    await tester.enterText(find.byKey(const ValueKey("antenna_height_field")), "1.8");
    await tester.tap(find.text("Apply"));
    await tester.pumpAndSettle();
    expect(find.text("Subtract 1.80 m?"), findsOneWidget);
    await tester.tap(find.text("Cancel"));
    await tester.pumpAndSettle();
    expect(antennaHOf(app.prefService.get(prefMockAntennaH)), 0, reason: "Cancel: nothing applied");

    await tester.tap(find.byKey(const ValueKey("mock_antenna_tile")));
    await tester.pumpAndSettle();
    await tester.enterText(find.byKey(const ValueKey("antenna_height_field")), "1.8");
    await tester.tap(find.text("Apply"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("Subtract"));
    await tester.pumpAndSettle();
    expect(antennaHOf(app.prefService.get(prefMockAntennaH)), 1.8);
    expect(fp.lastLiveArgs?[prefMockAntennaH], 1.8, reason: "a running session gets it at once");
    expect(find.textContaining("Antenna height 1.80 m is subtracted"), findsOneWidget);
    await tester.tap(find.text("Turn off"));
    await tester.pumpAndSettle();
    expect(antennaHOf(app.prefService.get(prefMockAntennaH)), 0);
    expect(find.textContaining("Antenna height 1.80 m is subtracted"), findsNothing);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('stationary hold: asks first, Cancel keeps it off, the banner shows while on', (tester) async {
    await start();
    tall(tester);
    await tester.pumpWidget(inApp(const SingleChildScrollView(child: Column(children: [MockOptionsBanner(), MockOptionsSettings()]))));
    await tester.pump();
    await tester.tap(find.byKey(const ValueKey("mock_hold_tile")));
    await tester.pumpAndSettle();
    await tester.tap(find.text("Below 2 km/h"));
    await tester.pumpAndSettle();
    expect(find.text("Hold the position below 2 km/h?"), findsOneWidget);
    await tester.tap(find.text("Cancel"));
    await tester.pumpAndSettle();
    expect(holdKmhOf(app.prefService.get(prefMockHoldKmh)), 0);
    await tester.tap(find.byKey(const ValueKey("mock_hold_tile")));
    await tester.pumpAndSettle();
    await tester.tap(find.text("Below 2 km/h"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("Hold"));
    await tester.pumpAndSettle();
    expect(holdKmhOf(app.prefService.get(prefMockHoldKmh)), 2);
    expect(fp.lastLiveArgs?[prefMockHoldKmh], 2);
    expect(find.textContaining("held while slower than 2 km/h"), findsOneWidget);
    // off needs no confirmation
    await tester.tap(find.byKey(const ValueKey("mock_hold_tile")));
    await tester.pumpAndSettle();
    await tester.tap(find.text("Off"));
    await tester.pumpAndSettle();
    expect(holdKmhOf(app.prefService.get(prefMockHoldKmh)), 0);
    expect(find.textContaining("held while slower"), findsNothing);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('send switch and time switch go to the service at once', (tester) async {
    await start();
    tall(tester);
    await tester.pumpWidget(inApp(const SingleChildScrollView(child: MockOptionsSettings())));
    await tester.pump();
    await tester.tap(find.byKey(const ValueKey("mock_send_switch")));
    await tester.pumpAndSettle();
    expect(app.prefService.get(prefMockSend), false);
    expect(fp.lastLiveArgs?[prefMockSend], false);
    expect(find.textContaining("Off: apps that use Android's location do not get the receiver's position"), findsOneWidget);
    await tester.tap(find.text("Time from the phone's clock"));
    await tester.pumpAndSettle();
    expect(fp.lastLiveArgs?[prefMockSystemTime], false);
    expect(find.textContaining("receiver's GNSS time"), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey("mock_alt_ref_menu")));
    await tester.pumpAndSettle();
    await tester.tap(find.text("Mean sea level, as the receiver reports").last);
    await tester.pumpAndSettle();
    expect(fp.lastLiveArgs?[prefMockAltRef], altMsl);
    await tester.pumpWidget(const SizedBox());
  });
}
