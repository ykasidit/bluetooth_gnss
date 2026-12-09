// UX review round 3 (Dec 2026: the instrument look, satellites, map, USB / Network beta):
// one failing test per finding (UX3-n). Production code is not changed here.
import 'dart:io';
import 'dart:math' as math;

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/home.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/const.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/receiver_picker.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';
import 'package:pref/pref.dart';

import 'screens/screens_test.dart' show loadFonts;
import 'support/fake_platform.dart';
import 'theme_test.dart' show contrast;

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
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({...expAllOn, ...prefs}); // these tests are of the experimental features themselves (WP13)
    for (final k in [...srcKeys, "mock_lat_offset_meters", "mock_lon_offset_meters"]) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
  }

  Widget inLook(Widget child, {bool scaffold = true}) => PrefService(
      service: app.prefService,
      child: MaterialApp(theme: themeFor("navy"), home: scaffold ? Scaffold(body: child) : child));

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

  /// Connected and sending, with satellites: the screen of screenshot 12 / 19.
  Future<void> connected(WidgetTester tester) async {
    await loadFonts(tester); // real metrics: the test font is a square per letter
    fp.btConnected = true;
    await tester.pumpWidget(inLook(const HomeScreen(), scaffold: false));
    await tick(tester);
    final js = JavaSide()..sendSats = true;
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.send(js.event(100, now, now));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> done(WidgetTester tester) async {
    fp.btConnected = false;
    await tester.pumpWidget(const SizedBox());
  }

  // ---- (a) layout: the readout columns ----

  testWidgets('UX3-2 Position readouts: the values form one right-aligned column and the units one column',
      (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 360, 3000);
    await connected(tester);
    final pos = find.byType(PositionSection);
    final rows = find.descendant(of: pos, matching: find.byType(Readout));
    expect(rows, findsWidgets);
    final rights = <String, double>{}, unitLefts = <String, double>{};
    final wrapped = <String>[];
    for (final e in rows.evaluate()) {
      final r = e.widget as Readout;
      final texts = find.descendant(of: find.byWidget(r), matching: find.byType(Text));
      rights[r.label] = tester.getTopRight(texts.at(1)).dx;
      if (r.unit.isNotEmpty) {
        unitLefts[r.label] = tester.getTopLeft(texts.at(2)).dx;
      }
      if (tester.getSize(texts.at(0)).height > 24) {
        wrapped.add(r.label);
      }
    }
    final spread = rights.values.reduce(math.max) - rights.values.reduce(math.min);
    final unitSpread = unitLefts.values.reduce(math.max) - unitLefts.values.reduce(math.min);
    expect(spread, lessThan(1.0),
        reason: "value right edges differ by ${spread.toStringAsFixed(0)} px, so decimal points do not line up: $rights");
    expect(unitSpread, lessThan(1.0), reason: "unit column is ragged by ${unitSpread.toStringAsFixed(0)} px: $unitLefts");
    expect(wrapped, isEmpty, reason: "labels wrap at 360 px while the value column has free space");
    await done(tester);
  });

  // ---- (a) the signal chart ----

  testWidgets('UX3-3 signal chart: the top axis label "60" is inside the chart, not cut off', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 3000);
    await connected(tester);
    final bars = find.byType(SignalBars);
    expect(bars, findsOneWidget);
    final axis60 = find.descendant(of: bars, matching: find.text("60"));
    expect(axis60, findsOneWidget);
    final top = tester.getRect(axis60).top - tester.getRect(bars).top;
    expect(top, greaterThanOrEqualTo(0),
        reason: "the '60' label starts ${(-top).toStringAsFixed(0)} px above its clipping Stack: its upper half is not painted");
    await done(tester);
  });

  testWidgets('UX3-4 section title keeps the unit as written: dB-Hz, not DB-HZ', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 3000);
    await connected(tester);
    final shown = tester
        .widgetList<Text>(find.descendant(of: find.byType(SignalsSection), matching: find.byType(Text)))
        .map((t) => t.data ?? "")
        .where((s) => s.toLowerCase().contains("db-hz"))
        .toList();
    expect(shown, isNotEmpty);
    expect(shown.where((s) => !s.contains("dB-Hz")), isEmpty,
        reason: "SectionCard upper-cases its whole title, the unit included");
    await done(tester);
  });

  test('UX3-8 the satellite list never goes old on screen: its arrival time is written and never read', () {
    final reads = <String>[];
    var staleUses = 0;
    for (final f in Directory('lib').listSync().whereType<File>().where((f) => f.path.endsWith('.dart'))) {
      for (final l in f.readAsLinesSync()) {
        final s = l.trim();
        if (s.startsWith("//") || s.startsWith("///")) {
          continue;
        }
        if (s.contains("satsAt") && !s.contains("satsAt =") && !s.startsWith("DateTime? satsAt")) {
          reads.add("${f.path}: $s");
        }
        if (s.contains("satsStaleSecs") && !s.startsWith("const satsStaleSecs")) {
          staleUses++;
        }
      }
    }
    expect(reads, isNotEmpty,
        reason: "satsAt is set at every GSV cycle but nothing reads it: bars and sky plot stay as live for ever when "
            "GSV stops while the link stays up (Position is dimmed and says 'Last known')");
    expect(staleUses, greaterThan(0), reason: "satsStaleSecs ('before the bars are called old') is used nowhere");
  });

  // ---- (a) the receiver picker on a 360 dp phone ----

  testWidgets('UX3-5 picker: the three source labels stay on one line at 360 dp', (tester) async {
    await start({});
    size(tester, 360, 640);
    await loadFonts(tester);
    await tester.pumpWidget(inLook(const ReceiverPicker()));
    await tester.pump(const Duration(milliseconds: 300));
    final one = tester.getSize(find.text("Bluetooth")).height;
    expect(find.text("BETA"), findsNWidgets(3), reason: "USB, Network and Serial port (WP16) carry the beta tag");
    for (final l in ["USB", "Network", "Serial port"]) {
      expect(tester.getSize(find.text(l)).height, lessThanOrEqualTo(one + 1),
          reason: "'$l' wraps to a second line inside the segmented button");
    }
    await tester.pumpWidget(const SizedBox());
  });

  // ---- (a) the map ----

  testWidgets('UX3-6 map: the long-press hint does not cover the OpenStreetMap credit', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 892);
    fp.btConnected = true;
    isBtConnected.value = true;
    mapExternalDevPos.value = const LatLng(13.75, 100.5);
    await loadFonts(tester);
    await tester.pumpWidget(inLook(const MapPage(), scaffold: false));
    await tester.pump(const Duration(milliseconds: 300));
    final hint = find.textContaining("Long press the map");
    final osm = find.textContaining("OpenStreetMap");
    expect(hint, findsOneWidget);
    expect(osm, findsOneWidget);
    // the hint's box is the padded Container around its text
    final hintBox = tester.getRect(find.ancestor(of: hint, matching: find.byType(Container)).first);
    final credit = tester.getRect(osm);
    final cut = hintBox.intersect(credit);
    expect(cut.width <= 0 || cut.height <= 0, isTrue,
        reason: "the hint box $hintBox is painted over the credit $credit (${cut.width.toStringAsFixed(0)} px of it)");
    isBtConnected.value = false;
    mapExternalDevPos.value = null;
    await done(tester);
  });

  testWidgets('UX3-9 map long press: the confirmation states the real distance east at 60 degrees north',
      (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 892);
    fp.btConnected = true;
    isBtConnected.value = true;
    const ori = LatLng(60.0, 10.0);
    mapExternalDevPos.value = ori;
    mapExternalDevPosOri.value = ori;
    await tester.pumpWidget(inLook(const MapPage(), scaffold: false));
    await tester.pump(const Duration(milliseconds: 300));
    final st = tester.state<MapScreenState>(find.byType(MapScreen));
    final cam = st.mapController.camera;
    final mapTopLeft = tester.getTopLeft(find.byType(MapScreen));
    final press = tester.getCenter(find.byType(MapScreen)) + const Offset(120, 0);
    final target = cam.screenOffsetToLatLng(press - mapTopLeft);
    final eastM = const Distance().as(LengthUnit.Meter, LatLng(ori.latitude, ori.longitude), LatLng(ori.latitude, target.longitude));
    await tester.longPressAt(press);
    await tester.pump(const Duration(milliseconds: 400));
    final dialog = tester.widget<Text>(find.textContaining("Every app will get a position")).data!;
    final m = RegExp(r"(\d+) m east").firstMatch(dialog);
    expect(m, isNotNull, reason: dialog);
    final said = double.parse(m!.group(1)!);
    expect(said, closeTo(eastM, eastM * 0.05 + 1),
        reason: "the dialog says ${said.toStringAsFixed(0)} m east; the pressed point is ${eastM.toStringAsFixed(0)} m east "
            "(longitude degrees x $latlonDegtoMetersMultiplier without cos(latitude))");
    await tester.tap(find.text("Cancel"));
    await tester.pump(const Duration(milliseconds: 400));
    isBtConnected.value = false;
    mapExternalDevPos.value = null;
    mapExternalDevPosOri.value = null;
    await done(tester);
  });

  testWidgets('UX3-12 map on a phone held sideways (640x360): North up does not sit under Zoom in', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 640, 360);
    fp.btConnected = true;
    isBtConnected.value = true;
    mapExternalDevPos.value = const LatLng(13.75, 100.5);
    await loadFonts(tester);
    await tester.pumpWidget(inLook(const MapPage(), scaffold: false));
    await tester.pump(const Duration(milliseconds: 300));
    final st = tester.state<MapScreenState>(find.byType(MapScreen));
    // two fingers turning about a point left of the centre, as a hand does
    final c = tester.getCenter(find.byType(MapScreen)) - const Offset(60, 20);
    final a = await tester.startGesture(c + const Offset(-60, 0), pointer: 1);
    final b = await tester.startGesture(c + const Offset(60, 0), pointer: 2);
    for (var i = 1; i <= 12; i++) {
      final t = i * 4 * math.pi / 180;
      await a.moveTo(c + Offset(-60 * math.cos(t), -60 * math.sin(t)));
      await b.moveTo(c + Offset(60 * math.cos(t), 60 * math.sin(t)));
      await tester.pump(const Duration(milliseconds: 16));
    }
    await a.up();
    await b.up();
    await tester.pump(const Duration(milliseconds: 300));
    expect(st.mapController.camera.rotation.abs(), greaterThan(10), reason: "the gesture rotated the map");
    expect(find.byTooltip("North up"), findsOneWidget, reason: "camera rotation ${st.mapController.camera.rotation}, state ${st.rotation}");
    final north = tester.getRect(find.byTooltip("North up"));
    final zoomIn = tester.getRect(find.byTooltip("Zoom in"));
    expect(north.overlaps(zoomIn), isFalse, reason: "North up $north and Zoom in $zoomIn overlap");
    isBtConnected.value = false;
    mapExternalDevPos.value = null;
    await done(tester);
  });

  // ---- (c) USB / Network beta ----

  testWidgets('UX3-7 a network session waiting for data does not blame Bluetooth', (tester) async {
    await start({"source": "tcp", "tcp_host": "192.168.4.1", "tcp_port": "10110"});
    size(tester, 412, 3000);
    fp.btConnected = true;
    await tester.pumpWidget(inLook(const ConnectScreen()));
    await tick(tester);
    await tick(tester);
    expect(find.textContaining("Connected to 192.168.4.1:10110"), findsOneWidget);
    final bt = tester
        .widgetList<Text>(find.byType(Text))
        .map((t) => t.data ?? "")
        .where((s) => s.replaceAll("Bluetooth GNSS", "").contains("Bluetooth"))
        .toList();
    expect(bt, isEmpty, reason: "shown on a TCP session");
    expect(sendStateDetail(SendState.waiting, 0).contains("Bluetooth"), isFalse,
        reason: "sendStateDetail() has no source argument");
    await done(tester);
  });

  testWidgets('UX3-10 USB: Connect asks Android for the USB permission the replugged receiver lost', (tester) async {
    await start({
      "source": "usb", "usb_device_name": "/dev/bus/usb/001/004", "usb_vendor_id": "5446", "usb_product_id": "425",
      "usb_product_name": "u-blox GNSS receiver", "usb_baud": "115200",
    });
    size(tester, 412, 3000);
    // plugged in again: Android gives a new device name and no permission (no device filter in the manifest)
    fp.usbDevices = [
      {"name": "/dev/bus/usb/001/007", "vendor_id": 5446, "product_id": 425, "product_name": "u-blox GNSS receiver",
        "has_permission": false, "cdc": true},
    ];
    await tester.pumpWidget(inLook(const ConnectScreen()));
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    await tester.tap(find.textContaining("Connect to u-blox GNSS receiver"));
    await tester.pump(const Duration(milliseconds: 300));
    expect(fp.connectCalls, 1);
    expect(fp.calls["request_usb_permission"] ?? 0, 1,
        reason: "connect() starts the service without asking: the service cannot show the dialog and ends with "
            "'No USB permission ... Allow USB access for it in Bluetooth GNSS', for which the app has no button");
    await done(tester);
  });

  // ---- accessibility ----

  test('UX3-11 sky plot: the number inside a used satellite is readable (4.5:1) in both looks', () {
    final bad = <String>[];
    for (final id in themeIds) {
      final th = themeFor(id);
      final sys = th.extension<SystemColors>()!;
      for (final e in sys.bySys.entries) {
        // instrument.dart SkyPlot: 9 px bold, colour cs.surface on the system colour
        final c = contrast(th.colorScheme.surface, e.value);
        if (c < 4.5) {
          bad.add("$id ${e.key} ${c.toStringAsFixed(1)}:1");
        }
      }
    }
    expect(bad, isEmpty);
  });

  for (final (w, h) in const [(360.0, 640.0), (1280.0, 800.0), (640.0, 360.0)]) {
    testWidgets('ok: no overflow, tap targets and labels on the connected screen at ${w.toInt()}x${h.toInt()}',
        (tester) async {
      await start({"target_bdaddr": glo});
      size(tester, w, h);
      final handle = tester.ensureSemantics();
      await connected(tester);
      expect(tester.takeException(), isNull);
      await expectLater(tester, meetsGuideline(androidTapTargetGuideline));
      await expectLater(tester, meetsGuideline(labeledTapTargetGuideline));
      handle.dispose();
      await done(tester);
    });
  }
}
