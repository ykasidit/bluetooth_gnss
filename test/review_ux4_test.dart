// UX review round 4 (Dec 2026: correctness of what the instrument screens show):
// one failing test per finding (UX4-n). Production code is not changed here.
import 'dart:async';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';
import 'package:pref/pref.dart';

import 'screens/screens_test.dart' show loadFonts;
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
    for (final k in [...srcKeys, "mock_lat_offset_meters", "mock_lon_offset_meters", "speed_unit"]) {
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

  Future<void> done(WidgetTester tester, [StreamSubscription<dynamic>? sub]) async {
    fp.btConnected = false;
    fp.connecting = false;
    isBtConnected.value = false;
    mapExternalDevPos.value = null;
    mapExternalDevPosOri.value = null;
    posBySys.value = const {};
    if (sub != null) {
      unawaited(sub.cancel()); // awaiting it hangs under the fake clock
    }
    await tester.pumpWidget(const SizedBox());
  }

  /// One usable-fix event of the service at [lat],[lon] (the receiver's own position), with the
  /// test offset [offLatM] applied as setMock() does: "lat"/"lon" are overwritten with the
  /// position sent to Android (bluetooth_gnss_service.java:1716-1718, :1824-1825).
  Map<String, Object?> fixEvent(JavaSide js, double lat, double lon, int now, {double offLatM = 0}) {
    final m = js.event(100, now, now);
    final sent = lat + offLatM / 111320.0;
    m["mock_location_base_lat"] = lat;
    m["mock_location_base_lon"] = lon;
    m["mock_lat_offset_meters"] = offLatM;
    m["mock_location_set_lat"] = sent;
    m["mock_location_set_lon"] = lon;
    m["lat"] = sent;
    m["lon"] = lon;
    m["ANY_lat"] = lat;
    m["ANY_lon"] = lon;
    return m;
  }

  // UX4-1 connect_screen_connected.dart:126-127 and :154-155 with main.dart:86-91.
  // "Automatic" speed unit reads Localizations.maybeLocaleOf(context)?.countryCode first. The
  // MaterialApp in main.dart declares no supportedLocales, so Flutter resolves every phone to
  // its default en_US and the country is always "US": every phone shows mph (as all the
  // review screenshots do), also in Japan, the largest group of users, and in all of Europe.
  // The platformDispatcher fallback behind the ?? is never reached.
  testWidgets('UX4-1 Automatic speed unit on a phone set to Japan is km/h, not mph', (tester) async {
    await start({"target_bdaddr": glo, "speed_unit": "auto"});
    size(tester, 412, 3000);
    tester.platformDispatcher.localeTestValue = const Locale("ja", "JP");
    tester.platformDispatcher.localesTestValue = const [Locale("ja", "JP")];
    addTearDown(tester.platformDispatcher.clearLocaleTestValue);
    addTearDown(tester.platformDispatcher.clearLocalesTestValue);
    fp.btConnected = true;
    await tester.pumpWidget(const app.App()); // the real app: its MaterialApp decides the locale
    await tick(tester);
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.send(JavaSide().event(100, now, now));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    final big = tester.widget<BigReadout>(find.ancestor(of: find.text("Speed"), matching: find.byType(BigReadout)).first);
    final unit = big.unit;
    await done(tester);
    expect(defaultSpeedUnit("JP"), SpeedUnit.kmh, reason: "the pure rule is right");
    expect(unit, "km/h", reason: "phone locale ja_JP, Speed unit 'Automatic': the glance tile shows '$unit'");
  });

  // UX4-2 bluetooth_gnss_service.java:1716-1718 + :1824-1825 with channels.dart:182-185 and
  // map_screen.dart:127-160. With a test offset the service overwrites "lat"/"lon" with the
  // position sent to Android, and the map's puck (mapExternalDevPos) is drawn there. The
  // "positions by system" squares come from the parser untouched. So with a 100 m test offset
  // the map shows GPS 100 m away from the receiver's puck: it looks like the systems disagree
  // by 100 m (screenshot 17_map_offset_banner.png: the squares sit away from the puck).
  // The Position card's Latitude/Longitude and Copy/Share give the moved position as well.
  testWidgets('UX4-2 with a test offset the per-system squares stay with the receiver marker', (tester) async {
    await start({"target_bdaddr": glo, "mock_lat_offset_meters": "100.0"});
    size(tester, 412, 892);
    fp.btConnected = true;
    isBtConnected.value = true;
    final sub = initEventChannels();
    await tester.pumpWidget(inLook(const MapPage(), scaffold: false));
    await tester.pump(const Duration(milliseconds: 300));
    final now = DateTime.now().millisecondsSinceEpoch;
    final ev = fixEvent(JavaSide(), 13.75, 100.5, now, offLatM: 100);
    ev["pos_by_sys"] = {
      "GN": [13.75, 100.5],
      "GP": [13.75, 100.5], // a GPS-only solution identical to the combined one
    };
    fp.send(ev);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    await tester.pump(const Duration(milliseconds: 300));
    final puck = find.byWidgetPredicate((w) => w is CustomPaint && w.painter is PuckPainter);
    expect(puck, findsOneWidget);
    expect(find.text("GPS"), findsOneWidget);
    final st = tester.state<MapScreenState>(find.byType(MapScreen));
    final mPerPx = 100.0 / (st.mapController.camera.latLngToScreenOffset(const LatLng(13.75, 100.5)) -
            st.mapController.camera.latLngToScreenOffset(const LatLng(13.75 + 100 / 111320.0, 100.5)))
        .distance;
    // the marker (square at its centre); the name sits beside it on purpose (UX4-6)
    final gps = find.byWidgetPredicate((w) => w is Semantics && w.properties.label == "GPS position");
    final d = (tester.getCenter(puck) - tester.getCenter(gps)).distance * mPerPx;
    await done(tester, sub);
    expect(d, lessThan(15),
        reason: "the receiver's GPS position equals its combined position, but the map draws it "
            "${d.toStringAsFixed(0)} m from the receiver marker (the marker is at the offset position)");
  });

  // UX4-3 channels.dart:178-181 with rust nmea_parser.rs:653-656. The parser leaves
  // "pos_by_sys" out of the state when it has no per-system position from this or the previous
  // RMC epoch (the receiver stopped sending them, or lost its fix). parsePosBySys(null) is
  // null and the old map is kept: the squares stay on the map for the rest of the session and
  // the layers sheet keeps saying "Sent by the receiver: GPS, ...".
  testWidgets('UX4-3 positions by system go away when the receiver stops sending them', (tester) async {
    await start({"target_bdaddr": glo});
    final sub = initEventChannels();
    await tester.pumpWidget(const SizedBox());
    final js = JavaSide();
    final now = DateTime.now().millisecondsSinceEpoch;
    final ev = fixEvent(js, 13.75, 100.5, now);
    ev["pos_by_sys"] = {
      "GN": [13.75, 100.5],
      "GP": [13.75001, 100.50001],
    };
    fp.send(ev);
    await tester.pump();
    expect(posBySys.value.containsKey("GP"), isTrue);
    for (var i = 1; i <= 20; i++) {
      fp.send(fixEvent(js, 13.75, 100.5, now + i * 1000)); // RMC states without pos_by_sys
      await tester.pump();
    }
    final left = posBySys.value.keys.toList();
    await done(tester, sub);
    expect(left, isEmpty, reason: "20 RMC epochs without any per-system position; still drawn: $left");
  });

  // UX4-4 connect_screen_connected.dart:198. "Last known" is shown whenever the state is not
  // "sending", also before the first byte of a session: a heading "Last known" over twelve
  // rows of "-" (screenshot 11_connected_waiting_for_data.png). Nothing is known.
  testWidgets('UX4-4 a session without any data yet does not head the empty Position rows "Last known"', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 3000);
    fp.btConnected = true;
    await tester.pumpWidget(inLook(const ConnectScreen()));
    await tick(tester);
    expect(find.textContaining("Waiting for data"), findsOneWidget);
    expect(tester.widget<Readout>(find.ancestor(of: find.text("Latitude"), matching: find.byType(Readout))).value, "-");
    final n = find.descendant(of: find.byType(PositionSection), matching: find.text("Last known")).evaluate().length;
    await done(tester);
    expect(n, 0, reason: "every Position row is '-', and the card is headed 'Last known'");
  });

  // UX4-5 map_screen.dart:44-93 (puckLayers) and :360-452. The main screen greys its values
  // and says "Last known" when the receiver has no fix or went quiet (round 3 did the same for
  // satellites). The map, the page people keep open, has no such state: the puck keeps its
  // live colour, its accuracy circle and its heading cone for a position that is minutes old.
  testWidgets('UX4-5 the map marks the puck when its position is old (receiver quiet / no fix)', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 892);
    fp.btConnected = true;
    isBtConnected.value = true;
    final sub = initEventChannels();
    await tester.pumpWidget(inLook(const MapPage(), scaffold: false));
    await tester.pump(const Duration(milliseconds: 300));
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.send(fixEvent(JavaSide(), 13.75, 100.5, now));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    await tester.pump(const Duration(milliseconds: 300));
    expect(find.byWidgetPredicate((w) => w is CustomPaint && w.painter is PuckPainter), findsOneWidget);
    PuckPainter painter() =>
        tester.widget<CustomPaint>(find.byWidgetPredicate((w) => w is CustomPaint && w.painter is PuckPainter)).painter! as PuckPainter;
    final live = painter();
    expect(sendStateNotifier.value.$1, SendState.sending);
    mockStatusTick(now + 120000); // two minutes without an event, as the 2 s check sees it
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(sendStateNotifier.value.$1, SendState.stale);
    final old = painter();
    final words = tester
        .widgetList<Text>(find.byType(Text))
        .map((t) => t.data ?? "")
        .where((s) => RegExp(r"last known|no new position|no fix|\bold\b|ago", caseSensitive: false).hasMatch(s))
        .toList();
    final same = old.fill == live.fill && old.ring == live.ring && old.headingDeg == live.headingDeg;
    await done(tester, sub);
    expect(!same || words.isNotEmpty, isTrue,
        reason: "the last position is 120 s old; the puck is drawn exactly as live "
            "(fill ${old.fill}, heading cone ${old.headingDeg}) and no text on the map says so");
  });

  // UX4-6 map_screen.dart:139-158. Each per-system position is a 64x30 marker with its name
  // under a 10 px square. Per-system solutions of one receiver lie within metres; at the
  // follow zoom (18, about 0.6 m per pixel) the name boxes are painted over each other and
  // cannot be read (screenshot 17_map_offset_banner.png: "Galileo" over "GLONASS").
  testWidgets('UX4-6 map: the names of per-system positions 2 m apart can be read', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 892);
    fp.btConnected = true;
    isBtConnected.value = true;
    await loadFonts(tester);
    mapExternalDevPos.value = const LatLng(13.75, 100.5);
    posBySys.value = const {
      "GN": LatLng(13.75, 100.5),
      "GP": LatLng(13.750010, 100.500010), // about 1.5 m from the combined position
      "GL": LatLng(13.749990, 100.500015),
      "GA": LatLng(13.750005, 100.499990),
    };
    await tester.pumpWidget(inLook(const MapPage(), scaffold: false));
    await tester.pump(const Duration(milliseconds: 300));
    final names = ["GPS", "GLONASS", "Galileo"];
    final rects = {for (final n in names) n: tester.getRect(find.text(n))};
    final clashes = <String>[];
    for (var i = 0; i < names.length; i++) {
      for (var j = i + 1; j < names.length; j++) {
        final cut = rects[names[i]]!.intersect(rects[names[j]]!);
        if (cut.width > 0 && cut.height > 0) {
          clashes.add("${names[i]} over ${names[j]} (${cut.width.toStringAsFixed(0)}x${cut.height.toStringAsFixed(0)} px)");
        }
      }
    }
    await done(tester);
    expect(clashes, isEmpty, reason: "name boxes painted over each other at zoom 18");
  });

  // UX4-7 settings_screen.dart:251. The Receiver row of Settings shows "None chosen" whenever
  // no Bluetooth address is saved, also when the chosen receiver is a USB or network one.
  for (final (src, prefs, name) in const [
    ("usb", {"source": "usb", "usb_device_name": "/dev/bus/usb/001/002", "usb_vendor_id": "5446", "usb_product_id": "425", "usb_product_name": "u-blox GNSS receiver"}, "u-blox GNSS receiver"),
    ("tcp", {"source": "tcp", "tcp_host": "192.168.4.1", "tcp_port": "10110"}, "192.168.4.1:10110"),
  ]) {
    testWidgets('UX4-7 Settings names the chosen $src receiver, not "None chosen"', (tester) async {
      await start(Map<String, Object>.from(prefs));
      size(tester, 412, 3000);
      await tester.pumpWidget(inLook(const ConnectScreen()));
      await tick(tester);
      expect(selectedReceiverName.value, name);
      await tester.pumpWidget(inLook(const SettingsScreen()));
      await tester.pump(const Duration(milliseconds: 300));
      final none = find.text("None chosen").evaluate().length;
      final named = find.text(name).evaluate().length;
      await done(tester);
      expect(none, 0, reason: "the receiver is '$name' ($src); Settings > Receiver says 'None chosen'");
      expect(named, greaterThan(0));
    });
  }

  // UX4-8 connect_screen_connecting.dart:34. One sentence for every source: "Make sure the
  // receiver is switched on and near this device." For a network receiver distance is not the
  // matter (host, port, same network: the service's own end reason says so), for USB it is
  // the cable. Round 3 took Bluetooth-only advice out of the other texts; this one stayed.
  for (final (src, prefs) in const [
    ("tcp", {"source": "tcp", "tcp_host": "192.168.4.1", "tcp_port": "10110"}),
    ("usb", {"source": "usb", "usb_device_name": "/dev/bus/usb/001/002", "usb_vendor_id": "5446", "usb_product_id": "425", "usb_product_name": "u-blox GNSS receiver"}),
  ]) {
    testWidgets('UX4-8 connecting over $src does not give the Bluetooth range advice', (tester) async {
      await start(Map<String, Object>.from(prefs));
      size(tester, 412, 892);
      fp.connecting = true;
      await tester.pumpWidget(inLook(const ConnectScreen()));
      await tick(tester);
      expect(connectState.value, ConnectState.Connecting);
      final near = tester.widgetList<Text>(find.byType(Text)).map((t) => t.data ?? "").where((s) => s.contains("near this device")).toList();
      await done(tester);
      expect(near, isEmpty, reason: "shown while connecting to a $src receiver");
    });
  }

  // UX4-9 (Dart half; the Java half is test_review_ux4.java) channels.dart:115-128.
  // mockStatusReset() returns early when no mock event was kept and the advanced line is the
  // waiting text - exactly the "no RMC" state - without putting sendStateNotifier back. The
  // next session then opens with "The receiver sends no RMC sentence ... Position data (GGA)
  // arrives" before anything arrived, and keeps it if the new receiver is silent.
  testWidgets('UX4-9 the "no RMC" verdict of one session is not the first words of the next', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 3000);
    final sub = initEventChannels();
    fp.btConnected = true;
    await tester.pumpWidget(inLook(const ConnectScreen()));
    await tick(tester);
    for (var n = 1; n <= 5; n++) {
      fp.send({"GP_GGA_count": n, "lat": 13.7, "lon": 100.5, "ANY_fix_quality": "Gps", "hdop": 0.9});
      await tester.pump(const Duration(milliseconds: 100));
    }
    expect(sendStateNotifier.value.$1, SendState.noRmc);
    fp.btConnected = false; // the session ends
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    fp.btConnected = true; // the next one (auto-reconnect, Tasker, the notification): nothing received yet
    await tick(tester);
    expect(connectState.value, ConnectState.Connected);
    final st = sendStateNotifier.value.$1;
    final wrong = find.textContaining("sends no RMC").evaluate().length;
    await done(tester, sub);
    expect(st, SendState.waiting, reason: "a new session without one byte received is in state $st");
    expect(wrong, 0);
  });

  // Found while fixing UX4-5: connect() cleared paramMap, so a page living across sessions (the
  // map page) kept listening to notifiers nobody updated, and a rebuild threw on the missing
  // key. connect() now resets the values and keeps the notifiers.
  testWidgets('map page open across a reconnect: the accuracy circle follows the new session', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 892);
    fp.btConnected = true;
    isBtConnected.value = true;
    final sub = initEventChannels();
    await tester.pumpWidget(inLook(const MapPage(), scaffold: false));
    await tester.pump(const Duration(milliseconds: 300));
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.send(fixEvent(JavaSide(), 13.75, 100.5, now)..["mock_location_set_accuracy"] = 5.0);
    await tester.pump(const Duration(milliseconds: 300));
    await disconnect();
    await checkConnectState();
    await connect(); // a new session from the same page
    fp.connecting = false;
    fp.btConnected = true;
    await checkConnectState();
    await tester.pump(const Duration(milliseconds: 300));
    expect(tester.takeException(), isNull);
    fp.send(fixEvent(JavaSide(), 13.75, 100.5, now + 1000)..["mock_location_set_accuracy"] = 42.0);
    await tester.pump(const Duration(milliseconds: 300));
    await tester.pump(const Duration(milliseconds: 300));
    final circles = tester.widgetList<CircleLayer>(find.byType(CircleLayer)).expand((l) => l.circles).map((c) => c.radius).toList();
    await done(tester, sub);
    expect(circles, [42.0], reason: "the accuracy circle after the reconnect");
  });
}
